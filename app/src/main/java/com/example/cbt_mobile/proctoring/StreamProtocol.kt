package com.example.cbt_mobile.proctoring

import org.json.JSONObject

data class StreamMessage(
    val type: String,
    val sessionId: Long,
    val examId: Long = 0,
    val messageId: String = "",
    val payload: JSONObject = JSONObject(),
) {
    fun toJson(): String = JSONObject().apply {
        put("type", type)
        put("session_id", sessionId)
        if (examId > 0) put("exam_id", examId)
        if (messageId.isNotBlank()) put("message_id", messageId)
        put("payload", payload)
    }.toString()

    companion object {
        fun parse(text: String): StreamMessage {
            val json = JSONObject(text)
            return StreamMessage(
                type = json.getString("type"),
                sessionId = json.optLong("session_id"),
                examId = json.optLong("exam_id"),
                messageId = json.optString("message_id"),
                payload = json.optJSONObject("payload") ?: JSONObject(),
            )
        }
    }
}

data class CaptureProfile(val width: Int, val height: Int, val fps: Int, val maxBitrateBps: Int) {
    companion object {
        fun from(name: String): CaptureProfile = when (name) {
            "paused" -> CaptureProfile(0, 0, 0, 0)
            "gallery-alert" -> CaptureProfile(640, 360, 8, 450_000)
            "focus" -> CaptureProfile(1280, 720, 15, 1_000_000)
            "degraded" -> CaptureProfile(320, 180, 2, 120_000)
            else -> CaptureProfile(320, 180, 5, 200_000)
        }
    }
}
