package com.aiediting.promax2.util

import android.content.Context
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.aiediting.promax2.data.AudioClip
import com.aiediting.promax2.data.VoiceEffect
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

object VoiceTools {
    /** FFmpeg chain for an effect on 44.1 kHz audio; shared by preview and export. */
    fun filter(e: VoiceEffect): String? = when (e) {
        VoiceEffect.NONE -> null
        VoiceEffect.DEEP -> "asetrate=35280,aresample=44100,atempo=1.25"
        VoiceEffect.CHIPMUNK -> "asetrate=61740,aresample=44100,atempo=0.714286"
        VoiceEffect.ROBOT -> "aphaser=type=t:speed=2:decay=0.6,aecho=0.8:0.88:8:0.8"
        VoiceEffect.ECHO -> "aecho=0.8:0.88:250:0.45"
    }

    private val busy = HashSet<String>()

    /** The effected, trimmed audio for preview, or null while it is still rendering. */
    fun preview(context: Context, c: AudioClip): File? {
        val fx = filter(c.voiceEffect) ?: return null
        val key = "fx_" + "${c.uri}|${c.trimStartMs}|${c.trimEndMs}|$fx".hashCode()
        val out = File(context.cacheDir, "$key.m4a")
        if (out.exists()) return out
        synchronized(busy) { if (!busy.add(key)) return null }
        val tmp = File(context.cacheDir, "$key.tmp.m4a")
        val uri = Uri.parse(c.uri)
        val input = if (uri.scheme == "file") uri.path!! else FFmpegKitConfig.getSafParameterForRead(context, uri)
        val dur = String.format(Locale.US, "%.3f", c.durationMs / 1000.0)
        val args = arrayOf(
            "-y", "-ss", String.format(Locale.US, "%.3f", c.trimStartMs / 1000.0), "-t", dur, "-i", input, "-vn",
            "-af", "aresample=44100,$fx,apad=whole_dur=$dur,atrim=0:$dur", "-c:a", "aac", tmp.absolutePath
        )
        // A failed key stays in [busy] so it is not retried on every tick.
        FFmpegKit.executeWithArgumentsAsync(args) { s ->
            if (ReturnCode.isSuccess(s.returnCode) && tmp.renameTo(out)) synchronized(busy) { busy.remove(key) }
        }
        return null
    }

    suspend fun speak(context: Context, text: String, urdu: Boolean): File? = suspendCancellableCoroutine { cont ->
        val out = File(File(context.filesDir, "derived").apply { mkdirs() }, "tts_${System.currentTimeMillis()}.wav")
        var engine: TextToSpeech? = null
        fun finish(ok: Boolean) {
            engine?.shutdown()
            if (cont.isActive) cont.resume(if (ok && out.length() > 0) out else null)
        }
        engine = TextToSpeech(context) { status ->
            val tts = engine
            if (status != TextToSpeech.SUCCESS || tts == null) return@TextToSpeech finish(false)
            if (urdu && tts.setLanguage(Locale("ur", "PK")) < TextToSpeech.LANG_AVAILABLE) return@TextToSpeech finish(false)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = finish(true)
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = finish(false)
            })
            if (tts.synthesizeToFile(text, null, out, "tts") != TextToSpeech.SUCCESS) finish(false)
        }
        cont.invokeOnCancellation { engine?.shutdown() }
    }
}
