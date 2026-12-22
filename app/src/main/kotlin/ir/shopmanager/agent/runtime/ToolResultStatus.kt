package ir.shopmanager.agent.runtime

import cc.noharry.agent.ItemStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Whether one finished tool call actually succeeded, for `TurnUpdate.ToolFinished.ok`.
 *
 * The KMP runtime adapter derived the green card from [ItemStatus.COMPLETED] alone. That status
 * only says the item finished: the runtime maps a provider result with `success = false` to
 * [ItemStatus.FAILED] (ToolDispatcher.settleCallResult), and denials, timeouts and exceptions
 * also settle as FAILED. But a replayed `ToolResult` event with no recorded status decodes as
 * COMPLETED (SessionEventCodec), even when its output is a runtime error payload such as
 * `{"ok":false,"code":"TOOL_TIMEOUT",...}`. The local harness uses `!result.isError`
 * (AgentLoop.kt), so the two engines can disagree on the same tool result.
 *
 * The pinned runtime commit exposes no success/error flag on `SessionItem.ToolCall` (it carries
 * only `output` and `status`), so the decision falls back to the status and, when the status is
 * COMPLETED, to the runtime's own error envelope in the output.
 *
 * @param success the provider's success flag, when the caller has one; it wins over everything.
 * @param status the item status reported by the runtime.
 * @param output the raw tool output, used only to recognise a runtime error envelope.
 */
fun toolResultSucceeded(success: Boolean?, status: ItemStatus, output: String? = null): Boolean {
    if (success != null) return success
    if (status != ItemStatus.COMPLETED) return false
    return !output.isRuntimeErrorEnvelope()
}

/**
 * True for the JSON the runtime writes for its own failures (`errorJson`, denied approvals,
 * interrupted tools): a top-level `"ok": false`. Ordinary tool output is wrapped by
 * [ShopToolProvider] as `{"content": ...}`, so a nested `ok` never counts.
 */
private fun String?.isRuntimeErrorEnvelope(): Boolean {
    if (this.isNullOrBlank()) return false
    val obj = runCatching { Json.parseToJsonElement(this).jsonObject }.getOrNull() ?: return false
    return obj["ok"]?.jsonPrimitive?.booleanOrNull == false
}
