# Airfield

An Android local music player built around the exact Airfield 2 DSP implementation in the repository-root Airfield2.h.

## Audio engine integration

- Airfield2.h is included directly by the Android NDK build. The DSP source has not been rewritten or replaced.
- Media3 decodes local tracks to PCM and sends stereo PCM16 / float PCM buffers through the Airfield2 C++ engine.
- The player exposes the engine's single SPACE percentage control.
- Mono and non-stereo PCM is passed through unchanged.
- The app uses a MediaSession foreground service for background playback and system media controls.

## Player features

- Local audio-library scanning and title / artist / album search.
- Playback queue, seek, previous / next, shuffle and repeat.
- Liked tracks and locally saved playlists.
- Background playback, notification and lock-screen transport controls.
- Dark, compact player interface with a single Airfield 2 SPACE slider.

## Build

The GitHub Actions workflow at .github/workflows/android.yml builds debug and release APKs on pushes to main and uploads them as the Airfield-Android-APKs artifact.

Manual build requirements: JDK 17, Android SDK platform 35, Android NDK 27.0.12077973, CMake 3.22.1, and Gradle 8.9.

Run gradle assembleDebug or gradle assembleRelease for local builds. The release APK is unsigned and requires signing before distribution.
