package com.example.powerrecorder

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onShowTutorial: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    BackHandler(onBack = onBack)

    val theme by AppSettings.theme.collectAsState()
    val appLock by AppSettings.appLock.collectAsState()
    val running by RecorderState.serviceRunning.collectAsState()
    val autoRecord by CallRecorderState.autoRecordEnabled.collectAsState()
    val libVersion by RecordingLibrary.version.collectAsState()
    val autoDelete by AppSettings.autoDeleteDays.collectAsState()

    var isDialer by remember { mutableStateOf(DialerRoleHelper.isDefaultDialer(ctx)) }
    var batteryOk by remember { mutableStateOf(batteryUnrestricted(ctx)) }
    var deviceSecure by remember { mutableStateOf(AppLock.isDeviceSecure(ctx)) }
    var resumeTick by remember { mutableIntStateOf(0) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                isDialer = DialerRoleHelper.isDefaultDialer(ctx)
                batteryOk = batteryUnrestricted(ctx)
                deviceSecure = AppLock.isDeviceSecure(ctx)
                resumeTick++
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val dialerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDialer = DialerRoleHelper.isDefaultDialer(ctx)
    }

    var storage by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var all by remember { mutableStateOf<List<RecordingItem>>(emptyList()) }
    LaunchedEffect(libVersion, resumeTick) {
        all = withContext(Dispatchers.IO) { RecordingLibrary.loadAll(ctx) }
        storage = all.size to all.sumOf { it.sizeBytes }
    }

    var exporting by remember { mutableStateOf(false) }
    var exportedZip by remember { mutableStateOf<File?>(null) }

    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Section("Appearance", Icons.Rounded.Palette) {
                    Text("Theme", fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { m ->
                            FilterChip(selected = theme == m, onClick = { AppSettings.setTheme(m) }, label = { Text(m.label) })
                        }
                    }
                }
            }
            item {
                Section("Start & stop", Icons.Rounded.GraphicEq) {
                    SwitchRow(
                        title = "Background listener",
                        body = "Needed for button and shake gestures. Runs with a small notification.",
                        checked = running,
                        onChange = { on ->
                            if (on && !hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) permLauncher.launch(neededPerms())
                            else setTriggerListening(ctx, on)
                        },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    TriggerSettings(onChanged = { refreshTriggerSettings(ctx) })
                }
            }
            item {
                Section("Recording", Icons.Rounded.Mic) {
                    RecordingSettings()
                }
            }
            // Call recording is turned off for now (Features.CALL_RECORDING).
            if (Features.CALL_RECORDING) item {
                Section("Call recording", Icons.Rounded.Call) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (isDialer) "Active: this app is your default phone app"
                            else "Needs this app to be your default phone app",
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (isDialer) Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (!isDialer) {
                        FilledTonalButton(
                            onClick = {
                                permLauncher.launch(neededPerms())
                                DialerRoleHelper.createRequestDialerRoleIntent(ctx)?.let { dialerLauncher.launch(it) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Set as default phone app") }
                    } else {
                        SwitchRow(
                            title = "Auto-record every call",
                            body = "Starts when a call connects, stops when it ends.",
                            checked = autoRecord,
                            onChange = { on ->
                                CallRecorderState.autoRecordEnabled.value = on
                                setCallListening(ctx, on)
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Tip: to start or stop recording a call with a gesture instead, set it up in " +
                            "Start & stop → Call recording (above).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "While a call is recorded, a notification stays visible. Recording laws vary by region " +
                            "and often require everyone's consent; you're responsible for using this legally.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section("Privacy", Icons.Rounded.Lock) {
                    SwitchRow(
                        title = "App lock",
                        body = if (deviceSecure) "Ask for your fingerprint, face or PIN when opening the app."
                        else "Set a screen lock on your phone first to use this.",
                        checked = appLock && deviceSecure,
                        enabled = deviceSecure,
                        onChange = { on ->
                            AppSettings.setAppLock(on)
                            if (on) AppLock.markUnlocked()
                        },
                    )
                }
            }
            item {
                Section("Storage", Icons.Rounded.Storage) {
                    Text(
                        storage?.let { (n, bytes) -> "$n recordings · ${formatSize(bytes)}" } ?: "Calculating…",
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(
                        enabled = all.isNotEmpty() && !exporting,
                        onClick = {
                            exporting = true
                            scope.launch {
                                val zip = withContext(Dispatchers.IO) {
                                    runCatching { RecordingLibrary.exportZip(ctx, all) }.getOrNull()
                                }
                                exporting = false
                                if (zip == null) snackbar.showSnackbar("Couldn't create the zip") else exportedZip = zip
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Archive, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Back up all as zip")
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Delete old recordings automatically", fontWeight = FontWeight.Medium)
                    Text("Starred recordings are always kept.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppSettings.AUTO_DELETE_CHOICES.forEach { d ->
                            FilterChip(
                                selected = autoDelete == d,
                                onClick = { AppSettings.setAutoDeleteDays(d) },
                                label = {
                                    Text(when (d) { 0 -> "Never"; 365 -> "After 1 year"; else -> "After $d days" })
                                },
                            )
                        }
                    }
                }
            }
            item {
                Section("Background", Icons.Rounded.BatteryChargingFull) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (batteryOk) "Unrestricted: the trigger and long recordings won't be stopped."
                            else "Battery optimisation is on. Android may stop the trigger in the background.",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!batteryOk) TextButton(onClick = { askBatteryUnrestricted(ctx) }) { Text("Allow") }
                        else Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Idle listening uses system events only (no polling), so battery use is minimal.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section("Help", Icons.Rounded.School) {
                    TextButton(onClick = onShowTutorial) { Text("Show the tutorial again") }
                }
            }
            item {
                Section("About", Icons.Rounded.Info) {
                    Text("Power Recorder $version", fontWeight = FontWeight.Medium)
                    Text(
                        "Recordings and transcripts stay on your phone unless you share them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (exporting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Preparing zip…") },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )
    }
    exportedZip?.let { zip ->
        AlertDialog(
            onDismissRequest = { exportedZip = null },
            title = { Text("Backup ready") },
            text = { Text("${zip.name} · ${formatSize(zip.length())}") },
            confirmButton = {
                TextButton(onClick = { exportedZip = null; shareFiles(ctx, listOf(zip), "application/zip") }) { Text("Share") }
            },
            dismissButton = {
                TextButton(onClick = {
                    exportedZip = null
                    scope.launch {
                        snackbar.showSnackbar(
                            withContext(Dispatchers.IO) { RecordingLibrary.saveToDownloads(ctx, zip, "application/zip") }
                        )
                    }
                }) { Text("Save to Downloads") }
            },
        )
    }
}

@Composable
private fun Section(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
