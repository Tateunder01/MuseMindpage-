package app.pdfreader.ai

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * Where the conversation is heard and spoken: a wired or USB headset first, then a Bluetooth headset (AirPods,
 * earbuds), otherwise the loudspeaker. The same device is used for the microphone, so the headset mic works too.
 */
object LiveRoute {
    private fun wired(t: Int) = t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
        t == AudioDeviceInfo.TYPE_USB_HEADSET
    private fun bluetooth(t: Int) = t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
        (Build.VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_BLE_HEADSET)

    /** Switches the phone to call mode and picks the output; returns true when a headset (not the speaker) is used. */
    fun apply(audio: AudioManager): Boolean {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val devices = audio.availableCommunicationDevices
                val pick = devices.firstOrNull { wired(it.type) } ?: devices.firstOrNull { bluetooth(it.type) }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (pick != null && audio.setCommunicationDevice(pick)) return pick.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            } catch (_: Throwable) { }
        }
        val outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasWired = outs.any { wired(it.type) }
        val hasBt = outs.any { bluetooth(it.type) || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        @Suppress("DEPRECATION") run {
            try {
                when {
                    hasWired -> { audio.isSpeakerphoneOn = false; audio.stopBluetoothSco(); audio.isBluetoothScoOn = false }
                    hasBt -> { audio.isSpeakerphoneOn = false; audio.startBluetoothSco(); audio.isBluetoothScoOn = true }
                    else -> { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false; audio.isSpeakerphoneOn = true }
                }
            } catch (_: Throwable) { audio.isSpeakerphoneOn = !(hasWired || hasBt) }
        }
        return hasWired || hasBt
    }

    /** The microphone of the headset that is in use (null: the phone's own microphone). */
    fun input(audio: AudioManager): AudioDeviceInfo? {
        val ins = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return ins.firstOrNull { wired(it.type) } ?: ins.firstOrNull { bluetooth(it.type) }
    }

    fun release(audio: AudioManager, oldMode: Int, oldSpeaker: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            @Suppress("DEPRECATION") run { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false }
        } catch (_: Throwable) { }
        audio.mode = oldMode
        @Suppress("DEPRECATION") run { audio.isSpeakerphoneOn = oldSpeaker }
    }

    /** Calls [onChange] when a headset is plugged in or removed. */
    fun watch(audio: AudioManager, onChange: () -> Unit): android.media.AudioDeviceCallback {
        val cb = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = onChange()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = onChange()
        }
        audio.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
        return cb
    }
}

/** Microphone capture (16 kHz mono) with echo cancellation, so the answer coming out of the speaker is not heard back. */
class LiveMic(context: Context, private val onChunk: (ByteArray, Float) -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var running = false
    @Volatile private var recorder: AudioRecord? = null
    private var watcher: android.media.AudioDeviceCallback? = null
    private var thread: Thread? = null

    private fun pickInput() { try { recorder?.preferredDevice = LiveRoute.input(audio) } catch (_: Throwable) { } }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        thread = Thread({
            val rate = 16000
            val frame = rate / 10 * 2 // 100 ms
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, frame * 4),
                )
            } catch (_: Throwable) { running = false; return@Thread }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); running = false; return@Thread }
            recorder = rec
            pickInput()
            val fx = ArrayList<android.media.audiofx.AudioEffect>()
            try { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.let { it.enabled = true; fx.add(it) } } catch (_: Throwable) { }
            try { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.let { it.enabled = true; fx.add(it) } } catch (_: Throwable) { }
            try {
                rec.startRecording()
                val buf = ByteArray(frame)
                while (running) {
                    var got = 0
                    while (got < frame && running) {
                        val n = rec.read(buf, got, frame - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < frame) break
                    var sum = 0.0
                    for (i in 0 until frame step 2) {
                        val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                        sum += v.toDouble() * v
                    }
                    val rms = sqrt(sum / (frame / 2)).toFloat() / 32768f
                    onChunk(buf.copyOf(), rms)
                }
            } catch (_: Throwable) {
            } finally {
                try { rec.stop() } catch (_: Throwable) { }
                fx.forEach { try { it.release() } catch (_: Throwable) { } }
                recorder = null
                rec.release()
                running = false
            }
        }, "live-mic").also { it.start() }
        // A headset plugged in or taken out during the conversation: the microphone follows.
        if (watcher == null) watcher = LiveRoute.watch(audio) { pickInput() }
    }

    fun stop() {
        running = false
        thread = null
        watcher?.let { try { audio.unregisterAudioDeviceCallback(it) } catch (_: Throwable) { } }
        watcher = null
    }
}

/** Streams the answer (24 kHz mono PCM) to the speaker; [flush] cuts it off at once when the user interrupts. */
class LivePlayer(context: Context, private val onLevel: (Float) -> Unit, private val onIdle: () -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var oldMode = AudioManager.MODE_NORMAL
    private var oldSpeaker = false
    @Volatile private var generation = 0
    private var watcher: android.media.AudioDeviceCallback? = null
    @Volatile private var headset = false
    @Volatile private var sounding = false
    @Volatile private var tailUntil = 0L

    /**
     * True while the phone's own speaker is (or has just been) playing the answer: the microphone then hears the phone,
     * so what it picks up must not be sent (the model took its own voice for the user and answered it). With a headset
     * the microphone cannot hear the sound, so nothing is held back there.
     */
    fun micShouldMute(): Boolean =
        !headset && (sounding || queue.isNotEmpty() || android.os.SystemClock.elapsedRealtime() < tailUntil)

    fun start() {
        if (running) return
        running = true
        oldMode = audio.mode
        @Suppress("DEPRECATION") run { oldSpeaker = audio.isSpeakerphoneOn }
        headset = LiveRoute.apply(audio)
        // A headset plugged in or taken out during the conversation: the sound follows.
        watcher = LiveRoute.watch(audio) { if (running) headset = LiveRoute.apply(audio) }
        thread = Thread({
            val rate = 24000
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                )
                .setBufferSizeInBytes(maxOf(min, rate / 5 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            var seen = generation
            var playing = false
            try {
                while (running) {
                    val chunk = queue.poll(250, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (generation != seen) {
                        seen = generation
                        track.pause(); track.flush(); track.play()
                    }
                    if (chunk == null) {
                        if (playing) {
                            playing = false; sounding = false
                            tailUntil = android.os.SystemClock.elapsedRealtime() + 700L   // the end of the sound is still in the air
                            onLevel(0f); onIdle()
                        }
                        continue
                    }
                    playing = true
                    sounding = true
                    var sum = 0.0
                    for (i in 0 until chunk.size - 1 step 2) {
                        val v = ((chunk[i + 1].toInt() shl 8) or (chunk[i].toInt() and 0xFF)).toShort().toInt()
                        sum += v.toDouble() * v
                    }
                    onLevel(sqrt(sum / (chunk.size / 2).coerceAtLeast(1)).toFloat() / 32768f)
                    track.write(chunk, 0, chunk.size)
                }
            } catch (_: Throwable) {
            } finally {
                try { track.stop() } catch (_: Throwable) { }
                track.release()
            }
        }, "live-player").also { it.start() }
    }

    /** 24 kHz mono 16-bit little-endian samples. */
    fun play(pcm: ByteArray) { if (running) queue.offer(pcm) }

    fun flush() {
        queue.clear()
        tailUntil = android.os.SystemClock.elapsedRealtime() + 400L
        generation++
    }

    fun stop() {
        running = false
        queue.clear()
        thread = null
        watcher?.let { try { audio.unregisterAudioDeviceCallback(it) } catch (_: Throwable) { } }
        watcher = null
        LiveRoute.release(audio, oldMode, oldSpeaker)
    }
}
