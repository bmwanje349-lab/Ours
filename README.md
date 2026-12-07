# Airfield 3

An Android local music player whose **only stereo-widener engine is Auralis Airfield 3**.

## Exclusive stereo-widener path

- The playback service registers exactly one custom PCM processor: `AirfieldAudioProcessor`.
- That processor creates and calls `auralis::Airfield3` through JNI for stereo PCM16 and float PCM.
- The JNI translation unit includes `Airfield3.h` and constructs only `auralis::Airfield3`.
- `AirfieldDSP.h` contains shared low-level mathematical and filter primitives used internally by Airfield 3. It does not contain a second widener, and it is not exposed as a selectable audio effect.
- No other widener implementation, fallback widener, secondary stereo-widening processor, or alternate selectable widener is included in the Android playback path.
- Mono and non-stereo PCM is passed through unchanged; it is not processed by another widener.

## Player features

- Local audio-library scanning and title / artist / album search.
- Playback queue, seek, previous / next, shuffle and repeat.
- Liked tracks and locally saved playlists.
- Background playback, notification and lock-screen transport controls.
- Dark, compact player interface with one Airfield 3 SPACE slider.

## Build

The GitHub Actions workflow at `.github/workflows/android.yml` builds debug and release APKs on pushes to `main` and uploads them as the `Airfield-Android-APKs` artifact.

Manual build requirements: JDK 17, Android SDK platform 35, Android NDK 27.0.12077973, CMake 3.22.1, and Gradle 8.9.

Run `gradle assembleDebug` or `gradle assembleRelease`. The debug APK is debug-signed and installable. The release APK is unsigned and requires signing before distribution.
