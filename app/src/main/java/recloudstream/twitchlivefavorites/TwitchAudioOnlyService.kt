package recloudstream.twitchlivefavorites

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R

/**
 * Foreground service that keeps Twitch audio playing reliably when the phone screen is off
 * or the app is backgrounded in Audio-Only mode.
 */
class TwitchAudioOnlyService : Service() {
    companion object {
        private const val CHANNEL_ID = "twitch_audio_only_channel"
        private const val NOTIFICATION_ID = 42069

        private const val ACTION_START = "recloudstream.twitchlivefavorites.AUDIO_ONLY_START"
        private const val ACTION_UPDATE = "recloudstream.twitchlivefavorites.AUDIO_ONLY_UPDATE"
        private const val ACTION_TOGGLE_PLAY = "recloudstream.twitchlivefavorites.AUDIO_ONLY_TOGGLE_PLAY"
        private const val ACTION_STOP = "recloudstream.twitchlivefavorites.AUDIO_ONLY_STOP"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_IS_PLAYING = "extra_is_playing"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var onTogglePlayPause: (() -> Unit)? = null

        @Volatile
        var onStopAudioOnly: (() -> Unit)? = null

        fun start(context: Context, title: String, isPlaying: Boolean) {
            val intent = Intent(context, TwitchAudioOnlyService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_IS_PLAYING, isPlaying)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun update(context: Context, title: String, isPlaying: Boolean) {
            if (!isRunning) return
            val intent = Intent(context, TwitchAudioOnlyService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_IS_PLAYING, isPlaying)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            if (!isRunning) return
            runCatching {
                context.stopService(Intent(context, TwitchAudioOnlyService::class.java))
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentTitle: String = "Twizzle"
    private var currentIsPlaying: Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureNotificationChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Twizzle::AudioOnlyWakeLock",
        )?.apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L) // Safety cap: 12 hours
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PLAY -> {
                onTogglePlayPause?.invoke()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                onStopAudioOnly?.invoke()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_UPDATE -> {
                intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let {
                    currentTitle = it
                }
                currentIsPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, currentIsPlaying)
            }
        }

        val notification = buildNotification(currentTitle, currentIsPlaying)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Twitch Audio-Only Playback",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps Twitch stream audio playing when your screen is off"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, isPlaying: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIntent = Intent(this, TwitchAudioOnlyService::class.java).apply {
            action = ACTION_TOGGLE_PLAY
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, TwitchAudioOnlyService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleLabel = if (isPlaying) "Pause" else "Play"
        val toggleIcon = if (isPlaying) R.drawable.netflix_pause else R.drawable.ic_baseline_play_arrow_24
        val statusText = if (isPlaying) "Audio-only • Screen off supported" else "Paused • Audio-only"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_live_tv_24)
            .setContentTitle(title)
            .setContentText(statusText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(toggleIcon, toggleLabel, togglePendingIntent)
            .addAction(R.drawable.ic_baseline_close_24, "Stop", stopPendingIntent)
            .build()
    }
}
