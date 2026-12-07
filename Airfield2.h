// ============================================================================
//  AURALIS AIRFIELD 2  -  adaptive high-frequency spatial ambience engine
//  Header-only, C++17, no heap allocation after construction, no dependencies.
//
//  Signal flow (per sample):
//      M = (L+R)/2              S = (L-R)/2
//      H_M = B(M)               H_S = B(S)           B = 2nd-order Butterworth HP
//      D_L = A_L(H_M)           D_R = A_R(H_M)       A_x = all-pass cascades
//      Delta*H_M = (D_L - D_R)/2
//      X = 2p*H_S + g*Delta*H_M                      (p, g chosen adaptively)
//      L_out = L + X           R_out = R - X          =>  L_out + R_out == L + R
//
//  SPACE (0..100 %) sets a target high-band correlation C_t; the engine first
//  lifts the real Side (Widener term) and synthesises only the missing part.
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

// ============================================================================
class Airfield2 {
public:
    static constexpr std::size_t kSections = 4;   // all-pass sections per side

    struct Settings {
        double airFreqHz       = 6500.0;  // high-pass corner (-3 dB)
        double pMax            = 0.5;     // max Widener term p  (W = 1+2p <= 2)
        double gMax            = 2.0;     // max synthetic field gain
        double cMin            = 0.30;    // high-band correlation at SPACE=100%
        double powerTimeSec    = 0.150;   // Side/Mid power estimator
        double controlTimeSec  = 0.030;   // slew for SPACE, p and g
        double fieldKnee       = 0.50;    // soft-limiter knee (field only)
        double fieldCeiling    = 1.00;    // soft-limiter ceiling (field only)
    };

    Airfield2() { prepare(48000.0); }
    explicit Airfield2(double sampleRate) { prepare(sampleRate); }

    // ---- configuration ------------------------------------------------------
    void prepare(double sampleRate) {
        fs_ = std::max(sampleRate, 8000.0);
        designFilters();
        reset();
    }

    void setSettings(const Settings& s) {
        set_ = s;
        designFilters();
    }
    const Settings& settings() const noexcept { return set_; }

    // SPACE: 0..100 (listener-facing)
    void setSpacePercent(double pct) noexcept {
        spaceTarget_ = std::clamp(detail::finiteOrZero(pct), 0.0, 100.0) / 100.0;
    }

    void reset() noexcept {
        hpM_.reset(); hpS_.reset(); apL_.reset(); apR_.reset();
        pM_ = pS_ = 0.0;
        u_ = spaceTarget_;
        p_ = g_ = 0.0;
    }

    // ---- processing -----------------------------------------------------------
    template <typename T>
    void process(T* left, T* right, std::size_t n) noexcept {
        for (std::size_t i = 0; i < n; ++i) {
            double l = static_cast<double>(left[i]);
            double r = static_cast<double>(right[i]);
            processSample(l, r);
            left[i]  = static_cast<T>(l);
            right[i] = static_cast<T>(r);
        }
    }

    // In-place single stereo frame (double precision).
    void processSample(double& l, double& r) noexcept {
        using namespace detail;
        const double lin = finiteOrZero(l);
        const double rin = finiteOrZero(r);

        // 1. smooth SPACE
        u_ += aCtl_ * (spaceTarget_ - u_);
        if (std::fabs(spaceTarget_ - u_) < 1e-7) u_ = spaceTarget_;

        // 2. mid/side + high-band extraction (filters always run: no click on engage)
        const double M  = 0.5 * (lin + rin);
        const double S  = 0.5 * (lin - rin);
        const double HM = hpM_.process(hp_, M);
        const double HS = hpS_.process(hp_, S);

        // 3. smoothed band powers -> Side/Mid ratio rho
        pM_ = flushDenormal(pM_ + aPow_ * (HM * HM - pM_));
        pS_ = flushDenormal(pS_ + aPow_ * (HS * HS - pS_));
        const double rho = pS_ / (pM_ + kEps);

        // 4. SPACE -> target high-band correlation -> target Side/Mid ratio
        double pTarget = 0.0, gTarget = 0.0;
        if (u_ > 0.0) {
            const double F  = u_ * u_ * (3.0 - 2.0 * u_);          // smoothstep
            const double Ct = 1.0 - (1.0 - set_.cMin) * F;
            const double rt = (1.0 - Ct) / (1.0 + Ct);
            const double wMax = 1.0 + 2.0 * set_.pMax;

            // priority rule: lift the real Side first ...
            const double w = std::clamp(std::sqrt(rt / std::max(rho, kEps)), 1.0, wMax);
            pTarget = 0.5 * (w - 1.0);
            // ... then synthesise only what is still missing
            const double missing = std::max(0.0, rt - w * w * rho);
            gTarget = std::min(set_.gMax, std::sqrt(missing / s2_));
        }

        // 5. slew-limit p and g
        p_ += aCtl_ * (pTarget - p_);
        g_ += aCtl_ * (gTarget - g_);
        if (pTarget == 0.0 && p_ < 1e-7) p_ = 0.0;
        if (gTarget == 0.0 && g_ < 1e-7) g_ = 0.0;

        // 6. field X = 2p*H_S + g*Delta*H_M
        double X = 0.0;
        if (p_ > 0.0 || g_ > 0.0) {
            const double DL = apL_.process(HM);
            const double DR = apR_.process(HM);
            X = 2.0 * p_ * HS + g_ * 0.5 * (DL - DR);
            X = softLimitField(finiteOrZero(X), set_.fieldKnee, set_.fieldCeiling);
        } else {
            // keep the diffusers' state fed so engaging never clicks
            apL_.process(HM);
            apR_.process(HM);
        }

        // 7. mono-safe injection:  L+R is unchanged for any X
        l = lin + X;
        r = rin - X;
    }

    // ---- diagnostics ----------------------------------------------------------
    // |Delta(f)| of the designed diffusion pair (ideal value ~ 0.707)
    double fieldMagnitudeAt(double fHz) const noexcept {
        const double w = 2.0 * detail::kPi * fHz / fs_;
        return std::sqrt(deltaMag2(w));
    }
    double measuredSideMidRatio() const noexcept { return pS_ / (pM_ + kEps); }
    double currentP() const noexcept { return p_; }
    double currentG() const noexcept { return g_; }
    double bandPowerFactor() const noexcept { return s2_; }
    double sampleRate() const noexcept { return fs_; }

private:
    static constexpr double kEps = 1e-10;

    // Break frequencies (Hz) from a numerical optimisation of
    //   J = mean[(sin^2(dphi/2) - 1/2)^2] + lambda*group-delay  over 6.5-18 kHz.
    //   <=64 kHz class tuned over {44.1, 48} kHz,  >64 kHz class over {88.2, 96, 192}.
    //   Resulting |Delta|^2 stays within ~[0.37, 0.55] (ideal 0.5).
    static constexpr std::array<double, kSections> kLeftLo  {  250.0,  8334.4, 17717.8, 17857.7 };
    static constexpr std::array<double, kSections> kRightLo { 2870.8, 13847.7, 19500.0, 19500.0 };
    static constexpr std::array<double, kSections> kLeftHi  {  250.0, 12259.0, 12259.1, 40000.0 };
    static constexpr std::array<double, kSections> kRightHi { 2578.1, 26295.0, 26295.4, 26295.6 };

    void designFilters() {
        using namespace detail;
        const double fc = std::min(set_.airFreqHz, 0.3 * fs_);
        hp_ = designButterworthHP(fc, fs_);

        const bool hi = fs_ > 64000.0;
        const auto& fl = hi ? kLeftHi  : kLeftLo;
        const auto& fr = hi ? kRightHi : kRightLo;
        const double nyqSafe = 0.49 * fs_;
        for (std::size_t i = 0; i < kSections; ++i) {
            aL_[i] = allpassCoeff(std::min(fl[i], nyqSafe), fs_);
            aR_[i] = allpassCoeff(std::min(fr[i], nyqSafe), fs_);
            apL_.st[i].a = aL_[i];
            apR_.st[i].a = aR_[i];
        }

        aPow_ = onePoleAlpha(set_.powerTimeSec, fs_);
        aCtl_ = onePoleAlpha(set_.controlTimeSec, fs_);

        // average |Delta|^2 across the field band (log-spaced) -> s^2
        const double fHi = std::min(18000.0, 0.45 * fs_);
        const double fLo = std::min(fc, 0.9 * fHi);
        constexpr int kPts = 64;
        double acc = 0.0;
        for (int k = 0; k < kPts; ++k) {
            const double f = fLo * std::pow(fHi / fLo, (k + 0.5) / kPts);
            acc += deltaMag2(2.0 * kPi * f / fs_);
        }
        s2_ = std::max(acc / kPts, 0.05);
    }

    double deltaMag2(double w) const noexcept {
        // Delta = (A_L - A_R)/2 ; evaluate both cascades on the unit circle
        double cr = std::cos(w), ci = -std::sin(w);   // z^-1 = e^{-jw}
        auto cascade = [&](const std::array<double, kSections>& a, double& re, double& im) {
            re = 1.0; im = 0.0;
            for (double ai : a) {
                const double nr = ai + cr,  ni = ci;           // a + z^-1
                const double dr = 1.0 + ai * cr, di = ai * ci; // 1 + a z^-1
                const double den = dr * dr + di * di;
                const double hr = (nr * dr + ni * di) / den;
                const double hi = (ni * dr - nr * di) / den;
                const double tr = re * hr - im * hi;
                const double ti = re * hi + im * hr;
                re = tr; im = ti;
            }
        };
        double lr, li, rr, ri;
        cascade(aL_, lr, li);
        cascade(aR_, rr, ri);
        const double dr = 0.5 * (lr - rr), di = 0.5 * (li - ri);
        return dr * dr + di * di;
    }

    Settings set_{};
    double fs_ = 48000.0;

    detail::BiquadCoeffs hp_{};
    detail::Biquad hpM_{}, hpS_{};
    detail::AllpassCascade<kSections> apL_{}, apR_{};
    std::array<double, kSections> aL_{}, aR_{};

    double aPow_ = 0.0, aCtl_ = 0.0;
    double s2_ = 0.5;
    double pM_ = 0.0, pS_ = 0.0;
    double u_ = 0.0, spaceTarget_ = 0.0;
    double p_ = 0.0, g_ = 0.0;
};

}  // namespace auralis
