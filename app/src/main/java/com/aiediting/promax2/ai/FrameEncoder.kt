package com.aiediting.promax2.ai

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume

/** Encodes a numbered JPEG sequence into an H.264 (or MPEG-4 fallback) mp4 with a silent audio track. */
object FrameEncoder {

    private val X264 = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
    private val MPEG4 = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")

    suspend fun encode(
        dir: File, pattern: String, fps: Int, durationSec: Double, out: File, onProgress: (Float) -> Unit
    ): File {
        val common = listOf(
            "-y", "-framerate", fps.toString(), "-i", File(dir, pattern).absolutePath,
            "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo",
            "-map", "0:v", "-map", "1:a", "-c:a", "aac", "-b:a", "128k", "-shortest",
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
                        session.allLogsAsString.orEmpty().takeLast(1200)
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
