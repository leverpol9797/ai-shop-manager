package ir.shopmanager.agent.mcp

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Identity of the MCP server, as returned by the `initialize` handshake. */
data class McpServerInfo(
    val name: String,
    val version: String,
    val protocolVersion: String,
)

/**
 * One tool advertised by an MCP server.
 * [inputSchema] is the server's JSON Schema for the arguments, kept untouched.
 */
data class McpToolInfo(
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val inputSchema: JsonObject,
)

/** Result of `tools/call`: the text content joined for the model plus the server's error flag. */
data class McpCallResult(
    val contentText: String,
    val isError: Boolean,
    val structured: JsonElement? = null,
)
