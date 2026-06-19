package com.example.cbt_mobile.data

data class User(val id: Long, val name: String, val role: String)
data class LoginResult(val token: String, val user: User)
data class StudentExam(
    val id: Long,
    val title: String,
    val subject: String,
    val durationMinutes: Int,
    val startsAt: String,
    val endsAt: String,
    val canStart: Boolean,
    val sessionId: Long?,
    val sessionStatus: String,
)
data class ExamSession(
    val id: Long,
    val examId: Long,
    val examTitle: String,
    val status: String,
    val remainingSeconds: Long,
    val answeredCount: Int,
    val questionCount: Int,
)
data class QuestionOption(val label: String, val text: String)
data class ExamQuestion(
    val id: Long,
    val number: Int,
    val type: String,
    val text: String,
    val options: List<QuestionOption>,
    val answer: String,
    val isDoubtful: Boolean,
)
data class PendingAnswer(
    val sessionId: Long,
    val questionId: Long,
    val answer: String,
    val isDoubtful: Boolean,
)


data class ICEConfig(val urls: List<String>, val username: String, val credential: String)
data class StreamTokenResult(
    val token: String,
    val webSocketUrl: String,
    val qualityProfile: String,
    val iceServers: List<ICEConfig>,
)
