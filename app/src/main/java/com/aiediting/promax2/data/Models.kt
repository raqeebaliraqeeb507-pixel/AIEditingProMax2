package com.aiediting.promax2.data

import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

/** Canvas aspect ratio of the project. */
enum class AspectRatio(val label: String, val w: Int, val h: Int) {
    LANDSCAPE("16:9", 16, 9),
    PORTRAIT("9:16", 9, 16);

    val ratio: Float get() = w.toFloat() / h.toFloat()
}

/** Export resolution choices shown in the editor's top bar. */
enum class ExportResolution(val label: String, val shortSide: Int, val fps: Int) {
    P720("720p", 720, 30),
    P1080("1080p", 1080, 30),
    K4("4K 60fps", 2160, 60);

    /** Output (width, height) for an aspect ratio. Always even numbers, as H.264/MPEG-4 require. */
    fun outputSize(aspect: AspectRatio): Pair<Int, Int> =
        if (aspect == AspectRatio.LANDSCAPE) {
            (shortSide * 16 / 9) to shortSide
        } else {
            shortSide to (shortSide * 16 / 9)
        }
}

enum class FilterPreset(val label: String) {
    NONE("Original"),
    VIVID("Vivid"),
    WARM("Warm"),
    COOL("Cool"),
    MONO("Mono"),
    VINTAGE("Vintage")
}

enum class EffectPreset(val label: String) {
    NONE("None"),
    BLUR("Blur"),
    SHARPEN("Sharpen"),
    VIGNETTE("Vignette"),
    GRAIN("Film Grain")
}

/** Basic color adjustments. brightness -1..1 (0 = none), contrast 0..2 (1 = none), saturation 0..2 (1 = none). */
data class Adjustments(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f
) {
    val isToneNeutral: Boolean get() = highlights == 0f && shadows == 0f && temperature == 0f && tint == 0f
    val isNeutral: Boolean get() = brightness == 0f && contrast == 1f && saturation == 1f && isToneNeutral

    /** (gain, offset in 0..255) for r, g, b; shared by preview and export. */
    fun tone(): List<Pair<Float, Float>> {
        val base = (1f + 0.3f * highlights) * (1f - 0.25f * shadows)
        val lift = 63.75f * shadows
        return listOf(1f + 0.2f * temperature, 1f - 0.2f * tint, 1f - 0.2f * temperature).map { base * it to lift * it }
    }
}

enum class ClipTransition(val label: String, val xfade: String? = null) {
    NONE("None"), FADE("Fade"), DISSOLVE("Dissolve", "fade"), WIPE_LEFT("Wipe left", "wipeleft"), ZOOM_IN("Zoom in")
}

enum class VoiceEffect(val label: String) { NONE("None"), DEEP("Deep"), CHIPMUNK("Chipmunk"), ROBOT("Robot"), ECHO("Echo") }

/** Background removal settings. [dir] holds frames sampled from source time [startMs] to [endMs]. */
data class Cutout(
    val removeBg: Boolean = false,
    val bgFeather: Float = 0.3f,
    /** 0 none, 1 cyan glow, 2 white glow. */
    val cutoutOutline: Int = 0,
    /** "transparent", "blur" or "#RRGGBB". */
    val bgFillColor: String = "transparent",
    val dir: String = "",
    val startMs: Long = 0L,
    val endMs: Long = 0L
)

/** [timeMs] is relative to the overlay's start. */
data class OverlayKeyframe(
    val timeMs: Long, val posX: Float, val posY: Float, val scale: Float, val rotationDeg: Float, val opacity: Float = 1f
)

/** Pose at [localMs]: smoothstep between keyframes (same curve as export), or [base] when there are none. */
fun List<OverlayKeyframe>.sample(localMs: Long, base: OverlayKeyframe): OverlayKeyframe {
    if (isEmpty()) return base.copy(timeMs = localMs)
    val i = indexOfLast { it.timeMs <= localMs }
    if (i < 0) return first().copy(timeMs = localMs)
    if (i == lastIndex) return last().copy(timeMs = localMs)
    val a = this[i]
    val b = this[i + 1]
    val u = (localMs - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
    val s = u * u * (3 - 2 * u)
    fun mix(x: Float, y: Float) = x + (y - x) * s
    return OverlayKeyframe(localMs, mix(a.posX, b.posX), mix(a.posY, b.posY), mix(a.scale, b.scale),
        mix(a.rotationDeg, b.rotationDeg), mix(a.opacity, b.opacity))
}

/** A clip on the main video track (a video, or a still image shown for [durationMs]). */
data class VideoClip(
    val id: String = newId(),
    val uri: String,
    val name: String,
    val isImage: Boolean,
    val sourceDurationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val speed: Float = 1f,
    val transition: ClipTransition = ClipTransition.NONE,
    val rotationDeg: Int = 0,
    val mirrorH: Boolean = false,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val cutout: Cutout = Cutout(),
    /** Free transform; posX/posY are the picture's center as fractions of the canvas. */
    val posX: Float = 0.5f,
    val posY: Float = 0.5f,
    val scale: Float = 1f,
    val angleDeg: Float = 0f,
    val opacity: Float = 1f,
    /** Times are relative to the clip's start on the timeline. */
    val keyframes: List<OverlayKeyframe> = emptyList(),
    /** 0 off, 1 recommended, 2 most stable. */
    val stabilize: Int = 0
) {
    val basePose: OverlayKeyframe get() = OverlayKeyframe(0L, posX, posY, scale, angleDeg, opacity)
    fun poseAt(localMs: Long): OverlayKeyframe = keyframes.sample(localMs, basePose)
    fun shiftKeys(byMs: Long) = copy(keyframes = keyframes.map { it.copy(timeMs = it.timeMs - byMs) })

    companion object {
        val NEUTRAL = OverlayKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f)
    }

    val transitionMs: Long get() = minOf(500L, durationMs / 2)
    /** Length of the trimmed source section, before speed is applied. */
    val sourceSpanMs: Long get() = trimEndMs - trimStartMs

    /** Length on the timeline, after speed is applied. */
    val durationMs: Long get() = (sourceSpanMs / speed).toLong()
}

/** A clip on the audio track. [startMs] is where it begins on the project timeline. */
data class AudioClip(
    val id: String = newId(),
    val uri: String,
    val name: String,
    val startMs: Long,
    val sourceDurationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val voiceEffect: VoiceEffect = VoiceEffect.NONE
) {
    val durationMs: Long get() = trimEndMs - trimStartMs
    /** Loudness at [localMs] into the clip, with linear fades (matches FFmpeg afade). */
    fun gainAt(localMs: Long): Float {
        if (muted) return 0f
        var g = volume
        if (fadeInMs > 0) g *= (localMs.toFloat() / fadeInMs).coerceIn(0f, 1f)
        if (fadeOutMs > 0) g *= ((durationMs - localMs).toFloat() / fadeOutMs).coerceIn(0f, 1f)
        return g
    }
    val endMs: Long get() = startMs + durationMs
}

enum class OverlayKind { TEXT, STICKER, MEDIA }

/**
 * An item on the overlay track: text, an emoji sticker, or a picture-in-picture media overlay.
 * [posX]/[posY] are the center of the item as fractions of the canvas (0..1).
 */
data class OverlayClip(
    val id: String = newId(),
    val kind: OverlayKind,
    val label: String,
    val uri: String? = null,
    val startMs: Long,
    val durationMs: Long,
    val posX: Float = 0.5f,
    val posY: Float = 0.5f,
    /** Text look: 0 plain, 1 pop (yellow, outlined), 2 glow (neon cyan). */
    val style: Int = 0,
    /** 0 default font, 1 Urdu Nastaliq (uses the device Nastaliq font when present). */
    val font: Int = 0,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val opacity: Float = 1f,
    val keyframes: List<OverlayKeyframe> = emptyList(),
    val cutout: Cutout = Cutout(),
    /** Text background box. Opacity 0 means none; radius 0..1 is a fraction of half a line. */
    val bgColor: Int = 0xFF000000.toInt(),
    val bgOpacity: Float = 0f,
    val bgRadius: Float = 0.3f
    ) {
    val endMs: Long get() = startMs + durationMs

    val basePose: OverlayKeyframe get() = OverlayKeyframe(0L, posX, posY, scale, rotationDeg, opacity)

    /** Pose at [localMs] after the overlay's start. */
    fun poseAt(localMs: Long): OverlayKeyframe = keyframes.sample(localMs, basePose)

    fun shiftKeys(byMs: Long) = copy(keyframes = keyframes.map { it.copy(timeMs = it.timeMs - byMs) })
}

data class Project(
    val id: String = newId(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val aspect: AspectRatio = AspectRatio.LANDSCAPE,
    val resolution: ExportResolution = ExportResolution.P1080,
    val videoClips: List<VideoClip> = emptyList(),
    val audioClips: List<AudioClip> = emptyList(),
    val overlays: List<OverlayClip> = emptyList(),
    val filter: FilterPreset = FilterPreset.NONE,
    val effect: EffectPreset = EffectPreset.NONE,
    val adjustments: Adjustments = Adjustments(),
    val aiEnhance: Boolean = false,
    val aiDenoise: Boolean = false,
    /** Beat markers on the timeline (ms). Used for beat-synced editing and stored in templates. */
    val beatMarkersMs: List<Long> = emptyList(),
    /** Pro FX (all free): frame interpolation on slowed clips, background blur, beat flashes, fade transitions. */
    val smoothSlowMo: Boolean = false,
    val bokeh: Boolean = false,
    val beatFlash: Boolean = false,
    val transitions: Boolean = false,
    /** Cut effect applied at the start of every clip: 0 none, 1 zoom punch, 2 shake. */
    val motion: Int = 0
    ) {
    /** Length of the main video track. */
    val videoDurationMs: Long get() = videoClips.sumOf { it.durationMs }

    /** Length of the whole timeline (longest of all tracks). */
    val totalDurationMs: Long
        get() = maxOf(
            videoDurationMs,
            audioClips.maxOfOrNull { it.endMs } ?: 0L,
            overlays.maxOfOrNull { it.endMs } ?: 0L
        )

    val thumbnailUri: String? get() = videoClips.firstOrNull()?.uri
}

/** mm:ss (or h:mm:ss for long projects). */
fun formatTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
