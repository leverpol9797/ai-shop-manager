package ir.shopmanager.agent

import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.AuditDao
import ir.shopmanager.data.local.AuditEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Writes one audit row per tool call, whichever engine executed it.
 *
 * It is a `fun interface` so tests can pass a lambda instead of a Room DAO. Implementations must
 * never throw: a failing audit write must not fail the tool call it describes.
 */
fun interface AuditRecorder {
    suspend fun record(
        toolName: String,
        risk: RiskLevel?,
        approval: String,
        argsSummary: String,
        status: String,
    )

    companion object {
        /**
         * Approval label for a call dispatched by the KMP runtime: the runtime's own approval
         * policy decided it (nothing for read-only low-risk tools, the user or a remembered
         * session approval otherwise). The tool provider cannot see which one, so it never
         * claims "auto" or "approved".
         */
        const val APPROVAL_RUNTIME: String = "runtime"

        /** Approval label for a call that was denied before it ran. */
        const val APPROVAL_DENIED: String = "denied"

        /** Risk label for a tool name the app does not know. */
        const val UNKNOWN_RISK: String = "Unknown"
    }
}

/**
 * [AuditRecorder] writing to the Room audit table. A null [audit] makes it a no-op, mirroring how
 * the executor treated a missing DAO before. The summary is redacted before it is stored: the
 * audit table documents that it holds no secrets.
 */
class DaoAuditRecorder(
    private val audit: AuditDao?,
    private val actor: String = "agent",
) : AuditRecorder {
    override suspend fun record(
        toolName: String,
        risk: RiskLevel?,
        approval: String,
        argsSummary: String,
        status: String,
    ) {
        val dao = audit ?: return
        runCatching {
            dao.insert(
                AuditEntry(
                    timestamp = System.currentTimeMillis(),
                    actor = actor,
                    action = "tool.execute",
                    toolName = toolName,
                    riskLevel = risk?.name ?: AuditRecorder.UNKNOWN_RISK,
                    approval = approval,
                    argsSummary = AppLogger.redact(argsSummary),
                    resultStatus = status,
                ),
            )
        }
    }
}

/**
 * Compact `key=value` summary of tool arguments for an audit row.
 *
 * Values are truncated to [maxValueChars] so a large payload never lands in the audit table,
 * and an empty object is reported explicitly instead of as an empty string.
 */
fun summarizeToolArgs(args: JsonObject, maxValueChars: Int = 80): String =
    args.entries.joinToString(", ") { (key, value) ->
        // A JSON string is shown as its bare text: `expression=2*3`, not `expression="2*3"`.
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: value.toString()
        "$key=${text.take(maxValueChars)}"
    }.ifBlank { "بدون پارامتر" }
