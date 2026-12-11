package com.example.powerrecorder.buttons

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Sees presses of the physical volume buttons and forwards them to Power Recorder. This is the
 * only reliable way to tell a real button press from an app changing the volume.
 *
 * It never blocks keys (volume still changes normally) and never reads screen content. Events
 * go only to the Power Recorder package and require a signature permission it defines.
 */
class ButtonAccessibilityService : AccessibilityService() {

    companion object {
        private const val TARGET_PACKAGE = "com.example.powerrecorder"
        private const val ACTION = "com.example.powerrecorder.action.BUTTON_EVENT"
        private const val EXTRA_EVENT = "event"
    }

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
                send(if (isUp) "VOLUME_UP" else "VOLUME_DOWN")
                if (upHeld && downHeld && !chordReported) {
                    chordReported = true
                    send("VOLUME_BOTH")
                }
            }
            KeyEvent.ACTION_UP -> {
                if (isUp) upHeld = false else downHeld = false
                if (!upHeld && !downHeld) chordReported = false
            }
        }
        return false // never swallow the key
    }

    private fun send(event: String) {
        // Power Recorder only accepts this from apps holding its signature permission.
        sendBroadcast(Intent(ACTION).setPackage(TARGET_PACKAGE).putExtra(EXTRA_EVENT, event))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}
}
