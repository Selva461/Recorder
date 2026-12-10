package com.example.powerrecorder

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/** Decodes an audio file to 16-bit PCM with MediaCodec (no extra libraries). */
object AudioDecoder {

    /**
     * Streams decoded audio as mono 16-bit samples.
     * [onChunk] gets (samples, sampleRate, presentationTimeUs); return false to stop early.
     */
    fun decodeMono(
        file: File,
        isCancelled: () -> Boolean = { false },
        onChunk: (ShortArray, Int, Long) -> Boolean,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(inFormat, null, null, 0)
            c.start()

            var sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone && !isCancelled()) {
                if (!inputDone) {
                    val inIndex = c.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = c.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            c.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = c.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val buf = c.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val mono = toMono(buf, channels, floatPcm)
                            if (!onChunk(mono, sampleRate, info.presentationTimeUs)) outputDone = true
                        }
                        c.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun toMono(buf: java.nio.ByteBuffer, channels: Int, floatPcm: Boolean): ShortArray {
        val ch = max(1, channels)
        return if (floatPcm) {
            val fb = buf.asFloatBuffer()
            val frames = fb.remaining() / ch
            ShortArray(frames) { i ->
                var sum = 0f
                for (c in 0 until ch) sum += fb.get(i * ch + c)
                ((sum / ch).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            }
        } else {
            val sb = buf.asShortBuffer()
            val frames = sb.remaining() / ch
            ShortArray(frames) { i ->
                var sum = 0
                for (c in 0 until ch) sum += sb.get(i * ch + c)
                (sum / ch).toShort()
            }
        }
    }

    // ---------------- waveform ----------------

    const val WAVEFORM_BARS = 120

    /** Peak level per bar (0..1), cached on disk. Blocking; returns null on failure. */
    fun waveform(context: Context, file: File, durationMs: Long): FloatArray? {
        val cache = RecordingLibrary.waveformFile(context, file)
        if (cache.exists() && cache.length() == WAVEFORM_BARS.toLong()) {
            val bytes = cache.readBytes()
            return FloatArray(WAVEFORM_BARS) { (bytes[it].toInt() and 0xFF) / 255f }
        }
        if (durationMs <= 0) return null
        val peaks = IntArray(WAVEFORM_BARS)
        val totalUs = durationMs * 1000.0
        return try {
            decodeMono(file) { samples, rate, ptsUs ->
                val usPerSample = 1_000_000.0 / rate
                // Sample every 8th value: plenty for a waveform and much faster.
                var i = 0
                while (i < samples.size) {
                    val t = ptsUs + i * usPerSample
                    val bar = ((t / totalUs) * WAVEFORM_BARS).toInt().coerceIn(0, WAVEFORM_BARS - 1)
                    val v = abs(samples[i].toInt())
                    if (v > peaks[bar]) peaks[bar] = v
                    i += 8
                }
                true
            }
            val maxPeak = max(1, peaks.maxOrNull() ?: 1)
            val result = FloatArray(WAVEFORM_BARS) { peaks[it].toFloat() / maxPeak }
            cache.writeBytes(ByteArray(WAVEFORM_BARS) { (result[it] * 255).toInt().toByte() })
            result
        } catch (_: Exception) {
            null
        }
    }
}
