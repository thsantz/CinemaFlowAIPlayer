# Technical architecture

## Milestone 0 — foundation
- Compose shell, package identity, Gradle configuration.
- Baseline playback with Media3 and Storage Access Framework.
- Device capability report.

## Milestone 1 — reliable playback
- Media3 ExoPlayer, audio focus, subtitles, tracks, seek and playback speed.
- MediaCodec capability enumeration.
- Surface frame-rate hints and refresh-rate awareness.
- HDR passthrough tests.

## Milestone 2 — HDR pipeline
- Detect transfer function, primaries, bit depth and available HDR metadata.
- Preserve HDR10/HDR10+ passthrough where supported.
- SDR-to-HDR tone mapping as a clearly labelled simulated presentation mode.
- Validate output on actual displays; never fabricate HDR10+ certification metadata.

## Milestone 3 — motion processing
- Prototype frame interpolation separately from the primary decoder.
- Benchmark latency, artifacts, thermals and battery.
- Handle 23.976/24/25/30 fps source cadence.
- Expose 60 fps only when output cadence is actually sustained.

## Milestone 4 — image enhancement
- Optional denoise, sharpening and grain-preserving modules.
- Per-device model selection and thermal budget.

## Device profiles
- Galaxy S23: Snapdragon 8 Gen 2, Adreno 740; high compute budget with adaptive thermal governor.
- Redmi Pad Pro: Snapdragon 7s Gen 2, Adreno 710; conservative sustained-load and memory budget.
- Both: hardware decoder first, graceful fallback when unsupported.
