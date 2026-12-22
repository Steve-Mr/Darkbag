#include "GpuSabreEngine.h"
#include "GpuSabreShader.h"
#include "gpu/GpuContext.h"
#include <android/log.h>
#include <chrono>
#include <cmath>
#include <cstring>
#include <algorithm>
#include <vector>

#define TAG "DarkbagGPU_Sabre"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace darkbag {
namespace sabre {

namespace {

GLuint compileComputeShader(const char* source) {
    GLuint shader = glCreateShader(GL_COMPUTE_SHADER);
    if (!shader) {
        LOGE("glCreateShader failed: 0x%x", glGetError());
        return 0;
    }

    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);

    GLint compiled = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (!compiled) {
        GLint infoLen = 0;
        glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &infoLen);
        if (infoLen > 0) {
            std::vector<char> infoLog(infoLen);
            glGetShaderInfoLog(shader, infoLen, nullptr, infoLog.data());
            LOGE("Compute shader compile error:\n%s", infoLog.data());
        }
        glDeleteShader(shader);
        return 0;
    }

    GLuint program = glCreateProgram();
    if (!program) {
        LOGE("glCreateProgram failed: 0x%x", glGetError());
        glDeleteShader(shader);
        return 0;
    }

    glAttachShader(program, shader);
    glLinkProgram(program);

    GLint linked = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (!linked) {
        GLint infoLen = 0;
        glGetProgramiv(program, GL_INFO_LOG_LENGTH, &infoLen);
        if (infoLen > 0) {
            std::vector<char> infoLog(infoLen);
            glGetProgramInfoLog(program, infoLen, nullptr, infoLog.data());
            LOGE("Compute program link error:\n%s", infoLog.data());
        }
        glDeleteProgram(program);
        glDeleteShader(shader);
        return 0;
    }

    glDeleteShader(shader);
    return program;
}

static bool createTexWithFallback(GLuint& tex, GLenum internalFormat, int w, int h) {
    if (tex == 0) {
        glGenTextures(1, &tex);
        if (tex == 0) {
            LOGE("createTexWithFallback: glGenTextures failed to generate texture (format 0x%x)", internalFormat);
            return false;
        }
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    // Drain any pre-existing OpenGL error
    while (glGetError() != GL_NO_ERROR) {}

    // 1. First attempt: Immutable storage via glTexStorage2D
    glTexStorage2D(GL_TEXTURE_2D, 1, internalFormat, w, h);
    GLenum err = glGetError();
    if (err == GL_NO_ERROR) {
        glBindTexture(GL_TEXTURE_2D, 0);
        return true;
    }

    // 2. Second attempt: Fallback to mutable glTexImage2D (for ARM Mali / Adreno compatibility)
    GLenum format = GL_RGBA;
    GLenum type = GL_FLOAT;
    switch (internalFormat) {
        case GL_R16UI:
            format = GL_RED_INTEGER;
            type = GL_UNSIGNED_SHORT;
            break;
        case GL_RGBA16F:
            format = GL_RGBA;
            type = GL_HALF_FLOAT;
            break;
        case GL_RGBA32F:
            format = GL_RGBA;
            type = GL_FLOAT;
            break;
        case GL_RG32F:
            format = GL_RG;
            type = GL_FLOAT;
            break;
        default:
            format = GL_RGBA;
            type = GL_FLOAT;
            break;
    }

    LOGW("glTexStorage2D(0x%x, %dx%d) failed with 0x%x, falling back to glTexImage2D", internalFormat, w, h, err);
    while (glGetError() != GL_NO_ERROR) {}

    glTexImage2D(GL_TEXTURE_2D, 0, internalFormat, w, h, 0, format, type, nullptr);
    err = glGetError();
    glBindTexture(GL_TEXTURE_2D, 0);

    if (err != GL_NO_ERROR) {
        LOGE("glTexImage2D fallback also failed (format=0x%x, %dx%d): 0x%x", internalFormat, w, h, err);
        return false;
    }

    LOGD("glTexImage2D fallback succeeded for texture %u (format=0x%x, %dx%d)", tex, internalFormat, w, h);
    return true;
}

struct CachedSabreTextures {
    int width = 0;
    int height = 0;
    GLuint refBayerTex = 0;
    GLuint candBayerTex = 0;
    GLuint covTex = 0;
    GLuint accumTex = 0;
    GLuint weightTex = 0;
    GLuint resolvedRgbTex = 0;
    bool inUse = false;
};

static CachedSabreTextures s_cachedTextures;
static std::mutex s_cacheMutex;
static bool s_isLowMemoryDevice = false;

} // namespace

static GLuint s_programStructureTensor = 0;
static GLuint s_programAccumulate = 0;
static GLuint s_programResolve = 0;
static GLuint s_programMtf = 0;
static std::mutex s_shaderMutex;
static int s_shaderRefCount = 0;

bool GpuSabreEngine::isAvailable() {
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    if (!ctx.isInitialized()) {
        if (!const_cast<darkbag::gpu::GpuContext&>(ctx).initialize()) {
            return false;
        }
    }
    return ctx.supportsComputeShader();
}

bool GpuSabreEngine::warmupShaders() {
    if (!isAvailable()) {
        return false;
    }
    static bool s_warmedUp = false;
    static std::mutex s_warmupMutex;
    std::lock_guard<std::mutex> lock(s_warmupMutex);
    if (s_warmedUp) {
        return true;
    }
    if (ensureShaders()) {
        s_warmedUp = true;
        LOGD("GpuSabreEngine::warmupShaders: compute shaders compiled and ready");
        return true;
    }
    return false;
}

GpuSabreEngine::GpuSabreEngine(const SabreConfig& config)
    : config_(config)
{
    float z = std::max(1.0f, config_.zoomFactor);
    config_.zoomFactor = z;

    width_ = config.width;
    height_ = config.height;
    quadWidth_ = width_ / 2;
    quadHeight_ = height_ / 2;

    cropWidth_ = static_cast<float>(width_) / z;
    cropHeight_ = static_cast<float>(height_) / z;
    cropXStart_ = (static_cast<float>(width_) - cropWidth_) * 0.5f;
    cropYStart_ = (static_cast<float>(height_) - cropHeight_) * 0.5f;

    if (!isAvailable()) {
        LOGE("GpuSabreEngine: GPU compute shaders not supported");
        return;
    }

    if (!ensureShaders()) {
        LOGE("GpuSabreEngine: failed to build shaders");
        return;
    }
    shadersAcquired_ = true;

    if (!prepareTextures(width_, height_)) {
        LOGE("GpuSabreEngine: failed to prepare textures");
        return;
    }

    framesAccumulated_ = 0;
    sessionActive_ = true;

    LOGD("GpuSabreEngine session initialized: %dx%d, CFA=%d, Zoom=%.2fx (crop: %.1fx%.1f at (%.1f, %.1f))",
         width_, height_, static_cast<int>(config_.cfa), z,
         cropWidth_, cropHeight_, cropXStart_, cropYStart_);
}

GpuSabreEngine::~GpuSabreEngine() {
    releaseSession();
    if (shadersAcquired_) {
        releaseShaders();
        shadersAcquired_ = false;
    }
}

int GpuSabreEngine::framesAccumulated() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return framesAccumulated_;
}

bool GpuSabreEngine::isSessionActive() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return sessionActive_;
}

bool GpuSabreEngine::ensureShaders() {
    std::lock_guard<std::mutex> lock(s_shaderMutex);
    if (s_shaderRefCount == 0) {
        darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
        darkbag::gpu::GpuContextScope ctxScope(ctx);
        if (!ctxScope.isAcquired()) {
            LOGE("GpuSabreEngine: failed to acquire GPU context for shader compilation");
            return false;
        }

        s_programStructureTensor = compileComputeShader(kSabreStructureTensorComputeShader);
        s_programAccumulate = compileComputeShader(kSabreAccumulateComputeShader);
        s_programResolve = compileComputeShader(kSabreResolveComputeShader);
        s_programMtf = compileComputeShader(kSabreMtfRestorationComputeShader);

        if (!s_programStructureTensor || !s_programAccumulate || !s_programResolve || !s_programMtf) {
            LOGE("GpuSabreEngine: failed to build one or more compute shaders");
            if (s_programStructureTensor != 0) { glDeleteProgram(s_programStructureTensor); s_programStructureTensor = 0; }
            if (s_programAccumulate != 0) { glDeleteProgram(s_programAccumulate); s_programAccumulate = 0; }
            if (s_programResolve != 0) { glDeleteProgram(s_programResolve); s_programResolve = 0; }
            if (s_programMtf != 0) { glDeleteProgram(s_programMtf); s_programMtf = 0; }
            return false;
        }
        LOGD("GpuSabreEngine: all 4 compute shaders built successfully (shared)");
    }
    s_shaderRefCount++;
    return true;
}

void GpuSabreEngine::releaseShaders() {
    std::lock_guard<std::mutex> lock(s_shaderMutex);
    if (s_shaderRefCount > 0) {
        s_shaderRefCount--;
        if (s_shaderRefCount == 0) {
            darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
            darkbag::gpu::GpuContextScope ctxScope(ctx);
            if (ctxScope.isAcquired()) {
                if (s_programStructureTensor != 0) {
                    glDeleteProgram(s_programStructureTensor);
                    s_programStructureTensor = 0;
                }
                if (s_programAccumulate != 0) {
                    glDeleteProgram(s_programAccumulate);
                    s_programAccumulate = 0;
                }
                if (s_programResolve != 0) {
                    glDeleteProgram(s_programResolve);
                    s_programResolve = 0;
                }
                if (s_programMtf != 0) {
                    glDeleteProgram(s_programMtf);
                    s_programMtf = 0;
                }
            }
            LOGD("GpuSabreEngine: all 4 compute shaders released");
        }
    }
}

bool GpuSabreEngine::prepareTextures(int width, int height) {
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        LOGE("GpuSabreEngine::prepareTextures: failed to acquire GPU context");
        return false;
    }

    if (width == width_ && height == height_ && refBayerTex_ != 0) {
        return true;
    }

    releaseTextures();

    width_ = width;
    height_ = height;
    quadWidth_ = width / 2;
    quadHeight_ = height / 2;

    bool gotFromCache = false;
    {
        std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
        if (!s_isLowMemoryDevice &&
            s_cachedTextures.width == width_ && s_cachedTextures.height == height_ &&
            !s_cachedTextures.inUse && s_cachedTextures.refBayerTex != 0) {
            // Reuse cached intermediate textures
            refBayerTex_ = s_cachedTextures.refBayerTex;
            candBayerTex_ = s_cachedTextures.candBayerTex;
            covTex_ = s_cachedTextures.covTex;
            accumTex_ = s_cachedTextures.accumTex;
            weightTex_ = s_cachedTextures.weightTex;
            resolvedRgbTex_ = s_cachedTextures.resolvedRgbTex;
            s_cachedTextures.inUse = true;
            reusedFromCache_ = true;
            gotFromCache = true;
            LOGD("GpuSabreEngine: reused cached intermediate textures (%dx%d, quad=%dx%d): ref=%u, cand=%u, cov=%u, accum=%u, weight=%u, resolved=%u (this=%p)",
                 width_, height_, quadWidth_, quadHeight_,
                 refBayerTex_, candBayerTex_, covTex_,
                 accumTex_, weightTex_, resolvedRgbTex_, this);
        } else if (s_cachedTextures.refBayerTex != 0 && !s_cachedTextures.inUse) {
            // Low-memory tier, dimension changed, or stale cache: release old cached textures
            glDeleteTextures(1, &s_cachedTextures.refBayerTex);
            glDeleteTextures(1, &s_cachedTextures.candBayerTex);
            glDeleteTextures(1, &s_cachedTextures.covTex);
            glDeleteTextures(1, &s_cachedTextures.accumTex);
            glDeleteTextures(1, &s_cachedTextures.weightTex);
            glDeleteTextures(1, &s_cachedTextures.resolvedRgbTex);
            s_cachedTextures = CachedSabreTextures();
            LOGD("GpuSabreEngine: destroyed stale cached textures (lowMem=%d)", s_isLowMemoryDevice ? 1 : 0);
        }
    }

    if (!gotFromCache) {
        // Allocate intermediate textures OUTSIDE s_cacheMutex to prevent deadlock if releaseTextures is called
        if (!createTexWithFallback(refBayerTex_, GL_R16UI, width_, height_) ||
            !createTexWithFallback(candBayerTex_, GL_R16UI, width_, height_) ||
            !createTexWithFallback(covTex_, GL_RGBA16F, quadWidth_, quadHeight_) ||
            !createTexWithFallback(accumTex_, GL_RGBA32F, width_, height_) ||
            !createTexWithFallback(weightTex_, GL_RGBA32F, width_, height_) ||
            !createTexWithFallback(resolvedRgbTex_, GL_RGBA16F, width_, height_)) {
            LOGE("GpuSabreEngine: failed to allocate storage textures");
            releaseTextures();
            return false;
        }

        // Register newly allocated textures into s_cachedTextures under lock (if not in low-memory tier)
        {
            std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
            if (!s_isLowMemoryDevice) {
                if (!s_cachedTextures.inUse && s_cachedTextures.refBayerTex == 0) {
                    s_cachedTextures.width = width_;
                    s_cachedTextures.height = height_;
                    s_cachedTextures.refBayerTex = refBayerTex_;
                    s_cachedTextures.candBayerTex = candBayerTex_;
                    s_cachedTextures.covTex = covTex_;
                    s_cachedTextures.accumTex = accumTex_;
                    s_cachedTextures.weightTex = weightTex_;
                    s_cachedTextures.resolvedRgbTex = resolvedRgbTex_;
                    s_cachedTextures.inUse = true;
                    reusedFromCache_ = true;
                    LOGD("GpuSabreEngine: newly allocated and cached intermediate textures (%dx%d, quad=%dx%d): ref=%u, cand=%u, cov=%u, accum=%u, weight=%u, resolved=%u (this=%p)",
                         width_, height_, quadWidth_, quadHeight_,
                         refBayerTex_, candBayerTex_, covTex_,
                         accumTex_, weightTex_, resolvedRgbTex_, this);
                } else {
                    reusedFromCache_ = false;
                    LOGD("GpuSabreEngine: intermediate textures are instance-owned (cache in use or already populated) (this=%p)", this);
                }
            } else {
                reusedFromCache_ = false;
                LOGD("GpuSabreEngine: low-memory tier (<=6GB), intermediate textures are instance-owned and will be freed upon session release (this=%p)", this);
            }
        }
    }

    // Allocate dummy 1x1 flow texture (instance-owned)
    if (!createTexWithFallback(flowTex_, GL_RG32F, 1, 1)) {
        LOGE("GpuSabreEngine: failed to allocate dummy flow texture");
        releaseTextures();
        return false;
    }
    float zeroFlow[2] = {0.0f, 0.0f};
    glBindTexture(GL_TEXTURE_2D, flowTex_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RG, GL_FLOAT, zeroFlow);
    glBindTexture(GL_TEXTURE_2D, 0);
    flowTexWidth_ = 1;
    flowTexHeight_ = 1;

    // Allocate output RGB texture (not pooled because its ownership transfers to SharedCaptureResult)
    if (!createTexWithFallback(outputRgbTex_, GL_RGBA16F, width_, height_)) {
        LOGE("GpuSabreEngine: failed to allocate output RGB texture");
        releaseTextures();
        return false;
    }
    LOGD("GpuSabreEngine: outputRgbTex_ allocated: %u (this=%p)", outputRgbTex_, this);
    return true;
}

void GpuSabreEngine::releaseTextures() {
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        return;
    }
    LOGD("GpuSabreEngine::releaseTextures (this=%p): ref=%u, resolvedRgb=%u, outRgb=%u, reusedFromCache=%d",
         this, refBayerTex_, resolvedRgbTex_, outputRgbTex_, reusedFromCache_);

    {
        std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
        if (reusedFromCache_ && s_cachedTextures.refBayerTex == refBayerTex_) {
            s_cachedTextures.inUse = false;
            if (s_isLowMemoryDevice) {
                glDeleteTextures(1, &s_cachedTextures.refBayerTex);
                glDeleteTextures(1, &s_cachedTextures.candBayerTex);
                glDeleteTextures(1, &s_cachedTextures.covTex);
                glDeleteTextures(1, &s_cachedTextures.accumTex);
                glDeleteTextures(1, &s_cachedTextures.weightTex);
                glDeleteTextures(1, &s_cachedTextures.resolvedRgbTex);
                s_cachedTextures = CachedSabreTextures();
                LOGD("GpuSabreEngine: low-memory tier (<=6GB), destroyed intermediate textures on session release");
            } else {
                LOGD("GpuSabreEngine: returned intermediate textures to cache");
            }
            refBayerTex_ = 0;
            candBayerTex_ = 0;
            covTex_ = 0;
            accumTex_ = 0;
            weightTex_ = 0;
            resolvedRgbTex_ = 0;
            reusedFromCache_ = false;
        }
    }

    if (refBayerTex_ != 0) { glDeleteTextures(1, &refBayerTex_); refBayerTex_ = 0; }
    if (candBayerTex_ != 0) { glDeleteTextures(1, &candBayerTex_); candBayerTex_ = 0; }
    if (covTex_ != 0) { glDeleteTextures(1, &covTex_); covTex_ = 0; }
    if (accumTex_ != 0) { glDeleteTextures(1, &accumTex_); accumTex_ = 0; }
    if (weightTex_ != 0) { glDeleteTextures(1, &weightTex_); weightTex_ = 0; }
    if (resolvedRgbTex_ != 0) { glDeleteTextures(1, &resolvedRgbTex_); resolvedRgbTex_ = 0; }
    if (flowTex_ != 0) { glDeleteTextures(1, &flowTex_); flowTex_ = 0; }
    if (outputRgbTex_ != 0) { glDeleteTextures(1, &outputRgbTex_); outputRgbTex_ = 0; }

    flowTexWidth_ = 0;
    flowTexHeight_ = 0;
}

void GpuSabreEngine::clearTexturePool() {
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) return;

    std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
    if (s_cachedTextures.refBayerTex != 0 && !s_cachedTextures.inUse) {
        glDeleteTextures(1, &s_cachedTextures.refBayerTex);
        glDeleteTextures(1, &s_cachedTextures.candBayerTex);
        glDeleteTextures(1, &s_cachedTextures.covTex);
        glDeleteTextures(1, &s_cachedTextures.accumTex);
        glDeleteTextures(1, &s_cachedTextures.weightTex);
        glDeleteTextures(1, &s_cachedTextures.resolvedRgbTex);
        s_cachedTextures = CachedSabreTextures();
        LOGD("GpuSabreEngine: cleared cached intermediate textures from texture pool");
    } else if (!s_cachedTextures.inUse) {
        s_cachedTextures = CachedSabreTextures();
    }
}

void GpuSabreEngine::setLowMemoryDevice(bool isLowMem) {
    bool needPurge = false;
    {
        std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
        s_isLowMemoryDevice = isLowMem;
        LOGD("GpuSabreEngine::setLowMemoryDevice: isLowMem=%d", isLowMem ? 1 : 0);
        if (isLowMem && s_cachedTextures.refBayerTex != 0 && !s_cachedTextures.inUse) {
            needPurge = true;
        }
    }
    if (needPurge) {
        LOGD("GpuSabreEngine: immediately purging cached textures upon entering low-memory mode");
        clearTexturePool();
    }
}

bool GpuSabreEngine::isLowMemoryDevice() {
    std::lock_guard<std::mutex> cacheLock(s_cacheMutex);
    return s_isLowMemoryDevice;
}

bool GpuSabreEngine::computeStructureTensor() {
    glUseProgram(s_programStructureTensor);

    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, refBayerTex_);
    glUniform1i(glGetUniformLocation(s_programStructureTensor, "uRefBayer"), 0);

    glBindImageTexture(0, covTex_, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
    glUniform1i(glGetUniformLocation(s_programStructureTensor, "uCovImg"), 0);

    glUniform1i(glGetUniformLocation(s_programStructureTensor, "uQuadWidth"), quadWidth_);
    glUniform1i(glGetUniformLocation(s_programStructureTensor, "uQuadHeight"), quadHeight_);
    glUniform1i(glGetUniformLocation(s_programStructureTensor, "uCfaPattern"), static_cast<int>(config_.cfa));
    glUniform1f(glGetUniformLocation(s_programStructureTensor, "uZoomFactor"), config_.zoomFactor);
    const float kernelScale = std::isfinite(config_.kernelScale)
        ? std::clamp(config_.kernelScale, 0.75f, 1.25f) : 1.0f;
    glUniform1f(glGetUniformLocation(s_programStructureTensor, "uKernelScale"), kernelScale);
    const float wl = std::max(1.0f, static_cast<float>(config_.whiteLevel));
    const float dnNoiseS = config_.noiseModelS * wl;
    const float dnNoiseO = config_.noiseModelO * (wl * wl);
    glUniform2f(glGetUniformLocation(s_programStructureTensor, "uNoiseModel"), dnNoiseS, dnNoiseO);

    GLuint numGroupsX = (quadWidth_ + 15) / 16;
    GLuint numGroupsY = (quadHeight_ + 15) / 16;
    glDispatchCompute(numGroupsX, numGroupsY, 1);

    // Ensure covariance texture writes are visible to Pass 2
    glMemoryBarrier(GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL_TEXTURE_FETCH_BARRIER_BIT);

    // Explicitly unbind image and texture units
    glBindImageTexture(0, 0, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glUseProgram(0);
    return true;
}

bool GpuSabreEngine::setReferenceFrame(const uint16_t* refBayer) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!sessionActive_ || !refBayer) {
        LOGE("GpuSabreEngine::setReferenceFrame: session inactive or refBayer null");
        return false;
    }

    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        LOGE("GpuSabreEngine::setReferenceFrame: failed to acquire GPU context");
        return false;
    }

    // 1. Upload reference Bayer image to refBayerTex_
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, refBayerTex_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width_, height_, GL_RED_INTEGER, GL_UNSIGNED_SHORT, refBayer);
    glBindTexture(GL_TEXTURE_2D, 0);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);

    // 2. Dispatch Pass 1: Structure Tensor & Steering Covariance
    computeStructureTensor();

    // 3. Accumulate Frame 0 (zero optical flow)
    bool ok = accumulateFrameLocked(refBayer, nullptr, nullptr, 0, 0, /*isRef=*/true);
    LOGD("GpuSabreEngine: reference frame 0 set and accumulated (ok=%d)", ok);
    return ok;
}

bool GpuSabreEngine::accumulateFrame(
    const uint16_t* altBayer,
    const float* flowX,
    const float* flowY,
    int flowWidth,
    int flowHeight,
    int flowOriginX,
    int flowOriginY,
    int flowTileStep
) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!sessionActive_ || !altBayer) {
        LOGE("GpuSabreEngine::accumulateFrame: session inactive or altBayer null");
        return false;
    }

    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        LOGE("GpuSabreEngine::accumulateFrame: failed to acquire GPU context");
        return false;
    }

    return accumulateFrameLocked(
        altBayer, flowX, flowY, flowWidth, flowHeight, /*isRef=*/false,
        flowOriginX, flowOriginY, flowTileStep
    );
}

void GpuSabreEngine::updateFlowTexture(const float* flowX, const float* flowY, int flowWidth, int flowHeight) {
    if (!flowX || !flowY || flowWidth <= 0 || flowHeight <= 0) return;

    size_t count = static_cast<size_t>(flowWidth) * flowHeight;
    std::vector<float> flowBuf(count * 2);
    for (size_t i = 0; i < count; ++i) {
        flowBuf[i * 2 + 0] = flowX[i];
        flowBuf[i * 2 + 1] = flowY[i];
    }

    if (flowTex_ == 0 || flowTexWidth_ != flowWidth || flowTexHeight_ != flowHeight) {
        if (flowTex_ != 0) {
            glDeleteTextures(1, &flowTex_);
            flowTex_ = 0;
        }
        if (!createTexWithFallback(flowTex_, GL_RG32F, flowWidth, flowHeight)) {
            LOGE("GpuSabreEngine::updateFlowTexture: failed to allocate flowTex (%dx%d)", flowWidth, flowHeight);
            return;
        }
        flowTexWidth_ = flowWidth;
        flowTexHeight_ = flowHeight;
    }

    glBindTexture(GL_TEXTURE_2D, flowTex_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, flowWidth, flowHeight, GL_RG, GL_FLOAT, flowBuf.data());
    glBindTexture(GL_TEXTURE_2D, 0);
}

bool GpuSabreEngine::accumulateFrameLocked(
    const uint16_t* altBayer,
    const float* flowX,
    const float* flowY,
    int flowWidth,
    int flowHeight,
    bool isRef,
    int flowOriginX,
    int flowOriginY,
    int flowTileStep
) {
    // 1. Upload candidate Bayer data to candBayerTex_
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, candBayerTex_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width_, height_, GL_RED_INTEGER, GL_UNSIGNED_SHORT, altBayer);
    glBindTexture(GL_TEXTURE_2D, 0);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);

    // 2. Upload flow vectors if available
    bool hasFlow = (!isRef && flowX && flowY && flowWidth > 0 && flowHeight > 0);
    if (hasFlow) {
        updateFlowTexture(flowX, flowY, flowWidth, flowHeight);
    }

    // 3. In-place read/write accumulation setup
    glUseProgram(s_programAccumulate);

    // Texture unit 0: Reference Bayer
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, refBayerTex_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uRefBayer"), 0);

    // Texture unit 1: Candidate Bayer
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, candBayerTex_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uCandBayer"), 1);

    // Texture unit 2: Optical Flow
    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, flowTex_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uFlowTex"), 2);

    // Image unit 0: Steering Covariance (readonly, RGBA16F)
    glBindImageTexture(0, covTex_, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA16F);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uCovImg"), 0);

    // Image unit 1: Accumulation (read-write, RGBA32F)
    glBindImageTexture(1, accumTex_, 0, GL_FALSE, 0, GL_READ_WRITE, GL_RGBA32F);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uAccumImg"), 1);

    // Image unit 2: Weight (read-write, RGBA32F)
    glBindImageTexture(2, weightTex_, 0, GL_FALSE, 0, GL_READ_WRITE, GL_RGBA32F);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uWeightImg"), 2);

    // Set uniforms
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uWidth"), width_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uHeight"), height_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uSensorWidth"), width_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uSensorHeight"), height_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uQuadWidth"), quadWidth_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uQuadHeight"), quadHeight_);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uCfaPattern"), static_cast<int>(config_.cfa));
    glUniform1f(glGetUniformLocation(s_programAccumulate, "uZoomFactor"), config_.zoomFactor);
    glUniform1f(glGetUniformLocation(s_programAccumulate, "uCropXStart"), cropXStart_);
    glUniform1f(glGetUniformLocation(s_programAccumulate, "uCropYStart"), cropYStart_);
    const float wl = std::max(1.0f, static_cast<float>(config_.whiteLevel));
    const float dnNoiseS = config_.noiseModelS * wl;
    const float dnNoiseO = config_.noiseModelO * (wl * wl);
    glUniform2f(glGetUniformLocation(s_programAccumulate, "uNoiseModel"), dnNoiseS, dnNoiseO);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uIsRef"), isRef ? 1 : 0);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uIsFirstFrame"), (framesAccumulated_ == 0) ? 1 : 0);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uHasFlow"), hasFlow ? 1 : 0);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uFlowWidth"), flowWidth);
    glUniform1i(glGetUniformLocation(s_programAccumulate, "uFlowHeight"), flowHeight);
    glUniform2f(glGetUniformLocation(s_programAccumulate, "uFlowOrigin"),
                static_cast<float>(flowOriginX), static_cast<float>(flowOriginY));
    glUniform1f(glGetUniformLocation(s_programAccumulate, "uFlowTileStep"), static_cast<float>(flowTileStep));
    const float motionStrictness = std::isfinite(config_.motionStrictness)
        ? std::clamp(config_.motionStrictness, 0.5f, 2.0f) : 1.0f;
    glUniform1f(glGetUniformLocation(s_programAccumulate, "uMotionStrictness"), motionStrictness);

    GLuint numGroupsX = (width_ + 15) / 16;
    GLuint numGroupsY = (height_ + 15) / 16;
    glDispatchCompute(numGroupsX, numGroupsY, 1);

    // Ensure accumulation writes are finished before next step
    glMemoryBarrier(GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL_TEXTURE_FETCH_BARRIER_BIT);

    // Explicitly unbind all image units
    for (GLuint i = 0; i < 3; ++i) {
        glBindImageTexture(i, 0, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA32F);
    }

    // Explicitly unbind all texture units
    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glUseProgram(0);

    framesAccumulated_++;
    LOGD("GpuSabreEngine: accumulated frame %d in-place (isRef=%d, hasFlow=%d)",
         framesAccumulated_, isRef ? 1 : 0, hasFlow ? 1 : 0);
    return true;
}

bool GpuSabreEngine::resolve(
    GLuint* outRgbTex,
    uint16_t* outCpuRgb,
    uint16_t* outCpuBayer,
    int64_t* outComputeMs
) {
    auto startTime = std::chrono::high_resolution_clock::now();
    std::lock_guard<std::mutex> lock(mutex_);
    LOGD("GpuSabreEngine::resolve: this=%p, sessionActive=%d, framesAccumulated=%d, ref=%u, cand=%u, cov=%u, flow=%u, accum=%u, weight=%u, resolved=%u, outRgb=%u, width=%d, height=%d",
         this, sessionActive_ ? 1 : 0, framesAccumulated_,
         refBayerTex_, candBayerTex_, covTex_, flowTex_,
         accumTex_, weightTex_,
         resolvedRgbTex_, outputRgbTex_, width_, height_);
    if (!sessionActive_ || framesAccumulated_ == 0 || outputRgbTex_ == 0 || resolvedRgbTex_ == 0) {
        LOGE("GpuSabreEngine::resolve: failed check (this=%p): sessionActive=%d, framesAccumulated=%d, outputRgbTex=%u, resolvedRgbTex=%u",
             this, sessionActive_ ? 1 : 0, framesAccumulated_, outputRgbTex_, resolvedRgbTex_);
        return false;
    }

    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (!ctxScope.isAcquired()) {
        LOGE("GpuSabreEngine::resolve: failed to acquire GPU context");
        return false;
    }

    GLuint numGroupsX = (width_ + 15) / 16;
    GLuint numGroupsY = (height_ + 15) / 16;

    // Dispatch Pass 3: Resolve & Guided Color Difference Recovery
    // Bypass Pass 4 by writing directly to the owned output, never aliasing texture IDs.
    const float sharpenStrength = std::isfinite(config_.sharpenStrength)
        ? std::clamp(config_.sharpenStrength, 0.0f, 0.60f) : 0.15f;
    const bool restore = sharpenStrength > 0.0f;
    const GLuint resolveTarget = restore ? resolvedRgbTex_ : outputRgbTex_;
    glUseProgram(s_programResolve);

    // Texture unit 0: Reference Bayer (for single-frame RCD prior blending)
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, refBayerTex_);
    glUniform1i(glGetUniformLocation(s_programResolve, "uRefBayer"), 0);

    // Image unit 0: Input Accumulation (readonly, RGBA32F)
    glBindImageTexture(0, accumTex_, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA32F);
    glUniform1i(glGetUniformLocation(s_programResolve, "uInAccumImg"), 0);

    // Image unit 1: Input Weight (readonly, RGBA32F)
    glBindImageTexture(1, weightTex_, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA32F);
    glUniform1i(glGetUniformLocation(s_programResolve, "uInWeightImg"), 1);

    // Image unit 2: Resolved RGB Texture (writeonly, RGBA16F)
    glBindImageTexture(2, resolveTarget, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
    glUniform1i(glGetUniformLocation(s_programResolve, "uOutRgbImg"), 2);

    const float wl = std::max(1.0f, static_cast<float>(config_.whiteLevel));
    float bl_r = 64.0f, bl_g = 64.0f, bl_b = 64.0f;
    switch (config_.cfa) {
        case CfaPattern::GRBG:
            bl_r = static_cast<float>(config_.blackLevel[1]);
            bl_g = 0.5f * (static_cast<float>(config_.blackLevel[0]) + static_cast<float>(config_.blackLevel[3]));
            bl_b = static_cast<float>(config_.blackLevel[2]);
            break;
        case CfaPattern::GBRG:
            bl_r = static_cast<float>(config_.blackLevel[2]);
            bl_g = 0.5f * (static_cast<float>(config_.blackLevel[0]) + static_cast<float>(config_.blackLevel[3]));
            bl_b = static_cast<float>(config_.blackLevel[1]);
            break;
        case CfaPattern::BGGR:
            bl_r = static_cast<float>(config_.blackLevel[3]);
            bl_g = 0.5f * (static_cast<float>(config_.blackLevel[1]) + static_cast<float>(config_.blackLevel[2]));
            bl_b = static_cast<float>(config_.blackLevel[0]);
            break;
        case CfaPattern::RGGB:
        default:
            bl_r = static_cast<float>(config_.blackLevel[0]);
            bl_g = 0.5f * (static_cast<float>(config_.blackLevel[1]) + static_cast<float>(config_.blackLevel[2]));
            bl_b = static_cast<float>(config_.blackLevel[3]);
            break;
    }

    glUniform1i(glGetUniformLocation(s_programResolve, "uWidth"), width_);
    glUniform1i(glGetUniformLocation(s_programResolve, "uHeight"), height_);
    glUniform1i(glGetUniformLocation(s_programResolve, "uCfaPattern"), static_cast<int>(config_.cfa));
    glUniform1f(glGetUniformLocation(s_programResolve, "uWhiteLevel"), wl);
    glUniform4f(glGetUniformLocation(s_programResolve, "uBlackLevel"), bl_r, bl_g, bl_b, 0.0f);
    glUniform1f(glGetUniformLocation(s_programResolve, "uZoomFactor"), config_.zoomFactor);
    glUniform1f(glGetUniformLocation(s_programResolve, "uCropXStart"), cropXStart_);
    glUniform1f(glGetUniformLocation(s_programResolve, "uCropYStart"), cropYStart_);

    glDispatchCompute(numGroupsX, numGroupsY, 1);

    // Explicitly unbind Pass 3 image units and texture unit 0
    glBindImageTexture(0, 0, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA32F);
    glBindImageTexture(1, 0, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA32F);
    glBindImageTexture(2, 0, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glUseProgram(0);

    if (restore) {
        // Pass 4 reads Pass 3 through imageLoad, with bindings declared in GLSL.
        glMemoryBarrier(GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        glUseProgram(s_programMtf);
        glBindImageTexture(0, resolvedRgbTex_, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA16F);
        glBindImageTexture(1, outputRgbTex_, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
        glUniform1i(glGetUniformLocation(s_programMtf, "uWidth"), width_);
        glUniform1i(glGetUniformLocation(s_programMtf, "uHeight"), height_);
        glUniform2f(glGetUniformLocation(s_programMtf, "uNoiseModel"), config_.noiseModelS, config_.noiseModelO);
        const float coringThreshold = std::isfinite(config_.coringThreshold)
            ? std::clamp(config_.coringThreshold, 1.0f, 4.0f) : 2.0f;
        glUniform1f(glGetUniformLocation(s_programMtf, "uSharpenStrength"), sharpenStrength);
        glUniform1f(glGetUniformLocation(s_programMtf, "uCoringThreshold"), coringThreshold);
        glUniform1f(glGetUniformLocation(s_programMtf, "uZoomFactor"), config_.zoomFactor);
        glDispatchCompute(numGroupsX, numGroupsY, 1);
        glBindImageTexture(0, 0, 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA16F);
        glBindImageTexture(1, 0, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
        glUseProgram(0);
    }

    // Both paths publish outputRgbTex_ for readback and downstream texture fetches.
    glMemoryBarrier(GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL_TEXTURE_FETCH_BARRIER_BIT | GL_FRAMEBUFFER_BARRIER_BIT);

    if (outRgbTex) {
        *outRgbTex = outputRgbTex_;
    }

    // Optional CPU Readback
    if (outCpuRgb != nullptr || outCpuBayer != nullptr) {
        readbackRgbTextureLocked(outputRgbTex_, width_, height_, outCpuRgb, outCpuBayer);
    }

    if (outComputeMs) {
        *outComputeMs = static_cast<int64_t>(std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - startTime
        ).count());
    }

    LOGD("GpuSabreEngine::resolve succeeded in %lld ms (%d frames, tex=%u, cpuRgb=%p, cpuBayer=%p)",
         outComputeMs ? (long long)*outComputeMs : 0LL, framesAccumulated_, outputRgbTex_, outCpuRgb, outCpuBayer);
    return true;
}

bool GpuSabreEngine::readbackRgbTextureLocked(
    GLuint texId,
    int width,
    int height,
    uint16_t* outCpuRgb,
    uint16_t* outCpuBayer
) {
    if (texId == 0 || width <= 0 || height <= 0) {
        LOGE("GpuSabreEngine::readbackRgbTextureLocked: invalid texId (%u) or dimensions (%dx%d)",
             texId, width, height);
        return false;
    }

    const size_t numPixels = static_cast<size_t>(width) * height;

    // Attach unified RGBA16F texture to FBO for single-pass readback
    GLuint fbo = 0;
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texId, 0);

    GLenum fboStatus = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (fboStatus != GL_FRAMEBUFFER_COMPLETE) {
        LOGE("GpuSabreEngine: FBO attachment incomplete for RGBA16F: 0x%x (texId=%u)", fboStatus, texId);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &fbo);
        return false;
    }

    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    std::vector<float> rgbaBuf(numPixels * 4);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_FLOAT, rgbaBuf.data());
    glPixelStorei(GL_PACK_ALIGNMENT, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &fbo);

    const float* src = rgbaBuf.data();

    // 1. Pack planar RGB (Channel 0: R, Channel 1: G, Channel 2: B) in [0, 65535]
    if (outCpuRgb) {
        uint16_t* dstR = outCpuRgb;
        uint16_t* dstG = outCpuRgb + numPixels;
        uint16_t* dstB = outCpuRgb + 2 * numPixels;

        #pragma omp parallel for schedule(static)
        for (size_t i = 0; i < numPixels; ++i) {
            dstR[i] = static_cast<uint16_t>(std::clamp(src[i * 4 + 0] * 65535.0f + 0.5f, 0.0f, 65535.0f));
            dstG[i] = static_cast<uint16_t>(std::clamp(src[i * 4 + 1] * 65535.0f + 0.5f, 0.0f, 65535.0f));
            dstB[i] = static_cast<uint16_t>(std::clamp(src[i * 4 + 2] * 65535.0f + 0.5f, 0.0f, 65535.0f));
        }
    }

    // 2. Synthesize Bayer CFA in original raw sensor range [0, whiteLevel]
    if (outCpuBayer) {
        const float wl = static_cast<float>(config_.whiteLevel);

        #pragma omp parallel for schedule(static)
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                size_t idx = static_cast<size_t>(y) * width + x;
                int c = getBayerChannel(x, y); // 0=R, 1=Gr, 2=Gb, 3=B
                float normVal;
                if (c == 0) {
                    normVal = src[idx * 4 + 0];
                } else if (c == 3) {
                    normVal = src[idx * 4 + 2];
                } else {
                    normVal = src[idx * 4 + 1];
                }
                int quadIdx = (y & 1) * 2 + (x & 1);
                float bl = static_cast<float>(config_.blackLevel[quadIdx]);
                float rawVal = normVal * (wl - bl) + bl;
                outCpuBayer[idx] = static_cast<uint16_t>(std::clamp(rawVal + 0.5f, 0.0f, wl));
            }
        }
    }

    return true;
}

int GpuSabreEngine::getBayerChannel(int x, int y) const {
    int px = x & 1;
    int py = y & 1;
    switch (config_.cfa) {
        case CfaPattern::RGGB:
            if (py == 0) return (px == 0) ? 0 : 1; // R, Gr
            else         return (px == 0) ? 2 : 3; // Gb, B
        case CfaPattern::GRBG:
            if (py == 0) return (px == 0) ? 1 : 0; // Gr, R
            else         return (px == 0) ? 3 : 2; // B, Gb
        case CfaPattern::GBRG:
            if (py == 0) return (px == 0) ? 2 : 3; // Gb, B
            else         return (px == 0) ? 0 : 1; // R, Gr
        case CfaPattern::BGGR:
            if (py == 0) return (px == 0) ? 3 : 2; // B, Gb
            else         return (px == 0) ? 1 : 0; // Gr, R
    }
    return 1;
}

GLuint GpuSabreEngine::transferOutputTexture() {
    std::lock_guard<std::mutex> lock(mutex_);
    GLuint tex = outputRgbTex_;
    outputRgbTex_ = 0;
    return tex;
}

void GpuSabreEngine::releaseTexture(GLuint texId) {
    if (texId == 0) return;
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    if (ctxScope.isAcquired()) {
        glDeleteTextures(1, &texId);
        LOGD("GpuSabreEngine::releaseTexture: deleted texture %u", texId);
    }
}

void GpuSabreEngine::releaseSession() {
    std::lock_guard<std::mutex> lock(mutex_);
    darkbag::gpu::GpuContext& ctx = darkbag::gpu::GpuContext::instance();
    darkbag::gpu::GpuContextScope ctxScope(ctx);
    releaseTextures();
    framesAccumulated_ = 0;
    sessionActive_ = false;
    LOGD("GpuSabreEngine: session released");
}

} // namespace sabre
} // namespace darkbag
