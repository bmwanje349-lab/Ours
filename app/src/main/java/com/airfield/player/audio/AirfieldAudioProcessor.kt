package com.airfield.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Media3 PCM bridge for the repository's Airfield3 C++ engine.
 *
 * Stereo PCM16 and float PCM are processed by the exact Airfield3 header.
 * Non-stereo PCM is passed through unchanged, so mono and multichannel files
 * remain playable instead of being rejected by the stereo-only effect.
 */
@androidx.media3.common.util.UnstableApi
internal class AirfieldAudioProcessor : BaseAudioProcessor() {
    private var pendingSampleRate = 0
    private var pendingChannels = 0
    private var pendingEncoding = C.ENCODING_INVALID

    private var sampleRate = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var engineHandle = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        pendingSampleRate = inputAudioFormat.sampleRate
        pendingChannels = inputAudioFormat.channelCount
        pendingEncoding = inputAudioFormat.encoding
        return inputAudioFormat
    }

    override fun onFlush() {
        releaseEngine()
        sampleRate = pendingSampleRate
        channelCount = pendingChannels
        encoding = pendingEncoding

        if (
            channelCount == 2 &&
            (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            sampleRate > 0
        ) {
            engineHandle = AirfieldNative.nativeCreate(sampleRate)
            if (engineHandle != 0L) {
                AirfieldNative.nativeSetSpace(engineHandle, AirfieldControl.spacePercent.toDouble())
                // Start at the chosen SPACE instead of ramping from 0 after every seek.
                AirfieldNative.nativeReset(engineHandle)
            }
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val byteCount = inputBuffer.remaining()
        if (byteCount == 0) return

        val output = replaceOutputBuffer(byteCount)
        val canProcess = engineHandle != 0L &&
            channelCount == 2 &&
            (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)

        if (!canProcess) {
            output.put(inputBuffer)
        } else {
            val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            val frameCount = byteCount / (bytesPerSample * 2)
            if (frameCount == 0) {
                output.put(inputBuffer)
            } else {
                AirfieldNative.nativeSetSpace(
                    engineHandle,
                    AirfieldControl.spacePercent.toDouble()
                )
                AirfieldNative.nativeProcess(
                    engineHandle,
                    inputBuffer,
                    inputBuffer.position(),
                    output,
                    0,
                    frameCount,
                    encoding
                )
                inputBuffer.position(inputBuffer.limit())
                output.position(byteCount)
            }
        }

        output.flip()
    }

    override fun onReset() {
        releaseEngine()
        pendingSampleRate = 0
        pendingChannels = 0
        pendingEncoding = C.ENCODING_INVALID
        sampleRate = 0
        channelCount = 0
        encoding = C.ENCODING_INVALID
    }

    private fun releaseEngine() {
        if (engineHandle != 0L) {
            AirfieldNative.nativeRelease(engineHandle)
            engineHandle = 0L
        }
    }
}
