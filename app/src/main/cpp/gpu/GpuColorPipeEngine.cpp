#include "GpuColorPipeEngine.h"
#include "GpuColorPipeShader.h"
#include "color/DigitalFilmEngine.h"
#include <android/log.h>
#include <chrono>
#include <cmath>
#include <turbojpeg.h>
#include <unistd.h>

#define TAG "DarkbagGPU_Engine"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace darkbag {
namespace gpu {

namespace {

// Standard color space conversion matrices identical to ColorPipe.cpp
const Matrix3x3 M_sRGB_D65_to_XYZ = {
    0.41239080f, 0.35758434f, 0.18048079f,
    0.21263901f, 0.71516868f, 0.07219232f,
    0.01933082f, 0.11919478f, 0.95053215f
};

const Matrix3x3 M_XYZ_to_AlexaWideGamut_D65 = {
    1.78906555f, -0.48253386f, -0.20007579f,
   -0.63984866f,  1.39639996f,  0.19443229f,
   -0.04153155f,  0.08233537f,  0.87886848f
};

const Matrix3x3 M_XYZ_to_SGamut3Cine_D65 = {
    1.84677897f, -0.52598612f, -0.21054521f,
   -0.44415326f,  1.25944290f,  0.14939997f,
    0.04085542f,  0.01564089f,  0.86820725f
};

const Matrix3x3 M_XYZ_to_VGamut_D65 = {
    1.59387222f, -0.31417914f, -0.18431177f,
   -0.51815173f,  1.35539124f,  0.12587867f,
    0.01117945f,  0.00319413f,  0.90553536f
};

const Matrix3x3 M_XYZ_to_Rec2020_D65 = {
    1.71665119f, -0.35567078f, -0.25336628f,
   -0.66668435f,  1.61648124f,  0.01576855f,
    0.01763986f, -0.04277061f,  0.94210312f
};

const Matrix3x3 M_XYZ_to_Rec709_D65 = {
    3.24096994f, -1.53738318f, -0.49861076f,
   -0.96924364f,  1.87596750f,  0.04155506f,
    0.05563008f, -0.20397696f,  1.05697151f
};

bool writeJpegToFile(const char* path, int fd, const unsigned char* jpegBuf, unsigned long jpegSize) {
    if (fd >= 0) {
        int dup_fd = dup(fd);
        if (dup_fd < 0) {
            LOGE("dup(fd) failed for %d", fd);
            return false;
        }
        ftruncate(dup_fd, 0);
        FILE* file = fdopen(dup_fd, "wb");
        if (!file) {
            LOGE("fdopen failed for %d", dup_fd);
            close(dup_fd);
            return false;
        }
        size_t written = fwrite(jpegBuf, 1, jpegSize, file);
        fflush(file);
        fclose(file);
        return written == jpegSize;
    } else if (path != nullptr) {
        FILE* file = fopen(path, "wb");
        if (!file) {
            LOGE("Failed to open %s for writing", path);
            return false;
        }
        size_t written = fwrite(jpegBuf, 1, jpegSize, file);
        fclose(file);
        return written == jpegSize;
    }
    return false;
}

} // namespace

GpuColorPipeEngine& GpuColorPipeEngine::instance() {
    static GpuColorPipeEngine instance;
    return instance;
}

GpuColorPipeEngine::~GpuColorPipeEngine() {
    release();
}

bool GpuColorPipeEngine::isAvailable() {
    GpuContext& ctx = GpuContext::instance();
    if (!ctx.isInitialized()) {
        if (!ctx.initialize()) {
            return false;
        }
    }
    return ctx.supportsAHardwareBuffer();
}

bool GpuColorPipeEngine::ensureShaders() {
    if (shadersBuilt_ && program_ && program_->getProgramId() != 0 &&
        extractProgram_ && extractProgram_->getProgramId() != 0 &&
        blurProgram_ && blurProgram_->getProgramId() != 0 &&
        meterProgram_ && meterProgram_->getProgramId() != 0) {
        return true;
    }

    if (!program_) {
        program_ = std::make_unique<GpuProgram>();
    }
    if (!program_->build(kColorPipeVertexShader, kColorPipeFragmentShader)) {
        LOGE("Failed to build GpuProgram shaders");
        return false;
    }

    if (!extractProgram_) {
        extractProgram_ = std::make_unique<GpuProgram>();
    }
    if (!extractProgram_->build(kColorPipeVertexShader, kOpticalHighlightExtractFragmentShader)) {
        LOGE("Failed to build optical highlight extract shader");
        return false;
    }

    if (!blurProgram_) {
        blurProgram_ = std::make_unique<GpuProgram>();
    }
    if (!blurProgram_->build(kOpticalBlurVertexShader, kOpticalBlurFragmentShader)) {
        LOGE("Failed to build optical blur shader");
        return false;
    }

    if (!meterProgram_) {
        meterProgram_ = std::make_unique<GpuProgram>();
    }
    if (!meterProgram_->build(kColorPipeVertexShader, kAutoMeterFragmentShader)) {
        LOGE("Failed to build auto-meter shader");
        return false;
    }

    if (!inputTexture_) {
        inputTexture_ = std::make_unique<GpuInputTexture>();
    }
    if (!ahbTarget_) {
        ahbTarget_ = std::make_unique<AHardwareBufferTarget>();
    }

    shadersBuilt_ = true;
    LOGD("GpuColorPipeEngine::ensureShaders: shaders built successfully");
    return true;
}

bool GpuColorPipeEngine::ensureGlowTargets(int glowW, int glowH) {
    if (!glowFboCapable_ || glowW <= 0 || glowH <= 0) {
        return false;
    }
    if (glowFboA_ != 0 && glowFboB_ != 0 && glowTexA_ != 0 && glowTexB_ != 0 &&
        glowW_ == glowW && glowH_ == glowH) {
        return true;
    }

    releaseGlowTargets();

    auto createTarget = [&](GLuint& fbo, GLuint& tex, GLint internalFmt, GLenum type) -> bool {
        glGenTextures(1, &tex);
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, internalFmt, glowW, glowH, 0, GL_RGBA, type, nullptr);

        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        return status == GL_FRAMEBUFFER_COMPLETE;
    };

    if (!createTarget(glowFboA_, glowTexA_, GL_RGBA16F, GL_HALF_FLOAT) ||
        !createTarget(glowFboB_, glowTexB_, GL_RGBA16F, GL_HALF_FLOAT)) {
        while (glGetError() != GL_NO_ERROR) {}
        releaseGlowTargets();
        if (!createTarget(glowFboA_, glowTexA_, GL_RGBA8, GL_UNSIGNED_BYTE) ||
            !createTarget(glowFboB_, glowTexB_, GL_RGBA8, GL_UNSIGNED_BYTE)) {
            while (glGetError() != GL_NO_ERROR) {}
            LOGW("GL_RGBA16F and GL_RGBA8 FBO unsupported for optical glow; disabling multi-pass glow");
            releaseGlowTargets();
            glowFboCapable_ = false;
            return false;
        }
        LOGW("GL_RGBA16F FBO unsupported for optical glow; fell back to GL_RGBA8");
    }

    glowW_ = glowW;
    glowH_ = glowH;
    return true;
}

void GpuColorPipeEngine::releaseGlowTargets() {
    if (glowFboA_ != 0) { glDeleteFramebuffers(1, &glowFboA_); glowFboA_ = 0; }
    if (glowFboB_ != 0) { glDeleteFramebuffers(1, &glowFboB_); glowFboB_ = 0; }
    if (glowTexA_ != 0) { glDeleteTextures(1, &glowTexA_); glowTexA_ = 0; }
    if (glowTexB_ != 0) { glDeleteTextures(1, &glowTexB_); glowTexB_ = 0; }
    glowW_ = 0;
    glowH_ = 0;
}

bool GpuColorPipeEngine::ensureBlueNoiseTexture() {
    if (blueNoiseTexId_ != 0) {
        return true;
    }
    std::vector<uint8_t> patch(128 * 128);
    darkbag::color::generateTileableBlueNoise128(patch.data());
    glGenTextures(1, &blueNoiseTexId_);
    if (blueNoiseTexId_ == 0) {
        return false;
    }
    glBindTexture(GL_TEXTURE_2D, blueNoiseTexId_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, 128, 128, 0, GL_RED, GL_UNSIGNED_BYTE, patch.data());
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glBindTexture(GL_TEXTURE_2D, 0);
    return true;
}

bool GpuColorPipeEngine::ensureMeterTarget() {
    if (!meterFboCapable_) {
        return false;
    }
    if (meterFbo_ != 0 && meterTex_ != 0) {
        return true;
    }
    glGenTextures(1, &meterTex_);
    glBindTexture(GL_TEXTURE_2D, meterTex_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

    glGenFramebuffers(1, &meterFbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, meterFbo_);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, meterTex_, 0);
    bool ok = (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    if (!ok) {
        releaseMeterTarget();
        meterFboCapable_ = false;
        return false;
    }
    return true;
}

void GpuColorPipeEngine::releaseMeterTarget() {
    if (meterFbo_ != 0) { glDeleteFramebuffers(1, &meterFbo_); meterFbo_ = 0; }
    if (meterTex_ != 0) { glDeleteTextures(1, &meterTex_); meterTex_ = 0; }
}

bool GpuColorPipeEngine::processAndSaveImage(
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
    const float* lensShadingMap,
    int lensShadingRows,
    int lensShadingCols,
    float physicalZoomFactor,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe
) {
    return executePipeline(
        width, height,
        false, 0,
        planarRgb, stride_x, stride_y, stride_c,
        digitalGain, targetLog,
        lutPath, fallbackLut,
        exposure, contrast, saturation,
        highlights, shadows, whites, blacks,
        jpgPath, outJpgFd,
        ccm, wbVec,
        orientation, mirror, zoomFactor,
        colorEngineMode, faithfulHighlights,
        outColorPipeMs, outJpegEncodeMs,
        lensShadingMap, lensShadingRows, lensShadingCols,
        physicalZoomFactor,
        distortionMode, distortionCoeffs, intrinsicCalibration, focalLength,
        digitalFilmRecipe
    );
}

bool GpuColorPipeEngine::processAndSaveImageFromTexture(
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
    const float* lensShadingMap,
    int lensShadingRows,
    int lensShadingCols,
    float physicalZoomFactor,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe
) {
    return executePipeline(
        width, height,
        true, inputRgbTexId,
        nullptr, 0, 0, 0,
        digitalGain, targetLog,
        lutPath, fallbackLut,
        exposure, contrast, saturation,
        highlights, shadows, whites, blacks,
        jpgPath, outJpgFd,
        ccm, wbVec,
        orientation, mirror, zoomFactor,
        colorEngineMode, faithfulHighlights,
        outColorPipeMs, outJpegEncodeMs,
        lensShadingMap, lensShadingRows, lensShadingCols,
        physicalZoomFactor,
        distortionMode, distortionCoeffs, intrinsicCalibration, focalLength,
        digitalFilmRecipe
    );
}

bool GpuColorPipeEngine::processToBitmap(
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
    const float* lensShadingMap,
    int lensShadingRows,
    int lensShadingCols,
    float physicalZoomFactor,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe
) {
    if (!outRgbaBuffer || outWidth <= 0 || outHeight <= 0) {
        return false;
    }
    return executePipeline(
        width, height,
        false, 0,
        planarRgb, stride_x, stride_y, stride_c,
        digitalGain, targetLog,
        lutPath, fallbackLut,
        exposure, contrast, saturation,
        highlights, shadows, whites, blacks,
        nullptr, -1,
        ccm, wbVec,
        orientation, mirror, zoomFactor,
        colorEngineMode, faithfulHighlights,
        nullptr, nullptr,
        lensShadingMap, lensShadingRows, lensShadingCols,
        physicalZoomFactor,
        distortionMode, distortionCoeffs, intrinsicCalibration, focalLength,
        digitalFilmRecipe,
        outRgbaBuffer, outWidth, outHeight
    );
}

bool GpuColorPipeEngine::executePipeline(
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
    const float* lensShadingMap,
    int lensShadingRows,
    int lensShadingCols,
    float physicalZoomFactor,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe,
    unsigned char* outRgbaBuffer,
    int outWidth,
    int outHeight
) {
    if (width <= 0 || height <= 0) {
        LOGE("Invalid dimensions (%dx%d) for GpuColorPipeEngine", width, height);
        return false;
    }
    if (isTextureInput) {
        if (inputRgbTexId == 0) {
            LOGE("Invalid input texture ID 0 provided to GpuColorPipeEngine");
            return false;
        }
    } else {
        if (!planarRgb) {
            LOGE("Null planar RGB buffer provided to GpuColorPipeEngine");
            return false;
        }
    }

    auto renderStartTime = std::chrono::high_resolution_clock::now();
    std::lock_guard<std::mutex> lock(engineMutex_);

    GpuContext& ctx = GpuContext::instance();
    GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        LOGE("Failed to acquire offscreen EGL context");
        return false;
    }

    if (!ensureShaders()) {
        LOGE("Shaders not ready");
        return false;
    }

    // 1. Calculate output dimensions based on orientation and zoom crop (or explicit bitmap preview size)
    bool swapDims = (orientation == 90 || orientation == 270);
    int cropW = (zoomFactor > 1.001f) ? static_cast<int>(width / zoomFactor) : width;
    int cropH = (zoomFactor > 1.001f) ? static_cast<int>(height / zoomFactor) : height;
    int finalW = (outRgbaBuffer && outWidth > 0) ? outWidth : (swapDims ? cropH : cropW);
    int finalH = (outRgbaBuffer && outHeight > 0) ? outHeight : (swapDims ? cropW : cropH);

    // 2. Prepare AHardwareBuffer and bind offscreen FBO
    if (!ahbTarget_->prepare(finalW, finalH)) {
        LOGE("Failed to prepare AHardwareBuffer target (%dx%d)", finalW, finalH);
        return false;
    }

    if (!ahbTarget_->bindFbo()) {
        LOGE("Failed to bind offscreen FBO");
        return false;
    }
    glViewport(0, 0, finalW, finalH);

    // 3. Setup input texture layout and bind program
    program_->use();
    const ColorPipeUniforms& u = program_->uniforms();

    if (isTextureInput) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, inputRgbTexId);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glUniform1i(u.uTexUnifiedRgb, 0);
        glUniform1i(u.uTexR, 1);
        glUniform1i(u.uTexG, 2);
        glUniform1i(u.uTexB, 4);
        glUniform1i(u.uInputLayout, 1);
    } else {
        // Upload 16-bit planar sensor RGB textures
        if (!inputTexture_->uploadPlanarRgb(planarRgb, width, height, stride_x, stride_y, stride_c)) {
            LOGE("Failed to upload input planar RGB textures");
            return false;
        }
        // Bind planar R, G, B textures to Texture Units 0, 1, 2
        inputTexture_->bind(u.uTexR, u.uTexG, u.uTexB, 0);
        glUniform1i(u.uTexUnifiedRgb, 4);
        glUniform1i(u.uInputLayout, 0);
    }

    // 4. 3D LUT Texture handling
    GLuint lutTexId = 0;
    int lutSize = 0;
    if (!lutPath.empty() || (fallbackLut && fallbackLut->size > 1)) {
        lutTexId = GpuLutTextureManager::instance().getOrCreateLutTexture(lutPath, fallbackLut, &lutSize);
        if (lutSize <= 0) {
            lutSize = GpuLutTextureManager::instance().getCurrentLutSize();
        }
        if (lutSize <= 0 && fallbackLut) {
            lutSize = fallbackLut->size;
        }
    }

    LOGD("GPU ColorPipe LUT status: path='%s', fallbackSize=%d, lutTexId=%u, lutSize=%d, hasLut=%d, layout=%s",
         lutPath.c_str(), fallbackLut ? fallbackLut->size : 0, lutTexId, lutSize,
         (lutTexId != 0 && lutSize > 1) ? 1 : 0,
         isTextureInput ? "unified_texture" : "planar_cpu");

    if (lutTexId != 0 && lutSize > 1) {
        glActiveTexture(GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_3D, lutTexId);
        glUniform1i(u.uLut3D, 3);
        glUniform1i(u.uHasLut, 1);
        glUniform1f(u.uLutSize, static_cast<float>(lutSize));
    } else {
        glActiveTexture(GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_3D, 0);
        glUniform1i(u.uLut3D, 3);
        glUniform1i(u.uHasLut, 0);
        glUniform1f(u.uLutSize, 0.0f);
    }

    // 4.5 Lens Shading Correction (Hardware GainMap) Texture handling
    bool hasLsc = (lensShadingMap != nullptr && lensShadingRows > 1 && lensShadingCols > 1);
    if (hasLsc) {
        if (lscTexId_ == 0) {
            glGenTextures(1, &lscTexId_);
        }
        glActiveTexture(GL_TEXTURE5);
        glBindTexture(GL_TEXTURE_2D, lscTexId_);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        const size_t planeSize = static_cast<size_t>(lensShadingRows) * lensShadingCols;
        std::vector<float> lscRgba(planeSize * 4);
        for (int r = 0; r < lensShadingRows; ++r) {
            for (int c = 0; c < lensShadingCols; ++c) {
                size_t gridIdx = static_cast<size_t>(r) * lensShadingCols + c;
                size_t texIdx = gridIdx * 4;
                lscRgba[texIdx + 0] = lensShadingMap[0 * planeSize + gridIdx];
                lscRgba[texIdx + 1] = 0.5f * (lensShadingMap[1 * planeSize + gridIdx] + lensShadingMap[2 * planeSize + gridIdx]);
                lscRgba[texIdx + 2] = lensShadingMap[3 * planeSize + gridIdx];
                lscRgba[texIdx + 3] = 1.0f;
            }
        }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, lensShadingCols, lensShadingRows, 0, GL_RGBA, GL_FLOAT, lscRgba.data());

        glUniform1i(u.uTexLsc, 5);
        glUniform1i(u.uHasLsc, 1);
    } else {
        glActiveTexture(GL_TEXTURE5);
        glBindTexture(GL_TEXTURE_2D, 0);
        glUniform1i(u.uTexLsc, 5);
        glUniform1i(u.uHasLsc, 0);
    }

    // 5. Compute Color Transformation Matrix
    // Sensor CCM -> sRGB D65 -> CIE XYZ D65 -> Target Wide Gamut / Rec709
    Matrix3x3 effective_CCM = {1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f};
    if (ccm) {
        std::copy(ccm, ccm + 9, effective_CCM.m);
    }

    const bool hasLut = (lutTexId != 0 && lutSize > 1);
    const bool useRec2020ForDf =
        (targetLog == 0 && !hasLut && darkbag::color::isDigitalFilmEngine(colorEngineMode));

    Matrix3x3 M_XYZ_to_Target;
    switch (targetLog) {
        case 1: M_XYZ_to_Target = M_XYZ_to_AlexaWideGamut_D65; break;
        case 2:
        case 3:
        case 4:
        case 8:
        case 9:
        case 10:
        case 11:
        case 12: M_XYZ_to_Target = M_XYZ_to_Rec2020_D65; break;
        case 5:
        case 6: M_XYZ_to_Target = M_XYZ_to_SGamut3Cine_D65; break;
        case 7: M_XYZ_to_Target = M_XYZ_to_VGamut_D65; break;
        default: M_XYZ_to_Target = useRec2020ForDf ? M_XYZ_to_Rec2020_D65 : M_XYZ_to_Rec709_D65; break;
    }

    Matrix3x3 M_srgb_to_target = multiply(M_XYZ_to_Target, M_sRGB_D65_to_XYZ);
    Matrix3x3 M_final = multiply(M_srgb_to_target, effective_CCM);

    // In GLES 3.0, pass GL_TRUE for transpose to convert C++ row-major Matrix3x3 to GLSL column-major mat3
    glUniformMatrix3fv(u.uColorTransform, 1, GL_TRUE, M_final.m);

    // 6. White balance gains & combined exposure / digital gain
    float wbR = 1.0f, wbG = 1.0f, wbB = 1.0f;
    if (wbVec) {
        wbR = wbVec[0];
        wbG = (wbVec[1] > 0.0f) ? wbVec[1] : 1.0f;
        wbB = wbVec[3];
    }
    glUniform3f(u.uWbGain, wbR, wbG, wbB);

    const float expGain = std::pow(2.0f, exposure);
    const float baseGain = (digitalGain > 0.0f) ? digitalGain : 1.0f;
    const float totalGain = baseGain * expGain;
    glUniform1f(u.uDigitalGain, totalGain);

    // 7. Color Engine & Log mode
    glUniform1i(u.uTargetLog, targetLog);
    glUniform1i(u.uColorEngineMode, colorEngineMode);

    // 8. Contrast & Saturation
    glUniform1f(u.uContrast, contrast);
    glUniform1f(u.uSaturation, saturation);

    // 9. Highlights / Shadows / Whites / Blacks
    bool hasHswb = (highlights != 0.0f || shadows != 0.0f || whites != 0.0f || blacks != 0.0f);
    glUniform1i(u.uHasHswb, hasHswb ? 1 : 0);
    glUniform1f(u.uHighlights, highlights);
    glUniform1f(u.uShadows, shadows);
    glUniform1f(u.uWhites, whites);
    glUniform1f(u.uBlacks, blacks);

    // 10. Geometry: Orientation, Mirror, Zoom Factor
    glUniform1i(u.uOrientation, orientation);
    glUniform1i(u.uMirror, mirror ? 1 : 0);
    glUniform1f(u.uZoomFactor, zoomFactor > 1.001f ? zoomFactor : 1.0f);
    glUniform1f(u.uPhysicalZoomFactor, physicalZoomFactor > 1.001f ? physicalZoomFactor : 1.0f);

    // 10.5 Distortion Correction
    glUniform1i(u.uDistortionMode, distortionMode);
    glUniform2f(u.uImageSize, static_cast<float>(width), static_cast<float>(height));

    float cx = width * 0.5f;
    float cy = height * 0.5f;
    float focalPx = static_cast<float>(std::max(width, height));
    float k1 = 0.0f, k2 = 0.0f, k3 = 0.0f, k4 = 0.0f;

    if (intrinsicCalibration) {
        float fx = intrinsicCalibration[0];
        float fy = intrinsicCalibration[1];
        if (fx > 1.0f && fy > 1.0f) {
            focalPx = (fx + fy) * 0.5f;
        }
        if (intrinsicCalibration[2] > 0.0f && intrinsicCalibration[3] > 0.0f) {
            cx = intrinsicCalibration[2];
            cy = intrinsicCalibration[3];
        }
    } else if (focalLength > 0.0f) {
        focalPx = (focalLength / 6.4f) * width;
    }

    if (distortionCoeffs) {
        k1 = distortionCoeffs[0];
        k2 = distortionCoeffs[1];
        k3 = distortionCoeffs[2];
        k4 = distortionCoeffs[3];
    }

    float normCx = (width > 0) ? (cx / static_cast<float>(width)) : 0.5f;
    float normCy = (height > 0) ? (cy / static_cast<float>(height)) : 0.5f;

    glUniform4f(u.uDistortionK, k1, k2, k3, k4);
    glUniform2f(u.uDistortionCenter, normCx, normCy);
    glUniform1f(u.uDistortionFocalPx, std::max(1.0f, focalPx));
    glUniform1f(u.uDistortionFitScale, 1.0f);

    // 10.75 Digital Film Parameters & Multi-Pass Optical Radiance (Pass 1 + Pass 2)
    const darkbag::color::DigitalFilmRecipeNative dfRecipe =
        digitalFilmRecipe ? *digitalFilmRecipe : darkbag::color::DigitalFilmRecipeNative::defaultRecipe();
    darkbag::color::DigitalFilmResolvedRuntime df = hasLut
        ? darkbag::color::resolveLutOpticalFinishRuntime()
        : darkbag::color::resolveDigitalFilmRuntime(dfRecipe);
    const bool opticalFinishActive =
        darkbag::color::shouldApplyDigitalFilmOpticalFinish(targetLog, hasLut, colorEngineMode);

    // 10.76 Scene-key-aware 64x64 Auto-Metering (Digital Film direct positive/split only)
    if (useRec2020ForDf && df.auto_metering && df.view_mode != darkbag::color::DIGITAL_FILM_VIEW_NEGATIVE) {
        std::vector<Vec3> thumbSamples;
        if (!isTextureInput && planarRgb != nullptr && cropW > 0 && cropH > 0) {
            constexpr int kGrid = 64;
            const int gxMax = std::min(kGrid, cropW);
            const int gyMax = std::min(kGrid, cropH);
            const int cropX = (width - cropW) / 2;
            const int cropY = (height - cropH) / 2;
            thumbSamples.reserve(static_cast<size_t>(gxMax) * gyMax);
            for (int gy = 0; gy < gyMax; ++gy) {
                const int ty = std::clamp(cropY + ((gy * cropH) / std::max(1, gyMax)), 0, height - 1);
                for (int gx = 0; gx < gxMax; ++gx) {
                    const int tx = std::clamp(cropX + ((gx * cropW) / std::max(1, gxMax)), 0, width - 1);
                    const size_t idx = static_cast<size_t>(ty) * stride_y + static_cast<size_t>(tx) * stride_x;
                    float rr = static_cast<float>(planarRgb[idx + 0 * stride_c]) / 65535.0f;
                    float gg = static_cast<float>(planarRgb[idx + 1 * stride_c]) / 65535.0f;
                    float bb = static_cast<float>(planarRgb[idx + 2 * stride_c]) / 65535.0f;
                    if (hasLsc) {
                        const int lr = std::clamp((ty * (lensShadingRows - 1)) / std::max(1, height - 1), 0, lensShadingRows - 1);
                        const int lc = std::clamp((tx * (lensShadingCols - 1)) / std::max(1, width - 1), 0, lensShadingCols - 1);
                        const size_t planeSize = static_cast<size_t>(lensShadingRows) * lensShadingCols;
                        const size_t lIdx = static_cast<size_t>(lr) * lensShadingCols + lc;
                        rr *= lensShadingMap[0 * planeSize + lIdx];
                        gg *= 0.5f * (lensShadingMap[1 * planeSize + lIdx] + lensShadingMap[2 * planeSize + lIdx]);
                        bb *= lensShadingMap[3 * planeSize + lIdx];
                    }
                    Vec3 s = {rr * wbR * totalGain, gg * wbG * totalGain, bb * wbB * totalGain};
                    Vec3 rec2020 = multiply(M_final, s);
                    thumbSamples.push_back({std::max(0.0f, rec2020.r), std::max(0.0f, rec2020.g), std::max(0.0f, rec2020.b)});
                }
            }
        } else if (isTextureInput && ensureMeterTarget()) {
            glBindFramebuffer(GL_FRAMEBUFFER, meterFbo_);
            glViewport(0, 0, 64, 64);
            meterProgram_->use();
            const ColorPipeUniforms& mu = meterProgram_->uniforms();
            if (mu.uOrientation >= 0) glUniform1i(mu.uOrientation, orientation);
            if (mu.uMirror >= 0) glUniform1i(mu.uMirror, mirror ? 1 : 0);
            if (mu.uZoomFactor >= 0) glUniform1f(mu.uZoomFactor, zoomFactor > 1.001f ? zoomFactor : 1.0f);
            if (mu.uPhysicalZoomFactor >= 0) glUniform1f(mu.uPhysicalZoomFactor, physicalZoomFactor > 1.001f ? physicalZoomFactor : 1.0f);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, inputRgbTexId);
            glUniform1i(mu.uTexUnifiedRgb, 0);
            if (hasLsc) {
                glActiveTexture(GL_TEXTURE5);
                glBindTexture(GL_TEXTURE_2D, lscTexId_);
                glUniform1i(mu.uTexLsc, 5);
                glUniform1i(mu.uHasLsc, 1);
            } else {
                glUniform1i(mu.uTexLsc, 5);
                glUniform1i(mu.uHasLsc, 0);
            }
            glUniform3f(mu.uWbGain, wbR, wbG, wbB);
            glUniform1f(mu.uDigitalGain, totalGain);
            glUniformMatrix3fv(mu.uColorTransform, 1, GL_TRUE, M_final.m);
            meterProgram_->drawQuad();

            std::vector<uint8_t> rgba8(64 * 64 * 4);
            glReadPixels(0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, rgba8.data());
            thumbSamples.resize(64 * 64);
            for (int i = 0; i < 64 * 64; ++i) {
                auto unpackReinhard = [](uint8_t b) -> float {
                    float p = std::min(static_cast<float>(b) / 255.0f, 0.996f);
                    return p / std::max(1.0f - p, 0.004f);
                };
                thumbSamples[i] = {
                    unpackReinhard(rgba8[i * 4 + 0]),
                    unpackReinhard(rgba8[i * 4 + 1]),
                    unpackReinhard(rgba8[i * 4 + 2])
                };
            }
            ahbTarget_->bindFbo();
            glViewport(0, 0, finalW, finalH);
            program_->use();
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, inputRgbTexId);
        }

        if (!thumbSamples.empty()) {
            const auto meterAdj = darkbag::color::computeSceneKeyAutoMeter(
                thumbSamples.data(), static_cast<int>(thumbSamples.size()), df
            );
            df.density_offset += meterAdj.density_offset;
            if (!df.mono) {
                df.printer_lights[0] += meterAdj.balance_r;
                df.printer_lights[1] += meterAdj.balance_g;
                df.printer_lights[2] += meterAdj.balance_b;
            }
        }
    }

    if (u.uDfSensMat >= 0) glUniformMatrix3fv(u.uDfSensMat, 1, GL_TRUE, df.m_sens);
    if (u.uDfDirMat >= 0) glUniformMatrix3fv(u.uDfDirMat, 1, GL_TRUE, df.m_dir);
    if (u.uDfDyeCrossMat >= 0) glUniformMatrix3fv(u.uDfDyeCrossMat, 1, GL_TRUE, df.dye_cross);
    if (u.uDfPrintMat >= 0) glUniformMatrix3fv(u.uDfPrintMat, 1, GL_TRUE, df.m_print);
    if (u.uDfDMin >= 0) glUniform4f(u.uDfDMin, df.d_min[0], df.d_min[1], df.d_min[2], df.mask_consume);
    if (u.uDfDMax >= 0) glUniform4f(u.uDfDMax, df.d_max[0], df.d_max[1], df.d_max[2], df.gamma_print_eff);
    if (u.uDfKHd >= 0) glUniform4f(u.uDfKHd, df.k_hd[0], df.k_hd[1], df.k_hd[2], df.black_lift);
    if (u.uDfE0 >= 0) glUniform4f(u.uDfE0, df.e0[0], df.e0[1], df.e0[2], df.shoulder_softness);
    if (u.uDfNu >= 0) glUniform4f(u.uDfNu, df.nu[0], df.nu[1], df.nu[2], df.density_offset);
    if (u.uDfEvShift >= 0) glUniform4f(u.uDfEvShift, df.ev_shift_eff[0], df.ev_shift_eff[1], df.ev_shift_eff[2], df.mono ? 1.0f : 0.0f);
    if (u.uDfDMask >= 0) glUniform4f(u.uDfDMask, df.d_mask[0], df.d_mask[1], df.d_mask[2], static_cast<float>(df.view_mode));
    if (u.uDfBaseAnchor >= 0) glUniform4f(u.uDfBaseAnchor, df.d_seen_base[0], df.d_seen_base[1], df.d_seen_base[2], df.grain_eff);
    if (u.uDfMidRef >= 0) glUniform4f(u.uDfMidRef, df.d_seen_mid18[0], df.d_seen_mid18[1], df.d_seen_mid18[2], 0.0f);
    if (u.uDfNegAnchor >= 0) glUniform4f(u.uDfNegAnchor, df.d_anchor_neg[0], df.d_anchor_neg[1], df.d_anchor_neg[2], 0.0f);
    if (u.uDfPrinterLights >= 0) glUniform3f(u.uDfPrinterLights, df.printer_lights[0], df.printer_lights[1], df.printer_lights[2]);
    if (u.uDfShadowTint >= 0) glUniform3f(u.uDfShadowTint, df.shadow_tint[0], df.shadow_tint[1], df.shadow_tint[2]);
    if (u.uDfHighlightTint >= 0) glUniform3f(u.uDfHighlightTint, df.highlight_tint[0], df.highlight_tint[1], df.highlight_tint[2]);
    if (u.uDfLensOptics >= 0) {
        if (opticalFinishActive) {
            glUniform4f(u.uDfLensOptics, df.ca_strength, df.edge_softness, df.vignette, 0.0f);
        } else {
            glUniform4f(u.uDfLensOptics, 0.0f, 0.0f, 0.0f, 0.0f);
        }
    }
    if (u.uAspectRatio >= 0) {
        glUniform1f(u.uAspectRatio, static_cast<float>(finalW) / static_cast<float>(std::max(1, finalH)));
    }
    if (opticalFinishActive && ensureBlueNoiseTexture()) {
        glActiveTexture(GL_TEXTURE7);
        glBindTexture(GL_TEXTURE_2D, blueNoiseTexId_);
        if (u.uTexBlueNoise >= 0) glUniform1i(u.uTexBlueNoise, 7);
        if (u.uHasBlueNoise >= 0) glUniform1i(u.uHasBlueNoise, 1);
    } else {
        if (u.uTexBlueNoise >= 0) glUniform1i(u.uTexBlueNoise, 7);
        if (u.uHasBlueNoise >= 0) glUniform1i(u.uHasBlueNoise, 0);
    }
    glUniform1i(u.uApplyOpticalGrain, opticalFinishActive ? 1 : 0);

    bool hasOpticalGlow = false;
    if (opticalFinishActive && (df.glow > 0.0f || df.halation > 0.0f)) {
        const int targetGlowW = std::max(1, finalW / 4);
        const int targetGlowH = std::max(1, finalH / 4);
        if (ensureGlowTargets(targetGlowW, targetGlowH)) {
            // Pass 1: Extract linear optical glow + warm halation at 1/4 resolution
            glBindFramebuffer(GL_FRAMEBUFFER, glowFboA_);
            glViewport(0, 0, glowW_, glowH_);
            extractProgram_->use();
            const ColorPipeUniforms& eu = extractProgram_->uniforms();

            if (isTextureInput) {
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, inputRgbTexId);
                glUniform1i(eu.uTexUnifiedRgb, 0);
                glUniform1i(eu.uTexR, 1);
                glUniform1i(eu.uTexG, 2);
                glUniform1i(eu.uTexB, 4);
                glUniform1i(eu.uInputLayout, 1);
            } else {
                inputTexture_->bind(eu.uTexR, eu.uTexG, eu.uTexB, 0);
                glUniform1i(eu.uTexUnifiedRgb, 4);
                glUniform1i(eu.uInputLayout, 0);
            }

            if (hasLsc) {
                glActiveTexture(GL_TEXTURE5);
                glBindTexture(GL_TEXTURE_2D, lscTexId_);
                glUniform1i(eu.uTexLsc, 5);
                glUniform1i(eu.uHasLsc, 1);
            } else {
                glUniform1i(eu.uTexLsc, 5);
                glUniform1i(eu.uHasLsc, 0);
            }

            glUniform3f(eu.uWbGain, wbR, wbG, wbB);
            glUniform1f(eu.uDigitalGain, totalGain);
            glUniformMatrix3fv(eu.uColorTransform, 1, GL_TRUE, M_final.m);
            glUniform4f(eu.uDfOptics, 0.5f, df.glow, df.halation, df.grain_eff);
            glUniform1i(eu.uOrientation, orientation);
            glUniform1i(eu.uMirror, mirror ? 1 : 0);
            glUniform1f(eu.uZoomFactor, zoomFactor > 1.001f ? zoomFactor : 1.0f);
            glUniform1f(eu.uPhysicalZoomFactor, physicalZoomFactor > 1.001f ? physicalZoomFactor : 1.0f);
            glUniform1i(eu.uDistortionMode, distortionMode);
            glUniform2f(eu.uImageSize, static_cast<float>(width), static_cast<float>(height));
            glUniform4f(eu.uDistortionK, k1, k2, k3, k4);
            glUniform2f(eu.uDistortionCenter, normCx, normCy);
            glUniform1f(eu.uDistortionFocalPx, std::max(1.0f, focalPx));
            glUniform1f(eu.uDistortionFitScale, 1.0f);
            extractProgram_->drawQuad();

            // Pass 2: 2-stage separable Gaussian blur ping-pong (glowTexA_ -> glowTexB_ -> glowTexA_)
            blurProgram_->use();
            const ColorPipeUniforms& bu = blurProgram_->uniforms();
            const float invW = 1.0f / static_cast<float>(glowW_);
            const float invH = 1.0f / static_cast<float>(glowH_);
            const float radii[2] = { 1.5f, 3.5f };

            for (float r : radii) {
                // Horizontal: A -> B
                glBindFramebuffer(GL_FRAMEBUFFER, glowFboB_);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, glowTexA_);
                glUniform1i(bu.uTexSrc, 0);
                glUniform2f(bu.uTexelStep, invW * r, 0.0f);
                blurProgram_->drawQuad();

                // Vertical: B -> A
                glBindFramebuffer(GL_FRAMEBUFFER, glowFboA_);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, glowTexB_);
                glUniform1i(bu.uTexSrc, 0);
                glUniform2f(bu.uTexelStep, 0.0f, invH * r);
                blurProgram_->drawQuad();
            }

            // Restore main AHardwareBuffer FBO, input texture binding, and Pass 3 shader program
            ahbTarget_->bindFbo();
            glViewport(0, 0, finalW, finalH);
            program_->use();
            if (isTextureInput) {
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, inputRgbTexId);
            } else {
                inputTexture_->bind(u.uTexR, u.uTexG, u.uTexB, 0);
            }
            hasOpticalGlow = true;
        }
    }

    if (hasOpticalGlow) {
        glActiveTexture(GL_TEXTURE6);
        glBindTexture(GL_TEXTURE_2D, glowTexA_);
        glUniform1i(u.uTexOpticalGlow, 6);
        glUniform1i(u.uHasOpticalGlow, 1);
    } else {
        glActiveTexture(GL_TEXTURE6);
        glBindTexture(GL_TEXTURE_2D, 0);
        glUniform1i(u.uTexOpticalGlow, 6);
        glUniform1i(u.uHasOpticalGlow, 0);
    }

    // 11. Execute offscreen GPU Draw Call (Pass 3)
    program_->drawQuad();

    // Cleanly unbind all texture units
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE3);
    glBindTexture(GL_TEXTURE_3D, 0);
    glActiveTexture(GL_TEXTURE4);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE5);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE6);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE7);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE0);

    // Detach FBO render target before sync and CPU lock
    ahbTarget_->unbindFbo();

    // 12. Sync fence wait
    if (!ahbTarget_->waitGpuFinish()) {
        LOGW("waitGpuFinish encountered fallback or warning");
    }

    if (outColorPipeMs) {
        *outColorPipeMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - renderStartTime
        ).count();
    }

    // 13. Zero-Copy CPU direct memory mapping & libjpeg-turbo encoding
    auto encodeStartTime = std::chrono::high_resolution_clock::now();

    void* virtualAddr = nullptr;
    int stridePixels = 0;
    if (!ahbTarget_->lockRead(&virtualAddr, &stridePixels)) {
        LOGE("Failed to lock AHardwareBuffer for CPU reading");
        return false;
    }

    if (outRgbaBuffer != nullptr) {
        const auto* srcBytes = reinterpret_cast<const unsigned char*>(virtualAddr);
        const size_t rowBytes = static_cast<size_t>(finalW) * 4;
        const size_t srcPitch = static_cast<size_t>(stridePixels) * 4;
        for (int y = 0; y < finalH; ++y) {
            std::memcpy(outRgbaBuffer + static_cast<size_t>(y) * rowBytes, srcBytes + static_cast<size_t>(y) * srcPitch, rowBytes);
        }
        ahbTarget_->unlock();
        return true;
    }

    tjhandle compressor = tjInitCompress();
    if (!compressor) {
        LOGE("tjInitCompress failed");
        ahbTarget_->unlock();
        return false;
    }

    unsigned char* jpegBuf = nullptr;
    unsigned long jpegSize = 0;
    int pitch = stridePixels * 4; // 4 bytes per pixel (RGBA)

    int tj_stat = tjCompress2(
        compressor,
        reinterpret_cast<const unsigned char*>(virtualAddr),
        finalW, pitch, finalH,
        TJPF_RGBA,
        &jpegBuf, &jpegSize,
        TJSAMP_422, 95,
        TJFLAG_FASTDCT
    );

    ahbTarget_->unlock();

    if (tj_stat != 0 || !jpegBuf || jpegSize == 0) {
        LOGE("tjCompress2 failed: %s", tjGetErrorStr());
        tjDestroy(compressor);
        if (jpegBuf) tjFree(jpegBuf);
        return false;
    }

    bool writeOk = writeJpegToFile(jpgPath, outJpgFd, jpegBuf, jpegSize);
    tjDestroy(compressor);
    tjFree(jpegBuf);

    if (outJpegEncodeMs) {
        *outJpegEncodeMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - encodeStartTime
        ).count();
    }

    LOGD("GpuColorPipe completed (%s): %dx%d, render=%lld ms, encode=%lld ms, writeOk=%d",
         isTextureInput ? "texture" : "planar",
         finalW, finalH,
         outColorPipeMs ? (long long)*outColorPipeMs : 0LL,
         outJpegEncodeMs ? (long long)*outJpegEncodeMs : 0LL,
         writeOk);

    return writeOk;
}

void GpuColorPipeEngine::release() {
    std::lock_guard<std::mutex> lock(engineMutex_);
    GpuContext& ctx = GpuContext::instance();
    GpuContextScope ctxScope(ctx);
    if (ctxScope.isAcquired()) {
        GpuLutTextureManager::instance().clearCache();
        releaseGlowTargets();
        releaseMeterTarget();
        if (blueNoiseTexId_ != 0) {
            glDeleteTextures(1, &blueNoiseTexId_);
            blueNoiseTexId_ = 0;
        }
        if (lscTexId_ != 0) {
            glDeleteTextures(1, &lscTexId_);
            lscTexId_ = 0;
        }
        if (ahbTarget_) {
            ahbTarget_->release();
        }
        if (inputTexture_) {
            inputTexture_->release();
        }
        if (program_) {
            program_->release();
        }
        if (extractProgram_) {
            extractProgram_->release();
        }
        if (blurProgram_) {
            blurProgram_->release();
        }
        if (meterProgram_) {
            meterProgram_->release();
        }
    }
    ahbTarget_.reset();
    inputTexture_.reset();
    program_.reset();
    extractProgram_.reset();
    blurProgram_.reset();
    meterProgram_.reset();
    meterFboCapable_ = true;
    shadersBuilt_ = false;
    LOGD("GpuColorPipeEngine released");
}

} // namespace gpu
} // namespace darkbag
