#include "GpuFilmPipeline.h"
#include "GpuFilmShader.h"
#include "GpuColorPipeShader.h"

#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <vector>

#define TAG "DarkbagGPU_Film"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace darkbag {
namespace gpu {

namespace {

GLuint compileFilmShader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    if (!s) return 0;
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char logBuf[1024] = {};
        glGetShaderInfoLog(s, sizeof(logBuf), nullptr, logBuf);
        LOGE("Shader compile failed (%u): %s", type, logBuf);
        glDeleteShader(s);
        return 0;
    }
    return s;
}

GLuint buildProgram(const char* vSrc, const char* fSrc) {
    GLuint vs = compileFilmShader(GL_VERTEX_SHADER, vSrc);
    GLuint fs = compileFilmShader(GL_FRAGMENT_SHADER, fSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glLinkProgram(prog);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        char logBuf[1024] = {};
        glGetProgramInfoLog(prog, sizeof(logBuf), nullptr, logBuf);
        LOGE("Program link failed: %s", logBuf);
        glDeleteProgram(prog);
        return 0;
    }
    return prog;
}

void createRgba16fTarget(int w, int h, GLuint& outTex, GLuint& outFbo) {
    if (!outTex) glGenTextures(1, &outTex);
    glBindTexture(GL_TEXTURE_2D, outTex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, w, h, 0, GL_RGBA, GL_FLOAT, nullptr);
    glBindTexture(GL_TEXTURE_2D, 0);

    if (!outFbo) glGenFramebuffers(1, &outFbo);
    glBindFramebuffer(GL_FRAMEBUFFER, outFbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, outTex, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
}

void deleteTarget(GLuint& tex, GLuint& fbo) {
    if (fbo) {
        glDeleteFramebuffers(1, &fbo);
        fbo = 0;
    }
    if (tex) {
        glDeleteTextures(1, &tex);
        tex = 0;
    }
}

} // namespace

GpuFilmPipeline::~GpuFilmPipeline() {
    // GL cleanup must happen on an active EGL context via release()
}

bool GpuFilmPipeline::ensurePrograms() {
    if (exposeProg_ && blurProg_ && developProg_ && lensProg_ && quadVao_) {
        return true;
    }
    if (!exposeProg_) exposeProg_ = buildProgram(kColorPipeVertexShader, kFilmExposeFragmentShader);
    if (!blurProg_) blurProg_ = buildProgram(kFilmQuadVertexShader, kFilmBlurFragmentShader);
    if (!developProg_) developProg_ = buildProgram(kFilmQuadVertexShader, kFilmDevelopGrainPrintFragmentShader);
    if (!lensProg_) lensProg_ = buildProgram(kFilmQuadVertexShader, kFilmLensCharFragmentShader);
    if (!exposeProg_ || !blurProg_ || !developProg_ || !lensProg_) {
        return false;
    }

    if (!quadVao_) {
        static const float kQuadVertices[] = {
            -1.0f, -1.0f, 0.0f, 0.0f,
             1.0f, -1.0f, 1.0f, 0.0f,
            -1.0f,  1.0f, 0.0f, 1.0f,
             1.0f,  1.0f, 1.0f, 1.0f
        };
        glGenVertexArrays(1, &quadVao_);
        glGenBuffers(1, &quadVbo_);
        glBindVertexArray(quadVao_);
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
        glBufferData(GL_ARRAY_BUFFER, sizeof(kQuadVertices), kQuadVertices, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<void*>(0));
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<void*>(2 * sizeof(float)));
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }
    return true;
}

void GpuFilmPipeline::drawFullscreenQuad() {
    glBindVertexArray(quadVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
}

bool GpuFilmPipeline::ensureStockTextures(const darkbag::color::FilmResolvedState& state) {
    const int stockIdx = state.recipe.stockIndex;
    if (cachedStockIdx_ == stockIdx && exposureLut64Tex_ && curvesTex256x2_) {
        return true;
    }
    glActiveTexture(GL_TEXTURE0);
    const darkbag::color::FilmStockData& s = *state.stock;
    const int n = state.pack->expLutRes();
    std::vector<float> lutRgba(static_cast<size_t>(n) * n * 4);
    for (int i = 0; i < n * n; ++i) {
        lutRgba[i * 4 + 0] = s.exposureLut64[i * 3 + 0];
        lutRgba[i * 4 + 1] = s.exposureLut64[i * 3 + 1];
        lutRgba[i * 4 + 2] = s.exposureLut64[i * 3 + 2];
        lutRgba[i * 4 + 3] = 1.0f;
    }
    if (!exposureLut64Tex_) glGenTextures(1, &exposureLut64Tex_);
    glBindTexture(GL_TEXTURE_2D, exposureLut64Tex_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, n, n, 0, GL_RGBA, GL_FLOAT, lutRgba.data());

    std::vector<float> curvesRgba(256 * 2 * 4);
    for (int i = 0; i < 256; ++i) {
        curvesRgba[i * 4 + 0] = s.densityCurves[0][i];
        curvesRgba[i * 4 + 1] = s.densityCurves[1][i];
        curvesRgba[i * 4 + 2] = s.densityCurves[2][i];
        curvesRgba[i * 4 + 3] = 1.0f;
        curvesRgba[(256 + i) * 4 + 0] = s.densityCurvesBeforeDir[0][i];
        curvesRgba[(256 + i) * 4 + 1] = s.densityCurvesBeforeDir[1][i];
        curvesRgba[(256 + i) * 4 + 2] = s.densityCurvesBeforeDir[2][i];
        curvesRgba[(256 + i) * 4 + 3] = 1.0f;
    }
    if (!curvesTex256x2_) glGenTextures(1, &curvesTex256x2_);
    glBindTexture(GL_TEXTURE_2D, curvesTex256x2_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, 256, 2, 0, GL_RGBA, GL_FLOAT, curvesRgba.data());
    glBindTexture(GL_TEXTURE_2D, 0);

    cachedStockIdx_ = stockIdx;
    return true;
}

bool GpuFilmPipeline::ensurePrintLutTexture(const darkbag::color::FilmResolvedState& state) {
    if (cachedPrintStockIdx_ == state.recipe.stockIndex &&
        cachedPrintPaperIdx_ == state.recipe.paperIndex &&
        cachedPrintViewMode_ == state.recipe.viewMode &&
        printScanLut33Tex_) {
        return true;
    }
    glActiveTexture(GL_TEXTURE0);
    std::vector<float> lutRgb(33 * 33 * 33 * 3);
    if (!darkbag::color::bakePrintScanLut33(state, lutRgb.data(), printDMin_, printDMax_)) {
        return false;
    }
    std::vector<float> lutRgba(33 * 33 * 33 * 4);
    for (size_t i = 0; i < 33 * 33 * 33; ++i) {
        lutRgba[i * 4 + 0] = lutRgb[i * 3 + 0];
        lutRgba[i * 4 + 1] = lutRgb[i * 3 + 1];
        lutRgba[i * 4 + 2] = lutRgb[i * 3 + 2];
        lutRgba[i * 4 + 3] = 1.0f;
    }
    if (!printScanLut33Tex_) glGenTextures(1, &printScanLut33Tex_);
    glBindTexture(GL_TEXTURE_3D, printScanLut33Tex_);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
    glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA16F, 33, 33, 33, 0, GL_RGBA, GL_FLOAT, lutRgba.data());
    glBindTexture(GL_TEXTURE_3D, 0);

    cachedPrintStockIdx_ = state.recipe.stockIndex;
    cachedPrintPaperIdx_ = state.recipe.paperIndex;
    cachedPrintViewMode_ = state.recipe.viewMode;
    return true;
}

bool GpuFilmPipeline::ensureRenderTargets(int finalW, int finalH, bool needHalation, bool needLensChar) {
    const int hw = std::max(1, finalW / 4);
    const int hh = std::max(1, finalH / 4);
    const bool sizeChanged = (rtW_ != finalW || rtH_ != finalH);

    if (sizeChanged || !rawFilmTex_ || !rawFilmFbo_) {
        createRgba16fTarget(finalW, finalH, rawFilmTex_, rawFilmFbo_);
        rtW_ = finalW;
        rtH_ = finalH;
    }
    if (needHalation && (halW_ != hw || halH_ != hh || !halAccumTex_ || !halPingTex_)) {
        createRgba16fTarget(hw, hh, halAccumTex_, halAccumFbo_);
        createRgba16fTarget(hw, hh, halPingTex_, halPingFbo_);
        halW_ = hw;
        halH_ = hh;
    }
    if (needLensChar && (sizeChanged || !lensSrcTex_ || !lensSrcFbo_)) {
        createRgba16fTarget(finalW, finalH, lensSrcTex_, lensSrcFbo_);
    }
    return true;
}

void GpuFilmPipeline::releaseRenderTargets() {
    deleteTarget(rawFilmTex_, rawFilmFbo_);
    deleteTarget(halAccumTex_, halAccumFbo_);
    deleteTarget(halPingTex_, halPingFbo_);
    deleteTarget(lensSrcTex_, lensSrcFbo_);
    rtW_ = rtH_ = halW_ = halH_ = 0;
}

bool GpuFilmPipeline::execute(const ExecuteParams& p) {
    if (!p.finalTarget || !p.filmState.pack || !p.filmState.stock) return false;
    if (!ensurePrograms()) return false;
    if (!ensureStockTextures(p.filmState)) return false;
    if (!ensurePrintLutTexture(p.filmState)) return false;

    const darkbag::color::FilmStockData& s = *p.filmState.stock;
    const bool needHalation = (!s.isMono && p.filmState.recipe.halationScale > 0.0f &&
                               (s.halationStrength[0] > 1e-6f || s.halationStrength[1] > 1e-6f || s.halationStrength[2] > 1e-6f));
    const bool needLensChar = (p.filmState.recipe.lensCharacter != darkbag::color::FILM_LENS_CLEAN);
    ensureRenderTargets(p.finalW, p.finalH, needHalation, needLensChar);

    // ---- Pass 1: Expose (Sensor -> Linear Rec.2020 -> Film Raw Exposure) ----
    glBindFramebuffer(GL_FRAMEBUFFER, rawFilmFbo_);
    glViewport(0, 0, p.finalW, p.finalH);
    glUseProgram(exposeProg_);

    if (p.isTextureInput) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, p.inputRgbTexId);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexUnifiedRgb"), 0);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexR"), 1);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexG"), 2);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexB"), 4);
        glUniform1i(glGetUniformLocation(exposeProg_, "uInputLayout"), 1);
    } else {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, p.texR);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexR"), 0);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, p.texG);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexG"), 1);
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, p.texB);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexB"), 2);
        glUniform1i(glGetUniformLocation(exposeProg_, "uTexUnifiedRgb"), 4);
        glUniform1i(glGetUniformLocation(exposeProg_, "uInputLayout"), 0);
    }

    glActiveTexture(GL_TEXTURE5);
    glBindTexture(GL_TEXTURE_2D, p.hasLsc ? p.lscTexId : 0);
    glUniform1i(glGetUniformLocation(exposeProg_, "uTexLsc"), 5);
    glUniform1i(glGetUniformLocation(exposeProg_, "uHasLsc"), p.hasLsc ? 1 : 0);

    glActiveTexture(GL_TEXTURE6);
    glBindTexture(GL_TEXTURE_2D, exposureLut64Tex_);
    glUniform1i(glGetUniformLocation(exposeProg_, "uExposureLut64"), 6);

    glUniform3f(glGetUniformLocation(exposeProg_, "uWbGain"), p.wbGain[0], p.wbGain[1], p.wbGain[2]);
    glUniform1f(glGetUniformLocation(exposeProg_, "uDigitalGain"), p.digitalGain);
    glUniformMatrix3fv(glGetUniformLocation(exposeProg_, "uColorTransform"), 1, GL_TRUE, p.colorTransformRowMajor);
    glUniformMatrix3fv(glGetUniformLocation(exposeProg_, "uRec2020ToXyz"), 1, GL_TRUE, s.rec2020ToXyz);
    const float expScale = p.filmState.exposureScale * (s.isPositive ? s.posExpCorr : 1.0f);
    glUniform1f(glGetUniformLocation(exposeProg_, "uExposureScale"), expScale);

    glUniform1i(glGetUniformLocation(exposeProg_, "uOrientation"), p.orientation);
    glUniform1i(glGetUniformLocation(exposeProg_, "uMirror"), p.mirror ? 1 : 0);
    glUniform1f(glGetUniformLocation(exposeProg_, "uZoomFactor"), p.zoomFactor);
    glUniform1f(glGetUniformLocation(exposeProg_, "uPhysicalZoomFactor"), p.physicalZoomFactor);
    glUniform1i(glGetUniformLocation(exposeProg_, "uDistortionMode"), p.distortionMode);
    glUniform4fv(glGetUniformLocation(exposeProg_, "uDistortionK"), 1, p.distK);
    glUniform2fv(glGetUniformLocation(exposeProg_, "uDistortionCenter"), 1, p.distCenter);
    glUniform1f(glGetUniformLocation(exposeProg_, "uDistortionFocalPx"), p.distFocalPx);
    glUniform1f(glGetUniformLocation(exposeProg_, "uDistortionFitScale"), p.distFitScale);
    glUniform2f(glGetUniformLocation(exposeProg_, "uImageSize"),
                static_cast<float>(p.inputWidth), static_cast<float>(p.inputHeight));

    drawFullscreenQuad();

    // ---- Pass 2: 1/4-res Multi-Bounce Separable Halation ----
    if (needHalation) {
        const int hw = halW_;
        const int hh = halH_;
        const float dsPixUm = 36000.0f / static_cast<float>(std::max(hw, hh));
        const int nBounces = std::clamp(s.halationNBounces, 1, 6);
        float wSum = 0.0f;
        float wArr[6] = {};
        for (int k = 0; k < nBounces; ++k) {
            wArr[k] = std::pow(s.halationBounceDecay, static_cast<float>(k));
            wSum += wArr[k];
        }

        glBindFramebuffer(GL_FRAMEBUFFER, halAccumFbo_);
        glViewport(0, 0, hw, hh);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        glUseProgram(blurProg_);
        const GLint uSrc = glGetUniformLocation(blurProg_, "uSrcTex");
        const GLint uStep = glGetUniformLocation(blurProg_, "uTexelStep");
        const GLint uSig = glGetUniformLocation(blurProg_, "uSigma");
        const GLint uW = glGetUniformLocation(blurProg_, "uWeight");

        for (int k = 0; k < nBounces; ++k) {
            const float wk = wArr[k] / wSum;
            const float mul = std::sqrt(static_cast<float>(k + 1));
            const float sig[3] = {
                (s.halationSigmaUm[0] * mul) / dsPixUm,
                (s.halationSigmaUm[1] * mul) / dsPixUm,
                (s.halationSigmaUm[2] * mul) / dsPixUm
            };
            // Horizontal: rawFilmTex_ -> halPingFbo_
            glDisable(GL_BLEND);
            glBindFramebuffer(GL_FRAMEBUFFER, halPingFbo_);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, rawFilmTex_);
            glUniform1i(uSrc, 0);
            glUniform2f(uStep, 1.0f / static_cast<float>(hw), 0.0f);
            glUniform3fv(uSig, 1, sig);
            glUniform1f(uW, 1.0f);
            drawFullscreenQuad();

            // Vertical + additive accumulate: halPingTex_ -> halAccumFbo_
            glEnable(GL_BLEND);
            glBlendFunc(GL_ONE, GL_ONE);
            glBindFramebuffer(GL_FRAMEBUFFER, halAccumFbo_);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, halPingTex_);
            glUniform1i(uSrc, 0);
            glUniform2f(uStep, 0.0f, 1.0f / static_cast<float>(hh));
            glUniform3fv(uSig, 1, sig);
            glUniform1f(uW, wk);
            drawFullscreenQuad();
        }
        glDisable(GL_BLEND);
    }

    // ---- Pass 3: Develop + MTF + 3-Sublayer PCG3D Grain + 33^3 Print/Scan LUT + Tone ----
    if (needLensChar) {
        glBindFramebuffer(GL_FRAMEBUFFER, lensSrcFbo_);
    } else {
        p.finalTarget->bindFbo();
    }
    glViewport(0, 0, p.finalW, p.finalH);
    glUseProgram(developProg_);

    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, rawFilmTex_);
    glUniform1i(glGetUniformLocation(developProg_, "uRawFilmTex"), 0);

    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, needHalation ? halAccumTex_ : rawFilmTex_);
    glUniform1i(glGetUniformLocation(developProg_, "uHalAccumTex"), 1);

    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, curvesTex256x2_);
    glUniform1i(glGetUniformLocation(developProg_, "uFilmCurvesTex"), 2);

    glActiveTexture(GL_TEXTURE3);
    glBindTexture(GL_TEXTURE_3D, printScanLut33Tex_);
    glUniform1i(glGetUniformLocation(developProg_, "uPrintScanLut33"), 3);

    glUniform1i(glGetUniformLocation(developProg_, "uHasHalation"), needHalation ? 1 : 0);
    glUniform3f(glGetUniformLocation(developProg_, "uHalationStrength"),
                s.halationStrength[0] * p.filmState.recipe.halationScale,
                s.halationStrength[1] * p.filmState.recipe.halationScale,
                s.halationStrength[2] * p.filmState.recipe.halationScale);
    glUniform1i(glGetUniformLocation(developProg_, "uIsPositive"), s.isPositive ? 1 : 0);
    glUniform1i(glGetUniformLocation(developProg_, "uIsMono"), s.isMono ? 1 : 0);
    glUniform1f(glGetUniformLocation(developProg_, "uLogExpMin"), p.filmState.pack->logExpMin());
    glUniform1f(glGetUniformLocation(developProg_, "uLogExpMax"), p.filmState.pack->logExpMax());
    glUniform3fv(glGetUniformLocation(developProg_, "uDensityMax"), 1, s.densityMax);
    glUniformMatrix3fv(glGetUniformLocation(developProg_, "uDirMatrixT"), 1, GL_FALSE, s.dirMatrix);

    const float pixSizeUm = 36000.0f / static_cast<float>(std::max(p.finalW, p.finalH));
    const float mtfSigma = std::clamp((3.2f * std::sqrt(std::max(s.grainAreaUm2, 0.04f) / 0.2f)) / pixSizeUm, 0.0f, 1.8f);
    const float mtfBlend = (mtfSigma >= 0.25f) ? std::clamp(0.28f * (mtfSigma / 1.0f), 0.0f, 0.28f) : 0.0f;
    glUniform1f(glGetUniformLocation(developProg_, "uMtfBlend"), mtfBlend);
    glUniform2f(glGetUniformLocation(developProg_, "uTexelSize"),
                1.0f / static_cast<float>(p.finalW), 1.0f / static_cast<float>(p.finalH));
    glUniform2f(glGetUniformLocation(developProg_, "uOutputSize"),
                static_cast<float>(p.finalW), static_cast<float>(p.finalH));
    glUniform1f(glGetUniformLocation(developProg_, "uPixelSizeUm"), pixSizeUm);

    glUniform1f(glGetUniformLocation(developProg_, "uGrainGain"), p.filmState.recipe.grainScale);
    glUniform1f(glGetUniformLocation(developProg_, "uGrainAreaUm2"), s.grainAreaUm2);
    glUniform3fv(glGetUniformLocation(developProg_, "uGrainScale"), 1, s.grainScale);
    glUniform3fv(glGetUniformLocation(developProg_, "uGrainSublayerScale"), 1, s.grainSublayerScale);
    glUniform3fv(glGetUniformLocation(developProg_, "uGrainDMin"), 1, s.grainDMin);
    glUniform3fv(glGetUniformLocation(developProg_, "uGrainUniformity"), 1, s.grainUniformity);
    glUniform3fv(glGetUniformLocation(developProg_, "uLayerFractions"), 1, s.layerFractions);

    glUniform3fv(glGetUniformLocation(developProg_, "uPrintDMin"), 1, printDMin_);
    glUniform3fv(glGetUniformLocation(developProg_, "uPrintDMax"), 1, printDMax_);

    glUniform1f(glGetUniformLocation(developProg_, "uContrast"), p.contrast);
    glUniform1f(glGetUniformLocation(developProg_, "uSaturation"), p.saturation);
    glUniform1i(glGetUniformLocation(developProg_, "uHasHswb"), p.hasHswb ? 1 : 0);
    glUniform1f(glGetUniformLocation(developProg_, "uHighlights"), p.highlights);
    glUniform1f(glGetUniformLocation(developProg_, "uShadows"), p.shadows);
    glUniform1f(glGetUniformLocation(developProg_, "uWhites"), p.whites);
    glUniform1f(glGetUniformLocation(developProg_, "uBlacks"), p.blacks);
    glUniform1i(glGetUniformLocation(developProg_, "uApplyDither"), needLensChar ? 0 : 1);

    drawFullscreenQuad();

    // ---- Pass 4: Optional Lens Character (CA + Edge Softness + Vignette) ----
    if (needLensChar) {
        p.finalTarget->bindFbo();
        glViewport(0, 0, p.finalW, p.finalH);
        glUseProgram(lensProg_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, lensSrcTex_);
        glUniform1i(glGetUniformLocation(lensProg_, "uSrcTex"), 0);
        glUniform2f(glGetUniformLocation(lensProg_, "uImageSize"),
                    static_cast<float>(p.finalW), static_cast<float>(p.finalH));

        float vig = 0.0f, ca = 0.0f, soft = 0.0f;
        if (p.filmState.recipe.lensCharacter == darkbag::color::FILM_LENS_SLR) {
            vig = 0.16f; ca = 0.35f; soft = 0.08f;
        } else if (p.filmState.recipe.lensCharacter == darkbag::color::FILM_LENS_COMPACT) {
            vig = 0.28f; ca = 0.70f; soft = 0.16f;
        } else if (p.filmState.recipe.lensCharacter == darkbag::color::FILM_LENS_DISPOSABLE) {
            vig = 0.44f; ca = 1.40f; soft = 0.28f;
        }
        glUniform1f(glGetUniformLocation(lensProg_, "uVigStrength"), vig);
        glUniform1f(glGetUniformLocation(lensProg_, "uCaPx"), ca);
        glUniform1f(glGetUniformLocation(lensProg_, "uSoftEdge"), soft);
        drawFullscreenQuad();
    }

    // Unbind texture units cleanly
    for (int u = 0; u <= 6; ++u) {
        glActiveTexture(GL_TEXTURE0 + u);
        glBindTexture(GL_TEXTURE_2D, 0);
        if (u == 3) glBindTexture(GL_TEXTURE_3D, 0);
    }
    glActiveTexture(GL_TEXTURE0);

    // Free full-resolution capture FBOs immediately after export to keep VRAM footprint bounded
    if (static_cast<size_t>(p.finalW) * p.finalH > 2500000ULL) {
        releaseRenderTargets();
    }
    return true;
}

void GpuFilmPipeline::release() {
    releaseRenderTargets();
    if (exposureLut64Tex_) { glDeleteTextures(1, &exposureLut64Tex_); exposureLut64Tex_ = 0; }
    if (curvesTex256x2_) { glDeleteTextures(1, &curvesTex256x2_); curvesTex256x2_ = 0; }
    if (printScanLut33Tex_) { glDeleteTextures(1, &printScanLut33Tex_); printScanLut33Tex_ = 0; }
    cachedStockIdx_ = -1;
    cachedPrintStockIdx_ = -1;
    cachedPrintPaperIdx_ = -1;
    cachedPrintViewMode_ = -1;

    if (quadVao_) { glDeleteVertexArrays(1, &quadVao_); quadVao_ = 0; }
    if (quadVbo_) { glDeleteBuffers(1, &quadVbo_); quadVbo_ = 0; }
    if (exposeProg_) { glDeleteProgram(exposeProg_); exposeProg_ = 0; }
    if (blurProg_) { glDeleteProgram(blurProg_); blurProg_ = 0; }
    if (developProg_) { glDeleteProgram(developProg_); developProg_ = 0; }
    if (lensProg_) { glDeleteProgram(lensProg_); lensProg_ = 0; }
}

} // namespace gpu
} // namespace darkbag
