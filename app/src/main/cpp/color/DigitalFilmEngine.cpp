#include "DigitalFilmEngine.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace darkbag {
namespace color {

namespace {

constexpr float kLog10_2 = 0.3010299957f;
constexpr float kLn10 = 2.302585093f;
constexpr float kLn2 = 0.6931471806f;

struct EmulsionStockProfile {
    bool mono;
    float base_rating_ev;
    float m_sens[9];
    float ev_shift[3];
    float d_min[3];
    float d_max[3];
    float gamma[3];
    float e0[3];
    float nu[3];
    float m_dir[9];
    float d_mask[3];
    float mask_consume;
    float dye_cross[9];
    float base_grain;
};

struct PrintStyleProfile {
    float gamma_print;
    float m_print[9];
    float default_printer_lights[3];
    float density_offset;
    float black_lift;
    float shoulder_softness;
    float shadow_tint[3];
    float highlight_tint[3];
};

inline void row_norm_3x3(const float in[9], float out[9]) {
    for (int r = 0; r < 3; ++r) {
        const float s = in[r * 3 + 0] + in[r * 3 + 1] + in[r * 3 + 2];
        out[r * 3 + 0] = in[r * 3 + 0] / s;
        out[r * 3 + 1] = in[r * 3 + 1] / s;
        out[r * 3 + 2] = in[r * 3 + 2] / s;
    }
}

inline Vec3 mul_row_major(const float m[9], Vec3 v) {
    return {
        m[0] * v.r + m[1] * v.g + m[2] * v.b,
        m[3] * v.r + m[4] * v.g + m[5] * v.b,
        m[6] * v.r + m[7] * v.g + m[8] * v.b
    };
}

constexpr float kM2020To709[9] = {
     1.6604910f, -0.5876411f, -0.0728499f,
    -0.1245505f,  1.1328999f, -0.0083494f,
    -0.0181508f, -0.1005789f,  1.1187297f
};

// Exact Blender 4.x AgX inset/outset matrices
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

const EmulsionStockProfile kBuiltInEmulsions[6] = {
    // 0: default
    {
        false, 0.00f,
        {0.92f, 0.06f, 0.02f, 0.04f, 0.90f, 0.06f, 0.01f, 0.08f, 0.91f},
        {0.00f, 0.00f, 0.00f},
        {0.08f, 0.08f, 0.08f},
        {2.25f, 2.30f, 2.38f},
        {0.56f, 0.58f, 0.60f},
        {0.00f, 0.00f, 0.01f},
        {1.05f, 1.02f, 0.98f},
        {1.10f, -0.06f, -0.04f, -0.05f, 1.11f, -0.06f, -0.03f, -0.06f, 1.09f},
        {0.14f, 0.56f, 0.98f},
        0.25f,
        {1.00f, 0.06f, 0.02f, 0.05f, 1.00f, 0.08f, 0.02f, 0.07f, 1.00f},
        0.26f
    },
    // 1: neutral
    {
        false, 0.00f,
        {0.96f, 0.03f, 0.01f, 0.02f, 0.96f, 0.02f, 0.01f, 0.03f, 0.96f},
        {0.00f, 0.00f, 0.00f},
        {0.08f, 0.08f, 0.08f},
        {2.35f, 2.35f, 2.35f},
        {0.52f, 0.52f, 0.52f},
        {0.00f, 0.00f, 0.00f},
        {1.00f, 1.00f, 1.00f},
        {1.04f, -0.02f, -0.02f, -0.02f, 1.04f, -0.02f, -0.02f, -0.02f, 1.04f},
        {0.12f, 0.50f, 0.90f},
        0.22f,
        {1.00f, 0.03f, 0.01f, 0.03f, 1.00f, 0.04f, 0.01f, 0.04f, 1.00f},
        0.16f
    },
    // 2: air
    {
        false, 0.70f,
        {0.91f, 0.07f, 0.02f, 0.04f, 0.90f, 0.06f, 0.01f, 0.07f, 0.92f},
        {0.005f, 0.000f, -0.005f},
        {0.08f, 0.08f, 0.08f},
        {2.24f, 2.28f, 2.34f},
        {0.52f, 0.54f, 0.56f},
        {-0.02f, 0.00f, 0.02f},
        {0.95f, 0.94f, 0.92f},
        {1.08f, -0.05f, -0.03f, -0.04f, 1.08f, -0.04f, -0.02f, -0.05f, 1.07f},
        {0.13f, 0.54f, 0.95f},
        0.24f,
        {1.00f, 0.05f, 0.02f, 0.04f, 1.00f, 0.06f, 0.02f, 0.06f, 1.00f},
        0.20f
    },
    // 3: amber
    {
        false, 0.00f,
        {0.95f, 0.05f, 0.00f, 0.05f, 0.89f, 0.06f, 0.00f, 0.09f, 0.91f},
        {0.028f, 0.008f, -0.028f},
        {0.09f, 0.08f, 0.10f},
        {2.35f, 2.38f, 2.42f},
        {0.62f, 0.64f, 0.65f},
        {-0.02f, 0.00f, 0.03f},
        {1.15f, 1.10f, 1.02f},
        {1.14f, -0.08f, -0.06f, -0.06f, 1.13f, -0.07f, -0.04f, -0.07f, 1.11f},
        {0.15f, 0.58f, 1.02f},
        0.28f,
        {1.00f, 0.07f, 0.02f, 0.05f, 1.00f, 0.09f, 0.02f, 0.08f, 1.00f},
        0.34f
    },
    // 4: nocturne
    {
        false, 0.00f,
        {0.88f, 0.09f, 0.03f, 0.03f, 0.89f, 0.08f, 0.01f, 0.07f, 0.92f},
        {-0.035f, 0.000f, 0.045f},
        {0.08f, 0.08f, 0.09f},
        {2.28f, 2.32f, 2.36f},
        {0.58f, 0.60f, 0.62f},
        {0.01f, 0.00f, -0.02f},
        {1.08f, 1.04f, 0.96f},
        {1.12f, -0.07f, -0.05f, -0.05f, 1.12f, -0.07f, -0.04f, -0.06f, 1.10f},
        {0.13f, 0.52f, 0.94f},
        0.25f,
        {1.00f, 0.05f, 0.02f, 0.04f, 1.00f, 0.08f, 0.02f, 0.06f, 1.00f},
        0.42f
    },
    // 5: silver_mono
    {
        true, 0.00f,
        {0.30f, 0.58f, 0.12f, 0.30f, 0.58f, 0.12f, 0.30f, 0.58f, 0.12f},
        {0.00f, 0.00f, 0.00f},
        {0.10f, 0.10f, 0.10f},
        {2.40f, 2.40f, 2.40f},
        {0.66f, 0.66f, 0.66f},
        {0.00f, 0.00f, 0.00f},
        {1.15f, 1.15f, 1.15f},
        {1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f},
        {0.06f, 0.06f, 0.06f},
        0.00f,
        {1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f},
        0.48f
    }
};

const PrintStyleProfile kBuiltInPrints[3] = {
    // 0: balanced
    {
        1.72f,
        {1.04f, -0.02f, -0.02f, -0.02f, 1.04f, -0.02f, -0.01f, -0.02f, 1.03f},
        {0.000f, 0.000f, 0.000f},
        0.00f, 0.000f, 0.55f,
        {0.000f, 0.000f, 0.000f},
        {0.004f, 0.002f, -0.004f}
    },
    // 1: crisp
    {
        1.84f,
        {1.07f, -0.04f, -0.03f, -0.03f, 1.06f, -0.03f, -0.02f, -0.03f, 1.05f},
        {0.008f, 0.004f, -0.006f},
        0.00f, 0.001f, 0.52f,
        {-0.006f, 0.008f, 0.004f},
        {0.008f, 0.002f, -0.008f}
    },
    // 2: deep_print
    {
        2.02f,
        {1.10f, -0.06f, -0.04f, -0.04f, 1.08f, -0.04f, -0.03f, -0.04f, 1.07f},
        {0.012f, 0.002f, -0.010f},
        -0.01f, 0.000f, 0.48f,
        {0.003f, -0.002f, -0.004f},
        {0.010f, 0.004f, -0.008f}
    }
};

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

inline Vec3 blend_identity_mul(const float* m, float alpha, Vec3 v) {
    const float inv = 1.0f - alpha;
    return {
        (inv + alpha * m[0]) * v.r + (alpha * m[1]) * v.g + (alpha * m[2]) * v.b,
        (alpha * m[3]) * v.r + (inv + alpha * m[4]) * v.g + (alpha * m[5]) * v.b,
        (alpha * m[6]) * v.r + (alpha * m[7]) * v.g + (inv + alpha * m[8]) * v.b
    };
}

inline Vec3 eval_stock_noiseless(
    Vec3 eLin,
    const EmulsionStockProfile& stock,
    const float kHd[3],
    const float evShift[3],
    const float mDir[9],
    const float dyeCross[9]
) {
    float eArr[3] = {eLin.r, eLin.g, eLin.b};
    float dRaw[3];
    for (int i = 0; i < 3; ++i) {
        const float eLog = std::log10(std::max(eArr[i], 1e-6f) / 0.18f) + evShift[i];
        const float arg = std::clamp(kHd[i] * (eLog - stock.e0[i]), -40.0f, 40.0f);
        const float denom = std::pow(1.0f + stock.nu[i] * std::exp(-arg), 1.0f / stock.nu[i]);
        dRaw[i] = stock.d_min[i] + (stock.d_max[i] - stock.d_min[i]) / denom;
    }
    Vec3 delta0 = {
        std::max(0.0f, dRaw[0] - stock.d_min[0]),
        std::max(0.0f, dRaw[1] - stock.d_min[1]),
        std::max(0.0f, dRaw[2] - stock.d_min[2])
    };
    Vec3 deltaDir = mul_row_major(mDir, delta0);
    float dDirArr[3] = {std::max(0.0f, deltaDir.r), std::max(0.0f, deltaDir.g), std::max(0.0f, deltaDir.b)};
    Vec3 dNeg = {};
    float* dNegPtr[3] = {&dNeg.r, &dNeg.g, &dNeg.b};
    for (int i = 0; i < 3; ++i) {
        const float u = std::clamp(dDirArr[i] / (stock.d_max[i] - stock.d_min[i]), 0.0f, 1.0f);
        *dNegPtr[i] = stock.d_min[i] + dDirArr[i] + stock.d_mask[i] * (1.0f - stock.mask_consume * u);
    }
    return mul_row_major(dyeCross, dNeg);
}

inline float hash_norm(int x, int y, int channel) {
    uint32_t h = (static_cast<uint32_t>(x) * 1597334677U) ^
                 (static_cast<uint32_t>(y) * 3812015801U) ^
                 (static_cast<uint32_t>(channel) * 2798796415U);
    h = (h ^ (h >> 16)) * 0x85ebca6bU;
    h = (h ^ (h >> 13)) * 0xc2b2ae35U;
    h = h ^ (h >> 16);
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
    if (targetLog > 0 && !hasLut) {
        return false;
    }
    if (hasLut && colorEngineMode == COLOR_ENGINE_DIGITAL_FILM_NO_LUT_OPTICS) {
        return false;
    }
    return true;
}

DigitalFilmResolvedRuntime resolveDigitalFilmRuntime(const DigitalFilmRecipeNative& recipe) {
    const int eIdx = std::clamp(recipe.emulsionIndex, 0, 5);
    const int pIdx = std::clamp(recipe.printStyleIndex, 0, 2);
    const EmulsionStockProfile& stock = kBuiltInEmulsions[eIdx];
    const PrintStyleProfile& print = kBuiltInPrints[pIdx];

    DigitalFilmResolvedRuntime rt;
    row_norm_3x3(stock.m_sens, rt.m_sens);
    row_norm_3x3(stock.m_dir, rt.m_dir);
    row_norm_3x3(stock.dye_cross, rt.dye_cross);
    row_norm_3x3(print.m_print, rt.m_print);

    const float ratingTotalEv = stock.base_rating_ev + recipe.exposureRatingEv;
    const float push = recipe.developmentPush;
    for (int i = 0; i < 3; ++i) {
        rt.d_min[i] = stock.d_min[i];
        rt.d_max[i] = stock.d_max[i];
        rt.e0[i] = stock.e0[i];
        rt.nu[i] = stock.nu[i];
        rt.d_mask[i] = stock.d_mask[i];
        rt.ev_shift_eff[i] = stock.ev_shift[i] + ratingTotalEv * kLog10_2;

        const float gammaEff = stock.gamma[i] * (1.0f + 0.12f * push);
        const float span = stock.d_max[i] - stock.d_min[i];
        const float factor = std::pow(1.0f + stock.nu[i], -1.0f / stock.nu[i] - 1.0f);
        rt.k_hd[i] = gammaEff / (span * factor);
    }
    rt.mask_consume = stock.mask_consume;

    const float zeroShift[3] = {0.0f, 0.0f, 0.0f};
    const Vec3 dSeenBase = eval_stock_noiseless({1e-6f, 1e-6f, 1e-6f}, stock, rt.k_hd, rt.ev_shift_eff, rt.m_dir, rt.dye_cross);
    const Vec3 dSeenMid18 = eval_stock_noiseless({0.18f, 0.18f, 0.18f}, stock, rt.k_hd, zeroShift, rt.m_dir, rt.dye_cross);

    rt.d_seen_base[0] = dSeenBase.r;
    rt.d_seen_base[1] = dSeenBase.g;
    rt.d_seen_base[2] = dSeenBase.b;

    rt.d_seen_mid18[0] = dSeenMid18.r;
    rt.d_seen_mid18[1] = dSeenMid18.g;
    rt.d_seen_mid18[2] = dSeenMid18.b;

    const float targetBaseLin[3] = {
        stock.mono ? 0.74f : 0.506f,
        stock.mono ? 0.74f : 0.095f,
        stock.mono ? 0.74f : 0.0196f
    };
    for (int i = 0; i < 3; ++i) {
        rt.d_anchor_neg[i] = rt.d_seen_base[i] + std::log10(targetBaseLin[i]);
    }

    rt.gamma_print_eff = std::clamp(print.gamma_print * (1.0f + recipe.contrastOffset), 1.10f, 2.60f);
    if (stock.mono) {
        rt.printer_lights[0] = rt.printer_lights[1] = rt.printer_lights[2] = 0.0f;
        rt.shadow_tint[0] = rt.shadow_tint[1] = rt.shadow_tint[2] = 0.0f;
        rt.highlight_tint[0] = rt.highlight_tint[1] = rt.highlight_tint[2] = 0.0f;
    } else {
        rt.printer_lights[0] = print.default_printer_lights[0] + recipe.printerLightR;
        rt.printer_lights[1] = print.default_printer_lights[1] + recipe.printerLightG;
        rt.printer_lights[2] = print.default_printer_lights[2] + recipe.printerLightB;
        for (int i = 0; i < 3; ++i) {
            rt.shadow_tint[i] = print.shadow_tint[i];
            rt.highlight_tint[i] = print.highlight_tint[i];
        }
    }

    rt.density_offset = print.density_offset + recipe.densityOffset;
    rt.black_lift = print.black_lift;
    rt.shoulder_softness = print.shoulder_softness;
    rt.mono = stock.mono;
    rt.view_mode = recipe.viewMode;
    rt.grain_eff = std::clamp(stock.base_grain * recipe.grainScale * (1.0f + 0.25f * std::max(push, 0.0f)), 0.0f, 1.0f);
    rt.glow = recipe.glow;
    rt.halation = recipe.halation;
    rt.ca_strength = recipe.caStrength;
    rt.edge_softness = recipe.edgeSoftness;
    rt.vignette = recipe.vignette;
    rt.auto_metering = recipe.autoMetering;
    rt.print_style_index = pIdx;
    return rt;
}

DigitalFilmResolvedRuntime resolveLutOpticalFinishRuntime() {
    DigitalFilmResolvedRuntime rt = resolveDigitalFilmRuntime(DigitalFilmRecipeNative::defaultRecipe());
    rt.mono = false;
    rt.grain_eff = 0.18f;
    rt.glow = 0.14f;
    rt.halation = 0.06f;
    rt.ca_strength = 0.10f;
    rt.edge_softness = 0.08f;
    rt.vignette = 0.12f;
    rt.auto_metering = false;
    return rt;
}

AutoMeterAdjustment computeSceneKeyAutoMeter(
    const Vec3* rec2020Samples,
    int sampleCount,
    const DigitalFilmResolvedRuntime& rt
) {
    AutoMeterAdjustment adj;
    if (!rec2020Samples || sampleCount <= 0) {
        return adj;
    }

    const float expStrength = (rt.print_style_index == 2) ? 0.18f : 0.24f;
    const float balStrength = (rt.print_style_index == 2) ? 0.10f : 0.14f;

    std::vector<float> lumaList(sampleCount);
    std::vector<float> rList(sampleCount);
    std::vector<float> gList(sampleCount);
    std::vector<float> bList(sampleCount);

    for (int idx = 0; idx < sampleCount; ++idx) {
        const Vec3 s = {
            std::max(0.0f, rec2020Samples[idx].r),
            std::max(0.0f, rec2020Samples[idx].g),
            std::max(0.0f, rec2020Samples[idx].b)
        };
        const Vec3 eLin = mul_row_major(rt.m_sens, s);
        const float eArr[3] = {eLin.r, eLin.g, eLin.b};
        float dRaw[3];
        for (int i = 0; i < 3; ++i) {
            const float eLog = std::log10(std::max(eArr[i], 1e-6f) / 0.18f) + rt.ev_shift_eff[i];
            const float arg = std::clamp(rt.k_hd[i] * (eLog - rt.e0[i]), -40.0f, 40.0f);
            const float denom = std::pow(1.0f + rt.nu[i] * std::exp(-arg), 1.0f / rt.nu[i]);
            dRaw[i] = rt.d_min[i] + (rt.d_max[i] - rt.d_min[i]) / denom;
        }
        const Vec3 delta0 = {
            std::max(0.0f, dRaw[0] - rt.d_min[0]),
            std::max(0.0f, dRaw[1] - rt.d_min[1]),
            std::max(0.0f, dRaw[2] - rt.d_min[2])
        };
        const Vec3 deltaDir = mul_row_major(rt.m_dir, delta0);
        const float dDirArr[3] = {std::max(0.0f, deltaDir.r), std::max(0.0f, deltaDir.g), std::max(0.0f, deltaDir.b)};
        Vec3 dNeg = {};
        float* dNegPtr[3] = {&dNeg.r, &dNeg.g, &dNeg.b};
        for (int i = 0; i < 3; ++i) {
            const float u = std::clamp(dDirArr[i] / (rt.d_max[i] - rt.d_min[i]), 0.0f, 1.0f);
            *dNegPtr[i] = rt.d_min[i] + dDirArr[i] + rt.d_mask[i] * (1.0f - rt.mask_consume * u);
        }
        const Vec3 dSeen = mul_row_major(rt.dye_cross, dNeg);
        const float dRelR = (dSeen.r - rt.d_seen_base[0]) - (rt.d_seen_mid18[0] - rt.d_seen_base[0]);
        const float dRelG = (dSeen.g - rt.d_seen_base[1]) - (rt.d_seen_mid18[1] - rt.d_seen_base[1]);
        const float dRelB = (dSeen.b - rt.d_seen_base[2]) - (rt.d_seen_mid18[2] - rt.d_seen_base[2]);
        rList[idx] = dRelR;
        gList[idx] = dRelG;
        bList[idx] = dRelB;
        lumaList[idx] = 0.2126f * dRelR + 0.7152f * dRelG + 0.0722f * dRelB;
    }

    const int mid = sampleCount / 2;
    std::nth_element(lumaList.begin(), lumaList.begin() + mid, lumaList.end());
    std::nth_element(rList.begin(), rList.begin() + mid, rList.end());
    std::nth_element(gList.begin(), gList.begin() + mid, gList.end());
    std::nth_element(bList.begin(), bList.begin() + mid, bList.end());

    const float medD = lumaList[mid];
    if (medD < -0.22f) {
        adj.density_offset = std::clamp(-medD * expStrength * 0.20f, 0.0f, 0.04f);
    } else {
        adj.density_offset = std::clamp(-medD * expStrength, -0.10f, 0.08f);
    }

    if (!rt.mono) {
        const float meanRgb = (rList[mid] + gList[mid] + bList[mid]) / 3.0f;
        adj.balance_r = std::clamp(-(rList[mid] - meanRgb) * balStrength, -0.05f, 0.05f);
        adj.balance_g = std::clamp(-(gList[mid] - meanRgb) * balStrength, -0.05f, 0.05f);
        adj.balance_b = std::clamp(-(bList[mid] - meanRgb) * balStrength, -0.05f, 0.05f);
    }
    return adj;
}

void generateTileableBlueNoise128(uint8_t out[128 * 128]) {
    constexpr int N = 128;
    std::vector<float> cur(N * N);
    std::vector<float> next(N * N);
    uint32_t state = 0x9E3779B9U;
    for (int i = 0; i < N * N; ++i) {
        state ^= (state << 13);
        state ^= (state >> 17);
        state ^= (state << 5);
        const float u = static_cast<float>(state >> 8) / 16777216.0f;
        cur[i] = u * 2.0f - 1.0f;
    }
    for (int pass = 0; pass < 2; ++pass) {
        for (int y = 0; y < N; ++y) {
            const int ym = (y - 1 + N) & 127;
            const int yp = (y + 1) & 127;
            for (int x = 0; x < N; ++x) {
                const int xm = (x - 1 + N) & 127;
                const int xp = (x + 1) & 127;
                const float avg = (
                    cur[ym * N + xm] + cur[ym * N + x] + cur[ym * N + xp] +
                    cur[y  * N + xm] + cur[y  * N + x] + cur[y  * N + xp] +
                    cur[yp * N + xm] + cur[yp * N + x] + cur[yp * N + xp]
                ) / 9.0f;
                next[y * N + x] = cur[y * N + x] - avg;
            }
        }
        cur.swap(next);
    }
    double sumSq = 0.0;
    for (float v : cur) sumSq += static_cast<double>(v) * v;
    const float stdDev = std::max(1e-6f, static_cast<float>(std::sqrt(sumSq / static_cast<double>(N * N))));
    for (int i = 0; i < N * N; ++i) {
        const float norm = std::clamp(cur[i] / (stdDev * 2.6f), -1.0f, 1.0f);
        const int val = static_cast<int>((norm * 0.5f + 0.5f) * 255.0f + 0.5f);
        out[i] = static_cast<uint8_t>(std::clamp(val, 0, 255));
    }
}

Vec3 applyDigitalFilmCoreRec2020(Vec3 linearRec2020, const DigitalFilmResolvedRuntime& rt) {
    Vec3 clampedIn = {
        std::max(0.0f, linearRec2020.r),
        std::max(0.0f, linearRec2020.g),
        std::max(0.0f, linearRec2020.b)
    };
    Vec3 eLin = mul_row_major(rt.m_sens, clampedIn);
    float eArr[3] = {eLin.r, eLin.g, eLin.b};
    float dRaw[3];
    for (int i = 0; i < 3; ++i) {
        const float eLog = std::log10(std::max(eArr[i], 1e-6f) / 0.18f) + rt.ev_shift_eff[i];
        const float arg = std::clamp(rt.k_hd[i] * (eLog - rt.e0[i]), -40.0f, 40.0f);
        const float denom = std::pow(1.0f + rt.nu[i] * std::exp(-arg), 1.0f / rt.nu[i]);
        dRaw[i] = rt.d_min[i] + (rt.d_max[i] - rt.d_min[i]) / denom;
    }

    Vec3 delta0 = {
        std::max(0.0f, dRaw[0] - rt.d_min[0]),
        std::max(0.0f, dRaw[1] - rt.d_min[1]),
        std::max(0.0f, dRaw[2] - rt.d_min[2])
    };
    Vec3 deltaDir = mul_row_major(rt.m_dir, delta0);
    float dDirArr[3] = {std::max(0.0f, deltaDir.r), std::max(0.0f, deltaDir.g), std::max(0.0f, deltaDir.b)};
    Vec3 dNeg = {};
    float* dNegPtr[3] = {&dNeg.r, &dNeg.g, &dNeg.b};
    for (int i = 0; i < 3; ++i) {
        const float u = std::clamp(dDirArr[i] / (rt.d_max[i] - rt.d_min[i]), 0.0f, 1.0f);
        *dNegPtr[i] = rt.d_min[i] + dDirArr[i] + rt.d_mask[i] * (1.0f - rt.mask_consume * u);
    }

    Vec3 dSeen = mul_row_major(rt.dye_cross, dNeg);
    float dSeenArr[3] = {dSeen.r, dSeen.g, dSeen.b};

    if (rt.view_mode == DIGITAL_FILM_VIEW_NEGATIVE) {
        float tView[3];
        for (int i = 0; i < 3; ++i) {
            const float expArg = std::clamp(-(dSeenArr[i] - rt.d_anchor_neg[i]), -4.0f, 1.0f);
            tView[i] = std::clamp(std::exp(expArg * kLn10), 0.0f, 1.0f);
        }
        return {
            linear_to_srgb_f(tView[0]),
            linear_to_srgb_f(tView[1]),
            linear_to_srgb_f(tView[2])
        };
    }

    float ePrintArr[3];
    for (int i = 0; i < 3; ++i) {
        const float dRel = (dSeenArr[i] - rt.d_seen_base[i]) - (rt.d_seen_mid18[i] - rt.d_seen_base[i]) +
                           rt.printer_lights[i] + rt.density_offset;
        const float expArg = std::clamp(rt.gamma_print_eff * dRel, -3.5f, 3.5f);
        ePrintArr[i] = 0.18f * std::exp(expArg * kLn10);
    }

    Vec3 rgb709;
    if (!rt.mono) {
        Vec3 print2020 = mul_row_major(rt.m_print, {ePrintArr[0], ePrintArr[1], ePrintArr[2]});
        print2020.r = std::max(0.0f, print2020.r);
        print2020.g = std::max(0.0f, print2020.g);
        print2020.b = std::max(0.0f, print2020.b);
        rgb709 = mul_row_major(kM2020To709, print2020);
        rgb709.r = std::max(0.0f, rgb709.r);
        rgb709.g = std::max(0.0f, rgb709.g);
        rgb709.b = std::max(0.0f, rgb709.b);
    } else {
        rgb709 = {ePrintArr[0], ePrintArr[1], ePrintArr[2]};
    }

    const float alpha = 0.40f + 0.45f * rt.shoulder_softness;
    Vec3 v = blend_identity_mul(kAgxInset, alpha, rgb709);
    const float p_s = 2.05f - 0.45f * rt.shoulder_softness;
    constexpr float p_t = 1.65f;
    constexpr float kY0 = 0.461f;
    constexpr float s = 0.175f;

    auto hd_print = [&](float val) -> float {
        const float t = std::log(std::max(val, 1e-6f) / 0.18f) / kLn2;
        if (t >= 0.0f) {
            const float u = (s * t) / (1.0f - kY0);
            return std::clamp(kY0 + (1.0f - kY0) * (u / std::pow(1.0f + std::pow(u, p_s), 1.0f / p_s)), 0.0f, 1.0f);
        } else {
            const float u = (s * (-t)) / kY0;
            return std::clamp(kY0 - kY0 * (u / std::pow(1.0f + std::pow(u, p_t), 1.0f / p_t)), 0.0f, 1.0f);
        }
    };

    Vec3 yLin = {
        srgb_to_linear_f(hd_print(v.r)),
        srgb_to_linear_f(hd_print(v.g)),
        srgb_to_linear_f(hd_print(v.b))
    };
    Vec3 outLin = blend_identity_mul(kAgxOutset, alpha * 0.90f, yLin);
    const float peak = std::max({outLin.r, outLin.g, outLin.b});
    if (peak > 1.0f) {
        const float invPeak = 1.0f / peak;
        outLin.r *= invPeak;
        outLin.g *= invPeak;
        outLin.b *= invPeak;
    }

    Vec3 outSrgb = {
        linear_to_srgb_f(std::clamp(outLin.r, 0.0f, 1.0f)),
        linear_to_srgb_f(std::clamp(outLin.g, 0.0f, 1.0f)),
        linear_to_srgb_f(std::clamp(outLin.b, 0.0f, 1.0f))
    };

    if (!rt.mono) {
        const float luma = 0.2126f * outSrgb.r + 0.7152f * outSrgb.g + 0.0722f * outSrgb.b;
        const float wSh = 4.0f * (1.0f - luma) * (1.0f - luma) * luma;
        const float wHi = 4.0f * luma * luma * (1.0f - luma);
        outSrgb.r = std::clamp(outSrgb.r + wSh * rt.shadow_tint[0] + wHi * rt.highlight_tint[0], 0.0f, 1.0f);
        outSrgb.g = std::clamp(outSrgb.g + wSh * rt.shadow_tint[1] + wHi * rt.highlight_tint[1], 0.0f, 1.0f);
        outSrgb.b = std::clamp(outSrgb.b + wSh * rt.shadow_tint[2] + wHi * rt.highlight_tint[2], 0.0f, 1.0f);
    }

    if (rt.black_lift > 0.0f) {
        outSrgb.r = std::clamp(rt.black_lift + (1.0f - rt.black_lift) * outSrgb.r, 0.0f, 1.0f);
        outSrgb.g = std::clamp(rt.black_lift + (1.0f - rt.black_lift) * outSrgb.g, 0.0f, 1.0f);
        outSrgb.b = std::clamp(rt.black_lift + (1.0f - rt.black_lift) * outSrgb.b, 0.0f, 1.0f);
    }

    return outSrgb;
}

Vec3 applyDigitalFilmNeutralLutBase(Vec3 linearRec709) {
    Vec3 c = {
        std::max(0.0f, linearRec709.r),
        std::max(0.0f, linearRec709.g),
        std::max(0.0f, linearRec709.b)
    };

    constexpr float alpha = 0.45f + 0.55f * 0.62f;
    Vec3 v = blend_identity_mul(kAgxInset, alpha, c);
    v.r = std::max(v.r, 1e-6f);
    v.g = std::max(v.g, 1e-6f);
    v.b = std::max(v.b, 1e-6f);

    constexpr float kY0 = 0.461f;
    constexpr float s = 0.175f;
    constexpr float p_s = 2.15f - 0.55f * 0.62f;
    constexpr float p_t = 1.45f + 1.05f * 0.15f;

    auto hd_curve = [&](float val) -> float {
        const float t = std::log2(val / 0.18f);
        if (t >= 0.0f) {
            const float uHi = (s * t) / (1.0f - kY0);
            return std::clamp(kY0 + (1.0f - kY0) * (uHi / std::pow(1.0f + std::pow(uHi, p_s), 1.0f / p_s)), 0.0f, 1.0f);
        } else {
            const float uLo = (s * (-t)) / kY0;
            return std::clamp(kY0 - kY0 * (uLo / std::pow(1.0f + std::pow(uLo, p_t), 1.0f / p_t)), 0.0f, 1.0f);
        }
    };

    Vec3 y = {hd_curve(v.r), hd_curve(v.g), hd_curve(v.b)};
    Vec3 yLin = {srgb_to_linear_f(y.r), srgb_to_linear_f(y.g), srgb_to_linear_f(y.b)};
    Vec3 outLin = blend_identity_mul(kAgxOutset, alpha * 0.90f, yLin);
    const float peak = std::max({outLin.r, outLin.g, outLin.b});
    if (peak > 1.0f) {
        const float invPeak = 1.0f / peak;
        outLin.r *= invPeak;
        outLin.g *= invPeak;
        outLin.b *= invPeak;
    }
    return {
        linear_to_srgb_f(std::clamp(outLin.r, 0.0f, 1.0f)),
        linear_to_srgb_f(std::clamp(outLin.g, 0.0f, 1.0f)),
        linear_to_srgb_f(std::clamp(outLin.b, 0.0f, 1.0f))
    };
}

Vec3 applyDigitalFilmGrain(Vec3 srgb, int x, int y, const DigitalFilmResolvedRuntime& rt) {
    if (rt.grain_eff <= 0.0f) return srgb;
    const float luma = 0.2126f * srgb.r + 0.7152f * srgb.g + 0.0722f * srgb.b;
    const float env = std::pow(std::clamp(4.0f * luma * (1.0f - luma), 0.0f, 1.0f), 0.75f);
    const float amp = 0.030f * rt.grain_eff * env;
    if (amp <= 1e-6f) return srgb;

    const float ln = smooth_lattice_noise(x, y, 0);
    if (rt.mono) {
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
