package com.example.powerrecorder

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile

/**
 * Primary call-handling service when the app holds RoleManager.ROLE_DIALER.
 *
 * Being the device's default phone/dialer app is the only non-system path on modern
 * Android that grants InCallService binding and the highest-privilege call-audio access.
 */
class CallInCallService : InCallService() {

    companion object {
        @Volatile
        var instance: CallInCallService? = null
            private set

        @Volatile
        private var currentCall: Call? = null

        fun answerCall() {
            currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
        }

        fun rejectOrDisconnectCall() {
            val call = currentCall ?: return
            if (call.compatState() == Call.STATE_RINGING) {
                call.reject(false, null)
            } else {
                call.disconnect()
            }
        }

        fun toggleMute() {
            val service = instance ?: return
            val muted = !(CallRecorderState.activeCall.value?.isMuted ?: false)
            service.setMuted(muted)
            updateAudioFlags(isMuted = muted)
        }

        @Suppress("DEPRECATION")
        fun toggleSpeaker() {
            val service = instance ?: return
            val nextSpeaker = !(CallRecorderState.activeCall.value?.isSpeakerOn ?: false)
            service.setAudioRoute(
                if (nextSpeaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
            )
            updateAudioFlags(isSpeakerOn = nextSpeaker)
        }

        private fun updateAudioFlags(isMuted: Boolean? = null, isSpeakerOn: Boolean? = null) {
            val existing = CallRecorderState.activeCall.value ?: return
            CallRecorderState.activeCall.value = existing.copy(
                isMuted = isMuted ?: existing.isMuted,
                isSpeakerOn = isSpeakerOn ?: existing.isSpeakerOn,
            )
        }
    }

    private var connectedAtElapsedMs: Long = 0L

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            handleCallState(call, state)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        currentCall?.unregisterCallback(callCallback)
        currentCall = null
        CallRecorderState.activeCall.value = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        currentCall?.unregisterCallback(callCallback)
        currentCall = call
        connectedAtElapsedMs = 0L
        call.registerCallback(callCallback)

        val state = call.compatState()
        handleCallState(call, state)

        // Show our InCallActivity so the user can answer, control audio, and toggle recording.
        startActivity(
            Intent(this, InCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        if (currentCall === call) {
            currentCall = calls.firstOrNull()
            if (currentCall == null) {
                connectedAtElapsedMs = 0L
                CallRecorderState.activeCall.value = null
                stopCallRecording()
            } else {
                val next = currentCall!!
                next.registerCallback(callCallback)
                handleCallState(next, next.compatState())
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        if (audioState == null) return
        val existing = CallRecorderState.activeCall.value ?: return
        CallRecorderState.activeCall.value = existing.copy(
            isMuted = audioState.isMuted,
            isSpeakerOn = audioState.route == CallAudioState.ROUTE_SPEAKER,
        )
    }

    private fun handleCallState(call: Call, state: Int) {
        val number = call.details?.handle?.schemeSpecificPart
            ?.takeIf { it.isNotBlank() }
            ?: "Unknown number"

        if (state == Call.STATE_ACTIVE && connectedAtElapsedMs == 0L) {
            connectedAtElapsedMs = SystemClock.elapsedRealtime()
        }

        val existing = CallRecorderState.activeCall.value
        CallRecorderState.activeCall.value = ActiveCallUiState(
            number = number,
            state = state,
            isMuted = existing?.isMuted ?: false,
            isSpeakerOn = existing?.isSpeakerOn ?: false,
            connectedAtElapsedMs = connectedAtElapsedMs,
        )

        when (state) {
            Call.STATE_ACTIVE -> {
                if (CallRecorderState.autoRecordEnabled.value) {
                    startCallRecording(number)
                }
            }
            Call.STATE_DISCONNECTED -> {
                stopCallRecording()
            }
        }
    }

    private fun startCallRecording(callerNumber: String) {
        val intent = Intent(this, CallRecordingService::class.java).apply {
            action = CallRecordingService.ACTION_START_CALL_RECORDING
            putExtra(CallRecordingService.EXTRA_CALLER_NUMBER, callerNumber)
            putExtra(CallRecordingService.EXTRA_FROM_INCALL_SERVICE, true)
        }
        try {
            startForegroundService(intent)
        } catch (e: Exception) {
            CallRecorderState.lastError.value = "Could not start recording service: ${e.message}"
        }
    }

    private fun stopCallRecording() {
        if (!CallRecorderState.recording.value) return
        try {
            startService(
                Intent(this, CallRecordingService::class.java)
                    .setAction(CallRecordingService.ACTION_STOP_CALL_RECORDING)
            )
        } catch (_: Exception) {
        }
    }
}

private fun Call.compatState(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) details.state
    else @Suppress("DEPRECATION") state
