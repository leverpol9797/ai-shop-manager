package ir.shopmanager.agent.loop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the loop should do after one tool call was recorded. */
sealed interface LoopDecision {
    /** Continue the agent loop. */
    data object Allow : LoopDecision

    /** Stop the agent loop and show [reasonFa] to the user. */
    data class Stop(val reasonFa: String) : LoopDecision
}

/**
 * Detects runaway agent loops: the same tool call repeated over and over, or too many
 * tool calls in a single turn.
 *
 * Arguments are canonicalized before comparison, so `{"a":1,"b":2}` and
 * `{ "b": 2, "a": 1 }` count as the same call. Non-JSON arguments fall back to the
 * trimmed raw string.
 *
 * One instance is meant to live for one agent turn; call [reset] when a new turn starts.
 */
class LoopGuard(
    private val maxIdenticalCalls: Int = 3,
    private val maxTotalCalls: Int = 40,
) {
    private val identicalCounts = mutableMapOf<String, Int>()
    private var totalCalls = 0

    /**
     * Records one tool call and decides whether the loop may continue.
     * A call is stopped when it has been seen [maxIdenticalCalls] times or when
     * [maxTotalCalls] was exceeded.
     */
    fun record(toolName: String, argumentsJson: String): LoopDecision {
        totalCalls++
        val key = toolName + ARGUMENT_SEPARATOR + canonicalize(argumentsJson)
        val count = (identicalCounts[key] ?: 0) + 1
        identicalCounts[key] = count
        if (count >= maxIdenticalCalls) return LoopDecision.Stop(REPEATED_CALL_REASON_FA)
        if (totalCalls > maxTotalCalls) return LoopDecision.Stop(TOTAL_CALLS_REASON_FA)
        return LoopDecision.Allow
    }

    /** Clears all counters, e.g. at the start of a new turn. */
    fun reset() {
        identicalCounts.clear()
        totalCalls = 0
    }

    companion object {
        /** Exact user-facing reason for a repeated identical call. */
        const val REPEATED_CALL_REASON_FA = "فراخوانی تکراری ابزار متوقف شد"

        /** User-facing reason for exceeding the per-turn call budget. */
        const val TOTAL_CALLS_REASON_FA = "سقف تعداد فراخوانی ابزار رد شد"

        private const val ARGUMENT_SEPARATOR = "\u0000"

        /**
         * Normalizes tool arguments: trims, parses valid JSON and re-serializes it with
         * sorted object keys, otherwise returns the trimmed raw string.
         */
        fun canonicalize(argumentsJson: String): String {
            val trimmed = argumentsJson.trim()
            if (trimmed.isEmpty()) return "{}"
            val element = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() ?: return trimmed
            return render(element)
        }

        private fun render(element: JsonElement): String = when (element) {
            is JsonObject -> element.entries
                .sortedBy { it.key }
                .joinToString(separator = ",", prefix = "{", postfix = "}") { (key, value) ->
                    JsonPrimitive(key).toString() + ":" + render(value)
                }
            is JsonArray -> element.joinToString(separator = ",", prefix = "[", postfix = "]") { render(it) }
            else -> element.toString()
        }
    }
}
