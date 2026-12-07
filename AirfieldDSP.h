// ============================================================================
// AURALIS DSP PRIMITIVES
// Shared low-level filters, all-pass stages, and utility functions.
// Airfield 3 is the active stereo widener; this file contains no widener engine.
// Header-only C++17.
// ============================================================================
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>

namespace auralis {

namespace detail {

constexpr double kPi = 3.14159265358979323846;

inline double flushDenormal(double v) noexcept {
    return (std::fabs(v) < 1e-30) ? 0.0 : v;
}

inline double finiteOrZero(double v) noexcept {
    return std::isfinite(v) ? v : 0.0;
}

// ---- 2nd-order Butterworth high-pass, transposed direct form II ------------
struct BiquadCoeffs {
    double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
};

inline BiquadCoeffs designButterworthHP(double fc, double fs) noexcept {
    const double K    = std::tan(kPi * fc / fs);          // pre-warped
    const double r2   = 1.4142135623730951;
    const double norm = 1.0 / (1.0 + r2 * K + K * K);
    BiquadCoeffs c;
    c.b0 = norm;
    c.b1 = -2.0 * norm;
    c.b2 = norm;
    c.a1 = 2.0 * (K * K - 1.0) * norm;
    c.a2 = (1.0 - r2 * K + K * K) * norm;
    return c;
}

struct Biquad {
    double z1 = 0, z2 = 0;
    inline double process(const BiquadCoeffs& c, double x) noexcept {
        const double y = c.b0 * x + z1;
        z1 = flushDenormal(c.b1 * x - c.a1 * y + z2);
        z2 = flushDenormal(c.b2 * x - c.a2 * y);
        return y;
    }
    void reset() noexcept { z1 = z2 = 0; }
};

// ---- first-order all-pass  A(z) = (a + z^-1) / (1 + a z^-1) ----------------
//  a = (t-1)/(t+1), t = tan(pi*f/fs)  ->  phase is -pi/2 at f (Hz), any fs.
inline double allpassCoeff(double fHz, double fs) noexcept {
    const double t = std::tan(kPi * fHz / fs);
    return (t - 1.0) / (t + 1.0);
}

struct AllpassStage {
    double a = 0, s = 0;
    inline double process(double x) noexcept {
        const double y = a * x + s;
        s = flushDenormal(x - a * y);
        return y;
    }
};

template <std::size_t N>
struct AllpassCascade {
    std::array<AllpassStage, N> st{};
    inline double process(double x) noexcept {
        for (auto& s : st) x = s.process(x);
        return x;
    }
    void reset() noexcept { for (auto& s : st) s.s = 0; }
};

// ---- soft limiter for the injected field only (linear below the knee) ------
inline double softLimitField(double x, double knee, double ceil) noexcept {
    const double ax = std::fabs(x);
    if (ax <= knee) return x;
    const double room = ceil - knee;
    const double y    = knee + room * std::tanh((ax - knee) / room);
    return x < 0 ? -y : y;
}

// ---- one-pole smoother coefficient -----------------------------------------
inline double onePoleAlpha(double seconds, double fs) noexcept {
    return 1.0 - std::exp(-1.0 / (std::max(seconds, 1e-6) * fs));
}

}  // namespace detail

}  // namespace auralis
