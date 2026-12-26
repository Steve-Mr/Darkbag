#pragma once

#include <cmath>
#include <algorithm>
#include <cstring>
#include <cstdint>
#include "color/WhiteBalanceEngine.h"

namespace darkbag {
namespace rawvideo {

struct RawVideoGradingParams {
    int targetLog = -1;
    int colorEngineMode = 0;
    bool tonePostLut = false;
    float exposure = 0.0f;
    float contrast = 0.0f;
    float saturation = 0.0f;
    float highlights = 0.0f;
    float shadows = 0.0f;
    float whites = 0.0f;
    float blacks = 0.0f;
    int wbMode = 0;
    float wbTempOffset = 0.0f;
    float wbTintOffset = 0.0f;
    float wbManualTempK = 5500.0f;
    float filmParams[8] = {0.0f, 1.0f, 0.0f, 1.0f, 1.0f, 0.0f, 0.0f, 0.0f};
    bool hasFilmParams = false;
};

inline RawVideoGradingParams parseGradingParams(
    int targetLog,
    const float* gradingArr,
    int gradingLen,
    const float* filmArr,
    int filmLen,
    float legacyExposure,
    float legacyContrast,
    float legacySaturation
) {
    RawVideoGradingParams g;
    g.targetLog = targetLog;
    if (gradingArr && gradingLen >= 13) {
        g.colorEngineMode = static_cast<int>(std::lround(gradingArr[0]));
        g.tonePostLut = gradingArr[1] > 0.5f;
        g.exposure = gradingArr[2];
        g.contrast = gradingArr[3];
        g.saturation = gradingArr[4];
        g.highlights = gradingArr[5];
        g.shadows = gradingArr[6];
        g.whites = gradingArr[7];
        g.blacks = gradingArr[8];
        g.wbMode = static_cast<int>(std::lround(gradingArr[9]));
        g.wbTempOffset = gradingArr[10];
        g.wbTintOffset = gradingArr[11];
        g.wbManualTempK = gradingArr[12] > 100.0f ? gradingArr[12] : 5500.0f;
    } else {
        g.exposure = legacyExposure;
        g.contrast = legacyContrast;
        g.saturation = legacySaturation;
    }
    if (filmArr && filmLen > 0) {
        const int copyCount = std::min(filmLen, 8);
        for (int i = 0; i < copyCount; ++i) {
            g.filmParams[i] = filmArr[i];
        }
        g.hasFilmParams = true;
    }
    return g;
}

inline bool isNonZeroMatrix(const float* m) {
    if (!m) return false;
    for (int i = 0; i < 9; ++i) {
        if (std::fabs(m[i]) > 1e-6f) return true;
    }
    return false;
}

inline void rowMajorToColMajor(const float rowMajor[9], float colMajor[9]) {
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            colMajor[c * 3 + r] = rowMajor[r * 3 + c];
        }
    }
}

inline void mul3x3(const float a[9], const float b[9], float out[9]) {
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            out[r * 3 + c] =
                a[r * 3 + 0] * b[0 * 3 + c] +
                a[r * 3 + 1] * b[1 * 3 + c] +
                a[r * 3 + 2] * b[2 * 3 + c];
        }
    }
}

/**
 * Computes the sRGB(D65) -> Target Wide Gamut linear matrix matching ColorPipe.cpp / LutGlShaderPipeline.kt.
 * targetLog: 1=LogC3(AWG), 2/3/4/8/9/10/11/12=Rec2020, 5/6=S-Gamut3.Cine, 7=V-Gamut, <=0=Identity.
 */
inline void getWideGamutMatrixForLog(
    int targetLog,
    float outRowMajor[9],
    float outColMajor[9] = nullptr
) {
    static constexpr float M_sRGB_D65_to_XYZ[9] = {
        0.41239080f, 0.35758434f, 0.18048079f,
        0.21263901f, 0.71516868f, 0.07219232f,
        0.01933082f, 0.11919478f, 0.95053215f
    };
    static constexpr float M_XYZ_to_AWG_D65[9] = {
        1.78906555f, -0.48253386f, -0.20007579f,
        -0.63984866f, 1.39639996f,  0.19443229f,
        -0.04153155f, 0.08233537f,  0.87886848f
    };
    static constexpr float M_XYZ_to_Rec2020_D65[9] = {
        1.71665119f, -0.35567078f, -0.25336628f,
        -0.66668435f, 1.61648124f,  0.01576855f,
         0.01763986f,-0.04277061f,  0.94210312f
    };
    static constexpr float M_XYZ_to_SGamut3Cine_D65[9] = {
        1.84677897f, -0.52598612f, -0.21054521f,
        -0.44415326f, 1.25944290f,  0.14939997f,
         0.04085542f, 0.01564089f,  0.86820725f
    };
    static constexpr float M_XYZ_to_VGamut_D65[9] = {
        1.59387222f, -0.31417914f, -0.18431177f,
        -0.51815173f, 1.35539124f,  0.12587867f,
         0.01117945f, 0.00319413f,  0.90553536f
    };

    float result[9] = {1,0,0, 0,1,0, 0,0,1};
    switch (targetLog) {
        case 1:
            mul3x3(M_XYZ_to_AWG_D65, M_sRGB_D65_to_XYZ, result);
            break;
        case 2: case 3: case 4:
        case 8: case 9: case 10: case 11: case 12:
            mul3x3(M_XYZ_to_Rec2020_D65, M_sRGB_D65_to_XYZ, result);
            break;
        case 5: case 6:
            mul3x3(M_XYZ_to_SGamut3Cine_D65, M_sRGB_D65_to_XYZ, result);
            break;
        case 7:
            mul3x3(M_XYZ_to_VGamut_D65, M_sRGB_D65_to_XYZ, result);
            break;
        default:
            break;
    }
    if (outRowMajor) {
        std::copy(result, result + 9, outRowMajor);
    }
    if (outColMajor) {
        rowMajorToColMajor(result, outColMajor);
    }
}

/**
 * Computes an adaptive 3x3 color matrix based on DNG ForwardMatrix1 / ForwardMatrix2
 * (or ColorMatrix1 / ColorMatrix2 fallback when ForwardMatrix is absent/zero)
 * interpolated by 2D Robertson Correlated Color Temperature (CCT) derived from the Neutral Point (AsShotNeutral).
 */
inline bool computeAdaptiveColorMatrix(
    const float* neutralPoint,
    const float* fm1,
    const float* fm2,
    int illum1,
    int illum2,
    float outRowMajor[9],
    float outColMajor[9] = nullptr,
    const float* cm1 = nullptr,
    const float* cm2 = nullptr
) {
    if (outRowMajor) {
        outRowMajor[0] = 1.0f; outRowMajor[1] = 0.0f; outRowMajor[2] = 0.0f;
        outRowMajor[3] = 0.0f; outRowMajor[4] = 1.0f; outRowMajor[5] = 0.0f;
        outRowMajor[6] = 0.0f; outRowMajor[7] = 0.0f; outRowMajor[8] = 1.0f;
    }
    if (outColMajor) {
        outColMajor[0] = 1.0f; outColMajor[1] = 0.0f; outColMajor[2] = 0.0f;
        outColMajor[3] = 0.0f; outColMajor[4] = 1.0f; outColMajor[5] = 0.0f;
        outColMajor[6] = 0.0f; outColMajor[7] = 0.0f; outColMajor[8] = 1.0f;
    }

    const float* validFm1 = isNonZeroMatrix(fm1) ? fm1 : nullptr;
    const float* validFm2 = isNonZeroMatrix(fm2) ? fm2 : nullptr;
    const float* validCm1 = isNonZeroMatrix(cm1) ? cm1 : nullptr;
    const float* validCm2 = isNonZeroMatrix(cm2) ? cm2 : nullptr;

    if (!validFm1 && !validFm2 && !validCm1 && !validCm2) return false;

    float compRowMajor[9] = {1,0,0, 0,1,0, 0,0,1};
    bool ok = darkbag::color::compute_render_ccm(
        validFm1, validFm2,
        validCm1, validCm2,
        illum1 ? illum1 : 21,
        illum2 ? illum2 : 17,
        neutralPoint,
        nullptr,
        compRowMajor
    );

    if (ok) {
        if (outRowMajor) {
            std::copy(compRowMajor, compRowMajor + 9, outRowMajor);
        }
        if (outColMajor) {
            rowMajorToColMajor(compRowMajor, outColMajor);
        }
    }
    return ok;
}

/**
 * Modern WhiteBalanceEngine-backed CCM + WB gain computation for .rawvid GPU/CPU parity.
 */
inline bool computeAdaptiveColorMatrixWithWb(
    const float* neutralPoint,
    const float* fm1,
    const float* fm2,
    int illum1,
    int illum2,
    const RawVideoGradingParams& grading,
    float outWbGains[3],
    float outRowMajor[9],
    float outColMajor[9] = nullptr,
    const float* cm1 = nullptr,
    const float* cm2 = nullptr
) {
    if (outWbGains) {
        outWbGains[0] = 2.0f;
        outWbGains[1] = 1.0f;
        outWbGains[2] = 1.6f;
    }
    if (outRowMajor) {
        darkbag::color::mat3_identity(outRowMajor);
    }
    if (outColMajor) {
        darkbag::color::mat3_identity(outColMajor);
    }

    const float* validFm1 = isNonZeroMatrix(fm1) ? fm1 : nullptr;
    const float* validFm2 = isNonZeroMatrix(fm2) ? fm2 : nullptr;
    const float* validCm1 = isNonZeroMatrix(cm1) ? cm1 : nullptr;
    const float* validCm2 = isNonZeroMatrix(cm2) ? cm2 : nullptr;

    darkbag::color::WhiteBalanceParams wbParams;
    const int safeMode = std::clamp(grading.wbMode, 0, 2);
    wbParams.mode = static_cast<darkbag::color::WhiteBalanceMode>(safeMode);
    wbParams.tempOffsetMired = grading.wbTempOffset;
    wbParams.tintOffset = grading.wbTintOffset;
    wbParams.manualTempK = grading.wbManualTempK > 100.0f ? grading.wbManualTempK : 5500.0f;
    wbParams.manualTint = 0.0f;

    darkbag::color::WhiteBalanceResult wbRes;
    darkbag::color::compute_white_balance(
        validFm1, validFm2,
        validCm1, validCm2,
        illum1 ? illum1 : 21,
        illum2 ? illum2 : 17,
        neutralPoint,
        nullptr,
        wbParams,
        wbRes
    );

    if (outWbGains) {
        outWbGains[0] = wbRes.wbGain[0];
        outWbGains[1] = 1.0f;
        outWbGains[2] = wbRes.wbGain[3];
    }
    if (wbRes.valid) {
        if (outRowMajor) {
            std::copy(wbRes.renderCcm, wbRes.renderCcm + 9, outRowMajor);
        }
        if (outColMajor) {
            rowMajorToColMajor(wbRes.renderCcm, outColMajor);
        }
    }
    return wbRes.valid;
}

} // namespace rawvideo
} // namespace darkbag
