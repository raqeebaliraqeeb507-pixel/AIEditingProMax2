package com.aiediting.promax2.ai

import android.content.Context
import android.net.Uri
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AudioClip
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.newId
import com.aiediting.promax2.util.WaveformExtractor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One-tap "AI Magic Edit". Rule-based (runs on the device, no API key needed):
 *  1. drops silent / flat sections of each clip (using the audio level),
 *  2. keeps the most energetic window of long clips,
 *  3. snaps every cut to a beat (the music's beats, or a 120 BPM grid when there is no music),
 *  4. applies a vivid look + enhance + fade transitions and writes the beat markers.
 */
object MagicEdit {
    private const val PPS = WaveformExtractor.PEAKS_PER_SECOND
    private const val MIN_MS = 900L
    private const val MAX_MS = 5000L
    private const val MIN_SILENCE_MS = 1200L
    private const val PAD_MS = 250L

    /** Energy peaks of [clip]'s audio as beat times on the project timeline. */
    fun detectBeats(peaks: FloatArray, clip: AudioClip, maxMs: Long): List<Long> {
        if (peaks.isEmpty()) return emptyList()
        val hopMs = 1000f / PPS
        val window = 10
        val found = mutableListOf<Long>()
        var last = -100
        for (i in 1 until peaks.size - 1) {
            val from = max(0, i - window)
            val to = min(peaks.size - 1, i + window)
            var sum = 0f
            for (j in from..to) sum += peaks[j]
            val mean = sum / (to - from + 1)
            val v = peaks[i]
            if (v > 0.12f && v > mean * 1.4f && v >= peaks[i - 1] && v >= peaks[i + 1] && i - last >= 6) {
                val t = clip.startMs + (i * hopMs).toLong() - clip.trimStartMs
                if (t >= clip.startMs && t < clip.endMs && t <= maxMs) found += t
                last = i
            }
        }
        return found
    }

    fun gridBeats(maxMs: Long, intervalMs: Long = 500L): List<Long> =
        (1..(maxMs / intervalMs).toInt()).map { it * intervalMs }

    private class Seg(val clip: VideoClip, val startMs: Long, val endMs: Long, val peaks: FloatArray)

    suspend fun run(context: Context, project: Project, musicBeats: List<Long>): Project {
        // 1) split every video clip into its "active" parts
        val segs = mutableListOf<Seg>()
        for (c in project.videoClips) {
            if (c.isImage || c.speed != 1f) {
                segs += Seg(c, c.trimStartMs, c.trimEndMs, FloatArray(0))
                continue
            }
            val peaks = WaveformExtractor.extract(context, Uri.parse(c.uri))
            val active = activeRanges(peaks, c.trimStartMs, c.trimEndMs)
            if (active.isEmpty()) segs += Seg(c, c.trimStartMs, c.trimEndMs, peaks)
            else active.forEach { segs += Seg(c, it.first, it.second, peaks) }
        }

        // 2+3) pick the best window of long segments and snap each cut to a beat
        val total = project.videoDurationMs.coerceAtLeast(MIN_MS)
        val beats = (musicBeats.ifEmpty { gridBeats(total + 6000L) }).sorted()
        val out = mutableListOf<VideoClip>()
        var t = 0L
        for (s in segs) {
            val c = s.clip
            if (c.isImage || c.speed != 1f) {
                val len = if (c.isImage) c.durationMs.coerceIn(MIN_MS, 3500L) else c.durationMs
                val take = snap(t, len, len, beats)
                out += if (c.isImage) c.copy(id = newId(), trimStartMs = 0L, trimEndMs = take)
                else c.copy(id = newId(), trimEndMs = c.trimStartMs + (take * c.speed).toLong())
                t += take
                continue
            }
            var start = s.startMs
            val avail = s.endMs - s.startMs
            if (avail > MAX_MS) start = bestWindow(s.peaks, s.startMs, s.endMs, MAX_MS)
            val room = min(avail, s.endMs - start)
            val take = snap(t, min(room, MAX_MS), room, beats)
            out += c.copy(id = newId(), trimStartMs = start, trimEndMs = start + take)
            t += take
        }

        val look = if (project.filter == FilterPreset.NONE) FilterPreset.VIVID else project.filter
        val adj = if (project.adjustments.isNeutral) Adjustments(0.02f, 1.08f, 1.15f) else project.adjustments
        return project.copy(
            videoClips = out,
            filter = look,
            adjustments = adj,
            aiEnhance = true,
            aiDenoise = true,
            transitions = true,
            beatMarkersMs = beats.filter { it <= t }
        )
    }

    /** Length (ms) of a cut that starts at [t]: the beat closest to t+[target], never longer than [room]. */
    private fun snap(t: Long, target: Long, room: Long, beats: List<Long>): Long {
        if (target <= MIN_MS) return target
        val goal = t + target
        val best = beats.filter { it - t in MIN_MS..room }.minByOrNull { abs(it - goal) }
        return if (best != null) best - t else target
    }

    /** Ranges inside [from, to] (source ms) that are not silent; empty = nothing to remove. */
    private fun activeRanges(peaks: FloatArray, from: Long, to: Long): List<Pair<Long, Long>> {
        if (peaks.isEmpty()) return emptyList()
        val maxPeak = peaks.maxOrNull() ?: 0f
        if (maxPeak < 0.05f) return emptyList() // no real audio: keep the clip untouched
        val threshold = max(0.05f, maxPeak * 0.12f)
        val a = (from * PPS / 1000L).toInt().coerceIn(0, peaks.size)
        val b = (to * PPS / 1000L).toInt().coerceIn(a, peaks.size)
        val ranges = mutableListOf<LongArray>()
        var i = a
        while (i < b) {
            if (peaks[i] >= threshold) {
                var j = i
                var lastLoud = i
                while (j < b && (j - lastLoud) * 1000L / PPS < MIN_SILENCE_MS) {
                    if (peaks[j] >= threshold) lastLoud = j
                    j++
                }
                val s = max(from, i * 1000L / PPS - PAD_MS)
                val e = min(to, (lastLoud + 1) * 1000L / PPS + PAD_MS)
                if (e - s >= MIN_MS / 2) ranges += longArrayOf(s, e)
                i = lastLoud + 1
            } else i++
        }
        if (ranges.isEmpty()) return emptyList()
        val kept = ranges.sumOf { it[1] - it[0] }
        if (kept >= (to - from) * 0.95) return emptyList() // nothing worth cutting
        return ranges.map { it[0] to it[1] }
    }

    /** Start of the [window]-long stretch with the highest audio energy. */
    private fun bestWindow(peaks: FloatArray, from: Long, to: Long, window: Long): Long {
        if (peaks.isEmpty()) return from
        var best = from
        var bestSum = -1f
        var s = from
        while (s + window <= to) {
            val a = (s * PPS / 1000L).toInt().coerceIn(0, peaks.size)
            val b = ((s + window) * PPS / 1000L).toInt().coerceIn(a, peaks.size)
            var sum = 0f
            for (k in a until b) sum += peaks[k]
            if (sum > bestSum) { bestSum = sum; best = s }
            s += 250L
        }
        return best
    }
}
