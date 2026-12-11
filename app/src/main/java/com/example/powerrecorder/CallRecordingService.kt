package com.example.powerrecorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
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
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground microphone service that:
 * 1. Detects call start/end via TelephonyCallback (API 31+) or PhoneStateListener (API 26–30)
 *    using READ_PHONE_STATE, starting on CALL_STATE_OFFHOOK and stopping on CALL_STATE_IDLE.
 * 2. Selects the most capable recording source available:
 *    - Primary (when app holds ROLE_DIALER): tries AudioSource.VOICE_CALL first, then falls back
 *      through VOICE_COMMUNICATION / VOICE_RECOGNITION / MIC if OEM firmware restricts VOICE_CALL.
 *    - Fallback (when not default dialer): uses MediaRecorder with AudioSource.VOICE_RECOGNITION
 *      or AudioSource.VOICE_COMMUNICATION (and warns that Android 10+ usually captures only the
 *      user's own side or silence for non-system, non-dialer apps).
 */
class CallRecordingService : Service() {

    companion object {
        const val ACTION_START_SERVICE = "com.example.powerrecorder.START_SERVICE"
        const val ACTION_STOP_SERVICE = "com.example.powerrecorder.STOP_SERVICE"
        const val ACTION_START_CALL_RECORDING = "com.example.powerrecorder.START_CALL_RECORDING"
        const val ACTION_STOP_CALL_RECORDING = "com.example.powerrecorder.STOP_CALL_RECORDING"
        const val ACTION_TOGGLE_RECORDING = "com.example.powerrecorder.TOGGLE_RECORDING"

        const val EXTRA_CALLER_NUMBER = "extra_caller_number"
        const val EXTRA_FROM_INCALL_SERVICE = "extra_from_incall_service"

        private const val CHANNEL_ID = "call_recorder"
        private const val NOTIFICATION_ID = 2
        private const val CALL_END_CHECK_MS = 2_000L

        fun recordingsDir(context: Context): File =
            File(context.getExternalFilesDir(null), "recordings").apply { mkdirs() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var telephonyManager: TelephonyManager? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var phoneStateRegistered = false

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        telephonyManager = getSystemService(TelephonyManager::class.java)
        registerCallStateObserver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!goForeground()) {
            CallRecorderState.lastError.value =
                "Android blocked starting the foreground microphone service. Open the app and tap Enable."
            stopSelf()
            return START_NOT_STICKY
        }

        CallRecorderState.serviceRunning.value = true
        if (!phoneStateRegistered) {
            registerCallStateObserver()
        }

        when (intent?.action) {
            ACTION_START_CALL_RECORDING -> {
                val number = intent.getStringExtra(EXTRA_CALLER_NUMBER)
                val fromInCall = intent.getBooleanExtra(EXTRA_FROM_INCALL_SERVICE, false)
                if (!CallRecorderState.recording.value) {
                    startRecording(callerNumber = number, fromInCallService = fromInCall)
                }
            }
            ACTION_STOP_CALL_RECORDING -> {
                if (CallRecorderState.recording.value) stopRecording()
            }
            ACTION_TOGGLE_RECORDING -> {
                if (CallRecorderState.recording.value) {
                    stopRecording()
                } else {
                    val number = CallRecorderState.activeCall.value?.number
                    startRecording(callerNumber = number, fromInCallService = CallInCallService.instance != null)
                }
            }
        }

        refreshTile()
        return START_STICKY
    }

    override fun onDestroy() {
        if (CallRecorderState.recording.value) stopRecording()
        unregisterCallStateObserver()
        handler.removeCallbacksAndMessages(null)
        CallRecorderState.serviceRunning.value = false
        CallRecorderState.telephonyCallState.value = TelephonyManager.CALL_STATE_IDLE
        refreshTile()
        super.onDestroy()
    }

    // ---------- Call state detection (TelephonyCallback / PhoneStateListener) ----------

    private fun registerCallStateObserver() {
        if (phoneStateRegistered) return
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val tm = telephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerModernTelephonyCallback(tm)
            } else {
                registerLegacyPhoneStateListener(tm)
            }
            phoneStateRegistered = true
        } catch (se: SecurityException) {
            CallRecorderState.lastError.value = "READ_PHONE_STATE permission is required to detect calls."
        } catch (_: Exception) {
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerModernTelephonyCallback(tm: TelephonyManager) {
        val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                onTelephonyCallState(state)
            }
        }
        tm.registerTelephonyCallback(mainExecutor, cb)
        telephonyCallback = cb
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyPhoneStateListener(tm: TelephonyManager) {
        val listener = object : PhoneStateListener() {
            @Deprecated("Deprecated in API 31")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                onTelephonyCallState(state)
            }
        }
        tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
        legacyPhoneStateListener = listener
    }

    private fun unregisterCallStateObserver() {
        if (!phoneStateRegistered) return
        val tm = telephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
                telephonyCallback = null
            } else {
                @Suppress("DEPRECATION")
                legacyPhoneStateListener?.let { tm.listen(it, PhoneStateListener.LISTEN_NONE) }
                legacyPhoneStateListener = null
            }
        } catch (_: Exception) {
        } finally {
            phoneStateRegistered = false
        }
    }

    private fun onTelephonyCallState(state: Int) {
        CallRecorderState.telephonyCallState.value = state
        when (state) {
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (CallRecorderState.autoRecordEnabled.value && !CallRecorderState.recording.value) {
                    val activeNum = CallRecorderState.activeCall.value?.number
                    startRecording(
                        callerNumber = activeNum,
                        fromInCallService = DialerRoleHelper.isDefaultDialer(this)
                    )
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                if (CallRecorderState.recording.value) {
                    stopRecording()
                }
            }
        }
        goForeground()
    }

    // ---------- Recording ----------

    private data class SourceCandidate(val source: Int, val label: String)

    private fun buildSourceCandidates(isDefaultDialer: Boolean): List<SourceCandidate> {
        val preferredFallback = CallRecorderState.fallbackAudioSource.value
        val otherFallback = if (preferredFallback == FallbackAudioSource.VOICE_RECOGNITION) {
            FallbackAudioSource.VOICE_COMMUNICATION
        } else {
            FallbackAudioSource.VOICE_RECOGNITION
        }

        return if (isDefaultDialer) {
            listOf(
                SourceCandidate(MediaRecorder.AudioSource.VOICE_CALL, "VOICE_CALL (Default Dialer)"),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_COMMUNICATION, "VOICE_COMMUNICATION (Default Dialer)"),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "VOICE_RECOGNITION (Default Dialer)"),
                SourceCandidate(MediaRecorder.AudioSource.MIC, "MIC (Default Dialer)"),
            )
        } else {
            listOf(
                SourceCandidate(preferredFallback.audioSource, "${preferredFallback.label} (Fallback)"),
                SourceCandidate(otherFallback.audioSource, "${otherFallback.label} (Fallback)"),
                SourceCandidate(MediaRecorder.AudioSource.MIC, "MIC (Fallback)"),
            )
        }
    }

    private fun createRecorder(file: File, isDefaultDialer: Boolean): Pair<MediaRecorder, String>? {
        val candidates = buildSourceCandidates(isDefaultDialer)
        for (candidate in candidates) {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            try {
                r.setAudioSource(candidate.source)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(1)
                r.setAudioSamplingRate(44_100)
                r.setAudioEncodingBitRate(128_000)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                r.setOnErrorListener { _, _, _ ->
                    handler.post {
                        CallRecorderState.lastError.value = "MediaRecorder error during call recording."
                        stopRecording()
                    }
                }
                return r to candidate.label
            } catch (_: Exception) {
                try { r.release() } catch (_: Exception) {}
                file.delete()
            }
        }
        return null
    }

    private fun newFile(mode: RecordingMode, callerNumber: String?): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val tag = if (mode == RecordingMode.DIALER_PRIMARY) "dialer" else "fallback"
        val cleanNumber = callerNumber
            ?.replace(Regex("[^0-9+]"), "")
            ?.takeIf { it.isNotBlank() }
            ?.take(16)
        val suffix = if (cleanNumber != null) "_${cleanNumber}_$tag" else "_$tag"
        return File(recordingsDir(this), "Call_${stamp}${suffix}.m4a")
    }

    private fun startRecording(callerNumber: String?, fromInCallService: Boolean) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            CallRecorderState.lastError.value = "RECORD_AUDIO permission is required to record."
            return
        }

        val isDefaultDialer = DialerRoleHelper.isDefaultDialer(this) || fromInCallService
        val mode = if (isDefaultDialer) RecordingMode.DIALER_PRIMARY else RecordingMode.FALLBACK_NON_DIALER
        val file = newFile(mode, callerNumber)

        val result = createRecorder(file, isDefaultDialer)
        if (result == null) {
            CallRecorderState.lastError.value =
                "Could not open any audio source. On Android 10+, set this app as Default Dialer for call audio."
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100))
            return
        }

        val (mediaRecorder, sourceLabel) = result
        recorder = mediaRecorder
        currentFile = file
        CallRecorderState.lastError.value = null
        CallRecorderState.currentFile.value = file.absolutePath
        CallRecorderState.activeRecordingMode.value = mode
        CallRecorderState.activeAudioSourceLabel.value = sourceLabel
        CallRecorderState.recordingStartedAt.value = SystemClock.elapsedRealtime()
        CallRecorderState.recording.value = true

        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CallRecorder:rec")
            .apply { setReferenceCounted(false); acquire(2 * 60 * 60 * 1000L) }

        vibrate(longArrayOf(0, 250))
        notInCallChecks = 0
        handler.removeCallbacks(callEndWatcher)
        handler.postDelayed(callEndWatcher, CALL_END_CHECK_MS)
        goForeground()
        refreshTile()
    }

    /**
     * Safety net so a call recording always stops when the call ends, even without the Phone
     * permission or the default-dialer role: checks the audio mode every few seconds while recording.
     */
    private var notInCallChecks = 0
    private val callEndWatcher = object : Runnable {
        override fun run() {
            if (!CallRecorderState.recording.value) return
            val audio = getSystemService(android.media.AudioManager::class.java)
            val inCall = audio?.mode == android.media.AudioManager.MODE_IN_CALL ||
                CallRecorderState.activeCall.value != null ||
                CallRecorderState.telephonyCallState.value == TelephonyManager.CALL_STATE_OFFHOOK
            notInCallChecks = if (inCall) 0 else notInCallChecks + 1
            if (notInCallChecks >= 2) {
                stopRecording()
            } else {
                handler.postDelayed(this, CALL_END_CHECK_MS)
            }
        }
    }

    private fun stopRecording() {
        handler.removeCallbacks(callEndWatcher)
        val file = currentFile
        var saved = true
        try {
            recorder?.stop()
        } catch (_: Exception) {
            saved = false
            file?.delete()
        }
        if (saved && file != null && (!file.exists() || file.length() < 1024)) {
            saved = false
            file.delete()
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
        currentFile = null
        CallRecorderState.recording.value = false
        CallRecorderState.currentFile.value = null
        CallRecorderState.activeRecordingMode.value = null
        CallRecorderState.activeAudioSourceLabel.value = null
        CallRecorderState.recordingsChanged.value++
        RecordingLibrary.notifyChanged()

        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        if (saved) {
            vibrate(longArrayOf(0, 120, 120, 120))
        } else {
            CallRecorderState.lastError.value =
                "The call recording couldn't be saved: Android didn't give the app any call audio. " +
                    "On most phones only the built-in Phone app can record calls."
            vibrate(longArrayOf(0, 100, 100, 100, 100, 100))
        }
        goForeground()
        refreshTile()
    }

    // ---------- Foreground notification & feedback ----------

    private fun goForeground(): Boolean = try {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun buildNotification(): Notification {
        val recording = CallRecorderState.recording.value
        val isDialer = DialerRoleHelper.isDefaultDialer(this)
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = PendingIntent.getService(
            this, 1,
            Intent(this, CallRecordingService::class.java).setAction(ACTION_TOGGLE_RECORDING),
            PendingIntent.FLAG_IMMUTABLE
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setContentIntent(openApp)
            .setColor(0xFFE5484D.toInt())
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (recording) "■ Stop recording" else "● Record now",
                    toggle
                ).build()
            )

        if (recording) {
            val startedWallClock = System.currentTimeMillis() -
                (SystemClock.elapsedRealtime() - CallRecorderState.recordingStartedAt.value)
            val sourceText = CallRecorderState.activeAudioSourceLabel.value ?: "Recording call"
            builder.setContentTitle("● Recording call")
                .setContentText(sourceText)
                .setUsesChronometer(true)
                .setWhen(startedWallClock)
                .setShowWhen(true)
        } else {
            val modeText = if (isDialer) {
                "Default Dialer active · auto-recording calls"
            } else {
                "Fallback mode · Android 10+ may capture only your voice or silence"
            }
            builder.setContentTitle("Call Recorder ready")
                .setContentText(modeText)
                .setShowWhen(false)
        }
        return builder.build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Call Recorder", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun refreshTile() {
        try {
            TileService.requestListeningState(this, ComponentName(this, RecordTileService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun vibrate(pattern: LongArray) {
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) {
        }
    }
}
