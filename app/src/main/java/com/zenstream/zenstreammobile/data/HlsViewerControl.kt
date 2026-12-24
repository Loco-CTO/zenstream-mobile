package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.ViewerCommand
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private val viewerSocketClient by lazy { syncplaySocketClient() }

internal class HlsViewerControl(
    private val session: AuthSession,
    private val viewerId: String,
    private val getTicket: suspend () -> String,
    private val getState: () -> State,
    private val onCommands: (List<ViewerCommand>) -> Unit,
) {
    data class State(val positionSeconds: Double, val durationSeconds: Double, val paused: Boolean)

    private var socket: WebSocket? = null

    val isReady: Boolean
        get() = socket != null

    fun sendState(ack: ViewerCommandAck? = null): Boolean {
        val connection = socket ?: return false
        val state = getState()
        val body =
            JSONObject().put("positionSeconds", state.positionSeconds).put("paused", state.paused)
        state.durationSeconds
            .takeIf { it.isFinite() && it > 0 }
            ?.let { body.put("durationSeconds", it) }
        if (ack != null) {
            body.put(
                "commandAcks",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", ack.id)
                            .put("success", ack.success)
                            .put("error", ack.error)
                    ),
            )
        }
        return connection.send(body.toString())
    }

    suspend fun run() {
        var backoff = 1_000L
        while (true) {
            val ticket =
                runCatching { getTicket() }
                    .getOrElse { error ->
                        when (error) {
                            is CatalogException ->
                                if (error.statusCode in setOf(401, 403)) return else null
                            is IOException,
                            is JSONException -> null
                            else -> throw error
                        }
                    }
            val messages = Channel<JSONObject>(16)
            val terminal = AtomicBoolean(false)
            if (ticket != null) {
                val url =
                    (session.serverUrl.trimEnd('/') + "/api/ws/playback/viewers")
                        .toHttpUrl()
                        .newBuilder()
                        .addPathSegment(viewerId)
                        .addQueryParameter("ticket", ticket)
                        .build()
                val connection =
                    OfflineNetworkPolicy.track(
                        viewerSocketClient.newWebSocket(
                            Request.Builder().url(url).build(),
                            object : WebSocketListener() {
                                override fun onMessage(webSocket: WebSocket, text: String) {
                                    val message =
                                        runCatching { JSONObject(text) }.getOrNull() ?: return
                                    if (messages.trySend(message).isFailure) webSocket.cancel()
                                }

                                override fun onClosing(
                                    webSocket: WebSocket,
                                    code: Int,
                                    reason: String,
                                ) {
                                    terminal.set(code == 1008)
                                    webSocket.close(code, null)
                                    messages.close()
                                }

                                override fun onFailure(
                                    webSocket: WebSocket,
                                    t: Throwable,
                                    response: Response?,
                                ) {
                                    messages.close()
                                }
                            },
                        )
                    )
                try {
                    val ready = withTimeoutOrNull(10_000) { messages.receiveCatching().getOrNull() }
                    if (ready?.optString("type") == "ready") {
                        socket = connection
                        backoff = 1_000
                        sendState()
                        val keepaliveTimeout =
                            ready
                                .optLong("keepaliveIntervalMs")
                                .takeIf { it in 1_000L..20_000L }
                                ?.let { it * 2 + 5_000 }
                        while (true) {
                            val message =
                                if (keepaliveTimeout == null) messages.receiveCatching().getOrNull()
                                else
                                    withTimeoutOrNull(keepaliveTimeout) {
                                        messages.receiveCatching().getOrNull()
                                    }
                            when (message?.optString("type")) {
                                null -> break
                                "commands" -> onCommands(parseCommands(message))
                                "ping" -> sendState()
                            }
                        }
                    }
                } finally {
                    socket = null
                    connection.cancel()
                }
            }
            if (terminal.get()) return
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(10_000)
        }
    }

    private fun parseCommands(message: JSONObject): List<ViewerCommand> {
        val commands = message.optJSONArray("commands") ?: return emptyList()
        return (0 until commands.length()).mapNotNull { index ->
            val command = commands.optJSONObject(index) ?: return@mapNotNull null
            val id = command.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ViewerCommand(id, command.optString("action"), command.optNullableString("issuedAt"))
        }
    }
}
