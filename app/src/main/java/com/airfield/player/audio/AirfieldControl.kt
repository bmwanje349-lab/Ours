package com.airfield.player.audio

/**
 * The UI writes the one listener-facing SPACE value here.
 * The audio thread reads it at the start of each PCM buffer and applies it
 * through Airfield2::setSpacePercent; no DSP state is touched by the UI thread.
 */
internal object AirfieldControl {
    @Volatile
    var spacePercent: Float = 0f
}
