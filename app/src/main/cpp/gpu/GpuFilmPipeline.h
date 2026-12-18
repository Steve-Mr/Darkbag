#pragma once

#include <GLES3/gl3.h>
#include "color/FilmEngine.h"
#include "AHardwareBufferManager.h"

namespace darkbag {
namespace gpu {

/**
 * Multi-pass GLES 3.0 spectral film simulator sharing FilmPack assets and
 * bakePrintScanLut33 with CPU FilmEngine.cpp.
 *
 * Pass 1: Sensor -> Rec.2020 -> Hanatos2025 64x64 Exposure -> GL_RGBA16F
 * Pass 2: 1/4-res multi-bounce separable Gaussian halation (only when halationScale > 0)
 * Pass 3: Halation inject + DIR coupler H-D + 35mm MTF + PCG3D grain + 33^3 Print/Scan LUT + Tone
 * Pass 4: Optional Lens Character (CA / edge softness / vignette) when lensCharacter != 0
 */
class GpuFilmPipeline {
public:
    GpuFilmPipeline() = default;
    ~GpuFilmPipeline();

    GpuFilmPipeline(const GpuFilmPipeline&) = delete;
    GpuFilmPipeline& operator=(const GpuFilmPipeline&) = delete;

    bool ensurePrograms();
    void release();

    struct ExecuteParams {
        int inputWidth = 0;
        int inputHeight = 0;
        int finalW = 0;
        int finalH = 0;
        bool isTextureInput = false;
        GLuint inputRgbTexId = 0;
        GLuint texR = 0;
        GLuint texG = 0;
        GLuint texB = 0;
        bool hasLsc = false;
        GLuint lscTexId = 0;
        float wbGain[3] = {1.0f, 1.0f, 1.0f};
        float digitalGain = 1.0f;
        float colorTransformRowMajor[9] = {}; // Sensor -> Linear Rec.2020 D65
        int orientation = 0;
        bool mirror = false;
        float zoomFactor = 1.0f;
        float physicalZoomFactor = 1.0f;
        int distortionMode = 0;
        float distK[4] = {};
        float distCenter[2] = {0.5f, 0.5f};
        float distFocalPx = 1.0f;
        float distFitScale = 1.0f;
        float contrast = 0.0f;
        float saturation = 0.0f;
        bool hasHswb = false;
        float highlights = 0.0f;
        float shadows = 0.0f;
        float whites = 0.0f;
        float blacks = 0.0f;
        darkbag::color::FilmResolvedState filmState;
        AHardwareBufferTarget* finalTarget = nullptr;
    };

    bool execute(const ExecuteParams& p);

private:
    bool ensureStockTextures(const darkbag::color::FilmResolvedState& state);
    bool ensurePrintLutTexture(const darkbag::color::FilmResolvedState& state);
    bool ensureRenderTargets(int finalW, int finalH, bool needHalation, bool needLensChar);
    void releaseRenderTargets();
    void drawFullscreenQuad();

    GLuint exposeProg_ = 0;
    GLuint blurProg_ = 0;
    GLuint developProg_ = 0;
    GLuint lensProg_ = 0;
    GLuint quadVao_ = 0;
    GLuint quadVbo_ = 0;

    // Cached film stock & print LUT textures
    int cachedStockIdx_ = -1;
    GLuint exposureLut64Tex_ = 0;
    GLuint curvesTex256x2_ = 0;

    int cachedPrintStockIdx_ = -1;
    int cachedPrintPaperIdx_ = -1;
    int cachedPrintViewMode_ = -1;
    GLuint printScanLut33Tex_ = 0;
    float printDMin_[3] = {0.0f, 0.0f, 0.0f};
    float printDMax_[3] = {2.5f, 2.5f, 2.5f};

    // Intermediate FBOs / textures
    int rtW_ = 0;
    int rtH_ = 0;
    int halW_ = 0;
    int halH_ = 0;
    GLuint rawFilmTex_ = 0;
    GLuint rawFilmFbo_ = 0;
    GLuint halAccumTex_ = 0;
    GLuint halAccumFbo_ = 0;
    GLuint halPingTex_ = 0;
    GLuint halPingFbo_ = 0;
    GLuint lensSrcTex_ = 0;
    GLuint lensSrcFbo_ = 0;
};

} // namespace gpu
} // namespace darkbag
