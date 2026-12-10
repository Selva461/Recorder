package com.example.powerrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.service.quicksettings.TileService
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live state shared between the service, the screen and the Quick Settings tile. */
object RecorderState {
    val serviceRunning = MutableStateFlow(false)
    val recording = MutableStateFlow(false)
    val recordingStartedAt = MutableStateFlow(0L)   // SystemClock.elapsedRealtime()
    val currentFile = MutableStateFlow<String?>(null)
    val pressCount = MutableStateFlow(0)            // presses detected in the current window
    val recordingsChanged = MutableStateFlow(0)
}

/**
 * Foreground service that detects 3 quick power-button presses.
 *
 * Apps can't read the power key directly, but each press turns the display on or off.
 * Old approach: only SCREEN_ON/OFF broadcasts. Android merges those when the screen
 * flips quickly, which is why it failed while the phone was unlocked and in use.
 * New approach: also listen to the display itself (DisplayManager), which reports every
 * on/off change right away. Both sources compare against the last known state, so a
 * change is never counted twice.
 */
class PowerButtonService : Service() {

    companion object {
        const val ACTION_STOP_SERVICE = "com.example.powerrecorder.STOP_SERVICE"
        const val ACTION_TOGGLE_RECORDING = "com.example.powerrecorder.TOGGLE"
        const val PRESSES_REQUIRED = 3
        const val PRESS_WINDOW_MS = 4000L
        private const val CHANNEL_ID = "power_recorder"
        private const val NOTIFICATION_ID = 1

        fun recordingsDir(context: Context): File =
            File(context.getExternalFilesDir(null), "recordings").apply { mkdirs() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val pressTimes = ArrayDeque<Long>()
    private var lastScreenOn: Boolean? = null
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var displayManager: DisplayManager

    private val resetPresses = Runnable { pressTimes.clear(); RecorderState.pressCount.value = 0 }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkScreenState()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) checkScreenState()
        }
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        displayManager = getSystemService(DisplayManager::class.java)
        lastScreenOn = isScreenOn()
        displayManager.registerDisplayListener(displayListener, handler)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            // Android refused (e.g. restarted in background on Android 14+).
            stopSelf()
            return START_NOT_STICKY
        }
        RecorderState.serviceRunning.value = true
        if (intent?.action == ACTION_TOGGLE_RECORDING) toggleRecording()
        refreshTile()
        return START_STICKY
    }

    override fun onDestroy() {
        if (RecorderState.recording.value) stopRecording()
        displayManager.unregisterDisplayListener(displayListener)
        unregisterReceiver(screenReceiver)
        handler.removeCallbacksAndMessages(null)
        RecorderState.serviceRunning.value = false
        RecorderState.pressCount.value = 0
        refreshTile()
        super.onDestroy()
    }

    // ---------- Power-button detection ----------

    private fun isScreenOn(): Boolean {
        val state = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.state
        return state == Display.STATE_ON || state == Display.STATE_VR
    }

    private fun checkScreenState() {
        val on = isScreenOn()
        val previous = lastScreenOn
        lastScreenOn = on
        if (previous != null && previous != on) onPowerPress()
    }

    private fun onPowerPress() {
        val now = SystemClock.elapsedRealtime()
        pressTimes.addLast(now)
        while (pressTimes.isNotEmpty() && now - pressTimes.first() > PRESS_WINDOW_MS) {
            pressTimes.removeFirst()
        }
        handler.removeCallbacks(resetPresses)
        if (pressTimes.size >= PRESSES_REQUIRED) {
            pressTimes.clear()
            RecorderState.pressCount.value = 0
            toggleRecording()
        } else {
            RecorderState.pressCount.value = pressTimes.size
            handler.postDelayed(resetPresses, PRESS_WINDOW_MS)
        }
    }

    private fun toggleRecording() {
        if (RecorderState.recording.value) stopRecording() else startRecording()
    }

    // ---------- Recording ----------

    /**
     * Tries the best setup first: CAMCORDER source records in stereo from the phone's
     * multiple microphones, tuned for room sound (good for meetings with several voices).
     * Falls back to the plain mono mic if the phone doesn't support it.
     */
    private fun createRecorder(file: File): MediaRecorder? {
        val configs = listOf(
            Triple(MediaRecorder.AudioSource.CAMCORDER, 2, 48_000),
            Triple(MediaRecorder.AudioSource.MIC, 2, 48_000),
            Triple(MediaRecorder.AudioSource.MIC, 1, 44_100),
        )
        for ((source, channels, rate) in configs) {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this)
                    else @Suppress("DEPRECATION") MediaRecorder()
            try {
                r.setAudioSource(source)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(channels)
                r.setAudioSamplingRate(rate)
                r.setAudioEncodingBitRate(if (channels == 2) 192_000 else 128_000)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                // If the recorder hits an internal error, keep going in a new file.
                r.setOnErrorListener { _, _, _ -> handler.post { restartSegment() } }
                return r
            } catch (e: Exception) {
                r.release()
                file.delete()
            }
        }
        return null
    }

    private fun newFile(): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        return File(recordingsDir(this), "Recording_$stamp.m4a")
    }

    private fun startRecording() {
        val file = newFile()
        val r = createRecorder(file)
        if (r == null) {
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100)) // 3 buzzes = error
            return
        }
        recorder = r
        currentFile = file
        RecorderState.currentFile.value = file.absolutePath
        RecorderState.recordingStartedAt.value = SystemClock.elapsedRealtime()
        RecorderState.recording.value = true
        // Keep the CPU awake for the whole recording; released only when you stop it.
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerRecorder:rec")
            .apply { setReferenceCounted(false); acquire() }
        vibrate(longArrayOf(0, 400)) // one long buzz = started
        goForeground()
        refreshTile()
    }

    /** Recorder failed mid-way: save what we have and continue in a new file. */
    private fun restartSegment() {
        if (!RecorderState.recording.value) return
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        val file = newFile()
        val r = createRecorder(file)
        recorder = r
        currentFile = file
        RecorderState.currentFile.value = file.absolutePath
        RecorderState.recordingsChanged.value++
        if (r == null) stopRecording()
    }

    private fun stopRecording() {
        try {
            recorder?.stop()
        } catch (_: Exception) {
            currentFile?.delete() // too short / nothing captured
        }
        recorder?.release()
        recorder = null
        currentFile = null
        RecorderState.recording.value = false
        RecorderState.currentFile.value = null
        RecorderState.recordingsChanged.value++
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        vibrate(longArrayOf(0, 150, 150, 150)) // two short buzzes = stopped
        goForeground()
        refreshTile()
    }

    // ---------- Notification / feedback ----------

    private fun goForeground(): Boolean = try {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        true
    } catch (e: Exception) {
        false
    }

    private fun buildNotification(): Notification {
        val recording = RecorderState.recording.value
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = PendingIntent.getService(
            this, 1,
            Intent(this, PowerButtonService::class.java).setAction(ACTION_TOGGLE_RECORDING),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setContentIntent(openApp)
            .setColor(0xFFE5484D.toInt())
            .addAction(Notification.Action.Builder(
                null, if (recording) "■ Stop recording" else "● Record now", toggle).build())
        if (recording) {
            val startedWallClock = System.currentTimeMillis() -
                (SystemClock.elapsedRealtime() - RecorderState.recordingStartedAt.value)
            builder.setContentTitle("● Recording")
                .setContentText("Press power 3× to stop")
                .setUsesChronometer(true)
                .setWhen(startedWallClock)
                .setShowWhen(true)
        } else {
            builder.setContentTitle("Ready")
                .setContentText("Press power 3× to start recording")
                .setShowWhen(false)
        }
        return builder.build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Power Recorder", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun refreshTile() {
        try {
            TileService.requestListeningState(this, ComponentName(this, RecordTileService::class.java))
        } catch (_: Exception) {}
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
