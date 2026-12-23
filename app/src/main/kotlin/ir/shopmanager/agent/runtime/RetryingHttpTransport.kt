package ir.shopmanager.agent.runtime

import cc.noharry.agent.transport.HttpEvent
import cc.noharry.agent.transport.HttpRequest
import cc.noharry.agent.transport.HttpResponse
import cc.noharry.agent.transport.HttpTransport
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * [HttpTransport] for the KMP runtime's model client, backed by one OkHttp client that keeps
 * connection retries on.
 *
 * The runtime's own JVM transport disables `retryOnConnectionFailure` for model calls, so a
 * pooled keep-alive connection that the peer already closed fails the whole turn at once
 * (`PROVIDER_TRANSPORT_FAILED`) even though the next attempt succeeds. That is the common case
 * with a local relay on 127.0.0.1. The body is already in memory, so it is handed over as a
 * replayable body: OkHttp retries only when no response was received, never after one.
 */
class RetryingHttpTransport(
    private val client: OkHttpClient = defaultClient,
) : HttpTransport {

    override val supportsStreaming: Boolean = true

    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        client.newCall(request.toOkHttpRequest()).execute().use { response ->
            HttpResponse(
                statusCode = response.code,
                headers = response.headers.toMultimap(),
                body = response.body?.bytes() ?: ByteArray(0),
            )
        }
    }

    override fun stream(request: HttpRequest): Flow<HttpEvent> = flow {
        client.newCall(request.toOkHttpRequest()).execute().use { response ->
            emit(HttpEvent.Response(response.code, response.headers.toMultimap()))
            val source = response.body?.source() ?: return@use
            val buffer = okio.Buffer()
            while (source.read(buffer, STREAM_CHUNK_SIZE) != -1L) {
                val bytes = buffer.readByteArray()
                if (bytes.isNotEmpty()) emit(HttpEvent.Data(bytes))
            }
        }
        emit(HttpEvent.Done)
    }.flowOn(Dispatchers.IO)

    companion object {
        private const val STREAM_CHUNK_SIZE = 8 * 1024L
        private const val CONNECT_TIMEOUT_SECONDS = 30L
        private const val READ_TIMEOUT_SECONDS = 180L

        /** Redirects are not followed: the endpoint is the user's own base URL. */
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

private fun HttpRequest.toOkHttpRequest(): Request {
    val builder = Request.Builder().url(url)
    headers.forEach { (name, value) -> builder.addHeader(name, value) }
    val payload = body
    val requestBody: RequestBody? = when {
        method.equals("GET", ignoreCase = true) || method.equals("HEAD", ignoreCase = true) -> null
        payload == null -> ByteArray(0).toRequestBody()
        // Replayable on purpose: a retry only happens when the peer never answered.
        else -> payload.toRequestBody()
    }
    return builder.method(method.uppercase(), requestBody).build()
}
