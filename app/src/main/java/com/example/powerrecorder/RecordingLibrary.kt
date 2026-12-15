package com.example.powerrecorder

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One recording as shown in the list. */
data class RecordingItem(
    val file: File,
    val title: String,
    val isCall: Boolean,
    val callNumber: String?,
    val dateMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val favorite: Boolean,
    val folder: String?,
    val hasTranscript: Boolean,
    /** Bookmarked positions in the audio (ms), sorted. */
    val bookmarks: List<Long> = emptyList(),
    val note: String? = null,
) {
    val name: String get() = file.name
    val path: String get() = file.absolutePath
}

/**
 * The recordings on disk plus their metadata (favorites, folders, call info, cached durations).
 * Metadata is keyed by file name and moved along on rename. All disk work must run off the
 * main thread; [version] changes whenever the library changes so screens can reload.
 */
object RecordingLibrary {
    private const val PREFS = "library"
    private const val KEY_FAV = "fav"
    private const val KEY_FOLDERS = "folders"
    private const val NO_NUMBER = "-"
    /** Per-recording metadata keys, moved on rename and removed on delete. */
    private val META_KEYS = listOf("call:", "folder:", "dur:", "marks:", "note:")

    private val DEFAULT_VOICE = Regex("""^Recording_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}$""")
    private val DEFAULT_CALL = Regex("""^Call_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}(?:_([0-9+]+))?_(?:dialer|fallback)$""")
    private val ILLEGAL = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    private lateinit var prefs: SharedPreferences
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun notifyChanged() { _version.value++ }

    fun recordingsDir(context: Context): File = PowerButtonService.recordingsDir(context)

    fun transcriptFile(context: Context, fileName: String): File =
        File(File(context.filesDir, "transcripts").apply { mkdirs() }, fileName.substringBeforeLast('.') + ".txt")

    fun waveformFile(context: Context, file: File): File =
        File(File(context.cacheDir, "waveforms").apply { mkdirs() }, "${file.name}.${file.length()}.wf")

    // ---------------- loading ----------------

    /** Reads every finished recording. Blocking: call from a background thread. */
    fun loadAll(context: Context): List<RecordingItem> {
        init(context)
        val inProgress = setOfNotNull(RecorderState.currentFile.value, CallRecorderState.currentFile.value)
        val favorites = prefs.getStringSet(KEY_FAV, emptySet()).orEmpty()
        val files = recordingsDir(context)
            .listFiles { f -> f.isFile && f.extension.equals("m4a", true) && f.absolutePath !in inProgress }
            .orEmpty()
        val edit = prefs.edit()
        val items = files.map { f ->
            val base = f.nameWithoutExtension
            // Remember call info the first time we see a call file, so it survives renames.
            var callMeta = prefs.getString("call:${f.name}", null)
            if (callMeta == null) {
                DEFAULT_CALL.matchEntire(base)?.let { m ->
                    callMeta = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: NO_NUMBER
                    edit.putString("call:${f.name}", callMeta)
                }
            }
            val isCall = callMeta != null
            val number = callMeta?.takeIf { it != NO_NUMBER }
            val title = when {
                DEFAULT_VOICE.matches(base) -> "Voice recording"
                isCall && DEFAULT_CALL.matches(base) -> if (number != null) "Call · $number" else "Call recording"
                else -> base
            }
            RecordingItem(
                file = f,
                title = title,
                isCall = isCall,
                callNumber = number,
                dateMs = f.lastModified(),
                durationMs = cachedDuration(f, edit),
                sizeBytes = f.length(),
                favorite = f.name in favorites,
                folder = prefs.getString("folder:${f.name}", null),
                hasTranscript = transcriptFile(context, f.name).exists(),
                bookmarks = parseMarks(prefs.getString("marks:${f.name}", null)),
                note = prefs.getString("note:${f.name}", null)?.takeIf { it.isNotBlank() },
            )
        }
        edit.apply()
        return items
    }

    private fun cachedDuration(f: File, edit: SharedPreferences.Editor): Long {
        val key = "dur:${f.name}"
        prefs.getString(key, null)?.split('|')?.let { parts ->
            if (parts.size == 2 && parts[0].toLongOrNull() == f.length()) {
                parts[1].toLongOrNull()?.let { return it }
            }
        }
        val ms = readDuration(f)
        if (ms > 0) edit.putString(key, "${f.length()}|$ms")
        return ms
    }

    private fun readDuration(f: File): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { r.release() }
        }
    }

    // ---------------- notes & bookmarks ----------------

    private fun parseMarks(raw: String?): List<Long> =
        raw?.split(',')?.mapNotNull { it.trim().toLongOrNull() }?.sorted().orEmpty()

    /** Saves bookmarks for a recording by file name (used by the recorder when it stops). */
    fun setBookmarks(context: Context, fileName: String, marks: List<Long>) {
        init(context)
        val edit = prefs.edit()
        if (marks.isEmpty()) edit.remove("marks:$fileName")
        else edit.putString("marks:$fileName", marks.sorted().joinToString(","))
        edit.apply()
        notifyChanged()
    }

    fun addBookmark(context: Context, item: RecordingItem, positionMs: Long) {
        // Ignore a bookmark within a second of an existing one.
        if (item.bookmarks.any { kotlin.math.abs(it - positionMs) < 1000 }) return
        setBookmarks(context, item.name, item.bookmarks + positionMs)
    }

    fun removeBookmark(context: Context, item: RecordingItem, positionMs: Long) =
        setBookmarks(context, item.name, item.bookmarks - positionMs)

    fun setNote(item: RecordingItem, note: String) {
        val clean = note.trim()
        val edit = prefs.edit()
        if (clean.isEmpty()) edit.remove("note:${item.name}") else edit.putString("note:${item.name}", clean)
        edit.apply()
        notifyChanged()
    }

    // ---------------- favorites & folders ----------------

    fun setFavorite(items: Collection<RecordingItem>, favorite: Boolean) {
        val set = prefs.getStringSet(KEY_FAV, emptySet()).orEmpty().toMutableSet()
        items.forEach { if (favorite) set += it.name else set -= it.name }
        prefs.edit().putStringSet(KEY_FAV, set).apply()
        notifyChanged()
    }

    fun folders(): List<String> =
        prefs.getStringSet(KEY_FOLDERS, emptySet()).orEmpty().sortedBy { it.lowercase() }

    fun addFolder(name: String): String? {
        val clean = cleanName(name) ?: return null
        val set = prefs.getStringSet(KEY_FOLDERS, emptySet()).orEmpty().toMutableSet()
        set += clean
        prefs.edit().putStringSet(KEY_FOLDERS, set).apply()
        notifyChanged()
        return clean
    }

    fun deleteFolder(name: String) {
        val set = prefs.getStringSet(KEY_FOLDERS, emptySet()).orEmpty().toMutableSet()
        set -= name
        val edit = prefs.edit().putStringSet(KEY_FOLDERS, set)
        prefs.all.keys.filter { it.startsWith("folder:") && prefs.getString(it, null) == name }
            .forEach { edit.remove(it) }
        edit.apply()
        notifyChanged()
    }

    /** Moves items into [folder], or out of any folder when it is null. */
    fun moveToFolder(items: Collection<RecordingItem>, folder: String?) {
        val edit = prefs.edit()
        items.forEach {
            if (folder == null) edit.remove("folder:${it.name}") else edit.putString("folder:${it.name}", folder)
        }
        edit.apply()
        notifyChanged()
    }

    // ---------------- rename & delete ----------------

    sealed interface RenameResult {
        data class Ok(val newFile: File) : RenameResult
        data class Error(val message: String) : RenameResult
    }

    /** Renames the file on disk (so shared files carry the name) and moves its metadata. */
    fun rename(context: Context, item: RecordingItem, newTitle: String): RenameResult {
        val clean = cleanName(newTitle) ?: return RenameResult.Error("Enter a name")
        if (clean == item.file.nameWithoutExtension) return RenameResult.Ok(item.file)
        val dir = item.file.parentFile ?: return RenameResult.Error("Can't rename this file")
        var target = File(dir, "$clean.m4a")
        var n = 2
        while (target.exists()) target = File(dir, "$clean ($n).m4a").also { n++ }

        val oldTranscript = transcriptFile(context, item.name)
        val oldWaveform = waveformFile(context, item.file)
        if (!item.file.renameTo(target)) return RenameResult.Error("Couldn't rename the file")

        moveMeta(item.name, target.name)
        if (oldTranscript.exists()) oldTranscript.renameTo(transcriptFile(context, target.name))
        oldWaveform.delete()
        notifyChanged()
        return RenameResult.Ok(target)
    }

    private fun moveMeta(from: String, to: String) {
        val edit = prefs.edit()
        META_KEYS.forEach { p ->
            prefs.getString("$p$from", null)?.let { edit.putString("$p$to", it) }
            edit.remove("$p$from")
        }
        val fav = prefs.getStringSet(KEY_FAV, emptySet()).orEmpty().toMutableSet()
        if (fav.remove(from)) { fav += to; edit.putStringSet(KEY_FAV, fav) }
        edit.apply()
    }

    fun delete(context: Context, items: Collection<RecordingItem>): Int {
        var deleted = 0
        val edit = prefs.edit()
        val fav = prefs.getStringSet(KEY_FAV, emptySet()).orEmpty().toMutableSet()
        items.forEach { item ->
            if (Player.currentPath == item.path) Player.stop()
            if (item.file.delete() || !item.file.exists()) {
                deleted++
                META_KEYS.forEach { edit.remove("$it${item.name}") }
                fav -= item.name
                transcriptFile(context, item.name).delete()
                waveformFile(context, item.file).delete()
            }
        }
        edit.putStringSet(KEY_FAV, fav).apply()
        notifyChanged()
        return deleted
    }

    private fun cleanName(raw: String): String? =
        raw.replace(ILLEGAL, "").trim().trim('.').take(80).takeIf { it.isNotBlank() }

    // ---------------- trim ----------------

    /**
     * Saves the part between [startMs] and [endMs] as a new recording, without re-encoding
     * (fast and lossless). Bookmarks and the note are carried over. Blocking.
     */
    fun trim(context: Context, item: RecordingItem, startMs: Long, endMs: Long): RenameResult {
        if (endMs - startMs < 1000) return RenameResult.Error("Keep at least 1 second")
        val dir = item.file.parentFile ?: return RenameResult.Error("Can't trim this file")
        val base = (cleanName(item.title) ?: item.file.nameWithoutExtension) + " (trimmed)"
        var target = File(dir, "$base.m4a")
        var n = 2
        while (target.exists()) target = File(dir, "$base $n.m4a").also { n++ }
        return try {
            AudioTrimmer.trim(item.file, target, startMs * 1000, endMs * 1000)
            val marks = item.bookmarks.filter { it in startMs..endMs }.map { it - startMs }
            setBookmarks(context, target.name, marks)
            item.note?.let { prefs.edit().putString("note:${target.name}", it).apply() }
            item.folder?.let { prefs.edit().putString("folder:${target.name}", it).apply() }
            notifyChanged()
            RenameResult.Ok(target)
        } catch (e: Exception) {
            target.delete()
            RenameResult.Error("Couldn't trim: ${e.message ?: "unknown error"}")
        }
    }

    // ---------------- clean-up ----------------

    /**
     * Deletes recordings older than the "auto-delete" setting. Starred recordings are always
     * kept. Runs at most once every few hours. Blocking.
     */
    fun cleanUpOld(context: Context): Int {
        init(context)
        AppSettings.init(context)
        val days = AppSettings.autoDeleteDays.value
        if (days <= 0) return 0
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_cleanup", 0L) < 6 * 60 * 60 * 1000L) return 0
        prefs.edit().putLong("last_cleanup", now).apply()
        val cutoff = now - days * 24L * 60 * 60 * 1000
        val old = loadAll(context).filter { !it.favorite && it.dateMs < cutoff }
        return if (old.isEmpty()) 0 else delete(context, old)
    }

    // ---------------- export ----------------

    /** Zips the given recordings (and their transcripts) into the cache. Blocking. */
    fun exportZip(context: Context, items: Collection<RecordingItem>): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the latest export
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val zip = File(dir, "PowerRecorder_$stamp.zip")
        val used = HashSet<String>()
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            items.forEach { item ->
                val entryName = unique(used, item.name)
                out.putNextEntry(ZipEntry(entryName).apply { time = item.dateMs })
                item.file.inputStream().use { it.copyTo(out) }
                out.closeEntry()
                val t = transcriptFile(context, item.name)
                if (t.exists()) {
                    out.putNextEntry(ZipEntry(unique(used, "transcripts/" + t.name)))
                    t.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        return zip
    }

    private fun unique(used: MutableSet<String>, name: String): String {
        var candidate = name
        var n = 2
        while (!used.add(candidate)) {
            candidate = name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "zip"); n++
        }
        return candidate
    }

    /** Copies a file to the public Downloads folder. Returns a user-facing message. */
    fun saveToDownloads(context: Context, file: File, mime: String): String {
        if (Build.VERSION.SDK_INT < 29) return "Saving to Downloads needs Android 10+. Use Share instead."
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PowerRecorder")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return "Couldn't save the file"
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            "Saved to Downloads/PowerRecorder"
        } catch (e: Exception) {
            "Couldn't save: ${e.message}"
        }
    }
}
