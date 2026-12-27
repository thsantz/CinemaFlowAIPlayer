# CinemaFlow AI Player

Android player focused on high-fidelity playback and adaptive real-time enhancement.

## Targets
- Samsung Galaxy S23 — Snapdragon 8 Gen 2 / Adreno 740
- Redmi Pad Pro — Snapdragon 7s Gen 2 / Adreno 710
- Quality-first profile with per-device thermal and memory budgets

## Architecture
- Playback: Media3 / MediaCodec, A/V synchronization, frame-rate negotiation
- Device: codec, HDR display, GPU, refresh-rate and thermal capability detection
- Motion: frame interpolation research module; disabled until a validated real-time pipeline exists
- HDR: HDR10/HDR10+ passthrough detection, SDR tone mapping and HDR output capability checks
- Image: optional denoise, sharpening and grain-preserving enhancement
- AI: model registry, hardware delegates and runtime budget controller
- Library: Storage Access Framework, metadata and playback history
- UI: Jetpack Compose

## Engineering guarantees
1. Never label SDR-to-HDR tone mapping as native HDR10+.
2. Preserve original HDR10/HDR10+ metadata and use passthrough when the decoder/display path supports it.
3. Frame interpolation is an enhancement, not a guaranteed 60 fps conversion.
4. Do not promise 60 fps when source cadence, decoder, display refresh rate or processing budget cannot sustain it.
5. Prefer hardware decoding and GPU processing; fall back gracefully when unsupported.

## Current status
Initial Android/Compose scaffold. Not yet a finished player; no APK build or physical-device validation has been completed.

## Build
Open in Android Studio with JDK 17 and allow Gradle sync. Generate a Gradle wrapper with Android Studio or `gradle wrapper`.
