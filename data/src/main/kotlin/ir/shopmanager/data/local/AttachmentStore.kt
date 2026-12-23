package ir.shopmanager.data.local

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * One attachment persisted by [AttachmentStore].
 *
 * [id] is the on-disk identity (a UUID-style directory name), [localPath] is the canonical path of
 * the content file and [kind] is derived from [mimeType] by [AttachmentPolicy].
 */
data class AttachmentRef(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localPath: String,
    val kind: Kind,
) {
    enum class Kind { Image, Text, Other }
}

/**
 * Pure policy for chat attachments: which mime types are accepted, how large they may be and what
 * a safe file name looks like. Kept free of Android and file-system APIs so it is unit-testable.
 */
object AttachmentPolicy {
    val allowedImageMimes: Set<String> = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
    val allowedTextMimes: Set<String> =
        setOf("text/plain", "application/json", "text/markdown", "text/csv", "application/xml")

    /**
     * Default image cap when no configured limit is supplied. The app now accepts up to
     * [SystemLimits.ATTACHMENT_MAX_IMAGE_MB] (20 MB by default) and downscales before sending;
     * this constant stays as the fallback so existing callers and tests keep compiling.
     */
    const val MAX_IMAGE_BYTES: Long = 10L * 1024 * 1024
    const val MAX_TEXT_BYTES: Long = 1L * 1024 * 1024

    /** Longest file name produced by [safeFileName], including the extension. */
    const val MAX_FILE_NAME_CHARS: Int = 100

    private val illegalNameChars = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
    private val existingExtension = Regex("""\.[A-Za-z0-9]{1,10}$""")

    /** Classifies [mime]; only the allowed sets count, everything else is [AttachmentRef.Kind.Other]. */
    fun kindOf(mime: String): AttachmentRef.Kind = when (normalize(mime)) {
        in allowedImageMimes -> AttachmentRef.Kind.Image
        in allowedTextMimes -> AttachmentRef.Kind.Text
        else -> AttachmentRef.Kind.Other
    }

    /**
     * The configured [SystemLimits.ATTACHMENT_MAX_IMAGE_MB] value (megabytes) as the byte cap used
     * by [validate] and [AttachmentStore]. A non-positive value falls back to [MAX_IMAGE_BYTES] so
     * a bad stored value can never reject every image. This is the *acceptance* cap: an image up
     * to this size is stored, then downscaled to the model limit before it is sent.
     */
    fun maxImageBytes(megabytes: Int): Long =
        if (megabytes <= 0) MAX_IMAGE_BYTES else megabytes.toLong() * 1024 * 1024

    /** Persian error for a rejected attachment, or null when [mime] and [size] are acceptable. */
    fun validate(mime: String, size: Long, maxImageBytes: Long = MAX_IMAGE_BYTES): String? {
        if (size < 0) return "حجم فایل نامعتبر است."
        if (maxImageBytes <= 0) return "سقف حجم عکس نامعتبر است."
        return when (kindOf(mime)) {
            AttachmentRef.Kind.Image ->
                if (size > maxImageBytes) {
                    "حجم عکس نباید بیشتر از ${formatMegabytes(maxImageBytes)} مگابایت باشد."
                } else {
                    null
                }
            AttachmentRef.Kind.Text ->
                if (size > MAX_TEXT_BYTES) "حجم فایل متنی نباید بیشتر از ۱ مگابایت باشد." else null
            AttachmentRef.Kind.Other ->
                "این نوع فایل پشتیبانی نمی‌شود؛ فقط عکس یا فایل متنی مجاز است."
        }
    }

    /** Whole megabytes for the message, e.g. 20 MB -> «۲۰»; fractional caps are rounded up. */
    private fun formatMegabytes(bytes: Long): String {
        val mb = (bytes + 1024 * 1024 - 1) / (1024 * 1024)
        return mb.toString().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
    }

    /**
     * Builds a display/storage name from an untrusted [displayName].
     *
     * Only the last path segment is kept, control characters and reserved name characters are
     * removed, an existing extension is replaced by the one implied by [mime], and the result is
     * capped at [MAX_FILE_NAME_CHARS]. [id] is the fallback when nothing usable is left.
     */
    fun safeFileName(displayName: String?, mime: String, id: String): String {
        val extension = extensionFor(mime)
        val lastSegment = displayName.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
        val cleaned = lastSegment
            .filterNot { it.isISOControl() }
            .map { if (it in illegalNameChars) '_' else it }
            .joinToString("")
            .trim()
            .trimStart('.')
        val withoutExtension = cleaned.replace(existingExtension, "")
        val base = withoutExtension.ifBlank { id }
        val maxBase = (MAX_FILE_NAME_CHARS - extension.length).coerceAtLeast(1)
        val truncated = base.take(maxBase).trimEnd('.', ' ').ifBlank { id.take(maxBase) }
        return truncated + extension
    }

    /** Aliases some content providers report instead of the registered MIME type. */
    private val mimeAliases = mapOf(
        "image/jpg" to "image/jpeg",
        "image/pjpeg" to "image/jpeg",
        "image/x-png" to "image/png",
    )

    /**
     * Canonical form of [mime]: parameters dropped, trimmed, lowercased and aliases folded onto
     * the registered name. Several providers report a JPEG as `image/jpg`; without folding it,
     * the picker would classify the file as [AttachmentRef.Kind.Other] and reject it, so the
     * model would never see the image.
     */
    fun normalize(mime: String): String {
        val base = mime.substringBefore(';').trim().lowercase(Locale.US)
        return mimeAliases[base] ?: base
    }

    private fun extensionFor(mime: String): String = when (normalize(mime)) {
        "image/png" -> ".png"
        "image/jpeg" -> ".jpg"
        "image/webp" -> ".webp"
        "image/gif" -> ".gif"
        "text/plain" -> ".txt"
        "application/json" -> ".json"
        "text/markdown" -> ".md"
        "text/csv" -> ".csv"
        "application/xml" -> ".xml"
        else -> ""
    }
}

/**
 * Private on-disk store for chat attachments, confined to [rootDir].
 *
 * Layout: `<root>/<id>/<safeFileName>` plus a small `meta.json` sidecar per attachment. Writes go
 * through a temporary file and a rename, so a crash never leaves a half-written attachment under
 * its final name. No Android types are used: callers hand in an [InputStream] plus the display name
 * and mime type they got from the ContentResolver.
 */
class AttachmentStore(
    private val rootDir: File,
    /**
     * Largest image accepted by [save] and returned by [readBytes]. Defaults to
     * [AttachmentPolicy.MAX_IMAGE_BYTES]; the app passes the configured
     * [SystemLimits.ATTACHMENT_MAX_IMAGE_MB] so a 20 MB photo can be stored and then downscaled
     * before it is sent to the model.
     */
    private val maxImageBytes: Long = AttachmentPolicy.MAX_IMAGE_BYTES,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Resolves [id] to the content file, or null when the id is malformed, unknown, or would point
     * outside [rootDir] (the canonical path check also defeats symlink tricks).
     */
    fun resolve(id: String): File? {
        if (!ID_PATTERN.matches(id)) return null
        return runCatching {
            val root = rootDir.canonicalFile
            val dir = File(root, id).canonicalFile
            if (!dir.isDirectory || !inside(root, dir)) return@runCatching null
            val expected = readMeta(dir)?.fileName
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.name != META_FILE && !it.name.startsWith(TEMP_PREFIX) }
                .firstOrNull { it.name == expected }
                ?: dir.listFiles().orEmpty()
                    .firstOrNull { it.isFile && it.name != META_FILE && !it.name.startsWith(TEMP_PREFIX) }
                ?.canonicalFile
                ?.takeIf { inside(root, it) }
        }.getOrNull()
    }

    /**
     * Reads [input] (at most the configured limit + 1 bytes), validates [mimeType] and persists the
     * content atomically. The caller keeps ownership of [input] (this never closes it).
     *
     * [maxImageBytes] is the acceptance cap for an image; it defaults to the store's configured
     * cap and is only lowered by a caller that read the setting later than the store was built.
     *
     * A missing [mimeType] falls back to `application/octet-stream`, which is intentionally
     * rejected: only the mime types allowed by [AttachmentPolicy] can be stored.
     */
    suspend fun save(
        input: InputStream,
        displayName: String?,
        mimeType: String?,
        maxImageBytes: Long = this.maxImageBytes,
    ): Outcome<AttachmentRef> =
        withContext(Dispatchers.IO) {
            require(maxImageBytes > 0) { "maxImageBytes must be positive" }
            // Stored canonical: the runtime input mapping and the provider wire format compare
            // exact MIME strings, so `IMAGE/PNG` or `image/jpg` must not survive to disk.
            val mime = AttachmentPolicy.normalize(mimeType?.trim().orEmpty().ifEmpty { DEFAULT_MIME })
            val kind = AttachmentPolicy.kindOf(mime)
            AttachmentPolicy.validate(mime, 0L, maxImageBytes)?.let {
                return@withContext Outcome.Err(AppError.Unknown(it))
            }
            val cap = when (kind) {
                AttachmentRef.Kind.Image -> maxImageBytes
                AttachmentRef.Kind.Text -> AttachmentPolicy.MAX_TEXT_BYTES
                AttachmentRef.Kind.Other -> 0L
            }
            val bytes = try {
                readCapped(input, cap)
            } catch (e: Exception) {
                return@withContext Outcome.Err(AppError.Unknown("خواندن فایل پیوست ممکن نبود."))
            } ?: return@withContext Outcome.Err(
                AppError.Unknown(
                    AttachmentPolicy.validate(mime, cap + 1, maxImageBytes) ?: "حجم فایل بیش از حد مجاز است.",
                ),
            )
            AttachmentPolicy.validate(mime, bytes.size.toLong(), maxImageBytes)?.let {
                return@withContext Outcome.Err(AppError.Unknown(it))
            }
            if (!rootDir.isDirectory && !rootDir.mkdirs()) {
                return@withContext Outcome.Err(AppError.Unknown("ذخیره‌سازی پیوست‌ها در دسترس نیست."))
            }

            val id = UUID.randomUUID().toString()
            val fileName = AttachmentPolicy.safeFileName(displayName, mime, id)
                .let { if (it == META_FILE || it.startsWith(TEMP_PREFIX)) "file-$it" else it }
            val dir = File(rootDir, id)
            if (!dir.mkdirs() && !dir.isDirectory) {
                return@withContext Outcome.Err(AppError.Unknown("ذخیره‌سازی پیوست‌ها در دسترس نیست."))
            }
            try {
                val target = File(dir, fileName)
                writeAtomically(target, bytes)
                val meta = buildJsonObject {
                    put("fileName", fileName)
                    put("mimeType", mime)
                    put("sizeBytes", bytes.size.toLong())
                }
                writeAtomically(File(dir, META_FILE), meta.toString().toByteArray(Charsets.UTF_8))
                Outcome.Ok(
                    AttachmentRef(
                        id = id,
                        fileName = fileName,
                        mimeType = mime,
                        sizeBytes = bytes.size.toLong(),
                        localPath = target.canonicalPath,
                        kind = kind,
                    ),
                )
            } catch (e: Exception) {
                runCatching { dir.deleteRecursively() }
                Outcome.Err(AppError.Unknown("ذخیرهٔ پیوست ممکن نبود."))
            }
        }

    /** Reads at most [maxChars] characters of a text attachment. */
    fun readText(ref: AttachmentRef, maxChars: Int = 20_000): Outcome<String> {
        require(maxChars >= 0) { "maxChars must be >= 0" }
        if (AttachmentPolicy.kindOf(ref.mimeType) != AttachmentRef.Kind.Text) {
            return Outcome.Err(AppError.Unknown("این فایل متنی نیست."))
        }
        val file = resolve(ref.id) ?: return Outcome.Err(AppError.Unknown("فایل پیوست پیدا نشد."))
        return runCatching {
            val text = StringBuilder()
            file.reader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (text.length < maxChars) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, maxChars - text.length))
                    if (read < 0) break
                    text.append(buffer, 0, read)
                }
            }
            Outcome.Ok(text.toString())
        }.getOrElse { Outcome.Err(AppError.Unknown("خواندن فایل متنی ممکن نبود.")) }
    }

    /**
     * Raw bytes of [ref], or null when the file is gone, outside the root, or over the size cap.
     * [maxImageBytes] defaults to the store's configured cap.
     */
    fun readBytes(ref: AttachmentRef, maxImageBytes: Long = this.maxImageBytes): ByteArray? {
        val file = resolve(ref.id) ?: return null
        val max = when (AttachmentPolicy.kindOf(ref.mimeType)) {
            AttachmentRef.Kind.Image -> maxImageBytes
            AttachmentRef.Kind.Text -> AttachmentPolicy.MAX_TEXT_BYTES
            AttachmentRef.Kind.Other -> maxImageBytes
        }
        if (file.length() > max) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    /** Short Persian summary for a chip, e.g. «عکس: cat.png (۱۲۳ KB)». */
    fun metadata(ref: AttachmentRef): String {
        val label = when (ref.kind) {
            AttachmentRef.Kind.Image -> "عکس"
            AttachmentRef.Kind.Text -> "متن"
            AttachmentRef.Kind.Other -> "فایل"
        }
        return "$label: ${ref.fileName} (${formatSize(ref.sizeBytes)})"
    }

    /** Removes the attachment directory; refs that do not point inside [rootDir] are ignored. */
    fun delete(ref: AttachmentRef) {
        if (!ID_PATTERN.matches(ref.id)) return
        runCatching {
            val root = rootDir.canonicalFile
            val dir = File(root, ref.id).canonicalFile
            if (inside(root, dir)) dir.deleteRecursively()
        }
    }

    /** Best-effort listing of persisted attachments, rebuilt from the metadata files on disk. */
    fun list(): List<AttachmentRef> = runCatching {
        val root = rootDir.canonicalFile
        root.listFiles().orEmpty()
            .filter { it.isDirectory && ID_PATTERN.matches(it.name) }
            .mapNotNull { dir -> runCatching { readRef(root, dir) }.getOrNull() }
            .sortedBy { it.fileName }
    }.getOrDefault(emptyList())

    private fun readRef(root: File, dir: File): AttachmentRef? {
        val meta = readMeta(dir) ?: return null
        val content = File(dir, meta.fileName).canonicalFile
        if (!content.isFile || !inside(root, content)) return null
        return AttachmentRef(
            id = dir.name,
            fileName = meta.fileName,
            mimeType = meta.mimeType,
            sizeBytes = content.length(),
            localPath = content.path,
            kind = AttachmentPolicy.kindOf(meta.mimeType),
        )
    }

    private fun readMeta(dir: File): Meta? {
        val file = File(dir, META_FILE)
        if (!file.isFile) return null
        return runCatching {
            val node = json.parseToJsonElement(file.readText()).jsonObject
            Meta(
                fileName = node["fileName"]?.jsonPrimitive?.contentOrNull ?: return null,
                mimeType = node["mimeType"]?.jsonPrimitive?.contentOrNull ?: return null,
                sizeBytes = node["sizeBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }.getOrNull()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, TEMP_PREFIX + target.name)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    /**
     * Reads at most [cap] + 1 bytes so an oversized stream is detected without buffering it whole.
     * Returns null as soon as the limit is crossed.
     */
    private fun readCapped(input: InputStream, cap: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        var zeroReads = 0
        while (true) {
            val remaining = cap + 1 - total
            if (remaining <= 0) return null
            val max = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, max)
            if (read < 0) break
            if (read == 0) {
                // A well-behaved stream never returns 0 for a positive request; bail instead of spinning.
                if (++zeroReads > 3) break
                continue
            }
            zeroReads = 0
            total += read
            if (total > cap) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun inside(root: File, file: File): Boolean =
        file.path != root.path && file.path.startsWith(root.path + File.separator)

    private fun formatSize(bytes: Long): String {
        val text = when {
            bytes < 1024 -> "$bytes بایت"
            bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
        return text.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
    }

    private data class Meta(val fileName: String, val mimeType: String, val sizeBytes: Long)

    private companion object {
        const val META_FILE = "meta.json"
        const val TEMP_PREFIX = ".tmp-"
        const val DEFAULT_MIME = "application/octet-stream"
        val ID_PATTERN = Regex("^[a-f0-9-]{36}$")
    }
}
