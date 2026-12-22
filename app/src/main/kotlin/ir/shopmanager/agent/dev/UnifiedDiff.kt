package ir.shopmanager.agent.dev

/**
 * One unified-diff hunk. [lines] keeps the raw body lines with their leading marker
 * (" " context, "+" added, "-" removed).
 */
data class DiffHunk(
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val lines: List<String>,
)

/** All hunks that belong to one file. [path] is relative and carries no a/ or b/ prefix. */
data class FilePatch(val path: String, val hunks: List<DiffHunk>) {
    /** True when the patch has no added or removed line, so applying it changes nothing. */
    fun isEmpty(): Boolean = hunks.all { hunk -> hunk.lines.none { it.startsWith("+") || it.startsWith("-") } }
}

/**
 * Minimal, dependency-free unified diff support: create a diff, parse it back and apply it
 * with exact context matching. Text is split on '\n' only, so joining the result with '\n'
 * always reproduces the original text exactly (a trailing newline becomes a final empty line).
 * Applying is never fuzzy and never writes anything by itself.
 */
object UnifiedDiff {

    private val HUNK_HEADER = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

    /** Largest LCS table we are willing to allocate; beyond it a hunk replaces the block. */
    private const val MAX_LCS_CELLS = 1_000_000L

    /**
     * Builds a standard unified diff between [oldText] and [newText].
     * Returns an empty string when both texts are equal.
     */
    fun create(oldPath: String, oldText: String, newText: String, context: Int = 3): String {
        require(context >= 0) { "context must not be negative" }
        val oldLines = splitLines(oldText)
        val newLines = splitLines(newText)
        if (oldLines == newLines) return ""
        val hunks = buildHunks(diffOps(oldLines, newLines), context)
        if (hunks.isEmpty()) return ""
        val path = displayPath(oldPath)
        return buildString {
            append("--- a/").append(path).append('\n')
            append("+++ b/").append(path).append('\n')
            for (hunk in hunks) {
                append("@@ -").append(formatRange(hunk.oldStart, hunk.oldCount))
                    .append(" +").append(formatRange(hunk.newStart, hunk.newCount))
                    .append(" @@\n")
                for (line in hunk.lines) append(line).append('\n')
            }
        }
    }

    /**
     * Tolerant parser: file headers and unknown lines (index, mode, git headers) are skipped,
     * a hunk must start with a valid @@ header and its body must match the counts in it.
     */
    fun parse(diff: String): Result<List<FilePatch>> = runCatching {
        if (diff.isBlank()) return@runCatching emptyList()
        val lines = diff.split('\n').map { it.removeSuffix("\r") }
        val patches = mutableListOf<FilePatch>()
        val hunks = mutableListOf<DiffHunk>()
        var path: String? = null

        fun flush() {
            if (hunks.isNotEmpty()) {
                patches += FilePatch(path ?: "", hunks.toList())
                hunks.clear()
            }
            path = null
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("--- ")) {
                flush()
                path = headerPath(line.removePrefix("--- "))
                i++
            } else if (line.startsWith("+++ ")) {
                path = headerPath(line.removePrefix("+++ ")) ?: path
                i++
            } else if (line.startsWith("@@")) {
                val match = HUNK_HEADER.find(line)
                    ?: throw IllegalArgumentException("سرصفحهٔ تکه نامعتبر است: ${line.take(60)}")
                val oldStart = match.groupValues[1].toInt()
                val oldCount = match.groupValues[2].ifEmpty { "1" }.toInt()
                val newStart = match.groupValues[3].toInt()
                val newCount = match.groupValues[4].ifEmpty { "1" }.toInt()
                var oldSeen = 0
                var newSeen = 0
                val body = mutableListOf<String>()
                var j = i + 1
                while (j < lines.size && (oldSeen < oldCount || newSeen < newCount)) {
                    val raw = lines[j]
                    when {
                        raw.startsWith(" ") -> {
                            body += raw
                            oldSeen++
                            newSeen++
                            j++
                        }
                        raw.startsWith("+") -> {
                            body += raw
                            newSeen++
                            j++
                        }
                        raw.startsWith("-") -> {
                            body += raw
                            oldSeen++
                            j++
                        }
                        raw.startsWith("\\") -> j++ // "\ No newline at end of file"
                        else -> break
                    }
                }
                while (j < lines.size && lines[j].startsWith("\\")) j++
                if (oldSeen != oldCount || newSeen != newCount) {
                    throw IllegalArgumentException(
                        "شمارش خطوط تکه با سرصفحه هم‌خوانی ندارد: سرصفحه $oldCount/$newCount اما بدنه $oldSeen/$newSeen.",
                    )
                }
                hunks += DiffHunk(oldStart, oldCount, newStart, newCount, body)
                i = j
            } else {
                i++
            }
        }
        flush()
        patches
    }

    /**
     * Applies [patch] to [oldText] with exact context matching. Any mismatch fails the whole
     * patch: there is no fuzzy matching and no partial result.
     */
    fun apply(oldText: String, patch: FilePatch): Result<String> = runCatching {
        val oldLines = splitLines(oldText)
        val out = mutableListOf<String>()
        var cursor = 0
        patch.hunks.forEachIndexed { index, hunk ->
            if (hunk.oldStart < 0 || hunk.oldCount < 0 || hunk.newCount < 0) {
                throw IllegalArgumentException("تکهٔ ${index + 1} شمارش خطوط نامعتبر دارد.")
            }
            // For a zero-count hunk the header number is the line after which to insert.
            val pos = if (hunk.oldCount == 0) hunk.oldStart else hunk.oldStart - 1
            if (pos < cursor || pos > oldLines.size) {
                throw IllegalArgumentException("تکهٔ ${index + 1} خارج از محدودهٔ فایل است.")
            }
            for (k in cursor until pos) out += oldLines[k]
            cursor = pos
            var oldSeen = 0
            var newSeen = 0
            for (raw in hunk.lines) {
                val prefix = raw.firstOrNull()
                val content = if (raw.isEmpty()) "" else raw.substring(1)
                when (prefix) {
                    ' ' -> {
                        val actual = oldLines.getOrNull(cursor)
                        if (actual != content) mismatch(index, cursor + 1, content, actual)
                        out += content
                        cursor++
                        oldSeen++
                        newSeen++
                    }
                    '-' -> {
                        val actual = oldLines.getOrNull(cursor)
                        if (actual != content) mismatch(index, cursor + 1, content, actual)
                        cursor++
                        oldSeen++
                    }
                    '+' -> {
                        out += content
                        newSeen++
                    }
                    '\\' -> Unit
                    else -> throw IllegalArgumentException("خط نامعتبر در تکهٔ ${index + 1}: ${raw.take(60)}")
                }
            }
            if (oldSeen != hunk.oldCount || newSeen != hunk.newCount) {
                throw IllegalArgumentException(
                    "شمارش خطوط تکهٔ ${index + 1} با سرصفحه هم‌خوانی ندارد: سرصفحه ${hunk.oldCount}/${hunk.newCount} اما بدنه $oldSeen/$newSeen.",
                )
            }
        }
        for (k in cursor until oldLines.size) out += oldLines[k]
        out.joinToString("\n")
    }

    private fun mismatch(index: Int, lineNumber: Int, expected: String, actual: String?): Nothing =
        throw IllegalArgumentException(
            "تکهٔ ${index + 1} با محتوای فایل هم‌خوانی ندارد: خط $lineNumber انتظار «${expected.take(60)}» داشت اما «${(actual ?: "پایان فایل").take(60)}» بود.",
        )

    private fun splitLines(text: String): List<String> = text.split('\n')

    private fun displayPath(path: String): String =
        path.replace('\\', '/').trimStart('/').removePrefix("./")

    private fun formatRange(start: Int, count: Int): String {
        // With a zero count the header names the line before the insertion point.
        val s = if (count == 0) start - 1 else start
        return if (count == 1) "$s" else "$s,$count"
    }

    private fun headerPath(raw: String): String? {
        val value = raw.substringBefore('\t').trim()
        if (value.isEmpty() || value == "/dev/null") return null
        val unquoted = value.removeSurrounding("\"")
        return when {
            unquoted.startsWith("a/") || unquoted.startsWith("b/") -> unquoted.substring(2)
            else -> unquoted
        }
    }

    // --- line diff ---------------------------------------------------------------------

    private sealed interface Op {
        data class Equal(val line: String) : Op
        data class Delete(val line: String) : Op
        data class Insert(val line: String) : Op
    }

    private fun diffOps(a: List<String>, b: List<String>): List<Op> {
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size
        var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--
            endB--
        }
        val ops = mutableListOf<Op>()
        for (k in 0 until start) ops += Op.Equal(a[k])
        ops += lcsOps(a.subList(start, endA), b.subList(start, endB))
        for (k in endA until a.size) ops += Op.Equal(a[k])
        return ops
    }

    private fun lcsOps(a: List<String>, b: List<String>): List<Op> {
        val n = a.size
        val m = b.size
        if (n == 0) return b.map { Op.Insert(it) }
        if (m == 0) return a.map { Op.Delete(it) }
        if (n.toLong() * m > MAX_LCS_CELLS) return a.map { Op.Delete(it) } + b.map { Op.Insert(it) }
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val ops = mutableListOf<Op>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> {
                    ops += Op.Equal(a[i])
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    ops += Op.Delete(a[i])
                    i++
                }
                else -> {
                    ops += Op.Insert(b[j])
                    j++
                }
            }
        }
        while (i < n) {
            ops += Op.Delete(a[i])
            i++
        }
        while (j < m) {
            ops += Op.Insert(b[j])
            j++
        }
        return ops
    }

    private fun buildHunks(ops: List<Op>, context: Int): List<DiffHunk> {
        val changeIdx = ops.indices.filter { ops[it] !is Op.Equal }
        if (changeIdx.isEmpty()) return emptyList()
        val groups = mutableListOf<IntRange>()
        var groupStart = changeIdx[0]
        var groupEnd = changeIdx[0]
        for (idx in changeIdx.drop(1)) {
            if (idx - groupEnd <= context * 2 + 1) {
                groupEnd = idx
            } else {
                groups += groupStart..groupEnd
                groupStart = idx
                groupEnd = idx
            }
        }
        groups += groupStart..groupEnd

        val result = mutableListOf<DiffHunk>()
        for (group in groups) {
            val from = maxOf(0, group.first - context)
            val to = minOf(ops.size - 1, group.last + context)
            var oldStart = 1
            var newStart = 1
            for (k in 0 until from) {
                when (ops[k]) {
                    is Op.Equal -> {
                        oldStart++
                        newStart++
                    }
                    is Op.Delete -> oldStart++
                    is Op.Insert -> newStart++
                }
            }
            var oldCount = 0
            var newCount = 0
            val lines = mutableListOf<String>()
            for (k in from..to) {
                when (val op = ops[k]) {
                    is Op.Equal -> {
                        lines += " " + op.line
                        oldCount++
                        newCount++
                    }
                    is Op.Delete -> {
                        lines += "-" + op.line
                        oldCount++
                    }
                    is Op.Insert -> {
                        lines += "+" + op.line
                        newCount++
                    }
                }
            }
            result += DiffHunk(oldStart, oldCount, newStart, newCount, lines)
        }
        return result
    }
}
