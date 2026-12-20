# AI Editing Pro Max 2

Open this folder in Android Studio (Ladybug or newer, JDK 17) and let Gradle sync.
If Studio asks, let it generate the Gradle wrapper jar (or run `gradle wrapper`).

## Not yet compiled or run
This code was written without an Android SDK, so it has never been built. Expect a few
compile fixes on first sync, then test on a real device (preview and FFmpeg export).

## Setup notes
- FFmpegKit: original com.arthenica artifacts are retired. `libs.versions.toml` uses the community
  fork `io.github.jamaismagic.ffmpeg:ffmpeg-kit-lts-16kb` (LGPL, no libx264, so export falls
  back to the mpeg4 encoder automatically). Swap the dependency line for the GPL artifact to get x264.
- Me > AI Settings: add API keys for Photo-to-Video (fal.ai queue protocol) and Auto Captions
  (Whisper-compatible endpoint). Those two features need keys; everything else is offline.

## Honest limits
- AI Enhance/Denoise are classic FFmpeg filters (hqdn3d, unsharp, scale), not neural networks.
- Effects (blur, grain, ...) are applied on export; filters and adjustments preview live.
- AI Background Remover is not included.
