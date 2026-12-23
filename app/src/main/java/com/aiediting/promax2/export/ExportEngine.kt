package com.aiediting.promax2.export

import com.aiediting.promax2.util.SubjectBlur
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.sample
import com.aiediting.promax2.data.TextAnim
import com.aiediting.promax2.ai.Wav
import com.aiediting.promax2.data.Cutout
import com.aiediting.promax2.util.AutoCutout
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKeyframe
import com.aiediting.promax2.util.VoiceTools
import com.aiediting.promax2.data.ClipTransition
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
    suspend fun export(project: Project, saveTo: File? = null, onProgress: (Float) -> Unit): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(project.videoClips.isNotEmpty()) { "Add at least one clip before exporting." }
                val notice = if (saveTo == null) ExportNotifier(context, ::cancel) else null
                val report: (Float) -> Unit = { notice?.progress(it); onProgress(it) }
                var success = false
                val work = File(context.cacheDir, "export_${System.currentTimeMillis()}")
                work.mkdirs()
                try {
                    val source = if (project.bokeh) {
                        project.copy(videoClips = SubjectBlur.apply(context, project.videoClips) { _, _ -> })
                    } else project
                    val plan = buildPlan(source, work)
                    val outFile = File(work, "out.mp4")

                    // Fast path: the phone's hardware H.264 encoder. Falls back to software encoders if it refuses.
                    var session = runFfmpeg(plan, hwArgs(project), outFile, report)
                    if (!ReturnCode.isSuccess(session.returnCode) && !ReturnCode.isCancel(session.returnCode)) {
                        outFile.delete()
                        session = runFfmpeg(plan, X264_ARGS, outFile, report)
                    }
                    if (ReturnCode.isCancel(session.returnCode)) {
                        throw CancellationException("Export cancelled")
                    }
                    if (!ReturnCode.isSuccess(session.returnCode)) {
                        // The LGPL build has no libx264; retry with the built-in MPEG-4 encoder.
                        outFile.delete()
                        session = runFfmpeg(plan, MPEG4_ARGS, outFile, report)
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
                    report(1f)
                    success = true
                    if (saveTo != null) {
                        saveTo.parentFile?.mkdirs()
                        outFile.copyTo(saveTo, overwrite = true)
                        Uri.fromFile(saveTo)
                    } else publish(outFile)
                } finally {
                    notice?.close(success)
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
            var vsrc = "[$idx:v]"
            if (clip.cutout.removeBg) {
                val (label, used) = cutoutGraph(
                    clip.cutout, vsrc, clip.trimStartMs, if (clip.isImage) 0L else clip.sourceSpanMs,
                    clip.isImage, dur, fps, "c$i", false, inputIndex, work, args, graph
                )
                vsrc = label
                inputIndex += used
            }
            val spd = String.format(Locale.US, "%.4f", clip.speed)
            val motionFx = when (project.motion) {
                1 -> ",zoompan=z='1+0.14*exp(-on/10)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d=1:s=${w}x$h:fps=$fps"
                2 -> {
                    val bw = (w * 1.06).toInt() / 2 * 2
                    val bh = (h * 1.06).toInt() / 2 * 2
                    ",scale=$bw:$bh,crop=$w:$h:x='(iw-$w)/2*(1+0.9*sin(t*55)*exp(-t*7))':y='(ih-$h)/2*(1+0.9*cos(t*61)*exp(-t*7))'"
                }
                else -> ""
            }
            val interp = if (project.smoothSlowMo && !clip.isImage && clip.speed < 1f) {
                "minterpolate=fps=$fps:mi_mode=mci:mc_mode=obmc:me_mode=bidir:me=epzs:vsbmc=1,"
            } else ""
            val next = project.videoClips.getOrNull(i + 1)?.transition
val feedsNext = next?.xfade != null
val fadeLen = minOf(0.22, clip.durationMs / 3000.0)
val globalFade = project.transitions && clip.durationMs >= 900L
val fd = String.format(Locale.US, "%.3f", fadeLen)
val fo = String.format(Locale.US, "%.3f", clip.durationMs / 1000.0 - fadeLen)
val fadeIn = if (globalFade && clip.transition == ClipTransition.NONE) ",fade=t=in:st=0:d=$fd" else ""
val fadeOut = if (globalFade && !feedsNext) ",fade=t=out:st=$fo:d=$fd" else ""
val orient = (if (clip.mirrorH) "hflip," else "") + when (clip.rotationDeg) {
    90 -> "transpose=1,"
    180 -> "hflip,vflip,"
    270 -> "transpose=2,"
    else -> ""
}
val posed = clip.keyframes.isNotEmpty() || clip.basePose != VideoClip.NEUTRAL
val normLabel = if (posed) "[n$i]" else "[b$i]"
// Crop hides the edges that deshake has to fill in.
val steady = if (clip.isImage) "" else when (clip.stabilize) {
    1 -> "format=yuv420p,deshake=rx=32:ry=32:edge=mirror,crop=iw*0.95:ih*0.95,"
    2 -> "format=yuv420p,deshake=rx=64:ry=64:edge=mirror:blocksize=16:contrast=60,crop=iw*0.9:ih*0.9,"
    else -> ""
}
graph += "$vsrc${orient}${steady}scale=$w:$h:force_original_aspect_ratio=decrease," +
    "pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black,setsar=1," +
    "setpts=(PTS-STARTPTS)/$spd,$interp" + "fps=$fps,format=yuv420p," +
    "trim=duration=$dur,setpts=PTS-STARTPTS$motionFx$fadeIn$fadeOut," +
    "fps=$fps,settb=AVTB,format=yuv420p,setsar=1$normLabel"
if (posed) {
val k = clip.keyframes
val base = clip.basePose
val alpha = alphaFx(k, base, 0L, clip.durationMs, fps, "clip$i", work)
val turns = k.any { it.rotationDeg != 0f } || (k.isEmpty() && base.rotationDeg != 0f)
val rotate = if (turns) "rotate=a='(${anim(k, 0L, base) { it.rotationDeg }})*PI/180':ow='hypot(iw,ih)':oh=ow:c=none," else ""
val size = "(${anim(k, 0L, base) { it.scale }})"
graph += "[n$i]format=rgba,$alpha${rotate}scale=w='max(2,trunc(iw*$size/2)*2)':h='max(2,trunc(ih*$size/2)*2)':eval=frame[pf$i]"
graph += "color=c=black:s=${w}x$h:r=$fps:d=$dur,settb=AVTB[pb$i]"
graph += "[pb$i][pf$i]overlay=x='W*(${anim(k, 0L, base) { it.posX }})-w/2':y='H*(${anim(k, 0L, base) { it.posY }})-h/2':" +
    "eval=frame:shortest=1:format=auto,format=yuv420p,settb=AVTB,setsar=1[b$i]"
}
val d = sec(clip.transitionMs)
val out = if (feedsNext) "[o$i]" else "[v$i]"
when (clip.transition) {
    ClipTransition.NONE -> graph += "[b$i]null$out"
    ClipTransition.FADE -> graph += "[b$i]fade=t=in:st=0:d=$d$out"
    ClipTransition.ZOOM_IN -> {
        val k = "(0.6+0.4*min(t/$d\\,1))"
        graph += "[b$i]scale=w='2*trunc($w*$k/2)':h='2*trunc($h*$k/2)':eval=frame[z$i]"
        graph += "color=c=black:s=${w}x$h:r=$fps:d=$dur[zb$i]"
        graph += "[zb$i][z$i]overlay=x=(W-w)/2:y=(H-h)/2:eval=frame:shortest=1,format=yuv420p,settb=AVTB$out"
    }
    ClipTransition.DISSOLVE, ClipTransition.WIPE_LEFT -> {
        graph += if (i == 0) {
            "color=c=black:s=${w}x$h:r=$fps:d=$d,format=yuv420p,setsar=1,settb=AVTB[tl$i]"
        } else {
            val from = sec((project.videoClips[i - 1].durationMs - 100).coerceAtLeast(0))
            "[t${i - 1}]trim=start=$from,setpts=PTS-STARTPTS,tpad=stop_mode=clone:stop_duration=$d," +
                "trim=duration=$d,fps=$fps,settb=AVTB[tl$i]"
        }
        graph += "[tl$i][b$i]xfade=transition=${clip.transition.xfade}:duration=$d:offset=0$out"
    }
}
if (feedsNext) graph += "[o$i]split[v$i][t$i]"
            graph += if (!clip.isImage && hasAudioTrack(Uri.parse(clip.uri))) {
                "[$idx:a]aresample=44100,aformat=sample_fmts=fltp:channel_layouts=stereo," +
                    atempoChain(clip.speed) +
                    "apad=whole_dur=$dur,atrim=0:$dur,asetpts=PTS-STARTPTS," +
                    "volume=${frac(if (clip.muted) 0f else clip.volume)}[a$i]"
            } else {
                val silence = File(work, "silence_$i.wav")
                Wav.writeSilence(silence, clip.durationMs / 1000.0)
                val silent = inputIndex++
                args += listOf("-i", silence.absolutePath)
                "[$silent:a]aformat=sample_fmts=fltp:channel_layouts=stereo,apad=whole_dur=$dur,atrim=0:$dur[a$i]"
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
            enhance = project.aiEnhance,
            work = work
        )
        val lookAll = look.toMutableList()
        if (project.beatFlash && project.beatMarkersMs.isNotEmpty()) {
            val terms = project.beatMarkersMs.filter { it < videoDurationMs }.take(150).joinToString("+") {
                "between(t,${sec(it)},${sec(it + 110)})"
            }
            if (terms.isNotEmpty()) lookAll += "eq=eval=frame:brightness='0.35*($terms)':saturation='1+0.4*($terms)'"
        }
        if (lookAll.isNotEmpty()) {
            graph += "[vcat]${lookAll.joinToString(",")}[vlook]"
            vLabel = "vlook"
        }
        // 3) Overlays (text/sticker via PNG, media via picture-in-picture).
        project.overlays.forEachIndexed { n, o ->
            if (o.startMs >= videoDurationMs) return@forEachIndexed
            val s = sec(o.startMs)
            val e = sec(minOf(o.endMs, videoDurationMs))
            val idx = inputIndex++
            val zoom = minOf(3f, maxOf(1f, if (o.keyframes.isEmpty()) o.scale else o.keyframes.maxOf { it.scale }),
                maxOf(1f, 4320f / maxOf(w, h)))
            if (o.kind == OverlayKind.MEDIA) {
                val uri = Uri.parse(o.uri ?: return@forEachIndexed)
                val dur = sec(o.durationMs)
                val isImage = context.contentResolver.getType(uri).orEmpty().startsWith("image/") || uri.path?.endsWith(".jpg") == true || uri.path?.endsWith(".png") == true
                if (isImage) {
                    val img = prepareImage(uri, work, "overlay_media_$n", w)
                    args += listOf("-loop", "1", "-framerate", fps.toString(), "-t", dur, "-i", img.absolutePath)
                } else {
                    args += listOf("-t", dur, "-i", saf(uri))
                }
                val pipWidth = ((w * 0.35f * zoom).toInt() / 2) * 2
                var osrc = "[$idx:v]"
                if (o.cutout.removeBg) {
                    val (label, used) = cutoutGraph(
                        o.cutout, osrc, 0L, if (isImage) 0L else o.durationMs,
                        isImage, dur, fps, "o$n", true, inputIndex, work, args, graph
                    )
                    osrc = label
                    inputIndex += used
                }
                graph += "${osrc}scale=$pipWidth:-2,setsar=1,setpts=PTS-STARTPTS+$s/TB,format=rgba[src$n]"
            } else if (o.animated && listOf(o.animIn, o.animOut, o.animLoop).contains(TextAnim.TYPEWRITER)) {
                val frames = OverlayRenderer.renderFrames(o, w, h, zoom, fps, File(work, "type_$n"))
                args += listOf("-framerate", fps.toString(), "-i", frames.absolutePath)
                graph += "[$idx:v]format=rgba,setpts=PTS-STARTPTS+$s/TB[src$n]"
            } else {
                val png = OverlayRenderer.renderSprite(o, w, h, zoom, File(work, "overlay_$n.png"))
                args += listOf("-loop", "1", "-framerate", fps.toString(), "-i", png.absolutePath)
                graph += "[$idx:v]format=rgba[src$n]"
            }
            val k = o.keyframes
            val alpha = alphaFx(k, o.basePose, o.startMs, o.durationMs, fps, "layer$n", work) { o.animAt(it).alpha }
            val size = "(${anim(k, o.startMs, o.basePose) { it.scale }})/${frac(zoom)}"
            val turns = o.rotationDeg != 0f || o.keyframes.any { it.rotationDeg != 0f }
            val rotate = if (turns) "rotate=a='(${anim(k, o.startMs, o.basePose) { it.rotationDeg }})*PI/180':ow='hypot(iw,ih)':oh=ow:c=none," else ""
            graph += "[src$n]format=rgba,$alpha${rotate}scale=w='max(2,trunc(iw*$size/2)*2)':h='max(2,trunc(ih*$size/2)*2)':eval=frame[sp$n]"
            graph += "[$vLabel][sp$n]overlay=x='W*(${anim(k, o.startMs, o.basePose) { it.posX }})-w/2':y='H*(${anim(k, o.startMs, o.basePose) { it.posY }}${bounceExpr(o)})-h/2':" +
                "eval=frame:eof_action=pass:format=auto:enable='between(t,$s,$e)'[ov$n]"
            vLabel = "ov$n"
        }

        // 4) Background audio clips mixed over the main track audio.
        var aLabel = "acat"
        val musicLabels = mutableListOf<String>()
        val voiceLabels = mutableListOf<String>()
        val duck = duckExpr(project)
        project.audioClips.forEachIndexed { j, a ->
            if (a.startMs >= videoDurationMs) return@forEachIndexed
            val idx = inputIndex++
            args += listOf("-ss", sec(a.trimStartMs), "-t", sec(a.durationMs), "-i", saf(Uri.parse(a.uri)))
            val ducked = if (duck != null && !a.isVoice) ",volume='$duck':eval=frame" else ""
            graph += "[$idx:a]aresample=44100,aformat=sample_fmts=fltp:channel_layouts=stereo," +
                "asetpts=PTS-STARTPTS," + audioFx(a) + "adelay=${a.startMs}|${a.startMs}$ducked[bg$j]"
            (if (a.isVoice) voiceLabels else musicLabels) += "[bg$j]"
        }
        var main = "[acat]"
        var music: List<String> = musicLabels
        if (project.autoDuck && musicLabels.isNotEmpty()) {
            // Also duck under sound from the video itself (speech in the clips).
            graph += "[acat]asplit[amain][akey]"
            main = "[amain]"
            val one = if (musicLabels.size == 1) "anull" else "amix=inputs=${musicLabels.size}:dropout_transition=0:normalize=0"
            graph += "${musicLabels.joinToString("")}$one[music]"
            graph += "[music][akey]sidechaincompress=threshold=0.03:ratio=20:attack=20:release=300:" +
                "mix=${frac((1f - project.duckLevel).coerceIn(0f, 1f))}[ducked]"
            music = listOf("[ducked]")
        }
        val bgLabels = music + voiceLabels
        if (bgLabels.isNotEmpty()) {
            graph += "$main${bgLabels.joinToString("")}amix=inputs=${bgLabels.size + 1}:" +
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

    /** Volume envelope under voiceover, mirroring [Project.duckGain]; null when nothing to duck. */
    private fun duckExpr(p: Project): String? {
        val voices = p.audioClips.filter { it.isVoice && !it.muted }
        if (!p.autoDuck || voices.isEmpty()) return null
        val sum = voices.joinToString("+") {
            "clip(min(t-(${sec(it.startMs - 250)}),${sec(it.endMs + 250)}-t)/0.25,0,1)"
        }
        return "1-${frac(1f - p.duckLevel)}*min($sum,1)"
    }

    /** Vertical offset in `t`, mirroring [OverlayClip.animAt]. */
    private fun bounceExpr(o: OverlayClip): String {
        if (!o.animated) return ""
        val t = "(t-${sec(o.startMs)})"
        fun fall(p: String) = "(-0.15*(1-$p)*abs(cos($p*PI*2.5)))"
        val out = StringBuilder()
        if (o.animIn == TextAnim.BOUNCE) out.append("+${fall("clip($t/${sec(o.inMs)},0,1)")}")
        if (o.animOut == TextAnim.BOUNCE) out.append("+${fall("clip((${sec(o.durationMs)}-$t)/${sec(o.outMs)},0,1)")}")
        if (o.animLoop == TextAnim.BOUNCE) out.append("-0.02*abs(sin(PI*$t/0.5))")
        return out.toString()
    }

    /** alphamerge the person matte onto [src], then lay it over the chosen fill and glow. */
    private fun cutoutGraph(
        c: Cutout, src: String, fromMs: Long, spanMs: Long, still: Boolean, dur: String, fps: Int,
        tag: String, keepAlpha: Boolean, firstInput: Int, work: File,
        args: MutableList<String>, graph: MutableList<String>
    ): Pair<String, Int> {
        val dir = File(work, "cut_$tag")
        AutoCutout.writeExport(c, fromMs, fromMs + spanMs, dir)
        fun input(pattern: String, one: String) {
            args += if (still) listOf("-loop", "1", "-framerate", fps.toString(), "-t", dur, "-i", File(dir, one).absolutePath)
            else listOf("-framerate", AutoCutout.FPS.toString(), "-i", File(dir, pattern).absolutePath)
        }
        input("a_%05d.jpg", "a_00001.jpg")
        graph += "[$firstInput:v]format=gray[m$tag]"
        graph += "${src}setpts=PTS-STARTPTS,split[s$tag][r$tag]"
        graph += "[m$tag][s$tag]scale2ref[mk$tag][sz$tag]"
        graph += "[sz$tag]format=rgba[f$tag]"
        graph += "[f$tag][mk$tag]alphamerge[fg$tag]"
        val fill = when (c.bgFillColor) {
            "transparent" -> if (keepAlpha) "format=rgba,colorchannelmixer=aa=0" else "drawbox=c=black:t=fill,format=rgba"
            "blur" -> "gblur=sigma=18,format=rgba"
            else -> "drawbox=c=0x${c.bgFillColor.removePrefix("#")}:t=fill,format=rgba"
        }
        graph += "[r$tag]$fill[bg$tag]"
        var base = "[bg$tag]"
        var used = 1
        if (c.cutoutOutline != 0) {
            input("r_%05d.png", "r_00001.png")
            graph += "[${firstInput + 1}:v]format=rgba[g$tag]"
            graph += "[g$tag]${base}scale2ref[gk$tag][gb$tag]"
            graph += "[gb$tag][gk$tag]overlay=format=rgb[gl$tag]"
            base = "[gl$tag]"
            used = 2
        }
        graph += "$base[fg$tag]overlay=format=rgb[cut$tag]"
        return "[cut$tag]" to used
    }

    /** Voice effect, volume and fades for a background clip, ending with a comma. */
    private fun audioFx(a: com.aiediting.promax2.data.AudioClip): String {
        val d = sec(a.durationMs)
        val out = StringBuilder()
        VoiceTools.filter(a.voiceEffect)?.let { out.append("$it,apad=whole_dur=$d,atrim=0:$d,") }
        out.append("volume=${frac(if (a.muted) 0f else a.volume)},")
        if (a.fadeInMs > 0) out.append("afade=t=in:st=0:d=${sec(a.fadeInMs)},")
        if (a.fadeOutMs > 0) out.append("afade=t=out:st=${sec((a.durationMs - a.fadeOutMs).coerceAtLeast(0))}:d=${sec(a.fadeOutMs)},")
        return out.toString()
    }

    /** FFmpeg expression in `t` for one keyframed value; mirrors [sample]. */
    private fun anim(
        k: List<OverlayKeyframe>, offsetMs: Long, base: OverlayKeyframe, v: (OverlayKeyframe) -> Float
    ): String {
        if (k.isEmpty()) return frac(v(base))
        val expr = StringBuilder(frac(v(k.first())))
        k.zipWithNext { a, b ->
            val u = "clip((t-${sec(offsetMs + a.timeMs).let { if (it.startsWith("-")) "($it)" else it }})/${sec(b.timeMs - a.timeMs)},0,1)"
            expr.append("+(${frac(v(b) - v(a))})*$u*$u*(3-2*$u)")
        }
        return expr.toString()
    }

    /**
     * Opacity filter ending with a comma, or "" when fully opaque. colorchannelmixer takes no time
     * expression, so an animated value is sent frame by frame through sendcmd.
     */
    private fun alphaFx(
        k: List<OverlayKeyframe>, base: OverlayKeyframe, offsetMs: Long, durationMs: Long,
        fps: Int, tag: String, work: File, mul: (Long) -> Float = { 1f }
    ): String {
        val frames = (durationMs * fps / 1000).toInt()
        val values = (0..frames).map { frac(k.sample(it * 1000L / fps, base).opacity * mul(it * 1000L / fps)) }
        val first = values.first()
        if (values.all { it == first }) return if (first == frac(1f)) "" else "colorchannelmixer=aa=$first,"
        val commands = File(work, "alpha_$tag.cmd")
        commands.writeText(buildString {
            for (f in 1..frames) if (values[f] != values[f - 1]) {
                val at = String.format(Locale.US, "%.4f", offsetMs / 1000.0 + f.toDouble() / fps - 0.0005)
                append("$at colorchannelmixer@$tag aa ${values[f]};\n")
            }
        })
        return "sendcmd=f=${commands.absolutePath},colorchannelmixer@$tag=aa=$first,"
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
        if (uri.scheme == "file") (uri.path ?: throw IllegalStateException("Bad file uri $uri")) else FFmpegKitConfig.getSafParameterForRead(context, uri)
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

    private fun hwArgs(project: Project): List<String> {
        val (w, h) = project.resolution.outputSize(project.aspect)
        val mbps = (w.toLong() * h * project.resolution.fps / 1_000_000L * 0.09).toInt().coerceIn(6, 90)
        return listOf("-c:v", "h264_mediacodec", "-b:v", "${mbps}M", "-pix_fmt", "yuv420p")
    }

    private companion object {
        val X264_ARGS = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
        val MPEG4_ARGS = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")
    }
}
