package com.example.cbt_mobile.proctoring

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

class SignalingClient(
    private val webSocketUrl: String,
    private val streamToken: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onOpen()
        fun onMessage(message: StreamMessage)
        fun onClosed(reason: String)
        fun onFailure(error: Throwable)
    }

    private val client = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null

    fun connect() {
        val separator = if (webSocketUrl.contains('?')) '&' else '?'
        val request = Request.Builder().url("$webSocketUrl${separator}token=$streamToken").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(StreamMessage.parse(text))
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed(reason)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = listener.onFailure(t)
        })
    }

    fun send(message: StreamMessage): Boolean = socket?.send(message.toJson()) == true
    fun close() { socket?.close(1000, "client closed"); socket = null; client.dispatcher.executorService.shutdown() }
}
