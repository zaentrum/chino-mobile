package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.callsOf
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** The longest the connection's socket waits for a byte: past the silence the
 *  app itself ends a connection after ([DEVICE_SILENCE_MS]). */
private const val CONNECTION_SOCKET_MS = 60_000L

/** chino-api's routes of a person's own devices, each call [accountId]'s,
 *  over the app's own client. A refusal is the client's ApiStatusException. */
class DevicesServer(private val http: HttpClient) {
    /** Connects and hands the stream of events to [read]; the connection
     *  lasts as long as [read] does. */
    suspend fun connect(accountId: String, body: DevicesConnect, read: suspend (ByteReadChannel) -> Unit) {
        withContext(callsOf(accountId)) {
            http.preparePost("v1/me/devices/connect") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Text.EventStream)
                setBody(body)
                timeout {
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    socketTimeoutMillis = CONNECTION_SOCKET_MS
                }
            }.execute { response -> read(response.bodyAsChannel()) }
        }
    }

    /** What became of the ask [id] of this device. */
    suspend fun answer(accountId: String, id: String, answer: DeviceAnswer) {
        withContext(callsOf(accountId)) {
            http.post("v1/me/devices/asks/$id") {
                contentType(ContentType.Application.Json)
                setBody(answer)
            }
        }
    }

    /** Asks the device [ref] for [body]; returns what it answered, once that
     *  device did it. [waitMs]: where the answer may take longer than the
     *  app's other requests. */
    suspend fun ask(accountId: String, ref: String, body: JsonObject, waitMs: Long? = null): String =
        withContext(callsOf(accountId)) {
            http.post("v1/me/devices/$ref/ask") {
                contentType(ContentType.Application.Json)
                setBody(body)
                if (waitMs != null) {
                    timeout {
                        requestTimeoutMillis = waitMs
                        socketTimeoutMillis = waitMs
                    }
                }
            }.bodyAsText()
        }
}
