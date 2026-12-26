#include "RawVideoGLRenderer.h"
#include "ColorMath.h"
#include "RawVideoLutResolver.h"
#include <android/log.h>
#include "../color/EverydayLut.h"
#include <cmath>
#include <algorithm>

#define TAG "RawVideoGLRenderer"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace darkbag {
namespace rawvideo {

namespace {

const char* VERTEX_SHADER = R"glsl(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;

uniform int uOrientation;
out vec2 vTexCoord;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vec2 tc = aTexCoord;
    if (uOrientation == 90) {
        vTexCoord = vec2(tc.y, 1.0 - tc.x);
    } else if (uOrientation == 180) {
        vTexCoord = vec2(1.0 - tc.x, 1.0 - tc.y);
    } else if (uOrientation == 270) {
        vTexCoord = vec2(1.0 - tc.y, tc.x);
    } else {
        vTexCoord = tc;
    }
}
)glsl";

const char* FRAGMENT_SHADER = R"glsl(#version 300 es
precision highp float;
precision highp usampler2D;
precision mediump sampler3D;

uniform highp usampler2D uRawBayerTexture;
uniform sampler3D uLut3DTexture;
uniform int uHasLut;
uniform float uLutSize;
uniform highp sampler2D uTexLsc;
uniform int uHasLsc;
uniform vec2 uLscSize;
uniform int uCfaPattern;
uniform float uWhiteLevel;
uniform vec4 uBlackLevel; // Spatial 2x2 [TL, TR, BL, BR]
uniform vec3 uWbGains;
uniform mat3 uColorMatrix; // 3x3 DNG color transform (Sensor WB -> sRGB Primaries)
uniform mat3 uGamutMatrix; // 3x3 sRGB -> Target Wide Gamut (for Log curves)
uniform float uExposureMult;
uniform float uContrast;
uniform float uSaturation;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;
uniform int uTargetLog;
uniform int uColorEngineMode;
uniform int uTonePostLut;
uniform ivec2 uImageSize;

in vec2 vTexCoord;
out vec4 fragColor;

float apply_flog(float x) {
    x = max(0.0, x);
    const float cut = 0.00089;
    const float a = 0.555556;
    const float b = 0.009468;
    const float c = 0.344676;
    const float d = 0.790453;
    return (x >= cut) ? (c * log(a * x + b) / log(10.0) + d) : (8.52 * x + 0.0929);
}

float apply_flog2(float x) {
    x = max(0.0, x);
    return (x >= 0.000889) ? (0.245281 * log(5.555556 * x + 0.064829) / log(10.0) + 0.384316)
                           : (8.799461 * x + 0.092864);
}

float apply_slog3(float x) {
    x = max(0.0, x);
    return (x >= 0.011250) ? (420.0 + log((x + 0.01) / (0.18 + 0.01)) / log(10.0) * 261.5) / 1023.0
                           : (x * (171.2102946929 - 95.0) / 0.011250 + 95.0) / 1023.0;
}

float apply_logc3(float x) {
    x = max(0.0, x);
    const float cut = 0.010591;
    const float a = 5.555556;
    const float b = 0.052272;
    const float c = 0.247190;
    const float d = 0.385537;
    const float e = 5.367655;
    const float f = 0.092809;
    return (x > cut) ? (c * log(a * x + b) / log(10.0) + d) : (e * x + f);
}

float apply_vlog(float x) {
    x = max(0.0, x);
    const float cut = 0.01;
    const float b = 0.008730;
    const float c = 0.241514;
    const float d = 0.598206;
    return (x >= cut) ? (c * log(x + b) / log(10.0) + d) : (5.6 * x + 0.125);
}

float apply_canon_log2(float x) {
    float xr = max(0.0, x / 0.9);
    return 0.24136077 * log(xr * 87.09937546 + 1.0) / log(10.0) + 0.092864125;
}

float apply_canon_log3(float x) {
    float xr = max(0.0, x / 0.9);
    return (xr <= 0.014) ? (1.9754798 * xr + 0.12512219)
                         : (0.36726845 * log(xr * 14.98325 + 1.0) / log(10.0) + 0.12240537);
}

float apply_n_log(float x) {
    return (x < 0.328) ? ((650.0 * pow(max(0.0, x + 0.0075), 1.0 / 3.0)) / 1023.0)
                       : ((150.0 * log(max(1e-7, x)) + 619.0) / 1023.0);
}

float apply_d_log(float x) {
    return (x <= 0.0078) ? (6.025 * x + 0.0929)
                         : (log(max(1e-7, x * 0.9892 + 0.0108)) / log(10.0) * 0.256663 + 0.584555);
}

float apply_log3g10(float x) {
    const float a = 0.224282;
    const float b = 155.975327;
    const float c = 0.01;
    return (x >= 0.0) ? (a * log(x * b + 1.0) / log(10.0) + c)
                      : (-a * log(-x * b + 1.0) / log(10.0) + c);
}

float srgb_oetf(float x) {
    x = max(0.0, x);
    if (x <= 0.0031308) return 12.92 * x;
    return 1.055 * pow(x, 1.0 / 2.4) - 0.055;
}

vec3 applyPbrNeutral(vec3 color) {
    color = max(vec3(0.0), color);
    const float kBlackOffset = 0.003;
    const float kBlackThreshold = 4.0 * kBlackOffset;
    const float startCompression = 0.8 - kBlackOffset;
    const float desaturation = 0.15;
    float x = min(color.r, min(color.g, color.b));
    color -= (x < kBlackThreshold ? 0.5 * x - 20.8333 * x * x : kBlackOffset);
    float peak = max(color.r, max(color.g, color.b));
    if (peak < startCompression) return max(vec3(0.0), color);
    const float d = 1.0 - startCompression;
    float newPeak = 1.0 - d * d / (peak + d - startCompression);
    color *= newPeak / peak;
    float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
    return clamp(mix(color, vec3(newPeak), g), 0.0, 1.0);
}

vec3 applyNaturalFilmic(vec3 c) {
    mat3 inset = mat3(
        vec3(0.8566271533, 0.1373189729, 0.1118982130),
        vec3(0.0951212405, 0.7612419906, 0.0767994186),
        vec3(0.0482516061, 0.1014390365, 0.8113023684));
    mat3 outset = mat3(
        vec3(1.1974410769, -0.1964746263, -0.1465574171),
        vec3(-0.1442615127, 1.3540951315, -0.1082840588),
        vec3(-0.0531795642, -0.1576205051, 1.2548414759));
    vec3 v = inset * max(c, vec3(0.0));
    vec3 n = v * (2.3134378 * v + 0.8030934);
    vec3 mapped = n / (n + vec3(1.0));
    vec3 outRgb = outset * mapped;
    float peak = max(outRgb.r, max(outRgb.g, outRgb.b));
    if (peak > 1.0) {
        outRgb *= 1.0 / peak;
    }
    return clamp(outRgb, 0.0, 1.0);
}

float uchimuraScalar(float x, float gain) {
    if (x <= 0.0) return 0.0;
    const float P = 1.0, a = 1.25, m = 0.22, l = 0.40, c = 1.33, b = 0.0;
    const float l0 = ((P - m) * l) / a, S0 = m + l0, S1 = m + a * l0;
    float CP = -((a * P) / (P - S1)) / (P * max(1.0, gain * 0.75));
    if (x <= m) return m * pow(x / m, c) + b;
    if (x < m + l0) return m + a * (x - m);
    return P - (P - S1) * exp(CP * (x - S0));
}

vec3 applySonyUchimura(vec3 c, float gain) {
    float luma = 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b;
    float peak = max(c.r, max(c.g, c.b));
    if (peak <= 0.00001) return vec3(0.0);
    float mappedLuma = uchimuraScalar(luma, gain);
    float mappedPeak = uchimuraScalar(peak, gain);
    float lumaScale = (luma > 1e-5) ? (mappedLuma / luma) : 1.0;
    float peakScale = mappedPeak / peak;
    vec3 outCol = c * min(lumaScale, peakScale);
    float compression = (peak > 0.22) ? max(0.0, peak - mappedPeak) : 0.0;
    float desat = 1.0 - 1.0 / (0.20 * compression + 1.0);
    float outLuma = 0.2126 * outCol.r + 0.7152 * outCol.g + 0.0722 * outCol.b;
    float targetWhite = max(outLuma, mappedPeak);
    return clamp(mix(outCol, vec3(targetWhite), desat), 0.0, 1.0);
}

vec3 applyAcesFit(vec3 v) {
    return clamp((v * (2.51 * v + 0.03)) / (v * (2.43 * v + 0.59) + 0.14), 0.0, 1.0);
}

vec3 triangularDither(vec3 color, vec2 coord) {
    vec3 n1 = fract(sin(vec3(dot(coord, vec2(12.9898, 78.233)), dot(coord, vec2(63.7264, 10.873)), dot(coord, vec2(78.2330, 12.989)))) * 43758.5453);
    vec3 n2 = fract(sin(vec3(dot(coord, vec2(93.9898, 67.345)), dot(coord, vec2(41.1234, 39.876)), dot(coord, vec2(27.8192, 84.192)))) * 24634.6345);
    return clamp(color + (n1 - n2) / 255.0, 0.0, 1.0);
}

vec3 applyToneAdjustments(
    vec3 color,
    float contrast,
    float saturation,
    float highlights,
    float shadows,
    float whites,
    float blacks
) {
    color = max(vec3(0.0), (color - 0.5) * (contrast + 1.0) + 0.5);
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    color = max(vec3(0.0), vec3(luma) + (color - vec3(luma)) * (saturation + 1.0));
    if (highlights != 0.0 || shadows != 0.0 || whites != 0.0 || blacks != 0.0) {
        if (highlights != 0.0) {
            vec3 cv = clamp(color, 0.0, 1.0);
            color += highlights * (cv * cv) * 0.2;
        }
        if (shadows != 0.0) {
            vec3 sv = 1.0 - clamp(color, 0.0, 1.0);
            color += shadows * (sv * sv) * 0.2;
        }
        if (whites != 0.0) {
            vec3 wW = clamp((color - 0.5) * 2.0, 0.0, 1.0);
            color += whites * wW * 0.2;
        }
        if (blacks != 0.0) {
            vec3 wB = clamp((0.5 - color) * 2.0, 0.0, 1.0);
            color += blacks * wB * 0.2;
        }
        color = max(vec3(0.0), color);
    }
    return color;
}

vec3 applyLog(vec3 c, int type) {
    if (type == 1) return vec3(apply_logc3(c.r), apply_logc3(c.g), apply_logc3(c.b));
    if (type == 2) return vec3(apply_flog(c.r), apply_flog(c.g), apply_flog(c.b));
    if (type == 3 || type == 4) return vec3(apply_flog2(c.r), apply_flog2(c.g), apply_flog2(c.b));
    if (type == 5 || type == 6) return vec3(apply_slog3(c.r), apply_slog3(c.g), apply_slog3(c.b));
    if (type == 7) return vec3(apply_vlog(c.r), apply_vlog(c.g), apply_vlog(c.b));
    if (type == 8) return vec3(apply_canon_log2(c.r), apply_canon_log2(c.g), apply_canon_log2(c.b));
    if (type == 9) return vec3(apply_canon_log3(c.r), apply_canon_log3(c.g), apply_canon_log3(c.b));
    if (type == 10) return vec3(apply_n_log(c.r), apply_n_log(c.g), apply_n_log(c.b));
    if (type == 11) return vec3(apply_d_log(c.r), apply_d_log(c.g), apply_d_log(c.b));
    if (type == 12) return vec3(apply_log3g10(c.r), apply_log3g10(c.g), apply_log3g10(c.b));
    return c;
}

vec3 sampleLut(vec3 c) {
    vec3 scale = vec3((uLutSize - 1.0) / uLutSize);
    vec3 offset = vec3(0.5 / uLutSize);
    return texture(uLut3DTexture, c * scale + offset).rgb;
}

void main() {
    ivec2 coord = ivec2(vTexCoord * vec2(uImageSize));
    coord = clamp(coord, ivec2(0), uImageSize - 2);
    coord = coord & ~1;

    uint p00 = texelFetch(uRawBayerTexture, coord, 0).r;
    uint p01 = texelFetch(uRawBayerTexture, coord + ivec2(1, 0), 0).r;
    uint p10 = texelFetch(uRawBayerTexture, coord + ivec2(0, 1), 0).r;
    uint p11 = texelFetch(uRawBayerTexture, coord + ivec2(1, 1), 0).r;

    float p00n = clamp((float(p00) - uBlackLevel.x) / max(1.0, uWhiteLevel - uBlackLevel.x), 0.0, 1.0);
    float p01n = clamp((float(p01) - uBlackLevel.y) / max(1.0, uWhiteLevel - uBlackLevel.y), 0.0, 1.0);
    float p10n = clamp((float(p10) - uBlackLevel.z) / max(1.0, uWhiteLevel - uBlackLevel.z), 0.0, 1.0);
    float p11n = clamp((float(p11) - uBlackLevel.w) / max(1.0, uWhiteLevel - uBlackLevel.w), 0.0, 1.0);

    // Compute highlight desaturation trigger BEFORE LSC gain
    float maxRaw = max(max(p00n, p01n), max(p10n, p11n));

    float r = 0.0, ge = 0.0, go = 0.0, b = 0.0;
    if (uCfaPattern == 0) { // RGGB
        r = p00n; ge = p01n; go = p10n; b = p11n;
    } else if (uCfaPattern == 1) { // GRBG
        ge = p00n; r = p01n; b = p10n; go = p11n;
    } else if (uCfaPattern == 2) { // GBRG
        ge = p00n; b = p01n; r = p10n; go = p11n;
    } else { // BGGR (3)
        b = p00n; ge = p01n; go = p10n; r = p11n;
    }

    if (uHasLsc == 1) {
        vec2 lscUv = (vTexCoord * (uLscSize - 1.0) + 0.5) / uLscSize;
        vec4 lsc = texture(uTexLsc, lscUv);
        r *= lsc.r;
        ge *= lsc.g;
        go *= lsc.b;
        b *= lsc.a;
    }
    float g = (ge + go) * 0.5;

    // 1. White Balance & Exposure in linear sensor domain
    vec3 col = max(vec3(0.0), vec3(r * uWbGains.r, g * uWbGains.g, b * uWbGains.b) * uExposureMult);

    // 2. DNG Adaptive Color Matrix Transform (Sensor WB RGB -> sRGB -> Target Wide Gamut before clamping)
    col = uColorMatrix * col;
    if (uTargetLog > 0) {
        col = uGamutMatrix * col;
    }
    col = max(vec3(0.0), col);

    // Highlight Desaturation protection to prevent pink/magenta fringes on clipped highlights
    if (maxRaw > 0.92) {
        float blendFactor = smoothstep(0.92, 1.0, maxRaw);
        float peakLuma = max(col.r, max(col.g, col.b));
        col = mix(col, vec3(peakLuma), blendFactor);
    }

    // 3. Log Tone Curve or Standard Tone Mapper + sRGB Gamma
    if (uTargetLog >= 0) {
        col = applyLog(col, uTargetLog);
    } else {
        if (uHasLut == 0) {
            col = uColorEngineMode == 0 ? applyPbrNeutral(col)
                : (uColorEngineMode == 1 ? applyNaturalFilmic(col)
                : (uColorEngineMode == 3 ? applyAcesFit(col)
                : applySonyUchimura(col, 1.0)));
        }
        col = vec3(srgb_oetf(col.r), srgb_oetf(col.g), srgb_oetf(col.b));
    }

    // 4. Unified Log/Gamma-domain Contrast, Saturation, HSWB & 3D LUT ordering matching LutGlShaderPipeline / ColorPipe
    if (uHasLut == 1 && uLutSize > 1.0) {
        if (uTonePostLut != 0) {
            col = sampleLut(clamp(col, 0.0, 1.0));
            col = applyToneAdjustments(col, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
        } else {
            col = applyToneAdjustments(col, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
            col = sampleLut(clamp(col, 0.0, 1.0));
        }
    } else {
        col = applyToneAdjustments(col, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
    }

    fragColor = vec4(triangularDither(clamp(col, 0.0, 1.0), gl_FragCoord.xy), 1.0);
}
)glsl";

GLuint compileShader(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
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
            LOGE("Shader compilation error: %s", infoLog.data());
        }
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

} // namespace

RawVideoGLRenderer::RawVideoGLRenderer() = default;

RawVideoGLRenderer::~RawVideoGLRenderer() {
    releaseSurface();
    terminateEGL();
}

bool RawVideoGLRenderer::initEGL() {
    if (eglDisplay_ != EGL_NO_DISPLAY) return true;

    eglDisplay_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (eglDisplay_ == EGL_NO_DISPLAY) {
        LOGE("eglGetDisplay failed");
        return false;
    }

    EGLint major = 0, minor = 0;
    if (!eglInitialize(eglDisplay_, &major, &minor)) {
        LOGE("eglInitialize failed");
        return false;
    }

#ifndef EGL_RECORDABLE_ANDROID
#define EGL_RECORDABLE_ANDROID 0x3142
#endif

    const EGLint recordableAttribs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_BLUE_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_RED_SIZE, 8,
        EGL_RECORDABLE_ANDROID, 1,
        EGL_NONE
    };

    const EGLint fallbackAttribs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_BLUE_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_RED_SIZE, 8,
        EGL_NONE
    };

    EGLint numConfigs = 0;
    if (!eglChooseConfig(eglDisplay_, recordableAttribs, &eglConfig_, 1, &numConfigs) || numConfigs == 0) {
        if (!eglChooseConfig(eglDisplay_, fallbackAttribs, &eglConfig_, 1, &numConfigs) || numConfigs == 0) {
            LOGE("eglChooseConfig failed");
            return false;
        }
    }

    const EGLint contextAttribs[] = {
        EGL_CONTEXT_CLIENT_VERSION, 3,
        EGL_NONE
    };

    eglContext_ = eglCreateContext(eglDisplay_, eglConfig_, EGL_NO_CONTEXT, contextAttribs);
    if (eglContext_ == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext failed");
        return false;
    }

    return true;
}

void RawVideoGLRenderer::terminateEGL() {
    cleanupGL();
    if (eglDisplay_ != EGL_NO_DISPLAY) {
        eglMakeCurrent(eglDisplay_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (eglSurface_ != EGL_NO_SURFACE) {
            eglDestroySurface(eglDisplay_, eglSurface_);
            eglSurface_ = EGL_NO_SURFACE;
        }
        if (eglContext_ != EGL_NO_CONTEXT) {
            eglDestroyContext(eglDisplay_, eglContext_);
            eglContext_ = EGL_NO_CONTEXT;
        }
        eglTerminate(eglDisplay_);
        eglDisplay_ = EGL_NO_DISPLAY;
    }
    std::lock_guard<std::mutex> lock(surfaceMutex_);
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
        pendingWindow_ = nullptr;
    }
    if (currentWindow_) {
        ANativeWindow_release(currentWindow_);
        currentWindow_ = nullptr;
    }
}

void RawVideoGLRenderer::setSurface(ANativeWindow* window) {
    std::lock_guard<std::mutex> lock(surfaceMutex_);
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
        pendingWindow_ = nullptr;
    }
    if (window) {
        ANativeWindow_acquire(window);
        pendingWindow_ = window;
    }
    windowChanged_ = true;
}

void RawVideoGLRenderer::releaseSurface() {
    std::lock_guard<std::mutex> lock(surfaceMutex_);
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
        pendingWindow_ = nullptr;
    }
    windowChanged_ = true;
}

bool RawVideoGLRenderer::ensureEGLAndSurface() {
    {
        std::lock_guard<std::mutex> lock(surfaceMutex_);
        if (windowChanged_) {
            windowChanged_ = false;
            if (currentWindow_) {
                if (eglDisplay_ != EGL_NO_DISPLAY && eglSurface_ != EGL_NO_SURFACE) {
                    eglMakeCurrent(eglDisplay_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                    eglDestroySurface(eglDisplay_, eglSurface_);
                    eglSurface_ = EGL_NO_SURFACE;
                }
                ANativeWindow_release(currentWindow_);
                currentWindow_ = nullptr;
            }
            if (pendingWindow_) {
                currentWindow_ = pendingWindow_;
                ANativeWindow_acquire(currentWindow_);
            }
        }
    }

    if (!currentWindow_) {
        return false;
    }

    if (!initEGL()) {
        return false;
    }

    if (eglSurface_ == EGL_NO_SURFACE) {
        eglSurface_ = eglCreateWindowSurface(eglDisplay_, eglConfig_, currentWindow_, nullptr);
        if (eglSurface_ == EGL_NO_SURFACE) {
            LOGE("eglCreateWindowSurface failed (0x%x)", eglGetError());
            return false;
        }
    }

    if (!eglMakeCurrent(eglDisplay_, eglSurface_, eglSurface_, eglContext_)) {
        LOGE("eglMakeCurrent failed (0x%x)", eglGetError());
        return false;
    }

    if (!initGL()) {
        return false;
    }

    return true;
}

bool RawVideoGLRenderer::initGL() {
    if (program_ != 0) return true;

    GLuint vert = compileShader(GL_VERTEX_SHADER, VERTEX_SHADER);
    GLuint frag = compileShader(GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
    if (!vert || !frag) {
        if (vert) glDeleteShader(vert);
        if (frag) glDeleteShader(frag);
        return false;
    }

    program_ = glCreateProgram();
    glAttachShader(program_, vert);
    glAttachShader(program_, frag);
    glLinkProgram(program_);

    glDeleteShader(vert);
    glDeleteShader(frag);

    GLint linked = 0;
    glGetProgramiv(program_, GL_LINK_STATUS, &linked);
    if (!linked) {
        LOGE("Failed to link GL program");
        glDeleteProgram(program_);
        program_ = 0;
        return false;
    }

    uRawBayerTexLoc_ = glGetUniformLocation(program_, "uRawBayerTexture");
    uLut3DTexLoc_ = glGetUniformLocation(program_, "uLut3DTexture");
    uHasLutLoc_ = glGetUniformLocation(program_, "uHasLut");
    uLutSizeLoc_ = glGetUniformLocation(program_, "uLutSize");
    uTexLscLoc_ = glGetUniformLocation(program_, "uTexLsc");
    uHasLscLoc_ = glGetUniformLocation(program_, "uHasLsc");
    uLscSizeLoc_ = glGetUniformLocation(program_, "uLscSize");
    uCfaPatternLoc_ = glGetUniformLocation(program_, "uCfaPattern");
    uOrientationLoc_ = glGetUniformLocation(program_, "uOrientation");
    uWhiteLevelLoc_ = glGetUniformLocation(program_, "uWhiteLevel");
    uBlackLevelLoc_ = glGetUniformLocation(program_, "uBlackLevel");
    uWbGainsLoc_ = glGetUniformLocation(program_, "uWbGains");
    uColorMatrixLoc_ = glGetUniformLocation(program_, "uColorMatrix");
    uGamutMatrixLoc_ = glGetUniformLocation(program_, "uGamutMatrix");
    uExposureMultLoc_ = glGetUniformLocation(program_, "uExposureMult");
    uContrastLoc_ = glGetUniformLocation(program_, "uContrast");
    uSaturationLoc_ = glGetUniformLocation(program_, "uSaturation");
    uHighlightsLoc_ = glGetUniformLocation(program_, "uHighlights");
    uShadowsLoc_ = glGetUniformLocation(program_, "uShadows");
    uWhitesLoc_ = glGetUniformLocation(program_, "uWhites");
    uBlacksLoc_ = glGetUniformLocation(program_, "uBlacks");
    uTargetLogLoc_ = glGetUniformLocation(program_, "uTargetLog");
    uColorEngineModeLoc_ = glGetUniformLocation(program_, "uColorEngineMode");
    uTonePostLutLoc_ = glGetUniformLocation(program_, "uTonePostLut");
    uImageSizeLoc_ = glGetUniformLocation(program_, "uImageSize");

    glGenTextures(1, &bayerTexture_);
    glBindTexture(GL_TEXTURE_2D, bayerTexture_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    return true;
}

void RawVideoGLRenderer::cleanupGL() {
    if (bayerTexture_ != 0) {
        glDeleteTextures(1, &bayerTexture_);
        bayerTexture_ = 0;
    }
    if (lutTexture_ != 0) {
        glDeleteTextures(1, &lutTexture_);
        lutTexture_ = 0;
    }
    if (lscTexture_ != 0) {
        glDeleteTextures(1, &lscTexture_);
        lscTexture_ = 0;
    }
    if (program_ != 0) {
        glDeleteProgram(program_);
        program_ = 0;
    }
    bayerTexWidth_ = 0;
    bayerTexHeight_ = 0;
    currentLutPath_.clear();
    currentLutSize_ = 0;
    currentLsc_.clear();
    lscRows_ = 0;
    lscCols_ = 0;
}

bool RawVideoGLRenderer::updateLutTexture(const std::shared_ptr<const LUT3D>& lut, const std::string& cacheKey) {
    if (!lut || cacheKey.empty()) {
        if (lutTexture_ != 0) {
            glDeleteTextures(1, &lutTexture_);
            lutTexture_ = 0;
        }
        currentLutPath_.clear();
        currentLutSize_ = 0;
        return true;
    }

    if (currentLutPath_ == cacheKey && lutTexture_ != 0) {
        return true;
    }

    if (lut->size <= 1 || lut->data.size() != static_cast<size_t>(lut->size) * lut->size * lut->size) {
        LOGE("Cannot resolve video LUT '%s'", cacheKey.c_str());
        return false;
    }

    // Publish the new texture and cache key together only after a successful upload.
    while (glGetError() != GL_NO_ERROR) {}
    GLuint candidate = 0;
    glGenTextures(1, &candidate);
    if (!candidate) {
        LOGE("Cannot allocate video LUT texture (0x%x)", glGetError());
        return false;
    }

    glBindTexture(GL_TEXTURE_3D, candidate);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);

    glTexImage3D(
        GL_TEXTURE_3D,
        0,
        GL_RGB16F,
        lut->size,
        lut->size,
        lut->size,
        0,
        GL_RGB,
        GL_FLOAT,
        lut->data.data()
    );

    const GLenum error = glGetError();
    if (error != GL_NO_ERROR) {
        LOGE("Video LUT upload failed for '%s' (0x%x)", cacheKey.c_str(), error);
        glDeleteTextures(1, &candidate);
        return false;
    }
    if (lutTexture_) glDeleteTextures(1, &lutTexture_);
    lutTexture_ = candidate;
    currentLutPath_ = cacheKey;
    currentLutSize_ = lut->size;
    return true;
}

void RawVideoGLRenderer::updateLscTexture(const float* lscMap, int rows, int cols) {
    if (!lscMap || rows < 2 || cols < 2) {
        if (lscTexture_ != 0) {
            glDeleteTextures(1, &lscTexture_);
            lscTexture_ = 0;
        }
        currentLsc_.clear();
        lscRows_ = 0;
        lscCols_ = 0;
        return;
    }

    const size_t total = static_cast<size_t>(rows) * cols * 4;
    if (lscTexture_ != 0 && lscRows_ == rows && lscCols_ == cols &&
        currentLsc_.size() == total &&
        std::memcmp(currentLsc_.data(), lscMap, total * sizeof(float)) == 0) {
        return;
    }

    const size_t gridCount = static_cast<size_t>(rows) * cols;
    std::vector<float> rgba(total);
    for (size_t i = 0; i < gridCount; ++i) {
        rgba[i * 4 + 0] = lscMap[0 * gridCount + i]; // R
        rgba[i * 4 + 1] = lscMap[1 * gridCount + i]; // Ge
        rgba[i * 4 + 2] = lscMap[2 * gridCount + i]; // Go
        rgba[i * 4 + 3] = lscMap[3 * gridCount + i]; // B
    }

    if (lscTexture_ == 0) {
        glGenTextures(1, &lscTexture_);
    }
    glBindTexture(GL_TEXTURE_2D, lscTexture_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, cols, rows, 0, GL_RGBA, GL_FLOAT, rgba.data());

    currentLsc_.assign(lscMap, lscMap + total);
    lscRows_ = rows;
    lscCols_ = cols;
}

bool RawVideoGLRenderer::renderFrame(
    const uint8_t* bayerData,
    int width,
    int height,
    int orientation,
    int cfaPattern,
    int whiteLevel,
    const float* blackLevels,
    const float* neutralPoint,
    const float* forwardMatrix1,
    const float* forwardMatrix2,
    const float* colorMatrix1,
    const float* colorMatrix2,
    int calibIllum1,
    int calibIllum2,
    const float* lscMap,
    int lscRows,
    int lscCols,
    int targetLog,
    const char* lutPath,
    float exposure,
    float contrast,
    float saturation,
    int64_t ptsNs,
    const float* gradingParams,
    int gradingParamsLen,
    const float* filmParams,
    int filmParamsLen
) {
    if (!bayerData || width <= 0 || height <= 0) {
        return false;
    }
    const RawVideoGradingParams grading = parseGradingParams(
        targetLog, gradingParams, gradingParamsLen, filmParams, filmParamsLen,
        exposure, contrast, saturation
    );
    ResolvedVideoLut resolvedLut;
    if (!resolveVideoLookLut(grading, lutPath, resolvedLut)) {
        LOGE("Invalid video look/LUT '%s' (engine=%d, log=%d)", lutPath ? lutPath : "", grading.colorEngineMode, targetLog);
        return false;
    }
    const int effectiveTargetLog = resolvedLut.effectiveTargetLog;
    const int effectiveTonePostLut = resolvedLut.effectiveTonePostLut ? 1 : 0;

    if (!ensureEGLAndSurface()) {
        return false;
    }

    EGLint surfWidth = 0, surfHeight = 0;
    if (eglDisplay_ != EGL_NO_DISPLAY && eglSurface_ != EGL_NO_SURFACE) {
        eglQuerySurface(eglDisplay_, eglSurface_, EGL_WIDTH, &surfWidth);
        eglQuerySurface(eglDisplay_, eglSurface_, EGL_HEIGHT, &surfHeight);
    }
    if (surfWidth <= 0 || surfHeight <= 0) {
        surfWidth = currentWindow_ ? ANativeWindow_getWidth(currentWindow_) : 0;
        surfHeight = currentWindow_ ? ANativeWindow_getHeight(currentWindow_) : 0;
    }
    glViewport(0, 0, surfWidth, surfHeight);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    while (glGetError() != GL_NO_ERROR) {}
    glUseProgram(program_);

    // 1. Upload or update Bayer Texture
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, bayerTexture_);

    if (bayerTexWidth_ != width || bayerTexHeight_ != height) {
        glTexImage2D(
            GL_TEXTURE_2D,
            0,
            GL_R16UI,
            width,
            height,
            0,
            GL_RED_INTEGER,
            GL_UNSIGNED_SHORT,
            bayerData
        );
        bayerTexWidth_ = width;
        bayerTexHeight_ = height;
    } else {
        glTexSubImage2D(
            GL_TEXTURE_2D,
            0,
            0,
            0,
            width,
            height,
            GL_RED_INTEGER,
            GL_UNSIGNED_SHORT,
            bayerData
        );
    }
    glUniform1i(uRawBayerTexLoc_, 0);

    // Samplers of different types need separate units, even when a branch is disabled.
    glActiveTexture(GL_TEXTURE1);
    if (!updateLutTexture(resolvedLut.table, resolvedLut.cacheKey)) return false;
    glBindTexture(GL_TEXTURE_3D, lutTexture_);
    glUniform1i(uLut3DTexLoc_, 1);
    glUniform1i(uHasLutLoc_, lutTexture_ ? 1 : 0);
    glUniform1f(uLutSizeLoc_, static_cast<float>(currentLutSize_));

    // 2b. Lens Shading Map Texture
    glActiveTexture(GL_TEXTURE2);
    glUniform1i(uTexLscLoc_, 2);
    updateLscTexture(lscMap, lscRows, lscCols);
    if (lscTexture_ != 0 && lscRows_ >= 2 && lscCols_ >= 2) {
        glBindTexture(GL_TEXTURE_2D, lscTexture_);
        glUniform1i(uHasLscLoc_, 1);
        glUniform2f(uLscSizeLoc_, static_cast<float>(lscCols_), static_cast<float>(lscRows_));
    } else {
        glUniform1i(uHasLscLoc_, 0);
        glUniform2f(uLscSizeLoc_, 1.0f, 1.0f);
    }

    // 3 & 4. Modern White Balance Engine (Neutral / Ambience / Manual + Temp/Tint offsets) & Adaptive Color Matrix
    float wbGains[3] = {2.0f, 1.0f, 1.6f};
    float colorMat[9];
    computeAdaptiveColorMatrixWithWb(
        neutralPoint, forwardMatrix1, forwardMatrix2,
        calibIllum1, calibIllum2, grading, wbGains,
        nullptr, colorMat,
        colorMatrix1, colorMatrix2
    );
    glUniform3f(uWbGainsLoc_, wbGains[0], wbGains[1], wbGains[2]);
    glUniformMatrix3fv(uColorMatrixLoc_, 1, GL_FALSE, colorMat);

    float gamutMat[9];
    getWideGamutMatrixForLog(effectiveTargetLog, nullptr, gamutMat);
    glUniformMatrix3fv(uGamutMatrixLoc_, 1, GL_FALSE, gamutMat);

    // 5. Dynamic Quad-channel Black Level (R, Gr, Gb, B)
    float blR = 64.0f, blGr = 64.0f, blGb = 64.0f, blB = 64.0f;
    if (blackLevels) {
        blR = blackLevels[0];
        blGr = blackLevels[1];
        blGb = blackLevels[2];
        blB = blackLevels[3];
    }
    glUniform4f(uBlackLevelLoc_, blR, blGr, blGb, blB);

    // 6. Other Uniforms
    glUniform1i(uCfaPatternLoc_, cfaPattern);
    glUniform1i(uOrientationLoc_, orientation);
    glUniform1f(uWhiteLevelLoc_, static_cast<float>(whiteLevel));
    glUniform1f(uExposureMultLoc_, std::pow(2.0f, grading.exposure));
    glUniform1f(uContrastLoc_, grading.contrast);
    glUniform1f(uSaturationLoc_, grading.saturation);
    glUniform1f(uHighlightsLoc_, grading.highlights);
    glUniform1f(uShadowsLoc_, grading.shadows);
    glUniform1f(uWhitesLoc_, grading.whites);
    glUniform1f(uBlacksLoc_, grading.blacks);
    glUniform1i(uTargetLogLoc_, effectiveTargetLog);
    glUniform1i(uColorEngineModeLoc_, grading.colorEngineMode);
    glUniform1i(uTonePostLutLoc_, effectiveTonePostLut);
    glUniform2i(uImageSizeLoc_, width, height);

    // 7. Draw Quad
    static const float quadVertices[] = {
        // Pos(x, y), Tex(u, v)
        -1.0f, -1.0f, 0.0f, 1.0f,
         1.0f, -1.0f, 1.0f, 1.0f,
        -1.0f,  1.0f, 0.0f, 0.0f,
         1.0f,  1.0f, 1.0f, 0.0f,
    };

    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), quadVertices);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), quadVertices + 2);
    glEnableVertexAttribArray(1);

    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);

    const GLenum error = glGetError();
    if (error != GL_NO_ERROR) {
        LOGE("Video draw failed (0x%x), skipping surface submission", error);
        return false;
    }

    if (ptsNs >= 0) {
        static auto pfnPresentationTime = reinterpret_cast<PFNEGLPRESENTATIONTIMEANDROIDPROC>(
            eglGetProcAddress("eglPresentationTimeANDROID")
        );
        if (pfnPresentationTime) {
            pfnPresentationTime(eglDisplay_, eglSurface_, ptsNs);
        } else {
            eglPresentationTimeANDROID(eglDisplay_, eglSurface_, ptsNs);
        }
    }

    if (!eglSwapBuffers(eglDisplay_, eglSurface_)) {
        LOGE("Video surface submission failed (0x%x)", eglGetError());
        return false;
    }
    return true;
}

} // namespace rawvideo
} // namespace darkbag
