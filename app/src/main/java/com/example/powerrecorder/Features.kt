package com.example.powerrecorder

/**
 * Compile-time switches for whole features.
 *
 * CALL_RECORDING is turned off for now: its screens, settings and gestures are hidden and its
 * services/activity are commented out of the manifest. The code is kept so it can be switched
 * back on by setting this to true and uncommenting the manifest entries marked "CALL RECORDING".
 */
object Features {
    const val CALL_RECORDING = false
}
