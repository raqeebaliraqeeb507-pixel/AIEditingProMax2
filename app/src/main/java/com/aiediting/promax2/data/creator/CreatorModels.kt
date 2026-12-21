package com.aiediting.promax2.data.creator

import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.SpeedRamp
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.newId
import com.aiediting.promax2.data.toJson
import com.aiediting.promax2.data.toOverlayClip
import com.aiediting.promax2.util.MediaProbe
import org.json.JSONArray
import org.json.JSONObject

/** Tags shown as categories in Template Flex and offered when publishing. */
object TemplateTags {
    val ALL = listOf("Trending", "Reels", "Slow-Mo", "AI Effects", "Beat Sync", "Cinematic", "Travel", "Vlog")
    const val MINE = "Mine"
}

data class CreatorProfile(
    val id: String = newId(),
    val name: String,
    val username: String,
    val bio: String = "",
    val avatarUri: String? = null,
    val followers: Int = 0,
    val isCreator: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * One clip position of the template's main track.
 * Replaceable slots receive the user's media; fixed slots keep the creator's clip ([fixedUri]).
 */
data class TemplateSlot(
    val durationMs: Long,
    val speed: Float,
    val isImage: Boolean,
    val replaceable: Boolean,
    val fixedUri: String? = null,
    val fixedTrimStartMs: Long = 0L,
    val sourceDurationMs: Long = 0L
)

/** The shareable Template Package: timeline structure + look + overlays + beat markers. */
data class Template(
    val id: String = newId(),
    val title: String,
    val creatorId: String,
    val creatorName: String,
    val creatorUsername: String,
    val creatorAvatarUri: String? = null,
    val creatorFollowers: Int = 0,
    val tags: List<String>,
    val createdAt: Long = System.currentTimeMillis(),
    val aspect: AspectRatio,
    val resolution: ExportResolution,
    val filter: FilterPreset,
    val effect: EffectPreset,
    val adjustments: Adjustments,
    val aiEnhance: Boolean,
    val aiDenoise: Boolean,
    val slots: List<TemplateSlot>,
    val overlays: List<OverlayClip>,
    val beatMarkersMs: List<Long>,
    val coverUri: String? = null,
    val uses: Int = 0,
    val isSample: Boolean = false,
    /** Remote MP4 shown (muted, looping) on the Template Flex card. */
    val previewUrl: String? = null,
    /** Optional remote background track. When missing or unreachable a beat track is generated on the device. */
    val audioUrl: String? = null,
    val bpm: Int = 120,
    /** 0 none, 1 zoom punch, 2 shake: applied at every cut. */
    val motion: Int = 0,
    /** Velocity curve (normal -> slow -> slowest -> slow -> normal) on the first video. */
    val speedCurve: Boolean = false
    ) {
    val durationMs: Long get() = slots.sumOf { it.durationMs }
    val replaceableCount: Int get() = slots.count { it.replaceable }
}

/** A media item the user picked for a template (already probed). */
data class PickedMedia(val uri: String, val name: String, val isImage: Boolean, val durationMs: Long)

// ---------------------------------------------------------------------------------------------
//  Project <-> Template
// ---------------------------------------------------------------------------------------------

/** Freezes the current edit into a template. Media overlays are skipped (their files are not portable). */
fun buildTemplate(
    project: Project,
    title: String,
    tags: List<String>,
    replaceable: List<Boolean>,
    creator: CreatorProfile
): Template = Template(
    title = title,
    creatorId = creator.id,
    creatorName = creator.name,
    creatorUsername = creator.username,
    creatorAvatarUri = creator.avatarUri,
    creatorFollowers = creator.followers,
    tags = tags,
    aspect = project.aspect,
    resolution = project.resolution,
    filter = project.filter,
    effect = project.effect,
    adjustments = project.adjustments,
    aiEnhance = project.aiEnhance,
    aiDenoise = project.aiDenoise,
    slots = project.videoClips.mapIndexed { i, c ->
        val open = replaceable.getOrElse(i) { true }
        TemplateSlot(
            durationMs = c.durationMs,
            speed = c.speed,
            isImage = c.isImage,
            replaceable = open,
            fixedUri = if (open) null else c.uri,
            fixedTrimStartMs = c.trimStartMs,
            sourceDurationMs = c.sourceDurationMs
        )
    },
    overlays = project.overlays.filter { it.kind != OverlayKind.MEDIA },
    beatMarkersMs = project.beatMarkersMs,
    coverUri = project.videoClips.firstOrNull()?.uri
)

/** Maps the user's media into the template's slots and returns a ready-to-edit project. */
fun Template.instantiate(media: List<PickedMedia>): Project {
    var next = 0
    val built = slots.map { s -> if (s.replaceable) fit(s, media[next++]) else fixedClip(s) }
    val clips = if (speedCurve) SpeedRamp.applyToFirstVideo(built) else built
    return Project(
        name = title,
        aspect = aspect,
        resolution = resolution,
        videoClips = clips,
        overlays = overlays.map { it.copy(id = newId()) },
        filter = filter,
        effect = effect,
        adjustments = adjustments,
        aiEnhance = aiEnhance,
        aiDenoise = aiDenoise,
        beatMarkersMs = beatMarkersMs,
        smoothSlowMo = speedCurve,
        motion = motion
    )
}

private fun fixedClip(s: TemplateSlot): VideoClip = VideoClip(
    uri = s.fixedUri ?: "",
    name = "Template clip",
    isImage = s.isImage,
    sourceDurationMs = s.sourceDurationMs,
    trimStartMs = s.fixedTrimStartMs,
    trimEndMs = s.fixedTrimStartMs + if (s.isImage) s.durationMs else (s.durationMs * s.speed).toLong(),
    speed = if (s.isImage) 1f else s.speed
)

/** Photos are held for the slot length. Videos are trimmed to fit, or sped/slowed if too short. */
private fun fit(s: TemplateSlot, m: PickedMedia): VideoClip {
    if (m.isImage) {
        return VideoClip(
            uri = m.uri, name = m.name, isImage = true,
            sourceDurationMs = MediaProbe.MAX_IMAGE_DURATION_MS,
            trimStartMs = 0L, trimEndMs = s.durationMs.coerceAtMost(MediaProbe.MAX_IMAGE_DURATION_MS)
        )
    }
    val wantedSpan = (s.durationMs * (if (s.isImage) 1f else s.speed)).toLong()
    return if (m.durationMs >= wantedSpan) {
        VideoClip(
            uri = m.uri, name = m.name, isImage = false, sourceDurationMs = m.durationMs,
            trimStartMs = 0L, trimEndMs = wantedSpan, speed = if (s.isImage) 1f else s.speed
        )
    } else {
        val speed = (m.durationMs.toFloat() / s.durationMs).coerceIn(0.25f, 4f)
        VideoClip(
            uri = m.uri, name = m.name, isImage = false, sourceDurationMs = m.durationMs,
            trimStartMs = 0L, trimEndMs = m.durationMs, speed = speed
        )
    }
}

// ---------------------------------------------------------------------------------------------
//  JSON
// ---------------------------------------------------------------------------------------------

private inline fun <reified E : Enum<E>> JSONObject.enumOr(key: String, default: E): E =
    runCatching { enumValueOf<E>(getString(key)) }.getOrDefault(default)

private fun JSONObject.strOrNull(key: String): String? = if (isNull(key) || !has(key)) null else getString(key)

fun CreatorProfile.toJson(): JSONObject = JSONObject()
    .put("id", id).put("name", name).put("username", username).put("bio", bio)
    .put("avatarUri", avatarUri ?: JSONObject.NULL)
    .put("followers", followers).put("isCreator", isCreator).put("createdAt", createdAt)

fun JSONObject.toProfile() = CreatorProfile(
    id = getString("id"), name = getString("name"), username = getString("username"),
    bio = optString("bio"), avatarUri = strOrNull("avatarUri"),
    followers = optInt("followers"), isCreator = optBoolean("isCreator"),
    createdAt = optLong("createdAt", System.currentTimeMillis())
)

private fun TemplateSlot.toJson(): JSONObject = JSONObject()
    .put("durationMs", durationMs).put("speed", speed.toDouble()).put("isImage", isImage)
    .put("replaceable", replaceable).put("fixedUri", fixedUri ?: JSONObject.NULL)
    .put("fixedTrimStartMs", fixedTrimStartMs).put("sourceDurationMs", sourceDurationMs)

private fun JSONObject.toSlot() = TemplateSlot(
    durationMs = getLong("durationMs"), speed = optDouble("speed", 1.0).toFloat(),
    isImage = optBoolean("isImage"), replaceable = optBoolean("replaceable", true),
    fixedUri = strOrNull("fixedUri"), fixedTrimStartMs = optLong("fixedTrimStartMs"),
    sourceDurationMs = optLong("sourceDurationMs")
)

fun Template.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title)
    .put("creatorId", creatorId).put("creatorName", creatorName).put("creatorUsername", creatorUsername)
    .put("creatorAvatarUri", creatorAvatarUri ?: JSONObject.NULL).put("creatorFollowers", creatorFollowers)
    .put("tags", JSONArray(tags)).put("createdAt", createdAt)
    .put("aspect", aspect.name).put("resolution", resolution.name)
    .put("filter", filter.name).put("effect", effect.name)
    .put("brightness", adjustments.brightness.toDouble())
    .put("contrast", adjustments.contrast.toDouble())
    .put("saturation", adjustments.saturation.toDouble())
    .put("aiEnhance", aiEnhance).put("aiDenoise", aiDenoise)
    .put("slots", JSONArray().also { a -> slots.forEach { a.put(it.toJson()) } })
    .put("overlays", JSONArray().also { a -> overlays.forEach { a.put(it.toJson()) } })
    .put("beats", JSONArray(beatMarkersMs))
    .put("coverUri", coverUri ?: JSONObject.NULL).put("uses", uses).put("isSample", isSample)
    .put("previewUrl", previewUrl ?: JSONObject.NULL).put("audioUrl", audioUrl ?: JSONObject.NULL)
    .put("bpm", bpm).put("motion", motion).put("speedCurve", speedCurve)

fun JSONObject.toTemplate(): Template {
    val tagsArr = optJSONArray("tags") ?: JSONArray()
    val slotsArr = optJSONArray("slots") ?: JSONArray()
    val overlaysArr = optJSONArray("overlays") ?: JSONArray()
    val beatsArr = optJSONArray("beats") ?: JSONArray()
    return Template(
        id = getString("id"), title = getString("title"),
        creatorId = getString("creatorId"), creatorName = getString("creatorName"),
        creatorUsername = getString("creatorUsername"), creatorAvatarUri = strOrNull("creatorAvatarUri"),
        creatorFollowers = optInt("creatorFollowers"),
        tags = (0 until tagsArr.length()).map { tagsArr.getString(it) },
        createdAt = optLong("createdAt"),
        aspect = enumOr("aspect", AspectRatio.PORTRAIT), resolution = enumOr("resolution", ExportResolution.P1080),
        filter = enumOr("filter", FilterPreset.NONE), effect = enumOr("effect", EffectPreset.NONE),
        adjustments = Adjustments(
            optDouble("brightness", 0.0).toFloat(), optDouble("contrast", 1.0).toFloat(),
            optDouble("saturation", 1.0).toFloat()
        ),
        aiEnhance = optBoolean("aiEnhance"), aiDenoise = optBoolean("aiDenoise"),
        slots = (0 until slotsArr.length()).map { slotsArr.getJSONObject(it).toSlot() },
        overlays = (0 until overlaysArr.length()).map { overlaysArr.getJSONObject(it).toOverlayClip() },
        beatMarkersMs = (0 until beatsArr.length()).map { beatsArr.getLong(it) },
        coverUri = strOrNull("coverUri"), uses = optInt("uses"), isSample = optBoolean("isSample"),
        previewUrl = strOrNull("previewUrl"), audioUrl = strOrNull("audioUrl"),
        bpm = optInt("bpm", 120), motion = optInt("motion", 0), speedCurve = optBoolean("speedCurve")
    )
}
