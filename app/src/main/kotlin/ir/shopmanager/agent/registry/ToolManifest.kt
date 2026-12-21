package ir.shopmanager.agent.registry

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import kotlinx.serialization.json.JsonObject

/** Where a tool comes from: code shipped with the app, an MCP server, or a plugin bundle. */
enum class ToolKind { Local, Mcp, Plugin }

/** Runtime a tool is allowed to execute on. Local mode runs on Android; remote mode runs on the server. */
enum class Target { Android, Server }

/**
 * Declarative metadata for one tool. The registry keeps it next to the executable [AgentTool],
 * so timeout, approval, permissions and output limits are read from data instead of being
 * guessed from what the model asked for.
 */
data class ToolManifest(
    val id: String,
    val titleFa: String,
    val description: String,
    val kind: ToolKind,
    val source: String,
    val version: String = "1.0.0",
    val risk: RiskLevel,
    val requiresApproval: Boolean = risk != RiskLevel.Low,
    val inputSchema: JsonObject,
    val outputSchema: JsonObject? = null,
    val permissions: List<String> = emptyList(),
    val timeoutMs: Long = 15_000,
    val maxOutputBytes: Int = 32_768,
    val idempotent: Boolean = false,
    val mutating: Boolean = false,
    val executionTargets: Set<Target> = setOf(Target.Android),
) {
    init {
        require(id.isNotBlank()) { "manifest id must not be blank" }
        require(timeoutMs > 0) { "timeoutMs must be positive" }
        require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }
    }
}

/**
 * Builds a manifest for this tool. Everything the tool already knows (identity, description,
 * risk, input schema) is derived from it; metadata the tool cannot know (Persian title, origin,
 * permissions) is supplied by the caller.
 */
fun AgentTool.toManifest(
    id: String = name,
    titleFa: String = name,
    kind: ToolKind = ToolKind.Local,
    source: String = "builtin",
    version: String = "1.0.0",
    permissions: List<String> = emptyList(),
    timeoutMs: Long = 15_000,
    maxOutputBytes: Int = 32_768,
    idempotent: Boolean = false,
    mutating: Boolean = false,
    executionTargets: Set<Target> = setOf(Target.Android),
    outputSchema: JsonObject? = null,
    description: String = this.description,
): ToolManifest {
    // Resolve `this` once; default arguments may not reliably see the extension receiver.
    val tool = this
    return ToolManifest(
        id = id,
        titleFa = titleFa,
        description = description,
        kind = kind,
        source = source,
        version = version,
        risk = tool.risk,
        inputSchema = tool.parameters,
        outputSchema = outputSchema,
        permissions = permissions,
        timeoutMs = timeoutMs,
        maxOutputBytes = maxOutputBytes,
        idempotent = idempotent,
        mutating = mutating,
        executionTargets = executionTargets,
    )
}
