package ir.shopmanager.agent.registry

import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/**
 * One lifecycle point of a tool call, delivered to every hook in the chain.
 * [name] is the manifest id of the tool, [argsJson] is exactly what the agent asked to run.
 */
sealed interface ToolHookEvent {
    val name: String
    val argsJson: JsonObject

    /** Fired before the tool body runs; a hook may block the call here. */
    data class BeforeTool(override val name: String, override val argsJson: JsonObject) : ToolHookEvent

    /** Fired after the tool returned a non-error result. */
    data class AfterTool(
        override val name: String,
        override val argsJson: JsonObject,
        val result: ToolResult,
        val durationMs: Long,
    ) : ToolHookEvent

    /** Fired after the tool returned an error result, timed out, or threw. */
    data class ToolFailed(
        override val name: String,
        override val argsJson: JsonObject,
        val error: String,
    ) : ToolHookEvent
}

/**
 * What a hook wants the registry to do next.
 * [Block] stops the call with a Persian reason that is shown to the agent and the user.
 * [ReplaceResult] swaps in a result without running the tool (before) or in place of its output (after).
 */
sealed interface HookDecision {
    data object Continue : HookDecision
    data class Block(val reasonFa: String) : HookDecision
    data class ReplaceResult(val result: ToolResult) : HookDecision
}

/** A single extension point. Hooks must be fast; the chain enforces [HookChain]'s per-hook timeout. */
fun interface ToolHook {
    suspend fun onEvent(event: ToolHookEvent): HookDecision
}

/**
 * Runs hooks in order and stops at the first non-[HookDecision.Continue] decision.
 *
 * Fail-closed: if a hook throws or exceeds [perHookTimeoutMs], the call is blocked with a
 * Persian reason instead of being allowed through. Hooks are untrusted extension code, so a
 * broken hook must never widen what the agent can do.
 */
class HookChain(
    private val hooks: List<ToolHook> = emptyList(),
    private val perHookTimeoutMs: Long = 5_000,
    private val logger: AppLogger? = null,
) {
    init {
        require(perHookTimeoutMs > 0) { "perHookTimeoutMs must be positive" }
    }

    /** Dispatches a [ToolHookEvent.BeforeTool] event through the chain. */
    suspend fun before(name: String, argsJson: JsonObject): HookDecision =
        dispatch(ToolHookEvent.BeforeTool(name, argsJson))

    /**
     * Dispatches [ToolHookEvent.AfterTool] for a successful result or
     * [ToolHookEvent.ToolFailed] for an error result, so hooks see failures too.
     */
    suspend fun after(name: String, argsJson: JsonObject, result: ToolResult, durationMs: Long): HookDecision {
        val event = if (result.isError) {
            ToolHookEvent.ToolFailed(name, argsJson, result.content)
        } else {
            ToolHookEvent.AfterTool(name, argsJson, result, durationMs)
        }
        return dispatch(event)
    }

    private suspend fun dispatch(event: ToolHookEvent): HookDecision {
        for (hook in hooks) {
            val decision = try {
                withTimeout(perHookTimeoutMs) { hook.onEvent(event) }
            } catch (e: TimeoutCancellationException) {
                logger?.w(TAG, "hook timeout on ${event.name} after ${perHookTimeoutMs}ms")
                return HookDecision.Block(
                    "زمان اجرای قلاب ابزار («${event.name}») بیش از ${perHookTimeoutMs} میلی‌ثانیه شد؛ برای امنیت، اجرای ابزار متوقف شد.",
                )
            } catch (e: CancellationException) {
                // Keep genuine caller cancellation propagating; a hook that cancels itself is fail-closed.
                if (!currentCoroutineContext().isActive) throw e
                logger?.e(TAG, "hook cancelled itself on ${event.name}", e)
                return HookDecision.Block(
                    "قلاب ابزار («${event.name}») اجرای خود را لغو کرد؛ برای امنیت، اجرای ابزار متوقف شد.",
                )
            } catch (e: Exception) {
                logger?.e(TAG, "hook failure on ${event.name}", e)
                return HookDecision.Block(
                    "خطا در قلاب ابزار («${event.name}»): ${e.message ?: "خطای نامشخص"}؛ برای امنیت، اجرای ابزار متوقف شد.",
                )
            }
            when (decision) {
                HookDecision.Continue -> Unit
                is HookDecision.Block -> {
                    logger?.w(TAG, "hook blocked ${event.name}: ${decision.reasonFa}")
                    return decision
                }
                is HookDecision.ReplaceResult -> {
                    logger?.i(TAG, "hook replaced result of ${event.name}")
                    return decision
                }
            }
        }
        return HookDecision.Continue
    }

    private companion object {
        const val TAG = "ToolHooks"
    }
}
