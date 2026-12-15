package com.example.powerrecorder

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Screens of the app. Simple state-based navigation; no extra libraries. */
private sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object Onboarding : Screen
    data class Transcript(val item: RecordingItem) : Screen
}

class MainActivity : ComponentActivity() {

    private lateinit var legacyAuth: ActivityResultLauncher<Intent>
    private var locked by mutableStateOf(false)
    private var lockMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        RecordingLibrary.init(this)
        // Auto-delete old recordings if the user turned that on (off the main thread).
        val appContext = applicationContext
        kotlin.concurrent.thread(name = "cleanup") { runCatching { RecordingLibrary.cleanUpOld(appContext) } }
        legacyAuth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            AppLock.onLegacyResult(result.resultCode == RESULT_OK)
            locked = AppLock.needsUnlock(this)
        }
        enableEdgeToEdge()
        handleWidgetTap(intent)

        setContent {
            val themeMode by AppSettings.theme.collectAsState()
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(dark) {
                val transparent = AndroidColor.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                )
            }
            AppTheme(dark = dark) {
                if (locked) {
                    LockScreen(message = lockMessage, onUnlock = { promptUnlock() })
                } else {
                    AppContent()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleWidgetTap(intent)
    }

    /** The widget opens the app to start recording when the listener isn't running. */
    private fun handleWidgetTap(intent: Intent?) {
        if (intent?.getBooleanExtra(RecordWidget.EXTRA_TOGGLE_RECORD, false) != true) return
        intent.removeExtra(RecordWidget.EXTRA_TOGGLE_RECORD)
        if (hasPerm(this, android.Manifest.permission.RECORD_AUDIO)) {
            toggleRecordingNow(this)
            moveTaskToBack(true) // straight back to the home screen
        }
    }

    override fun onStart() {
        super.onStart()
        restoreTriggerIfWanted(this)
        AppLock.onAppStarted()
        locked = AppLock.needsUnlock(this)
        if (locked) promptUnlock()
    }

    override fun onStop() {
        super.onStop()
        AppLock.onAppStopped()
    }

    private fun promptUnlock() {
        if (AppLock.authInProgress) return
        lockMessage = null
        AppLock.authenticate(
            activity = this,
            legacyLauncher = legacyAuth,
            onSuccess = { locked = false },
            onError = { lockMessage = it },
        )
    }
}

@Composable
private fun AppContent() {
    val onboarded by AppSettings.onboarded.collectAsState()
    var screen by remember { mutableStateOf<Screen>(if (onboarded) Screen.Home else Screen.Onboarding) }

    when (val s = screen) {
        Screen.Onboarding -> OnboardingScreen(onDone = {
            AppSettings.setOnboarded(true)
            screen = Screen.Home
        })
        Screen.Home -> HomeScreen(
            onOpenSettings = { screen = Screen.Settings },
            onOpenTranscript = { screen = Screen.Transcript(it) },
        )
        Screen.Settings -> SettingsScreen(
            onBack = { screen = Screen.Home },
            onShowTutorial = { screen = Screen.Onboarding },
        )
        is Screen.Transcript -> TranscriptScreen(item = s.item, onBack = { screen = Screen.Home })
    }
}

@Composable
private fun LockScreen(message: String?, onUnlock: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("Power Recorder is locked", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                message ?: "Use your fingerprint, face or PIN to open it.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlock) { Text("Unlock") }
        }
    }
}
