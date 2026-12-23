package com.aiediting.promax2.data

/** The "velocity curve": normal -> slow -> slowest -> slow -> normal, built from five consecutive pieces. */
object SpeedRamp {
    private val CUTS = doubleArrayOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0)
    private val SPEEDS = floatArrayOf(1f, 0.6f, 0.25f, 0.6f, 1f)

    /** Splits [c] into the ramp, or returns it unchanged when it is a photo, already re-timed or too short. */
    fun split(c: VideoClip): List<VideoClip> {
        val span = c.sourceSpanMs
        if (c.isImage || c.speed != 1f || span < 1500L) return listOf(c)
        return SPEEDS.indices.map { i ->
            c.copy(
transition = if (i == 0) c.transition else ClipTransition.NONE,
                id = newId(),
                trimStartMs = c.trimStartMs + (span * CUTS[i]).toLong(),
                trimEndMs = if (i == SPEEDS.lastIndex) c.trimEndMs else c.trimStartMs + (span * CUTS[i + 1]).toLong(),
                speed = SPEEDS[i]
            )
        }
    }

    /** Slow motion on the opening (up to 2 s of source) of the first eligible video. */
    fun slowStart(clips: List<VideoClip>): List<VideoClip> {
        val i = clips.indexOfFirst { !it.isImage && it.speed == 1f && it.sourceSpanMs >= 1500L }
        if (i < 0) return clips
        val c = clips[i]
        val cut = c.trimStartMs + minOf(2000L, c.sourceSpanMs / 2)
        val head = c.copy(trimEndMs = cut, speed = 0.5f)
        val tail = c.copy(id = newId(), trimStartMs = cut, transition = ClipTransition.NONE)
        return clips.take(i) + head + tail + clips.drop(i + 1)
    }

    /** Applies the ramp to the first clip that can take it. */
    fun applyToFirstVideo(clips: List<VideoClip>): List<VideoClip> {
        val i = clips.indexOfFirst { !it.isImage && it.speed == 1f && it.sourceSpanMs >= 1500L }
        if (i < 0) return clips
        return clips.take(i) + split(clips[i]) + clips.drop(i + 1)
    }
}
