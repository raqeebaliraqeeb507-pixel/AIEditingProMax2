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
    .put("transition", transition.name).put("rotationDeg", rotationDeg).put("mirrorH", mirrorH).put("volume", volume.toDouble()).put("muted", muted)
    .put("cutout", cutout.toJson())
    .put("stabilize", stabilize)
    .put("positionX", posX.toDouble()).put("positionY", posY.toDouble())
    .put("scale", scale.toDouble()).put("rotation", angleDeg.toDouble()).put("opacity", opacity.toDouble())
    .put("keyframes", keyframes.toJson())

fun JSONObject.toVideoClip() = VideoClip(
    id = getString("id"), uri = getString("uri"), name = getString("name"),
    isImage = getBoolean("isImage"), sourceDurationMs = getLong("sourceDurationMs"),
    trimStartMs = getLong("trimStartMs"), trimEndMs = getLong("trimEndMs"),
    speed = optDouble("speed", 1.0).toFloat(),
    transition = enumOr("transition", ClipTransition.NONE),
    rotationDeg = optInt("rotationDeg", 0), mirrorH = optBoolean("mirrorH", false),
    volume = optDouble("volume", 1.0).toFloat(), muted = optBoolean("muted", false),
    cutout = optJSONObject("cutout").toCutout(), stabilize = optInt("stabilize", 0),
    posX = optDouble("positionX", 0.5).toFloat(), posY = optDouble("positionY", 0.5).toFloat(),
    scale = optDouble("scale", 1.0).toFloat(), angleDeg = optDouble("rotation", 0.0).toFloat(),
    opacity = optDouble("opacity", 1.0).toFloat(), keyframes = optJSONArray("keyframes").toKeyframes()
)

private fun List<OverlayKeyframe>.toJson() = JSONArray().also { a -> forEach { k ->
    a.put(JSONObject().put("timeMs", k.timeMs)
        .put("positionX", k.posX.toDouble()).put("positionY", k.posY.toDouble())
        .put("scale", k.scale.toDouble()).put("rotation", k.rotationDeg.toDouble())
        .put("opacity", k.opacity.toDouble()))
} }

/** Also reads the older posX / posY / rotationDeg keys. */
private fun JSONArray?.toKeyframes(): List<OverlayKeyframe> = mapObjects { k ->
    OverlayKeyframe(
        k.getLong("timeMs"),
        k.optDouble("positionX", k.optDouble("posX", 0.5)).toFloat(),
        k.optDouble("positionY", k.optDouble("posY", 0.5)).toFloat(),
        k.optDouble("scale", 1.0).toFloat(),
        k.optDouble("rotation", k.optDouble("rotationDeg", 0.0)).toFloat(),
        k.optDouble("opacity", 1.0).toFloat()
    )
}

fun AudioClip.toJson(): JSONObject = JSONObject()
    .put("id", id).put("uri", uri).put("name", name).put("startMs", startMs)
    .put("sourceDurationMs", sourceDurationMs)
    .put("trimStartMs", trimStartMs).put("trimEndMs", trimEndMs)
    .put("volume", volume.toDouble()).put("muted", muted)
    .put("fadeInMs", fadeInMs).put("fadeOutMs", fadeOutMs).put("voiceEffect", voiceEffect.name)

fun JSONObject.toAudioClip() = AudioClip(
    id = getString("id"), uri = getString("uri"), name = getString("name"),
    startMs = getLong("startMs"), sourceDurationMs = getLong("sourceDurationMs"),
    trimStartMs = getLong("trimStartMs"), trimEndMs = getLong("trimEndMs"),
    volume = optDouble("volume", 1.0).toFloat(), muted = optBoolean("muted", false),
    fadeInMs = optLong("fadeInMs", 0L), fadeOutMs = optLong("fadeOutMs", 0L),
    voiceEffect = enumOr("voiceEffect", VoiceEffect.NONE)
)

fun OverlayClip.toJson(): JSONObject = JSONObject()
    .put("id", id).put("kind", kind.name).put("label", label)
    .put("uri", uri ?: JSONObject.NULL)
    .put("startMs", startMs).put("durationMs", durationMs)
    .put("posX", posX.toDouble()).put("posY", posY.toDouble())
    .put("bgColor", bgColor).put("bgOpacity", bgOpacity.toDouble()).put("bgRadius", bgRadius.toDouble())
    .put("style", style).put("font", font).put("cutout", cutout.toJson())
    .put("scale", scale.toDouble()).put("rotationDeg", rotationDeg.toDouble())
    .put("opacity", opacity.toDouble())
    .put("keyframes", keyframes.toJson())

fun JSONObject.toOverlayClip() = OverlayClip(
    id = getString("id"), kind = enumOr("kind", OverlayKind.TEXT), label = getString("label"),
    uri = if (isNull("uri")) null else getString("uri"),
    startMs = getLong("startMs"), durationMs = getLong("durationMs"),
    posX = optDouble("posX", 0.5).toFloat(), posY = optDouble("posY", 0.5).toFloat(),
    bgColor = optInt("bgColor", 0xFF000000.toInt()),
    bgOpacity = optDouble("bgOpacity", 0.0).toFloat(), bgRadius = optDouble("bgRadius", 0.3).toFloat(),
    style = optInt("style", 0), font = optInt("font", 0), cutout = optJSONObject("cutout").toCutout(),
    scale = optDouble("scale", 1.0).toFloat(), rotationDeg = optDouble("rotationDeg", 0.0).toFloat(),
    opacity = optDouble("opacity", 1.0).toFloat(),
    keyframes = optJSONArray("keyframes").toKeyframes()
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
    .put("highlights", adjustments.highlights.toDouble()).put("shadows", adjustments.shadows.toDouble())
    .put("temperature", adjustments.temperature.toDouble()).put("tint", adjustments.tint.toDouble())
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
        saturation = optDouble("saturation", 1.0).toFloat(),
        highlights = optDouble("highlights", 0.0).toFloat(), shadows = optDouble("shadows", 0.0).toFloat(),
        temperature = optDouble("temperature", 0.0).toFloat(), tint = optDouble("tint", 0.0).toFloat()
    ),
    aiEnhance = optBoolean("aiEnhance", false),
    aiDenoise = optBoolean("aiDenoise", false),
    beatMarkersMs = optJSONArray("beats")?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: emptyList(),
    smoothSlowMo = optBoolean("smoothSlowMo", false), bokeh = optBoolean("bokeh", false),
    beatFlash = optBoolean("beatFlash", false), transitions = optBoolean("transitions", false),
    motion = optInt("motion", 0)
    )

private fun Cutout.toJson() = JSONObject()
    .put("removeBg", removeBg).put("bgFeather", bgFeather.toDouble()).put("cutoutOutline", cutoutOutline)
    .put("bgFillColor", bgFillColor).put("dir", dir).put("startMs", startMs).put("endMs", endMs)

private fun JSONObject?.toCutout() = if (this == null) Cutout() else Cutout(
    optBoolean("removeBg"), optDouble("bgFeather", 0.3).toFloat(), optInt("cutoutOutline"),
    optString("bgFillColor", "transparent"), optString("dir"), optLong("startMs"), optLong("endMs")
)
