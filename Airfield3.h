// ============================================================================
//  AURALIS AIRFIELD 3
//  Header-only C++17.  Reuses the shared DSP primitives in AirfieldDSP.h.
//
//  Changes compared with Airfield 2
//
//   1. SHAPED WIDTH PROFILE.  The diffusion pair is no longer designed for a
//      flat |Delta|^2.  It is optimised for a target that rises smoothly with
//      frequency,
//           T(f) = 0.5 * smoothstep( log2(f/3.5k) / log2(9k/3.5k) ),
//      so the synthetic field fades in from ~3.5 kHz (gentle width in the
//      upper mids) and reaches full strength above ~9 kHz.  One diffuser, so
//      there is no band-overlap interference.
//
//   2. SLOW MODULATION.  All break frequencies are swept together by
//      +-8 % at ~0.35 Hz.  The pair was optimised to stay on-profile across
//      that whole sweep, so the width does not pump, but the L/R phase relation
//      keeps drifting: the field stays diffuse instead of sitting in a fixed
//      comb/phase pattern.
//
//   3. TRANSIENT-AWARE DUCKING.  A fast/slow envelope ratio on the 3.2 kHz+
//      Mid signal pulls the synthetic field back for a few ms on attacks and
//      lets it bloom back in over ~40 ms, so hats, snares and consonants keep
//      their snap.
//
//  Revision: real Side now follows the Auralis Stereo Widener law
//      p = SPACE/100,  G_S = 1 + 2p   (1x .. 3x),  Mid never modified
//  applied as a high shelf.  A shelf is never below unity, whereas the former
//  "S + 2p*HP2(S)" cancelled part of the Side around 1.5 - 5 kHz.
//
//  Signal flow:
//      M=(L+R)/2, S=(L-R)/2
//      S1 = HighShelf_6.5k(S, G_S)               (real Side, widener law)
//      D  = g * duck * Delta(t) * HP_3.2k(M)     (synthetic field)
//      L_out = M + S1 + D ,  R_out = M - S1 - D  =>  L_out + R_out == L + R
//  g only fills what the lifted real Side is still missing in the 6.5 kHz+
//  band.  synthAmount = 0 gives the strict widener rule: no artificial stereo,
//  so a mono input stays mono.
// ============================================================================
#pragma once

#include "AirfieldDSP.h"

namespace auralis {

namespace detail {

// |Delta|^2 = |(A_L - A_R)/2|^2 on the unit circle for two all-pass cascades.
template <std::size_t N>
inline double deltaMagSq(const std::array<double, N>& aL, const std::array<double, N>& aR,
                         double w) noexcept {
    const double cr = std::cos(w), ci = -std::sin(w);
    auto cascade = [&](const std::array<double, N>& a, double& re, double& im) {
        re = 1.0; im = 0.0;
        for (double ai : a) {
            const double nr = ai + cr, ni = ci;
            const double dr = 1.0 + ai * cr, di = ai * ci;
            const double den = dr * dr + di * di;
            const double hr = (nr * dr + ni * di) / den;
            const double hi = (ni * dr - nr * di) / den;
            const double tr = re * hr - im * hi;
            const double ti = re * hi + im * hr;
            re = tr; im = ti;
        }
    };
    double lr, li, rr, ri;
    cascade(aL, lr, li);
    cascade(aR, rr, ri);
    const double dr = 0.5 * (lr - rr), di = 0.5 * (li - ri);
    return dr * dr + di * di;
}

}  // namespace detail

class Airfield3 {
public:
    static constexpr int kSections = 5;   // all-pass sections per side
    static constexpr int kCtlBlock = 16;  // samples between coefficient updates

    struct Settings {
        double fieldLowHz     = 3200.0;  // diffuser input high-pass
        double airFreqHz      = 6500.0;  // analysis / real-Side-lift high-pass
        double pMax           = 1.00;    // p at SPACE = 100 % (G_S = 1+2p = 3x)
        double gMax           = 2.00;    // max synthetic field gain
        double cMin           = 0.30;    // high-band correlation the field aims for at 100 %
        double synthAmount    = 1.00;    // 0 = never generate stereo, 1 = full fill
        double modDepth       = 0.08;    // +- fractional sweep of break frequencies
        double modRateHz      = 0.35;
        double duckAmount     = 0.70;    // 0 = off, 1 = field fully ducked on attacks
        double powerTimeSec   = 0.150;
        double controlTimeSec = 0.030;
        double fieldKnee      = 0.50;
        double fieldCeiling   = 1.00;
    };

    Airfield3() { prepare(48000.0); }
    explicit Airfield3(double sampleRate) { prepare(sampleRate); }

    void prepare(double sampleRate) {
        fs_ = std::max(sampleRate, 8000.0);
        design();
        reset();
    }
    void setSettings(const Settings& s) {
        set_ = s;
        set_.pMax        = std::clamp(set_.pMax, 0.0, 1.0);
        set_.cMin        = std::clamp(set_.cMin, 0.0, 1.0);
        set_.synthAmount = std::clamp(set_.synthAmount, 0.0, 1.0);
        design();
    }
    const Settings& settings() const noexcept { return set_; }

    void setSpacePercent(double pct) noexcept {
        spaceTarget_ = std::clamp(detail::finiteOrZero(pct), 0.0, 100.0) / 100.0;
    }

    void reset() noexcept {
        hpW_.reset(); hpM_.reset(); hpS_.reset(); apL_.reset(); apR_.reset();
        pM_ = pS_ = eFast_ = eSlow_ = 0.0;
        g_ = rho_ = 0.0;
        ic1_ = ic2_ = 0.0;
        duck_ = 1.0;
        phase_ = 0.0;
        u_ = spaceTarget_;
        ctl_ = 0;
        updateShelf();
        updateModulation(0);
    }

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

    void processSample(double& l, double& r) noexcept {
        using namespace detail;
        const double lin = finiteOrZero(l);
        const double rin = finiteOrZero(r);

        u_ += aCtl_ * (spaceTarget_ - u_);
        if (std::fabs(spaceTarget_ - u_) < 1e-7) u_ = spaceTarget_;
        if (++ctl_ >= kCtlBlock) { ctl_ = 0; updateModulation(kCtlBlock); updateShelf(); }

        // ---- mid/side ------------------------------------------------------------
        const double M = 0.5 * (lin + rin);
        const double S = 0.5 * (lin - rin);

        // ---- real Side: widener law as a high shelf (TPT state-variable form) ----
        const double v3 = S - ic2_;
        const double v1 = a1_ * ic1_ + a2_ * v3;
        const double v2 = ic2_ + a2_ * ic1_ + a3_ * v3;
        ic1_ = flushDenormal(2.0 * v1 - ic1_);
        ic2_ = flushDenormal(2.0 * v2 - ic2_);
        const double lift = m0m1_ * S + m1_ * v1 + m2_ * v2;   // S1 - S, exactly 0 at p = 0

        // ---- analysis: what the 6.5 kHz+ band holds AFTER the lift ---------------
        const double W  = hpW_.process(hpWc_, M);        // 3.2 kHz+ Mid -> diffuser
        const double HM = hpM_.process(hpc_, M);
        const double HS = hpS_.process(hpc_, S + lift);
        pM_ = flushDenormal(pM_ + aPow_ * (HM * HM - pM_));
        pS_ = flushDenormal(pS_ + aPow_ * (HS * HS - pS_));
        // hold the last ratio through silence, so the field cannot jump to maximum
        if (pM_ + pS_ > kFloor) rho_ = pS_ / (pM_ + kEps);

        // ---- synthesise only the missing Side (amplitude linear in SPACE) --------
        const double rtMax   = (1.0 - set_.cMin) / (1.0 + set_.cMin);
        const double missing = std::max(0.0, u_ * u_ * rtMax - rho_);
        const double gT = set_.synthAmount * std::min(set_.gMax, std::sqrt(missing / s2_));
        g_ += aCtl_ * (gT - g_);
        if (gT == 0.0 && g_ < 1e-7) g_ = 0.0;

        // ---- transient-aware ducking on the diffuser's own input band ------------
        const double e = W * W;
        eFast_ = flushDenormal(eFast_ + aFast_ * (e - eFast_));
        eSlow_ = flushDenormal(eSlow_ + aSlow_ * (e - eSlow_));
        const double ratio = eFast_ / (eSlow_ + kEps);
        const double T  = std::clamp((ratio - 2.0) / 6.0, 0.0, 1.0);
        const double dT = 1.0 - set_.duckAmount * T;
        duck_ += (dT < duck_ ? aAtk_ : aRel_) * (dT - duck_);

        // ---- diffusers always run (no click when SPACE engages) -----------------
        const double dl = apL_.process(W);
        const double dr = apR_.process(W);

        // limiter acts on the synthetic part only; the real Side stays linear
        const double D = softLimitField(finiteOrZero(g_ * duck_ * 0.5 * (dl - dr)),
                                        set_.fieldKnee, set_.fieldCeiling);
        const double X = finiteOrZero(lift + D);

        l = lin + X;   // mono sum is exactly preserved for any X
        r = rin - X;
    }

    // ---- diagnostics ---------------------------------------------------------
    // Current |Delta(f)|^2 including the present modulation state.
    double fieldMagSqAt(double fHz) const noexcept {
        return detail::deltaMagSq<kSections>(aL_, aR_, 2.0 * detail::kPi * fHz / fs_);
    }
    // Design target T(f) the pair was optimised for.
    static double profile(double fHz) noexcept {
        const double s = std::clamp(std::log2(fHz / 3500.0) / std::log2(9000.0 / 3500.0), 0.0, 1.0);
        return 0.5 * s * s * (3.0 - 2.0 * s);
    }
    double bandPowerFactor() const noexcept { return s2_; }
    double currentDuck() const noexcept { return duck_; }
    double currentG() const noexcept { return g_; }
    double currentSideGain() const noexcept { return 1.0 + 2.0 * set_.pMax * u_; }
    double sampleRate() const noexcept { return fs_; }

private:
    static constexpr double kEps = 1e-10;
    static constexpr double kFloor = 1e-9;   // about -90 dBFS
    using Table = std::array<double, kSections>;

    // Break frequencies (Hz).  Minimise  mean[(sin^2(dphi/2) - T(f))^2] + lambda*groupDelay
    // over 3.2-18 kHz, jointly across sample rates and across +-8 % common scaling.
    // "Lo" tuned over {44.1, 48} kHz, "Hi" over {88.2, 96, 192} kHz.
    static constexpr Table kLeftLo  {{19500.0,  150.0, 19500.0, 10574.1, 10582.9}};
    static constexpr Table kRightLo {{18033.8, 4133.4, 18035.0,  4134.3,  4131.5}};
    static constexpr Table kLeftHi  {{  150.0, 24982.7,   150.0, 24670.4, 24787.7}};
    static constexpr Table kRightHi {{ 1904.1,  2000.4,  1808.5, 40000.0, 14053.0}};

    void design() {
        using namespace detail;
        hpWc_ = designButterworthHP(std::min(set_.fieldLowHz, 0.25 * fs_), fs_);
        hpc_  = designButterworthHP(std::min(set_.airFreqHz, 0.30 * fs_), fs_);
        shelfTan_ = std::tan(kPi * std::min(set_.airFreqHz, 0.30 * fs_) / fs_);

        const bool hi = fs_ > 64000.0;
        fL_ = hi ? kLeftHi : kLeftLo;
        fR_ = hi ? kRightHi : kRightLo;

        aPow_  = onePoleAlpha(set_.powerTimeSec, fs_);
        aCtl_  = onePoleAlpha(set_.controlTimeSec, fs_);
        aFast_ = onePoleAlpha(0.001, fs_);
        aSlow_ = onePoleAlpha(0.040, fs_);
        aAtk_  = onePoleAlpha(0.0005, fs_);
        aRel_  = onePoleAlpha(0.040, fs_);

        // controller's s^2: mean nominal |Delta|^2 over the analysis band
        std::array<double, kSections> nl{}, nr{};
        const double nyq = 0.49 * fs_;
        for (int i = 0; i < kSections; ++i) {
            nl[i] = allpassCoeff(std::min(fL_[i], nyq), fs_);
            nr[i] = allpassCoeff(std::min(fR_[i], nyq), fs_);
        }
        const double fHi = std::min(18000.0, 0.45 * fs_);
        const double fLo = std::min(set_.airFreqHz, 0.9 * fHi);
        constexpr int kPts = 64;
        double acc = 0;
        for (int k = 0; k < kPts; ++k) {
            const double f = fLo * std::pow(fHi / fLo, (k + 0.5) / kPts);
            acc += deltaMagSq<kSections>(nl, nr, 2.0 * kPi * f / fs_);
        }
        s2_ = std::max(acc / kPts, 0.05);
        updateShelf();
        updateModulation(0);
    }

    // 2nd-order high shelf, Butterworth slope (monotonic): 1x at DC, G_S at the top
    void updateShelf() noexcept {
        const double G = 1.0 + 2.0 * set_.pMax * u_;     // G_S = 1 + 2p
        const double A = std::sqrt(G);
        const double g = shelfTan_ * std::sqrt(A);
        const double k = std::sqrt(2.0);
        a1_ = 1.0 / (1.0 + g * (g + k));
        a2_ = g * a1_;
        a3_ = g * a2_;
        m0m1_ = G - 1.0;
        m1_ = k * (1.0 - A) * A;
        m2_ = 1.0 - G;
    }

    // advance the LFO by n samples and refresh all-pass coefficients
    void updateModulation(int n) noexcept {
        using namespace detail;
        phase_ += 2.0 * kPi * set_.modRateHz * n / fs_;
        if (phase_ > 2.0 * kPi) phase_ -= 2.0 * kPi;
        const double scale = 1.0 + set_.modDepth * std::sin(phase_);
        const double nyq = 0.49 * fs_;
        for (int i = 0; i < kSections; ++i) {
            aL_[i] = allpassCoeff(std::min(fL_[i] * scale, nyq), fs_);
            aR_[i] = allpassCoeff(std::min(fR_[i] * scale, nyq), fs_);
            apL_.st[i].a = aL_[i];
            apR_.st[i].a = aR_[i];
        }
    }

    Settings set_{};
    double fs_ = 48000.0;
    detail::BiquadCoeffs hpWc_{}, hpc_{};
    detail::Biquad hpW_{}, hpM_{}, hpS_{};
    detail::AllpassCascade<kSections> apL_{}, apR_{};
    std::array<double, kSections> aL_{}, aR_{}, fL_{}, fR_{};
    double aPow_ = 0, aCtl_ = 0, aFast_ = 0, aSlow_ = 0, aAtk_ = 0, aRel_ = 0;
    double s2_ = 0.5;
    double pM_ = 0, pS_ = 0, eFast_ = 0, eSlow_ = 0;
    double g_ = 0, rho_ = 0, duck_ = 1.0, phase_ = 0.0;
    double shelfTan_ = 0, a1_ = 0, a2_ = 0, a3_ = 0, m0m1_ = 0, m1_ = 0, m2_ = 0;
    double ic1_ = 0, ic2_ = 0;
    double u_ = 0.0, spaceTarget_ = 0.0;
    int ctl_ = 0;
};

}  // namespace auralis