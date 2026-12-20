package com.aiediting.promax2.util

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Decodes an audio file with MediaCodec and returns normalized (0..1) peak values,
 * [PEAKS_PER_SECOND] per second of audio. Used to draw the audio waveform on the timeline.
 */
object WaveformExtractor {

    const val PEAKS_PER_SECOND = 20
    private const val MAX_PEAKS = PEAKS_PER_SECOND * 60 * 60 // 1 hour cap

    suspend fun extract(context: Context, uri: Uri): FloatArray = withContext(Dispatchers.IO) {
        runCatching { decode(context, uri) }.getOrDefault(FloatArray(0))
    }

    private fun decode(context: Context, uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)

            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i
                    trackFormat = f
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return FloatArray(0)

            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()

            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var samplesPerBucket = (sampleRate * channels / PEAKS_PER_SECOND).coerceAtLeast(1)

            val peaks = ArrayList<Float>()
            var bucketCount = 0
            var bucketMax = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            val deadline = System.currentTimeMillis() + 60_000L
            while (!outputDone && peaks.size < MAX_PEAKS && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val size = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx >= 0 -> {
                        val out = decoder.getOutputBuffer(outIdx)
                        if (out != null && info.size > 0) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            val shorts = out.order(ByteOrder.nativeOrder()).asShortBuffer()
                            while (shorts.hasRemaining()) {
                                val v = abs(shorts.get().toInt())
                                if (v > bucketMax) bucketMax = v
                                bucketCount++
                                if (bucketCount >= samplesPerBucket) {
                                    peaks.add((bucketMax / 32768f).coerceIn(0f, 1f))
                                    bucketCount = 0
                                    bucketMax = 0
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val nf = decoder.outputFormat
                        if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        samplesPerBucket = (sampleRate * channels / PEAKS_PER_SECOND).coerceAtLeast(1)
                    }
                }
            }
            if (bucketCount > 0) peaks.add((bucketMax / 32768f).coerceIn(0f, 1f))
            return peaks.toFloatArray()
        } finally {
            codec?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            runCatching { extractor.release() }
        }
    }
}
