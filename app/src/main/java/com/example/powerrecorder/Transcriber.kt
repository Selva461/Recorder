package com.example.powerrecorder

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.concurrent.thread

/** Progress of the current transcription (only one runs at a time). */
data class TranscriptionState(
    val path: String,
    val title: String,
    val progress: Float = 0f,
    val text: String = "",
    val done: Boolean = false,
    val error: String? = null,
    val canDownloadLanguage: Boolean = false,
)

/**
 * Turns a recording into text with Android's on-device speech recognizer (Android 13+, works
 * offline once the language pack is installed). The file is decoded to 16 kHz mono PCM and
 * streamed to the recognizer as a segmented session, so long recordings are fully covered.
 * Nothing leaves the phone.
 */
object Transcriber {
    private const val TARGET_RATE = 16_000

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow<TranscriptionState?>(null)
    val state: StateFlow<TranscriptionState?> = _state

    /** Handles for one transcription run, so a finished run can never tear down a newer one. */
    private class Job(val recognizer: SpeechRecognizer, val readSide: ParcelFileDescriptor) {
        @Volatile var cancelled = false
        fun release() {
            cancelled = true
            Handler(Looper.getMainLooper()).post {
                runCatching { recognizer.destroy() }
                runCatching { readSide.close() }
            }
        }
    }

    private var job: Job? = null
    private var lastIntent: Intent? = null

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun unsupportedReason(context: Context): String = when {
        Build.VERSION.SDK_INT < 33 -> "Transcription needs Android 13 or newer."
        else -> "This phone doesn't provide on-device speech recognition."
    }

    val isRunning: Boolean get() = _state.value?.let { !it.done && it.error == null } == true

    fun start(context: Context, item: RecordingItem) {
        if (Build.VERSION.SDK_INT < 33) {
            _state.value = TranscriptionState(item.path, item.title, error = unsupportedReason(context))
            return
        }
        startApi33(context.applicationContext, item)
    }

    fun cancel() {
        job?.release()
        job = null
        _state.value = null
    }

    fun dismiss() { if (!isRunning) _state.value = null }

    /** Asks the system to download the speech model for the phone's language. */
    fun downloadLanguage(context: Context) {
        if (Build.VERSION.SDK_INT < 33) return
        val intent = lastIntent ?: buildIntent(null)
        runCatching {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
            r.triggerModelDownload(intent)
            main.postDelayed({ r.destroy() }, 5_000)
        }
    }

    @RequiresApi(33)
    private fun buildIntent(source: ParcelFileDescriptor?): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            if (source != null) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, TARGET_RATE)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
        }

    @RequiresApi(33)
    private fun startApi33(ctx: Context, item: RecordingItem) {
        cancel()
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            _state.value = TranscriptionState(item.path, item.title, error = unsupportedReason(ctx))
            return
        }
        _state.value = TranscriptionState(item.path, item.title)

        val pipe = ParcelFileDescriptor.createPipe()
        val writeSide = pipe[1]
        val intent = buildIntent(pipe[0])
        lastIntent = buildIntent(null)
        val text = StringBuilder()

        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        val thisJob = Job(r, pipe[0])
        job = thisJob
        r.setRecognitionListener(object : RecognitionListener {
            override fun onSegmentResults(segmentResults: Bundle) = appendResults(segmentResults)
            override fun onResults(results: Bundle) { appendResults(results); finish() }
            override fun onEndOfSegmentedSession() = finish()
            override fun onError(error: Int) {
                when (error) {
                    // No speech in the remaining audio: keep what we have.
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> finish()
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> fail(
                        "The speech model for your language isn't installed yet.", canDownload = true
                    )
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        fail("Microphone permission is needed for transcription.")
                    else -> if (text.isNotBlank()) finish() else fail("Transcription failed (code $error).")
                }
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            private fun appendResults(b: Bundle) {
                if (job !== thisJob) return
                val best = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!best.isNullOrBlank()) {
                    if (text.isNotEmpty()) text.append(' ')
                    text.append(best.trim())
                    _state.value = _state.value?.copy(text = text.toString())
                }
            }

            private fun finish() {
                if (job !== thisJob || _state.value?.done == true) return
                val result = text.toString().trim()
                runCatching {
                    RecordingLibrary.transcriptFile(ctx, item.name).writeText(
                        if (result.isEmpty()) "(No speech detected)" else result
                    )
                }
                _state.value = _state.value?.copy(done = true, progress = 1f, text = result)
                RecordingLibrary.notifyChanged()
                thisJob.release()
                job = null
            }

            private fun fail(message: String, canDownload: Boolean = false) {
                if (job !== thisJob) return
                _state.value = _state.value?.copy(error = message, canDownloadLanguage = canDownload)
                thisJob.release()
                job = null
            }
        })
        r.startListening(intent)

        // Feed decoded audio into the pipe on a background thread.
        val durationUs = item.durationMs * 1000.0
        thread(name = "transcribe-feed") {
            val out = ParcelFileDescriptor.AutoCloseOutputStream(writeSide)
            try {
                var carry = 0.0
                AudioDecoder.decodeMono(item.file, isCancelled = { thisJob.cancelled }) { samples, rate, ptsUs ->
                    val step = rate.toDouble() / TARGET_RATE
                    val outSamples = ArrayList<Short>(((samples.size / step) + 2).toInt())
                    var pos = carry
                    while (pos + step <= samples.size) {
                        // Box filter: average the source samples that fall in this output sample.
                        val from = pos.toInt()
                        val to = (pos + step).toInt().coerceAtMost(samples.size)
                        var sum = 0
                        for (i in from until to) sum += samples[i]
                        outSamples += (sum / maxOf(1, to - from)).toShort()
                        pos += step
                    }
                    carry = pos - samples.size
                    val bytes = ByteArray(outSamples.size * 2)
                    for (i in outSamples.indices) {
                        val v = outSamples[i].toInt()
                        bytes[i * 2] = (v and 0xFF).toByte()
                        bytes[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
                    }
                    out.write(bytes)
                    if (durationUs > 0) {
                        val p = (ptsUs / durationUs).toFloat().coerceIn(0f, 0.99f)
                        main.post {
                            if (job === thisJob) _state.value?.takeIf { !it.done }?.let { _state.value = it.copy(progress = p) }
                        }
                    }
                    !thisJob.cancelled
                }
            } catch (_: Exception) {
                // Pipe closed (cancelled or recognizer stopped) — nothing else to do.
            } finally {
                runCatching { out.close() } // end of audio → recognizer ends the segmented session
            }
        }
    }
}
