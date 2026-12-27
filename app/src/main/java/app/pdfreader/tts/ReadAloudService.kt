package app.pdfreader.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.pdfreader.MainActivity
import app.pdfreader.ReaderApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps read-aloud alive when the screen is off or the app is in the background, and shows a minimal
 * media notification: the book name and three buttons (back 10 s / play-pause / forward 10 s).
 *  - foreground service of type "mediaPlayback": Android does not freeze the app or cut its network,
 *    so the next chunk / next page is still generated and translated while the phone is locked;
 *  - a partial wake lock and a Wi-Fi lock are held while reading is playing.
 * The service only mirrors the state of [ReadAloudController]; it stops itself when reading ends.
 */
class ReadAloudService : Service() {
    private lateinit var ctrl: ReadAloudController
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var foregroundStarted = false

    private data class Key(val active: Boolean, val playing: Boolean, val title: String)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as ReaderApp
        ctrl = app.container.readAloud
        createChannel()
        session = MediaSession(this, "MindPageReadAloud").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!ctrl.state.value.playing) ctrl.toggle() }
                override fun onPause() { if (ctrl.state.value.playing) ctrl.toggle() }
                override fun onFastForward() { ctrl.seekBy(SEEK_MS) }
                override fun onRewind() { ctrl.seekBy(-SEEK_MS) }
                override fun onSkipToNext() { ctrl.seekBy(SEEK_MS) }
                override fun onSkipToPrevious() { ctrl.seekBy(-SEEK_MS) }
                override fun onStop() { ctrl.stop() }
            })
            isActive = true
        }
        scope.launch {
            ctrl.state
                .map { Key(it.active, it.playing, it.docTitle) }
                .distinctUntilChanged()
                .collectLatest { k ->
                    if (!k.active) {
                        // A short grace period: start() first stops the old session and then begins a new one.
                        delay(1_500)
                        if (!ctrl.state.value.active) shutdown()
                    } else {
                        updateLocks(k.playing)
                        publish()
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() requires a notification within a few seconds: show it right away.
        publish()
        when (intent?.action) {
            ACTION_TOGGLE -> ctrl.toggle()
            ACTION_FORWARD -> ctrl.seekBy(SEEK_MS)
            ACTION_BACK -> ctrl.seekBy(-SEEK_MS)
            ACTION_STOP -> ctrl.stop()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        releaseLocks()
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        super.onDestroy()
    }

    private fun shutdown() {
        releaseLocks()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        foregroundStarted = false
        stopSelf()
    }

    private fun updateLocks(playing: Boolean) {
        if (!playing) { releaseLocks(); return }
        try {
            if (wake == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mindpage:readaloud")
            }
            if (wake?.isHeld != true) wake?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
        try {
            if (wifi == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifi = wm.createWifiLock(mode, "mindpage:readaloud")
                wifi?.setReferenceCounted(false)
            }
            if (wifi?.isHeld != true) wifi?.acquire()
        } catch (_: Exception) {}
    }

    private fun releaseLocks() {
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        try { if (wifi?.isHeld == true) wifi?.release() } catch (_: Exception) {}
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Read aloud", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
    }

    private fun action(code: Int, icon: Int, label: String, action: String): Notification.Action {
        val pi = PendingIntent.getService(
            this, code, Intent(this, ReadAloudService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
    }

    /** Builds the notification from the controller's current state and shows it (or updates it). */
    private fun publish() {
        val s = ctrl.state.value
        val fa = (application as ReaderApp).container.settings.state.value.appLanguage != "en"
        val playing = s.playing
        val title = s.docTitle.ifBlank { "MindPage" }
        try {
            session?.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_STOP,
                    )
                    .setState(
                        if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                        if (playing) 1f else 0f,
                    )
                    .build(),
            )
        } catch (_: Exception) {}

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this, 9, Intent(this, ReadAloudService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        session?.let { style.setMediaSession(it.sessionToken) }
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentIntent(open)
            .setDeleteIntent(stopIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(1, android.R.drawable.ic_media_rew, if (fa) "۱۰ ثانیه عقب" else "Back 10 seconds", ACTION_BACK))
            .addAction(
                if (playing) action(2, android.R.drawable.ic_media_pause, if (fa) "مکث" else "Pause", ACTION_TOGGLE)
                else action(2, android.R.drawable.ic_media_play, if (fa) "پخش" else "Play", ACTION_TOGGLE),
            )
            .addAction(action(3, android.R.drawable.ic_media_ff, if (fa) "۱۰ ثانیه جلو" else "Forward 10 seconds", ACTION_FORWARD))
            .setStyle(style)
            .build()

        if (!foregroundStarted) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, n)
            }
            foregroundStarted = true
        } else {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
        }
    }

    companion object {
        private const val CHANNEL_ID = "read_aloud"
        private const val NOTIF_ID = 4711
        private const val ACTION_TOGGLE = "app.pdfreader.action.TOGGLE"
        private const val ACTION_FORWARD = "app.pdfreader.action.FORWARD_10"
        private const val ACTION_BACK = "app.pdfreader.action.BACK_10"
        private const val SEEK_MS = 10_000
        private const val ACTION_STOP = "app.pdfreader.action.STOP"

        /** Called when reading starts (from the visible app, so starting a foreground service is allowed). */
        fun ensureRunning(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ReadAloudService::class.java))
            } catch (_: Exception) {
                // Reading still works without the service; only background protection is lost.
            }
        }
    }
}
