package ir.shopmanager.data.local

import ir.shopmanager.core.common.Outcome

/**
 * Connection contract of an MCP server, as the data layer needs it.
 *
 * The concrete client (and the agent tools built on it) live in the agent layer, which already
 * depends on this package; defining the shape here keeps the dependency one-way (agent -> data)
 * instead of letting the data layer import the agent implementation.
 */
interface McpConnection : AutoCloseable {
    /** MCP handshake with the server; returns its self-description. */
    suspend fun initialize(): Outcome<McpServerSummary>

    /** Names of the tools the server lists, in its own order. */
    suspend fun toolNames(): List<String>
}

/** What an MCP server says about itself after the handshake. */
data class McpServerSummary(
    val name: String = "",
    val version: String = "",
    val protocolVersion: String = "",
)

/** Builds one short-lived connection for a server row (header secret already resolved). */
fun interface McpConnectionFactory {
    fun connect(server: McpServerEntity, headerValue: String?): McpConnection
}
