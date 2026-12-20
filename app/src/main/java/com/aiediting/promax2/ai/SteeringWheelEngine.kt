package com.aiediting.promax2.ai

import android.content.Context
import android.net.Uri
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.export.ExportEngine
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.hypot

data class SteeringParams(
    val holdSec: Float = 1.8f,
    val spinSec: Float = 0.7f,
    val turns: Int = 1,
    val clockwise: Boolean = true,
    /** Number of frames averaged for motion blur (odd, 3..11). */
    val blurFrames: Int = 7,
    val aspect: AspectRatio = AspectRatio.PORTRAIT,
    val resolution: ExportResolution = ExportResolution.P720
)

/**
 * Renders the "steering wheel" transition: the photo sits still, then spins like a wheel
 * (accelerating), cuts to the next photo that is already spinning at the same speed and
 * decelerates to rest. With one photo it spins in, holds, then spins out.
 *
 * Motion blur is real: rendering runs at 60 fps and `tmix` averages consecutive frames, so
 * fast rotation smears into arcs while still frames stay perfectly sharp.
 *
 * Each source is either a photo (looped still) or an mp4 returned by the image-to-video API.
 */
class SteeringWheelEngine(context: Context) {

    private val context = context.applicationContext
    private val exporter = ExportEngine(context)

    @Volatile
    private var sessionId: Long? = null

    fun cancel() {
        sessionId?.let { FFmpegKit.cancel(it) } ?: FFmpegKit.cancel()
    }

    /** A source for one segment: always a photo, optionally with an AI-generated video clip. */
    class Source(val photo: Uri, val aiClip: File? = null)

    suspend fun render(
        sources: List<Source>,
        p: SteeringParams,
        onProgress: (Float) -> Unit
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            require(sources.size in 1..2) { "Pick one or two photos." }
            val work = File(context.cacheDir, "steer_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val (w, h) = p.resolution.outputSize(p.aspect)
                val rot = ceil(hypot(w.toDouble(), h.toDouble())).toInt().let { if (it % 2 == 0) it else it + 1 }

                // (spinIn, spinOut) for each segment.
                val flags = if (sources.size == 1) listOf(true to true) else listOf(false to true, true to false)

                val args = mutableListOf("-y")
                val graph = mutableListOf<String>()
                var totalSec = 0.0

                sources.forEachIndexed { i, src ->
                    val (spinIn, spinOut) = flags[i]
                    val len = (if (spinIn) p.spinSec else 0f) + p.holdSec + (if (spinOut) p.spinSec else 0f)
                    totalSec += len
                    val lenS = f(len.toDouble())

                    // Input
                    val head = if (src.aiClip != null) {
                        args += listOf("-i", src.aiClip.absolutePath)
                        "[$i:v]fps=$FPS,tpad=stop_mode=clone:stop_duration=$lenS,trim=duration=$lenS,setpts=PTS-STARTPTS"
                    } else {
                        val img = exporter.prepareImage(src.photo, work, "photo_$i", maxOf(w, h))
                        args += listOf("-loop", "1", "-framerate", FPS.toString(), "-t", lenS, "-i", img.absolutePath)
                        "[$i:v]fps=$FPS"
                    }

                    val angle = angleExpr(p, spinIn, spinOut)
                    graph += "$head,format=rgba,split[a$i][b$i]"
                    graph += "[a$i]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h," +
                        "gblur=sigma=28,eq=brightness=-0.18[bg$i]"
                    graph += "[b$i]scale=$w:$h:force_original_aspect_ratio=decrease,setsar=1," +
                        "rotate=a='$angle':ow=$rot:oh=$rot:c=black@0[fg$i]"
                    graph += "[bg$i][fg$i]overlay=(W-w)/2:(H-h)/2:format=auto,setsar=1," +
                        "trim=duration=$lenS,setpts=PTS-STARTPTS[seg$i]"
                }

                val joined = sources.indices.joinToString("") { "[seg$it]" }
                graph += if (sources.size == 1) {
                    "[seg0]format=yuv420p,tmix=frames=${p.blurFrames},fps=30[vout]"
                } else {
                    "${joined}concat=n=${sources.size}:v=1:a=0,format=yuv420p," +
                        "tmix=frames=${p.blurFrames},fps=30[vout]"
                }

                // Silent stereo track so every player/uploader accepts the file.
                args += listOf("-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo")
                val audioIndex = sources.size

                val out = File(work, "out.mp4")
                val common = args + listOf(
                    "-filter_complex", graph.joinToString(";"),
                    "-map", "[vout]", "-map", "$audioIndex:a",
                    "-t", f(totalSec),
                    "-c:a", "aac", "-b:a", "128k", "-shortest",
                    "-movflags", "+faststart"
                )

                var session = run(common + X264 + out.absolutePath, totalSec, onProgress)
                if (ReturnCode.isCancel(session.returnCode)) throw CancellationException("Cancelled")
                if (!ReturnCode.isSuccess(session.returnCode)) {
                    out.delete()
                    session = run(common + MPEG4 + out.absolutePath, totalSec, onProgress)
                    if (ReturnCode.isCancel(session.returnCode)) throw CancellationException("Cancelled")
                    if (!ReturnCode.isSuccess(session.returnCode)) {
                        throw IllegalStateException(
                            "FFmpeg failed (code ${session.returnCode}).\n" +
                                session.allLogsAsString.orEmpty().takeLast(1500)
                        )
                    }
                }
                onProgress(1f)
                exporter.publish(out)
            } finally {
                work.deleteRecursively()
            }
        }
    }

    /**
     * Rotation angle (radians) as a function of segment time t:
     *  - spin-in:  -TH * (1 - t/S)^2   (starts fast, decelerates to 0)
     *  - hold:     0
     *  - spin-out:  TH * ((t - tin - H)/S)^2   (accelerates)
     * TH is a whole number of turns, so the frame is upright at both ends of a spin, and the
     * angular speed at the end of spin-out equals the speed at the start of the next spin-in.
     */
    private fun angleExpr(p: SteeringParams, spinIn: Boolean, spinOut: Boolean): String {
        val th = (if (p.clockwise) 1.0 else -1.0) * p.turns * 2.0 * Math.PI
        val s = p.spinSec.toDouble()
        val tin = if (spinIn) s else 0.0
        val hold = p.holdSec.toDouble()
        return "if(lt(t,${f(tin)}),${f(-th)}*pow(1-t/${f(s)},2)," +
            "if(lt(t,${f(tin + hold)}),0,${f(th)}*pow((t-${f(tin + hold)})/${f(s)},2)))"
    }

    private suspend fun run(args: List<String>, totalSec: Double, onProgress: (Float) -> Unit): FFmpegSession =
        suspendCancellableCoroutine { cont ->
            val session = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                { finished ->
                    sessionId = null
                    if (cont.isActive) cont.resume(finished)
                },
                null,
                { stats ->
                    val done = stats.time.toDouble() / 1000.0
                    onProgress((done / totalSec).toFloat().coerceIn(0f, 0.99f))
                }
            )
            sessionId = session.sessionId
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }

    private fun f(v: Double): String = String.format(Locale.US, "%.4f", v)

    private companion object {
        const val FPS = 60
        val X264 = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
        val MPEG4 = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")
    }
}
