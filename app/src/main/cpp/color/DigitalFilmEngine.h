#pragma once

#include "../ColorPipe.h"

namespace darkbag {
namespace color {

/**
 * Pure-domain Digital Film physical recipe descriptor (CPU/GPU parity).
 */
struct DigitalFilmParams {
    float density = 0.42f;
    float separation = 0.34f;
    float contrast = 0.16f;
    float toe = 0.35f;
    float shoulder = 0.50f;
    float glow = 0.16f;
    float halation = 0.05f;
    float grain = 0.10f;
    float shadowBalance = 0.0f;
    float highlightBalance = 0.0f;
    bool mono = false;
    float monoWeightR = 0.34f;
    float monoWeightG = 0.54f;
    float monoWeightB = 0.12f;

    static DigitalFilmParams defaultBalanced() {
        return DigitalFilmParams{};
    }

    static DigitalFilmParams neutralLutBase() {
        DigitalFilmParams p;
        p.density = 0.12f;
        p.separation = 0.10f;
        p.contrast = 0.0f;
        p.toe = 0.15f;
        p.shoulder = 0.62f;
        p.glow = 0.0f;
        p.halation = 0.0f;
        p.grain = 0.0f;
        return p;
    }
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
 * - Non-Digital-Film engines (0..3) never apply Digital Film optical finish.
 * - Flat un-LUTted Log capture (targetLog > 0 && !hasLut) bypasses glow/halation/grain.
 * - When a 3D LUT is attached, mode 5 (COLOR_ENGINE_DIGITAL_FILM_NO_LUT_OPTICS) disables optical finish.
 */
bool shouldApplyDigitalFilmOpticalFinish(int targetLog, bool hasLut, int colorEngineMode);

/**
 * Stages 2-5 of the Digital Film pipeline (DIR separation -> skin-protected subtractive
 * dye density -> 18%-gray-anchored AgX H-D curve -> subtle split-tone).
 * Input: linear Rec.709 RGB. Output: sRGB [0, 1] (do NOT apply sRGB OETF again).
 */
Vec3 applyDigitalFilmCore(Vec3 linearRgb, const DigitalFilmParams& p);

/**
 * Stage 6: Density-aware organic micro-grain in sRGB [0, 1].
 */
Vec3 applyDigitalFilmGrain(Vec3 srgb, int x, int y, const DigitalFilmParams& p);

} // namespace color
} // namespace darkbag
