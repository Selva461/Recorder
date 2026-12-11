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

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> onVolumeKey?.invoke(TriggerEvent.VOLUME_UP)
                KeyEvent.KEYCODE_VOLUME_DOWN -> onVolumeKey?.invoke(TriggerEvent.VOLUME_DOWN)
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
