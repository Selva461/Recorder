package com.example.powerrecorder

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface LibraryFilter {
    val label: String
    data object All : LibraryFilter { override val label = "All" }
    data object Voice : LibraryFilter { override val label = "Voice" }
    data object Calls : LibraryFilter { override val label = "Calls" }
    data object Starred : LibraryFilter { override val label = "★ Starred" }
    data class Folder(val name: String) : LibraryFilter { override val label = name }

    fun matches(item: RecordingItem): Boolean = when (this) {
        All -> true
        Voice -> !item.isCall
        Calls -> item.isCall
        Starred -> item.favorite
        is Folder -> item.folder == name
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenTranscript: (RecordingItem) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    // ----- live state -----
    val running by RecorderState.serviceRunning.collectAsState()
    val recording by RecorderState.recording.collectAsState()
    val startedAt by RecorderState.recordingStartedAt.collectAsState()
    val presses by RecorderState.pressCount.collectAsState()
    val libVersion by RecordingLibrary.version.collectAsState()
    val voiceChanged by RecorderState.recordingsChanged.collectAsState()
    val callChanged by CallRecorderState.recordingsChanged.collectAsState()
    val callRecording by CallRecorderState.recording.collectAsState()
    val sort by AppSettings.sort.collectAsState()
    val startGesture by AppSettings.startGesture.collectAsState()
    val stopGestureSetting by AppSettings.stopGesture.collectAsState()
    val stopSame by AppSettings.stopSameAsStart.collectAsState()
    val stopGesture = if (stopSame) startGesture else stopGestureSetting
    val accurateVolume by ButtonAccessibilityService.connected.collectAsState()
    // The alternating pattern can't be matched by normal volume use, so only nag for the others.
    val usesVolume = listOf(startGesture.source, stopGesture.source).any {
        it.usesVolume && it != TriggerSource.VOLUME_ALTERNATE
    }

    val callError by CallRecorderState.lastError.collectAsState()
    val callStartedAt by CallRecorderState.recordingStartedAt.collectAsState()
    val callStartGesture by AppSettings.callStartGesture.collectAsState()
    val autoRecordCalls by CallRecorderState.autoRecordEnabled.collectAsState()
    var phoneOk by remember { mutableStateOf(hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)) }
    var micOk by remember { mutableStateOf(hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) }
    var batteryOk by remember { mutableStateOf(batteryUnrestricted(ctx)) }
    var reload by remember { mutableIntStateOf(0) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
        phoneOk = hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                micOk = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
                phoneOk = hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)
                batteryOk = batteryUnrestricted(ctx)
                reload++
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // ----- library -----
    var library by remember { mutableStateOf<List<RecordingItem>?>(null) }
    LaunchedEffect(libVersion, voiceChanged, callChanged, recording, callRecording, reload) {
        library = withContext(Dispatchers.IO) { RecordingLibrary.loadAll(ctx) }
    }
    val folders = remember(libVersion) { RecordingLibrary.folders() }

    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var chosenFilter by remember { mutableStateOf<LibraryFilter>(LibraryFilter.All) }
    // If the chosen folder was deleted, fall back to All.
    val filter = chosenFilter.let { f -> if (f is LibraryFilter.Folder && f.name !in folders) LibraryFilter.All else f }

    val visible = remember(library, query, filter, sort) {
        val q = query.trim().lowercase()
        library.orEmpty()
            .filter { filter.matches(it) }
            .filter {
                q.isEmpty() || it.title.lowercase().contains(q) || it.name.lowercase().contains(q) ||
                    formatDate(it.dateMs).lowercase().contains(q) ||
                    (it.callNumber?.contains(q) == true) || (it.folder?.lowercase()?.contains(q) == true) ||
                    (it.note?.lowercase()?.contains(q) == true)
            }
            .let { list ->
                when (sort) {
                    SortOrder.NEWEST -> list.sortedByDescending { it.dateMs }
                    SortOrder.OLDEST -> list.sortedBy { it.dateMs }
                    SortOrder.LONGEST -> list.sortedByDescending { it.durationMs }
                    SortOrder.LARGEST -> list.sortedByDescending { it.sizeBytes }
                    SortOrder.NAME -> list.sortedBy { it.title.lowercase() }
                }
            }
    }

    // ----- selection -----
    var selection by remember { mutableStateOf(setOf<String>()) }
    val selectionMode = selection.isNotEmpty()
    LaunchedEffect(library) {
        val paths = library.orEmpty().map { it.path }.toSet()
        if (selection.any { it !in paths }) selection = selection.intersect(paths)
    }
    val selectedItems = library.orEmpty().filter { it.path in selection }
    BackHandler(enabled = selectionMode) { selection = emptySet() }
    BackHandler(enabled = !selectionMode && searchActive) { searchActive = false; query = "" }

    // ----- dialogs -----
    var renameTarget by remember { mutableStateOf<RecordingItem?>(null) }
    var noteTarget by remember { mutableStateOf<RecordingItem?>(null) }
    var trimTarget by remember { mutableStateOf<RecordingItem?>(null) }
    var moveTargets by remember { mutableStateOf<List<RecordingItem>?>(null) }
    var deleteTargets by remember { mutableStateOf<List<RecordingItem>?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var exportedZip by remember { mutableStateOf<File?>(null) }

    fun export(targets: List<RecordingItem>) {
        if (targets.isEmpty() || exporting) return
        exporting = true
        scope.launch {
            val zip = withContext(Dispatchers.IO) { runCatching { RecordingLibrary.exportZip(ctx, targets) }.getOrNull() }
            exporting = false
            if (zip == null) toast("Couldn't create the zip") else exportedZip = zip
        }
    }

    fun saveToDownloads(item: RecordingItem) {
        scope.launch {
            toast(withContext(Dispatchers.IO) { RecordingLibrary.saveToDownloads(ctx, item.file, "audio/mp4") })
        }
    }

    LaunchedEffect(Player.isPlaying) {
        while (Player.isPlaying) { Player.poll(); delay(200) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            when {
                selectionMode -> SelectionBar(
                    count = selection.size,
                    allSelected = visible.isNotEmpty() && visible.all { it.path in selection },
                    onClose = { selection = emptySet() },
                    onSelectAll = {
                        selection = if (visible.all { it.path in selection }) emptySet()
                        else visible.map { it.path }.toSet()
                    },
                    onShare = { shareFiles(ctx, selectedItems.map { it.file }) },
                    onDelete = { deleteTargets = selectedItems },
                    onStar = { RecordingLibrary.setFavorite(selectedItems, true) },
                    onUnstar = { RecordingLibrary.setFavorite(selectedItems, false) },
                    onMove = { moveTargets = selectedItems },
                    onExport = { export(selectedItems) },
                )
                searchActive -> SearchBar(query, onQuery = { query = it }, onClose = { searchActive = false; query = "" })
                else -> TopAppBar(
                    title = { Text("Power Recorder", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = { searchActive = true }) { Icon(Icons.Rounded.Search, "Search") }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Rounded.Settings, "Settings") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            }
        },
        bottomBar = {
            if (Player.currentPath != null && !selectionMode) {
                MiniPlayer(library.orEmpty().firstOrNull { it.path == Player.currentPath })
            }
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!searchActive) {
                item(key = "recorder") {
                    RecorderCard(
                        running = running, recording = recording, startedAt = startedAt,
                        presses = presses, startGesture = startGesture, stopGesture = stopGesture,
                        onRecordClick = {
                            if (!micOk) permLauncher.launch(neededPerms()) else toggleRecordingNow(ctx)
                        },
                        onListeningChange = { on ->
                            if (on && !micOk) permLauncher.launch(neededPerms()) else setTriggerListening(ctx, on)
                        }
                    )
                }
                if (Features.CALL_RECORDING && callRecording) item(key = "call-recording") {
                    CallRecordingBanner(startedAt = callStartedAt, onStop = {
                        runCatching {
                            ctx.startService(
                                android.content.Intent(ctx, CallRecordingService::class.java)
                                    .setAction(CallRecordingService.ACTION_STOP_CALL_RECORDING)
                            )
                        }
                    })
                }
                callError?.takeIf { Features.CALL_RECORDING }?.let { err ->
                    item(key = "call-error") {
                        NoticeCard(Icons.Rounded.Call, "Call recording problem", err, "OK") {
                            CallRecorderState.lastError.value = null
                        }
                    }
                }
                if (Features.CALL_RECORDING && !phoneOk &&
                    (callStartGesture.source != TriggerSource.OFF || autoRecordCalls)
                ) item(key = "phone") {
                    NoticeCard(Icons.Rounded.Call, "Allow phone access",
                        "Lets call recordings stop and save the moment a call ends.", "Allow") {
                        permLauncher.launch(neededPerms())
                    }
                }
                if (!micOk) item(key = "mic") {
                    NoticeCard(Icons.Rounded.MicOff, "Microphone access needed",
                        "Allow microphone access so the app can record.", "Allow") {
                        permLauncher.launch(neededPerms())
                    }
                }
                if (running && usesVolume && !accurateVolume) item(key = "volume-accuracy") {
                    NoticeCard(Icons.AutoMirrored.Rounded.VolumeUp, "Make volume buttons accurate",
                        "Without this, volume changes inside apps (like a video player's swipe) are ignored only " +
                            "while media plays. Turn on accurate detection so only real button presses count.",
                        "Fix") { onOpenSettings() }
                }
                if (!batteryOk) item(key = "battery") {
                    NoticeCard(Icons.Rounded.BatteryAlert, "Keep running in background",
                        "Allow unrestricted battery use so Android doesn't stop the trigger or long recordings.",
                        "Allow") { askBatteryUnrestricted(ctx) }
                }
            }

            item(key = "header") {
                LibraryHeader(
                    count = visible.size,
                    sort = sort,
                    onSort = { AppSettings.setSort(it) },
                )
            }
            item(key = "filters") {
                FilterRow(filter = filter, folders = folders, onFilter = { chosenFilter = it })
            }

            when {
                library == null -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                visible.isEmpty() -> item(key = "empty") {
                    EmptyState(
                        if (library.isNullOrEmpty()) "No recordings yet" else "Nothing matches",
                    )
                }
                else -> items(visible, key = { it.path }) { item ->
                    RecordingRow(
                        item = item,
                        selectionMode = selectionMode,
                        selected = item.path in selection,
                        onToggleSelect = {
                            selection = if (item.path in selection) selection - item.path else selection + item.path
                        },
                        onPlay = { Player.playOrToggle(ctx, item) },
                        onShare = { shareFiles(ctx, listOf(item.file)) },
                        onRename = { renameTarget = item },
                        onStar = { RecordingLibrary.setFavorite(listOf(item), !item.favorite) },
                        onMove = { moveTargets = listOf(item) },
                        onTranscript = { onOpenTranscript(item) },
                        onOpenWith = { openWith(ctx, item.file) },
                        onDownload = { saveToDownloads(item) },
                        onDelete = { deleteTargets = listOf(item) },
                        onNote = { noteTarget = item },
                        onTrim = { trimTarget = item },
                    )
                }
            }
        }
    }

    // ----- dialogs -----
    renameTarget?.let { item ->
        RenameDialog(
            initial = item.title,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { RecordingLibrary.rename(ctx, item, name) }
                    when (result) {
                        is RecordingLibrary.RenameResult.Ok -> {
                            if (Player.currentPath == item.path) Player.stop()
                            renameTarget = null
                        }
                        is RecordingLibrary.RenameResult.Error -> toast(result.message)
                    }
                }
            }
        )
    }
    noteTarget?.let { item ->
        NoteDialog(
            initial = item.note.orEmpty(),
            onDismiss = { noteTarget = null },
            onSave = { text ->
                RecordingLibrary.setNote(item, text)
                noteTarget = null
            },
        )
    }
    trimTarget?.let { item ->
        TrimDialog(
            item = item,
            onDismiss = { trimTarget = null },
            onTrim = { startMs, endMs ->
                trimTarget = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) { RecordingLibrary.trim(ctx, item, startMs, endMs) }
                    toast(
                        when (result) {
                            is RecordingLibrary.RenameResult.Ok -> "Saved as \"${result.newFile.nameWithoutExtension}\""
                            is RecordingLibrary.RenameResult.Error -> result.message
                        }
                    )
                }
            },
        )
    }
    moveTargets?.let { targets ->
        MoveToFolderDialog(
            folders = folders,
            current = targets.map { it.folder }.distinct().singleOrNull(),
            onDismiss = { moveTargets = null },
            onMove = { folder ->
                RecordingLibrary.moveToFolder(targets, folder)
                moveTargets = null
                selection = emptySet()
                toast(if (folder == null) "Removed from folder" else "Moved to $folder")
            },
        )
    }
    deleteTargets?.let { targets ->
        val n = targets.size
        AlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = { Text(if (n == 1) "Delete recording?" else "Delete $n recordings?") },
            text = { Text("This also deletes their transcripts. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargets = null
                    selection = emptySet()
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { RecordingLibrary.delete(ctx, targets) }
                        toast(if (deleted == 1) "Deleted" else "Deleted $deleted recordings")
                    }
                }) { Text("Delete", color = BrandRed) }
            },
            dismissButton = { TextButton(onClick = { deleteTargets = null }) { Text("Cancel") } }
        )
    }
    if (exporting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Preparing zip…") },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
            confirmButton = {},
        )
    }
    exportedZip?.let { zip ->
        AlertDialog(
            onDismissRequest = { exportedZip = null },
            title = { Text("Zip ready") },
            text = { Text("${zip.name} · ${formatSize(zip.length())}") },
            confirmButton = {
                TextButton(onClick = {
                    exportedZip = null
                    selection = emptySet()
                    shareFiles(ctx, listOf(zip), "application/zip")
                }) { Text("Share") }
            },
            dismissButton = {
                TextButton(onClick = {
                    exportedZip = null
                    selection = emptySet()
                    scope.launch {
                        toast(withContext(Dispatchers.IO) { RecordingLibrary.saveToDownloads(ctx, zip, "application/zip") })
                    }
                }) { Text("Save to Downloads") }
            },
        )
    }
}

// ---------------- top bars ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close search") }
        },
        title = {
            TextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text("Search name, date, number…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        actions = {
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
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
    onStar: () -> Unit,
    onUnstar: () -> Unit,
    onMove: () -> Unit,
    onExport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text("$count selected", fontWeight = FontWeight.SemiBold) },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Cancel selection") } },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(
                    if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                    if (allSelected) "Deselect all" else "Select all"
                )
            }
            IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, "Share selected") }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "Delete selected") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More actions") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Star") }, leadingIcon = { Icon(Icons.Rounded.Star, null) },
                        onClick = { menu = false; onStar() })
                    DropdownMenuItem(text = { Text("Unstar") }, leadingIcon = { Icon(Icons.Rounded.StarBorder, null) },
                        onClick = { menu = false; onUnstar() })
                    DropdownMenuItem(text = { Text("Move to folder…") }, leadingIcon = { Icon(Icons.Rounded.Folder, null) },
                        onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("Export as zip") }, leadingIcon = { Icon(Icons.Rounded.Archive, null) },
                        onClick = { menu = false; onExport() })
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    )
}

// ---------------- recorder card ----------------

@Composable
private fun RecorderCard(
    running: Boolean,
    recording: Boolean,
    startedAt: Long,
    presses: Int,
    startGesture: TriggerGesture,
    stopGesture: TriggerGesture,
    onRecordClick: () -> Unit,
    onListeningChange: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val paused by RecorderState.paused.collectAsState()
    val bookmarks by RecorderState.bookmarks.collectAsState()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recording) {
        while (recording) { now = SystemClock.elapsedRealtime(); delay(250) }
    }
    fun serviceAction(action: String) {
        runCatching {
            ctx.startService(android.content.Intent(ctx, PowerButtonService::class.java).setAction(action))
        }
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(1f, 1.18f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ring")
    val buttonColor by animateColorAsState(
        if (recording) BrandRed else MaterialTheme.colorScheme.secondaryContainer, label = "btn"
    )
    val iconTint = if (recording) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
    val next = if (recording) stopGesture else startGesture
    fun hint(g: TriggerGesture, verb: String) =
        if (g.source == TriggerSource.OFF) "Tap the button to $verb" else g.describe().replaceFirstChar(Char::uppercase) + " to $verb"

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(150.dp)) {
                if (recording && !paused) {
                    Box(Modifier.size(124.dp).scale(ring).clip(CircleShape).background(BrandRed.copy(alpha = 0.18f)))
                }
                Box(
                    Modifier.size(112.dp).clip(CircleShape).background(buttonColor).clickable(onClick = onRecordClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = if (recording) "Stop recording" else "Start recording",
                        tint = iconTint, modifier = Modifier.size(50.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    recording -> formatClock(RecorderState.elapsedMs(now))
                    running -> "Ready"
                    else -> "Trigger off"
                },
                fontSize = if (recording) 38.sp else 26.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    recording && paused -> "Paused · tap Resume to continue"
                    recording -> "Recording · " + hint(stopGesture, "stop").replaceFirstChar(Char::lowercase)
                    running -> hint(startGesture, "start")
                    else -> "Turn on the trigger below, or tap the mic"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (recording) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.FilledTonalButton(onClick = { serviceAction(PowerButtonService.ACTION_PAUSE_RESUME) }) {
                        Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (paused) "Resume" else "Pause")
                    }
                    androidx.compose.material3.FilledTonalButton(onClick = { serviceAction(PowerButtonService.ACTION_BOOKMARK) }) {
                        Icon(Icons.Rounded.Bookmark, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (bookmarks.isEmpty()) "Bookmark" else "Bookmark (${bookmarks.size})")
                    }
                }
            }
            if (running && next.source != TriggerSource.OFF) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(next.presses) { i ->
                        Box(
                            Modifier.size(10.dp).clip(CircleShape).background(
                                if (i < presses) SuccessGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.GraphicEq, null,
                        tint = if (running) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Quick-record trigger", fontWeight = FontWeight.Medium)
                        Text(
                            if (running) "On · works in any app" else "Off",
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
private fun CallRecordingBanner(startedAt: Long, onStop: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = BrandRed.copy(alpha = 0.15f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(BrandRed))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Recording call · ${formatClock(now - startedAt)}", fontWeight = FontWeight.SemiBold)
                Text("Stops and saves automatically when the call ends.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onStop) { Text("Stop", color = BrandRed) }
        }
    }
}

// ---------------- library header & filters ----------------

@Composable
private fun LibraryHeader(count: Int, sort: SortOrder, onSort: (SortOrder) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Recordings", style = MaterialTheme.typography.titleMedium)
        Text("  ·  $count", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(onClick = { menu = true }) {
                Icon(Icons.AutoMirrored.Rounded.Sort, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(sort.label)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                SortOrder.entries.forEach { o ->
                    DropdownMenuItem(
                        text = { Text(o.label, fontWeight = if (o == sort) FontWeight.Bold else FontWeight.Normal) },
                        onClick = { menu = false; onSort(o) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterRow(filter: LibraryFilter, folders: List<String>, onFilter: (LibraryFilter) -> Unit) {
    val all = listOfNotNull(
        LibraryFilter.All, LibraryFilter.Voice,
        LibraryFilter.Calls.takeIf { Features.CALL_RECORDING }, // call recording is turned off for now
        LibraryFilter.Starred,
    ) +
        folders.map { LibraryFilter.Folder(it) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        all.forEach { f ->
            FilterChip(
                selected = f == filter,
                onClick = { onFilter(f) },
                label = { Text(f.label) },
                leadingIcon = if (f is LibraryFilter.Folder) {
                    { Icon(Icons.Rounded.Folder, null, modifier = Modifier.size(16.dp)) }
                } else null,
            )
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.Mic, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
            modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(8.dp))
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- recording row ----------------

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun RecordingRow(
    item: RecordingItem,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onStar: () -> Unit,
    onMove: () -> Unit,
    onTranscript: () -> Unit,
    onOpenWith: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onNote: () -> Unit,
    onTrim: () -> Unit,
) {
    val isCurrent = Player.currentPath == item.path
    var menu by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.combinedClickable(
            onClick = { if (selectionMode) onToggleSelect() else onPlay() },
            onLongClick = { if (!selectionMode) onToggleSelect() },
        )
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Icon(
                    if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = if (selected) "Selected" else "Not selected",
                    tint = if (selected) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            } else {
                FilledTonalIconButton(onClick = onPlay) {
                    Icon(
                        if (isCurrent && Player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isCurrent && Player.isPlaying) "Pause" else "Play"
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.isCall) {
                        Icon(Icons.Rounded.Call, "Call recording", tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(item.title, fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (item.favorite) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.Star, "Starred", tint = WarningAmber, modifier = Modifier.size(16.dp))
                    }
                }
                Text(
                    "${formatDate(item.dateMs)}\n${formatClock(item.durationMs)}  ·  ${formatSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                item.note?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (item.folder != null || item.hasTranscript || item.bookmarks.isNotEmpty()) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.folder?.let { Tag(Icons.Rounded.Folder, it) }
                        if (item.bookmarks.isNotEmpty()) Tag(Icons.Rounded.Bookmark, "${item.bookmarks.size}")
                        if (item.hasTranscript) Tag(Icons.Rounded.Description, "Transcript")
                    }
                }
            }
            if (!selectionMode) {
                IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, "Share") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        MenuRow("Rename", Icons.Rounded.DriveFileRenameOutline) { menu = false; onRename() }
                        MenuRow(if (item.favorite) "Unstar" else "Star",
                            if (item.favorite) Icons.Rounded.StarBorder else Icons.Rounded.Star) { menu = false; onStar() }
                        MenuRow("Move to folder…", Icons.Rounded.Folder) { menu = false; onMove() }
                        MenuRow(if (item.note == null) "Add note" else "Edit note", Icons.Rounded.EditNote) { menu = false; onNote() }
                        MenuRow("Trim…", Icons.Rounded.ContentCut) { menu = false; onTrim() }
                        MenuRow(if (item.hasTranscript) "View transcript" else "Transcribe",
                            Icons.Rounded.Description) { menu = false; onTranscript() }
                        HorizontalDivider()
                        MenuRow("Open with…", Icons.AutoMirrored.Rounded.OpenInNew) { menu = false; onOpenWith() }
                        MenuRow("Save to Downloads", Icons.Rounded.Download) { menu = false; onDownload() }
                        MenuRow("Select", Icons.Rounded.SelectAll) { menu = false; onToggleSelect() }
                        HorizontalDivider()
                        MenuRow("Delete", Icons.Rounded.Delete) { menu = false; onDelete() }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

@Composable
private fun Tag(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f)) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------- mini player ----------------

@Composable
private fun MiniPlayer(item: RecordingItem?) {
    val ctx = LocalContext.current
    val path = Player.currentPath ?: return
    val peaks by produceState<FloatArray?>(null, path) {
        value = item?.let { withContext(Dispatchers.IO) { AudioDecoder.waveform(ctx, it.file, it.durationMs) } }
    }
    val duration = Player.durationMs.coerceAtLeast(1)
    var speedMenu by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Player.currentTitle, fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box {
                    AssistChip(onClick = { speedMenu = true }, label = { Text(formatSpeed(Player.speed)) })
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        SPEEDS.forEach { s ->
                            DropdownMenuItem(
                                text = {
                                    Text(formatSpeed(s), fontWeight = if (s == Player.speed) FontWeight.Bold else FontWeight.Normal)
                                },
                                onClick = { speedMenu = false; Player.changeSpeed(s) }
                            )
                        }
                    }
                }
                IconButton(onClick = { Player.stop() }) { Icon(Icons.Rounded.Close, "Close player") }
            }
            val marks = item?.bookmarks.orEmpty()
            Waveform(
                peaks = peaks,
                progress = Player.positionMs.toFloat() / duration,
                onSeek = { Player.seekTo((it * duration).toInt()) },
                markers = marks.map { it.toFloat() / duration },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatClock(Player.positionMs.toLong()), style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { Player.skip(-PlaybackService.SKIP_MS) }) {
                    Icon(Icons.Rounded.FastRewind, "Back 10 seconds")
                }
                FilledIconButton(onClick = { Player.toggle() }, modifier = Modifier.size(48.dp)) {
                    Icon(if (Player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (Player.isPlaying) "Pause" else "Play")
                }
                IconButton(onClick = { Player.skip(PlaybackService.SKIP_MS) }) {
                    Icon(Icons.Rounded.FastForward, "Forward 10 seconds")
                }
                IconButton(
                    enabled = item != null,
                    onClick = { item?.let { RecordingLibrary.addBookmark(ctx, it, Player.positionMs.toLong()) } },
                ) { Icon(Icons.Rounded.BookmarkAdd, "Bookmark this moment") }
                Spacer(Modifier.weight(1f))
                Text(formatClock(Player.durationMs.toLong()), style = MaterialTheme.typography.labelSmall)
            }
            if (marks.isNotEmpty() && item != null) {
                BookmarkChips(marks = marks, onJump = { Player.seekTo(it.toInt()) },
                    onRemove = { RecordingLibrary.removeBookmark(ctx, item, it) })
            }
        }
    }
}

/** Tap a bookmark to jump to it; long-press to remove it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkChips(marks: List<Long>, onJump: (Long) -> Unit, onRemove: (Long) -> Unit) {
    var removing by remember { mutableStateOf<Long?>(null) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        marks.forEach { m ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                    .combinedClickable(onClick = { onJump(m) }, onLongClick = { removing = m }),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Bookmark, null, modifier = Modifier.size(14.dp), tint = BrandRed)
                    Spacer(Modifier.width(4.dp))
                    Text(formatClock(m), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    removing?.let { m ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove bookmark at ${formatClock(m)}?") },
            confirmButton = { TextButton(onClick = { onRemove(m); removing = null }) { Text("Remove", color = BrandRed) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

// ---------------- dialogs ----------------

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                label = { Text("Name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MoveToFolderDialog(
    folders: List<String>,
    current: String?,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit,
) {
    var choice by remember { mutableStateOf(current) }
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                FolderOption("No folder", choice == null) { choice = null }
                folders.forEach { f -> FolderOption(f, choice == f) { choice = f } }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it }, singleLine = true,
                    label = { Text("New folder") },
                    placeholder = { Text("e.g. Meetings") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (newName.isNotBlank()) {
                    RecordingLibrary.addFolder(newName)?.let { onMove(it) }
                } else onMove(choice)
            }) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FolderOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
