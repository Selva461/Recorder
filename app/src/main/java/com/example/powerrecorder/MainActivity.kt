package com.example.powerrecorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Red = Color(0xFFE5484D)
private val Green = Color(0xFF3DD68C)

private val AppColors = darkColorScheme(
    primary = Red,
    onPrimary = Color.White,
    secondary = Color(0xFF8E9BFF),
    background = Color(0xFF0E0F13),
    surface = Color(0xFF0E0F13),
    surfaceVariant = Color(0xFF1B1D24),
    onSurfaceVariant = Color(0xFFA6A9B6),
    secondaryContainer = Color(0xFF262935),
    onSecondaryContainer = Color.White,
)

class MainActivity : ComponentActivity() {
    private val player = AudioPlayer()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = AppColors) { MainScreen(player) }
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

// ---------------- helpers ----------------

private fun hasPerm(ctx: Context, p: String) =
    ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

private fun neededPerms(): Array<String> {
    val perms = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
    return perms.toTypedArray()
}

private fun batteryUnrestricted(ctx: Context) =
    (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .isIgnoringBatteryOptimizations(ctx.packageName)

@SuppressLint("BatteryLife")
private fun askBatteryUnrestricted(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${ctx.packageName}"))
        )
    } catch (_: Exception) {
        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}

private fun setListening(ctx: Context, on: Boolean) {
    val i = Intent(ctx, PowerButtonService::class.java)
    if (on) ctx.startForegroundService(i)
    else ctx.startService(i.setAction(PowerButtonService.ACTION_STOP_SERVICE))
}

private fun toggleRecordingNow(ctx: Context) {
    // Starting from the open app also makes sure the listener is running.
    ctx.startForegroundService(
        Intent(ctx, PowerButtonService::class.java)
            .setAction(PowerButtonService.ACTION_TOGGLE_RECORDING)
    )
}

private fun setCallListening(ctx: Context) {
    ctx.startForegroundService(
        Intent(ctx, CallRecordingService::class.java)
            .setAction(CallRecordingService.ACTION_START_SERVICE)
    )
}

private fun stopCallListening(ctx: Context) {
    ctx.startService(
        Intent(ctx, CallRecordingService::class.java)
            .setAction(CallRecordingService.ACTION_STOP_SERVICE)
    )
}

private fun formatClock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else "${bytes / 1024} KB"

private val dateFmt = SimpleDateFormat("EEE, d MMM · h:mm a", Locale.getDefault())

// ---------------- screen ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(player: AudioPlayer) {
    val ctx = LocalContext.current
    val running by RecorderState.serviceRunning.collectAsState()
    val recording by RecorderState.recording.collectAsState()
    val startedAt by RecorderState.recordingStartedAt.collectAsState()
    val presses by RecorderState.pressCount.collectAsState()
    val changed by RecorderState.recordingsChanged.collectAsState()

    val autoRecord by CallRecorderState.autoRecordEnabled.collectAsState()
    val callRecording by CallRecorderState.recording.collectAsState()
    val callChanged by CallRecorderState.recordingsChanged.collectAsState()

    var micOk by remember { mutableStateOf(hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) }
    var phoneOk by remember { mutableStateOf(hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)) }
    var batteryOk by remember { mutableStateOf(batteryUnrestricted(ctx)) }
    var isDialer by remember { mutableStateOf(DialerRoleHelper.isDefaultDialer(ctx)) }
    var refresh by remember { mutableIntStateOf(0) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
        phoneOk = hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)
    }

    val dialerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { isDialer = DialerRoleHelper.isDefaultDialer(ctx) }

    LaunchedEffect(Unit) { if (!micOk) permLauncher.launch(neededPerms()) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
                phoneOk = hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)
                batteryOk = batteryUnrestricted(ctx)
                isDialer = DialerRoleHelper.isDefaultDialer(ctx)
                refresh++
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val recordings = remember(changed, callChanged, refresh, recording, callRecording) { loadRecordings(ctx) }

    // Multi-select state: set of selected file paths. Empty = normal mode.
    var selection by remember { mutableStateOf(setOf<String>()) }
    val selectionMode = selection.isNotEmpty()
    var confirmBulkDelete by remember { mutableStateOf(false) }
    // Drop from the selection any files that no longer exist.
    LaunchedEffect(recordings) {
        val paths = recordings.map { it.absolutePath }.toSet()
        if (selection.any { it !in paths }) selection = selection.intersect(paths)
    }
    fun toggle(path: String) {
        selection = if (path in selection) selection - path else selection + path
    }
    androidx.activity.compose.BackHandler(enabled = selectionMode) { selection = emptySet() }

    LaunchedEffect(player.isPlaying) {
        while (player.isPlaying) { player.poll(); delay(200) }
    }

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (selectionMode) {
                SelectionBar(
                    count = selection.size,
                    allSelected = selection.size == recordings.size && recordings.isNotEmpty(),
                    onClose = { selection = emptySet() },
                    onSelectAll = {
                        selection =
                            if (selection.size == recordings.size) emptySet()
                            else recordings.map { it.absolutePath }.toSet()
                    },
                    onShare = {
                        shareRecordings(ctx, recordings.filter { it.absolutePath in selection })
                    },
                    onDelete = { confirmBulkDelete = true },
                )
            } else {
                LargeTopAppBar(
                    title = { Text("Power Recorder", fontWeight = FontWeight.SemiBold) },
                    scrollBehavior = scroll,
                    colors = TopAppBarDefaults.largeTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            }
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                RecorderCard(
                    running = running, recording = recording, startedAt = startedAt,
                    presses = presses,
                    onRecordClick = {
                        if (!micOk) permLauncher.launch(neededPerms()) else toggleRecordingNow(ctx)
                    },
                    onListeningChange = { on ->
                        if (on && !micOk) permLauncher.launch(neededPerms()) else setListening(ctx, on)
                    }
                )
            }
            if (!micOk) item {
                NoticeCard(Icons.Rounded.MicOff, "Microphone access needed",
                    "Allow microphone access so the app can record.", "Allow") {
                    permLauncher.launch(neededPerms())
                }
            }
            if (!batteryOk) item {
                NoticeCard(Icons.Rounded.BatteryAlert, "Keep running in background",
                    "Allow unrestricted battery use so Android doesn't stop the power-button listener or long recordings.",
                    "Allow") { askBatteryUnrestricted(ctx) }
            }
            item {
                CallRecordingCard(
                    isDialer = isDialer,
                    autoRecord = autoRecord,
                    onSetDefaultDialer = {
                        if (!micOk || !phoneOk) permLauncher.launch(neededPerms())
                        DialerRoleHelper.createRequestDialerRoleIntent(ctx)?.let { dialerLauncher.launch(it) }
                    },
                    onAutoRecordChange = { on ->
                        CallRecorderState.autoRecordEnabled.value = on
                        if (on) setCallListening(ctx) else stopCallListening(ctx)
                    }
                )
            }
            item {
                Text(
                    "Recordings" + if (recordings.isNotEmpty()) "  ·  ${recordings.size}" else "",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp)
                )
            }
            if (recordings.isEmpty()) item { EmptyState() }
            items(recordings, key = { it.absolutePath }) { f ->
                RecordingRow(
                    file = f, player = player,
                    selectionMode = selectionMode,
                    selected = f.absolutePath in selection,
                    onToggleSelect = { toggle(f.absolutePath) },
                    onDeleted = { if (player.currentPath == f.absolutePath) player.release(); refresh++ }
                )
            }
        }
    }

    if (confirmBulkDelete) {
        val n = selection.size
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text("Delete $n ${if (n == 1) "recording" else "recordings"}?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmBulkDelete = false
                    recordings.filter { it.absolutePath in selection }.forEach { file ->
                        if (player.currentPath == file.absolutePath) player.release()
                        file.delete()
                    }
                    selection = emptySet()
                    refresh++
                }) { Text("Delete", color = Red) }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    androidx.compose.material3.TopAppBar(
        title = { Text("$count selected", fontWeight = FontWeight.SemiBold) },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Cancel") }
        },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(
                    if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all"
                )
            }
            IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, contentDescription = "Share selected") }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, contentDescription = "Delete selected") }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            scrolledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    )
}

@Composable
private fun RecorderCard(
    running: Boolean,
    recording: Boolean,
    startedAt: Long,
    presses: Int,
    onRecordClick: () -> Unit,
    onListeningChange: (Boolean) -> Unit,
) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recording) {
        while (recording) { now = SystemClock.elapsedRealtime(); delay(250) }
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(
        1f, 1.18f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ring"
    )
    val buttonColor by animateColorAsState(
        if (recording) Red else MaterialTheme.colorScheme.secondaryContainer, label = "btn"
    )

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(170.dp)) {
                if (recording) {
                    Box(
                        Modifier.size(140.dp).scale(ring).clip(CircleShape)
                            .background(Red.copy(alpha = 0.18f))
                    )
                }
                Box(
                    Modifier.size(128.dp).clip(CircleShape).background(buttonColor)
                        .clickable(onClick = onRecordClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = if (recording) "Stop recording" else "Start recording",
                        tint = Color.White, modifier = Modifier.size(56.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                when {
                    recording -> formatClock(now - startedAt)
                    running -> "Ready"
                    else -> "Trigger off"
                },
                fontSize = if (recording) 40.sp else 28.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    recording -> "Recording · press volume or power 3× to stop"
                    running -> "Press volume or power 3× to start recording"
                    else -> "Turn on the trigger below, or tap the mic"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (running) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(PowerButtonService.PRESSES_REQUIRED) { i ->
                        Box(
                            Modifier.size(10.dp).clip(CircleShape).background(
                                if (i < presses) Green else Color.White.copy(alpha = 0.15f)
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = if (running) Green else Color.Gray)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Volume-button trigger", fontWeight = FontWeight.Medium)
                        Text(
                            if (running) "On — press volume or power 3× in any app" else "Off",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = running, onCheckedChange = onListeningChange)
                }
            }
        }
    }
}

@Composable
private fun CallRecordingCard(
    isDialer: Boolean,
    autoRecord: Boolean,
    onSetDefaultDialer: () -> Unit,
    onAutoRecordChange: (Boolean) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Call, null, tint = if (isDialer) Green else MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Call recording", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (isDialer) "Active — this app is your default phone app"
                        else "Set this app as your default phone app to record calls",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isDialer) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Green)
                }
            }
            Spacer(Modifier.height(14.dp))
            if (!isDialer) {
                FilledTonalButton(onClick = onSetDefaultDialer, modifier = Modifier.fillMaxWidth()) {
                    Text("Set as default phone app")
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Auto-record every call", fontWeight = FontWeight.Medium)
                            Text(
                                "Starts when a call connects, stops when it ends",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = autoRecord, onCheckedChange = onAutoRecordChange)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "A recording notification stays visible during calls. Call recording laws vary by " +
                    "region and often require consent — you are responsible for using it legally.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NoticeCard(
    icon: ImageVector, title: String, body: String, action: String, onAction: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2A2016))
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Color(0xFFFFB224))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium)
                Text(body, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Rounded.Mic, null, tint = Color.White.copy(alpha = 0.25f),
            modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(8.dp))
        Text("No recordings yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RecordingRow(
    file: File,
    player: AudioPlayer,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onDeleted: () -> Unit,
) {
    val ctx = LocalContext.current
    val duration by produceState(0L, file) {
        value = withContext(Dispatchers.IO) { audioDurationMs(file) }
    }
    val isCurrent = player.currentPath == file.absolutePath
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.combinedClickable(
            onClick = { if (selectionMode) onToggleSelect() },
            onLongClick = { if (!selectionMode) onToggleSelect() },
        )
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Icon(
                        if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (selected) "Selected" else "Not selected",
                        tint = if (selected) Green else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                } else {
                    FilledTonalIconButton(onClick = { player.toggle(ctx, file) }) {
                        Icon(
                            if (isCurrent && player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play"
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        dateFmt.format(Date(file.lastModified())),
                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${formatClock(duration)}  ·  ${formatSize(file.length())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!selectionMode) {
                    IconButton(onClick = { shareRecording(ctx, file) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Select") },
                                leadingIcon = { Icon(Icons.Rounded.SelectAll, null) },
                                onClick = { menu = false; onToggleSelect() })
                            DropdownMenuItem(
                                text = { Text("Open with…") },
                                leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) },
                                onClick = { menu = false; openRecordingWith(ctx, file) })
                            DropdownMenuItem(
                                text = { Text("Save to phone storage") },
                                leadingIcon = { Icon(Icons.Rounded.SaveAlt, null) },
                                onClick = { menu = false; saveToPhone(ctx, file) })
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                                onClick = { menu = false; confirmDelete = true })
                        }
                    }
                }
            }
            if (!selectionMode && isCurrent && player.durationMs > 0) {
                Slider(
                    value = player.positionMs.toFloat(),
                    onValueChange = { player.seekTo(it.toInt()) },
                    valueRange = 0f..player.durationMs.toFloat(),
                    modifier = Modifier.padding(end = 8.dp)
                )
                Row(Modifier.fillMaxWidth().padding(end = 12.dp)) {
                    Text(formatClock(player.positionMs.toLong()), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(formatClock(player.durationMs.toLong()), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete recording?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    file.delete()
                    onDeleted()
                }) { Text("Delete", color = Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}
