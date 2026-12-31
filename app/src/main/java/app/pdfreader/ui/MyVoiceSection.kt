package app.pdfreader.ui

import android.Manifest
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pdfreader.ReaderApp
import app.pdfreader.ai.MyVoice
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Records until [recording] says stop or [seconds] have passed. */
@SuppressLint("MissingPermission")
private suspend fun record(seconds: Int, recording: () -> Boolean): ByteArray = withContext(Dispatchers.IO) {
    val size = maxOf(AudioRecord.getMinBufferSize(MyVoice.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 9600)
    val mic = AudioRecord(MediaRecorder.AudioSource.MIC, MyVoice.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
    val out = ByteArrayOutputStream()
    try {
        mic.startRecording()
        val buf = ByteArray(4800)
        while (isActive && recording() && out.size() < MyVoice.RATE * 2 * seconds) {
            val n = mic.read(buf, 0, buf.size)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
    } finally {
        mic.release()
    }
    out.toByteArray()
}

@Composable
fun MyVoiceSection(isFa: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var consent by remember { mutableStateOf<ByteArray?>(null) }
    var sample by remember { mutableStateOf<ByteArray?>(null) }
    var recording by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf(MyVoice.exists(context)) }
    var on by remember { mutableStateOf(MyVoice.enabled(context)) }
    var note by remember { mutableStateOf("") }
    fun seconds(pcm: ByteArray) = pcm.size / (MyVoice.RATE * 2)

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) note = if (isFa) "اجازه‌ی میکروفون لازم است." else "Microphone permission is needed."
    }
    fun toggle(which: String) {
        if (recording == which) { recording = ""; return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        recording = which
        scope.launch {
            val pcm = record(if (which == "consent") 15 else 30) { recording == which }
            if (which == "consent") consent = pcm else sample = pcm
            if (recording == which) recording = ""
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            try {
                // Several parts are joined, up to the 30 seconds the service takes.
                sample = withContext(Dispatchers.IO) {
                    uris.fold(ByteArray(0)) { all, uri -> if (seconds(all) >= 30) all else all + MyVoice.decode(context, uri, 30 - seconds(all)) }
                }
            } catch (e: Exception) {
                note = if (isFa) "این فایل صوتی خوانده نشد." else "That audio file could not be read."
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (isFa) "صدای من" else "My voice", fontWeight = FontWeight.Bold)
        if (made) {
            Row {
                Text(if (isFa) "کتاب با صدای من خوانده شود" else "Read books in my voice", Modifier.weight(1f))
                Switch(checked = on, onCheckedChange = { on = it; MyVoice.setEnabled(context, it) })
            }
            TextButton(onClick = { MyVoice.forget(context); made = false; on = false }) { Text(if (isFa) "حذف و ساخت دوباره" else "Remove and make again") }
        } else {
            Text(if (isFa) "۱) این جمله را به انگلیسی و با صدای خودت بخوان (گوگل فارسی آن را قبول نمی‌کند):" else "1) Read this sentence aloud:")
            Text("I am the owner of this voice and I consent to Google using this voice to create a synthetic voice model.")
            OutlinedButton(onClick = { toggle("consent") }) {
                Text(if (recording == "consent") (if (isFa) "■ پایان ضبط" else "■ Stop") else if (consent != null) (if (isFa) "✓ ضبط شد، دوباره" else "✓ Recorded, again") else (if (isFa) "● ضبط رضایت" else "● Record consent"))
            }
            Text(if (isFa) "۲) نمونه‌ی صدا (۱۰ تا ۳۰ ثانیه): متن زیر را بخوان یا فایل‌های صدای خودت را انتخاب کن." else "2) Voice sample (10 to 30 seconds): read the text below, or pick recordings of yourself.")
            Text(
                if (isFa) "امروز هوا آرام است و من کنار پنجره نشسته‌ام. کتابی را باز می‌کنم که مدت‌ها منتظرش بودم. هر صفحه‌اش دنیای تازه‌ای دارد؛ گاهی لبخند می‌زنم و گاهی با دقت فکر می‌کنم. دوست دارم آرام و روشن بخوانم تا هیچ نکته‌ای از دست نرود."
                else "The morning is quiet and I am sitting by the window. I open a book I have been waiting to read. Every page holds something new; sometimes I smile, and sometimes I stop to think. I like to read slowly and clearly, so that nothing gets lost.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { toggle("sample") }) { Text(if (recording == "sample") (if (isFa) "■ پایان" else "■ Stop") else (if (isFa) "● خواندن متن" else "● Read it")) }
                OutlinedButton(onClick = { pick.launch(arrayOf("audio/*")) }) { Text(if (isFa) "انتخاب فایل" else "Choose files") }
            }
            sample?.let { Text(if (isFa) "نمونه: ${seconds(it)} ثانیه" else "Sample: ${seconds(it)} s") }
            Button(
                enabled = !busy && recording.isEmpty() && consent != null && (sample?.let { seconds(it) >= 10 } == true),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    note = ""
                    scope.launch {
                        try {
                            val dao = (context.applicationContext as ReaderApp).container.aiDao
                            val keys = withContext(Dispatchers.IO) {
                                dao.providers().filter { it.enabled && it.type == app.pdfreader.ai.ProviderTypes.GEMINI }
                                    .flatMap { dao.keysFor(it.id) }.filter { it.status != "DISABLED" && it.status != "INVALID" }.map { it.secret }
                            }
                            MyVoice.create(context, keys, sample!!, consent!!)
                            made = true
                            on = true
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            note = e.message ?: e.javaClass.simpleName
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) (if (isFa) "در حال ساخت صدا…" else "Making the voice…") else (if (isFa) "ساخت صدای من" else "Make my voice")) }
        }
        if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.error)
        HorizontalDivider()
    }
}
