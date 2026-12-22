package ir.shopmanager.data.local

import ir.shopmanager.agent.mcp.McpAgentTools
import ir.shopmanager.agent.mcp.McpClient
import ir.shopmanager.agent.mcp.McpServerInfo
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/**
 * CRUD over the registered MCP servers plus connection checks.
 *
 * Row data (name, URL, header NAME, status) lives in Room; the header VALUE is a secret and is
 * kept only in [SecretStore] under `mcp_header_<id>`. Every network call builds a fresh
 * [McpClient] and closes it afterwards so a failed server never leaks a connection.
 */
class McpServerRepository(
    private val dao: McpServerDao,
    private val secretStore: SecretStore,
    private val logger: AppLogger? = null,
    /** The live settings flow; the MCP client limits of each connection are read from it. */
    private val settings: Flow<ShopSettings> = flowOf(ShopSettings()),
) {
    val servers: Flow<List<McpServerEntity>> = dao.observeAll()

    /** Inserts a server and, when a header is set, stores its value in the Keystore. Returns the new id. */
    suspend fun add(name: String, url: String, headerName: String?, headerValue: String?): Long {
        val cleanName = name.trim()
        val cleanUrl = url.trim()
        val cleanHeader = headerName?.let(::sanitizeHeaderName)?.takeIf { it.isNotEmpty() }
        val id = dao.insert(
            McpServerEntity(
                name = cleanName,
                url = cleanUrl,
                headerName = cleanHeader,
                enabled = true,
                createdAt = System.currentTimeMillis(),
            ),
        )
        val value = headerValue?.let(SecretStore::sanitize).orEmpty()
        if (cleanHeader != null && value.isNotEmpty()) {
            secretStore.put(headerKey(id), value)
        }
        logger?.i("MCP", "server added id=$id header=${cleanHeader ?: "-"}")
        return id
    }

    /**
     * Updates a server. [headerValue] null keeps the stored secret, blank clears it,
     * anything else replaces it.
     */
    suspend fun update(server: McpServerEntity, name: String, url: String, headerName: String?, headerValue: String?) {
        val cleanHeader = headerName?.let(::sanitizeHeaderName)?.takeIf { it.isNotEmpty() }
        dao.update(server.copy(name = name.trim(), url = url.trim(), headerName = cleanHeader))
        when {
            cleanHeader == null -> secretStore.remove(headerKey(server.id))
            headerValue == null -> Unit
            headerValue.isBlank() -> secretStore.remove(headerKey(server.id))
            else -> secretStore.put(headerKey(server.id), SecretStore.sanitize(headerValue))
        }
    }

    /** Removes the server row and its header secret. */
    suspend fun delete(server: McpServerEntity) {
        dao.delete(server.id)
        secretStore.remove(headerKey(server.id))
        logger?.i("MCP", "server deleted id=${server.id}")
    }

    suspend fun setEnabled(server: McpServerEntity, enabled: Boolean) {
        dao.setEnabled(server.id, enabled)
    }

    /** Handshake only. The result is written back to the row as lastStatus. */
    suspend fun testConnection(server: McpServerEntity): Outcome<McpServerInfo> =
        withClient(server) { client -> client.initialize() }.also { result ->
            dao.updateStatus(server.id, if (result is Outcome.Ok) STATUS_OK else STATUS_ERROR, server.lastToolCount)
        }

    /** Handshake + tools/list, wrapped by [McpAgentTools]. Updates lastStatus and lastToolCount. */
    suspend fun loadTools(server: McpServerEntity): Outcome<List<String>> {
        val result: Outcome<List<String>> = withClient(server) { client ->
            when (val init = client.initialize()) {
                is Outcome.Err -> init
                is Outcome.Ok -> when (val loaded = McpAgentTools(client, serverId(server)).load()) {
                    is Outcome.Err -> loaded
                    is Outcome.Ok -> Outcome.Ok(loaded.value.map { it.name })
                }
            }
        }
        dao.updateStatus(
            server.id,
            if (result is Outcome.Ok) STATUS_OK else STATUS_ERROR,
            (result as? Outcome.Ok)?.value?.size,
        )
        return result
    }

    /** Builds the client (with the Keystore header, if any), runs [block], always closes. */
    private suspend fun <T> withClient(server: McpServerEntity, block: suspend (McpClient) -> Outcome<T>): Outcome<T> {
        val headerName = server.headerName?.takeIf { it.isNotBlank() }
        val headerValue = headerName?.let { secretStore.get(headerKey(server.id)) }
        // One snapshot per client: the limits are fixed for the lifetime of this connection.
        val limits = settings.first()
        val client = McpClient(
            baseUrl = server.url,
            headers = {
                if (headerName != null && !headerValue.isNullOrBlank()) mapOf(headerName to headerValue) else emptyMap()
            },
            logger = logger,
            maxPages = limits.mcpMaxPages,
            maxSseLines = limits.mcpMaxSseLines,
        )
        return try {
            block(client)
        } finally {
            client.close()
        }
    }

    companion object {
        const val STATUS_OK = "ok"
        const val STATUS_ERROR = "error"

        /** Stable id for tool namespacing: `mcp_<row id>`. */
        fun serverId(server: McpServerEntity): String = "mcp_${server.id}"

        fun headerKey(serverId: Long): String = "${SecretStore.MCP_HEADER_PREFIX}$serverId"

        /** Header names are ASCII HTTP tokens: letters, digits and `-` only (no spaces or RTL marks). */
        fun sanitizeHeaderName(raw: String): String =
            raw.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(64)
    }
}
