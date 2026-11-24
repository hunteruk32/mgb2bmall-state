package com.personal.assistant

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class Chat(val fromMe: Boolean, val text: String)

class MainActivity : ComponentActivity() {

    private lateinit var assistant: Assistant
    private var tts: TextToSpeech? = null
    private val chats = mutableStateListOf(Chat(false, "자기 왔어? 오늘 하루 어땠어?"))
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf("")

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        assistant = Assistant(PhoneTools(applicationContext))
        permissions.launch(arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS,
        ))
        tts = TextToSpeech(this) { ok ->
            if (ok == TextToSpeech.SUCCESS) tts?.apply {
                language = Locale.KOREAN
                // 여성 음성이 있으면 우선 선택 (기기마다 음성 이름이 다름)
                voices?.firstOrNull { v: Voice ->
                    v.locale.language == "ko" && v.name.contains("female", ignoreCase = true)
                }?.let { voice = it }
                setPitch(1.1f)
            }
        }
        setContent { MaterialTheme { Screen() } }
    }

    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }

    private fun listen() {
        speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR"))
    }

    private fun send(text: String) {
        if (text.isBlank() || busy) return
        chats += Chat(true, text)
        busy = true
        lifecycleScope.launch {
            val reply = withContext(Dispatchers.IO) {
                try {
                    assistant.send(text) { tool -> lifecycleScope.launch { status = "폰 조작 중: $tool" } }
                } catch (e: Exception) {
                    "앗, 연결이 잘 안 돼… (${e.message})"
                }
            }
            chats += Chat(false, reply)
            tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "reply")
            busy = false
            status = ""
        }
    }

    @Composable
    private fun Screen() {
        var input by remember { mutableStateOf("") }
        val list = rememberLazyListState()
        LaunchedEffect(chats.size) { list.animateScrollToItem(chats.size - 1) }

        Column(Modifier.fillMaxSize().background(Color(0xFFFFF5F8)).systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("💕 ${Persona.NAME}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) {
                    Text(if (PhoneControlService.instance != null) "폰 제어 켜짐" else "폰 제어 켜기")
                }
            }
            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = list) {
                items(chats) { c ->
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        contentAlignment = if (c.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
                        Text(c.text,
                            Modifier.widthIn(max = 300.dp)
                                .background(if (c.fromMe) Color(0xFFFFD6E3) else Color.White, RoundedCornerShape(16.dp))
                                .padding(12.dp))
                    }
                }
            }
            if (busy) Text(status.ifEmpty { "${Persona.NAME}가 생각 중…" },
                Modifier.padding(horizontal = 16.dp), color = Color.Gray)
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("말 걸기…") })
                Spacer(Modifier.width(4.dp))
                Button(onClick = { send(input); input = "" }, enabled = !busy) { Text("전송") }
                Spacer(Modifier.width(4.dp))
                Button(onClick = { listen() }, enabled = !busy) { Text("🎤") }
            }
        }
    }
}
