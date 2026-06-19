package com.example.cbt_mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import com.example.cbt_mobile.data.*
import com.example.cbt_mobile.proctoring.ScreenCaptureService
import com.example.cbt_mobile.ui.theme.CBTmobileTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

private enum class Screen { LOGIN, PERMISSION, EXAMS, SESSION }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CBTmobileTheme { CbtApp() } }
    }
}

@Composable
private fun CbtApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { SessionStore(context) }
    val api = remember { ApiClient() }
    val scope = rememberCoroutineScope()
    val flushMutex = remember { Mutex() }
    var screen by rememberSaveable { mutableStateOf(if (store.token.isBlank()) Screen.LOGIN else Screen.PERMISSION) }
    var exams by remember { mutableStateOf<List<StudentExam>>(emptyList()) }
    var session by remember { mutableStateOf<ExamSession?>(null) }
    var questions by remember { mutableStateOf<List<ExamQuestion>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var online by remember { mutableStateOf(true) }
    var recoveryAttempted by rememberSaveable { mutableStateOf(false) }
    var proctoringStatus by remember { mutableStateOf("Monitoring layar wajib selama ujian") }
    var projectionData by remember { mutableStateOf<Intent?>(null) }
    var permissionPromptShown by rememberSaveable { mutableStateOf(false) }
    val projectionManager = remember { context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            projectionData = Intent(result.data)
            error = ""
            screen = Screen.EXAMS
        } else {
            projectionData = null
            error = "Izin rekam layar wajib diberikan sebelum memilih ujian."
            screen = Screen.PERMISSION
        }
    }

    fun requestProjectionPermission() {
        error = ""
        permissionPromptShown = true
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            projectionManager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            projectionManager.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    fun startScreenCapture(active: ExamSession, permissionData: Intent) {
        val serviceIntent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_START
            putExtra(ScreenCaptureService.EXTRA_AUTH_TOKEN, store.token)
            putExtra(ScreenCaptureService.EXTRA_SESSION_ID, active.id)
            putExtra(ScreenCaptureService.EXTRA_EXAM_ID, active.examId)
            putExtra(ScreenCaptureService.EXTRA_PROJECTION_DATA, permissionData)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
        projectionData = null
        proctoringStatus = "Monitoring layar aktif selama ujian"
    }

    suspend fun loadExams() {
        loading = true
        runCatching { withContext(Dispatchers.IO) { api.exams(store.token) } }
            .onSuccess { exams = it; online = true }
            .onFailure { error = it.message.orEmpty(); online = false }
        loading = false
    }

    suspend fun openSession(sessionId: Long) {
        loading = true
        runCatching {
            withContext(Dispatchers.IO) {
                val loadedSession = api.session(store.token, sessionId)
                val loadedQuestions = api.questions(store.token, sessionId)
                if (loadedQuestions.isEmpty()) {
                    throw IOException("Ujian belum memiliki soal. Hubungi guru atau admin.")
                }
                loadedSession to loadedQuestions
            }
        }.onSuccess { loaded ->
            val permissionData = projectionData
            if (permissionData == null) {
                error = "Izin rekam layar harus diberikan sebelum ujian dimulai."
                permissionPromptShown = false
                screen = Screen.PERMISSION
            } else {
                runCatching { startScreenCapture(loaded.first, permissionData) }
                    .onSuccess {
                        session = loaded.first
                        questions = loaded.second
                        store.activeSessionId = loaded.first.id
                        screen = Screen.SESSION
                        online = true
                        error = ""
                    }
                    .onFailure { startError ->
                        error = startError.message.orEmpty().ifBlank { "Gagal memulai monitoring layar." }
                        projectionData = null
                        permissionPromptShown = false
                        screen = Screen.PERMISSION
                    }
            }
        }.onFailure { error = it.message.orEmpty(); online = false }
        loading = false
    }

    fun requireFreshProjectionPermission() {
        stopScreenCapture(context)
        projectionData = null
        permissionPromptShown = false
        session = null
        questions = emptyList()
        store.activeSessionId = 0L
        screen = Screen.PERMISSION
    }

    suspend fun flushPending() = flushMutex.withLock {
        val pending = store.pending()
        if (pending.isEmpty()) return
        var allSaved = true
        pending.forEach { answer ->
            runCatching { withContext(Dispatchers.IO) { api.saveAnswer(store.token, answer) } }
                .onSuccess { store.remove(answer.sessionId, answer.questionId) }
                .onFailure { allSaved = false }
        }
        online = allSaved
    }

    LaunchedEffect(screen, store.token) {
        if (screen == Screen.PERMISSION && store.token.isNotBlank() && !permissionPromptShown) {
            requestProjectionPermission()
        }
        if (screen == Screen.EXAMS && store.token.isNotBlank()) {
            if (projectionData == null) {
                permissionPromptShown = false
                screen = Screen.PERMISSION
                return@LaunchedEffect
            }
            loadExams()
            if (!recoveryAttempted && store.activeSessionId > 0L) {
                recoveryAttempted = true
                openSession(store.activeSessionId)
            }
        }
    }
    LaunchedEffect(screen, session?.id) {
        if (screen == Screen.SESSION) {
            while (true) {
                delay(5_000)
                flushPending()
            }
        }
    }
    LaunchedEffect(screen, session?.id) {
        if (screen == Screen.SESSION) {
            var ticks = 0
            while (true) {
                delay(1_000)
                ticks++
                session = session?.copy(remainingSeconds = maxOf(0, session!!.remainingSeconds - 1))
                if (ticks % 15 == 0) {
                    runCatching { withContext(Dispatchers.IO) { api.session(store.token, session!!.id) } }
                        .onSuccess { serverSession ->
                            session = serverSession
                            online = true
                            if (serverSession.status != "active") {
                                requireFreshProjectionPermission()
                            }
                        }
                        .onFailure { online = false }
                }
                if (session?.remainingSeconds == 0L) {
                    flushPending()
                    runCatching { withContext(Dispatchers.IO) { api.submit(store.token, session!!.id) } }
                    requireFreshProjectionPermission()
                    break
                }
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, screen, session?.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && screen == Screen.SESSION) {
                scope.launch { flushPending() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (screen) {
            Screen.LOGIN -> LoginScreen(loading, error) { username, password ->
                error = ""
                scope.launch {
                    loading = true
                    runCatching { withContext(Dispatchers.IO) { api.login(username, password) } }
                        .onSuccess { result ->
                            if (result.user.role != "siswa") {
                                error = "Aplikasi ini khusus akun siswa."
                            } else {
                                store.token = result.token
                                store.studentName = result.user.name
                                permissionPromptShown = false
                                screen = Screen.PERMISSION
                            }
                        }.onFailure { error = it.message.orEmpty() }
                    loading = false
                }
            }
            Screen.PERMISSION -> ProjectionPermissionScreen(
                name = store.studentName,
                error = error,
                loading = loading,
                onRequest = { requestProjectionPermission() },
                onLogout = {
                    stopScreenCapture(context)
                    projectionData = null
                    permissionPromptShown = false
                    store.clearSession()
                    recoveryAttempted = false
                    screen = Screen.LOGIN
                    error = ""
                },
            )
            Screen.EXAMS -> ExamListScreen(
                name = store.studentName,
                exams = exams,
                loading = loading,
                error = error,
                online = online,
                onRefresh = { scope.launch { loadExams() } },
                onLogout = { stopScreenCapture(context); projectionData = null; permissionPromptShown = false; store.clearSession(); recoveryAttempted = false; screen = Screen.LOGIN; error = "" },
                onResume = { scope.launch { openSession(it) } },
                onStart = { exam, examToken ->
                    scope.launch {
                        error = ""
                        loading = true
                        runCatching { withContext(Dispatchers.IO) { api.startExam(store.token, exam.id, examToken) } }
                            .onSuccess { started ->
                                store.activeSessionId = started.id
                                openSession(started.id)
                            }
                            .onFailure {
                                Log.e("CBT-Exam", "Gagal memulai ujian " + exam.id, it)
                                error = it.message.orEmpty().ifBlank { "Gagal memulai ujian." }
                            }
                        loading = false
                    }
                },
            )
            Screen.SESSION -> session?.let { active ->
                SessionScreen(
                    session = active,
                    questions = questions,
                    online = online,
                    pendingCount = store.pending().size,
                    proctoringStatus = proctoringStatus,
                    onAnswer = { questionId, answer, doubtful ->
                        questions = questions.map {
                            if (it.id == questionId) it.copy(answer = answer, isDoubtful = doubtful) else it
                        }
                        store.queue(PendingAnswer(active.id, questionId, answer, doubtful))
                        online = false
                        scope.launch { flushPending() }
                    },
                    onDoubtful = { questionId, doubtful ->
                        val currentAnswer = questions.firstOrNull { it.id == questionId }?.answer.orEmpty()
                        questions = questions.map {
                            if (it.id == questionId) it.copy(isDoubtful = doubtful) else it
                        }
                        store.queue(PendingAnswer(active.id, questionId, currentAnswer, doubtful))
                        online = false
                        scope.launch { flushPending() }
                    },
                    onSubmit = {
                        scope.launch {
                            flushPending()
                            runCatching { withContext(Dispatchers.IO) { api.submit(store.token, active.id) } }
                                .onSuccess {
                                    requireFreshProjectionPermission()
                                    error = ""
                                }
                                .onFailure { error = it.message.orEmpty() }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun LoginScreen(loading: Boolean, error: String, onLogin: (String, String) -> Unit) {
    var username by rememberSaveable { mutableStateOf("siswa") }
    var password by rememberSaveable { mutableStateOf("siswa123") }
    Box(Modifier.fillMaxSize().background(Color(0xFFF4F6FA))) {
        Box(Modifier.fillMaxWidth().height(220.dp).background(Color(0xFF2437C7)))
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("SMK NUSA BANGSA", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text("CBT Siswa", color = Color(0xFFDDE2FF), fontSize = 14.sp)
            Spacer(Modifier.height(34.dp))
            Card(
                modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(5.dp),
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text("Selamat Datang", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color(0xFF26324B))
                    Spacer(Modifier.height(6.dp))
                    Text("Masuk menggunakan akun siswa Anda.", color = Color(0xFF667085), fontSize = 14.sp)
                    Spacer(Modifier.height(22.dp))
                    OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = { onLogin(username.trim(), password) }, enabled = !loading && username.isNotBlank() && password.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(6.dp)) {
                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else Text("Login")
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectionPermissionScreen(
    name: String,
    error: String,
    loading: Boolean,
    onRequest: () -> Unit,
    onLogout: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF4F6FA)).padding(24.dp), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(4.dp),
        ) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Izin Monitoring Layar", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Color(0xFF26324B))
                Spacer(Modifier.height(8.dp))
                Text("Halo, . Izin rekam layar wajib diberikan sebelum daftar ujian dapat dibuka.", color = Color(0xFF667085), lineHeight = 21.sp)
                Spacer(Modifier.height(12.dp))
                Text("Android meminta persetujuan baru untuk setiap sesi perekaman. Rekaman hanya digunakan selama ujian berlangsung.", color = Color(0xFF475467), fontSize = 13.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(14.dp))
                Surface(color = Color(0xFFFFF3CD), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        "PENTING: Pada dialog sistem, ubah Lingkup dari Satu aplikasi menjadi Seluruh layar, lalu tekan Mulai.",
                        color = Color(0xFF7C4A03),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                Spacer(Modifier.height(22.dp))
                Button(onClick = onRequest, enabled = !loading, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Berikan Izin Rekam Layar")
                }
                TextButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) { Text("Keluar") }
            }
        }
    }
}

@Composable
private fun ExamListScreen(
    name: String,
    exams: List<StudentExam>,
    loading: Boolean,
    error: String,
    online: Boolean,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onResume: (Long) -> Unit,
    onStart: (StudentExam, String) -> Unit,
) {
    var selectedExam by remember { mutableStateOf<StudentExam?>(null) }
    var examToken by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            Surface(color = Color(0xFF2437C7), shadowElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().height(68.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ujian Saya", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(name, color = Color(0xFFDDE2FF), fontSize = 13.sp)
                    }
                    TextButton(onClick = onRefresh) { Text("Muat ulang", color = Color.White) }
                    TextButton(onClick = onLogout) { Text("Keluar", color = Color.White) }
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { ConnectionBanner(online, 0) }
            if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!loading && exams.isEmpty()) item { Text("Belum ada ujian yang ditugaskan.", color = Color(0xFF667085), modifier = Modifier.padding(vertical = 40.dp)) }
            items(exams, key = { it.id }) { exam ->
                Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
                    Column(Modifier.padding(18.dp)) {
                        Text(exam.subject.uppercase(), color = Color(0xFF3346D3), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(exam.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF202A3D))
                        Spacer(Modifier.height(10.dp))
                        Text("${exam.durationMinutes} menit  •  ${formatDate(exam.startsAt)}", color = Color(0xFF667085), fontSize = 13.sp)
                        Spacer(Modifier.height(16.dp))
                        val active = exam.sessionId != null && exam.sessionStatus == "active"
                        val completed = exam.sessionStatus == "submitted" || exam.sessionStatus == "expired"
                        Button(
                            onClick = { if (active) onResume(exam.sessionId!!) else { selectedExam = exam; examToken = "" } },
                            enabled = !completed && (active || exam.canStart),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(6.dp),
                        ) { Text(if (active) "Lanjutkan Ujian" else if (completed) "Ujian Selesai" else if (exam.canStart) "Masukkan Token" else "Di luar jadwal") }
                    }
                }
            }
        }
    }
    selectedExam?.let { exam ->
        AlertDialog(
            onDismissRequest = { selectedExam = null },
            title = { Text("Token Ujian") },
            text = { Column { Text(exam.title); Spacer(Modifier.height(14.dp)); OutlinedTextField(examToken, { examToken = it.uppercase() }, label = { Text("Token") }, singleLine = true) } },
            confirmButton = { Button(onClick = { selectedExam = null; onStart(exam, examToken) }, enabled = examToken.isNotBlank()) { Text("Mulai") } },
            dismissButton = { TextButton(onClick = { selectedExam = null }) { Text("Batal") } },
        )
    }
}

@Composable
private fun SessionScreen(
    session: ExamSession,
    questions: List<ExamQuestion>,
    online: Boolean,
    pendingCount: Int,
    proctoringStatus: String,
    onAnswer: (Long, String, Boolean) -> Unit,
    onDoubtful: (Long, Boolean) -> Unit,
    onSubmit: () -> Unit,
) {
    var currentIndex by rememberSaveable { mutableIntStateOf(0) }
    var confirmSubmit by remember { mutableStateOf(false) }
    val question = questions.getOrNull(currentIndex)
    Scaffold(
        topBar = {
            Surface(color = Color(0xFF2437C7)) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(session.examTitle, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(formatTimer(session.remainingSeconds), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { if (questions.isEmpty()) 0f else questions.count { it.answer.isNotBlank() }.toFloat() / questions.size }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF63D6A4), trackColor = Color(0xFF5666D8))
                }
            }
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp, color = Color.White) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { currentIndex = maxOf(0, currentIndex - 1) }, enabled = currentIndex > 0, modifier = Modifier.weight(1f)) { Text("Sebelumnya") }
                    if (currentIndex < questions.lastIndex) {
                        Button(onClick = { currentIndex++ }, modifier = Modifier.weight(1f)) { Text("Berikutnya") }
                    } else {
                        Button(onClick = { confirmSubmit = true }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16845B))) { Text("Kumpulkan") }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ConnectionBanner(online, pendingCount)
            Text(proctoringStatus, color = Color(0xFF3346D3), fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(Color(0xFFE9ECFF)).padding(horizontal = 16.dp, vertical = 7.dp))
            LazyRow(Modifier.fillMaxWidth().background(Color.White), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(questions) { index, item ->
                    val color = when {
                        index == currentIndex -> Color(0xFF2437C7)
                        item.isDoubtful -> Color(0xFFF3A229)
                        item.answer.isNotBlank() -> Color(0xFF16845B)
                        else -> Color.White
                    }
                    val textColor = if (index == currentIndex || item.isDoubtful || item.answer.isNotBlank()) Color.White else Color(0xFF344054)
                    Box(Modifier.size(40.dp).background(color, RoundedCornerShape(5.dp)).border(1.dp, Color(0xFFD0D5DD), RoundedCornerShape(5.dp)).clickable { currentIndex = index }, contentAlignment = Alignment.Center) { Text("${index + 1}", color = textColor, fontWeight = FontWeight.Bold) }
                }
            }
            question?.let { item ->
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text("Soal ${item.number} dari ${questions.size}", color = Color(0xFF667085), fontSize = 13.sp) }
                    item { Text(item.text, color = Color(0xFF202A3D), fontSize = 19.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium) }
                    if (item.type == "multiple_choice") {
                        items(item.options) { option ->
                            val selected = item.answer == option.label
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { onAnswer(item.id, option.label, item.isDoubtful) },
                                shape = RoundedCornerShape(7.dp),
                                color = if (selected) Color(0xFFE9ECFF) else Color.White,
                                border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Color(0xFF3346D3) else Color(0xFFD0D5DD)),
                            ) {
                                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(option.label, fontWeight = FontWeight.Bold, color = Color(0xFF3346D3), modifier = Modifier.width(32.dp))
                                    Text(option.text, color = Color(0xFF344054))
                                }
                            }
                        }
                    } else {
                        item { OutlinedTextField(item.answer, { onAnswer(item.id, it, item.isDoubtful) }, label = { Text("Jawaban") }, minLines = 5, modifier = Modifier.fillMaxWidth()) }
                    }
                    item {
                        FilterChip(selected = item.isDoubtful, onClick = { onDoubtful(item.id, !item.isDoubtful) }, label = { Text(if (item.isDoubtful) "Ditandai ragu-ragu" else "Tandai ragu-ragu") })
                    }
                }
            }
        }
    }
    if (confirmSubmit) AlertDialog(
        onDismissRequest = { confirmSubmit = false },
        title = { Text("Kumpulkan ujian?") },
        text = { Text("${questions.count { it.answer.isNotBlank() }} dari ${questions.size} soal telah dijawab. Jawaban tidak dapat diubah setelah dikumpulkan.") },
        confirmButton = { Button(onClick = { confirmSubmit = false; onSubmit() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16845B))) { Text("Kumpulkan") } },
        dismissButton = { TextButton(onClick = { confirmSubmit = false }) { Text("Periksa lagi") } },
    )
}

@Composable
private fun ConnectionBanner(online: Boolean, pendingCount: Int) {
    val background = if (online && pendingCount == 0) Color(0xFFE7F6EF) else Color(0xFFFFF3DC)
    val foreground = if (online && pendingCount == 0) Color(0xFF126B4A) else Color(0xFF8A5710)
    Text(
        if (online && pendingCount == 0) "Tersinkron dengan server" else "Offline • $pendingCount jawaban menunggu sinkronisasi",
        color = foreground,
        fontSize = 12.sp,
        modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun stopScreenCapture(context: Context) {
    context.startService(Intent(context, ScreenCaptureService::class.java).apply { action = ScreenCaptureService.ACTION_STOP })
}

private fun formatTimer(seconds: Long): String = "%02d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
private fun formatDate(value: String): String = runCatching {
    OffsetDateTime.parse(value).format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm"))
}.getOrDefault(value)

@Preview(
    name = "Login",
    showBackground = true,
    showSystemUi = true,
    widthDp = 390,
    heightDp = 844,
)
@Composable
private fun LoginScreenPreview() {
    CBTmobileTheme {
        LoginScreen(
            loading = false,
            error = "",
            onLogin = { _, _ -> },
        )
    }
}

@Preview(
    name = "Daftar Ujian",
    showBackground = true,
    showSystemUi = true,
    widthDp = 390,
    heightDp = 844,
)
@Composable
private fun ExamListScreenPreview() {
    CBTmobileTheme {
        ExamListScreen(
            name = "Andi Pratama",
            exams = previewExams,
            loading = false,
            error = "",
            online = true,
            onRefresh = {},
            onLogout = {},
            onResume = {},
            onStart = { _, _ -> },
        )
    }
}

@Preview(
    name = "Ujian Pilihan Ganda",
    showBackground = true,
    showSystemUi = true,
    widthDp = 390,
    heightDp = 844,
)
@Composable
private fun MultipleChoiceSessionPreview() {
    CBTmobileTheme {
        SessionScreen(
            session = previewSession,
            questions = previewQuestions,
            online = true,
            pendingCount = 0,
            proctoringStatus = "Monitoring layar aktif",
            onAnswer = { _, _, _ -> },
            onDoubtful = { _, _ -> },
            onSubmit = {},
        )
    }
}

@Preview(
    name = "Ujian Essay Offline",
    showBackground = true,
    showSystemUi = true,
    widthDp = 390,
    heightDp = 844,
)
@Composable
private fun EssaySessionOfflinePreview() {
    CBTmobileTheme {
        SessionScreen(
            session = previewSession.copy(answeredCount = 1),
            questions = listOf(previewQuestions.last()),
            online = false,
            pendingCount = 2,
            proctoringStatus = "Menghubungkan kembali monitoring",
            onAnswer = { _, _, _ -> },
            onDoubtful = { _, _ -> },
            onSubmit = {},
        )
    }
}

private val previewExams = listOf(
    StudentExam(
        id = 1,
        title = "Ujian Matematika Bab 1",
        subject = "Matematika",
        durationMinutes = 90,
        startsAt = "2026-06-18T08:00:00+07:00",
        endsAt = "2026-06-18T09:30:00+07:00",
        canStart = true,
        sessionId = null,
        sessionStatus = "",
    ),
    StudentExam(
        id = 2,
        title = "Evaluasi Bahasa Indonesia",
        subject = "Bahasa Indonesia",
        durationMinutes = 60,
        startsAt = "2026-06-19T10:00:00+07:00",
        endsAt = "2026-06-19T11:00:00+07:00",
        canStart = true,
        sessionId = 12,
        sessionStatus = "active",
    ),
    StudentExam(
        id = 3,
        title = "Ujian Ilmu Pengetahuan Alam",
        subject = "Ilmu Pengetahuan Alam",
        durationMinutes = 75,
        startsAt = "2026-06-17T08:00:00+07:00",
        endsAt = "2026-06-17T09:15:00+07:00",
        canStart = false,
        sessionId = 9,
        sessionStatus = "submitted",
    ),
)

private val previewSession = ExamSession(
    id = 12,
    examId = 1,
    examTitle = "Ujian Matematika Bab 1",
    status = "active",
    remainingSeconds = 4_875,
    answeredCount = 2,
    questionCount = 3,
)

private val previewQuestions = listOf(
    ExamQuestion(
        id = 101,
        number = 1,
        type = "multiple_choice",
        text = "Hasil dari 12 × 8 adalah ...",
        options = listOf(
            QuestionOption("A", "86"),
            QuestionOption("B", "96"),
            QuestionOption("C", "108"),
            QuestionOption("D", "128"),
        ),
        answer = "B",
        isDoubtful = false,
    ),
    ExamQuestion(
        id = 102,
        number = 2,
        type = "multiple_choice",
        text = "Nilai x yang memenuhi persamaan 2x + 4 = 12 adalah ...",
        options = listOf(
            QuestionOption("A", "2"),
            QuestionOption("B", "3"),
            QuestionOption("C", "4"),
            QuestionOption("D", "6"),
        ),
        answer = "",
        isDoubtful = true,
    ),
    ExamQuestion(
        id = 103,
        number = 3,
        type = "essay",
        text = "Jelaskan langkah penyelesaian persamaan 2x + 4 = 12.",
        options = emptyList(),
        answer = "Kurangi kedua ruas dengan 4, lalu bagi kedua ruas dengan 2.",
        isDoubtful = false,
    ),
)
