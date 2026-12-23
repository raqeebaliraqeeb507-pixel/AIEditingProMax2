package com.aiediting.promax2.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.core.graphics.PathParser
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Free, key-less sources with offline fallbacks. All calls block; run on Dispatchers.IO. */
object OnlineLibrary {
    /** [source] is an https URL, a local path, or "gen:<aevalsrc expression>". */
    data class Track(val title: String, val source: String, val credit: String = "")

    private fun dir(c: Context) = File(c.filesDir, "derived").apply { mkdirs() }

    private fun <T> get(url: String, read: (java.io.InputStream) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 30000
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use(read)
        } finally { c.disconnect() }
    }

    private fun text(url: String) = get(url) { it.bufferedReader().readText() }

    private fun download(url: String, out: File): File {
        if (out.exists()) return out
        val tmp = File(out.path + ".tmp")
        get(url) { input -> tmp.outputStream().use { input.copyTo(it) } }
        check(tmp.renameTo(out))
        return out
    }

    val offlineIcons = listOf("mdi:heart", "mdi:star", "mdi:fire", "mdi:thumb-up", "mdi:arrow-right-bold", "mdi:camera", "mdi:music-note", "mdi:crown")

    fun searchIcons(query: String): List<String> = runCatching {
        val a = JSONObject(text("https://api.iconify.design/search?query=${Uri.encode(query)}&prefix=mdi&limit=48")).getJSONArray("icons")
        List(a.length()) { a.getString(it) }
    }.getOrElse { offlineIcons.filter { query.lowercase() in it } }.ifEmpty { offlineIcons }

    /** Offline shapes used when an icon can't be downloaded (24x24 path data). */
    private val builtIn = mapOf(
        "mdi:heart" to "M12 21C5 15 2 12 2 8a5 5 0 0 1 10-2a5 5 0 0 1 10 2c0 4-3 7-10 13z",
        "mdi:star" to "M12 2l3 7 7 .6-5.3 4.700 1.600 7.200L12 17.800 5.700 21.500l1.600-7.200L2 9.600 9 9z"
    )

    /** White PNG of a monochrome Iconify icon. */
    fun icon(c: Context, name: String): File {
        val out = File(dir(c), "icon_${name.replace(':', '_')}.png")
        if (out.exists()) return out
        val paths = runCatching {
            val (set, id) = name.split(':', limit = 2)
            Regex(" d=\"([^\"]+)\"").findAll(text("https://api.iconify.design/$set/$id.svg")).map { it.groupValues[1] }.toList()
                .also { require(it.isNotEmpty()) }
        }.getOrElse { listOf(requireNotNull(builtIn[name])) }
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { scale(512f / 24, 512f / 24) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        paths.forEach { canvas.drawPath(PathParser.createPathFromPathData(it), paint) }
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return out
    }

    private val offlineTracks = listOf(
        Track("Calm pad", "gen:0.12*(sin(2*PI*220*t)+sin(2*PI*277*t)+sin(2*PI*330*t))"),
        Track("Pulse beat", "gen:0.5*sin(2*PI*60*t)*exp(-8*mod(t,0.5))"),
        Track("Chime", "gen:0.3*sin(2*PI*880*t)*exp(-3*mod(t,1))")
    )

    /** CC0 / public-domain audio from Openverse; offline: built-in loops and earlier downloads. */
    fun searchMusic(c: Context, query: String): List<Track> = runCatching {
        val a = JSONObject(text("https://api.openverse.org/v1/audio/?q=${Uri.encode(query)}&license=cc0,pdm&page_size=20"))
            .getJSONArray("results")
        List(a.length()) { a.getJSONObject(it) }.map { Track(it.optString("title", "Track"), it.getString("url"), it.optString("creator")) }
            .also { require(it.isNotEmpty()) }
    }.getOrElse {
        offlineTracks + dir(c).listFiles { f -> f.name.startsWith("music_") && !f.name.endsWith(".tmp") }.orEmpty()
            .map { Track(it.nameWithoutExtension.removePrefix("music_"), it.absolutePath) }
    }

    fun music(c: Context, t: Track): File {
        if (t.source.startsWith("/")) return File(t.source)
        val safe = t.title.take(30).replace(Regex("[^\\p{L}\\p{N} _-]"), "") + "_" + Integer.toHexString(t.source.hashCode())
        if (!t.source.startsWith("gen:")) return download(t.source, File(dir(c), "music_$safe.mp3"))
        val out = File(dir(c), "music_$safe.m4a")
        if (!out.exists()) {
            val s = FFmpegKit.executeWithArguments(arrayOf("-y", "-f", "lavfi", "-i",
                "aevalsrc='${t.source.removePrefix("gen:")}':s=44100:d=30", "-c:a", "aac", out.absolutePath))
            check(ReturnCode.isSuccess(s.returnCode))
        }
        return out
    }

    /** category -> family names. "System" families work offline; the rest come from Google Fonts. */
    val fonts = mapOf(
        "System" to listOf("sans-serif", "serif", "monospace", "cursive", "casual", "sans-serif-condensed"),
        "Urdu" to listOf("Noto Nastaliq Urdu", "Gulzar", "Amiri", "Noto Naskh Arabic"),
        "Display" to listOf("Bebas Neue", "Anton", "Lobster", "Bangers", "Oswald"),
        "Handwriting" to listOf("Pacifico", "Caveat", "Dancing Script", "Satisfy"),
        "Clean" to listOf("Poppins", "Montserrat", "Roboto", "Lato")
    )

    /** Returns a value for OverlayClip.fontName. */
    fun font(c: Context, family: String): String {
        if (family.isEmpty() || family in fonts.getValue("System")) return family
        val out = File(dir(c), "font_${family.replace(' ', '_')}.ttf")
        if (!out.exists()) {
            // Without a browser User-Agent, Google Fonts serves TrueType.
            val css = text("https://fonts.googleapis.com/css2?family=${family.replace(' ', '+')}")
            download(Regex("url\\((https://[^)]+\\.ttf)\\)").find(css)!!.groupValues[1], out)
        }
        return out.absolutePath
    }

    /** Copies a picked .cube file into app storage after validating it. */
    fun lut(c: Context, uri: Uri): String {
        val out = File(dir(c), "lut_${System.currentTimeMillis()}.cube")
        c.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
        if (ColorLook.loadCube(out.absolutePath) == null) { out.delete(); error("Not a 3D .cube file") }
        return out.absolutePath
    }
}
