package app.pdfreader.ai

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The user's own replicated voice (Gemini voice replication). It belongs to the project of the key that made it. */
object MyVoice {
    const val RATE = 24000
    private const val MODEL = "gemini-3.8-flash-tts"
    private const val API = "https://generativelanguage.googleapis.com/v1beta/"

    private fun prefs(c: Context) = c.getSharedPreferences("my_voice", 0)
    fun exists(c: Context) = !prefs(c).getString("id", "").isNullOrBlank()
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()
    fun enabled(c: Context) = exists(c) && prefs(c).getBoolean("on", false)

    /** Id of the voice in use, or "" when the usual voices are used. */
    fun active(c: Context): String = if (enabled(c)) prefs(c).getString("id", "").orEmpty() else ""

    fun forget(c: Context) = prefs(c).edit().clear().apply()

    /** [keys] are the stored (encrypted) Gemini keys; the first that is accepted keeps the voice. */
    suspend fun create(c: Context, keys: List<String>, sample: ByteArray, consent: ByteArray) = withContext(Dispatchers.IO) {
        fun audio(pcm: ByteArray) = JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav(pcm), Base64.NO_WRAP))
        val body = JSONObject().put("store", true).put(
            "voice",
            JSONObject().put("model", MODEL).put("type", "replicated").put("display_name", "MindPage")
                .put("replicated", JSONObject().put("source_audio", audio(sample)).put("consent_audio", audio(consent))),
        )
        if (keys.isEmpty()) throw java.io.IOException("No Gemini key")
        var error = "No Gemini key"
        for (key in keys) {
            try {
                val id = post("voices", SecretBox.decrypt(key), body).getString("id")
                prefs(c).edit().putString("id", id).putString("key", key).putBoolean("on", true).apply()
                return@withContext
            } catch (e: java.io.IOException) {
                error = e.message.orEmpty()
            }
        }
        throw java.io.IOException(error)
    }

    /** [text] read in the user's voice, as a WAV file. */
    suspend fun speak(c: Context, text: String): ByteArray = withContext(Dispatchers.IO) {
        val p = prefs(c)
        val body = JSONObject().put("model", MODEL)
            .put("input", JSONArray().put(JSONObject().put("type", "user_input").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))))
            .put("response_format", JSONObject().put("type", "audio"))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", p.getString("id", "")))))
        val storedKey = p.getString("key", "").orEmpty()
        if (storedKey.isBlank() || p.getString("id", "").isNullOrBlank()) throw java.io.IOException("My voice is not set up")
        val reply = post("interactions", SecretBox.decrypt(storedKey), body)
        val steps = reply.getJSONArray("steps")
        var data = ""
        for (i in 0 until steps.length()) {
            val content = steps.getJSONObject(i).optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.getJSONObject(j)
                if (part.optString("type") == "audio") data = part.optString("data")
            }
        }
        if (data.isEmpty()) throw java.io.IOException("No audio in the reply")
        val bytes = Base64.decode(data, Base64.DEFAULT)
        if (bytes.size > 4 && String(bytes, 0, 4) == "RIFF") bytes else wav(bytes)
    }

    private fun post(path: String, key: String, body: JSONObject): JSONObject {
        val http = URL(API + path).openConnection() as HttpURLConnection
        try {
            http.requestMethod = "POST"
            http.connectTimeout = 20_000
            http.readTimeout = 120_000
            http.doOutput = true
            http.setRequestProperty("x-goog-api-key", key)
            http.setRequestProperty("Content-Type", "application/json")
            http.outputStream.use { it.write(body.toString().toByteArray()) }
            val ok = http.responseCode in 200..299
            val text = (if (ok) http.inputStream else http.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) throw java.io.IOException("HTTP ${http.responseCode}: ${text.take(300)}")
            return JSONObject(text)
        } finally {
            http.disconnect()
        }
    }

    /** 16-bit mono PCM at [RATE] with a WAV header. */
    fun wav(pcm: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
        h.putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        return h.array() + pcm
    }

    /** Any audio file as 16-bit mono PCM at [RATE], at most [seconds] long. */
    fun decode(c: Context, uri: Uri, seconds: Int = 30): ByteArray {
        val source = MediaExtractor()
        source.setDataSource(c, uri, null)
        val track = (0 until source.trackCount).firstOrNull {
            source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw java.io.IOException("No audio track")
        source.selectTrack(track)
        var format = source.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME) ?: throw java.io.IOException("No audio mime"))
        codec.configure(format, null, null, 0)
        codec.start()
        val out = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var fed = false
        var idle = 0
        var next = 0.0
        try {
            while (out.size() < RATE * 2 * seconds && idle < 200) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, source.sampleTime, 0)
                            source.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                if (o < 0) {
                    idle++
                    continue
                }
                idle = 0
                val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1) else 1
                val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else RATE
                val step = rate.toDouble() / RATE
                val pcm = (codec.getOutputBuffer(o) ?: run { codec.releaseOutputBuffer(o, false); continue }).apply { position(info.offset); limit(info.offset + info.size) }.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val frames = pcm.remaining() / channels
                while (next < frames) {
                    var sum = 0
                    for (ch in 0 until channels) sum += pcm.get(next.toInt() * channels + ch)
                    val v = sum / channels
                    out.write(v and 255)
                    out.write(v shr 8 and 255)
                    next += step
                }
                next -= frames
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            codec.release()
            source.release()
        }
        return out.toByteArray().let { it.copyOf(minOf(it.size, RATE * 2 * seconds)) }
    }
}
