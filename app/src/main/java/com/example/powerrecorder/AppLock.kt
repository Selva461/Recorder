package com.example.powerrecorder

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher

/**
 * Locks the app behind the phone's own screen lock (fingerprint, face, PIN, pattern).
 * Nothing is stored by the app; Android does the check. The app re-locks after it has been in
 * the background for [RELOCK_AFTER_MS], so quick trips to the share sheet don't ask again.
 */
object AppLock {
    private const val RELOCK_AFTER_MS = 30_000L

    private var unlocked = false
    private var backgroundedAt = 0L
    var authInProgress = false
        private set

    fun isDeviceSecure(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** Whether the lock screen should be shown now. */
    fun needsUnlock(context: Context): Boolean {
        AppSettings.init(context)
        if (!AppSettings.appLock.value || !isDeviceSecure(context)) return false
        return !unlocked
    }

    fun onAppStopped() {
        if (!authInProgress) backgroundedAt = SystemClock.elapsedRealtime()
    }

    fun onAppStarted() {
        if (unlocked && backgroundedAt > 0 &&
            SystemClock.elapsedRealtime() - backgroundedAt > RELOCK_AFTER_MS
        ) unlocked = false
        backgroundedAt = 0
    }

    fun markUnlocked() { unlocked = true; authInProgress = false }

    /**
     * Shows the system authentication UI. On Android 10+ this is the biometric prompt with a
     * PIN/pattern fallback; on older versions the confirm-credential screen via [legacyLauncher].
     */
    fun authenticate(
        activity: ComponentActivity,
        legacyLauncher: ActivityResultLauncher<Intent>,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        authInProgress = true
        val title = "Unlock Power Recorder"
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                markUnlocked(); onSuccess()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                authInProgress = false; onError(errString.toString())
            }
        }
        when {
            Build.VERSION.SDK_INT >= 30 -> BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .build()
                .authenticate(CancellationSignal(), activity.mainExecutor, callback)

            Build.VERSION.SDK_INT >= 29 -> {
                @Suppress("DEPRECATION")
                val prompt = BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .setDeviceCredentialAllowed(true)
                    .build()
                prompt.authenticate(CancellationSignal(), activity.mainExecutor, callback)
            }

            else -> {
                val km = activity.getSystemService(KeyguardManager::class.java)
                @Suppress("DEPRECATION")
                val intent = km?.createConfirmDeviceCredentialIntent(title, null)
                if (intent == null) {
                    markUnlocked(); onSuccess()
                } else {
                    legacyLauncher.launch(intent)
                }
            }
        }
    }

    fun onLegacyResult(ok: Boolean) {
        if (ok) markUnlocked() else authInProgress = false
    }
}
