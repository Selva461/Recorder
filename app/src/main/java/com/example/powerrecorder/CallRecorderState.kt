package com.example.powerrecorder

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow

enum class RecordingMode(val label: String) {
    DIALER_PRIMARY("Default Dialer (Primary)"),
    FALLBACK_NON_DIALER("Fallback (Non-Dialer)"),
}

enum class FallbackAudioSource(val label: String, val audioSource: Int) {
    VOICE_RECOGNITION("VOICE_RECOGNITION", MediaRecorder.AudioSource.VOICE_RECOGNITION),
    VOICE_COMMUNICATION("VOICE_COMMUNICATION", MediaRecorder.AudioSource.VOICE_COMMUNICATION),
}

data class ActiveCallUiState(
    val number: String,
    val state: Int,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val connectedAtElapsedMs: Long = 0L,
) {
    val isRinging: Boolean get() = state == Call.STATE_RINGING
    val isActive: Boolean get() = state == Call.STATE_ACTIVE

    val stateLabel: String
        get() = when (state) {
            Call.STATE_RINGING -> "Incoming call"
            Call.STATE_DIALING, Call.STATE_CONNECTING -> "Dialing…"
            Call.STATE_ACTIVE -> "In call"
            Call.STATE_HOLDING -> "On hold"
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "Ending call…"
            else -> "Call"
        }
}

/** Shared reactive state between CallInCallService, CallRecordingService, InCallActivity, and MainActivity. */
object CallRecorderState {
    val serviceRunning = MutableStateFlow(false)
    val autoRecordEnabled = MutableStateFlow(true)
    val recording = MutableStateFlow(false)
    val recordingStartedAt = MutableStateFlow(0L)
    val currentFile = MutableStateFlow<String?>(null)
    val activeRecordingMode = MutableStateFlow<RecordingMode?>(null)
    val activeAudioSourceLabel = MutableStateFlow<String?>(null)
    val fallbackAudioSource = MutableStateFlow(FallbackAudioSource.VOICE_RECOGNITION)
    val telephonyCallState = MutableStateFlow(TelephonyManager.CALL_STATE_IDLE)
    val activeCall = MutableStateFlow<ActiveCallUiState?>(null)
    val lastError = MutableStateFlow<String?>(null)
    val recordingsChanged = MutableStateFlow(0)
}

/** Checks and requests Android's Default Phone / Dialer role (ROLE_DIALER). */
object DialerRoleHelper {

    fun isDefaultDialer(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
        } else {
            val telecom = context.getSystemService(TelecomManager::class.java)
            @Suppress("DEPRECATION")
            telecom?.defaultDialerPackage == context.packageName
        }
    }

    fun isDialerRoleAvailable(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager?.isRoleAvailable(RoleManager.ROLE_DIALER) == true
        } else {
            true
        }
    }

    fun createRequestDialerRoleIntent(context: Context): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
            if (!roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) return null
            roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        } else {
            @Suppress("DEPRECATION")
            Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, context.packageName)
            }
        }
    }
}
