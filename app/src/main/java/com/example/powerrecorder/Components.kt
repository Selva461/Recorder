package com.example.powerrecorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------- permissions & system ----------------

fun hasPerm(ctx: Context, p: String) =
    ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

fun neededPerms(): Array<String> {
    val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
    if (Features.CALL_RECORDING) perms += Manifest.permission.READ_PHONE_STATE
    if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
    return perms.toTypedArray()
}

fun batteryUnrestricted(ctx: Context) =
    (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .isIgnoringBatteryOptimizations(ctx.packageName)

@SuppressLint("BatteryLife")
fun askBatteryUnrestricted(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${ctx.packageName}"))
        )
    } catch (_: Exception) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

// ---------------- service controls ----------------

fun setTriggerListening(ctx: Context, on: Boolean) {
    AppSettings.init(ctx)
    AppSettings.setListenerEnabled(on)
    if (!on) TriggerReminder.cancel(ctx)
    val i = Intent(ctx, PowerButtonService::class.java)
    runCatching {
        if (on) ctx.startForegroundService(i)
        else ctx.startService(i.setAction(PowerButtonService.ACTION_STOP_SERVICE))
    }
}

/** Restarts the listener if the user had it on (call while the app is in the foreground). */
fun restoreTriggerIfWanted(ctx: Context) {
    AppSettings.init(ctx)
    if (AppSettings.listenerEnabled.value && !RecorderState.serviceRunning.value &&
        hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
    ) {
        runCatching { ctx.startForegroundService(Intent(ctx, PowerButtonService::class.java)) }
    }
}

fun toggleRecordingNow(ctx: Context) {
    runCatching {
        ctx.startForegroundService(
            Intent(ctx, PowerButtonService::class.java).setAction(PowerButtonService.ACTION_TOGGLE_RECORDING)
        )
    }
}

/** Tells the running trigger service to re-read settings (e.g. shake on/off). */
fun refreshTriggerSettings(ctx: Context) {
    if (!RecorderState.serviceRunning.value) return
    runCatching {
        ctx.startService(
            Intent(ctx, PowerButtonService::class.java).setAction(PowerButtonService.ACTION_REFRESH_SETTINGS)
        )
    }
}

fun setCallListening(ctx: Context, on: Boolean) {
    val i = Intent(ctx, CallRecordingService::class.java)
    runCatching {
        if (on) ctx.startForegroundService(i.setAction(CallRecordingService.ACTION_START_SERVICE))
        else ctx.startService(i.setAction(CallRecordingService.ACTION_STOP_SERVICE))
    }
}

// ---------------- formatting ----------------

fun formatClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else -> "${bytes / 1024} KB"
}

fun formatDate(ms: Long): String =
    SimpleDateFormat("EEE, d MMM yyyy · h:mm a", Locale.getDefault()).format(Date(ms))

fun formatSpeed(v: Float): String =
    if (v == v.toInt().toFloat()) "${v.toInt()}×" else "${"%.2f".format(v).trimEnd('0')}×"

// ---------------- shared composables ----------------

@Composable
fun NoticeCard(icon: ImageVector, title: String, body: String, action: String, onAction: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = WarningAmber)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                Text(
                    body, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onAction) { Text(action) }
        }
    }
}

/**
 * Bar waveform with played portion highlighted. Tap or drag to seek; [onSeek] gets 0..1.
 * Shows a flat placeholder while [peaks] is null.
 */
@Composable
fun Waveform(
    peaks: FloatArray?,
    progress: Float,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Bookmark positions, 0..1. */
    markers: List<Float> = emptyList(),
) {
    val markerColor = WarningAmber
    val played = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(Unit) {
                detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        val bars = peaks?.size ?: AudioDecoder.WAVEFORM_BARS
        val slot = size.width / bars
        val barW = (slot * 0.6f).coerceAtLeast(1f)
        for (i in 0 until bars) {
            val level = peaks?.get(i)?.coerceIn(0.06f, 1f) ?: 0.06f
            val h = size.height * level
            val x = i * slot + (slot - barW) / 2
            drawRoundRect(
                color = if ((i + 0.5f) / bars <= progress) played else rest,
                topLeft = Offset(x, (size.height - h) / 2),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2, barW / 2),
            )
        }
        markers.forEach { m ->
            val x = m.coerceIn(0f, 1f) * size.width
            drawLine(markerColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            drawCircle(markerColor, radius = 3.dp.toPx(), center = Offset(x, 2.dp.toPx()))
        }
    }
}
