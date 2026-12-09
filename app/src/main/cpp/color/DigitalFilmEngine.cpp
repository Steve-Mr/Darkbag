#include "DigitalFilmEngine.h"
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace darkbag {
namespace color {

namespace {

inline float smoothstep_f(float edge0, float edge1, float x) {
    float t = std::clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

inline float srgb_to_linear_f(float c) {
    c = std::clamp(c, 0.0f, 1.0f);
    if (c <= 0.04045f) return c / 12.92f;
    return std::pow((c + 0.055f) / 1.055f, 2.4f);
}

inline float linear_to_srgb_f(float c) {
    c = std::max(0.0f, c);
    if (c <= 0.0031308f) return 12.92f * c;
    return std::clamp(1.055f * std::pow(c, 1.0f / 2.4f) - 0.055f, 0.0f, 1.0f);
}

// Row-major DIR interlayer inhibition matrix (rows sum to 1.0)
constexpr float kDirMatrix[9] = {
     1.045f, -0.030f, -0.015f,
    -0.025f,  1.050f, -0.025f,
    -0.010f, -0.035f,  1.045f
};

// Exact row-major Blender 4.x AgX inset/outset matrices matching ColorPipe.cpp
constexpr float kAgxInset[9] = {
    0.8566271533f, 0.0951212405f, 0.0482516061f,
    0.1373189729f, 0.7612419906f, 0.1014390365f,
    0.1118982130f, 0.0767994186f, 0.8113023684f
};

constexpr float kAgxOutset[9] = {
     1.1974410769f, -0.1442615127f, -0.0531795642f,
    -0.1964746263f,  1.3540951315f, -0.1576205051f,
    -0.1465574171f, -0.1082840588f,  1.2548414759f
};

inline Vec3 blend_identity_mul(const float* m, float alpha, Vec3 v) {
    const float inv = 1.0f - alpha;
    return {
        (inv + alpha * m[0]) * v.r + (alpha * m[1]) * v.g + (alpha * m[2]) * v.b,
        (alpha * m[3]) * v.r + (inv + alpha * m[4]) * v.g + (alpha * m[5]) * v.b,
        (alpha * m[6]) * v.r + (alpha * m[7]) * v.g + (inv + alpha * m[8]) * v.b
    };
}

inline float hash_norm(int x, int y, int channel) {
    uint32_t h = (static_cast<uint32_t>(x) * 1597334677U) ^
                 (static_cast<uint32_t>(y) * 3812015801U) ^
                 (static_cast<uint32_t>(channel) * 2798796415U);
    h = (h ^ (h >> 16)) * 0x85ebca6bU;
    h = (h ^ (h >> 13)) * 0xc2b2ae35U;
    h = h ^ (h >> 16);
    // Zero-mean in [-1.0, 1.0]
    return static_cast<float>(h & 0x00ffffffU) * (2.0f / 16777216.0f) - 1.0f;
}

inline float smooth_lattice_noise(int x, int y, int channel) {
    const int gx = x >> 1;
    const int gy = y >> 1;
    const float fx = (x & 1) ? 0.75f : 0.25f;
    const float fy = (y & 1) ? 0.75f : 0.25f;
    const float n00 = hash_norm(gx, gy, channel);
    const float n10 = hash_norm(gx + 1, gy, channel);
    const float n01 = hash_norm(gx, gy + 1, channel);
    const float n11 = hash_norm(gx + 1, gy + 1, channel);
    const float top = n00 + (n10 - n00) * fx;
    const float bot = n01 + (n11 - n01) * fx;
    return top + (bot - top) * fy;
}

} // namespace

bool shouldApplyDigitalFilmOpticalFinish(int targetLog, bool hasLut, int colorEngineMode) {
    if (!isDigitalFilmEngine(colorEngineMode)) {
        return false;
    }
    // Bypass glow/halation/grain when shooting flat un-LUTted Log for NLE grading
    if (targetLog > 0 && !hasLut) {
        return false;
    }
    // Respect explicit user toggle when a 3D LUT is attached
    if (hasLut && colorEngineMode == COLOR_ENGINE_DIGITAL_FILM_NO_LUT_OPTICS) {
        return false;
    }
    return true;
}

Vec3 applyDigitalFilmCore(Vec3 linearRgb, const DigitalFilmParams& p) {
    Vec3 c = {
        std::max(0.0f, linearRgb.r),
        std::max(0.0f, linearRgb.g),
        std::max(0.0f, linearRgb.b)
    };

    // Stage 2: DIR color separation & optional panchromatic silver mono
    if (p.separation > 0.0f) {
        c = blend_identity_mul(kDirMatrix, p.separation, c);
        c.r = std::max(0.0f, c.r);
        c.g = std::max(0.0f, c.g);
        c.b = std::max(0.0f, c.b);
    }

    if (p.mono) {
        float e = c.r * p.monoWeightR + c.g * p.monoWeightG + c.b * p.monoWeightB;
        c = { e, e, e };
    }

    // Stage 3: Skin-protected hue-aware subtractive dye density
    if (!p.mono && p.density > 0.0f) {
        const float peak = std::max({c.r, c.g, c.b});
        const float trough = std::min({c.r, c.g, c.b});
        const float purity = (peak - trough) / (peak + 1e-4f);
        const float u = (c.g - c.b) / std::max(c.r - c.b, 1e-5f);
        const float skinW = smoothstep_f(0.10f, 0.30f, u) *
                            (1.0f - smoothstep_f(0.58f, 0.80f, u)) *
                            smoothstep_f(0.0f, 0.04f, c.r - c.b) *
                            smoothstep_f(0.0f, 0.03f, c.r - c.g) *
                            (1.0f - smoothstep_f(0.68f, 0.90f, purity));
        const float hueFactor = 1.0f - 0.75f * skinW;
        const float blueBoost = 1.0f + 0.25f * smoothstep_f(0.0f, 0.25f, c.b - c.r);
        const float atten = 1.0f / (1.0f + 0.45f * p.density * hueFactor * blueBoost * (purity * purity));
        c.r *= atten;
        c.g *= atten;
        c.b *= atten;
    }

    // Stage 4: 18%-gray-anchored C1 AgX H-D curve
    const float alpha = p.mono ? 0.0f : (0.45f + 0.55f * p.shoulder);
    Vec3 v = blend_identity_mul(kAgxInset, alpha, c);
    v.r = std::max(v.r, 1e-6f);
    v.g = std::max(v.g, 1e-6f);
    v.b = std::max(v.b, 1e-6f);

    constexpr float kY0 = 0.461f;
    const float gamma = 1.0f + 0.42f * p.contrast;
    const float s = 0.175f * gamma;
    const float p_s = 2.15f - 0.55f * p.shoulder;
    const float p_t = 1.45f + 1.05f * p.toe;
    const float blackCrush = 0.012f * p.toe;

    auto hd_curve = [&](float val) -> float {
        const float t = std::log2(val / 0.18f);
        float y;
        if (t >= 0.0f) {
            const float u = (s * t) / (1.0f - kY0);
            y = kY0 + (1.0f - kY0) * (u / std::pow(1.0f + std::pow(u, p_s), 1.0f / p_s));
        } else {
            const float u = (s * (-t)) / kY0;
            y = kY0 - kY0 * (u / std::pow(1.0f + std::pow(u, p_t), 1.0f / p_t));
        }
        return std::clamp((y - blackCrush) / (1.0f - blackCrush), 0.0f, 1.0f);
    };

    Vec3 y = { hd_curve(v.r), hd_curve(v.g), hd_curve(v.b) };
    Vec3 outSrgb;

    if (!p.mono) {
        Vec3 yLin = { srgb_to_linear_f(y.r), srgb_to_linear_f(y.g), srgb_to_linear_f(y.b) };
        Vec3 outLin = blend_identity_mul(kAgxOutset, alpha * 0.90f, yLin);
        const float peak = std::max({outLin.r, outLin.g, outLin.b});
        if (peak > 1.0f) {
            const float invPeak = 1.0f / peak;
            outLin.r *= invPeak;
            outLin.g *= invPeak;
            outLin.b *= invPeak;
        }
        outSrgb = {
            linear_to_srgb_f(std::clamp(outLin.r, 0.0f, 1.0f)),
            linear_to_srgb_f(std::clamp(outLin.g, 0.0f, 1.0f)),
            linear_to_srgb_f(std::clamp(outLin.b, 0.0f, 1.0f))
        };
    } else {
        outSrgb = y;
    }

    // Stage 5: Subtle split-tone character
    if (p.shadowBalance != 0.0f || p.highlightBalance != 0.0f) {
        const float luma = 0.2126f * outSrgb.r + 0.7152f * outSrgb.g + 0.0722f * outSrgb.b;
        const float wSh = 4.0f * (1.0f - luma) * (1.0f - luma) * luma;
        const float wHi = 4.0f * luma * luma * (1.0f - luma);
        const float bal = wSh * p.shadowBalance + wHi * p.highlightBalance;
        outSrgb.r = std::clamp(outSrgb.r + bal * 0.045f, 0.0f, 1.0f);
        outSrgb.g = std::clamp(outSrgb.g + bal * 0.008f, 0.0f, 1.0f);
        outSrgb.b = std::clamp(outSrgb.b - bal * 0.055f, 0.0f, 1.0f);
    }

    return outSrgb;
}

Vec3 applyDigitalFilmGrain(Vec3 srgb, int x, int y, const DigitalFilmParams& p) {
    if (p.grain <= 0.0f) return srgb;
    const float luma = 0.2126f * srgb.r + 0.7152f * srgb.g + 0.0722f * srgb.b;
    const float env = std::pow(std::clamp(4.0f * luma * (1.0f - luma), 0.0f, 1.0f), 0.75f);
    const float amp = 0.030f * p.grain * env;
    if (amp <= 1e-6f) return srgb;

    const float ln = smooth_lattice_noise(x, y, 0);
    if (p.mono) {
        const float d = ln * amp;
        return {
            std::clamp(srgb.r + d, 0.0f, 1.0f),
            std::clamp(srgb.g + d, 0.0f, 1.0f),
            std::clamp(srgb.b + d, 0.0f, 1.0f)
        };
    }

    const float nr = 0.88f * ln + 0.12f * smooth_lattice_noise(x, y, 1);
    const float ng = 0.88f * ln + 0.12f * smooth_lattice_noise(x, y, 2);
    const float nb = 0.88f * ln + 0.12f * smooth_lattice_noise(x, y, 3);
    return {
        std::clamp(srgb.r + nr * amp, 0.0f, 1.0f),
        std::clamp(srgb.g + ng * amp, 0.0f, 1.0f),
        std::clamp(srgb.b + nb * amp, 0.0f, 1.0f)
    };
}

} // namespace color
} // namespace darkbag
