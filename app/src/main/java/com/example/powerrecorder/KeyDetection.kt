package com.example.powerrecorder

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Accurate volume-button detection is provided by the optional "Power Recorder Buttons" add-on,
 * which contains the Accessibility service. Keeping it in a separate APK lets this app install
 * normally (Play Protect blocks sideloaded apps that declare an Accessibility service).
 *
 * The add-on sends each press as a broadcast that only apps signed with the same key may send.
 */
object KeyDetection {
    const val ADDON_PACKAGE = "com.example.powerrecorder.buttons"
    const val ACTION = "com.example.powerrecorder.action.BUTTON_EVENT"
    const val PERMISSION = "com.example.powerrecorder.permission.BUTTON_EVENTS"
    const val EXTRA_EVENT = "event"
    private val ADDON_SERVICE =
        ComponentName(ADDON_PACKAGE, "com.example.powerrecorder.buttons.ButtonAccessibilityService")

    private val _installed = MutableStateFlow(false)
    private val _connected = MutableStateFlow(false)

    /** The add-on is installed. */
    val installed: StateFlow<Boolean> = _installed
    /** The add-on is installed and its Accessibility service is turned on: accurate mode. */
    val connected: StateFlow<Boolean> = _connected

    fun refresh(context: Context) {
        val isInstalled = runCatching { context.packageManager.getPackageInfo(ADDON_PACKAGE, 0) }.isSuccess
        _installed.value = isInstalled
        _connected.value = isInstalled && accessibilityOn(context)
    }

    private fun accessibilityOn(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == ADDON_SERVICE }
    }
}
