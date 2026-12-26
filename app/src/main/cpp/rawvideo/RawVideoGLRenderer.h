#ifndef RAW_VIDEO_GL_RENDERER_H
#define RAW_VIDEO_GL_RENDERER_H

#ifndef EGL_EGLEXT_PROTOTYPES
#define EGL_EGLEXT_PROTOTYPES
#endif
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>
#include <cstdint>
#include <string>
#include <vector>
#include <memory>
#include <mutex>
#include "../ColorPipe.h"

namespace darkbag {
namespace rawvideo {

class RawVideoGLRenderer {
public:
    RawVideoGLRenderer();
    ~RawVideoGLRenderer();

    void setSurface(ANativeWindow* window);
    void releaseSurface();

    bool renderFrame(
        const uint8_t* bayerData,
        int width,
        int height,
        int orientation,
        int cfaPattern,
        int whiteLevel,
        const float* blackLevels, // 4 floats: spatial 2x2 [TL, TR, BL, BR]
        const float* neutralPoint, // 3 floats: R, G, B
        const float* forwardMatrix1, // 9 floats or nullptr
        const float* forwardMatrix2, // 9 floats or nullptr
        const float* colorMatrix1, // 9 floats or nullptr
        const float* colorMatrix2, // 9 floats or nullptr
        int calibIllum1,
        int calibIllum2,
        const float* lscMap, // 4 * lscRows * lscCols channel-major [R, Ge, Go, B] or nullptr
        int lscRows,
        int lscCols,
        int targetLog,
        const char* lutPath,
        float exposure,
        float contrast,
        float saturation,
        int64_t ptsNs = -1,
        const float* gradingParams = nullptr,
        int gradingParamsLen = 0,
        const float* filmParams = nullptr,
        int filmParamsLen = 0
    );

private:
    bool ensureEGLAndSurface();
    bool initEGL();
    void terminateEGL();
    bool initGL();
    void cleanupGL();
    bool updateLutTexture(const std::shared_ptr<const LUT3D>& lut, const std::string& cacheKey);
    void updateLscTexture(const float* lscMap, int rows, int cols);

    std::mutex surfaceMutex_;
    ANativeWindow* pendingWindow_ = nullptr;
    bool windowChanged_ = false;

    ANativeWindow* currentWindow_ = nullptr;
    EGLDisplay eglDisplay_ = EGL_NO_DISPLAY;
    EGLContext eglContext_ = EGL_NO_CONTEXT;
    EGLSurface eglSurface_ = EGL_NO_SURFACE;
    EGLConfig eglConfig_ = nullptr;

    GLuint program_ = 0;
    GLuint bayerTexture_ = 0;
    GLuint lutTexture_ = 0;
    GLuint lscTexture_ = 0;
    int bayerTexWidth_ = 0;
    int bayerTexHeight_ = 0;
    std::string currentLutPath_;
    int currentLutSize_ = 0;
    std::vector<float> currentLsc_;
    int lscRows_ = 0;
    int lscCols_ = 0;

    // Uniform locations
    GLint uRawBayerTexLoc_ = -1;
    GLint uLut3DTexLoc_ = -1;
    GLint uHasLutLoc_ = -1;
    GLint uLutSizeLoc_ = -1;
    GLint uTexLscLoc_ = -1;
    GLint uHasLscLoc_ = -1;
    GLint uLscSizeLoc_ = -1;
    GLint uCfaPatternLoc_ = -1;
    GLint uOrientationLoc_ = -1;
    GLint uWhiteLevelLoc_ = -1;
    GLint uBlackLevelLoc_ = -1;
    GLint uWbGainsLoc_ = -1;
    GLint uColorMatrixLoc_ = -1;
    GLint uGamutMatrixLoc_ = -1;
    GLint uExposureMultLoc_ = -1;
    GLint uContrastLoc_ = -1;
    GLint uSaturationLoc_ = -1;
    GLint uHighlightsLoc_ = -1;
    GLint uShadowsLoc_ = -1;
    GLint uWhitesLoc_ = -1;
    GLint uBlacksLoc_ = -1;
    GLint uTargetLogLoc_ = -1;
    GLint uColorEngineModeLoc_ = -1;
    GLint uTonePostLutLoc_ = -1;
    GLint uImageSizeLoc_ = -1;
};

} // namespace rawvideo
} // namespace darkbag

#endif // RAW_VIDEO_GL_RENDERER_H
