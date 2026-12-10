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
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground service that listens for power-button presses.
 *
 * Android doesn't let normal apps read the power key directly, but every press
 * turns the screen off or on, which fires ACTION_SCREEN_OFF / ACTION_SCREEN_ON.
 * Three of those events within PRESS_WINDOW_MS = three presses.
 * Three presses start recording; three more stop it.
 */
class PowerButtonService : Service() {

    companion object {
        const val ACTION_STOP_SERVICE = "com.example.powerrecorder.STOP_SERVICE"
        const val ACTION_TOGGLE_RECORDING = "com.example.powerrecorder.TOGGLE"
        const val PRESSES_REQUIRED = 3
        const val PRESS_WINDOW_MS = 3000L
        const val MAX_RECORDING_MS = 60 * 60 * 1000L // auto-stop after 1 hour
        private const val CHANNEL_ID = "power_recorder"
        private const val NOTIFICATION_ID = 1

        @Volatile var isRunning = false
            private set
        @Volatile var isRecording = false
            private set

        fun recordingsDir(context: Context): File =
            File(context.getExternalFilesDir(null), "recordings").apply { mkdirs() }
    }

    private val pressTimes = ArrayDeque<Long>()
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val autoStop = Runnable { if (isRecording) stopRecording() }
    private val handler by lazy { android.os.Handler(mainLooper) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF || intent.action == Intent.ACTION_SCREEN_ON) {
                onPowerPress()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_RECORDING -> toggleRecording()
        }
        goForeground()
        isRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        if (isRecording) stopRecording()
        unregisterReceiver(screenReceiver)
        isRunning = false
        super.onDestroy()
    }

    // ---------- Power-button detection ----------

    private fun onPowerPress() {
        val now = SystemClock.elapsedRealtime()
        pressTimes.addLast(now)
        while (pressTimes.isNotEmpty() && now - pressTimes.first() > PRESS_WINDOW_MS) {
            pressTimes.removeFirst()
        }
        if (pressTimes.size >= PRESSES_REQUIRED) {
            pressTimes.clear()
            toggleRecording()
        }
    }

    private fun toggleRecording() {
        if (isRecording) stopRecording() else startRecording()
    }

    // ---------- Recording ----------

    private fun startRecording() {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(recordingsDir(this), "rec_$stamp.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            file.delete()
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100)) // 3 buzzes = error
            return
        }
        recorder = r
        currentFile = file
        isRecording = true
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerRecorder:rec")
            .apply { acquire(MAX_RECORDING_MS + 60_000) }
        handler.postDelayed(autoStop, MAX_RECORDING_MS)
        vibrate(longArrayOf(0, 400)) // one long buzz = started
        goForeground()
    }

    private fun stopRecording() {
        handler.removeCallbacks(autoStop)
        try { recorder?.stop() } catch (_: Exception) { currentFile?.delete() }
        recorder?.release()
        recorder = null
        isRecording = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        vibrate(longArrayOf(0, 150, 150, 150)) // two short buzzes = stopped
        goForeground()
    }

    // ---------- Notification / feedback ----------

    private fun goForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, PowerButtonService::class.java).setAction(ACTION_TOGGLE_RECORDING),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (isRecording) "● Recording… press power 3× to stop"
                   else "Press power button 3× to start recording"
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Power Recorder")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(
                null, if (isRecording) "Stop" else "Record", toggle).build())
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Power Recorder", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun vibrate(pattern: LongArray) {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
