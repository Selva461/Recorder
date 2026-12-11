package com.example.powerrecorder

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private data class Page(val icon: ImageVector, val title: String, val body: String)

private val PAGES = listOf(
    Page(Icons.Rounded.Mic, "Record in a second",
        "Power Recorder captures meetings and notes the moment you need them, then keeps them organised, " +
            "searchable and easy to share."),
    Page(Icons.Rounded.TouchApp, "Quick-record trigger",
        "Press volume up, down, up, down quickly, from any app, to start recording. Do it again to stop. " +
            "Normal volume changes never match this pattern.\n\n" +
            "One long buzz = started · two short buzzes = stopped.\n\nIn Settings → Start & stop you can change the button and number of presses, or use a shake, back tap, twist, flip or wave instead."),
    Page(Icons.Rounded.BatteryChargingFull, "Permissions",
        "The app needs the microphone, and notifications to show that it's recording. Allowing unrestricted " +
            "battery stops Android from closing the trigger in the background."),
    Page(Icons.Rounded.CheckCircle, "You're all set",
        "Turn on the trigger now, or any time from the home screen."),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    var micOk by remember { mutableStateOf(hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) }
    var batteryOk by remember { mutableStateOf(batteryUnrestricted(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
                batteryOk = batteryUnrestricted(ctx)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    BackHandler(enabled = page > 0) { page-- }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(24.dp)) {
            Row {
                Spacer(Modifier.weight(1f))
                if (page < PAGES.lastIndex) TextButton(onClick = onDone) { Text("Skip") }
            }
            AnimatedContent(targetState = page, label = "page", modifier = Modifier.weight(1f)) { p ->
                val data = PAGES[p]
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.size(112.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(data.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(52.dp))
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(data.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(data.body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                    when (p) {
                        2 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PermissionButton(if (micOk) "Microphone allowed" else "Allow microphone & notifications", micOk) {
                                permLauncher.launch(neededPerms())
                            }
                            Spacer(Modifier.height(10.dp))
                            PermissionButton(if (batteryOk) "Background allowed" else "Allow background use", batteryOk) {
                                askBatteryUnrestricted(ctx)
                            }
                        }
                        PAGES.lastIndex -> FilledTonalButton(
                            enabled = micOk,
                            onClick = { setTriggerListening(ctx, true); onDone() },
                        ) { Text(if (micOk) "Turn on trigger & finish" else "Allow the microphone first") }
                        else -> {}
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PAGES.indices.forEach { i ->
                        Box(
                            Modifier.size(if (i == page) 22.dp else 8.dp, 8.dp).clip(RoundedCornerShape(4.dp)).background(
                                if (i == page) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                            )
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (page > 0) TextButton(onClick = { page-- }) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { if (page < PAGES.lastIndex) page++ else onDone() }) {
                    Text(if (page < PAGES.lastIndex) "Next" else "Done")
                }
            }
        }
    }
}

@Composable
private fun PermissionButton(label: String, done: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = !done, modifier = Modifier.fillMaxWidth()) {
        if (done) {
            Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
            Spacer(Modifier.width(8.dp))
        }
        Text(label)
    }
}
