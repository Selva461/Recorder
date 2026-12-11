package com.example.powerrecorder

import android.Manifest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** One short line shown under each option in the gesture list. */
fun TriggerSource.oneLine(): String = when (this) {
    TriggerSource.VOLUME_ALTERNATE -> "Recommended: up, down, up, down. Normal volume changes never match"
    TriggerSource.VOLUME_BOTH -> "Squeeze both volume buttons at once (needs the Buttons add-on)"
    TriggerSource.ANY_BUTTON -> "Press volume or power quickly, several times"
    TriggerSource.VOLUME_ANY -> "Press either volume button quickly, several times"
    TriggerSource.VOLUME_UP -> "Only volume up counts; lowering volume never triggers"
    TriggerSource.VOLUME_DOWN -> "Only volume down counts; raising volume never triggers"
    TriggerSource.POWER -> "Press the side/power button quickly, several times"
    TriggerSource.SHAKE -> "Shake the phone hard, like shaking a bottle"
    TriggerSource.BACK_TAP -> "Tap the back of the phone with a fingertip"
    TriggerSource.TWIST -> "Flick your wrist, like turning a door handle"
    TriggerSource.FLIP_DOWN -> "Lay the phone screen-down on a table"
    TriggerSource.FLIP_UP -> "Turn a face-down phone screen-up"
    TriggerSource.WAVE -> "Pass your hand over the top of the screen"
    TriggerSource.OFF -> "Use the app, notification or Quick Settings tile"
}

fun TriggerSource.icon(): ImageVector = when (this) {
    TriggerSource.ANY_BUTTON, TriggerSource.VOLUME_ANY, TriggerSource.VOLUME_UP,
    TriggerSource.VOLUME_ALTERNATE, TriggerSource.VOLUME_BOTH -> Icons.AutoMirrored.Rounded.VolumeUp
    TriggerSource.VOLUME_DOWN -> Icons.AutoMirrored.Rounded.VolumeDown
    TriggerSource.POWER -> Icons.Rounded.PowerSettingsNew
    TriggerSource.SHAKE -> Icons.Rounded.Vibration
    TriggerSource.BACK_TAP -> Icons.Rounded.TouchApp
    TriggerSource.TWIST -> Icons.Rounded.ScreenRotation
    TriggerSource.FLIP_DOWN -> Icons.Rounded.FlipToBack
    TriggerSource.FLIP_UP -> Icons.Rounded.FlipToFront
    TriggerSource.WAVE -> Icons.Rounded.WavingHand
    TriggerSource.OFF -> Icons.Rounded.Block
}

private data class Guide(val steps: List<String>, val tips: List<String>, val worksWhen: String)

private fun guideFor(g: TriggerGesture, windowMs: Long, motionScreenOff: Boolean): Guide {
    val n = g.presses
    val secs = windowMs / 1000
    val times = if (n == 1) "once" else "$n times"
    val within = "Do all $n within $secs seconds. Wait a moment between attempts if one doesn't count."
    val buttons = "Works with the screen on or off, in any app."
    val motion = if (motionScreenOff) "Works with the screen on or off (screen-off motion is turned on)."
    else "Works while the screen is on. To use it with the screen off, turn on \"Motion gestures with the screen off\"."
    return when (g.source) {
        TriggerSource.VOLUME_ALTERNATE -> Guide(
            listOf(
                "Press volume UP, then DOWN, then UP, and so on, switching every press.",
                "Do $n presses in total, for example " + List(n) { if (it % 2 == 0) "up" else "down" }.joinToString(", ") + ".",
                "You can start with either button.",
                within,
            ),
            listOf(
                "Pressing the same button twice in a row starts the count again. That's why normal volume " +
                    "changes and dragging the volume slider never trigger this.",
                "Your volume ends up roughly where it started; with \"Restore volume afterwards\" on, it's put back exactly.",
            ),
            "Works with the screen on in any app. With the screen off, it works on most phones while audio is playing.",
        )
        TriggerSource.VOLUME_BOTH -> Guide(
            listOf(
                "Press volume up and volume down at the same time, like a quick squeeze, then let go.",
                if (n > 1) "Do it $n times." else "Once is enough.",
                within,
            ),
            listOf(
                "Needs accurate detection (the optional Buttons add-on). Without it, this gesture can't be seen.",
                "Don't hold both buttons for 3 seconds: on many phones that turns on an accessibility shortcut.",
            ),
            "Works with the screen on in any app once accurate detection is on.",
        )
        TriggerSource.ANY_BUTTON -> Guide(
            listOf("Press the volume or power button $times quickly.", "You can mix them, for example volume, volume, power.", within),
            listOf("Each power press turns the screen on or off. That's normal.",
                "If changing the volume starts recordings by accident, pick \"Volume up only\" or \"Volume down only\", or use more presses."),
            buttons,
        )
        TriggerSource.VOLUME_ANY -> Guide(
            listOf("Press volume up or volume down $times quickly.", within),
            listOf("With \"Restore volume afterwards\" on, your volume goes back to where it was.",
                "If the volume is already at max, start with volume down."),
            "Works with the screen on in any app. With the screen off, it works on most phones while audio is playing.",
        )
        TriggerSource.VOLUME_UP -> Guide(
            listOf("Press volume UP $times quickly.", "Volume down is ignored, so lowering the volume never triggers this.", within),
            listOf("If the volume is already at maximum, the first press may not register; press once more.",
                "With \"Restore volume afterwards\" on, your volume goes back to where it was."),
            "Works with the screen on in any app. With the screen off, it works on most phones while audio is playing.",
        )
        TriggerSource.VOLUME_DOWN -> Guide(
            listOf("Press volume DOWN $times quickly.", "Volume up is ignored, so raising the volume never triggers this.", within),
            listOf("If the volume is already at minimum, the first press may not register; press once more.",
                "With \"Restore volume afterwards\" on, your volume goes back to where it was."),
            "Works with the screen on in any app. With the screen off, it works on most phones while audio is playing.",
        )
        TriggerSource.POWER -> Guide(
            listOf("Press the power (side) button $times quickly.", "The screen turns on and off with each press. That's expected.", within),
            listOf("Many phones open Emergency SOS after 3 or 5 power presses. Use 4 or 6, or turn off the SOS shortcut.",
                "A double press may open the camera on some phones. If so, use 4 presses or turn off that shortcut."),
            buttons,
        )
        TriggerSource.SHAKE -> Guide(
            listOf("Hold the phone firmly.", "Shake it hard $times, with short, sharp movements, like shaking a bottle.", within),
            listOf("Hold on tight.", "Too hard to trigger? Set Motion sensitivity to High. Triggering by accident? Set it to Low."),
            motion,
        )
        TriggerSource.BACK_TAP -> Guide(
            listOf("Hold the phone still in your hand, or lay it flat on a table.",
                "Tap the middle of the back firmly with a fingertip, $times, about two taps per second.", within),
            listOf("Taps work best when the phone is still; walking or bumps can be missed or counted.",
                "Not detecting your taps? Set Motion sensitivity to High and tap a little harder."),
            motion,
        )
        TriggerSource.TWIST -> Guide(
            listOf("Hold the phone upright, like you're looking at it.",
                "Quickly rotate your wrist away and back, like turning a door handle. Do that $times.", within),
            listOf("It's the fast rotation that counts, not how far you turn.",
                "Needs a gyroscope; some budget phones don't have one."),
            motion,
        )
        TriggerSource.FLIP_DOWN -> Guide(
            listOf("Put the phone screen-down on a flat surface.", "Keep it still for about one second.") +
                if (n > 1) listOf("To count again, turn it face up, then face down again. Do this $times in total.") else emptyList(),
            listOf("Great for meetings: put the phone on the table face down to start, turn it over to stop.",
                "Putting the phone face down for any other reason will trigger this too."),
            motion,
        )
        TriggerSource.FLIP_UP -> Guide(
            listOf("Start with the phone lying screen-down.", "Turn it screen-up and hold it still for about one second.") +
                if (n > 1) listOf("Repeat face down → face up $times in total.") else emptyList(),
            listOf("Pairs well with \"Place face down\" to start."),
            motion,
        )
        TriggerSource.WAVE -> Guide(
            listOf("Find the top edge of the screen, near the earpiece and front camera.",
                "Pass your palm over it quickly, about 2 to 5 cm away. Do it $times.", within),
            listOf("Each pass should cover the sensor for less than a second.",
                "Holding the phone to your ear or keeping it in a pocket doesn't count."),
            motion,
        )
        TriggerSource.OFF -> Guide(
            listOf("No gesture. Use the big button in the app,",
                "the Record / Stop button in the notification,",
                "or the Quick Settings tile: swipe down twice, tap the pencil (edit), and drag \"Record\" into your tiles."),
            emptyList(),
            "Always available.",
        )
    }
}

/**
 * How-to sheet for one gesture, with a live practice area. Practice uses the real detectors
 * but never starts or stops a recording.
 */
@Composable
fun GestureGuideDialog(gesture: TriggerGesture, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val window by AppSettings.pressWindowMs.collectAsState()
    val motionScreenOff by AppSettings.motionScreenOff.collectAsState()
    val running by RecorderState.serviceRunning.collectAsState()
    val count by RecorderState.pressCount.collectAsState()
    val successes by RecorderState.practiceSuccess.collectAsState()
    val guide = guideFor(gesture, window, motionScreenOff)
    val canPractice = gesture.source != TriggerSource.OFF

    // Practice mode is on only while this dialog is open.
    DisposableEffect(gesture) {
        if (canPractice) RecorderState.practiceGesture.value = gesture
        onDispose { RecorderState.practiceGesture.value = null }
    }
    val startSuccesses = remember(gesture) { successes }
    var showSuccess by remember { mutableStateOf(false) }
    LaunchedEffect(successes) {
        if (successes > startSuccesses) {
            showSuccess = true
            delay(2500)
            showSuccess = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(gesture.source.icon(), null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(gesture.source.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("How to do it", fontWeight = FontWeight.SemiBold)
                guide.steps.forEachIndexed { i, step ->
                    Row {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(step)
                    }
                }
                Text(guide.worksWhen, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (gesture.source != TriggerSource.OFF) {
                    Text("You'll feel one long buzz when recording starts and two short buzzes when it stops.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (guide.tips.isNotEmpty()) {
                    Text("Tips", fontWeight = FontWeight.SemiBold)
                    guide.tips.forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall) }
                }

                if (canPractice) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Try it now", fontWeight = FontWeight.SemiBold)
                            Text("Practice doesn't record anything.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(10.dp))
                            if (!running) {
                                FilledTonalButton(onClick = {
                                    if (hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) setTriggerListening(ctx, true)
                                }) { Text("Turn on the listener to practise") }
                                if (!hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) {
                                    Text("Allow the microphone on the home screen first.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    repeat(gesture.presses) { i ->
                                        Box(
                                            Modifier.size(14.dp).clip(CircleShape).background(
                                                if (showSuccess || i < count) SuccessGreen
                                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
                                            )
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                AnimatedVisibility(visible = showSuccess) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Detected! That's the gesture.", color = SuccessGreen, fontWeight = FontWeight.Medium)
                                    }
                                }
                                if (!showSuccess) {
                                    Text(
                                        if (count == 0) "Do the gesture now; each dot lights up as it's detected."
                                        else "$count of ${gesture.presses}, keep going",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
    )
}
