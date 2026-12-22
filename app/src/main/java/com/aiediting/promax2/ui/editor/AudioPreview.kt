@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiediting.promax2.ui.editor

import com.aiediting.promax2.util.VoiceTools
import android.net.Uri
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.aiediting.promax2.data.AudioClip
import kotlin.math.abs

/**
 * Plays the background audio clips in sync with the timeline playhead.
 * One lightweight ExoPlayer per clip, created only while that clip is audible.
 */
class AudioPreview(private val context: Context) {

    private val players = HashMap<String, ExoPlayer>()
    private val signatures = HashMap<String, String>()

    fun sync(clips: List<AudioClip>, playheadMs: Long, playing: Boolean) {
        val alive = clips.map { it.id }.toSet()
        players.keys.filter { it !in alive }.forEach { release(it) }

        for (c in clips) {
            val fx = VoiceTools.preview(context, c)
            val sig = "${c.uri}:${c.trimStartMs}:${c.trimEndMs}:${fx?.name}"
            if (signatures[c.id] != null && signatures[c.id] != sig) release(c.id)

            val active = playing && playheadMs >= c.startMs && playheadMs < c.endMs
            var p = players[c.id]
            if (!active) {
                if (p != null) release(c.id) // free the decoder; recreated when audible again
                continue
            }
            if (p == null) {
                p = ExoPlayer.Builder(context).build().apply {
                    setMediaItem(
                        if (fx != null) MediaItem.fromUri(Uri.fromFile(fx))
                        else MediaItem.Builder()
                            .setUri(c.uri)
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(c.trimStartMs)
                                    .setEndPositionMs(c.trimEndMs)
                                    .build()
                            )
                            .build()
                    )
                    prepare()
                }
                players[c.id] = p
                signatures[c.id] = sig
            }
            val wanted = playheadMs - c.startMs
            p.volume = c.gainAt(wanted).coerceIn(0f, 1f)
            if (abs(p.currentPosition - wanted) > 350) p.seekTo(wanted)
            if (!p.isPlaying) p.play()
        }
    }

    private fun release(id: String) {
        players.remove(id)?.release()
        signatures.remove(id)
    }

    fun releaseAll() {
        players.keys.toList().forEach { release(it) }
    }
}

