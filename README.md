# Airfield 3

An Android local music player built around the exact Auralis Airfield 3 stereo widener implementation in the repository-root `Airfield3.h`.

## Audio engine integration

- `Airfield3.h` is the active stereo-widener engine used by the Android NDK build.
- `AirfieldDSP.h` contains only the shared low-level DSP primitives required by Airfield 3; the old Airfield 2 engine is not instantiated or used.
- Media3 decodes local tracks to PCM and sends stereo PCM16 / float PCM buffers through the Airfield 3 C++ engine.
- The player exposes one listener-facing SPACE percentage control for the widener.
- Mono and non-stereo PCM is passed through unchanged.
- The app uses a MediaSession foreground service for background playback and system media controls.

## Player features

- Local audio-library scanning and title / artist / album search.
- Playback queue, seek, previous / next, shuffle and repeat.
- Liked tracks and locally saved playlists.
- Background playback, notification and lock-screen transport controls.
- Dark, compact player interface with a single Airfield 3 SPACE slider.

## Build

The GitHub Actions workflow at `.github/workflows/android.yml` builds debug and release APKs on pushes to `main` and uploads them as the `Airfield-Android-APKs` artifact.

Manual build requirements: JDK 17, Android SDK platform 35, Android NDK 27.0.12077973, CMake 3.22.1, and Gradle 8.9.

Run `gradle assembleDebug` or `gradle assembleRelease` for local builds. The release APK is unsigned; the debug APK is debug-signed and installable.
