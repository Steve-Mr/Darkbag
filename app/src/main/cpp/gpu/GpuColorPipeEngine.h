#pragma once

#include <cstdint>
#include <string>
#include <memory>
#include <mutex>
#include "GpuContext.h"
#include "GpuProgram.h"
#include "GpuLutTextureManager.h"
#include "GpuInputTexture.h"
#include "AHardwareBufferManager.h"
#include "ColorPipe.h"

namespace darkbag {
namespace gpu {

class GpuColorPipeEngine {
public:
    static GpuColorPipeEngine& instance();

    // Query whether GPU offscreen acceleration is fully supported on this device
    bool isAvailable();

    // Main entry point for GPU color grading, 3D LUT simulation, and zero-copy JPEG encoding (Planar RGB)
    bool processAndSaveImage(
        const uint16_t* planarRgb,
        int width, int height,
        int stride_x, int stride_y, int stride_c,
        float digitalGain, int targetLog,
        const std::string& lutPath, const LUT3D* fallbackLut,
        float exposure, float contrast, float saturation,
        float highlights, float shadows, float whites, float blacks,
        const char* jpgPath, int outJpgFd,
        const float* ccm, const float* wbVec,
        int orientation, bool mirror, float zoomFactor,
        int colorEngineMode, bool faithfulHighlights,
        int64_t* outColorPipeMs, int64_t* outJpegEncodeMs,
        const float* lensShadingMap = nullptr,
        int lensShadingRows = 0,
        int lensShadingCols = 0,
        float physicalZoomFactor = 1.0f,
        int distortionMode = 0,
        const float* distortionCoeffs = nullptr,
        const float* intrinsicCalibration = nullptr,
        float focalLength = 0.0f,
        const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe = nullptr
    );

    // Direct zero-copy GPU-to-GPU entry point from unified GL_RGBA16UI texture
    bool processAndSaveImageFromTexture(
        GLuint inputRgbTexId,
        int width, int height,
        float digitalGain, int targetLog,
        const std::string& lutPath, const LUT3D* fallbackLut,
        float exposure, float contrast, float saturation,
        float highlights, float shadows, float whites, float blacks,
        const char* jpgPath, int outJpgFd,
        const float* ccm, const float* wbVec,
        int orientation, bool mirror, float zoomFactor,
        int colorEngineMode, bool faithfulHighlights,
        int64_t* outColorPipeMs, int64_t* outJpegEncodeMs,
        const float* lensShadingMap = nullptr,
        int lensShadingRows = 0,
        int lensShadingCols = 0,
        float physicalZoomFactor = 1.0f,
        int distortionMode = 0,
        const float* distortionCoeffs = nullptr,
        const float* intrinsicCalibration = nullptr,
        float focalLength = 0.0f,
        const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe = nullptr
    );

    // GPU-first Darkroom bitmap preview (Planar RGB -> RGBA8888 output buffer)
    bool processToBitmap(
        const uint16_t* planarRgb,
        int width, int height,
        int stride_x, int stride_y, int stride_c,
        float digitalGain, int targetLog,
        const std::string& lutPath, const LUT3D* fallbackLut,
        float exposure, float contrast, float saturation,
        float highlights, float shadows, float whites, float blacks,
        unsigned char* outRgbaBuffer, int outWidth, int outHeight,
        const float* ccm, const float* wbVec,
        int orientation, bool mirror, float zoomFactor,
        int colorEngineMode, bool faithfulHighlights,
        const float* lensShadingMap = nullptr,
        int lensShadingRows = 0,
        int lensShadingCols = 0,
        float physicalZoomFactor = 1.0f,
        int distortionMode = 0,
        const float* distortionCoeffs = nullptr,
        const float* intrinsicCalibration = nullptr,
        float focalLength = 0.0f,
        const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe = nullptr
    );

    void release();

    // Ensure shader programs are compiled and GPU targets initialized
    bool ensureShaders();

private:
    GpuColorPipeEngine() = default;
    ~GpuColorPipeEngine();
    GpuColorPipeEngine(const GpuColorPipeEngine&) = delete;
    GpuColorPipeEngine& operator=(const GpuColorPipeEngine&) = delete;

    bool executePipeline(
        int width, int height,
        bool isTextureInput, GLuint inputRgbTexId,
        const uint16_t* planarRgb, int stride_x, int stride_y, int stride_c,
        float digitalGain, int targetLog,
        const std::string& lutPath, const LUT3D* fallbackLut,
        float exposure, float contrast, float saturation,
        float highlights, float shadows, float whites, float blacks,
        const char* jpgPath, int outJpgFd,
        const float* ccm, const float* wbVec,
        int orientation, bool mirror, float zoomFactor,
        int colorEngineMode, bool faithfulHighlights,
        int64_t* outColorPipeMs, int64_t* outJpegEncodeMs,
        const float* lensShadingMap = nullptr,
        int lensShadingRows = 0,
        int lensShadingCols = 0,
        float physicalZoomFactor = 1.0f,
        int distortionMode = 0,
        const float* distortionCoeffs = nullptr,
        const float* intrinsicCalibration = nullptr,
        float focalLength = 0.0f,
        const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe = nullptr,
        unsigned char* outRgbaBuffer = nullptr,
        int outWidth = 0,
        int outHeight = 0
    );

    bool ensureGlowTargets(int glowW, int glowH);
    void releaseGlowTargets();
    bool ensureBlueNoiseTexture();
    bool ensureMeterTarget();
    void releaseMeterTarget();

    std::mutex engineMutex_;
    std::unique_ptr<GpuProgram> program_;
    std::unique_ptr<GpuProgram> extractProgram_;
    std::unique_ptr<GpuProgram> blurProgram_;
    std::unique_ptr<GpuProgram> meterProgram_;
    std::unique_ptr<GpuInputTexture> inputTexture_;
    std::unique_ptr<AHardwareBufferTarget> ahbTarget_;
    GLuint lscTexId_ = 0;
    GLuint blueNoiseTexId_ = 0;
    GLuint meterFbo_ = 0;
    GLuint meterTex_ = 0;
    bool meterFboCapable_ = true;
    GLuint glowFboA_ = 0;
    GLuint glowFboB_ = 0;
    GLuint glowTexA_ = 0;
    GLuint glowTexB_ = 0;
    int glowW_ = 0;
    int glowH_ = 0;
    bool glowFboCapable_ = true;
    bool shadersBuilt_ = false;
};

} // namespace gpu
} // namespace darkbag
