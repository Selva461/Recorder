package com.example.powerrecorder

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Full-screen in-call UI launched by CallInCallService when this app is the default dialer.
 */
class InCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE5484D),
                    background = Color(0xFF0E0F13),
                    surface = Color(0xFF0E0F13),
                    surfaceVariant = Color(0xFF1B1D24),
                    onSurfaceVariant = Color(0xFFA6A9B6),
                )
            ) {
                InCallScreen(onFinish = { finish() })
            }
        }
    }
}

@Composable
private fun InCallScreen(onFinish: () -> Unit) {
    val ctx = LocalContext.current
    val activeCall by CallRecorderState.activeCall.collectAsState()
    val recording by CallRecorderState.recording.collectAsState()
    val sourceLabel by CallRecorderState.activeAudioSourceLabel.collectAsState()

    LaunchedEffect(activeCall) {
        if (activeCall == null) onFinish()
    }

    val call = activeCall ?: return

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(call.isActive) {
        while (call.isActive) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = call.stateLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = call.number,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                if (call.isActive && call.connectedAtElapsedMs > 0L) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = formatInCallClock(now - call.connectedAtElapsedMs),
                        style = MaterialTheme.typography.titleLarge,
                        color = Color(0xFF3DD68C)
                    )
                }
                if (recording) {
                    Spacer(Modifier.height(16.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFFE5484D).copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = "● Recording · ${sourceLabel ?: "Call audio"}",
                            color = Color(0xFFFF7A7E),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (call.isRinging) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        CallActionCircle(
                            icon = Icons.Rounded.CallEnd,
                            label = "Decline",
                            containerColor = Color(0xFFE5484D),
                            onClick = { CallInCallService.rejectOrDisconnectCall() }
                        )
                        CallActionCircle(
                            icon = Icons.Rounded.Call,
                            label = "Answer",
                            containerColor = Color(0xFF3DD68C),
                            onClick = { CallInCallService.answerCall() }
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        CallActionCircle(
                            icon = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            label = if (call.isMuted) "Unmute" else "Mute",
                            containerColor = if (call.isMuted) Color.White else Color(0xFF262935),
                            iconTint = if (call.isMuted) Color.Black else Color.White,
                            onClick = { CallInCallService.toggleMute() }
                        )
                        CallActionCircle(
                            icon = if (recording) Icons.Rounded.Stop else Icons.Rounded.RadioButtonChecked,
                            label = if (recording) "Stop Rec" else "Record",
                            containerColor = if (recording) Color(0xFFE5484D) else Color(0xFF262935),
                            onClick = {
                                ctx.startForegroundService(
                                    Intent(ctx, CallRecordingService::class.java)
                                        .setAction(CallRecordingService.ACTION_TOGGLE_RECORDING)
                                )
                            }
                        )
                        CallActionCircle(
                            icon = Icons.Rounded.VolumeUp,
                            label = "Speaker",
                            containerColor = if (call.isSpeakerOn) Color.White else Color(0xFF262935),
                            iconTint = if (call.isSpeakerOn) Color.Black else Color.White,
                            onClick = { CallInCallService.toggleSpeaker() }
                        )
                    }
                    Spacer(Modifier.height(36.dp))
                    CallActionCircle(
                        icon = Icons.Rounded.CallEnd,
                        label = "End Call",
                        containerColor = Color(0xFFE5484D),
                        onClick = { CallInCallService.rejectOrDisconnectCall() }
                    )
                }
            }
        }
    }
}

@Composable
private fun CallActionCircle(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    iconTint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(containerColor)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFFA6A9B6))
    }
}

private fun formatInCallClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
