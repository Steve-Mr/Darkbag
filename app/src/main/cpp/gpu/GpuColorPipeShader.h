#pragma once

namespace darkbag {
namespace gpu {

static const char* kColorPipeVertexShader = R"glsl(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;

uniform int uOrientation;
uniform int uMirror;
uniform float uZoomFactor;
uniform float uPhysicalZoomFactor;

out vec2 vTexCoord;
out vec2 vLscTexCoord;
out vec2 vScreenUv;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vScreenUv = aTexCoord;
    vec2 tc = aTexCoord;

    // Apply mirror
    if (uMirror != 0) {
        tc.x = 1.0 - tc.x;
    }

    // Apply rotation
    if (uOrientation == 90) {
        tc = vec2(tc.y, 1.0 - tc.x);
    } else if (uOrientation == 180) {
        tc = vec2(1.0 - tc.x, 1.0 - tc.y);
    } else if (uOrientation == 270) {
        tc = vec2(1.0 - tc.y, tc.x);
    }

    // Physical lens shading coordinates (tied to sensor optics geometry)
    vec2 lscTc = tc;
    if (uPhysicalZoomFactor > 1.001) {
        lscTc = (lscTc - 0.5) / uPhysicalZoomFactor + 0.5;
    }
    vLscTexCoord = lscTc;

    // Apply zoom crop around center for input texture
    if (uZoomFactor > 1.001) {
        tc = (tc - 0.5) / uZoomFactor + 0.5;
    }

    vTexCoord = tc;
}
)glsl";

static const char* kColorPipeFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp sampler2D;
precision highp usampler2D;
precision mediump sampler3D;

uniform highp usampler2D uTexR;
uniform highp usampler2D uTexG;
uniform highp usampler2D uTexB;
uniform highp sampler2D uTexUnifiedRgb;
uniform int uInputLayout; // 0 = Planar 3-texture (uTexR, uTexG, uTexB), 1 = Unified RGBA16F (uTexUnifiedRgb)

uniform highp sampler2D uTexLsc;
uniform int uHasLsc;

uniform sampler3D uLut3D;
uniform int uHasLut;
uniform float uLutSize;

uniform vec3 uWbGain;
uniform float uDigitalGain;
uniform mat3 uColorTransform; // Combined: WideGamut * sRGB2XYZ * SensorCCM
uniform int uTargetLog;
uniform int uColorEngineMode;

uniform float uContrast;
uniform float uSaturation;

uniform int uHasHswb;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;

uniform int uDistortionMode; // 0=None, 1=Polynomial
uniform vec4 uDistortionK;    // k1, k2, k3, k4
uniform vec2 uDistortionCenter; // normalized cx, cy in [0, 1]
uniform float uDistortionFocalPx; // focal length in pixels
uniform float uDistortionFitScale; // default 1.0
uniform vec2 uImageSize; // width, height
uniform float uZoomFactor;
uniform float uPhysicalZoomFactor;

uniform highp sampler2D uTexOpticalGlow;
uniform int uHasOpticalGlow;
uniform mat3 uDfSensMat;
uniform mat3 uDfDirMat;
uniform mat3 uDfDyeCrossMat;
uniform mat3 uDfPrintMat;
uniform vec4 uDfDMin;        // d_min.rgb, mask_consume
uniform vec4 uDfDMax;        // d_max.rgb, gamma_print_eff
uniform vec4 uDfKHd;         // k_hd.rgb, black_lift
uniform vec4 uDfE0;          // e0.rgb, shoulder_softness
uniform vec4 uDfNu;          // nu.rgb, density_offset
uniform vec4 uDfEvShift;     // ev_shift_eff.rgb, mono (0 or 1)
uniform vec4 uDfDMask;       // d_mask.rgb, view_mode (0/1/2)
uniform vec4 uDfBaseAnchor;  // d_seen_base.rgb, grain_eff
uniform vec4 uDfMidRef;      // d_seen_mid18.rgb, reserved
uniform vec4 uDfNegAnchor;   // d_anchor_neg.rgb, reserved
uniform vec3 uDfPrinterLights;
uniform vec3 uDfShadowTint;
uniform vec3 uDfHighlightTint;
uniform vec4 uDfLensOptics; // caStrength, edgeSoftness, vignette, reserved
uniform highp sampler2D uTexBlueNoise;
uniform int uHasBlueNoise;
uniform float uAspectRatio;
uniform int uApplyOpticalGrain;

in vec2 vTexCoord;
in vec2 vLscTexCoord;
in vec2 vScreenUv;
out vec4 fragColor;

// 1. High-precision base-10 log helper
float log10_f(float x) {
    return log(max(x, 1e-7)) * 0.4342944819;
}

// 2. Linear to sRGB OETF
float linearToSrgb(float c) {
    float low = 12.92 * max(c, 0.0);
    float high = 1.055 * pow(max(c, 0.0), 1.0 / 2.4) - 0.055;
    return mix(low, high, step(0.0031308, c));
}

vec3 linearToSrgb(vec3 c) {
    vec3 low = 12.92 * max(c, vec3(0.0));
    vec3 high = 1.055 * pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) - vec3(0.055);
    return mix(low, high, step(vec3(0.0031308), c));
}

// 3. Khronos PBR Neutral Tone Mapper
vec3 applyPbrNeutral(vec3 color) {
    // Photographic black floor (see ColorPipe.cpp): 0.003 floor, 0.012 threshold, and a
    // shoulder entry coupled to the offset so highlight range is not eaten twice.
    const float kBlackOffset = 0.003;
    const float kBlackThreshold = 4.0 * kBlackOffset;
    const float startCompression = 0.8 - kBlackOffset;
    const float desaturation = 0.15;

    float x = min(color.r, min(color.g, color.b));
    float offset = x < kBlackThreshold ? 0.5 * x - 20.8333 * x * x : kBlackOffset;
    color -= offset;

    float peak = max(color.r, max(color.g, color.b));
    if (peak < startCompression) return max(vec3(0.0), color);

    const float d = 1.0 - startCompression;
    float newPeak = 1.0 - d * d / (peak + d - startCompression);
    color *= newPeak / peak;

    float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
    return clamp(mix(color, vec3(newPeak), g), 0.0, 1.0);
}

// 4. Natural Filmic (AgX-style inset -> per-channel curve -> outset), see ColorPipe.cpp.
// Matrices are built inside the function: GLSL ES rejects a global `const mat3` whose
// initializer is a constructor call ("non-constant initializer ... with this profile: es").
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
    // f(x) = N / (N + 1), N = x * (A*x + B): monotone, asymptote 1.0, f(0.18) = 0.18.
    vec3 n = v * (2.3134378 * v + 0.8030934);
    vec3 mapped = n / (n + vec3(1.0));
    vec3 outRgb = outset * mapped;
    // Scale by 1/peak so the peak lands exactly on 1.0 instead of clipping the dominant
    // channel; origin-anchored, so hue and channel ratios survive (see ColorPipe.cpp).
    float peak = max(outRgb.r, max(outRgb.g, outRgb.b));
    if (peak > 1.0) {
        outRgb *= 1.0 / peak;
    }
    return clamp(outRgb, 0.0, 1.0);
}

// 5. Sony Uchimura Tone Mapper
float uchimuraScalar(float x, float gain) {
    if (x <= 0.0) return 0.0;
    const float P = 1.0;
    const float a = 1.25;
    const float m = 0.22;
    const float l = 0.40;
    const float c = 1.33;
    const float b = 0.0;

    const float l0 = ((P - m) * l) / a;
    const float S0 = m + l0;
    const float S1 = m + a * l0;
    const float C2 = (a * P) / (P - S1);
    // Gain-aware shoulder: matches uchimura_scalar in ColorPipe.cpp. Without it the GPU render
    // crushes highlights under HDR+ -1/-2 EV digital gain (2x..4x) while the CPU preview
    // does not, so the two paths diverge exactly where highlight detail matters.
    float CP = -C2 / (P * max(1.0, gain * 0.75));

    if (x <= m) {
        return m * pow(x / m, c) + b;
    } else if (x < m + l0) {
        return m + a * (x - m);
    } else {
        return P - (P - S1) * exp(CP * (x - S0));
    }
}

vec3 applySonyUchimura(vec3 c, float gain) {
    float luma = 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b;
    float peak = max(c.r, max(c.g, c.b));
    if (peak <= 0.00001) return vec3(0.0);

    float mappedLuma = uchimuraScalar(luma, gain);
    float mappedPeak = uchimuraScalar(peak, gain);

    // Bound the scale by the peak channel's own mapping (see ColorPipe.cpp): luma-only
    // scaling overshoots 1.0 on saturated colours and hard-clips the dominant channel.
    // uchimuraScalar is strictly < P = 1.0, so no post-clamp is required.
    float lumaScale = (luma > 1e-5) ? (mappedLuma / luma) : 1.0;
    float peakScale = mappedPeak / peak;
    float safeScale = min(lumaScale, peakScale);
    vec3 outCol = c * safeScale;

    // Compression-driven highlight desaturation above the 0.22 toe anchor.
    float compression = (peak > 0.22) ? max(0.0, peak - mappedPeak) : 0.0;
    float desat = 1.0 - 1.0 / (0.20 * compression + 1.0);
    float outLuma = 0.2126 * outCol.r + 0.7152 * outCol.g + 0.0722 * outCol.b;
    float targetWhite = max(outLuma, mappedPeak);
    return clamp(mix(outCol, vec3(targetWhite), desat), 0.0, 1.0);
}

// 6. ACES Fit Tone Mapper
vec3 applyAcesFit(vec3 v) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((v * (a * v + b)) / (v * (c * v + d) + e), 0.0, 1.0);
}

// 6b. Subtractive colour density (see ColorPipe.cpp). Ships at 0.0 until A/B decides.
const float kColorDensityReduction = 0.0;

vec3 applySubtractiveDensity(vec3 c, float reduction) {
    float peak = max(c.r, max(c.g, c.b));
    float trough = min(c.r, min(c.g, c.b));
    if (peak <= 1e-4) return c;
    float chroma = (peak - trough) / peak;
    return c * (1.0 - reduction * chroma * chroma);
}

// 7. Analytic Camera Log Curves (Identical to ColorPipe.cpp)
float applyLogCurve(float x, int type) {
    if (type != 12) {
        x = max(x, 0.0);
    }
    if (type == 1) { // Arri LogC3
        if (x > 0.010591) return 0.247190 * log10_f(5.555556 * x + 0.052272) + 0.385537;
        else return 5.367655 * x + 0.092809;
    } else if (type == 2) { // F-Log
        if (x >= 0.00089) return 0.344676 * log10_f(0.555556 * x + 0.009468) + 0.790453;
        else return 8.52 * x + 0.0929;
    } else if (type == 3 || type == 4) { // F-Log2 / F-Log2 C
        if (x >= 0.000889) return 0.245281 * log10_f(5.555556 * x + 0.064829) + 0.384316;
        else return 8.799461 * x + 0.092864;
    } else if (type == 5 || type == 6) { // S-Log3 / S-Log3.Cine
        if (x >= 0.011250) return (420.0 + log10_f((x + 0.01) / 0.19) * 261.5) / 1023.0;
        else return (x * 171.2102946929 + 95.0) / 1023.0;
    } else if (type == 7) { // V-Log
        if (x >= 0.01) return 0.241514 * log10_f(x + 0.008730) + 0.598206;
        else return 5.6 * x + 0.125;
    } else if (type == 8) { // Canon Log 2
        float xr = max(0.0, x / 0.9);
        return 0.24136077 * log10_f(xr * 87.09937546 + 1.0) + 0.092864125;
    } else if (type == 9) { // Canon Log 3
        float xr = max(0.0, x / 0.9);
        if (xr <= 0.014) return 1.9754798 * xr + 0.12512219;
        else return 0.36726845 * log10_f(xr * 14.98325 + 1.0) + 0.12240537;
    } else if (type == 10) { // N-Log
        if (x < 0.328) return (650.0 * pow(max(0.0, x + 0.0075), 1.0 / 3.0)) / 1023.0;
        else return (150.0 * log(max(x, 1e-7)) + 619.0) / 1023.0;
    } else if (type == 11) { // D-Log
        if (x <= 0.0078) return 6.025 * x + 0.0929;
        else return log10_f(x * 0.9892 + 0.0108) * 0.256663 + 0.584555;
    } else if (type == 12) { // Log3G10
        const float a = 0.224282;
        const float b = 155.975327;
        const float c = 0.01;
        if (x >= 0.0) return a * log10_f(x * b + 1.0) + c;
        else return -a * log10_f(-x * b + 1.0) + c;
    } else { // Default sRGB: Standard sRGB OETF transfer curve
        return linearToSrgb(x);
    }
}

// 8. True Triangular PDF (TPDF) dithering (+-1.0 LSB amplitude)
vec3 triangularDither(vec3 color, vec2 coord) {
    vec3 n1 = fract(sin(vec3(
        dot(coord, vec2(12.9898, 78.233)),
        dot(coord, vec2(63.7264, 10.873)),
        dot(coord, vec2(78.2330, 12.989))
    )) * 43758.5453);
    vec3 n2 = fract(sin(vec3(
        dot(coord, vec2(93.9898, 67.345)),
        dot(coord, vec2(41.1234, 39.876)),
        dot(coord, vec2(27.8192, 84.192))
    )) * 24634.6345);
    vec3 dither = (n1 - n2) / 255.0;
    return clamp(color + dither, 0.0, 1.0);
}

// 8b. Digital Film Engine (Two-stage Digital Negative -> Darkroom Print, column-major GLSL)
vec3 srgbToLinear(vec3 c) {
    vec3 low = c / 12.92;
    vec3 high = pow((max(c, vec3(0.0)) + vec3(0.055)) / 1.055, vec3(2.4));
    return mix(low, high, step(vec3(0.04045), c));
}

float dfLegacyHdCurve(float val, float s, float p_s, float p_t, float blackCrush) {
    const float kY0 = 0.461;
    float t = log2(max(val, 1e-6) / 0.18);
    float y;
    if (t >= 0.0) {
        float u = (s * t) / (1.0 - kY0);
        y = kY0 + (1.0 - kY0) * (u / pow(1.0 + pow(u, p_s), 1.0 / p_s));
    } else {
        float u = (s * (-t)) / kY0;
        y = kY0 - kY0 * (u / pow(1.0 + pow(u, p_t), 1.0 / p_t));
    }
    return clamp((y - blackCrush) / (1.0 - blackCrush), 0.0, 1.0);
}

vec3 applyDigitalFilmNeutralLutBase(vec3 linearRgb) {
    vec3 c = max(linearRgb, vec3(0.0));
    const float alpha = 0.45 + 0.55 * 0.62;
    mat3 inset = mat3(
        vec3(0.8566271533, 0.1373189729, 0.1118982130),
        vec3(0.0951212405, 0.7612419906, 0.0767994186),
        vec3(0.0482516061, 0.1014390365, 0.8113023684)
    );
    mat3 outset = mat3(
        vec3(1.1974410769, -0.1964746263, -0.1465574171),
        vec3(-0.1442615127, 1.3540951315, -0.1082840588),
        vec3(-0.0531795642, -0.1576205051, 1.2548414759)
    );
    mat3 mIn = mat3(1.0) * (1.0 - alpha) + inset * alpha;
    vec3 v = max(mIn * c, vec3(1e-6));

    const float s = 0.175;
    const float p_s = 2.15 - 0.55 * 0.62;
    const float p_t = 1.45 + 1.05 * 0.15;

    vec3 y = vec3(
        dfLegacyHdCurve(v.r, s, p_s, p_t, 0.0),
        dfLegacyHdCurve(v.g, s, p_s, p_t, 0.0),
        dfLegacyHdCurve(v.b, s, p_s, p_t, 0.0)
    );
    vec3 yLin = srgbToLinear(y);
    const float outAlpha = alpha * 0.90;
    mat3 mOut = mat3(1.0) * (1.0 - outAlpha) + outset * outAlpha;
    vec3 outLin = mOut * yLin;
    float peak = max(outLin.r, max(outLin.g, outLin.b));
    if (peak > 1.0) {
        outLin *= 1.0 / peak;
    }
    return linearToSrgb(clamp(outLin, 0.0, 1.0));
}

float dfPrintHdCurve(float val, float p_s) {
    const float kY0 = 0.461;
    const float s = 0.175;
    const float p_t = 1.65;
    float t = log2(max(val, 1e-6) / 0.18);
    if (t >= 0.0) {
        float u = (s * t) / (1.0 - kY0);
        return clamp(kY0 + (1.0 - kY0) * (u / pow(1.0 + pow(u, p_s), 1.0 / p_s)), 0.0, 1.0);
    } else {
        float u = (s * (-t)) / kY0;
        return clamp(kY0 - kY0 * (u / pow(1.0 + pow(u, p_t), 1.0 / p_t)), 0.0, 1.0);
    }
}

float dfHashNorm(vec2 p, float ch) {
    float h = fract(sin(dot(p, vec2(127.1, 311.7)) + ch * 74.7) * 43758.5453123);
    return h * 2.0 - 1.0;
}

float dfSmoothLatticeNoise(vec2 coord, float ch) {
    vec2 g = floor(coord * 0.5);
    vec2 f = fract(coord * 0.5);
    float n00 = dfHashNorm(g, ch);
    float n10 = dfHashNorm(g + vec2(1.0, 0.0), ch);
    float n01 = dfHashNorm(g + vec2(0.0, 1.0), ch);
    float n11 = dfHashNorm(g + vec2(1.0, 1.0), ch);
    return mix(mix(n00, n10, f.x), mix(n01, n11, f.x), f.y);
}

vec3 sampleBlueNoiseGrain(vec2 screenUv, float aspect, float monoFlag, vec2 fallbackCoord) {
    if (uHasBlueNoise == 0) {
        float ln = dfSmoothLatticeNoise(fallbackCoord, 0.0);
        if (monoFlag >= 0.5) return vec3(ln);
        return vec3(
            0.88 * ln + 0.12 * dfSmoothLatticeNoise(fallbackCoord, 1.0),
            0.88 * ln + 0.12 * dfSmoothLatticeNoise(fallbackCoord, 2.0),
            0.88 * ln + 0.12 * dfSmoothLatticeNoise(fallbackCoord, 3.0)
        );
    }
    vec2 uv = screenUv * vec2(max(aspect, 0.5), 1.0) * 9.0;
    float fine = texture(uTexBlueNoise, uv).r * 2.0 - 1.0;
    float clump = texture(uTexBlueNoise, uv * 0.45 + vec2(0.17, 0.31)).r * 2.0 - 1.0;
    float lumaN = 0.65 * fine + 0.35 * clump;
    if (monoFlag >= 0.5) {
        return vec3(lumaN);
    }
    float cR = texture(uTexBlueNoise, uv + vec2(0.29, 0.41)).r * 2.0 - 1.0;
    float cG = texture(uTexBlueNoise, uv + vec2(0.55, 0.15)).r * 2.0 - 1.0;
    float cB = texture(uTexBlueNoise, uv + vec2(0.11, 0.70)).r * 2.0 - 1.0;
    return vec3(
        0.78 * lumaN + 0.22 * cR,
        0.78 * lumaN + 0.22 * cG,
        0.78 * lumaN + 0.22 * cB
    );
}

vec3 applyDigitalFilmCoreRec2020(vec3 linearRec2020) {
    vec3 eLin = max(uDfSensMat * max(linearRec2020, vec3(0.0)), vec3(1e-6));
    vec3 eLog = vec3(log10_f(eLin.r / 0.18), log10_f(eLin.g / 0.18), log10_f(eLin.b / 0.18)) + uDfEvShift.xyz;
    vec3 arg = clamp(uDfKHd.xyz * (eLog - uDfE0.xyz), vec3(-40.0), vec3(40.0));
    vec3 denom = pow(vec3(1.0) + uDfNu.xyz * exp(-arg), vec3(1.0) / uDfNu.xyz);
    vec3 dRaw = uDfDMin.xyz + (uDfDMax.xyz - uDfDMin.xyz) / denom;

    vec3 delta0 = max(dRaw - uDfDMin.xyz, vec3(0.0));
    vec3 deltaDir = max(uDfDirMat * delta0, vec3(0.0));

    // Density-domain resolution-independent Blue Noise grain (shared by Positive Print & Negative View)
    bool isMono = uDfEvShift.w >= 0.5;
    if (uApplyOpticalGrain != 0 && uDfBaseAnchor.w > 0.0) {
        float normD = clamp((deltaDir.r + deltaDir.g + deltaDir.b) / (3.0 * 1.6), 0.0, 1.0);
        float shadowEnv = 1.0 + 0.55 * (1.0 - smoothstep(0.05, 0.55, normD));
        float hiRoll = 1.0 - 0.55 * smoothstep(0.65, 1.0, normD);
        float amp = 0.034 * uDfBaseAnchor.w * shadowEnv * hiRoll;
        vec3 gN = sampleBlueNoiseGrain(vScreenUv, uAspectRatio, uDfEvShift.w, gl_FragCoord.xy);
        deltaDir = max(deltaDir + gN * amp, vec3(0.0));
    }

    vec3 uMask = clamp(deltaDir / (uDfDMax.xyz - uDfDMin.xyz), vec3(0.0), vec3(1.0));
    vec3 dNeg = uDfDMin.xyz + deltaDir + uDfDMask.xyz * (vec3(1.0) - uDfDMin.w * uMask);
    vec3 dSeen = uDfDyeCrossMat * dNeg;

    bool isNegativeView = uDfDMask.w >= 0.5 && uDfDMask.w < 1.5;
    if (isNegativeView) {
        vec3 expArg = clamp(-(dSeen - uDfNegAnchor.xyz), vec3(-4.0), vec3(1.0));
        vec3 tView = clamp(exp(expArg * 2.302585093), vec3(0.0), vec3(1.0));
        return linearToSrgb(tView);
    }

    vec3 dRel = (dSeen - uDfBaseAnchor.xyz) - (uDfMidRef.xyz - uDfBaseAnchor.xyz) +
                uDfPrinterLights + vec3(uDfNu.w);
    vec3 ePrint = 0.18 * exp(clamp(uDfDMax.w * dRel, vec3(-3.5), vec3(3.5)) * 2.302585093);

    vec3 rgb709;
    if (!isMono) {
        vec3 print2020 = max(uDfPrintMat * ePrint, vec3(0.0));
        mat3 m2020To709 = mat3(
            vec3( 1.6604910, -0.1245505, -0.0181508),
            vec3(-0.5876411,  1.1328999, -0.1005789),
            vec3(-0.0728499, -0.0083494,  1.1187297)
        );
        rgb709 = max(m2020To709 * print2020, vec3(0.0));
    } else {
        rgb709 = ePrint;
    }

    float shoulderSoft = uDfE0.w;
    float alpha = 0.40 + 0.45 * shoulderSoft;
    mat3 inset = mat3(
        vec3(0.8566271533, 0.1373189729, 0.1118982130),
        vec3(0.0951212405, 0.7612419906, 0.0767994186),
        vec3(0.0482516061, 0.1014390365, 0.8113023684)
    );
    mat3 outset = mat3(
        vec3(1.1974410769, -0.1964746263, -0.1465574171),
        vec3(-0.1442615127, 1.3540951315, -0.1082840588),
        vec3(-0.0531795642, -0.1576205051, 1.2548414759)
    );
    mat3 mIn = mat3(1.0) * (1.0 - alpha) + inset * alpha;
    vec3 v = max(mIn * rgb709, vec3(1e-6));
    float p_s = 2.05 - 0.45 * shoulderSoft;
    vec3 y = vec3(dfPrintHdCurve(v.r, p_s), dfPrintHdCurve(v.g, p_s), dfPrintHdCurve(v.b, p_s));
    vec3 yLin = srgbToLinear(y);
    float outAlpha = alpha * 0.90;
    mat3 mOut = mat3(1.0) * (1.0 - outAlpha) + outset * outAlpha;
    vec3 outLin = mOut * yLin;
    float peak = max(outLin.r, max(outLin.g, outLin.b));
    if (peak > 1.0) {
        outLin *= 1.0 / peak;
    }
    vec3 outSrgb = linearToSrgb(clamp(outLin, 0.0, 1.0));

    if (!isMono) {
        float luma = dot(outSrgb, vec3(0.2126, 0.7152, 0.0722));
        float wSh = 4.0 * (1.0 - luma) * (1.0 - luma) * luma;
        float wHi = 4.0 * luma * luma * (1.0 - luma);
        outSrgb = clamp(outSrgb + wSh * uDfShadowTint + wHi * uDfHighlightTint, 0.0, 1.0);
    }

    float blackLift = uDfKHd.w;
    if (blackLift > 0.0) {
        outSrgb = clamp(vec3(blackLift) + (1.0 - blackLift) * outSrgb, 0.0, 1.0);
    }
    return outSrgb;
}

float sampleUint16Bilinear(highp usampler2D tex, vec2 uv, vec2 imgSize) {
    vec2 p = clamp(uv * imgSize - vec2(0.5), vec2(0.0), max(imgSize - vec2(1.0), vec2(0.0)));
    ivec2 i0 = ivec2(floor(p));
    ivec2 maxIdx = max(ivec2(0), ivec2(imgSize) - ivec2(1));
    ivec2 i1 = min(i0 + ivec2(1), maxIdx);
    i0 = clamp(i0, ivec2(0), maxIdx);
    vec2 f = p - vec2(i0);
    float v00 = float(texelFetch(tex, i0, 0).r);
    float v10 = float(texelFetch(tex, ivec2(i1.x, i0.y), 0).r);
    float v01 = float(texelFetch(tex, ivec2(i0.x, i1.y), 0).r);
    float v11 = float(texelFetch(tex, i1, 0).r);
    return mix(mix(v00, v10, f.x), mix(v01, v11, f.x), f.y) * (1.0 / 65535.0);
}

// 9. Highlights, Shadows, Whites, Blacks (HSWB in Log space)
float applyHswb(float v) {
    if (uHighlights != 0.0) {
        float cv = clamp(v, 0.0, 1.0);
        v += uHighlights * (cv * cv) * 0.2;
    }
    if (uShadows != 0.0) {
        float sv = 1.0 - clamp(v, 0.0, 1.0);
        v += uShadows * (sv * sv) * 0.2;
    }
    if (uWhites != 0.0) {
        float weight = clamp((v - 0.5) * 2.0, 0.0, 1.0);
        v += uWhites * weight * 0.2;
    }
    if (uBlacks != 0.0) {
        float weight = clamp((0.5 - v) * 2.0, 0.0, 1.0);
        v += uBlacks * weight * 0.2;
    }
    return max(0.0, v);
}

void main() {
    // 0. Distortion Correction backward mapping
    vec2 sampleTc = vTexCoord;
    if (uDistortionMode == 1) {
        vec2 d = (vTexCoord - uDistortionCenter) * uImageSize;
        if (uDistortionFocalPx > 1.0) {
            float ru = length(d) / uDistortionFocalPx;
            if (ru > 0.001) {
                float ru2 = ru * ru;
                float radial = 1.0 + uDistortionK.x * ru2 + uDistortionK.y * ru2 * ru2 + uDistortionK.z * ru2 * ru2 * ru2;
                sampleTc = uDistortionCenter + (d * radial * uDistortionFitScale) / uImageSize;
            }
        }
    }
    sampleTc = clamp(sampleTc, 0.0, 1.0);

    // 1. Fetch linear sensor RGB (Layout 1: unified RGBA16F float, Layout 0: planar 3-texture uint16)
    // When digital zoom crop (> 1.001x) or geometric distortion warp is active, apply separable 4x4 Catmull-Rom
    // resampling with inner-2x2 anti-ringing clamp in linear sensor light prior to LSC / WB / CCM.
    float rawR, rawG, rawB;
    if (uZoomFactor > 1.001 || uDistortionMode == 1) {
        vec2 imgSize = max(uImageSize, vec2(1.0));
        vec2 p = clamp(sampleTc * imgSize - 0.5, vec2(0.0), imgSize - 1.0);
        ivec2 base = ivec2(floor(p));
        vec2 f = p - vec2(base);
        vec2 f2 = f * f;
        vec2 f3 = f2 * f;

        vec4 wx = vec4(
            -0.5 * f.x + f2.x - 0.5 * f3.x,
             1.0 - 2.5 * f2.x + 1.5 * f3.x,
             0.5 * f.x + 2.0 * f2.x - 1.5 * f3.x,
            -0.5 * f2.x + 0.5 * f3.x
        );
        vec4 wy = vec4(
            -0.5 * f.y + f2.y - 0.5 * f3.y,
             1.0 - 2.5 * f2.y + 1.5 * f3.y,
             0.5 * f.y + 2.0 * f2.y - 1.5 * f3.y,
            -0.5 * f2.y + 0.5 * f3.y
        );

        ivec2 maxIdx = max(ivec2(0), ivec2(imgSize) - 1);
        vec3 min2 = vec3(1e9);
        vec3 max2 = vec3(-1e9);
        vec3 sum = vec3(0.0);

        for (int j = 0; j < 4; ++j) {
            int cy = clamp(base.y + j - 1, 0, maxIdx.y);
            vec3 rowSum = vec3(0.0);
            for (int i = 0; i < 4; ++i) {
                int cx = clamp(base.x + i - 1, 0, maxIdx.x);
                ivec2 cc = ivec2(cx, cy);
                vec3 s;
                if (uInputLayout == 1) {
                    s = texelFetch(uTexUnifiedRgb, cc, 0).rgb;
                } else {
                    s = vec3(
                        float(texelFetch(uTexR, cc, 0).r),
                        float(texelFetch(uTexG, cc, 0).r),
                        float(texelFetch(uTexB, cc, 0).r)
                    ) * (1.0 / 65535.0);
                }
                rowSum += wx[i] * s;
                if ((i == 1 || i == 2) && (j == 1 || j == 2)) {
                    min2 = min(min2, s);
                    max2 = max(max2, s);
                }
            }
            sum += wy[j] * rowSum;
        }
        vec3 cr = clamp(sum, min2, max2);
        rawR = cr.r;
        rawG = cr.g;
        rawB = cr.b;
    } else if (uInputLayout == 1) {
        vec4 rawRgba = texture(uTexUnifiedRgb, sampleTc);
        rawR = rawRgba.r;
        rawG = rawRgba.g;
        rawB = rawRgba.b;
    } else {
        rawR = float(texture(uTexR, sampleTc).r) / 65535.0;
        rawG = float(texture(uTexG, sampleTc).r) / 65535.0;
        rawB = float(texture(uTexB, sampleTc).r) / 65535.0;
    }

    // 1.25 Linear Lens Optics: Lateral CA & Radial Edge Softness
    vec2 optD = vScreenUv - vec2(0.5);
    float optR2 = dot(optD, optD) * 4.0;
    vec2 sensorDir = vTexCoord - vec2(0.5);
    vec2 imgSize = max(uImageSize, vec2(1.0));
    if (uDfLensOptics.x > 0.0 && optR2 > 0.002) {
        vec2 caOffset = sensorDir * (uDfLensOptics.x * 0.0045 * optR2);
        if (dot(caOffset * imgSize, caOffset * imgSize) > 0.0025) {
            vec2 tcR = clamp(sampleTc - caOffset, 0.0, 1.0);
            vec2 tcB = clamp(sampleTc + caOffset, 0.0, 1.0);
            if (uInputLayout == 1) {
                rawR = texture(uTexUnifiedRgb, tcR).r;
                rawB = texture(uTexUnifiedRgb, tcB).b;
            } else {
                rawR = sampleUint16Bilinear(uTexR, tcR, imgSize);
                rawB = sampleUint16Bilinear(uTexB, tcB, imgSize);
            }
        }
    }
    if (uDfLensOptics.y > 0.0) {
        float softW = smoothstep(0.45, 1.35, sqrt(optR2)) * uDfLensOptics.y * 0.45;
        if (softW > 0.001) {
            vec2 stepUv = 1.25 / imgSize;
            vec3 blurSum = vec3(0.0);
            if (uInputLayout == 1) {
                blurSum += texture(uTexUnifiedRgb, clamp(sampleTc + vec2( stepUv.x,  stepUv.y), 0.0, 1.0)).rgb;
                blurSum += texture(uTexUnifiedRgb, clamp(sampleTc + vec2(-stepUv.x,  stepUv.y), 0.0, 1.0)).rgb;
                blurSum += texture(uTexUnifiedRgb, clamp(sampleTc + vec2( stepUv.x, -stepUv.y), 0.0, 1.0)).rgb;
                blurSum += texture(uTexUnifiedRgb, clamp(sampleTc + vec2(-stepUv.x, -stepUv.y), 0.0, 1.0)).rgb;
            } else {
                vec2 s0 = clamp(sampleTc + vec2( stepUv.x,  stepUv.y), 0.0, 1.0);
                vec2 s1 = clamp(sampleTc + vec2(-stepUv.x,  stepUv.y), 0.0, 1.0);
                vec2 s2 = clamp(sampleTc + vec2( stepUv.x, -stepUv.y), 0.0, 1.0);
                vec2 s3 = clamp(sampleTc + vec2(-stepUv.x, -stepUv.y), 0.0, 1.0);
                blurSum += vec3(sampleUint16Bilinear(uTexR, s0, imgSize), sampleUint16Bilinear(uTexG, s0, imgSize), sampleUint16Bilinear(uTexB, s0, imgSize));
                blurSum += vec3(sampleUint16Bilinear(uTexR, s1, imgSize), sampleUint16Bilinear(uTexG, s1, imgSize), sampleUint16Bilinear(uTexB, s1, imgSize));
                blurSum += vec3(sampleUint16Bilinear(uTexR, s2, imgSize), sampleUint16Bilinear(uTexG, s2, imgSize), sampleUint16Bilinear(uTexB, s2, imgSize));
                blurSum += vec3(sampleUint16Bilinear(uTexR, s3, imgSize), sampleUint16Bilinear(uTexG, s3, imgSize), sampleUint16Bilinear(uTexB, s3, imgSize));
            }
            vec3 avgRgb = blurSum * 0.25;
            rawR = mix(rawR, avgRgb.r, softW);
            rawG = mix(rawG, avgRgb.g, softW);
            rawB = mix(rawB, avgRgb.b, softW);
        }
    }
    float rawMax = max(rawR, max(rawG, rawB));

    // 1.5 Lens Shading Correction (Hardware Sensor GainMap)
    if (uHasLsc != 0) {
        vec2 lscTc = vLscTexCoord;
        if (uDistortionMode != 0) {
            lscTc = sampleTc;
            float effZoom = (uZoomFactor > 1.001) ? uZoomFactor : 1.0;
            float effPhys = (uPhysicalZoomFactor > 1.001) ? uPhysicalZoomFactor : 1.0;
            if (effPhys > effZoom + 0.001) {
                lscTc = (lscTc - 0.5) * (effZoom / effPhys) + 0.5;
            }
        }
        vec4 lscGain = texture(uTexLsc, lscTc);
        rawR *= lscGain.r;
        rawG *= lscGain.g;
        rawB *= lscGain.b;
    }

    // 2. White Balance Gains & Digital Gain
    float r = rawR * uWbGain.r * uDigitalGain;
    float g = rawG * uWbGain.g * uDigitalGain;
    float b = rawB * uWbGain.b * uDigitalGain;

    // 3. Combined Color Matrix Transformation (Sensor -> Target Wide Gamut / Rec709)
    vec3 color = max(vec3(0.0), uColorTransform * vec3(r, g, b));

    // Highlight desaturation protection for blown sensor pixels to prevent magenta/pink clipping fringes
    if (rawMax > 0.98) {
        float blendFactor = smoothstep(0.98, 1.0, rawMax);
        float peakLuma = max(color.r, max(color.g, color.b));
        color = mix(color, vec3(peakLuma), blendFactor);
    }

    // 3.4 Natural cos^4 Optical Vignetting
    if (uDfLensOptics.z > 0.0) {
        float vig = pow(max(1.0 - uDfLensOptics.z * 0.22 * min(optR2, 1.6), 0.35), 2.0);
        color *= vig;
    }

    // 3.5 Pre-tonemap linear optical radiance & warm halation (Pass 2 output)
    if (uHasOpticalGlow != 0) {
        color += texture(uTexOpticalGlow, vScreenUv).rgb;
    }

    // 4. Tone Mapping & Log / OETF Transfer
    if (uTargetLog == 0 && uHasLut == 0) {
        if (uColorEngineMode == 4 || uColorEngineMode == 5) {
            color = applyDigitalFilmCoreRec2020(color);
        } else {
            // Natural Multi-Engine Pipeline
            if (uColorEngineMode == 0) {
                color = applyPbrNeutral(color);
            } else if (uColorEngineMode == 1) {
                color = applyNaturalFilmic(color);
            } else if (uColorEngineMode == 2) {
                color = applySonyUchimura(color, uDigitalGain);
                // Subtractive density: Sony engine only, after the tone map (see ColorPipe.cpp).
                if (kColorDensityReduction > 0.0) {
                    color = applySubtractiveDensity(color, kColorDensityReduction);
                }
            } else {
                color = applyAcesFit(color);
            }
            color = linearToSrgb(color);
        }
    } else if (uTargetLog == 0 && uHasLut != 0 && (uColorEngineMode == 4 || uColorEngineMode == 5)) {
        // Rec.709 Creative LUT upgrade: filmic highlight rolloff before 3D LUT
        color = applyDigitalFilmNeutralLutBase(color);
    } else {
        // Standard Log / LUT pipeline
        color = vec3(
            applyLogCurve(color.r, uTargetLog),
            applyLogCurve(color.g, uTargetLog),
            applyLogCurve(color.b, uTargetLog)
        );
    }

    bool isDigitalFilmNegativeView =
        (uTargetLog == 0 && uHasLut == 0 &&
         (uColorEngineMode == 4 || uColorEngineMode == 5) &&
         uDfDMask.w >= 0.5 && uDfDMask.w < 1.5);

    if (!isDigitalFilmNegativeView) {
        // 5. Contrast & Saturation (in Log / Gamma Domain)
        if (uContrast != 0.0) {
            color = max(vec3(0.0), (color - 0.5) * (uContrast + 1.0) + 0.5);
        }
        if (uSaturation != 0.0) {
            float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
            color = max(vec3(0.0), luma + (color - luma) * (uSaturation + 1.0));
        }

        // 6. Highlights / Shadows / Whites / Blacks (HSWB)
        if (uHasHswb != 0) {
            color = vec3(applyHswb(color.r), applyHswb(color.g), applyHswb(color.b));
        }
    }

    // 7. 3D LUT Sampling with Half-Texel Correction
    if (uHasLut != 0) {
        float lutSizeFloat = float(uLutSize);
        vec3 clampedColor = clamp(color, 0.0, 1.0);
        vec3 lutCoord = clampedColor * ((lutSizeFloat - 1.0) / lutSizeFloat) + vec3(0.5 / lutSizeFloat);
        color = texture(uLut3D, lutCoord).rgb;
    }

    // 8. Post-LUT Blue Noise Grain (Layer 2 Optical Finish for 3D LUT Mode 4; Digital Film injects grain in negative density)
    if (uHasLut != 0 && uApplyOpticalGrain != 0 && uDfBaseAnchor.w > 0.0) {
        float lumaG = dot(color, vec3(0.2126, 0.7152, 0.0722));
        float envG = pow(clamp(4.0 * lumaG * (1.0 - lumaG), 0.0, 1.0), 0.75);
        vec3 gN = sampleBlueNoiseGrain(vScreenUv, uAspectRatio, 0.0, gl_FragCoord.xy);
        color = clamp(color + gN * (0.028 * uDfBaseAnchor.w * envG), 0.0, 1.0);
    }

    // 9. TPDF Spatial Dithering to eliminate 8-bit banding
    color = triangularDither(color, gl_FragCoord.xy);

    fragColor = vec4(color, 1.0);
}
)glsl";

// Pass 1: Optical Highlight Extraction Shader (reuses kColorPipeVertexShader)
static const char* kOpticalHighlightExtractFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp sampler2D;
precision highp usampler2D;

uniform highp usampler2D uTexR;
uniform highp usampler2D uTexG;
uniform highp usampler2D uTexB;
uniform highp sampler2D uTexUnifiedRgb;
uniform int uInputLayout;

uniform highp sampler2D uTexLsc;
uniform int uHasLsc;

uniform vec3 uWbGain;
uniform float uDigitalGain;
uniform mat3 uColorTransform;
uniform vec4 uDfOptics; // shoulder, glow, halation, grain

uniform int uDistortionMode;
uniform vec4 uDistortionK;
uniform vec2 uDistortionCenter;
uniform float uDistortionFocalPx;
uniform float uDistortionFitScale;
uniform vec2 uImageSize;
uniform float uZoomFactor;
uniform float uPhysicalZoomFactor;

in vec2 vTexCoord;
in vec2 vLscTexCoord;
out vec4 fragColor;

void main() {
    vec2 sampleTc = vTexCoord;
    if (uDistortionMode == 1) {
        vec2 d = (vTexCoord - uDistortionCenter) * uImageSize;
        if (uDistortionFocalPx > 1.0) {
            float ru = length(d) / uDistortionFocalPx;
            if (ru > 0.001) {
                float ru2 = ru * ru;
                float radial = 1.0 + uDistortionK.x * ru2 + uDistortionK.y * ru2 * ru2 + uDistortionK.z * ru2 * ru2 * ru2;
                sampleTc = uDistortionCenter + (d * radial * uDistortionFitScale) / uImageSize;
            }
        }
    }
    sampleTc = clamp(sampleTc, 0.0, 1.0);

    float rawR, rawG, rawB;
    if (uInputLayout == 1) {
        vec4 rawRgba = texture(uTexUnifiedRgb, sampleTc);
        rawR = rawRgba.r; rawG = rawRgba.g; rawB = rawRgba.b;
    } else {
        rawR = float(texture(uTexR, sampleTc).r) / 65535.0;
        rawG = float(texture(uTexG, sampleTc).r) / 65535.0;
        rawB = float(texture(uTexB, sampleTc).r) / 65535.0;
    }
    float rawMax = max(rawR, max(rawG, rawB));

    if (uHasLsc != 0) {
        vec2 lscTc = vLscTexCoord;
        if (uDistortionMode != 0) {
            lscTc = sampleTc;
            float effZoom = (uZoomFactor > 1.001) ? uZoomFactor : 1.0;
            float effPhys = (uPhysicalZoomFactor > 1.001) ? uPhysicalZoomFactor : 1.0;
            if (effPhys > effZoom + 0.001) {
                lscTc = (lscTc - 0.5) * (effZoom / effPhys) + 0.5;
            }
        }
        vec4 lscGain = texture(uTexLsc, lscTc);
        rawR *= lscGain.r; rawG *= lscGain.g; rawB *= lscGain.b;
    }

    vec3 color = max(vec3(0.0), uColorTransform * (vec3(rawR, rawG, rawB) * uWbGain * uDigitalGain));
    if (rawMax > 0.98) {
        float blendFactor = smoothstep(0.98, 1.0, rawMax);
        float peakLuma = max(color.r, max(color.g, color.b));
        color = mix(color, vec3(peakLuma), blendFactor);
    }

    float glow = uDfOptics.y;
    float halation = uDfOptics.z;
    vec3 outRadiance = vec3(0.0);
    if (glow > 0.0) {
        float tGlow = 0.85 - 0.30 * glow;
        vec3 exG = max(color - vec3(tGlow), vec3(0.0));
        vec3 hlG = (exG * exG) / (exG + vec3(0.35));
        outRadiance += (0.18 * glow) * hlG * vec3(1.0, 0.96, 0.90);
    }
    if (halation > 0.0) {
        vec3 exH = max(color - vec3(0.65), vec3(0.0));
        vec3 hlH = (exH * exH) / (exH + vec3(0.25));
        outRadiance += (0.42 * halation) * hlH * vec3(1.0, 0.20, 0.02);
    }
    fragColor = vec4(outRadiance, 1.0);
}
)glsl";

// 64x64 Auto-Metering Shader (Linear Rec.2020 packed via reversible Reinhard c / (c + 1))
static const char* kAutoMeterFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp sampler2D;
uniform highp sampler2D uTexUnifiedRgb;
uniform highp sampler2D uTexLsc;
uniform int uHasLsc;
uniform vec3 uWbGain;
uniform float uDigitalGain;
uniform mat3 uColorTransform;
in vec2 vTexCoord;
in vec2 vLscTexCoord;
out vec4 fragColor;
void main() {
    vec3 rawRgb = texture(uTexUnifiedRgb, vTexCoord).rgb;
    if (uHasLsc != 0) {
        rawRgb *= texture(uTexLsc, vLscTexCoord).rgb;
    }
    vec3 c = max(vec3(0.0), uColorTransform * (rawRgb * uWbGain * uDigitalGain));
    vec3 packed = c / (c + vec3(1.0));
    fragColor = vec4(clamp(packed, 0.0, 0.996), 1.0);
}
)glsl";

// Pass 2: Separable 9-Tap Gaussian Blur Shader
static const char* kOpticalBlurVertexShader = R"glsl(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTexCoord;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = aTexCoord;
}
)glsl";

static const char* kOpticalBlurFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp sampler2D;

uniform highp sampler2D uTexSrc;
uniform vec2 uTexelStep;

in vec2 vTexCoord;
out vec4 fragColor;

void main() {
    vec3 sum = texture(uTexSrc, vTexCoord).rgb * 0.22702703;
    sum += (texture(uTexSrc, vTexCoord + uTexelStep * 1.0).rgb + texture(uTexSrc, vTexCoord - uTexelStep * 1.0).rgb) * 0.19459459;
    sum += (texture(uTexSrc, vTexCoord + uTexelStep * 2.0).rgb + texture(uTexSrc, vTexCoord - uTexelStep * 2.0).rgb) * 0.12162162;
    sum += (texture(uTexSrc, vTexCoord + uTexelStep * 3.0).rgb + texture(uTexSrc, vTexCoord - uTexelStep * 3.0).rgb) * 0.05405405;
    sum += (texture(uTexSrc, vTexCoord + uTexelStep * 4.0).rgb + texture(uTexSrc, vTexCoord - uTexelStep * 4.0).rgb) * 0.01621622;
    fragColor = vec4(sum, 1.0);
}
)glsl";

} // namespace gpu
} // namespace darkbag
