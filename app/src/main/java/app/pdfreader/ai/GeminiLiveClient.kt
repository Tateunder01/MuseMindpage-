package app.pdfreader.ai

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * One voice session with the Gemini Live API (WebSocket). Microphone audio goes out as 16 kHz PCM, the answer
 * comes back as 24 kHz PCM together with a transcript of both sides.
 */
class GeminiLiveClient(private val listener: Listener) {
    interface Listener {
        fun onReady()
        fun onAudio(pcm: ByteArray, rate: Int)
        fun onInputText(text: String)
        fun onOutputText(text: String)
        fun onTurnComplete()
        fun onInterrupted()
        /** [beforeReady]: the session never started (wrong model, bad key); the caller may try another model. */
        fun onFailure(message: String, beforeReady: Boolean)
        fun onClosed()
    }

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var finished = false

    fun connect(apiKey: String, model: String, instruction: String, voice: String) {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta." +
            "GenerativeService.BidiGenerateContent?key=$apiKey"
        val setup = JSONObject().put(
            "setup",
            JSONObject()
                .put("model", "models/$model")
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)),
                            ),
                        ),
                )
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction))))
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject()),
        )
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setup.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                end(if (reason.isBlank()) "اتصال بسته شد ($code)" else reason, abnormal = code != 1000)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val http = response?.code
                val msg = when (http) {
                    400, 404 -> "این مدل لایو برای کلید شما در دسترس نیست ($http)"
                    401, 403 -> "کلید API پذیرفته نشد ($http)"
                    429 -> "سهمیه‌ی کلید تمام شده است (429)"
                    else -> t.message ?: "خطای شبکه"
                }
                end(msg, abnormal = true)
            }
        })
    }

    private fun end(message: String, abnormal: Boolean) {
        if (finished) return
        finished = true
        if (abnormal || !ready) listener.onFailure(message, beforeReady = !ready) else listener.onClosed()
    }

    private fun handle(raw: String) {
        val json = try { JSONObject(raw) } catch (_: Exception) { return }
        if (json.has("setupComplete")) {
            ready = true
            listener.onReady()
            return
        }
        json.optJSONObject("error")?.let { end(it.optString("message", "خطای سرویس"), abnormal = true) }
        val content = json.optJSONObject("serverContent") ?: return
        content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let(listener::onInputText)
        content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let(listener::onOutputText)
        content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) {
                val data = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val mime = data.optString("mimeType")
                if (!mime.startsWith("audio/")) continue
                val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                listener.onAudio(Base64.decode(data.optString("data"), Base64.DEFAULT), rate)
            }
        }
        if (content.optBoolean("interrupted")) listener.onInterrupted()
        if (content.optBoolean("turnComplete")) listener.onTurnComplete()
    }

    fun sendAudio(pcm16k: ByteArray) {
        if (!ready) return
        val audio = JSONObject()
            .put("data", Base64.encodeToString(pcm16k, Base64.NO_WRAP))
            .put("mimeType", "audio/pcm;rate=16000")
        socket?.send(JSONObject().put("realtimeInput", JSONObject().put("audio", audio)).toString())
    }

    /** A picture of what the user is looking at (the whole page). */
    fun sendImage(jpeg: ByteArray) {
        if (!ready) return
        val image = JSONObject()
            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            .put("mimeType", "image/jpeg")
        socket?.send(JSONObject().put("realtimeInput", JSONObject().put("video", image)).toString())
    }

    /** The microphone was switched off: tell the model that the audio stream paused. */
    fun sendAudioEnd() {
        if (!ready) return
        socket?.send(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString())
    }

    fun close() {
        finished = true
        socket?.close(1000, "bye")
        socket = null
    }
}
