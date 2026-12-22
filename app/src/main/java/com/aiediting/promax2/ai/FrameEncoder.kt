package com.aiediting.promax2.ai
import java.nio.ByteOrder
import java.nio.ByteBuffer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
/** Encodes a numbered JPEG sequence into an H.264 (or MPEG-4 fallback) mp4 muxed with a real WAV file (silence when no [audio] is given). */
object FrameEncoder {
private val X264 = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
private val MPEG4 = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")
suspend fun encode(
dir: File, pattern: String, fps: Int, durationSec: Double, out: File, audio: File? = null,
onProgress: (Float) -> Unit
): File {
val wav = audio ?: File(dir, "silence.wav").also { Wav.writeSilence(it, durationSec) }
val common = listOf(
"-y", "-framerate", fps.toString(), "-i", File(dir, pattern).absolutePath,
"-i", wav.absolutePath,
"-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
"-map", "0:v", "-map", "1:a", "-c:a", "aac", "-b:a", "128k",
"-af", "apad", "-t", String.format(Locale.US, "%.3f", durationSec),
"-movflags", "+faststart"
)
var session = run(common + X264 + out.absolutePath, durationSec, onProgress)
if (ReturnCode.isCancel(session.returnCode)) throw CancellationException("Cancelled")
if (!ReturnCode.isSuccess(session.returnCode)) {
out.delete()
session = run(common + MPEG4 + out.absolutePath, durationSec, onProgress)
if (ReturnCode.isCancel(session.returnCode)) throw CancellationException("Cancelled")
if (!ReturnCode.isSuccess(session.returnCode)) {
throw IllegalStateException(
String.format(Locale.US, "FFmpeg failed (code %s).\n", session.returnCode) +
session.allLogsAsString.orEmpty().let { log ->
    log.lineSequence().filter { l -> listOf("Error", "Invalid", "failed").any { l.contains(it, true) } }
        .toList().takeLast(15).joinToString("\n").ifBlank { log.takeLast(1200) }
}
)
}
}
return out
}
private suspend fun run(args: List<String>, durationSec: Double, onProgress: (Float) -> Unit): FFmpegSession =
suspendCancellableCoroutine { cont ->
val session = FFmpegKit.executeWithArgumentsAsync(
args.toTypedArray(),
{ finished -> if (cont.isActive) cont.resume(finished) },
null,
{ stats -> onProgress(((stats.time / 1000.0) / durationSec).toFloat().coerceIn(0f, 1f)) }
)
cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
}
}

/** Minimal WAV reader and 44.1 kHz, 16-bit, mono PCM writer. */
object Wav {
    const val RATE = 44100

    fun writeSilence(file: File, seconds: Double) = write(file, ShortArray((seconds * RATE).toInt().coerceAtLeast(1)))

    fun write(file: File, samples: ShortArray) {
        val data = samples.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in samples) b.putShort(s)
        file.writeBytes(b.array())
    }

    /** Reads an 8/16-bit or float WAV (any rate or channel count) as 44.1 kHz mono. */
    fun readMono(file: File): ShortArray {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(b.limit() > 44 && b.getInt(0) == 0x46464952) { "The speech engine did not produce a WAV file." }
        var p = 12
        var format = 1
        var channels = 1
        var rate = RATE
        var bits = 16
        while (p + 8 <= b.limit()) {
            val id = b.getInt(p)
            val size = b.getInt(p + 4)
            val body = p + 8
            if (id == 0x20746d66) { // "fmt "
                format = b.getShort(body).toInt()
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == 0x61746164) { // "data"
                require(bits == 8 || bits == 16 || (bits == 32 && format == 3)) { "Unsupported speech audio format." }
                val len = if (size <= 0 || size > b.limit() - body) b.limit() - body else size
                val step = bits / 8 * channels
                val mono = FloatArray(len / step) { i ->
                    var sum = 0f
                    for (c in 0 until channels) {
                        val o = body + i * step + c * bits / 8
                        sum += when (bits) {
                            8 -> ((b.get(o).toInt() and 255) - 128) / 128f
                            16 -> b.getShort(o) / 32768f
                            else -> b.getFloat(o)
                        }
                    }
                    sum / channels
                }
                require(mono.isNotEmpty()) { "The speech engine produced no audio." }
                val n = (mono.size.toLong() * RATE / rate).toInt()
                return ShortArray(n) { i ->
                    val x = i.toDouble() * rate / RATE
                    val j = x.toInt().coerceAtMost(mono.size - 1)
                    val k = (j + 1).coerceAtMost(mono.size - 1)
                    val v = mono[j] + (mono[k] - mono[j]) * (x - j).toFloat()
                    (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                }
            }
            p = body + size + (size and 1)
        }
        error("The speech engine produced no audio.")
    }

    /** Loudness 0..1 for each video frame. */
    fun envelope(samples: ShortArray, fps: Int, frames: Int): FloatArray {
        val hop = RATE / fps
        val rms = FloatArray(frames) { f ->
            val from = (f * hop).coerceAtMost(samples.size)
            val to = ((f + 1) * hop).coerceAtMost(samples.size)
            var sum = 0.0
            for (i in from until to) sum += samples[i].toDouble() * samples[i]
            if (to > from) kotlin.math.sqrt(sum / (to - from)).toFloat() else 0f
        }
        val peak = rms.sortedArray()[(frames * 0.95f).toInt().coerceAtMost(frames - 1)].coerceAtLeast(1f)
        var last = 0f
        return FloatArray(frames) { i ->
            val v = (rms[i] / peak).coerceIn(0f, 1f)
            last += (v - last) * if (v > last) 0.7f else 0.45f
            last
        }
    }
}
