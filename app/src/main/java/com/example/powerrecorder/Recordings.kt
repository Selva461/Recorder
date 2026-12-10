package com.example.powerrecorder

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CopyOnWriteArraySet

private const val AUDIO_MIME = "audio/mp4"

private fun uriFor(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun startChooser(context: Context, intent: Intent, title: String) {
    try {
        context.startActivity(
            Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        Toast.makeText(context, "No app available for this", Toast.LENGTH_SHORT).show()
    }
}

/** Share one or many files (WhatsApp, Claude, Gmail, Drive, …). */
fun shareFiles(context: Context, files: List<File>, mime: String = AUDIO_MIME) {
    if (files.isEmpty()) return
    val uris = files.map { uriFor(context, it) }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }.apply {
        type = mime
        clipData = ClipData.newRawUri(files[0].name, uris[0]).apply {
            for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startChooser(context, intent, if (files.size == 1) "Share" else "Share ${files.size} files")
}

fun shareText(context: Context, text: String, subject: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, subject)
    }
    startChooser(context, intent, "Share transcript")
}

/** Open in another player app. */
fun openWith(context: Context, file: File) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uriFor(context, file), AUDIO_MIME)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startChooser(context, intent, "Open with")
}

/**
 * The app's single audio player. State is Compose-observable; services can also subscribe with
 * [addListener]. Handles audio focus, speed and skipping, and starts [PlaybackService] so
 * playback keeps going with media controls when the app is in the background.
 */
object Player {
    var currentPath by mutableStateOf<String?>(null); private set
    var currentTitle by mutableStateOf(""); private set
    var isPlaying by mutableStateOf(false); private set
    var durationMs by mutableIntStateOf(0); private set
    var positionMs by mutableIntStateOf(0); private set
    var speed by mutableFloatStateOf(1f); private set

    private var mp: MediaPlayer? = null
    private var appContext: Context? = null
    private var focusRequest: AudioFocusRequest? = null
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() { listeners.forEach { it() } }

    /** Tap on a recording: start it, or pause/resume it if it is already loaded. */
    fun playOrToggle(context: Context, item: RecordingItem) {
        if (mp != null && currentPath == item.path) { if (isPlaying) pause() else resume(); return }
        start(context, item)
    }

    private fun start(context: Context, item: RecordingItem) {
        stop()
        val ctx = context.applicationContext
        appContext = ctx
        if (item.file.length() == 0L) {
            Toast.makeText(ctx, "This recording is empty", Toast.LENGTH_SHORT).show()
            return
        }
        AppSettings.init(ctx)
        val m = MediaPlayer()
        try {
            m.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            FileInputStream(item.file).use { m.setDataSource(it.fd) }
            m.prepare()
            m.setOnCompletionListener {
                isPlaying = false
                positionMs = durationMs
                abandonFocus()
                changed()
            }
            mp = m
            currentPath = item.path
            currentTitle = item.title
            durationMs = m.duration
            positionMs = 0
            speed = AppSettings.playbackSpeed.value
            resume()
            try {
                ctx.startForegroundService(Intent(ctx, PlaybackService::class.java))
            } catch (_: Exception) {
                // Background start not allowed right now; in-app playback still works.
            }
        } catch (e: Exception) {
            m.release()
            mp = null
            Toast.makeText(ctx, "Can't play here, opening another player", Toast.LENGTH_SHORT).show()
            openWith(ctx, item.file)
        }
    }

    fun resume() {
        val m = mp ?: return
        if (!requestFocus()) return
        if (positionMs >= durationMs && durationMs > 0) m.seekTo(0)
        try {
            m.playbackParams = m.playbackParams.setSpeed(speed)
            m.start()
            isPlaying = true
        } catch (_: Exception) {
            isPlaying = m.isPlaying
        }
        changed()
    }

    fun pause() {
        mp?.let { if (it.isPlaying) it.pause() }
        isPlaying = false
        poll()
        changed()
    }

    fun toggle() { if (isPlaying) pause() else resume() }

    fun seekTo(ms: Int) {
        val m = mp ?: return
        val target = ms.coerceIn(0, durationMs)
        m.seekTo(target)
        positionMs = target
        changed()
    }

    fun skip(deltaMs: Int) = seekTo(positionMs + deltaMs)

    fun changeSpeed(value: Float) {
        speed = value
        AppSettings.setPlaybackSpeed(value)
        val m = mp ?: return
        try {
            val wasPlaying = m.isPlaying
            m.playbackParams = m.playbackParams.setSpeed(value)
            if (!wasPlaying && m.isPlaying) m.pause() // setting speed can auto-start playback
        } catch (_: Exception) {}
        changed()
    }

    fun poll() {
        mp?.let { runCatching { positionMs = it.currentPosition } }
    }

    fun stop() {
        mp?.let { runCatching { it.stop() }; it.release() }
        mp = null
        currentPath = null
        currentTitle = ""
        isPlaying = false
        positionMs = 0
        durationMs = 0
        abandonFocus()
        changed()
    }

    // ---------- audio focus ----------

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
    }

    private fun requestFocus(): Boolean {
        val ctx = appContext ?: return true
        val am = ctx.getSystemService(AudioManager::class.java) ?: return true
        val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
            .also { focusRequest = it }
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val ctx = appContext ?: return
        focusRequest?.let { ctx.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
    }
}
