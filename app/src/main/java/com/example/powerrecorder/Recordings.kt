package com.example.powerrecorder

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream

private const val MIME = "audio/mp4"

fun loadRecordings(context: Context): List<File> {
    val inProgress = setOfNotNull(
        RecorderState.currentFile.value,
        CallRecorderState.currentFile.value,
    )
    return PowerButtonService.recordingsDir(context)
        .listFiles { f -> f.isFile && f.extension == "m4a" && f.absolutePath !in inProgress }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()
}

fun audioDurationMs(file: File): Long = try {
    MediaMetadataRetriever().run {
        setDataSource(file.absolutePath)
        val d = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        release()
        d
    }
} catch (_: Exception) { 0L }

private fun uriFor(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** Share to WhatsApp, Claude, Gmail, Drive, etc. */
fun shareRecording(context: Context, file: File) {
    val uri = uriFor(context, file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = MIME
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share recording"))
}

/** Share several recordings at once (WhatsApp, Gmail, Drive, etc.). */
fun shareRecordings(context: Context, files: List<File>) {
    if (files.isEmpty()) return
    if (files.size == 1) { shareRecording(context, files.first()); return }
    val uris = ArrayList(files.map { uriFor(context, it) })
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = MIME
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = ClipData.newRawUri(files.first().name, uris.first()).apply {
            for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share ${files.size} recordings"))
}

/** Open in another player app. */
fun openRecordingWith(context: Context, file: File) {
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uriFor(context, file), MIME)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(view, "Open with"))
    } catch (_: Exception) {
        Toast.makeText(context, "No app found to open audio", Toast.LENGTH_SHORT).show()
    }
}

/** Copy into the phone's public Recordings (or Music) folder so file managers can see it. */
fun saveToPhone(context: Context, file: File) {
    if (Build.VERSION.SDK_INT < 29) {
        Toast.makeText(context, "Not supported on this Android version — use Share", Toast.LENGTH_LONG).show()
        return
    }
    val folder = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        put(MediaStore.MediaColumns.MIME_TYPE, MIME)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/PowerRecorder")
    }
    try {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("insert failed")
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        Toast.makeText(context, "Saved to $folder/PowerRecorder", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Couldn't save: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

/** In-app player whose state the UI observes. */
class AudioPlayer {
    var currentPath by mutableStateOf<String?>(null); private set
    var isPlaying by mutableStateOf(false); private set
    var durationMs by mutableIntStateOf(0); private set
    var positionMs by mutableIntStateOf(0); private set
    private var mp: MediaPlayer? = null

    fun toggle(context: Context, file: File) {
        val p = mp
        if (p != null && currentPath == file.absolutePath) {
            if (p.isPlaying) { p.pause(); isPlaying = false } else { p.start(); isPlaying = true }
            return
        }
        release()
        if (file.length() == 0L) {
            Toast.makeText(context, "This recording is empty", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val m = MediaPlayer()
            m.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            FileInputStream(file).use { m.setDataSource(it.fd) }
            m.prepare()
            m.setOnCompletionListener {
                isPlaying = false
                positionMs = 0
                it.seekTo(0)
            }
            m.start()
            mp = m
            currentPath = file.absolutePath
            durationMs = m.duration
            positionMs = 0
            isPlaying = true
        } catch (e: Exception) {
            release()
            Toast.makeText(context, "Can't play here — opening another player", Toast.LENGTH_SHORT).show()
            openRecordingWith(context, file)
        }
    }

    fun seekTo(ms: Int) { mp?.seekTo(ms); positionMs = ms }

    fun poll() { mp?.let { if (it.isPlaying) positionMs = it.currentPosition } }

    fun pause() { mp?.let { if (it.isPlaying) it.pause() }; isPlaying = false }

    fun release() {
        mp?.release()
        mp = null
        currentPath = null
        isPlaying = false
        positionMs = 0
        durationMs = 0
    }
}
