package com.example.powerrecorder

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptScreen(item: RecordingItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val job by Transcriber.state.collectAsState()
    val mine = job?.takeIf { it.path == item.path }
    var reload by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf<String?>(null) }
    val supported = remember { Transcriber.isSupported(ctx) }

    LaunchedEffect(item.path, reload, mine?.done) {
        val f = RecordingLibrary.transcriptFile(ctx, item.name)
        saved = withContext(Dispatchers.IO) { if (f.exists()) runCatching { f.readText() }.getOrNull() else null }
    }

    fun start() {
        if (Transcriber.isRunning && job?.path != item.path) {
            Toast.makeText(ctx, "Another transcription is running", Toast.LENGTH_SHORT).show()
            return
        }
        Transcriber.start(ctx, item)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Transcript", fontWeight = FontWeight.SemiBold)
                        Text(item.title, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    val text = saved
                    if (text != null && mine?.let { it.done || it.error != null } != false) {
                        IconButton(onClick = {
                            ctx.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Transcript", text))
                            Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                        IconButton(onClick = { shareText(ctx, text, item.title) }) { Icon(Icons.Rounded.Share, "Share") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            when {
                mine != null && mine.error != null -> {
                    Text(mine.error, color = MaterialTheme.colorScheme.error)
                    Row {
                        if (mine.canDownloadLanguage) {
                            Button(onClick = { Transcriber.downloadLanguage(ctx) }) { Text("Download language") }
                            Spacer(Modifier.width(8.dp))
                        }
                        OutlinedButton(onClick = { start() }) { Text("Try again") }
                    }
                    if (mine.canDownloadLanguage) {
                        Text(
                            "After the download finishes (check your notifications), tap Try again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                mine != null && !mine.done -> {
                    Text("Transcribing on your phone… ${(mine.progress * 100).toInt()}%", fontWeight = FontWeight.Medium)
                    LinearProgressIndicator(progress = { mine.progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "You can leave this screen; it keeps going while the app is open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { Transcriber.cancel() }) { Text("Cancel") }
                    if (mine.text.isNotBlank()) {
                        SelectionContainer { Text(mine.text, style = MaterialTheme.typography.bodyLarge) }
                    }
                }
                saved != null -> {
                    SelectionContainer { Text(saved ?: "", style = MaterialTheme.typography.bodyLarge) }
                    if (supported) {
                        FilledTonalButton(onClick = { start(); reload++ }) {
                            Icon(Icons.Rounded.Refresh, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Transcribe again")
                        }
                    }
                }
                !supported -> {
                    Text(Transcriber.unsupportedReason(ctx), fontWeight = FontWeight.Medium)
                    Text(
                        "Tip: you can share the recording to an app or service that transcribes audio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    Text("Turn this recording into text", fontWeight = FontWeight.Medium)
                    Text(
                        "Uses your phone's built-in speech recognition. It runs on the device, nothing is uploaded. " +
                            "Accuracy depends on audio quality and your phone; long recordings take a while.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { start() }) { Text("Start transcription") }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
