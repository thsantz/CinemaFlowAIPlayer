# CinemaFlow AI Player

Android video player project focused on cinematic playback for Snapdragon devices.

## Current status — 0.2.0

- [x] Jetpack Compose dark interface
- [x] Android Storage Access Framework video picker
- [x] Media3 / ExoPlayer playback pipeline
- [x] Native PlayerView controls and fit-to-screen presentation
- [x] Playback state and decoder error feedback
- [ ] Device capability report (HDR, refresh rate, codecs, GPU)
- [ ] HDR10/HDR10+ passthrough validation
- [ ] SDR tone-mapping controls (must be labeled as simulated HDR presentation)
- [ ] Experimental motion interpolation
- [ ] Image enhancement pipeline and thermal-aware profiles

## Important technical limits

The app does not claim universal 60 FPS interpolation or real-time HDR10+ creation. HDR10+ passthrough requires compatible source metadata, decoder, Android output path, and display. SDR tone mapping can change presentation but does not turn the source into native HDR10+.

Motion interpolation and AI enhancement remain experimental until tested on the Galaxy S23 (Snapdragon 8 Gen 2 / Adreno 740) and Redmi Pad Pro (Snapdragon 7s Gen 2 / Adreno 710).

## Build

Requires JDK 17, Android SDK 35, and Gradle 8.11.1 or compatible.

```bash
gradle assembleDebug
```

The GitHub Actions workflow builds a debug APK and publishes it as a workflow artifact when the build succeeds.

## Package

`br.com.thsantz.cinemaflow`
