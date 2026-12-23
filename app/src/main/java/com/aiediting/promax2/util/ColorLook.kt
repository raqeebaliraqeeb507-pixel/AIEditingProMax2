package com.aiediting.promax2.util
import android.graphics.ColorMatrix
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.FilterPreset
import java.io.File
import java.util.Locale
/**
* One definition of the "look" (filter + adjustments + effect) expressed twice:
* as an Android [ColorMatrix] for the live preview, and as FFmpeg filter strings for export.
* The two are close approximations of each other, not pixel-identical.
*/
object ColorLook {
val AUTO_FILTER = FilterPreset.WARM
const val AUTO_CONTRAST = 1.08f
private fun f(v: Float): String = String.format(Locale.US, "%.3f", v)
/** Live-preview matrix. Returns null when nothing needs to be applied. */
fun previewMatrix(
filter: FilterPreset, adj: Adjustments, enhance: Boolean = false, denoise: Boolean = false
): ColorMatrix? {
if (filter == FilterPreset.NONE && adj.isNeutral && !enhance && !denoise) return null
val m = ColorMatrix()
when (filter) {
FilterPreset.NONE -> Unit
FilterPreset.VIVID -> {
m.postConcat(ColorMatrix().apply { setSaturation(1.35f) })
m.postConcat(contrastBrightness(1.1f, 0f))
}
FilterPreset.WARM -> m.postConcat(ColorMatrix().apply { setScale(1.08f, 1f, 0.9f, 1f) })
FilterPreset.COOL -> m.postConcat(ColorMatrix().apply { setScale(0.92f, 1f, 1.1f, 1f) })
FilterPreset.MONO -> m.postConcat(ColorMatrix().apply { setSaturation(0f) })
FilterPreset.VINTAGE -> m.postConcat(
ColorMatrix(
floatArrayOf(
0.393f, 0.769f, 0.189f, 0f, 0f,
0.349f, 0.686f, 0.168f, 0f, 0f,
0.272f, 0.534f, 0.131f, 0f, 0f,
0f, 0f, 0f, 1f, 0f
)
)
)
}
if (!adj.isNeutral) {
m.postConcat(ColorMatrix().apply { setSaturation(adj.saturation) })
m.postConcat(contrastBrightness(adj.contrast, adj.brightness))
val (r, g, b) = adj.tone()
m.postConcat(ColorMatrix(floatArrayOf(
    r.first, 0f, 0f, 0f, r.second,
    0f, g.first, 0f, 0f, g.second,
    0f, 0f, b.first, 0f, b.second,
    0f, 0f, 0f, 1f, 0f
)))
}
if (enhance) {
// AI Enhance: richer colour, punchier contrast, lifted shadows (+ sharpen shader in the preview).
m.postConcat(ColorMatrix().apply { setSaturation(1.15f) })
m.postConcat(contrastBrightness(1.18f, 0.04f))
}
if (denoise && !enhance) m.postConcat(contrastBrightness(1.03f, 0.01f))
if (adj.hasGrade) m.postConcat(approx(adj))
return m
}
/** HSL band centres in degrees: red, orange, yellow, green, cyan, blue, purple, magenta. */
private val HUES = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 280f, 320f, 360f)
private fun hslShift(hsl: List<Float>, r: Float, g: Float, b: Float): FloatArray {
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    if (d < 1e-5f) return floatArrayOf(r, g, b)
    var l = (max + min) / 2f
    var s = d / (1f - kotlin.math.abs(2f * l - 1f))
    var h = 60f * when (max) { r -> ((g - b) / d + 6f) % 6f; g -> (b - r) / d + 2f; else -> (r - g) / d + 4f }
    val i = (0 until 8).last { h >= HUES[it] }
    val u = (h - HUES[i]) / (HUES[i + 1] - HUES[i])
    fun mix(k: Int) = hsl[i * 3 + k] * (1 - u) + hsl[(i + 1) % 8 * 3 + k] * u
    val sat = s
    h = (h + mix(0) * 45f + 360f) % 360f
    s = (s * (1f + mix(1))).coerceIn(0f, 1f)
    l = (l + mix(2) * 0.25f * sat.coerceAtMost(1f)).coerceIn(0f, 1f)
    val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
    fun ch(n: Float): Float { val k = (n + h / 30f) % 12f; return l - c / 2f * maxOf(-1f, minOf(k - 3f, 9f - k, 1f)) }
    return floatArrayOf(ch(0f), ch(8f), ch(4f))
}
/** Natural cubic spline through 5 evenly spaced points, like FFmpeg's curves filter. */
private fun spline(y: List<Float>, x: Float): Float {
    val d = FloatArray(3) { 6f * (y[it] - 2 * y[it + 1] + y[it + 2]) * 16f }
    val m1 = (15 * d[0] - 4 * d[1] + d[2]) / 56f
    val m3 = (15 * d[2] - 4 * d[1] + d[0]) / 56f
    val m = floatArrayOf(0f, m1, d[0] - 4 * m1, m3, 0f)
    val i = (x * 4).toInt().coerceIn(0, 3)
    val b = x * 4 - i; val a = 1 - b
    return (a * y[i] + b * y[i + 1] + ((a * a * a - a) * m[i] + (b * b * b - b) * m[i + 1]) / 96f).coerceIn(0f, 1f)
}
class Cube(val size: Int, val data: FloatArray) {
    fun sample(r: Float, g: Float, b: Float): FloatArray {
        val n = size - 1
        val p = floatArrayOf(r * n, g * n, b * n)
        val i = IntArray(3) { p[it].toInt().coerceIn(0, n - 1) }
        val out = FloatArray(3)
        for (corner in 0 until 8) {
            var w = 1f; var at = 0; var mul = 1
            for (k in 0..2) {
                val bit = corner shr k and 1
                val f = p[k] - i[k]
                w *= if (bit == 1) f else 1 - f
                at += (i[k] + bit) * mul; mul *= size
            }
            for (k in 0..2) out[k] += w * data[at * 3 + k]
        }
        return out
    }
}
private val cubes = HashMap<String, Cube?>()
/** Parses a 3D .cube file (default 0..1 domain). Null if unreadable or unsupported. */
@Synchronized
fun loadCube(path: String): Cube? = cubes.getOrPut(path) {
    runCatching {
        var size = 0
        val values = ArrayList<Float>()
        File(path).forEachLine { raw ->
            val t = raw.trim().split(Regex("\\s+"))
            when {
                t[0] == "LUT_3D_SIZE" -> size = t[1].toInt()
                t.size == 3 && t[0].toFloatOrNull() != null -> t.forEach { values.add(it.toFloat()) }
            }
        }
        require(size in 2..65 && values.size == size * size * size * 3)
        Cube(size, values.toFloatArray())
    }.getOrNull()
}
/** Exact HSL -> curves -> LUT for one colour (components 0..1). */
fun grade(adj: Adjustments, r: Float, g: Float, b: Float): FloatArray {
    val c = if (adj.hasHsl) hslShift(adj.hsl, r, g, b) else floatArrayOf(r, g, b)
    if (adj.hasCurves) for (k in 0..2) {
        val own = spline(adj.curves.subList((k + 1) * 5, (k + 2) * 5), c[k].coerceIn(0f, 1f))
        c[k] = spline(adj.curves.subList(0, 5), own)
    }
    val cube = adj.lutPath.takeIf { it.isNotEmpty() }?.let { loadCube(it) } ?: return c
    return cube.sample(c[0].coerceIn(0f, 1f), c[1].coerceIn(0f, 1f), c[2].coerceIn(0f, 1f))
}
private var lastApprox: Pair<Adjustments, FloatArray>? = null
/** Live canvas only takes a matrix: least-squares affine fit of [grade] over a 5x5x5 grid. */
private fun approx(adj: Adjustments): ColorMatrix {
    lastApprox?.takeIf { it.first == adj }?.let { return ColorMatrix(it.second) }
    val sums = Array(3) { FloatArray(4) }
    val grid = FloatArray(5) { it / 4f }
    for (r in grid) for (g in grid) for (b in grid) {
        val out = grade(adj, r, g, b)
        for (k in 0..2) {
            sums[k][3] += out[k]
            sums[k][0] += (r - 0.5f) * out[k]; sums[k][1] += (g - 0.5f) * out[k]; sums[k][2] += (b - 0.5f) * out[k]
        }
    }
    val m = FloatArray(20)
    for (k in 0..2) {
        val s = sums[k]
        for (j in 0..2) m[k * 5 + j] = s[j] / 15.625f   // 125 samples x variance 0.125
        m[k * 5 + 4] = (s[3] / 125f - 0.5f * (m[k * 5] + m[k * 5 + 1] + m[k * 5 + 2])) * 255f
    }
    m[18] = 1f
    lastApprox = adj to m
    return ColorMatrix(m)
}
private fun gradeFilters(adj: Adjustments, work: File?): List<String> {
    val out = mutableListOf<String>()
    if (adj.hasHsl && work != null) {
        val n = 33
        val file = File(work, "hsl.cube")
        file.bufferedWriter().use { w ->
            w.write("LUT_3D_SIZE $n\n")
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
                val c = hslShift(adj.hsl, r / (n - 1f), g / (n - 1f), b / (n - 1f))
                w.write("${f(c[0])} ${f(c[1])} ${f(c[2])}\n")
            }
        }
        out += "lut3d=file='${file.absolutePath}'"
    }
    if (adj.hasCurves) {
        fun pts(ch: Int) = (0..4).joinToString(" ") { "${f(it / 4f)}/${f(adj.curves[ch * 5 + it])}" }
        out += "curves=master='${pts(0)}':r='${pts(1)}':g='${pts(2)}':b='${pts(3)}'"
    }
    if (adj.lutPath.isNotEmpty() && loadCube(adj.lutPath) != null) out += "lut3d=file='${adj.lutPath}'"
    return out
}
private fun contrastBrightness(contrast: Float, brightness: Float): ColorMatrix {
val t = 128f * (1f - contrast) + brightness * 255f
return ColorMatrix(
floatArrayOf(
contrast, 0f, 0f, 0f, t,
0f, contrast, 0f, 0f, t,
0f, 0f, contrast, 0f, t,
0f, 0f, 0f, 1f, 0f
)
)
}
/** FFmpeg video filters (in order) for the look, effect and AI options. */
fun ffmpegFilters(
filter: FilterPreset,
adj: Adjustments,
effect: EffectPreset,
denoise: Boolean,
enhance: Boolean,
work: File? = null
): List<String> {
val out = mutableListOf<String>()
if (denoise || enhance) out += "hqdn3d=3:3:6:6"
when (filter) {
FilterPreset.NONE -> Unit
FilterPreset.VIVID -> out += "eq=saturation=1.35:contrast=1.1"
FilterPreset.WARM -> out += "colorchannelmixer=rr=1.08:gg=1:bb=0.9"
FilterPreset.COOL -> out += "colorchannelmixer=rr=0.92:gg=1:bb=1.1"
FilterPreset.MONO -> out += "hue=s=0"
FilterPreset.VINTAGE -> out +=
"colorchannelmixer=rr=.393:rg=.769:rb=.189:gr=.349:gg=.686:gb=.168:br=.272:bg=.534:bb=.131"
}
if (!adj.isNeutral) {
out += "eq=brightness=${f(adj.brightness)}:contrast=${f(adj.contrast)}:saturation=${f(adj.saturation)}"
}
if (!adj.isToneNeutral) {
    val (r, g, b) = adj.tone().map { "'clip(val*${f(it.first)}+(${f(it.second)}),0,255)'" }
    out += "lutrgb=r=$r:g=$g:b=$b"
}
out += gradeFilters(adj, work)
when (effect) {
EffectPreset.NONE -> Unit
EffectPreset.BLUR -> out += "gblur=sigma=6"
EffectPreset.SHARPEN -> out += "unsharp=5:5:0.6:5:5:0.0"
EffectPreset.VIGNETTE -> out += "vignette=PI/4"
EffectPreset.GRAIN -> out += "noise=alls=14:allf=t"
}
if (enhance) {
out += "eq=contrast=1.18:brightness=0.04:saturation=1.15"
out += "unsharp=5:5:1.2:5:5:0.0"
}
return out
}
}


