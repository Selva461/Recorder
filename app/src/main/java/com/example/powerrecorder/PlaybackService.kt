package com.example.powerrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Keeps playback alive in the background and shows media controls (notification, lock screen,
 * headset buttons). It mirrors [Player] and stops itself when nothing is loaded.
 */
class PlaybackService : Service() {

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 3
        private const val ACTION_TOGGLE = "com.example.powerrecorder.playback.TOGGLE"
        private const val ACTION_BACK = "com.example.powerrecorder.playback.BACK"
        private const val ACTION_FORWARD = "com.example.powerrecorder.playback.FORWARD"
        private const val ACTION_CLOSE = "com.example.powerrecorder.playback.CLOSE"
        const val SKIP_MS = 10_000
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var session: MediaSession
    private var noisyRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) Player.pause()
        }
    }

    private val playerListener: () -> Unit = { handler.post { refresh() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW)
        )
        session = MediaSession(this, "PowerRecorder").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Player.resume()
                override fun onPause() = Player.pause()
                override fun onStop() = Player.stop()
                override fun onSeekTo(pos: Long) = Player.seekTo(pos.toInt())
                override fun onFastForward() = Player.skip(SKIP_MS)
                override fun onRewind() = Player.skip(-SKIP_MS)
                override fun onSkipToNext() = Player.skip(SKIP_MS)
                override fun onSkipToPrevious() = Player.skip(-SKIP_MS)
            })
            isActive = true
        }
        Player.addListener(playerListener)
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        noisyRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Player.toggle()
            ACTION_BACK -> Player.skip(-SKIP_MS)
            ACTION_FORWARD -> Player.skip(SKIP_MS)
            ACTION_CLOSE -> Player.stop()
        }
        if (Player.currentPath == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!showNotification()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Player.removeListener(playerListener)
        if (noisyRegistered) runCatching { unregisterReceiver(noisyReceiver) }
        session.isActive = false
        session.release()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun refresh() {
        if (Player.currentPath == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        showNotification()
    }

    private fun showNotification(): Boolean {
        Player.poll()
        val playing = Player.isPlaying
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, Player.currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Power Recorder")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, Player.durationMs.toLong())
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or
                        PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    Player.positionMs.toLong(),
                    if (playing) Player.speed else 0f
                )
                .build()
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(Player.currentTitle)
            .setContentText(if (playing) "Playing" else "Paused")
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setDeleteIntent(serviceIntent(ACTION_CLOSE, 4))
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_rew, "Back 10 seconds", ACTION_BACK, 1))
            .addAction(
                action(
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "Pause" else "Play", ACTION_TOGGLE, 2
                )
            )
            .addAction(action(android.R.drawable.ic_media_ff, "Forward 10 seconds", ACTION_FORWARD, 3))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Close", ACTION_CLOSE, 4))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun serviceIntent(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun action(icon: Int, title: String, action: String, code: Int): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource("android", icon), title, serviceIntent(action, code))
            .build()
}
