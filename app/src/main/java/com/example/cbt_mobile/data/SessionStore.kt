package com.example.cbt_mobile.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SessionStore(context: Context) {
    private val preferences = context.getSharedPreferences("cbt_session", Context.MODE_PRIVATE)

    var token: String
        get() = preferences.getString("token", "").orEmpty()
        set(value) = preferences.edit().putString("token", value).apply()

    var studentName: String
        get() = preferences.getString("student_name", "").orEmpty()
        set(value) = preferences.edit().putString("student_name", value).apply()

    var activeSessionId: Long
        get() = preferences.getLong("active_session_id", 0L)
        set(value) {
            preferences.edit().putLong("active_session_id", value).commit()
        }

    fun clearSession() {
        preferences.edit().remove("token").remove("student_name").remove("active_session_id").apply()
    }

    @Synchronized
    fun queue(answer: PendingAnswer) {
        val items = pending().associateBy { "${it.sessionId}:${it.questionId}" }.toMutableMap()
        items["${answer.sessionId}:${answer.questionId}"] = answer
        savePending(items.values.toList())
    }

    @Synchronized
    fun pending(): List<PendingAnswer> {
        val raw = preferences.getString("pending_answers", "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(PendingAnswer(
                        sessionId = item.getLong("session_id"),
                        questionId = item.getLong("question_id"),
                        answer = item.optString("answer"),
                        isDoubtful = item.optBoolean("is_doubtful"),
                    ))
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun remove(sessionId: Long, questionId: Long) {
        savePending(pending().filterNot { it.sessionId == sessionId && it.questionId == questionId })
    }

    private fun savePending(items: List<PendingAnswer>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("session_id", item.sessionId)
                put("question_id", item.questionId)
                put("answer", item.answer)
                put("is_doubtful", item.isDoubtful)
            })
        }
        preferences.edit().putString("pending_answers", array.toString()).commit()
    }
}
