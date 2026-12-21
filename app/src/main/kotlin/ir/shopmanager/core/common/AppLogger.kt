package ir.shopmanager.core.common

import android.util.Log
import ir.shopmanager.data.local.AppLogDao
import ir.shopmanager.data.local.AppLogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class LogLevel(val code: String, val labelFa: String) {
    Debug("D", "اشکال‌زدایی"),
    Info("I", "اطلاع"),
    Warn("W", "هشدار"),
    Error("E", "خطا"),
}

/**
 * Writes to Logcat and to the in-app log table. Every message passes through [redact] first,
 * so API keys, WooCommerce keys and Authorization headers can never reach the log.
 */
class AppLogger(
    private val dao: AppLogDao?,
    private val scope: CoroutineScope,
) {
    fun d(tag: String, message: String) = log(LogLevel.Debug, tag, message)
    fun i(tag: String, message: String) = log(LogLevel.Info, tag, message)
    fun w(tag: String, message: String) = log(LogLevel.Warn, tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) =
        log(LogLevel.Error, tag, if (throwable == null) message else "$message\n${throwable::class.simpleName}: ${throwable.message}")

    fun log(level: LogLevel, tag: String, message: String) {
        val clean = redact(message)
        val priority = when (level) {
            LogLevel.Debug -> Log.DEBUG
            LogLevel.Info -> Log.INFO
            LogLevel.Warn -> Log.WARN
            LogLevel.Error -> Log.ERROR
        }
        runCatching { Log.println(priority, tag.take(40), clean) }
        val dao = dao ?: return
        scope.launch {
            runCatching {
                dao.insert(AppLogEntry(timestamp = System.currentTimeMillis(), level = level.code, tag = tag, message = clean))
            }
        }
    }

    companion object {
        private val patterns = listOf(
            Regex("""\b(ck|cs)_[A-Za-z0-9]+""") to "[REDACTED_KEY]",
            Regex("""\bsk-[A-Za-z0-9_\-]{8,}""") to "[REDACTED_KEY]",
            Regex("""(?i)\bbearer\s+[A-Za-z0-9._\-]+""") to "Bearer [REDACTED]",
            Regex("""(?i)\bbasic\s+[A-Za-z0-9+/=]+""") to "Basic [REDACTED]",
            Regex("""(?i)(consumer_key|consumer_secret|api_key|apikey|authorization|token|password)=([^&\s"']+)""") to "$1=[REDACTED]",
            Regex("""(?i)("(?:api_?key|authorization|token|password|secret)"\s*:\s*")[^"]+(")""") to "$1[REDACTED]$2",
        )

        fun redact(text: String): String {
            var out = text
            for ((pattern, replacement) in patterns) {
                out = pattern.replace(out, replacement)
            }
            return out
        }
    }
}
