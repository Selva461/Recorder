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
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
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
import android.provider.Settings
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
 * Foreground service that detects 3 quick button presses to start/stop recording.
 * Either gesture works, so a phone with a broken volume OR power key is still usable:
 *
 *  - VOLUME presses: each press changes a system volume setting, which we watch with a
 *    ContentObserver. If the volume is pinned at max/min (that press changes nothing), we
 *    nudge it one step back so the next press still registers.
 *  - POWER presses: each press turns the display on or off, which we read from DisplayManager
 *    and the SCREEN_ON/OFF broadcasts.
 *
 * Both sources feed one press counter, so 3 of either kind (or a mix) within PRESS_WINDOW_MS
 * toggles recording. Note: on phones where 3 power presses is the Emergency SOS shortcut,
 * that will fire too — disable it in Settings if you rely on the power-button trigger.
 */
class PowerButtonService : Service() {

    companion object {
        const val ACTION_STOP_SERVICE = "com.example.powerrecorder.STOP_SERVICE"
        const val ACTION_TOGGLE_RECORDING = "com.example.powerrecorder.TOGGLE"
        const val ACTION_REFRESH_SETTINGS = "com.example.powerrecorder.REFRESH_SETTINGS"
        private const val SHAKE_THRESHOLD_G = 2.6f
        private const val SHAKE_WINDOW_MS = 1200L
        private const val SHAKE_COOLDOWN_MS = 2500L
        const val PRESSES_REQUIRED = 3
        const val PRESS_WINDOW_MS = 4000L
        private const val CHANNEL_ID = "power_recorder"
        private const val NOTIFICATION_ID = 1

        fun recordingsDir(context: Context): File =
            File(context.getExternalFilesDir(null), "recordings").apply { mkdirs() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val pressTimes = ArrayDeque<Long>()
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var audioManager: AudioManager

    // Streams we watch for a volume press. Watching several makes detection work whether
    // media is playing, a call is active, or the phone is idle (ringer).
    private val watchedStreams = intArrayOf(
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_RING,
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_VOICE_CALL,
        AudioManager.STREAM_ALARM,
        AudioManager.STREAM_SYSTEM,
    )
    private var lastVolumes = IntArray(0)
    private var lastChangeAt = 0L

    private lateinit var displayManager: DisplayManager
    private var lastScreenOn: Boolean? = null

    // Shake detection (optional, off by default). Two strong shakes within SHAKE_WINDOW_MS
    // toggle recording. Only registered while the setting is on, to save battery.
    private var sensorManager: SensorManager? = null
    private var shakeRegistered = false
    private var lastShakeAt = 0L
    private var shakeCount = 0
    private var lastShakeToggleAt = 0L
    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = Triple(event.values[0], event.values[1], event.values[2])
            val g = kotlin.math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (g < SHAKE_THRESHOLD_G) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastShakeAt < 250) return // same jolt
            shakeCount = if (now - lastShakeAt > SHAKE_WINDOW_MS) 1 else shakeCount + 1
            lastShakeAt = now
            if (shakeCount >= 2 && now - lastShakeToggleAt > SHAKE_COOLDOWN_MS) {
                shakeCount = 0
                lastShakeToggleAt = now
                toggleRecording()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun updateShakeListener() {
        AppSettings.init(this)
        val want = AppSettings.shakeEnabled.value
        val sm = sensorManager ?: getSystemService(SensorManager::class.java).also { sensorManager = it }
        if (want && !shakeRegistered) {
            val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            shakeRegistered = sm.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_UI, handler)
        } else if (!want && shakeRegistered) {
            sm?.unregisterListener(shakeListener)
            shakeRegistered = false
        }
    }

    private val resetPresses = Runnable { pressTimes.clear(); RecorderState.pressCount.value = 0 }

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = checkVolumeChange()
    }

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
        audioManager = getSystemService(AudioManager::class.java)
        lastVolumes = snapshotVolumes()
        contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI, true, volumeObserver
        )
        // Power-button detection via screen on/off.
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
        updateShakeListener()
        if (intent?.action == ACTION_TOGGLE_RECORDING) toggleRecording()
        refreshTile()
        return START_STICKY
    }

    override fun onDestroy() {
        if (RecorderState.recording.value) stopRecording()
        contentResolver.unregisterContentObserver(volumeObserver)
        if (shakeRegistered) sensorManager?.unregisterListener(shakeListener)
        try { displayManager.unregisterDisplayListener(displayListener) } catch (_: Exception) {}
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        handler.removeCallbacksAndMessages(null)
        RecorderState.serviceRunning.value = false
        RecorderState.pressCount.value = 0
        refreshTile()
        super.onDestroy()
    }

    // ---------- Power-button detection ----------

    private fun snapshotVolumes(): IntArray =
        IntArray(watchedStreams.size) { i ->
            try { audioManager.getStreamVolume(watchedStreams[i]) } catch (_: Exception) { -1 }
        }

    private fun checkVolumeChange() {
        val now = IntArray(watchedStreams.size) { i ->
            try { audioManager.getStreamVolume(watchedStreams[i]) } catch (_: Exception) { -1 }
        }
        var changedStream = -1
        for (i in now.indices) {
            if (lastVolumes.getOrElse(i) { -2 } != now[i]) { changedStream = i }
        }
        lastVolumes = now
        if (changedStream < 0) return

        // Debounce: the observer can fire twice for one press. Ignore anything within 150 ms.
        val t = SystemClock.elapsedRealtime()
        if (t - lastChangeAt < 150) return
        lastChangeAt = t

        // If this stream just hit an extreme, nudge it one step back so the NEXT press is
        // still a detectable change. Done quietly with no UI flag.
        nudgeFromExtreme(watchedStreams[changedStream], now[changedStream])

        onPress()
    }

    private fun nudgeFromExtreme(stream: Int, volume: Int) {
        try {
            val max = audioManager.getStreamMaxVolume(stream)
            val min = if (Build.VERSION.SDK_INT >= 28) audioManager.getStreamMinVolume(stream) else 0
            when {
                volume >= max && max > min ->
                    audioManager.setStreamVolume(stream, max - 1, 0)
                volume <= min && max > min ->
                    audioManager.setStreamVolume(stream, min + 1, 0)
            }
            lastVolumes = snapshotVolumes() // don't count our own nudge as a press
        } catch (_: Exception) {}
    }

    private fun isScreenOn(): Boolean {
        val state = try {
            displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.state
        } catch (_: Exception) { null }
        return state == Display.STATE_ON || state == Display.STATE_VR
    }

    private fun checkScreenState() {
        val on = isScreenOn()
        val previous = lastScreenOn
        lastScreenOn = on
        if (previous != null && previous != on) onPress()  // one power press = one on/off change
    }

    private fun onPress() {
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
        // Keep the CPU awake while recording; released on stop. A long safety timeout means
        // the lock can never leak and drain the battery even if the service is killed abnormally.
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerRecorder:rec")
            .apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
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
        RecordingLibrary.notifyChanged()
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
        RecordingLibrary.notifyChanged()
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
                .setContentText("Press volume or power 3× to stop")
                .setUsesChronometer(true)
                .setWhen(startedWallClock)
                .setShowWhen(true)
        } else {
            builder.setContentTitle("Ready")
                .setContentText("Press volume or power 3× to start recording")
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
