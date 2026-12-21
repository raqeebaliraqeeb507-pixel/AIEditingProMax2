package com.aiediting.promax2.data.creator

import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind

/**
 * Pre-loaded sample templates so Template Flex works immediately and offline.
 * The creators are fictional; every slot is replaceable, so they contain no media.
 */
object SampleTemplates {

    private class Creator(val id: String, val name: String, val username: String, val followers: Int)

    private val aria = Creator("sample_aria", "Aria Lens", "aria.lens", 248_000)
    private val marco = Creator("sample_marco", "Marco Frame", "marcoframe", 91_500)
    private val nova = Creator("sample_nova", "Nova Reels", "nova.reels", 412_000)
    private val pete = Creator("sample_pete", "Pixel Pete", "pixelpete", 37_800)
    private val lina = Creator("sample_lina", "Lina Vlogs", "lina.vlogs", 152_300)

    private fun sample(
        id: String, title: String, c: Creator, tags: List<String>, uses: Int,
        aspect: AspectRatio, filter: FilterPreset, effect: EffectPreset = EffectPreset.NONE,
        slotMs: Long, slotCount: Int, speed: Float = 1f,
        caption: String? = null,
        adjustments: Adjustments = Adjustments(),
        resolution: ExportResolution = ExportResolution.P1080,
        enhance: Boolean = false,
        previewUrl: String? = null, motion: Int = 0, speedCurve: Boolean = false, bpm: Int = 120
    ): Template {
        val slots = List(slotCount) {
            TemplateSlot(durationMs = slotMs, speed = speed, isImage = false, replaceable = true)
        }
        val beats = List(slotCount) { it * slotMs }.drop(1)
        val overlays = caption?.let {
            listOf(
                OverlayClip(
                    kind = OverlayKind.TEXT, label = it, startMs = 0L,
                    durationMs = minOf(2000L, slotMs * 2), posX = 0.5f, posY = 0.82f
                )
            )
        } ?: emptyList()
        return Template(
            id = id, title = title, creatorId = c.id, creatorName = c.name, creatorUsername = c.username,
            creatorFollowers = c.followers, tags = tags, createdAt = 1_760_000_000_000L,
            aspect = aspect, resolution = resolution, filter = filter, effect = effect,
            adjustments = adjustments, aiEnhance = enhance, aiDenoise = enhance,
            slots = slots, overlays = overlays, beatMarkersMs = beats, uses = uses, isSample = true,
            previewUrl = previewUrl, motion = motion, speedCurve = speedCurve, bpm = bpm
        )
    }

    val all: List<Template> = listOf(
        sample(
            "sample_summer_drop", "Summer Beat Drop", aria, listOf("Trending", "Beat Sync", "Reels"), 128_400,
            AspectRatio.PORTRAIT, FilterPreset.WARM, EffectPreset.SHARPEN, 1200, 7, caption = "SUMMER",
            adjustments = Adjustments(brightness = 0.04f, saturation = 1.15f),
            previewUrl = "https://assets.mixkit.co/videos/1259/1259-360.mp4", motion = 1, bpm = 124
        ),
        sample(
            "sample_slowmo_flex", "Slow-Mo Flex", nova, listOf("Slow-Mo", "Trending"), 91_800,
            AspectRatio.PORTRAIT, FilterPreset.VIVID, slotMs = 2500, slotCount = 3, caption = "SLOW IT DOWN",
            previewUrl = "https://assets.mixkit.co/videos/1261/1261-360.mp4", speedCurve = true, bpm = 90
        ),
        sample(
            "sample_neon_nights", "Neon Nights", aria, listOf("Trending", "Reels", "Beat Sync"), 77_300,
            AspectRatio.PORTRAIT, FilterPreset.COOL, EffectPreset.VIGNETTE, 1000, 6, caption = "NEON",
            adjustments = Adjustments(contrast = 1.2f, saturation = 1.2f),
            previewUrl = "https://assets.mixkit.co/videos/1232/1232-360.mp4", motion = 2, bpm = 128
        ),
        sample(
            "sample_cinematic", "Cinematic Memories", marco, listOf("Cinematic", "Travel"), 54_200,
            AspectRatio.LANDSCAPE, FilterPreset.VINTAGE, EffectPreset.VIGNETTE, 2500, 5, caption = "MEMORIES",
            adjustments = Adjustments(contrast = 1.1f),
            previewUrl = "https://assets.mixkit.co/videos/39878/39878-360.mp4", speedCurve = true, bpm = 80
        ),
        sample(
            "sample_vlog_recap", "Daily Vlog Recap", lina, listOf("Vlog", "Reels"), 40_700,
            AspectRatio.PORTRAIT, FilterPreset.VIVID, slotMs = 1500, slotCount = 8, caption = "MY DAY",
            previewUrl = "https://assets.mixkit.co/videos/39874/39874-360.mp4", motion = 1, bpm = 110
        ),
        sample(
            "sample_travel_diary", "Travel Diary", marco, listOf("Travel", "Vlog"), 31_900,
            AspectRatio.PORTRAIT, FilterPreset.WARM, slotMs = 2000, slotCount = 6, caption = "TRAVEL DIARY",
            previewUrl = "https://assets.mixkit.co/videos/1259/1259-360.mp4", bpm = 100
        ),
        sample(
            "sample_glitch_intro", "Glitch Intro", pete, listOf("AI Effects", "Reels"), 23_100,
            AspectRatio.PORTRAIT, FilterPreset.MONO, EffectPreset.GRAIN, 900, 6, caption = "GLITCH",
            adjustments = Adjustments(contrast = 1.25f),
            previewUrl = "https://assets.mixkit.co/videos/39875/39875-360.mp4", motion = 2, bpm = 140
        ),
        sample(
            "sample_ai_clean", "AI Clean 4K", nova, listOf("AI Effects", "Cinematic"), 15_600,
            AspectRatio.LANDSCAPE, FilterPreset.NONE, EffectPreset.SHARPEN, 3000, 4,
            resolution = ExportResolution.K4, enhance = true,
            previewUrl = "https://assets.mixkit.co/videos/39874/39874-360.mp4", bpm = 90
        )
    )
}
