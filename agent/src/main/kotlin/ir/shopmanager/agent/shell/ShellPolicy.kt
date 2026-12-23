package ir.shopmanager.agent.shell

import java.io.File

/** Outcome of checking one terminal command against [ShellPolicy]. */
sealed interface ShellCheck {
    data object Ok : ShellCheck
    data class Rejected(val reasonFa: String) : ShellCheck
}

/**
 * Allowlist-first policy for the terminal tool. Deny always wins over allow,
 * so putting a dangerous command back into [allowedCommands] can never
 * re-enable it. Arguments are never passed through a shell, but they are still
 * screened for shell metacharacters, and every path-like argument must stay
 * inside the workspace root.
 */
data class ShellPolicy(
    val allowedCommands: Set<String> = DEFAULT_ALLOWED,
    val deniedCommands: Set<String> = DEFAULT_DENIED,
    val timeoutMs: Long = 15_000,
    val maxOutputBytes: Int = 32_768,
    val maxArgs: Int = 24,
) {
    /**
     * Validates against the current working directory as workspace root.
     * Prefer the overload that receives the real workspace root.
     */
    fun validate(command: String, args: List<String>): ShellCheck =
        validate(command, args, File(System.getProperty("user.dir") ?: "."))

    fun validate(command: String, args: List<String>, workspaceRoot: File): ShellCheck {
        if (!SIMPLE_NAME.matches(command)) {
            return ShellCheck.Rejected("نام دستور باید ساده باشد (حروف کوچک انگلیسی، رقم یا _) و بدون مسیر.")
        }
        // Deny wins: a command in deniedCommands is rejected even if it is also allowlisted.
        if (command in deniedCommands) {
            return ShellCheck.Rejected("این دستور به دلایل امنیتی ممنوع است: $command")
        }
        if (command !in allowedCommands) {
            return ShellCheck.Rejected("این دستور در فهرست دستورهای مجاز نیست: $command")
        }
        if (args.size > maxArgs) {
            return ShellCheck.Rejected("تعداد پارامترها بیش از حد مجاز است (حداکثر $maxArgs).")
        }
        val root = try {
            workspaceRoot.canonicalFile
        } catch (e: Exception) {
            return ShellCheck.Rejected("فضای کاری معتبر نیست.")
        }
        val rootPrefix = root.path + File.separator
        for (arg in args) {
            if (arg.length > MAX_ARG_LENGTH) {
                return ShellCheck.Rejected("پارامتر بسیار طولانی است.")
            }
            if (arg.any { it == '\u0000' || it == '\n' || it == '\r' }) {
                return ShellCheck.Rejected("پارامتر شامل نویسهٔ غیرمجاز است.")
            }
            if (METACHARACTERS.any { arg.contains(it) }) {
                return ShellCheck.Rejected("پارامتر شامل نویسهٔ پوسته است و مجاز نیست: $arg")
            }
            // Even an allowlisted binary must not be able to run another program or write
            // files through its own arguments (e.g. `find . -exec rm {} +`).
            if (FORBIDDEN_ARG_PREFIXES.any { arg.startsWith(it) }) {
                return ShellCheck.Rejected("این پارامتر می‌تواند دستور دیگری اجرا کند یا فایل بنویسد: $arg")
            }
            if (looksLikePath(arg)) {
                val candidate = File(arg)
                val resolved = if (candidate.isAbsolute) candidate else File(root, arg)
                val canonical = try {
                    resolved.canonicalFile
                } catch (e: Exception) {
                    return ShellCheck.Rejected("مسیر قابل بررسی نیست: $arg")
                }
                val inside = canonical.path == root.path || canonical.path.startsWith(rootPrefix)
                if (!inside) {
                    return ShellCheck.Rejected("مسیر خارج از فضای کاری مجاز نیست: $arg")
                }
            }
        }
        return ShellCheck.Ok
    }

    companion object {
        private val SIMPLE_NAME = Regex("[a-z0-9_]+")
        private const val MAX_ARG_LENGTH = 1024
        private val METACHARACTERS = listOf(";", "|", "&", "$(", "`", ">", "<", "\n")

        /** find flags that spawn processes or write/delete files. */
        private val FORBIDDEN_ARG_PREFIXES = listOf(
            "-exec", "-ok", "-delete", "-fprint", "-fls",
        )

        /** Read-only commands that make sense inside a small workspace. */
        val DEFAULT_ALLOWED: Set<String> = setOf(
            "ls", "cat", "head", "tail", "wc", "grep", "find", "stat", "du",
            "date", "uname", "id", "pwd", "echo", "printf",
        )

        /** Anything that can spawn a shell, write, delete, or reach the network. */
        val DEFAULT_DENIED: Set<String> = setOf(
            "sh", "bash", "rm", "mv", "cp", "mkdir", "rmdir", "chmod", "chown",
            "curl", "wget", "nc", "telnet", "ssh", "scp", "dd", "mount", "su", "sudo",
            "pm", "am", "settings", "cmd", "kill", "reboot", "python", "python3",
            "node", "perl", "ruby",
        )

        fun default(): ShellPolicy = ShellPolicy()
    }
}

/** True when the argument could name a filesystem path and therefore needs the root check. */
private fun looksLikePath(arg: String): Boolean =
    arg.startsWith("/") || arg.contains('/') || arg == "." || arg == ".."
