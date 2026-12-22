package com.aiediting.promax2.data

import org.json.JSONArray
import org.json.JSONObject

private inline fun <reified E : Enum<E>> JSONObject.enumOr(key: String, default: E): E =
    runCatching { enumValueOf<E>(getString(key)) }.getOrDefault(default)

fun VideoClip.toJson(): JSONObject = JSONObject()
    .put("id", id).put("uri", uri).put("name", name).put("isImage", isImage)
    .put("sourceDurationMs", sourceDurationMs)
    .put("trimStartMs", trimStartMs).put("trimEndMs", trimEndMs)
    .put("speed", speed.toDouble())
    .put("transition", transition.name).put("rotationDeg", rotationDeg).put("mirrorH", mirrorH)

fun JSONObject.toVideoClip() = VideoClip(
    id = getString("id"), uri = getString("uri"), name = getString("name"),
    isImage = getBoolean("isImage"), sourceDurationMs = getLong("sourceDurationMs"),
    trimStartMs = getLong("trimStartMs"), trimEndMs = getLong("trimEndMs"),
    speed = optDouble("speed", 1.0).toFloat(),
    transition = enumOr("transition", ClipTransition.NONE),
    rotationDeg = optInt("rotationDeg", 0), mirrorH = optBoolean("mirrorH", false)
)

fun AudioClip.toJson(): JSONObject = JSONObject()
    .put("id", id).put("uri", uri).put("name", name).put("startMs", startMs)
    .put("sourceDurationMs", sourceDurationMs)
    .put("trimStartMs", trimStartMs).put("trimEndMs", trimEndMs)

fun JSONObject.toAudioClip() = AudioClip(
    id = getString("id"), uri = getString("uri"), name = getString("name"),
    startMs = getLong("startMs"), sourceDurationMs = getLong("sourceDurationMs"),
    trimStartMs = getLong("trimStartMs"), trimEndMs = getLong("trimEndMs")
)

fun OverlayClip.toJson(): JSONObject = JSONObject()
    .put("id", id).put("kind", kind.name).put("label", label)
    .put("uri", uri ?: JSONObject.NULL)
    .put("startMs", startMs).put("durationMs", durationMs)
    .put("posX", posX.toDouble()).put("posY", posY.toDouble())
    .put("style", style).put("font", font)

fun JSONObject.toOverlayClip() = OverlayClip(
    id = getString("id"), kind = enumOr("kind", OverlayKind.TEXT), label = getString("label"),
    uri = if (isNull("uri")) null else getString("uri"),
    startMs = getLong("startMs"), durationMs = getLong("durationMs"),
    posX = optDouble("posX", 0.5).toFloat(), posY = optDouble("posY", 0.5).toFloat(),
    style = optInt("style", 0), font = optInt("font", 0)
    )

fun Project.toJson(): JSONObject = JSONObject()
    .put("id", id).put("name", name)
    .put("createdAt", createdAt).put("updatedAt", updatedAt)
    .put("aspect", aspect.name).put("resolution", resolution.name)
    .put("videoClips", JSONArray().also { a -> videoClips.forEach { a.put(it.toJson()) } })
    .put("audioClips", JSONArray().also { a -> audioClips.forEach { a.put(it.toJson()) } })
    .put("overlays", JSONArray().also { a -> overlays.forEach { a.put(it.toJson()) } })
    .put("filter", filter.name).put("effect", effect.name)
    .put("brightness", adjustments.brightness.toDouble())
    .put("contrast", adjustments.contrast.toDouble())
    .put("saturation", adjustments.saturation.toDouble())
    .put("aiEnhance", aiEnhance).put("aiDenoise", aiDenoise)
    .put("beats", JSONArray(beatMarkersMs))
    .put("smoothSlowMo", smoothSlowMo).put("bokeh", bokeh)
    .put("beatFlash", beatFlash).put("transitions", transitions).put("motion", motion)

private fun <T> JSONArray?.mapObjects(block: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    return (0 until length()).map { block(getJSONObject(it)) }
}

fun JSONObject.toProject() = Project(
    id = getString("id"),
    name = getString("name"),
    createdAt = getLong("createdAt"),
    updatedAt = getLong("updatedAt"),
    aspect = enumOr("aspect", AspectRatio.LANDSCAPE),
    resolution = enumOr("resolution", ExportResolution.P1080),
    videoClips = optJSONArray("videoClips").mapObjects { it.toVideoClip() },
    audioClips = optJSONArray("audioClips").mapObjects { it.toAudioClip() },
    overlays = optJSONArray("overlays").mapObjects { it.toOverlayClip() },
    filter = enumOr("filter", FilterPreset.NONE),
    effect = enumOr("effect", EffectPreset.NONE),
    adjustments = Adjustments(
        brightness = optDouble("brightness", 0.0).toFloat(),
        contrast = optDouble("contrast", 1.0).toFloat(),
        saturation = optDouble("saturation", 1.0).toFloat()
    ),
    aiEnhance = optBoolean("aiEnhance", false),
    aiDenoise = optBoolean("aiDenoise", false),
    beatMarkersMs = optJSONArray("beats")?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: emptyList(),
    smoothSlowMo = optBoolean("smoothSlowMo", false), bokeh = optBoolean("bokeh", false),
    beatFlash = optBoolean("beatFlash", false), transitions = optBoolean("transitions", false),
    motion = optInt("motion", 0)
    )
