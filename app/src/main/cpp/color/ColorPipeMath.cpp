#include "../ColorPipe.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <sstream>

#ifdef __ANDROID__
#include <android/log.h>
#define COLOR_MATH_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "ColorPipe", __VA_ARGS__)
#else
#define COLOR_MATH_LOGE(fmt, ...) std::fprintf(stderr, "[ColorPipe] " fmt "\n", ##__VA_ARGS__)
#endif

// --- Matrix Math ---
Vec3 multiply(const Matrix3x3& mat, const Vec3& v) {
    return {
        mat.m[0] * v.r + mat.m[1] * v.g + mat.m[2] * v.b,
        mat.m[3] * v.r + mat.m[4] * v.g + mat.m[5] * v.b,
        mat.m[6] * v.r + mat.m[7] * v.g + mat.m[8] * v.b
    };
}

Matrix3x3 multiply(const Matrix3x3& a, const Matrix3x3& b) {
    Matrix3x3 res;
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            res.m[r * 3 + c] = a.m[r * 3 + 0] * b.m[0 * 3 + c] +
                               a.m[r * 3 + 1] * b.m[1 * 3 + c] +
                               a.m[r * 3 + 2] * b.m[2 * 3 + c];
        }
    }
    return res;
}

Matrix3x3 invert(const Matrix3x3& src) {
    float det = src.m[0] * (src.m[4] * src.m[8] - src.m[7] * src.m[5]) -
                src.m[1] * (src.m[3] * src.m[8] - src.m[5] * src.m[6]) +
                src.m[2] * (src.m[3] * src.m[7] - src.m[4] * src.m[6]);

    if (std::abs(det) < 1e-6f) return src;
    float invDet = 1.0f / det;
    Matrix3x3 res;
    res.m[0] = (src.m[4] * src.m[8] - src.m[5] * src.m[7]) * invDet;
    res.m[1] = (src.m[2] * src.m[7] - src.m[1] * src.m[8]) * invDet;
    res.m[2] = (src.m[1] * src.m[5] - src.m[2] * src.m[4]) * invDet;
    res.m[3] = (src.m[5] * src.m[6] - src.m[3] * src.m[8]) * invDet;
    res.m[4] = (src.m[0] * src.m[8] - src.m[2] * src.m[6]) * invDet;
    res.m[5] = (src.m[2] * src.m[3] - src.m[0] * src.m[5]) * invDet;
    res.m[6] = (src.m[3] * src.m[7] - src.m[4] * src.m[6]) * invDet;
    res.m[7] = (src.m[1] * src.m[6] - src.m[0] * src.m[7]) * invDet;
    res.m[8] = (src.m[0] * src.m[4] - src.m[1] * src.m[3]) * invDet;
    return res;
}

// --- Color Rendering Engines ---

// 1. Khronos PBR Neutral (Industry standard neutral 1:1 fidelity with smooth highlight compression)
Vec3 apply_khronos_pbr_neutral(Vec3 color) {
    color.r = std::max(0.0f, color.r);
    color.g = std::max(0.0f, color.g);
    color.b = std::max(0.0f, color.b);

    constexpr float kBlackOffset = 0.003f;
    constexpr float kBlackThreshold = 4.0f * kBlackOffset; // 0.012
    constexpr float startCompression = 0.8f - kBlackOffset;
    constexpr float desaturation = 0.15f;

    float x = std::min(color.r, std::min(color.g, color.b));
    float offset = (x < kBlackThreshold) ? (0.5f * x - 20.8333f * x * x) : kBlackOffset;
    color.r -= offset;
    color.g -= offset;
    color.b -= offset;

    float peak = std::max(color.r, std::max(color.g, color.b));
    if (peak < startCompression) {
        return { std::max(0.0f, color.r), std::max(0.0f, color.g), std::max(0.0f, color.b) };
    }

    constexpr float d = 1.0f - startCompression;
    float newPeak = 1.0f - d * d / (peak + d - startCompression);
    float scale = newPeak / peak;
    color.r *= scale;
    color.g *= scale;
    color.b *= scale;

    float g = 1.0f - 1.0f / (desaturation * (peak - newPeak) + 1.0f);
    return {
        std::clamp(color.r + (newPeak - color.r) * g, 0.0f, 1.0f),
        std::clamp(color.g + (newPeak - color.g) * g, 0.0f, 1.0f),
        std::clamp(color.b + (newPeak - color.b) * g, 0.0f, 1.0f)
    };
}

// 2. Natural Filmic (AgX-style inset -> per-channel curve -> outset)
static const Matrix3x3 kAgxInset = {
    0.8566271533f, 0.0951212405f, 0.0482516061f,
    0.1373189729f, 0.7612419906f, 0.1014390365f,
    0.1118982130f, 0.0767994186f, 0.8113023684f
};

static const Matrix3x3 kAgxOutset = {
    1.1974410769f, -0.1442615127f, -0.0531795642f,
    -0.1964746263f, 1.3540951315f, -0.1576205051f,
    -0.1465574171f, -0.1082840588f, 1.2548414759f
};

inline constexpr float kAgxCurveA = 2.3134378f;
inline constexpr float kAgxCurveB = 0.8030934f;

inline float agx_curve(float x) {
    if (x <= 0.0f) return 0.0f;
    float n = x * (kAgxCurveA * x + kAgxCurveB);
    return n / (n + 1.0f);
}

Vec3 apply_natural_filmic(Vec3 c) {
    Vec3 positive = { std::max(0.0f, c.r), std::max(0.0f, c.g), std::max(0.0f, c.b) };
    Vec3 inset = multiply(kAgxInset, positive);
    Vec3 mapped = { agx_curve(inset.r), agx_curve(inset.g), agx_curve(inset.b) };
    Vec3 out = multiply(kAgxOutset, mapped);

    float peak = std::max({out.r, out.g, out.b});
    if (peak > 1.0f) {
        float t = 1.0f / peak;
        out.r *= t;
        out.g *= t;
        out.b *= t;
    }
    return {
        std::clamp(out.r, 0.0f, 1.0f),
        std::clamp(out.g, 0.0f, 1.0f),
        std::clamp(out.b, 0.0f, 1.0f)
    };
}

// 3. Sony Uchimura (Gran Turismo 7 piecewise photographic tone curve)
inline float uchimura_scalar(float x, float P = 1.0f, float a = 1.25f, float m = 0.22f, float l = 0.40f, float c = 1.33f, float b = 0.0f, float gain = 1.0f) {
    if (x <= 0.0f) return 0.0f;
    float l0 = ((P - m) * l) / a;
    float S0 = m + l0;
    float S1 = m + a * l0;
    float C2 = (a * P) / (P - S1);
    float CP = -C2 / (P * std::max(1.0f, gain * 0.75f));

    if (x <= m) {
        return m * std::pow(x / m, c) + b;
    } else if (x < m + l0) {
        return m + a * (x - m);
    } else {
        return P - (P - S1) * std::exp(CP * (x - S0));
    }
}

Vec3 apply_sony_uchimura(Vec3 c, float gain) {
    float luma = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
    float peak = std::max({c.r, c.g, c.b});
    if (peak <= 0.00001f) return {0.0f, 0.0f, 0.0f};

    float mapped_luma = uchimura_scalar(luma, 1.0f, 1.25f, 0.22f, 0.40f, 1.33f, 0.0f, gain);
    float mapped_peak = uchimura_scalar(peak, 1.0f, 1.25f, 0.22f, 0.40f, 1.33f, 0.0f, gain);

    float luma_scale = (luma > 1e-5f) ? (mapped_luma / luma) : 1.0f;
    float peak_scale = mapped_peak / peak;
    float safe_scale = std::min(luma_scale, peak_scale);
    Vec3 out = { c.r * safe_scale, c.g * safe_scale, c.b * safe_scale };

    float compression = (peak > 0.22f) ? std::max(0.0f, peak - mapped_peak) : 0.0f;
    float desat = 1.0f - 1.0f / (0.20f * compression + 1.0f);
    float out_luma = 0.2126f * out.r + 0.7152f * out.g + 0.0722f * out.b;
    float target_white = std::max(out_luma, mapped_peak);

    out.r = std::clamp(out.r + (target_white - out.r) * desat, 0.0f, 1.0f);
    out.g = std::clamp(out.g + (target_white - out.g) * desat, 0.0f, 1.0f);
    out.b = std::clamp(out.b + (target_white - out.b) * desat, 0.0f, 1.0f);
    return out;
}

// 4. ACES Fit (Classic cinematic display transform)
inline float aces_fit_scalar(float v) {
    float a = 2.51f, b = 0.03f, c = 2.43f, d = 0.59f, e = 0.14f;
    return std::clamp((v * (a * v + b)) / (v * (c * v + d) + e), 0.0f, 1.0f);
}

Vec3 apply_aces_fit(Vec3 c) {
    return {
        aces_fit_scalar(c.r),
        aces_fit_scalar(c.g),
        aces_fit_scalar(c.b)
    };
}

// --- Fast Gamma LUT (CPU) ---
namespace {
struct SrgbLutTable {
    float table[4096];
    SrgbLutTable() {
        for (int i = 0; i < 4096; ++i) {
            float x = static_cast<float>(i) / 4095.0f;
            if (x <= 0.0031308f) {
                table[i] = 12.92f * x;
            } else {
                table[i] = 1.055f * std::pow(x, 1.0f / 2.4f) - 0.055f;
            }
        }
    }
};
const SrgbLutTable kSrgbLut;
} // namespace

// --- Log Curves (CPU) ---
float srgb_oetf(float x) {
    if (x <= 0.0f) return 0.0f;
    if (x >= 1.0f) return 1.0f;
    float idxF = x * 4095.0f;
    int idx = static_cast<int>(idxF);
    float frac = idxF - static_cast<float>(idx);
    if (idx >= 4095) return kSrgbLut.table[4095];
    return kSrgbLut.table[idx] * (1.0f - frac) + kSrgbLut.table[idx + 1] * frac;
}

float arri_logc3(float x) {
    const float cut = 0.010591f, a = 5.555556f, b = 0.052272f, c = 0.247190f, d = 0.385537f, e = 5.367655f, f = 0.092809f;
    if (x > cut) return c * log10(a * x + b) + d;
    else return e * x + f;
}
float s_log3(float x) {
    if (x >= 0.01125000f) return (420.0f + log10((x + 0.01f) / (0.18f + 0.01f)) * 261.5f) / 1023.0f;
    else return (x * 171.2102946929f + 95.0f) / 1023.0f;
}
float f_log(float x) {
    const float a = 0.555556f, b = 0.009468f, c = 0.344676f, d = 0.790453f, cut = 0.00089f;
    if (x >= cut) return c * log10(a * x + b) + d;
    else return 8.52f * x + 0.0929f;
}
float f_log2(float x) {
    const float a = 5.555556f, b = 0.064829f, c = 0.245281f, d = 0.384316f, e = 8.799461f, f = 0.092864f, cut = 0.000889f;
    if (x >= cut) return c * log10(a * x + b) + d;
    else return e * x + f;
}
float vlog(float x) {
    const float cut = 0.01f, c = 0.241514f, b = 0.008730f, d = 0.598206f;
    if (x >= cut) return c * log10(x + b) + d;
    else return 5.6f * x + 0.125f;
}
float canon_log2(float x) {
    float xr = std::max(0.0f, x / 0.9f);
    return 0.24136077f * log10(xr * 87.09937546f + 1.0f) + 0.092864125f;
}
float canon_log3(float x) {
    float xr = std::max(0.0f, x / 0.9f);
    if (xr <= 0.014f) return 1.9754798f * xr + 0.12512219f;
    else return 0.36726845f * log10(xr * 14.98325f + 1.0f) + 0.12240537f;
}
float n_log(float x) {
    if (x < 0.328f) return (650.0f * std::pow(std::max(0.0f, x + 0.0075f), 1.0f / 3.0f)) / 1023.0f;
    else return (150.0f * logf(std::max(1e-7f, x)) + 619.0f) / 1023.0f;
}
float d_log(float x) {
    if (x <= 0.0078f) return 6.025f * x + 0.0929f;
    else return log10(x * 0.9892f + 0.0108f) * 0.256663f + 0.584555f;
}
float log3g10(float x) {
    const float a = 0.224282f, b = 155.975327f, c = 0.01f;
    if (x >= 0.0f) return a * log10(x * b + 1.0f) + c;
    else return -a * log10(-x * b + 1.0f) + c;
}
float apply_log(float x, int type) {
    if (type != 12) {
        x = (x > 0.0f) ? x : 0.0f;
    }

    switch (type) {
        case 1: return arri_logc3(x);
        case 2: return f_log(x);
        case 3:
        case 4: return f_log2(x);
        case 5:
        case 6: return s_log3(x);
        case 7: return vlog(x);
        case 8: return canon_log2(x);
        case 9: return canon_log3(x);
        case 10: return n_log(x);
        case 11: return d_log(x);
        case 12: return log3g10(x);
        default: return srgb_oetf(x);
    }
}

// --- LUT (CPU) ---
LUT3D load_lut(const char* path) {
    LUT3D lut;
    lut.size = 0;
    std::ifstream file(path);
    if (!file.is_open()) return lut;
    char line[2048];
    int lineCount = 0;
    const int maxLines = 1000000;
    while (file.getline(line, sizeof(line)) && ++lineCount < maxLines) {
        if (line[0] == '\0' || line[0] == '#') continue;
        std::string lineStr(line);
        if (lineStr.find("LUT_3D_SIZE") != std::string::npos) {
            std::stringstream ss(lineStr); std::string temp; ss >> temp >> lut.size;
            if (lut.size > 0 && lut.size <= 64) {
                lut.data.reserve(lut.size * lut.size * lut.size);
            } else {
                lut.size = 0;
                return lut;
            }
            continue;
        }
        std::stringstream ss(lineStr); float r, g, b;
        if (ss >> r >> g >> b) lut.data.push_back({r, g, b});
    }
    if (lut.size > 0 && lut.data.size() != (size_t)(lut.size * lut.size * lut.size)) {
        COLOR_MATH_LOGE("LUT size mismatch: expected %d^3=%zu, got %zu", lut.size, (size_t)(lut.size * lut.size * lut.size), lut.data.size());
        lut.size = 0;
        lut.data.clear();
    }
    return lut;
}

Vec3 apply_lut(const LUT3D& lut, Vec3 color) {
    if (lut.size <= 0 || lut.data.empty()) return color;
    float scale = static_cast<float>(lut.size - 1);

    auto clamp01 = [](float v) {
        if (!(v > 0.0f)) return 0.0f;
        if (v > 1.0f) return 1.0f;
        return v;
    };

    float r = clamp01(color.r) * scale;
    float g = clamp01(color.g) * scale;
    float b = clamp01(color.b) * scale;
    int r0 = (int)r; int r1 = std::min(r0 + 1, lut.size - 1);
    int g0 = (int)g; int g1 = std::min(g0 + 1, lut.size - 1);
    int b0 = (int)b; int b1 = std::min(b0 + 1, lut.size - 1);
    float dr = r - r0; float dg = g - g0; float db = b - b0;

    const int stride_y = lut.size;
    const int stride_z = lut.size * lut.size;
    const int z0_offset = b0 * stride_z;
    const int z1_offset = b1 * stride_z;
    const int y0_z0 = g0 * stride_y + z0_offset;
    const int y1_z0 = g1 * stride_y + z0_offset;
    const int y0_z1 = g0 * stride_y + z1_offset;
    const int y1_z1 = g1 * stride_y + z1_offset;

    const Vec3& c000 = lut.data[r0 + y0_z0];
    const Vec3& c100 = lut.data[r1 + y0_z0];
    const Vec3& c010 = lut.data[r0 + y1_z0];
    const Vec3& c110 = lut.data[r1 + y1_z0];
    const Vec3& c001 = lut.data[r0 + y0_z1];
    const Vec3& c101 = lut.data[r1 + y0_z1];
    const Vec3& c011 = lut.data[r0 + y1_z1];
    const Vec3& c111 = lut.data[r1 + y1_z1];

    const float omt_dr = 1.0f - dr;
    const float omt_dg = 1.0f - dg;
    const float omt_db = 1.0f - db;

    Vec3 c00 = { c000.r * omt_dr + c100.r * dr, c000.g * omt_dr + c100.g * dr, c000.b * omt_dr + c100.b * dr };
    Vec3 c10 = { c010.r * omt_dr + c110.r * dr, c010.g * omt_dr + c110.g * dr, c010.b * omt_dr + c110.b * dr };
    Vec3 c01 = { c001.r * omt_dr + c101.r * dr, c001.g * omt_dr + c101.g * dr, c001.b * omt_dr + c101.b * dr };
    Vec3 c11 = { c011.r * omt_dr + c111.r * dr, c011.g * omt_dr + c111.g * dr, c011.b * omt_dr + c111.b * dr };
    Vec3 c0 = { c00.r * omt_dg + c10.r * dg, c00.g * omt_dg + c10.g * dg, c00.b * omt_dg + c10.b * dg };
    Vec3 c1 = { c01.r * omt_dg + c11.r * dg, c01.g * omt_dg + c11.g * dg, c01.b * omt_dg + c11.b * dg };
    return { c0.r * omt_db + c1.r * db, c0.g * omt_db + c1.g * db, c0.b * omt_db + c1.b * db };
}
