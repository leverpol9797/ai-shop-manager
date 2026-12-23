package ir.shopmanager.agent.dev

import ir.shopmanager.core.common.AppLogger
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** One text match: 1-based [line] number and the line [text]. */
data class SearchMatch(val path: String, val line: Int, val text: String)

/** Result of applying a patch in memory: the diff that would be written and its line counts. */
data class FilePreview(val path: String, val diff: String, val additions: Int, val deletions: Int)

/** Result of a confirmed patch write: the new content hash and the applied line counts. */
data class WriteOutcome(val path: String, val additions: Int, val deletions: Int, val hash: String)

/**
 * The only filesystem surface the developer tools get: a single user-private directory.
 * Every path is normalized and canonicalized and must stay inside [root]; parent traversal,
 * absolute paths and hidden dot-directories are rejected. There is no shell and no access
 * to anything outside the workspace. Reads are bounded and writes are atomic.
 */
class DeveloperWorkspace(
    private val root: File,
    private val logger: AppLogger? = null,
    private val maxSearchFiles: Int = MAX_SEARCH_FILES,
    private val maxSearchBytes: Long = MAX_SEARCH_BYTES,
    private val maxPatchBytes: Long = MAX_PATCH_BYTES,
) {
    private val canonicalRoot: File = root.canonicalFile
    private val rootPrefix: String = canonicalRoot.path + File.separator

    init {
        if (!canonicalRoot.exists()) canonicalRoot.mkdirs()
    }

    /**
     * Resolves [relative] inside the workspace, or returns null when it is blank, absolute,
     * contains "..", names a hidden dot-directory, or canonicalizes outside the root.
     */
    fun resolve(relative: String): File? {
        if (relative.isBlank()) return null
        if (relative.length > MAX_PATH_CHARS) return null
        if (relative.any { it == '\u0000' }) return null
        val raw = relative.replace('\\', '/')
        if (raw.startsWith("/") || File(relative).isAbsolute) return null
        val segments = raw.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." || it.startsWith(".") }) return null
        val candidate = if (segments.isEmpty()) canonicalRoot else File(canonicalRoot, segments.joinToString("/"))
        val canonical = try {
            candidate.canonicalFile
        } catch (e: Exception) {
            return null
        }
        val inside = canonical.path == canonicalRoot.path || canonical.path.startsWith(rootPrefix)
        if (!inside) return null
        // A symlink inside the root could still point at a hidden directory; check the real path too.
        val realRelative = canonical.path.removePrefix(rootPrefix)
        if (realRelative.split(File.separatorChar).any { it.startsWith(".") }) return null
        return canonical
    }

    /** Reads a UTF-8 text file, at most [maxBytes] (the rest is reported as truncated). */
    fun read(relative: String, maxBytes: Int = 128 * 1024): Result<String> = runCatching {
        require(maxBytes > 0) { "حداکثر اندازه باید مثبت باشد." }
        val file = resolve(relative) ?: throw IllegalArgumentException("مسیر خارج از فضای کاری یا نامعتبر است: $relative")
        if (!file.exists()) throw IllegalArgumentException("فایلی در این مسیر نیست: $relative")
        if (!file.isFile) throw IllegalArgumentException("این مسیر فایل نیست: $relative")
        val bytes = file.readBytes()
        val slice = if (bytes.size > maxBytes) bytes.copyOf(maxBytes) else bytes
        val text = String(slice, Charsets.UTF_8)
        if (bytes.size > maxBytes) "$text\n… [ادامهٔ فایل خوانده نشد: بزرگ‌تر از ${maxBytes / 1024} کیلوبایت]" else text
    }

    /** Lists files under [relative] recursively as (relative path, size), sorted, capped. */
    fun list(relative: String = ".", maxEntries: Int = 300): Result<List<Pair<String, Long>>> = runCatching {
        require(maxEntries > 0) { "حداکثر تعداد ورودی باید مثبت باشد." }
        val base = resolve(relative) ?: throw IllegalArgumentException("مسیر خارج از فضای کاری یا نامعتبر است: $relative")
        if (!base.exists()) throw IllegalArgumentException("مسیری در این نشانی نیست: $relative")
        val entries = mutableListOf<Pair<String, Long>>()
        if (base.isFile) {
            entries += relativeOf(base) to base.length()
            return@runCatching entries
        }
        fun walk(dir: File, depth: Int) {
            if (entries.size >= maxEntries || depth > MAX_DEPTH) return
            val children = dir.listFiles()?.sortedBy { it.name } ?: return
            for (child in children) {
                if (entries.size >= maxEntries) return
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    entries += relativeOf(child) to child.length()
                }
            }
        }
        walk(base, 0)
        entries.sortedBy { it.first }
    }

    /** Case-insensitive plain-text search; skips binary files and files over 1 MiB. */
    fun search(query: String, relative: String = ".", maxResults: Int = 100): Result<List<SearchMatch>> = runCatching {
        require(query.isNotEmpty()) { "عبارت جستجو خالی است." }
        require(maxResults > 0) { "حداکثر تعداد نتیجه باید مثبت باشد." }
        val base = resolve(relative) ?: throw IllegalArgumentException("مسیر خارج از فضای کاری یا نامعتبر است: $relative")
        if (!base.exists()) throw IllegalArgumentException("مسیری در این نشانی نیست: $relative")
        val needle = query.lowercase()
        val matches = mutableListOf<SearchMatch>()
        val files = mutableListOf<File>()
        if (base.isFile) {
            files += base
        } else {
            fun walk(dir: File, depth: Int) {
                if (files.size >= maxSearchFiles || depth > MAX_DEPTH) return
                val children = dir.listFiles()?.sortedBy { it.name } ?: return
                for (child in children) {
                    if (files.size >= maxSearchFiles) return
                    if (child.name.startsWith(".")) continue
                    if (child.isDirectory) walk(child, depth + 1) else if (child.isFile) files += child
                }
            }
            walk(base, 0)
        }
        outer@ for (file in files) {
            if (file.length() > maxSearchBytes) continue
            val bytes = file.readBytes()
            if (isBinary(bytes)) continue
            val lines = String(bytes, Charsets.UTF_8).split('\n')
            for ((index, line) in lines.withIndex()) {
                if (!line.lowercase().contains(needle)) continue
                matches += SearchMatch(relativeOf(file), index + 1, line.trimEnd('\r').take(MAX_MATCH_CHARS))
                if (matches.size >= maxResults) break@outer
            }
        }
        matches
    }

    /** Applies [patch] in memory and returns the resulting diff. Nothing is written. */
    fun previewPatch(relative: String, patch: FilePatch): Result<FilePreview> = runCatching {
        val file = resolve(relative) ?: throw IllegalArgumentException("مسیر خارج از فضای کاری یا نامعتبر است: $relative")
        if (!file.exists()) throw IllegalArgumentException("فایلی در این مسیر نیست: $relative")
        if (!file.isFile) throw IllegalArgumentException("این مسیر فایل نیست: $relative")
        if (file.length() > maxPatchBytes) throw IllegalArgumentException("فایل برای اعمال تکه بیش از حد بزرگ است.")
        val oldText = file.readText(Charsets.UTF_8)
        val newText = UnifiedDiff.apply(oldText, patch).getOrElse { throw IllegalArgumentException(it.message ?: "اعمال تکه ممکن نشد.") }
        val diff = UnifiedDiff.create(relativeOf(file), oldText, newText)
        FilePreview(relativeOf(file), diff, countAdded(patch), countRemoved(patch))
    }

    /**
     * Applies [patch] only when [expectedHash] equals the current SHA-256 of the file, then writes
     * atomically (temp file + rename inside the workspace). A stale hash refuses the write.
     */
    fun writeWithPatch(relative: String, patch: FilePatch, expectedHash: String?): Result<WriteOutcome> = runCatching {
        if (expectedHash.isNullOrBlank()) throw IllegalArgumentException("پارامتر expectedHash لازم است؛ ابتدا پیش‌نمایش تکه را بگیر.")
        val file = resolve(relative) ?: throw IllegalArgumentException("مسیر خارج از فضای کاری یا نامعتبر است: $relative")
        if (!file.exists()) throw IllegalArgumentException("فایلی در این مسیر نیست: $relative")
        if (!file.isFile) throw IllegalArgumentException("این مسیر فایل نیست: $relative")
        if (file.length() > maxPatchBytes) throw IllegalArgumentException("فایل برای اعمال تکه بیش از حد بزرگ است.")
        val oldBytes = file.readBytes()
        val currentHash = sha256(oldBytes)
        if (!currentHash.equals(expectedHash.trim(), ignoreCase = true)) {
            throw IllegalStateException("فایل پس از پیش‌نمایش تغییر کرده است؛ ابتدا دوباره پیش‌نمایش بگیر.")
        }
        val oldText = String(oldBytes, Charsets.UTF_8)
        val newText = UnifiedDiff.apply(oldText, patch).getOrElse { throw IllegalArgumentException(it.message ?: "اعمال تکه ممکن نشد.") }
        val newBytes = newText.toByteArray(Charsets.UTF_8)
        writeAtomically(file, newBytes)
        val newHash = sha256(newBytes)
        logger?.i(TAG, "patch ${relativeOf(file)} +${countAdded(patch)} -${countRemoved(patch)}")
        WriteOutcome(relativeOf(file), countAdded(patch), countRemoved(patch), newHash)
    }

    /** SHA-256 hex of the file, or null when it cannot be read. */
    fun hash(relative: String): String? {
        val file = resolve(relative) ?: return null
        if (!file.isFile) return null
        return runCatching { sha256(file.readBytes()) }.getOrNull()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val dir = target.parentFile ?: canonicalRoot
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("ساخت پوشهٔ والد ممکن نشد.")
        val temp = File.createTempFile("devpatch-", ".tmp", dir)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            val moved = runCatching {
                java.nio.file.Files.move(
                    temp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            }.recoverCatching {
                java.nio.file.Files.move(
                    temp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }.isSuccess
            if (!moved) throw IllegalStateException("جایگزینی اتمیک فایل ممکن نشد.")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun relativeOf(file: File): String =
        file.canonicalPath.removePrefix(rootPrefix).replace(File.separatorChar, '/').ifBlank { "." }

    private fun isBinary(bytes: ByteArray): Boolean =
        bytes.take(minOf(bytes.size, 8 * 1024)).any { it == 0.toByte() }

    private fun countAdded(patch: FilePatch): Int =
        patch.hunks.sumOf { hunk -> hunk.lines.count { it.startsWith("+") } }

    private fun countRemoved(patch: FilePatch): Int =
        patch.hunks.sumOf { hunk -> hunk.lines.count { it.startsWith("-") } }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        /** Defaults of the constructor limits; the app passes the configured values. */
        const val MAX_SEARCH_FILES = 2000
        const val MAX_SEARCH_BYTES = 1024L * 1024
        const val MAX_PATCH_BYTES = 1024L * 1024
        private const val TAG = "DeveloperWorkspace"
        private const val MAX_PATH_CHARS = 1024
        private const val MAX_DEPTH = 16
        private const val MAX_MATCH_CHARS = 300
    }
}
