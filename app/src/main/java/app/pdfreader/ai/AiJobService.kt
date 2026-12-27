package app.pdfreader.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.pdfreader.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Small bridge between the notification (a separate component) and the running job in the view model. */
object AiJobBridge {
    /** Called when the person taps "Cancel" in the notification. */
    @Volatile var onCancel: (() -> Unit)? = null

    /** Raised each time the person taps the "ready" notification; the app then opens the finished result. */
    val openRequests = MutableStateFlow(0)
}

/**
 * Keeps the process alive while a long task (handout, range translation) is being made, so that leaving the app does
 * not stop it half-way. It shows one ongoing notification with the current step and a cancel button; the finished
 * result is announced by a separate notification that opens the result when tapped.
 */
class AiJobService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            AiJobBridge.onCancel?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val n = ongoing(this, intent?.getStringExtra(EXTRA_TITLE).orEmpty(), intent?.getStringExtra(EXTRA_TEXT).orEmpty(), intent?.getBooleanExtra(EXTRA_FA, true) ?: true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIF_RUN, n)
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_CANCEL = "app.pdfreader.AI_JOB_CANCEL"
        const val ACTION_OPEN = "app.pdfreader.OPEN_AI_RESULT"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_FA = "fa"
        private const val CHANNEL_RUN = "ai_jobs"
        private const val CHANNEL_DONE = "ai_jobs_done"
        private const val NOTIF_RUN = 4711
        private const val NOTIF_DONE = 4712
        @Volatile private var running = false
        @Volatile private var holders = 0

        private fun manager(ctx: Context): NotificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private fun channels(ctx: Context, fa: Boolean) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = manager(ctx)
            if (nm.getNotificationChannel(CHANNEL_RUN) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_RUN, if (fa) "ساخت جزوه و ترجمه" else "Handout and translation", NotificationManager.IMPORTANCE_LOW))
            }
            if (nm.getNotificationChannel(CHANNEL_DONE) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, if (fa) "آماده شد" else "Ready", NotificationManager.IMPORTANCE_DEFAULT))
            }
        }

        private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, MainActivity::class.java).setAction(ACTION_OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun ongoing(ctx: Context, title: String, text: String, fa: Boolean): Notification {
            channels(ctx, fa)
            val cancel = PendingIntent.getService(
                ctx, 2, Intent(ctx, AiJobService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(ctx, CHANNEL_RUN)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setContentIntent(openApp(ctx))
                .addAction(0, if (fa) "لغو" else "Cancel", cancel)
                .build()
        }

        fun begin(ctx: Context, title: String, text: String, fa: Boolean) {
            try {
                holders++
                running = true
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, AiJobService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text).putExtra(EXTRA_FA, fa),
                )
            } catch (_: Throwable) { running = false; holders = (holders - 1).coerceAtLeast(0) }
        }

        fun update(ctx: Context, title: String, text: String, fa: Boolean) {
            if (!running) return
            try { manager(ctx).notify(NOTIF_RUN, ongoing(ctx, title, text, fa)) } catch (_: Throwable) { }
        }

        /** One task less needs the service; it stops when the last one is done. */
        fun end(ctx: Context) {
            holders = (holders - 1).coerceAtLeast(0)
            if (holders > 0) return
            running = false
            try { ctx.stopService(Intent(ctx, AiJobService::class.java)) } catch (_: Throwable) { }
        }

        /** "Your handout is ready": tapping it opens the result. */
        fun done(ctx: Context, title: String, text: String, fa: Boolean) {
            try {
                channels(ctx, fa)
                val n = NotificationCompat.Builder(ctx, CHANNEL_DONE)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(ctx))
                    .build()
                manager(ctx).notify(NOTIF_DONE, n)
            } catch (_: Throwable) { }
        }
    }
}
