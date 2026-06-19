package com.example.cbt_mobile.proctoring

import com.example.cbt_mobile.data.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProctoringRequestClient(
    private val scope: CoroutineScope,
    private val api: ApiClient,
    private val authToken: String,
    private val sessionId: Long,
    private val onStreamRequested: () -> Unit,
    private val onStatus: (String) -> Unit,
) {
    private var signaling: SignalingClient? = null
    private var connectJob: Job? = null

    fun start() {
        if (connectJob != null) return
        connectJob = scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.streamToken(authToken, sessionId) } }
                .onSuccess { config ->
                    signaling = SignalingClient(config.webSocketUrl, config.token, object : SignalingClient.Listener {
                        override fun onOpen() { scope.launch { onStatus("Menunggu permintaan pengawas") } }
                        override fun onMessage(message: StreamMessage) {
                            if (message.type == "stream.requested") scope.launch { onStreamRequested() }
                        }
                        override fun onClosed(reason: String) { scope.launch { onStatus("Koneksi proctoring terputus") } }
                        override fun onFailure(error: Throwable) { scope.launch { onStatus("Proctoring gagal terhubung") } }
                    }).also { it.connect() }
                }
                .onFailure { onStatus("Proctoring tidak tersedia") }
        }
    }

    fun reportDenied() { signaling?.send(StreamMessage("stream.denied", sessionId, payload = org.json.JSONObject().put("quality_profile", "paused"))) }
    fun stop() { signaling?.close(); signaling = null; connectJob?.cancel(); connectJob = null }
}
