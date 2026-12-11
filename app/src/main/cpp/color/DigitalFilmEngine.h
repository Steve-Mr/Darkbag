#pragma once

#include "../ColorPipe.h"

namespace darkbag {
namespace color {

enum DigitalFilmViewMode {
    DIGITAL_FILM_VIEW_POSITIVE = 0,
    DIGITAL_FILM_VIEW_NEGATIVE = 1,
    DIGITAL_FILM_VIEW_SPLIT_CURTAIN = 2
};

/**
 * Compact 18-float wire descriptor for DigitalFilmRecipe (schemaVersion = 2).
 */
struct DigitalFilmRecipeNative {
    int schemaVersion = 2;
    int emulsionIndex = 0;       // 0..5
    int printStyleIndex = 0;     // 0..2
    int viewMode = 0;            // 0=POSITIVE, 1=NEGATIVE, 2=SPLIT_CURTAIN
    float exposureRatingEv = 0.0f;
    float developmentPush = 0.0f;
    float grainScale = 1.0f;
    bool autoMetering = true;
    float densityOffset = 0.0f;
    float printerLightR = 0.0f;
    float printerLightG = 0.0f;
    float printerLightB = 0.0f;
    float contrastOffset = 0.0f;
    float caStrength = 0.16f;
    float edgeSoftness = 0.12f;
    float vignette = 0.20f;
    float glow = 0.16f;
    float halation = 0.10f;

    static constexpr int kFloatArraySize = 18;

    static DigitalFilmRecipeNative defaultRecipe() {
        return DigitalFilmRecipeNative{};
    }

    static DigitalFilmRecipeNative fromFloatArray(const float* arr, int len) {
        if (!arr || len < kFloatArraySize) {
            return defaultRecipe();
        }
        auto clampF = [](float v, float lo, float hi) -> float {
            return v < lo ? lo : (v > hi ? hi : v);
        };
        auto clampI = [](int v, int lo, int hi) -> int {
            return v < lo ? lo : (v > hi ? hi : v);
        };
        DigitalFilmRecipeNative r;
        r.schemaVersion = 2;
        r.emulsionIndex = clampI(static_cast<int>(arr[1] + 0.5f), 0, 5);
        r.printStyleIndex = clampI(static_cast<int>(arr[2] + 0.5f), 0, 2);
        r.viewMode = clampI(static_cast<int>(arr[3] + 0.5f), 0, 2);
        r.exposureRatingEv = clampF(arr[4], -1.0f, 2.0f);
        r.developmentPush = clampF(arr[5], -1.0f, 2.0f);
        r.grainScale = clampF(arr[6], 0.0f, 2.0f);
        r.autoMetering = arr[7] >= 0.5f;
        r.densityOffset = clampF(arr[8], -0.35f, 0.35f);
        r.printerLightR = clampF(arr[9], -0.20f, 0.20f);
        r.printerLightG = clampF(arr[10], -0.20f, 0.20f);
        r.printerLightB = clampF(arr[11], -0.20f, 0.20f);
        r.contrastOffset = clampF(arr[12], -0.30f, 0.30f);
        r.caStrength = clampF(arr[13], 0.0f, 1.0f);
        r.edgeSoftness = clampF(arr[14], 0.0f, 1.0f);
        r.vignette = clampF(arr[15], 0.0f, 1.0f);
        r.glow = clampF(arr[16], 0.0f, 1.0f);
        r.halation = clampF(arr[17], 0.0f, 1.0f);
        return r;
    }
};

/**
 * Per-frame precomputed physical runtime (CPU/GPU parity).
 * Matrices are stored row-major in C++ and uploaded with GL_TRUE transpose on GPU.
 */
struct DigitalFilmResolvedRuntime {
    float m_sens[9];
    float m_dir[9];
    float dye_cross[9];
    float m_print[9];
    float d_min[3];
    float d_max[3];
    float k_hd[3];
    float e0[3];
    float nu[3];
    float ev_shift_eff[3];
    float d_mask[3];
    float mask_consume = 0.25f;
    float d_seen_base[3];
    float d_seen_mid18[3];
    float d_anchor_neg[3];
    float gamma_print_eff = 1.72f;
    float printer_lights[3];
    float density_offset = 0.0f;
    float black_lift = 0.0f;
    float shoulder_softness = 0.55f;
    float shadow_tint[3];
    float highlight_tint[3];
    bool mono = false;
    int view_mode = DIGITAL_FILM_VIEW_POSITIVE;
    float grain_eff = 0.26f;
    float glow = 0.18f;
    float halation = 0.14f;
    float ca_strength = 0.16f;
    float edge_softness = 0.12f;
    float vignette = 0.20f;
    bool auto_metering = true;
    int print_style_index = 0;
};

struct AutoMeterAdjustment {
    float density_offset = 0.0f;
    float balance_r = 0.0f;
    float balance_g = 0.0f;
    float balance_b = 0.0f;
};

/**
 * Returns true if the given engine mode belongs to the Digital Film family (4 or 5).
 */
inline bool isDigitalFilmEngine(int colorEngineMode) {
    return colorEngineMode == COLOR_ENGINE_DIGITAL_FILM ||
           colorEngineMode == COLOR_ENGINE_DIGITAL_FILM_NO_LUT_OPTICS;
}

/**
 * Layer 2 Optical Finish activation gate.
 */
bool shouldApplyDigitalFilmOpticalFinish(int targetLog, bool hasLut, int colorEngineMode);

/**
 * Resolve calibrated emulsion + print profiles and precompute frame invariants once per frame.
 */
DigitalFilmResolvedRuntime resolveDigitalFilmRuntime(const DigitalFilmRecipeNative& recipe);

/**
 * Decoupled neutral Layer-2 optical finish for 3D LUT Mode 4 (never inherits Digital Film stock).
 */
DigitalFilmResolvedRuntime resolveLutOpticalFinishRuntime();

/**
 * Scene-key-aware auto-metering from a ~64x64 linear Rec.2020 thumbnail.
 */
AutoMeterAdjustment computeSceneKeyAutoMeter(
    const Vec3* rec2020Samples,
    int sampleCount,
    const DigitalFilmResolvedRuntime& rt
);

/**
 * Deterministic 128x128 tileable high-pass Blue Noise texture (0..255 centered at 128).
 */
void generateTileableBlueNoise128(uint8_t out[128 * 128]);

/**
 * Two-stage Digital Negative -> Darkroom Print core operating in Linear Rec.2020.
 * Returns sRGB [0, 1] (or light-table negative sRGB when view_mode == DIGITAL_FILM_VIEW_NEGATIVE).
 */
Vec3 applyDigitalFilmCoreRec2020(Vec3 linearRec2020, const DigitalFilmResolvedRuntime& rt);

/**
 * Neutral filmic highlight rolloff base in Linear Rec.709 for Rec.709 Creative 3D LUTs.
 * Returns sRGB [0, 1].
 */
Vec3 applyDigitalFilmNeutralLutBase(Vec3 linearRec709);

/**
 * Stage 6: Density-aware organic micro-grain in sRGB [0, 1].
 */
Vec3 applyDigitalFilmGrain(Vec3 srgb, int x, int y, const DigitalFilmResolvedRuntime& rt);

} // namespace color
} // namespace darkbag
