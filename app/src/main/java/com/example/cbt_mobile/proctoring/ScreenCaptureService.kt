package com.example.cbt_mobile.proctoring

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.cbt_mobile.R
import com.example.cbt_mobile.data.ApiClient
import com.example.cbt_mobile.data.StreamTokenResult
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var signaling: SignalingClient? = null
    private var webRtc: WebRtcSessionManager? = null
    private var sessionId = 0L
    private var examId = 0L
    private var authToken = ""
    private val stopping = AtomicBoolean(false)
    private var heartbeat: ScheduledFuture<*>? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Monitoring layar ujian aktif")
            .setContentText("Layar dibagikan kepada pengawas selama ujian")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopCapture("session_finished"); return START_NOT_STICKY }
        authToken = intent?.getStringExtra(EXTRA_AUTH_TOKEN).orEmpty()
        sessionId = intent?.getLongExtra(EXTRA_SESSION_ID, 0L) ?: 0L
        examId = intent?.getLongExtra(EXTRA_EXAM_ID, 0L) ?: 0L
        val projectionData = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_PROJECTION_DATA)
        if (authToken.isBlank() || sessionId <= 0 || projectionData == null) { stopSelf(); return START_NOT_STICKY }
        executor.execute {
            if (stopping.get()) return@execute
            runCatching { ApiClient().streamToken(authToken, sessionId) }
                .onSuccess { config -> startSignaling(config, projectionData) }
                .onFailure { stopCapture("token_failed") }
        }
        return START_NOT_STICKY
    }

    private fun startSignaling(config: StreamTokenResult, projectionData: Intent) {
        if (stopping.get()) return
        signaling = SignalingClient(config.webSocketUrl, config.token, object : SignalingClient.Listener {
            override fun onOpen() {
                if (stopping.get()) return
                webRtc = WebRtcSessionManager(applicationContext, projectionData, config.iceServers, ::send, sessionId) { handleProjectionStopped() }
                send(StreamMessage("stream.started", sessionId, examId, UUID.randomUUID().toString(), JSONObject().put("quality_profile", config.qualityProfile)))
                heartbeat = executor.scheduleAtFixedRate({ send(StreamMessage("session.heartbeat", sessionId, examId, UUID.randomUUID().toString(), JSONObject().put("quality_profile", config.qualityProfile))) }, 15, 15, TimeUnit.SECONDS)
            }
            override fun onMessage(message: StreamMessage) {
                if (stopping.get()) return
                if (message.type == "stream.requested") {
                    send(
                        StreamMessage(
                            "stream.started",
                            sessionId,
                            examId,
                            UUID.randomUUID().toString(),
                            JSONObject().put("quality_profile", config.qualityProfile),
                        ),
                    )
                } else {
                    webRtc?.handle(message)
                }
            }
            override fun onClosed(reason: String) { stopCapture("signaling_closed") }
            override fun onFailure(error: Throwable) { stopCapture("signaling_failed") }
        }).also { it.connect() }
    }

    private fun send(message: StreamMessage) { signaling?.send(message) }

    private fun handleProjectionStopped() {
        if (stopping.get()) return
        executor.execute {
            runCatching {
                ApiClient().violation(
                    authToken,
                    sessionId,
                    "screen_share_stopped",
                    "Berbagi layar dihentikan saat ujian aktif",
                )
            }
            stopCapture("projection_stopped")
        }
    }

    private fun stopCapture(reason: String) {
        if (!stopping.compareAndSet(false, true)) return
        signaling?.send(StreamMessage("stream.stopped", sessionId, examId, UUID.randomUUID().toString(), JSONObject().put("reason", reason).put("quality_profile", "paused")))
        heartbeat?.cancel(true); heartbeat = null
        webRtc?.close(); webRtc = null; signaling?.close(); signaling = null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { stopCapture("service_destroyed"); executor.shutdownNow(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL_ID, "Monitoring layar ujian", NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val ACTION_START = "com.example.cbt_mobile.proctoring.START"
        const val ACTION_STOP = "com.example.cbt_mobile.proctoring.STOP"
        const val EXTRA_AUTH_TOKEN = "auth_token"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_EXAM_ID = "exam_id"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        private const val CHANNEL_ID = "screen-monitoring"
        private const val NOTIFICATION_ID = 2201
    }
}
