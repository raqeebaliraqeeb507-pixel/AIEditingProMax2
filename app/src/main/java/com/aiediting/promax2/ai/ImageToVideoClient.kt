package com.aiediting.promax2.ai
import kotlin.math.ceil
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.TextToSpeech
import android.os.Looper
import android.os.Handler
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
/**
* Photo -> Video, fully on-device: no API key, no network, $0.
* The prompt is parsed by [MotionSpec.parse] into camera curves, particles and colour grading, and every
* frame is rendered by [MotionRenderer], then encoded with FFmpeg.
*/
class ImageToVideoClient(private val context: Context) {
class ApiException(message: String) : Exception(message)
val isConfigured: Boolean get() = true
/**
* @param imageJpeg a JPEG file (already EXIF-rotated and size-capped)
* @param onFrame a small preview of the frame that was just rendered
* @param onProgress 0..1 over the whole job
* @return an .mp4 inside [outDir]
*/
suspend fun generate(
imageJpeg: File,
prompt: String,
spokenText: String,
outDir: File,
onFrame: (Bitmap) -> Unit = {},
onProgress: (Float) -> Unit = {},
onStatus: (String) -> Unit = {}
): File = withContext(Dispatchers.Default) {
onStatus("Analyzing photo...")
onProgress(0f)
var speech: File? = null
var samples: ShortArray? = null
if (spokenText.isNotBlank()) {
onStatus("Speaking your words...")
val raw = File(outDir, "tts_raw.wav")
synthesize(spokenText, raw)
val pcm = Wav.readMono(raw)
samples = pcm
speech = File(outDir, "speech.wav").also { Wav.write(it, pcm) }
}
val total = samples?.let { ceil(it.size * FPS.toDouble() / Wav.RATE).toInt().coerceAtLeast(2) } ?: DURATION_SEC * FPS
val duration = total / FPS.toDouble()
val voice = samples?.let { Wav.envelope(it, FPS, total) }
val photo = BitmapFactory.decodeFile(imageJpeg.absolutePath)
?: throw ApiException("Couldn't read the photo.")
val spec = MotionSpec.parse(prompt.ifBlank { "smooth cinematic push-in" })
val landscape = photo.width > photo.height * 1.1f
val w = if (landscape) 1280 else 720
val h = if (landscape) 720 else 1280
repeat(6) {
currentCoroutineContext().ensureActive()
delay(90)
onProgress((it + 1) * 0.0125f)
}
onStatus("Applying motion...")
val renderer = MotionRenderer(photo, spec, w, h)
val framesDir = File(outDir, "frames_${System.nanoTime()}").apply { mkdirs() }
val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
val canvas = Canvas(frame)
for (i in 0 until total) {
currentCoroutineContext().ensureActive()
val sec = i / FPS.toFloat()
renderer.draw(canvas, i / (total - 1f), sec, fadeIn = true, voice = voice?.get(i) ?: 0f)
FileOutputStream(File(framesDir, String.format(Locale.US, "f_%04d.jpg", i + 1))).use {
frame.compress(Bitmap.CompressFormat.JPEG, 92, it)
}
if (i % 3 == 0) onFrame(Bitmap.createScaledBitmap(frame, w / 3, h / 3, true))
onProgress(0.075f + 0.825f * (i + 1) / total)
}
frame.recycle()
photo.recycle()
onStatus("Rendering video...")
val out = File(outDir, "photo_video_${System.nanoTime()}.mp4")
FrameEncoder.encode(framesDir, "f_%04d.jpg", FPS, duration, out, speech) {
onProgress(0.9f + 0.1f * it)
}
framesDir.deleteRecursively()
onProgress(1f)
out
}
/** On-device TextToSpeech. The text is passed through untouched. */
private suspend fun synthesize(text: String, out: File) = withContext(Dispatchers.Main) {
    if (text.length > MAX_SPOKEN_CHARS) throw ApiException("Spoken words are limited to $MAX_SPOKEN_CHARS characters.")
    var engine: TextToSpeech? = null
    try {
        suspendCancellableCoroutine<Unit> { cont ->
            fun fail(message: String) {
                if (cont.isActive) cont.resumeWithException(ApiException(message))
            }
            engine = TextToSpeech(context) { status ->
                Handler(Looper.getMainLooper()).post {
                    val tts = engine
                    if (status != TextToSpeech.SUCCESS || tts == null) {
                        fail("No text-to-speech engine is available.")
                        return@post
                    }
                    val urdu = text.any { it in '\u0600'..'\u06FF' }
                    val locale = if (urdu) Locale("ur", "PK") else Locale.getDefault()
                    if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE &&
                        (urdu || tts.setLanguage(Locale.US) < TextToSpeech.LANG_AVAILABLE)
                    ) {
                        fail("Install the offline voice for this language in your phone's text-to-speech settings.")
                        return@post
                    }
                    if (tts.voice?.isNetworkConnectionRequired == true) {
                        val language = tts.voice?.locale?.language
                        val offline = tts.voices?.firstOrNull {
                            !it.isNetworkConnectionRequired && it.locale.language == language &&
                                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                        }
                        if (offline == null) {
                            fail("Download an offline voice in your phone's text-to-speech settings.")
                            return@post
                        }
                        tts.voice = offline
                    }
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) = fail("Speech synthesis failed.")
                    })
                    if (tts.synthesizeToFile(text, null, out, "speech") != TextToSpeech.SUCCESS) {
                        fail("Speech synthesis failed.")
                    }
                }
            }
        }
    } finally {
        engine?.stop()
        engine?.shutdown()
    }
}
companion object {
const val MAX_SPOKEN_CHARS = 1000
private const val FPS = 30
private const val DURATION_SEC = 5
}
}

