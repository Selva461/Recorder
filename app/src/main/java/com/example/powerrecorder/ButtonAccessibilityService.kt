package com.example.powerrecorder

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Receives presses of the physical volume buttons. This is the only reliable way to tell a real
 * button press apart from an app changing the volume (like swiping in a video player).
 *
 * It never blocks keys (volume still changes normally) and never reads screen content.
 * The user turns it on in Android's Accessibility settings.
 */
class ButtonAccessibilityService : AccessibilityService() {

    companion object {
        private val _connected = MutableStateFlow(false)
        /** True while Android has the service running. */
        val connected: StateFlow<Boolean> = _connected

        /** Set by [PowerButtonService] while it listens; called on the main thread. */
        @Volatile var onVolumeKey: ((TriggerEvent) -> Unit)? = null

        /** Whether the user has turned the service on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, ButtonAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _connected.value = true
    }

    // Chord detection: both volume buttons held down at the same time.
    private var upHeld = false
    private var downHeld = false
    private var chordReported = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val isUp = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val isDown = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!isUp && !isDown) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                if (isUp) upHeld = true else downHeld = true
                onVolumeKey?.invoke(if (isUp) TriggerEvent.VOLUME_UP else TriggerEvent.VOLUME_DOWN)
                if (upHeld && downHeld && !chordReported) {
                    chordReported = true
                    onVolumeKey?.invoke(TriggerEvent.VOLUME_BOTH)
                }
            }
            KeyEvent.ACTION_UP -> {
                if (isUp) upHeld = false else downHeld = false
                if (!upHeld && !downHeld) chordReported = false
            }
        }
        return false // never swallow the key: volume keeps working as usual
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _connected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _connected.value = false
        super.onDestroy()
    }
}
