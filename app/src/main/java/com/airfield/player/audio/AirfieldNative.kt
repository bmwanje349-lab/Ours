package com.airfield.player.audio

internal object AirfieldNative {
    init {
        System.loadLibrary("airfield")
    }

    external fun nativeCreate(sampleRate: Int): Long
    external fun nativeSetSpace(handle: Long, percent: Double)
    external fun nativeReset(handle: Long)
    external fun nativeRelease(handle: Long)

    external fun nativeProcess(
        handle: Long,
        input: java.nio.ByteBuffer,
        inputOffset: Int,
        output: java.nio.ByteBuffer,
        outputOffset: Int,
        frames: Int,
        encoding: Int
    )
}
