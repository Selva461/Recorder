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
    val paused = MutableStateFlow(false)
    /** Total time spent paused in the current recording. */
    val pausedTotalMs = MutableStateFlow(0L)
    /** When the current pause began (elapsedRealtime), or 0. */
    val pausedAt = MutableStateFlow(0L)
    /** Bookmarks in the current recording, as positions in the audio (ms). */
    val bookmarks = MutableStateFlow<List<Long>>(emptyList())

    /** Recorded audio length so far, excluding pauses. */
    fun elapsedMs(now: Long = android.os.SystemClock.elapsedRealtime()): Long {
        if (!recording.value) return 0L
        val pausing = if (paused.value && pausedAt.value > 0) now - pausedAt.value else 0L
        return (now - recordingStartedAt.value - pausedTotalMs.value - pausing).coerceAtLeast(0L)
    }

    /** While set, the service counts this gesture for practice and never starts/stops recording. */
    val practiceGesture = MutableStateFlow<TriggerGesture?>(null)
    /** Incremented each time a practice gesture is completed. */
    val practiceSuccess = MutableStateFlow(0)
}

/**
 * Foreground service that listens for the user's start/stop gestures and records audio.
 *
 * Gestures are configurable in Settings (button, number of presses, time window, …):
 *  - VOLUME presses: each press changes a system volume setting, watched with a ContentObserver.
 *    The direction (up/down) is known from the change. If the volume is pinned at max/min we
 *    nudge it one step so the next press is visible, and (optionally) restore it afterwards.
 *  - POWER presses: each press turns the display on or off (DisplayManager + screen broadcasts).
 *  - Motion (shake, back tap, twist, flip, wave): see [MotionDetector].
 * Only the sources actually used by the current gestures are registered, so unused triggers
 * cost no battery and can't fire by accident.
 */
class PowerButtonService : Service() {

    companion object {
        const val ACTION_STOP_SERVICE = "com.example.powerrecorder.STOP_SERVICE"
        const val ACTION_TOGGLE_RECORDING = "com.example.powerrecorder.TOGGLE"
        const val ACTION_REFRESH_SETTINGS = "com.example.powerrecorder.REFRESH_SETTINGS"
        const val ACTION_PAUSE_RESUME = "com.example.powerrecorder.PAUSE_RESUME"
        const val ACTION_BOOKMARK = "com.example.powerrecorder.BOOKMARK"
        /** Don't start a recording with less free space than this. */
        private const val MIN_FREE_TO_START = 100L * 1024 * 1024
        /** Stop a running recording (and keep it) when free space falls below this. */
        private const val MIN_FREE_TO_CONTINUE = 30L * 1024 * 1024
        private const val STORAGE_CHECK_MS = 30_000L
        private const val SAVED_CHANNEL_ID = "saved"
        private const val SAVED_NOTIFICATION_ID = 5
        /** After a start/stop fires, ignore further presses for a moment so one burst can't do both. */
        private const val AFTER_TOGGLE_COOLDOWN_MS = 1500L
        /** Volume changes closer together than this belong to the same press (or a slider). */
        private const val LINKED_CHANGE_MS = 80L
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

    // Shake, back tap, twist, flip and wave gestures.
    private var motion: MotionDetector? = null

    private var volumeRegistered = false
    private var powerRegistered = false

    // Gesture progress.
    private var ignoreUntil = 0L
    private var sequenceScreenWasOn = true
    private var volumeBaseline: IntArray? = null

    /** Registers exactly the detectors the current gestures need. */
    private fun updateListeners() {
        AppSettings.init(this)
        val wantVolume = AppSettings.needsVolume()
        val wantPower = AppSettings.needsPower()

        val detector = motion ?: MotionDetector(this, handler) { onEvent(it) }.also { motion = it }
        detector.update()

        if (wantVolume && !volumeRegistered) {
            lastVolumes = snapshotVolumes()
            contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
            volumeRegistered = true
        } else if (!wantVolume && volumeRegistered) {
            contentResolver.unregisterContentObserver(volumeObserver)
            volumeRegistered = false
        }

        if (wantPower && !powerRegistered) {
            lastScreenOn = isScreenOn()
            displayManager.registerDisplayListener(displayListener, handler)
            registerReceiver(screenReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            })
            powerRegistered = true
        } else if (!wantPower && powerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            runCatching { unregisterReceiver(screenReceiver) }
            powerRegistered = false
        }
        resetSequence()
    }

    private val resetPresses = Runnable { resetSequence() }

    private fun resetSequence() {
        pressTimes.clear()
        volumeBaseline = null
        lastSequenceEvent = null
        RecorderState.pressCount.value = 0
    }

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
        displayManager = getSystemService(DisplayManager::class.java)
        AppSettings.init(this)
        // Real volume-button presses, when the accessibility service is turned on.
        ButtonAccessibilityService.onVolumeKey = { onVolumeKey(it) }
        // Detectors are registered in onStartCommand via updateListeners().
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            // Android refused (e.g. restarted in the background on Android 14+): the microphone
            // can only be used if the listener is started from the app. Tell the user.
            TriggerReminder.show(this)
            stopSelf()
            return START_NOT_STICKY
        }
        TriggerReminder.cancel(this)
        RecorderState.serviceRunning.value = true
        updateListeners()
        when (intent?.action) {
            ACTION_TOGGLE_RECORDING -> toggleRecording()
            ACTION_PAUSE_RESUME -> pauseOrResume()
            ACTION_BOOKMARK -> addBookmark()
        }
        refreshTile()
        return START_STICKY
    }

    override fun onDestroy() {
        ButtonAccessibilityService.onVolumeKey = null
        if (RecorderState.recording.value) stopRecording()
        if (volumeRegistered) runCatching { contentResolver.unregisterContentObserver(volumeObserver) }
        motion?.release()
        if (powerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            runCatching { unregisterReceiver(screenReceiver) }
        }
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

    private var lastKeyAt = 0L
    /** Volume just before the event being handled; becomes the baseline if a gesture starts. */
    private var preEventVolumes: IntArray? = null
    /** Last event counted in the current gesture (for the alternating volume pattern). */
    private var lastSequenceEvent: TriggerEvent? = null
    /** Volume changes are ignored until then: the user is dragging a volume slider. */
    private var sliderUntil = 0L
    private var lastRawChangeAt = 0L
    private var lastRawStream = -1

    /** A physical volume button press, from [ButtonAccessibilityService]. */
    private fun onVolumeKey(event: TriggerEvent) {
        if (!AppSettings.needsVolume()) return
        lastKeyAt = SystemClock.elapsedRealtime()
        // The key arrives before the volume changes, so this is the "before" volume.
        preEventVolumes = snapshotVolumes()
        onEvent(event)
    }

    private fun checkVolumeChange() {
        val previous = lastVolumes
        val now = snapshotVolumes()
        var changed = -1
        for (i in now.indices) {
            if (previous.getOrElse(i) { -2 } != now[i]) { changed = i; break }
        }
        lastVolumes = now
        if (changed < 0) return

        val t = SystemClock.elapsedRealtime()
        if (ButtonAccessibilityService.connected.value) {
            // Real presses come from the accessibility service. A volume change is only used as a
            // fallback while the screen is off (where key events may not arrive), and never right
            // after a key press (that change was caused by the key itself).
            if (isScreenOn() || t - lastKeyAt < 600) return
        } else if (isScreenOn() && audioManager.isMusicActive) {
            // Without accurate detection, ignore changes while media plays with the screen on:
            // that's when apps change the volume themselves (e.g. swiping in a video player).
            return
        }

        // Tell real button presses apart from linked streams and sliders:
        //  - One press can change two linked volumes (e.g. ringer + notification) a few ms apart:
        //    a change to a DIFFERENT stream right after the previous one is the same press.
        //  - A slider (system panel or an app) jumps several steps, or moves the SAME stream again
        //    within a few ms; no finger presses a button that fast. Ignore the whole slide.
        val steps = kotlin.math.abs(now[changed] - previous.getOrElse(changed) { now[changed] })
        val sinceLast = t - lastRawChangeAt
        val sameStream = changed == lastRawStream
        lastRawChangeAt = t
        lastRawStream = changed
        if (sinceLast < LINKED_CHANGE_MS && !sameStream) return
        if (steps > 1 || (sameStream && sinceLast < LINKED_CHANGE_MS)) {
            sliderUntil = t + 1000
            resetSequence()
            return
        }
        if (t < sliderUntil) return

        val up = now[changed] > previous.getOrElse(changed) { now[changed] }
        val event = if (up) TriggerEvent.VOLUME_UP else TriggerEvent.VOLUME_DOWN
        // Remember the volume from before this press, to restore it if a gesture completes.
        preEventVolumes = if (previous.size == now.size) previous.copyOf() else null

        if (onEvent(event)) {
            // This press counted toward a gesture: keep the next press detectable at max/min.
            nudgeFromExtreme(watchedStreams[changed], now[changed])
        }
    }

    private fun nudgeFromExtreme(stream: Int, volume: Int) {
        try {
            val max = audioManager.getStreamMaxVolume(stream)
            val min = if (Build.VERSION.SDK_INT >= 28) audioManager.getStreamMinVolume(stream) else 0
            // Only step down from the maximum. Never raise a volume from its minimum: for the
            // ringer that would take the phone out of silent/vibrate mode.
            if (volume >= max && max > min) audioManager.setStreamVolume(stream, max - 1, 0)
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
        if (previous != null && previous != on) onEvent(TriggerEvent.POWER) // one press = one on/off change
    }

    /**
     * Feeds one detected press into the current gesture (start when idle, stop when recording).
     * Returns true if the press counted toward the gesture.
     */
    private fun onEvent(event: TriggerEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < ignoreUntil) return false
        val recording = RecorderState.recording.value
        val callRecording = CallRecorderState.recording.value
        val inCall = isInCall()
        val practice = RecorderState.practiceGesture.value
        // Which recorder this gesture controls, and which gesture to look for:
        //  1. during a call that is being recorded → call stop
        //  2. a voice recording is running → voice stop (also works during a call)
        //  3. during a call → call start
        //  4. otherwise → voice start
        val forCall = Features.CALL_RECORDING && practice == null && inCall && (callRecording || !recording)
        val gesture = practice ?: when {
            forCall && callRecording -> AppSettings.effectiveCallStop()
            forCall -> AppSettings.callStartGesture.value
            recording -> AppSettings.effectiveStop()
            else -> AppSettings.startGesture.value
        }
        if (!gesture.source.matches(event)) return false
        val stopping = if (forCall) callRecording else recording
        val startedAt = if (forCall) CallRecorderState.recordingStartedAt.value else RecorderState.recordingStartedAt.value
        if (practice == null && stopping && now - startedAt < AppSettings.stopGuardMs.value) return false

        val window = AppSettings.pressWindowMs.value
        while (pressTimes.isNotEmpty() && now - pressTimes.first() > window) pressTimes.removeFirst()
        if (pressTimes.isEmpty()) lastSequenceEvent = null
        // Alternating pattern: the same direction twice means the user is just changing the
        // volume, so start over from this press.
        if (gesture.source == TriggerSource.VOLUME_ALTERNATE && event == lastSequenceEvent) {
            pressTimes.clear()
        }
        if (pressTimes.isEmpty()) {
            // Screen state when the gesture began (a power press has already flipped it).
            sequenceScreenWasOn = if (event == TriggerEvent.POWER) !isScreenOn() else isScreenOn()
            volumeBaseline = preEventVolumes
        }
        preEventVolumes = null
        pressTimes.addLast(now)
        lastSequenceEvent = event
        handler.removeCallbacks(resetPresses)

        if (pressTimes.size < gesture.presses) {
            RecorderState.pressCount.value = pressTimes.size
            if (AppSettings.pressTicks.value) vibrate(longArrayOf(0, 25))
            handler.postDelayed(resetPresses, window)
            return true
        }

        if (practice != null) {
            val base = volumeBaseline
            resetSequence()
            if ((event == TriggerEvent.VOLUME_UP || event == TriggerEvent.VOLUME_DOWN) && base != null &&
                AppSettings.restoreVolume.value
            ) scheduleRestore(base)
            ignoreUntil = now + 800
            RecorderState.practiceSuccess.value++
            vibrate(longArrayOf(0, 60, 80, 60))
            return false
        }

        val allowed = when (AppSettings.triggerWhen.value) {
            TriggerWhen.ALWAYS -> true
            TriggerWhen.SCREEN_OFF -> !sequenceScreenWasOn
            TriggerWhen.SCREEN_ON -> sequenceScreenWasOn
        }
        val baseline = volumeBaseline
        resetSequence()
        if (!allowed) return true
        if ((event == TriggerEvent.VOLUME_UP || event == TriggerEvent.VOLUME_DOWN) && baseline != null &&
            AppSettings.restoreVolume.value
        ) scheduleRestore(baseline)
        ignoreUntil = now + AFTER_TOGGLE_COOLDOWN_MS
        if (forCall) toggleCallRecording() else toggleRecording()
        return false // volume already restored; no nudge needed
    }

    /**
     * Restores the volume shortly after the gesture: with key detection, the last press's own
     * volume change is applied just after we see the key, so restoring at once would be undone.
     */
    private fun scheduleRestore(values: IntArray) {
        handler.postDelayed({ restoreVolumes(values) }, 350)
    }

    private fun restoreVolumes(values: IntArray) {
        for (i in watchedStreams.indices) {
            val v = values.getOrNull(i) ?: continue
            if (v < 0) continue
            runCatching {
                if (audioManager.getStreamVolume(watchedStreams[i]) != v) audioManager.setStreamVolume(watchedStreams[i], v, 0)
            }
        }
        lastVolumes = snapshotVolumes()
    }

    /** True while a phone call is connected. */
    private fun isInCall(): Boolean =
        audioManager.mode == AudioManager.MODE_IN_CALL || CallRecorderState.activeCall.value?.isActive == true

    /** Asks the call recorder to start or stop recording the current call (it shows its own notification). */
    private fun toggleCallRecording() {
        val intent = Intent(this, CallRecordingService::class.java)
            .setAction(CallRecordingService.ACTION_TOGGLE_RECORDING)
        try {
            if (CallRecorderState.serviceRunning.value) startService(intent) else startForegroundService(intent)
        } catch (_: Exception) {
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100)) // 3 buzzes = couldn't start
        }
    }

    private fun toggleRecording() {
        if (RecorderState.recording.value) stopRecording() else startRecording()
    }

    // ---------- Recording ----------

    private data class RecorderConfig(val source: Int, val channels: Int, val rate: Int, val bitrate: Int)

    /** Candidate setups for the chosen mic and quality, best first, ending with a safe fallback. */
    private fun recorderConfigs(): List<RecorderConfig> {
        val q = AppSettings.quality.value
        val primary = when (AppSettings.mic.value) {
            MicSource.AUTO, MicSource.ROOM -> MediaRecorder.AudioSource.CAMCORDER
            MicSource.VOICE -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            MicSource.STANDARD -> MediaRecorder.AudioSource.MIC
        }
        return listOf(
            RecorderConfig(primary, q.channels, q.rate, q.bitrate),
            RecorderConfig(MediaRecorder.AudioSource.MIC, q.channels, q.rate, q.bitrate),
            RecorderConfig(MediaRecorder.AudioSource.MIC, 1, 44_100, 96_000),
        ).distinct()
    }

    private fun createRecorder(file: File): MediaRecorder? {
        for (c in recorderConfigs()) {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this)
                    else @Suppress("DEPRECATION") MediaRecorder()
            try {
                r.setAudioSource(c.source)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(c.channels)
                r.setAudioSamplingRate(c.rate)
                r.setAudioEncodingBitRate(c.bitrate)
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
        if (recordingsDir(this).usableSpace < MIN_FREE_TO_START) {
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100)) // 3 buzzes = error
            postInfo("Not enough storage to record", "Free up some space (at least 100 MB) and try again.")
            return
        }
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
        RecorderState.paused.value = false
        RecorderState.pausedAt.value = 0L
        RecorderState.pausedTotalMs.value = 0L
        RecorderState.bookmarks.value = emptyList()
        RecorderState.recording.value = true
        handler.removeCallbacks(storageCheck)
        handler.postDelayed(storageCheck, STORAGE_CHECK_MS)
        // Keep the CPU awake while recording; released on stop. A long safety timeout means
        // the lock can never leak and drain the battery even if the service is killed abnormally.
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerRecorder:rec")
            .apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        AppSettings.autoStopMs.value.takeIf { it > 0 }?.let { handler.postDelayed(autoStop, it) }
        vibrate(longArrayOf(0, 400), feedback = true) // one long buzz = started
        goForeground()
        refreshTile()
    }

    /** Recorder failed mid-way: save what we have and continue in a new file. */
    private fun restartSegment() {
        if (!RecorderState.recording.value) return
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        currentFile?.let { RecordingLibrary.setBookmarks(this, it.name, RecorderState.bookmarks.value) }
        RecorderState.bookmarks.value = emptyList()
        RecorderState.recordingStartedAt.value = SystemClock.elapsedRealtime()
        RecorderState.pausedTotalMs.value = 0L
        RecorderState.paused.value = false
        val file = newFile()
        val r = createRecorder(file)
        recorder = r
        currentFile = file
        RecorderState.currentFile.value = file.absolutePath
        RecorderState.recordingsChanged.value++
        RecordingLibrary.notifyChanged()
        if (r == null) stopRecording()
    }

    private val autoStop = Runnable { if (RecorderState.recording.value) stopRecording() }

    private fun stopRecording() {
        handler.removeCallbacks(autoStop)
        handler.removeCallbacks(storageCheck)
        val file = currentFile
        val length = RecorderState.elapsedMs()
        val marks = RecorderState.bookmarks.value
        var saved = true
        try {
            recorder?.stop()
        } catch (_: Exception) {
            saved = false
            file?.delete() // too short / nothing captured
        }
        recorder?.release()
        recorder = null
        currentFile = null
        if (saved && file != null && file.exists()) {
            RecordingLibrary.setBookmarks(this, file.name, marks)
            if (AppSettings.notifySaved.value) postSaved(file, length, marks.size)
        }
        RecorderState.paused.value = false
        RecorderState.pausedAt.value = 0L
        RecorderState.pausedTotalMs.value = 0L
        RecorderState.bookmarks.value = emptyList()
        RecorderState.recording.value = false
        RecorderState.currentFile.value = null
        RecorderState.recordingsChanged.value++
        RecordingLibrary.notifyChanged()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        vibrate(longArrayOf(0, 150, 150, 150), feedback = true) // two short buzzes = stopped
        goForeground()
        refreshTile()
    }

    /** Pause or resume the current recording (Android 7+ supports this natively). */
    private fun pauseOrResume() {
        val r = recorder ?: return
        if (!RecorderState.recording.value) return
        val now = SystemClock.elapsedRealtime()
        try {
            if (RecorderState.paused.value) {
                r.resume()
                RecorderState.pausedTotalMs.value += now - RecorderState.pausedAt.value
                RecorderState.pausedAt.value = 0L
                RecorderState.paused.value = false
                vibrate(longArrayOf(0, 60), feedback = true)
            } else {
                r.pause()
                RecorderState.pausedAt.value = now
                RecorderState.paused.value = true
                vibrate(longArrayOf(0, 60, 80, 60), feedback = true)
            }
        } catch (_: Exception) {
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100))
        }
        goForeground()
        RecordWidget.update(this)
    }

    /** Marks the current moment so it's easy to jump to later. */
    private fun addBookmark() {
        if (!RecorderState.recording.value) return
        RecorderState.bookmarks.value = RecorderState.bookmarks.value + RecorderState.elapsedMs()
        vibrate(longArrayOf(0, 40))
        goForeground()
    }

    /** Stops (and keeps) the recording before the phone runs out of space. */
    private val storageCheck = object : Runnable {
        override fun run() {
            if (!RecorderState.recording.value) return
            if (recordingsDir(this@PowerButtonService).usableSpace < MIN_FREE_TO_CONTINUE) {
                stopRecording()
                postInfo("Recording stopped: storage almost full", "The recording so far was saved. Free up some space to keep recording.")
            } else {
                handler.postDelayed(this, STORAGE_CHECK_MS)
            }
        }
    }

    private fun savedChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(SAVED_CHANNEL_ID, "Saved recordings", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun postInfo(title: String, text: String) {
        savedChannel()
        val n = Notification.Builder(this, SAVED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(SAVED_NOTIFICATION_ID, n) }
    }

    /** "Recording saved" with Share and Open buttons. */
    private fun postSaved(file: File, lengthMs: Long, bookmarkCount: Int) {
        savedChannel()
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val share = PendingIntent.getActivity(
            this, 21, Intent.createChooser(send, "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(this, 22, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val details = buildString {
            append(formatClock(lengthMs)).append(" · ").append(formatSize(file.length()))
            if (bookmarkCount > 0) append(" · ").append(bookmarkCount).append(if (bookmarkCount == 1) " bookmark" else " bookmarks")
        }
        val n = Notification.Builder(this, SAVED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Recording saved")
            .setContentText(details)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Share", share).build())
            .addAction(Notification.Action.Builder(null, "Open", open).build())
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(SAVED_NOTIFICATION_ID, n) }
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
                null, if (recording) "■ Stop" else "● Record now", toggle).build())
        if (recording) {
            val paused = RecorderState.paused.value
            fun action(a: String, code: Int) = PendingIntent.getService(
                this, code, Intent(this, PowerButtonService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, if (paused) "▶ Resume" else "❚❚ Pause", action(ACTION_PAUSE_RESUME, 2)).build())
                .addAction(Notification.Action.Builder(null, "🔖 Bookmark", action(ACTION_BOOKMARK, 3)).build())
            val marks = RecorderState.bookmarks.value.size
            val extra = if (marks > 0) " · $marks bookmark" + (if (marks > 1) "s" else "") else ""
            if (paused) {
                builder.setContentTitle("❚❚ Paused · ${formatClock(RecorderState.elapsedMs())}")
                    .setContentText("Tap Resume to continue$extra")
                    .setUsesChronometer(false)
                    .setShowWhen(false)
            } else {
                builder.setContentTitle("● Recording")
                    .setContentText(stopHint() + extra)
                    .setUsesChronometer(true)
                    .setWhen(System.currentTimeMillis() - RecorderState.elapsedMs())
                    .setShowWhen(true)
            }
        } else {
            builder.setContentTitle("Ready")
                .setContentText(startHint())
                .setShowWhen(false)
        }
        return builder.build()
    }

    private fun startHint(): String = AppSettings.startGesture.value.let {
        if (it.source == TriggerSource.OFF) "Tap Record now to start" else it.describe().replaceFirstChar(Char::uppercase) + " to start"
    }

    private fun stopHint(): String = AppSettings.effectiveStop().let {
        if (it.source == TriggerSource.OFF) "Tap Stop recording to stop" else it.describe().replaceFirstChar(Char::uppercase) + " to stop"
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Power Recorder", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun refreshTile() {
        RecordWidget.update(this)
        try {
            TileService.requestListeningState(this, ComponentName(this, RecordTileService::class.java))
        } catch (_: Exception) {}
    }

    /** [feedback] = start/stop buzz, which the user can turn off; errors and ticks pass false. */
    private fun vibrate(pattern: LongArray, feedback: Boolean = false) {
        if (feedback && !AppSettings.vibrateFeedback.value) return
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
