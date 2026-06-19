package com.example.cbt_mobile.data

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiClient(private val baseUrl: String = com.example.cbt_mobile.BuildConfig.API_BASE_URL) {
    fun login(username: String, password: String): LoginResult {
        val response = request("POST", "/auth/login", body = JSONObject().apply {
            put("username", username)
            put("password", password)
        }) as JSONObject
        val user = response.getJSONObject("user")
        return LoginResult(
            token = response.getString("token"),
            user = User(user.getLong("id"), user.getString("name"), user.getString("role")),
        )
    }

    fun exams(token: String): List<StudentExam> {
        val array = request("GET", "/student/exams", token) as org.json.JSONArray
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(StudentExam(
                    id = item.getLong("id"),
                    title = item.getString("title"),
                    subject = item.getString("subject"),
                    durationMinutes = item.getInt("duration_minutes"),
                    startsAt = item.getString("starts_at"),
                    endsAt = item.getString("ends_at"),
                    canStart = item.optBoolean("can_start"),
                    sessionId = if (item.has("session_id")) item.getLong("session_id") else null,
                    sessionStatus = item.optString("session_status"),
                ))
            }
        }
    }

    fun startExam(token: String, examId: Long, examToken: String): ExamSession =
        parseSession(request("POST", "/exams/$examId/start", token, JSONObject().put("token", examToken)) as JSONObject)

    fun session(token: String, sessionId: Long): ExamSession =
        parseSession(request("GET", "/sessions/$sessionId", token) as JSONObject)

    fun questions(token: String, sessionId: Long): List<ExamQuestion> {
        val array = request("GET", "/sessions/$sessionId/questions", token) as org.json.JSONArray
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val options = item.optJSONArray("options")
                add(ExamQuestion(
                    id = item.getLong("id"),
                    number = item.getInt("number"),
                    type = item.getString("type"),
                    text = item.getString("text"),
                    options = buildList {
                        if (options != null) for (optionIndex in 0 until options.length()) {
                            val option = options.getJSONObject(optionIndex)
                            add(QuestionOption(option.getString("label"), option.getString("text")))
                        }
                    },
                    answer = item.optString("answer"),
                    isDoubtful = item.optBoolean("is_doubtful"),
                ))
            }
        }
    }

    fun saveAnswer(token: String, answer: PendingAnswer) {
        request("POST", "/sessions/${answer.sessionId}/answers", token, JSONObject().apply {
            put("question_id", answer.questionId)
            put("answer", answer.answer)
            put("is_doubtful", answer.isDoubtful)
        })
    }

    fun submit(token: String, sessionId: Long): ExamSession =
        parseSession(request("POST", "/sessions/$sessionId/submit", token, JSONObject()) as JSONObject)

    fun violation(token: String, sessionId: Long, type: String, message: String) {
        request("POST", "/sessions/$sessionId/violations", token, JSONObject().put("type", type).put("message", message))
    }

    fun streamToken(token: String, sessionId: Long): StreamTokenResult {
        val response = request("POST", "/sessions/$sessionId/stream/token", token, JSONObject()) as JSONObject
        val ice = response.optJSONArray("ice_servers")
        return StreamTokenResult(
            token = response.getString("token"),
            webSocketUrl = response.getString("websocket_url"),
            qualityProfile = response.optString("quality_profile", "gallery-low"),
            iceServers = buildList {
                if (ice != null) for (index in 0 until ice.length()) {
                    val item = ice.getJSONObject(index)
                    val urls = item.optJSONArray("urls")
                    add(ICEConfig(
                        urls = buildList { if (urls != null) for (urlIndex in 0 until urls.length()) add(urls.getString(urlIndex)) },
                        username = item.optString("username"),
                        credential = item.optString("credential"),
                    ))
                }
            },
        )
    }

    private fun parseSession(item: JSONObject) = ExamSession(
        id = item.getLong("id"),
        examId = item.getLong("exam_id"),
        examTitle = item.getString("exam_title"),
        status = item.getString("status"),
        remainingSeconds = item.optLong("remaining_seconds"),
        answeredCount = item.optInt("answered_count"),
        questionCount = item.optInt("question_count"),
    )

    private fun request(method: String, path: String, token: String = "", body: JSONObject? = null): Any {
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toString().toByteArray()) }
            }
        }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val message = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty()
            throw IOException(message.ifBlank { "Server merespons $code" })
        }
        return if (text.trim().startsWith("[")) org.json.JSONArray(text) else JSONObject(text.ifBlank { "{}" })
    }
}
