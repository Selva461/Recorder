package com.example.powerrecorder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** All start/stop gesture options. [onChanged] lets the running service pick up changes. */
@Composable
fun TriggerSettings(onChanged: () -> Unit) {
    val start by AppSettings.startGesture.collectAsState()
    val stop by AppSettings.stopGesture.collectAsState()
    val same by AppSettings.stopSameAsStart.collectAsState()
    val window by AppSettings.pressWindowMs.collectAsState()
    val guard by AppSettings.stopGuardMs.collectAsState()
    val whenActive by AppSettings.triggerWhen.collectAsState()
    val restore by AppSettings.restoreVolume.collectAsState()
    val vibrate by AppSettings.vibrateFeedback.collectAsState()
    val ticks by AppSettings.pressTicks.collectAsState()
    val sensitivity by AppSettings.shakeSensitivity.collectAsState()
    val motionScreenOff by AppSettings.motionScreenOff.collectAsState()
    val accurateKeys by KeyDetection.connected.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val sensorManager = remember { ctx.getSystemService(android.hardware.SensorManager::class.java) }
    fun hasSensor(type: Int) = sensorManager?.getDefaultSensor(type) != null

    val effectiveStop = if (same) start else stop
    val usesVolume = start.source.usesVolume || effectiveStop.source.usesVolume
    val usesPower = start.source.usesPower || effectiveStop.source.usesPower
    val sources = setOf(start.source, effectiveStop.source)
    val usesMotion = sources.any { it.isMotion }
    val usesSensitivity = sources.any {
        it == TriggerSource.SHAKE || it == TriggerSource.BACK_TAP || it == TriggerSource.TWIST
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GestureEditor(
            title = "Start recording",
            gesture = start,
            onChange = { AppSettings.setStartGesture(it); onChanged() },
        )

        Column {
            SettingSwitch(
                title = "Stop the same way",
                body = if (same) "Stop with: ${start.describe()}" else "Use a different gesture to stop",
                checked = same,
                onChange = { AppSettings.setStopSameAsStart(it); onChanged() },
            )
            if (!same) {
                Spacer(Modifier.height(10.dp))
                GestureEditor(
                    title = "Stop recording",
                    gesture = stop,
                    onChange = { AppSettings.setStopGesture(it); onChanged() },
                )
            }
        }

        Summary(start, effectiveStop)

        if (usesVolume) VolumeDetectionCard()

        val oneWayVolume = setOf(TriggerSource.ANY_BUTTON, TriggerSource.VOLUME_ANY, TriggerSource.VOLUME_UP, TriggerSource.VOLUME_DOWN)
        if (sources.any { it in oneWayVolume }) {
            Hint("Normal volume changes (pressing several times or sliding the volume bar) can match this " +
                "gesture. To prevent that, pick \"Volume up and down, alternating\": changing the volume " +
                "always goes one way, so it never matches.")
        }
        if (TriggerSource.VOLUME_BOTH in sources && !accurateKeys) {
            Hint("\"Both volume buttons together\" only works with accurate detection turned on (see below).")
        }
        if (TriggerSource.FLIP_DOWN in sources) {
            Hint("Placing the phone face down for any reason (for example on a table) will trigger this. " +
                "Great for meetings: put the phone down to start, turn it over to stop.")
        }
        if (TriggerSource.BACK_TAP in sources) {
            Hint("Tap firmly on the back with a fingertip. Works best when the phone is held still or lying " +
                "flat; walking or bumps can be missed or counted. Try the sensitivity setting below.")
        }
        if (TriggerSource.WAVE in sources) {
            Hint("Pass your hand over the top of the screen (near the earpiece), quickly. Covering it for " +
                "longer, like in a pocket or during a call, doesn't count.")
        }
        if (TriggerSource.TWIST in sources && !hasSensor(android.hardware.Sensor.TYPE_GYROSCOPE)) {
            Hint("This phone has no gyroscope, so Twist can't work on it. Pick another gesture.")
        }
        if (TriggerSource.WAVE in sources && !hasSensor(android.hardware.Sensor.TYPE_PROXIMITY)) {
            Hint("This phone has no proximity sensor, so Wave can't work on it. Pick another gesture.")
        }
        if (usesPower && (start.presses == 3 || start.presses == 5 || effectiveStop.presses == 3 || effectiveStop.presses == 5)) {
            Hint("Many phones open Emergency SOS after 3 or 5 power presses. Use 4 or 6 presses, " +
                "or turn off the SOS shortcut in your phone's Safety settings.")
        }

        HorizontalDivider()

        Labeled("Time to finish the presses") {
            Chips(
                options = AppSettings.WINDOW_CHOICES,
                selected = window,
                label = { "${it / 1000} s" },
                onSelect = { AppSettings.setPressWindowMs(it); onChanged() },
            )
        }
        Labeled("Ignore the stop gesture right after starting") {
            Chips(
                options = AppSettings.STOP_GUARD_CHOICES,
                selected = guard,
                label = { if (it == 0L) "Off" else if (it < 60_000) "${it / 1000} s" else "${it / 60_000} min" },
                onSelect = { AppSettings.setStopGuardMs(it); onChanged() },
            )
        }
        Labeled("Gestures work") {
            Dropdown(
                value = whenActive.label,
                options = TriggerWhen.entries,
                optionLabel = { it.label },
                onSelect = { AppSettings.setTriggerWhen(it); onChanged() },
            )
        }
        if (usesSensitivity) {
            Labeled("Motion sensitivity (shake, tap, twist)") {
                Chips(
                    options = ShakeSensitivity.entries,
                    selected = sensitivity,
                    label = { it.label },
                    onSelect = { AppSettings.setShakeSensitivity(it); onChanged() },
                )
            }
        }

        if (usesMotion) {
            SettingSwitch(
                title = "Motion gestures with the screen off",
                body = "Android pauses motion sensors when the screen is off. Turn this on to keep them " +
                    "working; it keeps the processor awake and uses noticeably more battery.",
                checked = motionScreenOff,
                onChange = { AppSettings.setMotionScreenOff(it); onChanged() },
            )
        }

        HorizontalDivider()

        if (usesVolume) {
            SettingSwitch(
                title = "Restore volume afterwards",
                body = "Put the volume back where it was after a volume-button gesture.",
                checked = restore,
                onChange = { AppSettings.setRestoreVolume(it); onChanged() },
            )
        }
        SettingSwitch(
            title = "Vibrate on start and stop",
            body = "One long buzz when recording starts, two short when it stops.",
            checked = vibrate,
            onChange = { AppSettings.setVibrateFeedback(it); onChanged() },
        )
        SettingSwitch(
            title = "Tick on each press",
            body = "A tiny vibration for every press that counts, so you know where you are.",
            checked = ticks,
            onChange = { AppSettings.setPressTicks(it); onChanged() },
        )

        TextButton(onClick = { AppSettings.resetTriggers(); onChanged() }) {
            Icon(Icons.Rounded.RestartAlt, null)
            Spacer(Modifier.width(8.dp))
            Text("Reset gestures to default")
        }
    }
}

/** Quality, microphone and auto-stop options for voice recordings. */
@Composable
fun RecordingSettings() {
    val quality by AppSettings.quality.collectAsState()
    val mic by AppSettings.mic.collectAsState()
    val autoStop by AppSettings.autoStopMs.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Labeled("Quality") {
            Chips(
                options = RecordingQuality.entries,
                selected = quality,
                label = { it.label },
                onSelect = { AppSettings.setQuality(it) },
            )
            Text(quality.detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        Labeled("Microphone") {
            Dropdown(
                value = mic.label,
                options = MicSource.entries,
                optionLabel = { it.label },
                onSelect = { AppSettings.setMic(it) },
            )
            Text(mic.detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        Labeled("Stop automatically after") {
            Chips(
                options = AppSettings.AUTO_STOP_CHOICES,
                selected = autoStop,
                label = {
                    when {
                        it == 0L -> "Never"
                        it < 3_600_000L -> "${it / 60_000} min"
                        else -> "${it / 3_600_000} h"
                    }
                },
                onSelect = { AppSettings.setAutoStopMs(it) },
            )
        }
        Text(
            "Changes apply to the next recording. If the phone can't use the chosen setup, the app " +
                "falls back to the standard microphone automatically.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------- building blocks ----------------

@Composable
private fun GestureEditor(title: String, gesture: TriggerGesture, onChange: (TriggerGesture) -> Unit) {
    var showGuide by remember { mutableStateOf(false) }
    Column {
        Text(title, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Dropdown(
            value = gesture.source.label,
            valueIcon = gesture.source.icon(),
            options = TriggerSource.entries,
            optionLabel = { it.label },
            optionDetail = { it.oneLine() },
            optionIcon = { it.icon() },
            onSelect = {
                if (it != gesture.source) {
                    onChange(TriggerGesture(it, it.defaultPresses))
                    showGuide = true // explain the new gesture straight away
                }
            },
        )
        if (gesture.source != TriggerSource.OFF) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Number of ${gesture.source.noun}", modifier = Modifier.weight(1f))
                FilledTonalIconButton(
                    onClick = { onChange(gesture.copy(presses = gesture.presses - 1)) },
                    enabled = gesture.presses > gesture.source.minPresses,
                ) { Icon(Icons.Rounded.Remove, "Fewer") }
                Text("${gesture.presses}", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 16.dp))
                FilledTonalIconButton(
                    onClick = { onChange(gesture.copy(presses = gesture.presses + 1)) },
                    enabled = gesture.presses < AppSettings.MAX_PRESSES,
                ) { Icon(Icons.Rounded.Add, "More") }
            }
        }
        TextButton(onClick = { showGuide = true }) {
            Icon(Icons.Rounded.Info, null)
            Spacer(Modifier.width(8.dp))
            Text(if (gesture.source == TriggerSource.OFF) "How to start and stop" else "How to do it & practise")
        }
    }
    if (showGuide) GestureGuideDialog(gesture = gesture, onDismiss = { showGuide = false })
}

@Composable
private fun Summary(start: TriggerGesture, stop: TriggerGesture) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text("Start: " + if (start.source == TriggerSource.OFF) "app, notification or tile" else start.describe(),
                fontWeight = FontWeight.Medium)
            Text("Stop: " + if (stop.source == TriggerSource.OFF) "app, notification or tile" else stop.describe(),
                fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.Info, null, tint = WarningAmber, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

@Composable
private fun <T> Dropdown(
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    valueIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    optionDetail: ((T) -> String)? = null,
    optionIcon: ((T) -> androidx.compose.ui.graphics.vector.ImageVector)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = true },
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (valueIcon != null) {
                    Icon(valueIcon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                }
                Text(value, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ArrowDropDown, null)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(
                    leadingIcon = if (optionIcon != null) {
                        { Icon(optionIcon(o), null) }
                    } else null,
                    text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(optionLabel(o))
                            if (optionDetail != null) {
                                Text(optionDetail(o), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    onClick = { open = false; onSelect(o) },
                )
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Status of volume-button detection, with setup for accurate mode (the Buttons add-on). */
@Composable
fun VolumeDetectionCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val accurate by KeyDetection.connected.collectAsState()
    val installed by KeyDetection.installed.collectAsState()
    var showSetup by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (accurate) SuccessGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (accurate) Icons.Rounded.CheckCircle else Icons.Rounded.Info, null,
                    tint = if (accurate) SuccessGreen else WarningAmber,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (accurate) "Volume buttons: accurate" else "Volume buttons: basic detection",
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    accurate -> "Only real presses of the physical buttons count. Volume changes made inside apps " +
                        "(like swiping in a video player) are ignored."
                    installed -> "The Buttons add-on is installed but not turned on yet. Turn it on in Accessibility " +
                        "settings so only real button presses count."
                    else -> "The app sees the volume level change, so slider drags and video-player swipes are " +
                        "filtered out as well as possible. For perfect accuracy, add the optional Buttons add-on."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (!accurate) {
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.Button(onClick = { showSetup = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (installed) "Turn on the Buttons add-on" else "Set up accurate detection")
                }
            }
        }
    }

    if (showSetup) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showSetup = false },
            title = { Text("Make only real button presses count") },
            text = {
                Column(Modifier.verticalScrollCompat(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Accurate detection lives in a small optional add-on, \"Power Recorder Buttons\". " +
                        "It uses Android's Accessibility feature only to notice volume-button presses. It can't read " +
                        "your screen, and the buttons keep changing the volume as usual.")
                    if (!installed) {
                        Text("Install the add-on", fontWeight = FontWeight.SemiBold)
                        Text("1.  Use the file PowerRecorder-Buttons.apk from the same build as this app.")
                        Text("2.  Google Play Protect blocks every app with an Accessibility feature that's installed " +
                            "from a file. Turn it off only while installing: Play Store → your profile picture → " +
                            "Play Protect → ⚙ → turn off \"Scan apps with Play Protect\".")
                        Text("3.  Open PowerRecorder-Buttons.apk and install it.")
                        Text("4.  Turn \"Scan apps with Play Protect\" back on.")
                        Text("Turn it on", fontWeight = FontWeight.SemiBold)
                    }
                    Text("•  Tap Open Accessibility settings below.")
                    Text("•  Find \"Power Recorder button detection\" (often under Downloaded apps or Installed apps), " +
                        "turn it on and tap Allow.")
                    Text("•  Come back here; this card turns green.")
                    Text(
                        "Greyed out or \"Restricted setting\"? (Android 13+.) Tap Add-on info below → ⋮ (top right) → " +
                            "Allow restricted settings, then try again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSetup = false
                    runCatching {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Open Accessibility settings") }
            },
            dismissButton = {
                if (installed) {
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.parse("package:${KeyDetection.ADDON_PACKAGE}"))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }) { Text("Add-on info") }
                } else {
                    TextButton(onClick = { showSetup = false }) { Text("Close") }
                }
            },
        )
    }
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier =
    this.then(Modifier.verticalScroll(rememberScrollState()))
