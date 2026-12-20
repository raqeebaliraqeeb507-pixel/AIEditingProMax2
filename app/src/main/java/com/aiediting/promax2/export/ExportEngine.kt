package com.aiediting.promax2.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.util.ColorLook
import com.aiediting.promax2.util.OverlayRenderer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.cancellation.CancellationException

/**
 * Renders a [Project] to an MP4 in Movies/AIEditingProMax2 using FFmpeg.
 *
 * Pipeline: every main-track clip is normalized (scale+pad to the output size, constant fps,
 * stereo audio) and concatenated, then the look (filter/adjust/effect/AI) is applied, then
 * overlays are composited, and background audio clips are mixed in.
 *
 * The export length equals the main video track length.
 */
class ExportEngine(context: Context) {

    private val context = context.applicationContext

    @Volatile
    private var activeSessionId: Long? = null

    fun cancel() {
        val id = activeSessionId
        if (id != null) FFmpegKit.cancel(id) else FFmpegKit.cancel()
    }

    /** Returns the Uri of the finished file in the gallery. [onProgress] is called with 0..1. */
    suspend fun export(project: Project, onProgress: (Float) -> Unit): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(project.videoClips.isNotEmpty()) { "Add at least one clip before exporting." }
                val work = File(context.cacheDir, "export_${System.currentTimeMillis()}")
                work.mkdirs()
                try {
                    val plan = buildPlan(project, work)
                    val outFile = File(work, "out.mp4")

                    var session = runFfmpeg(plan, X264_ARGS, outFile, onProgress)
                    if (ReturnCode.isCancel(session.returnCode)) {
                        throw CancellationException("Export cancelled")
                    }
                    if (!ReturnCode.isSuccess(session.returnCode)) {
                        // The LGPL build has no libx264; retry with the built-in MPEG-4 encoder.
                        outFile.delete()
                        session = runFfmpeg(plan, MPEG4_ARGS, outFile, onProgress)
                        if (ReturnCode.isCancel(session.returnCode)) {
                            throw CancellationException("Export cancelled")
                        }
                        if (!ReturnCode.isSuccess(session.returnCode)) {
                            throw IllegalStateException(
                                "FFmpeg failed (code ${session.returnCode}).\n" +
                                    session.allLogsAsString.orEmpty().takeLast(1500)
                            )
                        }
                    }
                    onProgress(1f)
                    publish(outFile)
                } finally {
                    work.deleteRecursively()
                }
            }
        }

    // ---------------------------------------------------------------------------------------

    private class Plan(
        val inputArgs: List<String>,
        val filterGraph: String,
        val videoLabel: String,
        val audioLabel: String,
        val totalMs: Long,
        val fps: Int
    )

    private fun sec(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun frac(v: Float): String = String.format(Locale.US, "%.4f", v)

    /** FFmpeg's atempo only accepts 0.5..2.0 per instance, so chain several for 0.25x and 4x. */
    private fun atempoChain(speed: Float): String {
        if (speed == 1f) return ""
        val parts = mutableListOf<Float>()
        var s = speed
        while (s > 2f) { parts += 2f; s /= 2f }
        while (s < 0.5f) { parts += 0.5f; s /= 0.5f }
        parts += s
        return parts.joinToString(",", postfix = ",") { "atempo=" + String.format(Locale.US, "%.4f", it) }
    }

    private fun buildPlan(project: Project, work: File): Plan {
        val (w, h) = project.resolution.outputSize(project.aspect)
        val fps = project.resolution.fps
        val videoDurationMs = project.videoDurationMs

        val args = mutableListOf<String>()
        val graph = mutableListOf<String>()
        var inputIndex = 0

        // 1) Main track: normalize every clip, then concat.
        val concatInputs = StringBuilder()
        project.videoClips.forEachIndexed { i, clip ->
            val dur = sec(clip.durationMs)
            val idx = inputIndex++
            if (clip.isImage) {
                val img = prepareImage(Uri.parse(clip.uri), work, "clip_$i", w.coerceAtLeast(h))
                args += listOf("-loop", "1", "-framerate", fps.toString(), "-t", dur, "-i", img.absolutePath)
            } else {
                args += listOf(
                    "-ss", sec(clip.trimStartMs), "-t", sec(clip.sourceSpanMs),
                    "-i", saf(Uri.parse(clip.uri))
                )
            }
            val spd = String.format(Locale.US, "%.4f", clip.speed)
            graph += "[$idx:v]scale=$w:$h:force_original_aspect_ratio=decrease," +
                "pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black,setsar=1," +
                "setpts=(PTS-STARTPTS)/$spd,fps=$fps,format=yuv420p," +
                "trim=duration=$dur,setpts=PTS-STARTPTS[v$i]"
            graph += if (!clip.isImage && hasAudioTrack(Uri.parse(clip.uri))) {
                "[$idx:a]aresample=44100,aformat=sample_fmts=fltp:channel_layouts=stereo," +
                    atempoChain(clip.speed) +
                    "apad=whole_dur=$dur,atrim=0:$dur,asetpts=PTS-STARTPTS[a$i]"
            } else {
                "anullsrc=r=44100:cl=stereo:d=$dur,aformat=sample_fmts=fltp[a$i]"
            }
            concatInputs.append("[v$i][a$i]")
        }
        graph += "${concatInputs}concat=n=${project.videoClips.size}:v=1:a=1[vcat][acat]"

        // 2) Look: filter + adjustments + effect + AI options.
        var vLabel = "vcat"
        val look = ColorLook.ffmpegFilters(
            filter = project.filter,
            adj = project.adjustments,
            effect = project.effect,
            denoise = project.aiDenoise,
            enhance = project.aiEnhance
        )
        if (look.isNotEmpty()) {
            graph += "[vcat]${look.joinToString(",")}[vlook]"
            vLabel = "vlook"
        }

        // 3) Overlays (text/sticker via PNG, media via picture-in-picture).
        project.overlays.forEachIndexed { n, o ->
            if (o.startMs >= videoDurationMs) return@forEachIndexed
            val s = sec(o.startMs)
            val e = sec(minOf(o.endMs, videoDurationMs))
            val idx = inputIndex++
            when (o.kind) {
                OverlayKind.TEXT, OverlayKind.STICKER -> {
                    val png = OverlayRenderer.renderToPng(o, w, h, File(work, "overlay_$n.png"))
                    args += listOf("-loop", "1", "-framerate", fps.toString(), "-i", png.absolutePath)
                    graph += "[$vLabel][$idx:v]overlay=0:0:format=auto:enable='between(t,$s,$e)'[ov$n]"
                }
                OverlayKind.MEDIA -> {
                    val uri = Uri.parse(o.uri ?: return@forEachIndexed)
                    val dur = sec(o.durationMs)
                    val isImage = context.contentResolver.getType(uri).orEmpty().startsWith("image/")
                    if (isImage) {
                        val img = prepareImage(uri, work, "overlay_media_$n", w)
                        args += listOf("-loop", "1", "-framerate", fps.toString(), "-t", dur, "-i", img.absolutePath)
                    } else {
                        args += listOf("-t", dur, "-i", saf(uri))
                    }
                    val pipWidth = ((w * 0.35f).toInt() / 2) * 2
                    graph += "[$idx:v]scale=$pipWidth:-2,setsar=1,setpts=PTS-STARTPTS+$s/TB[mo$n]"
                    graph += "[$vLabel][mo$n]overlay=x=W*${frac(o.posX)}-w/2:y=H*${frac(o.posY)}-h/2:" +
                        "eof_action=pass:enable='between(t,$s,$e)'[ov$n]"
                }
            }
            vLabel = "ov$n"
        }

        // 4) Background audio clips mixed over the main track audio.
        var aLabel = "acat"
        val bgLabels = mutableListOf<String>()
        project.audioClips.forEachIndexed { j, a ->
            if (a.startMs >= videoDurationMs) return@forEachIndexed
            val idx = inputIndex++
            args += listOf("-ss", sec(a.trimStartMs), "-t", sec(a.durationMs), "-i", saf(Uri.parse(a.uri)))
            graph += "[$idx:a]aresample=44100,aformat=sample_fmts=fltp:channel_layouts=stereo," +
                "asetpts=PTS-STARTPTS,adelay=${a.startMs}|${a.startMs}[bg$j]"
            bgLabels += "[bg$j]"
        }
        if (bgLabels.isNotEmpty()) {
            graph += "[acat]${bgLabels.joinToString("")}amix=inputs=${bgLabels.size + 1}:" +
                "duration=first:dropout_transition=0:normalize=0[aout]"
            aLabel = "aout"
        }

        return Plan(
            inputArgs = args,
            filterGraph = graph.joinToString(";"),
            videoLabel = vLabel,
            audioLabel = aLabel,
            totalMs = videoDurationMs,
            fps = fps
        )
    }

    private suspend fun runFfmpeg(
        plan: Plan,
        encoderArgs: List<String>,
        outFile: File,
        onProgress: (Float) -> Unit
    ): FFmpegSession {
        val args = buildList {
            add("-y")
            addAll(plan.inputArgs)
            addAll(listOf("-filter_complex", plan.filterGraph))
            addAll(listOf("-map", "[${plan.videoLabel}]", "-map", "[${plan.audioLabel}]"))
            addAll(listOf("-r", plan.fps.toString(), "-t", sec(plan.totalMs)))
            addAll(encoderArgs)
            addAll(listOf("-c:a", "aac", "-b:a", "192k", "-ar", "44100"))
            addAll(listOf("-movflags", "+faststart"))
            add(outFile.absolutePath)
        }

        return suspendCancellableCoroutine { cont ->
            val session = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                { finished ->
                    activeSessionId = null
                    if (cont.isActive) cont.resume(finished)
                },
                null,
                { stats ->
                    val done = stats.time.toLong()
                    if (plan.totalMs > 0) {
                        onProgress((done.toFloat() / plan.totalMs).coerceIn(0f, 0.99f))
                    }
                }
            )
            activeSessionId = session.sessionId
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun saf(uri: Uri): String =
        FFmpegKitConfig.getSafParameterForRead(context, uri)
            ?: throw IllegalStateException("Cannot open $uri for reading")

    private fun hasAudioTrack(uri: Uri): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).any {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes a picked image, applies its EXIF rotation, caps its size, and stores it as a JPEG
     * in the work directory so FFmpeg can loop it as a normal file.
     */
    fun prepareImage(uri: Uri, work: File, name: String, maxSide: Int): File {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("Cannot decode image $uri")

        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        val bitmap: Bitmap = if (rotation != 0f) {
            Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height,
                Matrix().apply { postRotate(rotation) }, true
            ).also { if (it !== decoded) decoded.recycle() }
        } else decoded

        val file = File(work, "$name.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        return file
    }

    /** Copies a rendered file into the gallery (Movies/AIEditingProMax2) and returns its Uri. */
    fun publish(file: File): Uri {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "AIEditingProMax2_$stamp.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/AIEditingProMax2")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create the output file in Movies.")
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("Could not write the output file.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        }

        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            "AIEditingProMax2"
        ).apply { mkdirs() }
        val dest = File(dir, name)
        file.copyTo(dest, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
        return Uri.fromFile(dest)
    }

    private companion object {
        val X264_ARGS = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
        val MPEG4_ARGS = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")
    }
}
