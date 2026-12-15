package com.example.powerrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Add or edit a free-text note on a recording (searchable). */
@Composable
fun NoteDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.isEmpty()) "Add note" else "Edit note") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("e.g. Budget meeting with the design team") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (initial.isNotEmpty()) TextButton(onClick = { onSave("") }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * Choose the part of a recording to keep. Saved as a new recording, so the original stays
 * untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimDialog(item: RecordingItem, onDismiss: () -> Unit, onTrim: (Long, Long) -> Unit) {
    val ctx = LocalContext.current
    val duration = item.durationMs.coerceAtLeast(1000L).toFloat()
    var range by remember { mutableStateOf(0f..duration) }
    val startMs = range.start.toLong()
    val endMs = range.endInclusive.toLong()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trim") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Drag the handles to choose the part to keep. It's saved as a new recording; the original isn't changed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RangeSlider(
                    value = range,
                    onValueChange = { r ->
                        // Keep at least one second between the handles.
                        range = if (r.endInclusive - r.start >= 1000f) r else range
                    },
                    valueRange = 0f..duration,
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatClock(startMs), fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("Keeps ${formatClock(endMs - startMs)}", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f))
                    Text(formatClock(endMs), fontWeight = FontWeight.Medium)
                }
                FilledTonalButton(onClick = {
                    if (Player.currentPath != item.path) Player.playOrToggle(ctx, item)
                    else if (!Player.isPlaying) Player.resume()
                    Player.seekTo(startMs.toInt())
                }) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Preview from start")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { Player.pause(); onTrim(startMs, endMs) }) { Text("Save trimmed copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
