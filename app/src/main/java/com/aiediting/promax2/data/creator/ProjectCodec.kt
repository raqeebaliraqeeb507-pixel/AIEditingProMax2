package com.aiediting.promax2.data.creator

import android.content.Context
import com.aiediting.promax2.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * JSON for [Project]. ProjectRepository does not know the new fields, so they are also kept in a
 * sidecar file (filesDir/extras/<id>.json) and merged back on open.
 */
object ProjectCodec {
    private fun file(c: Context, id: String) = File(File(c.filesDir, "extras").apply { mkdirs() }, "$id.json")

    fun saveExtras(c: Context, p: Project) {
        runCatching { file(c, p.id).writeText(extras(p).toString()) }
    }

    fun loadExtras(c: Context, p: Project): Project =
        runCatching { merge(p, JSONObject(file(c, p.id).readText())) }.getOrDefault(p)

    private fun floats(a: List<Float>) = JSONArray().also { j -> a.forEach { j.put(it.toDouble()) } }
    private fun JSONObject.floatList(k: String, fallback: List<Float>) = optJSONArray(k)
        ?.takeIf { it.length() == fallback.size }?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } } ?: fallback
    private fun JSONObject.f(k: String, d: Float = 0f) = optDouble(k, d.toDouble()).toFloat()
    private inline fun <reified E : Enum<E>> JSONObject.e(k: String, d: E) = enumValues<E>().firstOrNull { it.name == optString(k) } ?: d
    private fun <T> JSONObject.list(k: String, f: (JSONObject) -> T): List<T> =
        optJSONArray(k)?.let { a -> List(a.length()) { f(a.getJSONObject(it)) } } ?: emptyList()
    private fun <T> arr(l: List<T>, f: (T) -> JSONObject) = JSONArray().also { a -> l.forEach { a.put(f(it)) } }

    private fun extras(p: Project) = JSONObject()
        .put("hsl", floats(p.adjustments.hsl)).put("curves", floats(p.adjustments.curves)).put("lut", p.adjustments.lutPath)
        .put("duck", p.autoDuck).put("duckLevel", p.duckLevel.toDouble())
        .put("text", JSONObject().also { m ->
            p.overlays.filter { it.kind == OverlayKind.TEXT }.forEach {
                m.put(it.id, JSONObject().put("in", it.animIn.name).put("out", it.animOut.name)
                    .put("loop", it.animLoop.name).put("font", it.fontName))
            }
        })

    private fun merge(p: Project, o: JSONObject) = p.copy(
        adjustments = p.adjustments.copy(
            hsl = o.floatList("hsl", p.adjustments.hsl), curves = o.floatList("curves", p.adjustments.curves),
            lutPath = o.optString("lut")),
        autoDuck = o.optBoolean("duck"), duckLevel = o.f("duckLevel", 0.3f),
        overlays = p.overlays.map { ov ->
            val t = o.optJSONObject("text")?.optJSONObject(ov.id) ?: return@map ov
            ov.copy(animIn = t.e("in", TextAnim.NONE), animOut = t.e("out", TextAnim.NONE),
                animLoop = t.e("loop", TextAnim.NONE), fontName = t.optString("font"))
        })

    private fun keys(l: List<OverlayKeyframe>) = arr(l) {
        JSONObject().put("t", it.timeMs).put("x", it.posX.toDouble()).put("y", it.posY.toDouble())
            .put("s", it.scale.toDouble()).put("r", it.rotationDeg.toDouble()).put("o", it.opacity.toDouble())
    }
    private fun key(o: JSONObject) = OverlayKeyframe(o.getLong("t"), o.f("x"), o.f("y"), o.f("s", 1f), o.f("r"), o.f("o", 1f))
    private fun cut(c: Cutout) = JSONObject().put("on", c.removeBg).put("fe", c.bgFeather.toDouble())
        .put("ol", c.cutoutOutline).put("fill", c.bgFillColor)
    // Matte frames are device-local, so only the settings travel.
    private fun cutOf(o: JSONObject?) = if (o == null) Cutout() else
        Cutout(false, o.f("fe", 0.3f), o.optInt("ol"), o.optString("fill", "transparent"))

    fun encode(p: Project): JSONObject {
        val a = p.adjustments
        return extras(p).put("id", p.id).put("name", p.name).put("createdAt", p.createdAt).put("updatedAt", p.updatedAt)
            .put("aspect", p.aspect.name).put("res", p.resolution.name).put("filter", p.filter.name).put("effect", p.effect.name)
            .put("adj", floats(listOf(a.brightness, a.contrast, a.saturation, a.highlights, a.shadows, a.temperature, a.tint)))
            .put("flags", JSONArray(listOf(p.aiEnhance, p.aiDenoise, p.smoothSlowMo, p.bokeh, p.beatFlash, p.transitions)))
            .put("motion", p.motion).put("beats", JSONArray(p.beatMarkersMs))
            .put("video", arr(p.videoClips) { c ->
                JSONObject().put("id", c.id).put("uri", c.uri).put("name", c.name).put("img", c.isImage)
                    .put("src", c.sourceDurationMs).put("a", c.trimStartMs).put("b", c.trimEndMs).put("speed", c.speed.toDouble())
                    .put("tr", c.transition.name).put("rot", c.rotationDeg).put("mirror", c.mirrorH)
                    .put("vol", c.volume.toDouble()).put("muted", c.muted).put("cut", cut(c.cutout))
                    .put("x", c.posX.toDouble()).put("y", c.posY.toDouble()).put("s", c.scale.toDouble())
                    .put("r", c.angleDeg.toDouble()).put("o", c.opacity.toDouble()).put("keys", keys(c.keyframes)).put("stab", c.stabilize)
            })
            .put("audio", arr(p.audioClips) { c ->
                JSONObject().put("id", c.id).put("uri", c.uri).put("name", c.name).put("start", c.startMs)
                    .put("src", c.sourceDurationMs).put("a", c.trimStartMs).put("b", c.trimEndMs).put("vol", c.volume.toDouble())
                    .put("muted", c.muted).put("fin", c.fadeInMs).put("fout", c.fadeOutMs).put("fx", c.voiceEffect.name)
            })
            .put("overlays", arr(p.overlays) { v ->
                JSONObject().put("id", v.id).put("kind", v.kind.name).put("label", v.label).put("uri", v.uri ?: "")
                    .put("start", v.startMs).put("dur", v.durationMs).put("x", v.posX.toDouble()).put("y", v.posY.toDouble())
                    .put("style", v.style).put("fontId", v.font).put("s", v.scale.toDouble()).put("r", v.rotationDeg.toDouble())
                    .put("o", v.opacity.toDouble()).put("keys", keys(v.keyframes)).put("cut", cut(v.cutout))
                    .put("bg", v.bgColor).put("bgo", v.bgOpacity.toDouble()).put("bgr", v.bgRadius.toDouble())
            })
    }

    fun decode(o: JSONObject, uri: (String) -> String): Project {
        val d = o.floatList("adj", listOf(0f, 1f, 1f, 0f, 0f, 0f, 0f))
        val fl = o.getJSONArray("flags")
        val beats = o.getJSONArray("beats")
        val base = Project(
            id = o.getString("id"), name = o.getString("name"), createdAt = o.getLong("createdAt"), updatedAt = o.getLong("updatedAt"),
            aspect = o.e("aspect", AspectRatio.LANDSCAPE), resolution = o.e("res", ExportResolution.P1080),
            filter = o.e("filter", FilterPreset.NONE), effect = o.e("effect", EffectPreset.NONE),
            adjustments = Adjustments(d[0], d[1], d[2], d[3], d[4], d[5], d[6]),
            aiEnhance = fl.getBoolean(0), aiDenoise = fl.getBoolean(1), smoothSlowMo = fl.getBoolean(2),
            bokeh = fl.getBoolean(3), beatFlash = fl.getBoolean(4), transitions = fl.getBoolean(5),
            motion = o.optInt("motion"), beatMarkersMs = List(beats.length()) { beats.getLong(it) },
            videoClips = o.list("video") { c ->
                VideoClip(c.getString("id"), uri(c.getString("uri")), c.getString("name"), c.getBoolean("img"),
                    c.getLong("src"), c.getLong("a"), c.getLong("b"), c.f("speed", 1f), c.e("tr", ClipTransition.NONE),
                    c.optInt("rot"), c.optBoolean("mirror"), c.f("vol", 1f), c.optBoolean("muted"), cutOf(c.optJSONObject("cut")),
                    c.f("x", 0.5f), c.f("y", 0.5f), c.f("s", 1f), c.f("r"), c.f("o", 1f), c.list("keys", ::key), c.optInt("stab"))
            },
            audioClips = o.list("audio") { c ->
                AudioClip(c.getString("id"), uri(c.getString("uri")), c.getString("name"), c.getLong("start"),
                    c.getLong("src"), c.getLong("a"), c.getLong("b"), c.f("vol", 1f), c.optBoolean("muted"),
                    c.getLong("fin"), c.getLong("fout"), c.e("fx", VoiceEffect.NONE))
            },
            overlays = o.list("overlays") { v ->
                OverlayClip(v.getString("id"), v.e("kind", OverlayKind.TEXT), v.getString("label"),
                    v.optString("uri").ifEmpty { null }?.let(uri), v.getLong("start"), v.getLong("dur"),
                    v.f("x", 0.5f), v.f("y", 0.5f), v.optInt("style"), v.optInt("fontId"), v.f("s", 1f), v.f("r"), v.f("o", 1f),
                    v.list("keys", ::key), cutOf(v.optJSONObject("cut")), v.optInt("bg"), v.f("bgo"), v.f("bgr", 0.3f))
            })
        val m = merge(base, o)
        return m.copy(
            adjustments = m.adjustments.copy(lutPath = m.adjustments.lutPath.let { if (it.isEmpty()) it else uri(it) }),
            overlays = m.overlays.map { it.copy(fontName = if (it.fontName.startsWith("/")) uri(it.fontName) else it.fontName) })
    }
}
