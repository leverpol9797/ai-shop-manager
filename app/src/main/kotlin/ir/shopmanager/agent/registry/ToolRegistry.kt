package ir.shopmanager.agent.registry

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/** A tool together with the metadata that governs how it may run. */
data class RegisteredTool(val tool: AgentTool, val manifest: ToolManifest)

/**
 * Central place where executable tools are registered under a manifest id.
 *
 * [execute] is the only entry point and treats every tool as untrusted:
 * it runs the hook chain, enforces the manifest timeout, caps the output size
 * and converts every failure into a [ToolResult] error with a Persian message.
 * It never lets an exception escape to the agent loop.
 */
class ToolRegistry(
    private val hooks: HookChain? = null,
    private val logger: AppLogger? = null,
) {
    private val lock = Any()
    private val tools = LinkedHashMap<String, RegisteredTool>()

    /**
     * Registers [tool] under `manifest.id`. Registration is owner-scoped: a duplicate id from
     * the same [ToolManifest.source] replaces the previous entry with a warning, while a
     * different owner cannot silently override a tool it does not own.
     */
    fun register(tool: AgentTool, manifest: ToolManifest) {
        synchronized(lock) {
            val previous = tools[manifest.id]
            when {
                previous == null -> {
                    tools[manifest.id] = RegisteredTool(tool, manifest)
                    logger?.i(TAG, "registered ${manifest.id} from ${manifest.source}")
                }
                previous.manifest.source == manifest.source -> {
                    tools[manifest.id] = RegisteredTool(tool, manifest)
                    logger?.w(TAG, "duplicate tool id ${manifest.id}; replaced ${previous.manifest.version} with ${manifest.version} from ${manifest.source}")
                }
                else -> {
                    logger?.w(TAG, "rejected ${manifest.id} from ${manifest.source}; already owned by ${previous.manifest.source}")
                }
            }
        }
    }

    /** Removes the tool with [id], if any. */
    fun unregister(id: String) {
        val removed = synchronized(lock) { tools.remove(id) }
        if (removed != null) logger?.i(TAG, "unregistered $id")
    }

    /** Returns the registered tool for [id], or null when nothing is registered. */
    fun get(id: String): RegisteredTool? = synchronized(lock) { tools[id] }

    /** Snapshot of every registered tool in registration order. */
    fun list(): List<RegisteredTool> = synchronized(lock) { tools.values.toList() }

    /**
     * Executes the tool registered under [id] with [args].
     *
     * Flow: before hooks -> tool body under the manifest timeout -> after hooks -> output cap.
     * A blocked or timed-out hook stops the call before the body runs (fail-closed). Any exception
     * from the body becomes an error result; only cancellation of the caller itself propagates.
     */
    suspend fun execute(id: String, args: JsonObject): ToolResult {
        val registered = get(id) ?: run {
            logger?.w(TAG, "execute unknown tool $id")
            return ToolResult("ابزار ناشناخته: $id", true)
        }
        val manifest = registered.manifest
        logger?.i(TAG, "execute ${manifest.id} kind=${manifest.kind} risk=${manifest.risk}")

        hooks?.before(id, args)?.let { decision ->
            when (decision) {
                is HookDecision.Block -> return cap(ToolResult(decision.reasonFa, true), manifest.maxOutputBytes)
                is HookDecision.ReplaceResult -> return cap(decision.result, manifest.maxOutputBytes)
                HookDecision.Continue -> Unit
            }
        }

        val startedNs = System.nanoTime()
        var result: ToolResult = try {
            withTimeout(manifest.timeoutMs) { registered.tool.execute(args) }
        } catch (e: TimeoutCancellationException) {
            logger?.w(TAG, "timeout ${manifest.id} after ${manifest.timeoutMs}ms")
            ToolResult("زمان اجرای ابزار («${manifest.id}») بیش از ${manifest.timeoutMs} میلی‌ثانیه شد و متوقف شد.", true)
        } catch (e: CancellationException) {
            // A cancelled caller must stay cancelled; a tool cancelling itself is reported as an error.
            if (!currentCoroutineContext().isActive) throw e
            ToolResult("اجرای ابزار («${manifest.id}») لغو شد.", true)
        } catch (e: Exception) {
            logger?.e(TAG, "failed ${manifest.id}", e)
            ToolResult("اجرای ابزار («${manifest.id}») با خطا متوقف شد: ${e.message ?: "خطای نامشخص"}", true)
        }
        val durationMs = (System.nanoTime() - startedNs) / 1_000_000

        hooks?.after(id, args, result, durationMs)?.let { decision ->
            when (decision) {
                is HookDecision.Block -> result = ToolResult(decision.reasonFa, true)
                is HookDecision.ReplaceResult -> result = decision.result
                HookDecision.Continue -> Unit
            }
        }

        return cap(result, manifest.maxOutputBytes)
    }

    /**
     * Caps the UTF-8 size of [result] to [maxBytes], keeping whole code points and appending a
     * Persian marker so the agent knows the output was cut instead of silently losing data.
     */
    private fun cap(result: ToolResult, maxBytes: Int): ToolResult {
        val content = result.content
        if (content.toByteArray(Charsets.UTF_8).size <= maxBytes) return result
        val marker = "\n… [خروجی کوتاه شد؛ سقف $maxBytes بایت]"
        val markerBytes = marker.toByteArray(Charsets.UTF_8).size
        val capped = if (markerBytes >= maxBytes) {
            utf8Prefix(marker, maxBytes)
        } else {
            utf8Prefix(content, maxBytes - markerBytes) + marker
        }
        logger?.w(TAG, "output of ${content.toByteArray(Charsets.UTF_8).size} bytes capped to $maxBytes")
        return result.copy(content = capped)
    }

    /** Longest prefix of [text] whose UTF-8 encoding fits in [maxBytes], never splitting a surrogate pair. */
    private fun utf8Prefix(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (text.substring(0, mid).toByteArray(Charsets.UTF_8).size <= maxBytes) low = mid else high = mid - 1
        }
        if (low > 0 && low < text.length && text[low - 1].isHighSurrogate() && text[low].isLowSurrogate()) low--
        return text.substring(0, low)
    }

    private companion object {
        const val TAG = "ToolRegistry"
    }
}
