package app.pdfreader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pdfreader.ReaderApp
import app.pdfreader.ai.GeminiLiveClient
import app.pdfreader.ai.KeyStatus
import app.pdfreader.ai.LiveMic
import app.pdfreader.ai.LivePlayer
import app.pdfreader.ai.PT
import app.pdfreader.ai.ProviderTypes
import app.pdfreader.ai.SecretBox
import app.pdfreader.core.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LivePhase { OFF, CONNECTING, LISTENING, SPEAKING, ERROR }

data class LiveUi(
    val phase: LivePhase = LivePhase.OFF,
    val micOn: Boolean = true,
    val showText: Boolean = true,
    val page: Int = 0,
    /** What the user said in the current turn, and what the model is answering. */
    val userText: String = "",
    val modelText: String = "",
    val error: String = "",
    /** A short "speak now" note right after the connection is ready. */
    val hint: Boolean = false,
)

/** Live voice conversation about one page of the open book (Gemini Live API). */
class LiveViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as ReaderApp).container
    private val _ui = MutableStateFlow(LiveUi())
    val ui: StateFlow<LiveUi> = _ui.asStateFlow()
    /** 0..1, how loud the microphone (listening) or the answer (speaking) is right now. */
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private var client: GeminiLiveClient? = null
    private var mic: LiveMic? = null
    private var player: LivePlayer? = null
    private var job: Job? = null
    private var userTurnOpen = false
    private var modelTurnDone = false
    private var attempt = 0
    private var pageImage: ByteArray? = null
    // Whether the answer's text is shown is remembered between runs of the app.
    private val prefs = app.getSharedPreferences("live", 0)
    // Talking over the answer on the loudspeaker.
    @Volatile private var bargedIn = false
    private var echoLevel = 0f
    private var echoFrames = 0
    private var loudFrames = 0
    private val heldBack = ArrayDeque<ByteArray>()
    private var key = ""
    private var instruction = ""

    val active: Boolean get() = _ui.value.phase != LivePhase.OFF

    private fun fa() = container.settings.state.value.appLanguage != "en"

    /** Starts a conversation about page [pageIndex] (0-based). The microphone permission must be granted. */
    fun start(doc: PdfDocument, docUri: String, pageIndex: Int, bookName: String) {
        if (active) return
        attempt = 0
        _ui.value = LiveUi(LivePhase.CONNECTING, micOn = true, showText = prefs.getBoolean("show_text", true), page = pageIndex + 1)
        job = viewModelScope.launch {
            try {
                key = withContext(Dispatchers.IO) { geminiKey() } ?: run {
                    fail(if (fa()) "کلید Gemini پیدا نشد. از تنظیمات یک کلید API اضافه کنید." else "No Gemini API key found. Add one in Settings.")
                    return@launch
                }
                val s = container.settings.state.value
                val pageText = when (val ex = container.pageText.extract(doc, docUri, pageIndex, s)) {
                    is PT.Ok -> ex.text
                    PT.NoText -> ""
                    is PT.Fail -> { fail("⚠ " + ex.message); return@launch }
                }
                pageImage = try {
                    withContext(Dispatchers.IO) {
                        val out = java.io.ByteArrayOutputStream()
                        doc.render(pageIndex, 1400).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
                        out.toByteArray()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null // the text still goes with the instruction
                }
                instruction = buildInstruction(bookName, pageIndex + 1, pageText.take(14000))
                connect()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(e.message ?: "error")
            }
        }
    }

    private suspend fun geminiKey(): String? {
        val dao = container.aiDao
        for (p in dao.providers().filter { it.enabled && it.type == ProviderTypes.GEMINI }) {
            val keys = dao.keysFor(p.id).filter { it.status != KeyStatus.INVALID.name && it.status != KeyStatus.DISABLED.name }
            val now = System.currentTimeMillis()
            val k = keys.firstOrNull { it.cooldownUntil <= now } ?: keys.firstOrNull() ?: continue
            return try { SecretBox.decrypt(k.secret) } catch (_: Exception) { null }
        }
        return null
    }

    private fun buildInstruction(book: String, page: Int, text: String): String =
        "You are a knowledgeable, friendly voice tutor inside a PDF reader. The user is reading the book \"$book\", page $page, " +
            "and talks to you about it.\n" +
            "The page text at the end is CONTEXT that shows what the user is looking at. It is NOT a limit on what you may talk " +
            "about. Answer every question, whether it is about the page, the rest of the book, its subject, or anything else, " +
            "with your full general knowledge, and use the page text whenever it helps. NEVER answer that the page has no " +
            "information about something or that you can only talk about the page: if the page does not cover it, simply answer " +
            "from your own knowledge (at most one short clause such as \"this is beyond the page, but...\"). When the user says " +
            "\"this\", \"here\", \"this figure\" or \"this table\", they mean what is on the page.\n" +
            "Language: the user normally speaks Persian (Farsi), often with English technical terms, and may be quiet or unclear. " +
            "Understand Persian speech even when it is soft, fast or accented, and do not guess another language for it. " +
            "Always answer in the language the user speaks (Persian by default). Keep technical terms in their original language.\n" +
            "Style: answer by voice in short, natural spoken sentences; no lists, no markdown, no reading out symbols. " +
            "If the page text is empty or garbled, say so briefly and still help from your own knowledge.\n\n" +
            "You are also sent a picture of the whole page: look at it for figures, tables, formulas and layout.\n\n" +
            "=== PAGE $page TEXT ===\n$text\n=== END OF PAGE TEXT ==="

    // The newest model first; the second is the long-standing native-audio model.
    private val models = listOf("gemini-3.8-live", "gemini-2.5-flash-native-audio-latest")

    private fun connect() {
        val p = LivePlayer(
            getApplication(),
            onLevel = { if (_ui.value.phase == LivePhase.SPEAKING) _level.value = it },
            onIdle = {
                if (modelTurnDone && _ui.value.phase == LivePhase.SPEAKING) {
                    _ui.update { it.copy(phase = LivePhase.LISTENING) }
                    _level.value = 0f
                }
            },
        )
        player = p
        val c = GeminiLiveClient(object : GeminiLiveClient.Listener {
            override fun onReady() {
                p.start()
                pageImage?.let { client?.sendImage(it) }
                if (_ui.value.micOn) startMic()
                _ui.update { it.copy(phase = LivePhase.LISTENING, hint = true) }
                viewModelScope.launch {
                    delay(2500)
                    _ui.update { it.copy(hint = false) }
                }
            }

            override fun onAudio(pcm: ByteArray, rate: Int) {
                // A new answer starts: the text of the previous one goes away.
                if (bargedIn && !modelTurnDone) return // the rest of the answer that was talked over
                if (modelTurnDone) {
                    modelTurnDone = false
                    bargedIn = false
                    _ui.update { it.copy(modelText = "") }
                }
                if (_ui.value.phase != LivePhase.SPEAKING) _ui.update { it.copy(phase = LivePhase.SPEAKING) }
                p.play(pcm)
            }

            override fun onInputText(text: String) {
                if (!userTurnOpen) {
                    userTurnOpen = true
                    pageImage?.let { client?.sendImage(it) } // inside this turn, so that the model has it in view
                    val fresh = modelTurnDone
                    _ui.update { it.copy(userText = text.trimStart(), modelText = if (fresh) "" else it.modelText) }
                } else {
                    _ui.update { it.copy(userText = it.userText + text) }
                }
            }

            override fun onOutputText(text: String) {
                userTurnOpen = false
                _ui.update { it.copy(modelText = it.modelText + text) }
            }

            override fun onTurnComplete() {
                modelTurnDone = true
                userTurnOpen = false
            }

            override fun onInterrupted() {
                p.flush()
                modelTurnDone = true
                userTurnOpen = false
                _ui.update { it.copy(phase = LivePhase.LISTENING) }
                _level.value = 0f
            }

            override fun onFailure(message: String, beforeReady: Boolean) {
                // The model is not offered to this key: try the next one before giving up.
                if (beforeReady && attempt + 1 < models.size && !message.contains("کلید")) {
                    attempt++
                    stopAudio()
                    connect()
                } else {
                    fail(message)
                }
            }

            override fun onClosed() {
                fail(if (fa()) "گفت‌وگو به پایان رسید (محدودیت زمانی نشست). دوباره شروع کنید." else "The session ended (time limit). Start again.")
            }
        })
        client = c
        c.connect(key, models[attempt], instruction, "Kore")
    }

    private fun startMic() {
        if (mic != null) return
        mic = LiveMic(getApplication()) { pcm, rms ->
            val p = player
            if (bargedIn || p?.micShouldMute() != true) {
                heldBack.clear()
                loudFrames = 0
                if (p?.micShouldMute() != true) echoFrames = 0
                client?.sendAudio(pcm)
            } else {
                // The speaker is playing. What the microphone hears is mostly its echo; a voice clearly above that is the user.
                heldBack.addLast(pcm)
                if (heldBack.size > 5) heldBack.removeFirst()
                echoFrames++
                val loud = echoFrames > 8 && rms > maxOf(echoLevel * 2.2f, 0.045f)
                if (loud) loudFrames++ else {
                    loudFrames = 0
                    echoLevel = if (echoFrames == 1) rms else echoLevel * 0.9f + rms * 0.1f
                }
                if (loudFrames >= 3) {
                    bargedIn = true
                    p.flush()
                    heldBack.forEach { client?.sendAudio(it) }
                    heldBack.clear()
                    _ui.update { it.copy(phase = LivePhase.LISTENING) }
                }
            }
            if (_ui.value.phase == LivePhase.LISTENING) _level.value = rms
        }.also { it.start() }
    }

    fun toggleMic() {
        val on = !_ui.value.micOn
        _ui.update { it.copy(micOn = on) }
        if (_ui.value.phase == LivePhase.OFF || _ui.value.phase == LivePhase.ERROR) return
        if (on) startMic() else {
            mic?.stop(); mic = null
            client?.sendAudioEnd()
            if (_ui.value.phase == LivePhase.LISTENING) _level.value = 0f
        }
    }

    fun toggleText() {
        val show = !_ui.value.showText
        prefs.edit().putBoolean("show_text", show).apply()
        _ui.value = _ui.value.copy(showText = show)
    }

    private fun stopAudio() {
        mic?.stop(); mic = null
        player?.stop(); player = null
        client?.close(); client = null
    }

    private fun fail(message: String) {
        stopAudio()
        _level.value = 0f
        _ui.update { it.copy(phase = LivePhase.ERROR, error = message) }
    }

    /** Ends the conversation and releases the microphone. */
    fun stop() {
        job?.cancel()
        stopAudio()
        userTurnOpen = false
        modelTurnDone = false
        bargedIn = false
        _level.value = 0f
        _ui.value = LiveUi(LivePhase.OFF, showText = _ui.value.showText)
    }

    override fun onCleared() {
        stopAudio()
        super.onCleared()
    }
}
