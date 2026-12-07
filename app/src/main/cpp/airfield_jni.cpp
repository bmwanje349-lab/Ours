#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <new>
#include "Airfield3.h"

namespace {
auralis::Airfield3* engineFrom(jlong handle) noexcept {
    return reinterpret_cast<auralis::Airfield3*>(static_cast<std::uintptr_t>(handle));
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_airfield_player_audio_AirfieldNative_nativeCreate(
    JNIEnv*, jobject, jint sampleRate) {
    auto* engine = new (std::nothrow) auralis::Airfield3(
        static_cast<double>(sampleRate > 0 ? sampleRate : 48000));
    return static_cast<jlong>(reinterpret_cast<std::uintptr_t>(engine));
}

extern "C" JNIEXPORT void JNICALL
Java_com_airfield_player_audio_AirfieldNative_nativeSetSpace(
    JNIEnv*, jobject, jlong handle, jdouble percent) {
    if (auto* engine = engineFrom(handle)) {
        engine->setSpacePercent(percent);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_airfield_player_audio_AirfieldNative_nativeReset(
    JNIEnv*, jobject, jlong handle) {
    if (auto* engine = engineFrom(handle)) {
        engine->reset();
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_airfield_player_audio_AirfieldNative_nativeRelease(
    JNIEnv*, jobject, jlong handle) {
    delete engineFrom(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_com_airfield_player_audio_AirfieldNative_nativeProcess(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject inputBuffer,
    jint inputOffset,
    jobject outputBuffer,
    jint outputOffset,
    jint frames,
    jint encoding) {

    auto* engine = engineFrom(handle);
    auto* inputBase = static_cast<const std::uint8_t*>(
        env->GetDirectBufferAddress(inputBuffer));
    auto* outputBase = static_cast<std::uint8_t*>(
        env->GetDirectBufferAddress(outputBuffer));

    if (!engine || !inputBase || !outputBase || frames <= 0 ||
        inputOffset < 0 || outputOffset < 0) {
        return;
    }

    const auto* input = inputBase + inputOffset;
    auto* output = outputBase + outputOffset;

    if (encoding == 4 /* AudioFormat.ENCODING_PCM_FLOAT */) {
        const auto* in = reinterpret_cast<const float*>(input);
        auto* out = reinterpret_cast<float*>(output);
        for (jint i = 0; i < frames; ++i) {
            double left = static_cast<double>(in[2 * i]);
            double right = static_cast<double>(in[2 * i + 1]);
            engine->processSample(left, right);
            out[2 * i] = static_cast<float>(left);
            out[2 * i + 1] = static_cast<float>(right);
        }
    } else if (encoding == 2 /* AudioFormat.ENCODING_PCM_16BIT */) {
        const auto* in = reinterpret_cast<const std::int16_t*>(input);
        auto* out = reinterpret_cast<std::int16_t*>(output);
        for (jint i = 0; i < frames; ++i) {
            double left = static_cast<double>(in[2 * i]) / 32768.0;
            double right = static_cast<double>(in[2 * i + 1]) / 32768.0;
            engine->processSample(left, right);
            const long ql = std::clamp(std::lrint(left * 32768.0), -32768L, 32767L);
            const long qr = std::clamp(std::lrint(right * 32768.0), -32768L, 32767L);
            out[2 * i] = static_cast<std::int16_t>(ql);
            out[2 * i + 1] = static_cast<std::int16_t>(qr);
        }
    }
}
