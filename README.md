# CinemaFlow AI Player

Android video player project focused on cinematic playback and device-aware media processing.

## Current status — 0.4.0

- [x] Jetpack Compose dark interface
- [x] Android Storage Access Framework video picker with persistent read permission
- [x] Media3 1.11.0 / ExoPlayer playback pipeline
- [x] Native PlayerView controls and fit-to-screen presentation
- [x] Playback state, decoder error feedback, and stream diagnostics
- [x] Device capability report: display refresh rate, advertised HDR formats, HEVC and AV1 decoder availability
- [x] HDR source signal detection (PQ/ST 2084 and HLG), shown separately from display capability
- [x] Experimental real-time GPU frame interpolation through SmoothMotion (OpenGL ES 3.2)
- [x] Interpolation switch and live engine status; configured ON by default when the GPU is supported
- [ ] Per-track audio/subtitle selection UI
- [ ] HDR10/HDR10+ passthrough validation on physical devices
- [ ] SDR tone-mapping controls (must be labeled as presentation processing, not native HDR10+)
- [ ] AI image enhancement pipeline and thermal-aware quality profiles

## Frame interpolation

The current build integrates [smoothmotion-android](https://github.com/Ivorisnoob/smoothmotion-android) with Media3. It estimates motion on the GPU and renders intermediate frames; it is not simple frame duplication or blending.

- Requires OpenGL ES 3.2 and a compatible driver.
- Uses the screen's supported refresh cadence, with a configured ceiling of 120 FPS.
- The engine can pause automatically for HDR sources, live streams, thermal pressure, battery saver, or sustained dropped frames.
- If the GPU is unsupported or the engine cannot keep up, normal video playback remains available.
- Interpolation increases power use and heat. The in-app status is the authoritative indicator of whether it is actively interpolating or temporarily paused.

**Important:** a successful APK build does not prove interpolation on every phone. Validate on physical hardware with a 24/25/30 FPS SDR clip and check the in-player status and Android logcat tag `SmoothMotion`. The emulator is not a valid GPU interpolation test target.

## HDR and display capability

The app currently detects HDR transfer characteristics signaled by the source and separately reports HDR formats advertised by the display. These checks do not prove end-to-end HDR passthrough. HDR10/HDR10+ output still depends on source metadata, decoder, Android compositor/output path, and the display.

SDR tone mapping may change the displayed image but does not create authentic HDR10 or HDR10+ source metadata.

## Target devices

Development targets include Snapdragon devices with Adreno GPUs, especially the Galaxy S23 (Adreno 740) and Redmi Pad Pro (Adreno 710). Performance and compatibility must be measured on each physical device; GPU family alone does not guarantee support.

## Build

Requires JDK 17, Android SDK Platform 36, and Gradle 8.11.1 or compatible.

```bash
./gradlew assembleDebug
```

The GitHub Actions workflow builds a debug APK and publishes it as the `CinemaFlowAIPlayer-debug` artifact when the build succeeds.

## Package

`br.com.thsantz.cinemaflow`


### Playback engines (0.10.1)

- Media3/ExoPlayer remains the primary playback engine for modern media and the HDR/interpolation pipeline.
- LibVLC 3.7.8 is used for MPEG Program Stream (VOB/DVD title streams) compatibility, including software decoding fallback.
- DVD ISO import currently extracts the largest contiguous VTS title set; interactive DVD menus, chapters and angles are not yet implemented.
