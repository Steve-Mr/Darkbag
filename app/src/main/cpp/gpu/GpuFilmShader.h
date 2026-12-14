#pragma once

namespace darkbag {
namespace gpu {

static const char* kFilmQuadVertexShader = R"glsl(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;

out vec2 vTexCoord;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = aTexCoord;
}
)glsl";

static const char* kFilmExposeFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp int;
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
uniform mat3 uColorTransform; // Sensor -> Linear Rec.2020 D65

uniform int uDistortionMode;
uniform vec4 uDistortionK;
uniform vec2 uDistortionCenter;
uniform float uDistortionFocalPx;
uniform float uDistortionFitScale;
uniform vec2 uImageSize;
uniform float uZoomFactor;
uniform float uPhysicalZoomFactor;

uniform mat3 uRec2020ToXyz;
uniform highp sampler2D uExposureLut64;
uniform float uExposureScale;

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
        rawR *= lscGain.r;
        rawG *= lscGain.g;
        rawB *= lscGain.b;
    }

    vec3 wbScaled = vec3(rawR, rawG, rawB) * uWbGain * uDigitalGain;
    vec3 rec2020 = max(vec3(0.0), uColorTransform * wbScaled);

    if (rawMax > 0.98) {
        float blendFactor = smoothstep(0.98, 1.0, rawMax);
        float peakLuma = max(rec2020.r, max(rec2020.g, rec2020.b));
        rec2020 = mix(rec2020, vec3(peakLuma), blendFactor);
    }

    vec3 xyz = uRec2020ToXyz * rec2020;
    float b = xyz.r + xyz.g + xyz.b;
    if (b <= 1e-10) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    float tx = xyz.r / b;
    float ty = xyz.g / b;
    float qx = clamp((1.0 - tx) * (1.0 - tx), 0.0, 1.0);
    float qy = clamp(ty / max(1.0 - tx, 1e-10), 0.0, 1.0);
    // LUT indexing: i0 = qx (row/v), j0 = qy (col/u)
    vec2 lutUv = vec2(qy, qx) * (63.0 / 64.0) + vec2(0.5 / 64.0);
    vec3 tc = texture(uExposureLut64, lutUv).rgb;
    fragColor = vec4(tc * b * uExposureScale, 1.0);
}
)glsl";

static const char* kFilmBlurFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;

uniform sampler2D uSrcTex;
uniform vec2 uTexelStep;
uniform vec3 uSigma;
uniform float uWeight;

in vec2 vTexCoord;
out vec4 fragColor;

void main() {
    float maxSig = max(uSigma.r, max(uSigma.g, uSigma.b));
    if (maxSig < 0.35) {
        fragColor = texture(uSrcTex, vTexCoord) * uWeight;
        return;
    }
    int rad = min(28, max(1, int(ceil(maxSig * 2.5))));
    vec3 inv2s2 = 1.0 / (2.0 * max(uSigma * uSigma, vec3(0.01)));
    vec3 acc = texture(uSrcTex, vTexCoord).rgb;
    vec3 wsum = vec3(1.0);
    for (int k = 1; k <= 28; ++k) {
        if (k > rad) break;
        float fk = float(k);
        vec3 w = exp(-(fk * fk) * inv2s2);
        vec2 off = uTexelStep * fk;
        vec3 s1 = texture(uSrcTex, clamp(vTexCoord + off, 0.0, 1.0)).rgb;
        vec3 s2 = texture(uSrcTex, clamp(vTexCoord - off, 0.0, 1.0)).rgb;
        acc += (s1 + s2) * w;
        wsum += 2.0 * w;
    }
    fragColor = vec4((acc / wsum) * uWeight, 1.0);
}
)glsl";

static const char* kFilmDevelopGrainPrintFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
precision highp sampler3D;

uniform sampler2D uRawFilmTex;
uniform sampler2D uHalAccumTex;
uniform sampler2D uFilmCurvesTex; // 256x2 RGBA16F: y=0.25 -> densityCurves, y=0.75 -> densityCurvesBeforeDir
uniform sampler3D uPrintScanLut33;

uniform int uHasHalation;
uniform vec3 uHalationStrength;
uniform int uIsPositive;
uniform int uIsMono;
uniform float uLogExpMin;
uniform float uLogExpMax;
uniform vec3 uDensityMax;
uniform mat3 uDirMatrixT;

uniform float uMtfBlend;
uniform vec2 uTexelSize;
uniform vec2 uOutputSize;
uniform float uPixelSizeUm;

uniform float uGrainGain;
uniform float uGrainAreaUm2;
uniform vec3 uGrainScale;
uniform vec3 uGrainSublayerScale;
uniform vec3 uGrainDMin;
uniform vec3 uGrainUniformity;
uniform vec3 uLayerFractions;

uniform vec3 uPrintDMin;
uniform vec3 uPrintDMax;

uniform float uContrast;
uniform float uSaturation;
uniform int uHasHswb;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;
uniform int uApplyDither;

in vec2 vTexCoord;
out vec4 fragColor;

float sampleCurve(float x, float rowY) {
    float u = clamp((x - uLogExpMin) / max(uLogExpMax - uLogExpMin, 1e-4), 0.0, 1.0);
    float uTex = u * (255.0 / 256.0) + (0.5 / 256.0);
    return texture(uFilmCurvesTex, vec2(uTex, rowY)).r;
}

vec3 sampleCurve3(vec3 lr, float rowY) {
    vec3 u = clamp((lr - uLogExpMin) / max(uLogExpMax - uLogExpMin, 1e-4), 0.0, 1.0);
    vec3 uTex = u * (255.0 / 256.0) + vec3(0.5 / 256.0);
    return vec3(
        texture(uFilmCurvesTex, vec2(uTex.r, rowY)).r,
        texture(uFilmCurvesTex, vec2(uTex.g, rowY)).g,
        texture(uFilmCurvesTex, vec2(uTex.b, rowY)).b
    );
}

vec3 developPoint(vec3 rawRgb) {
    vec3 lr = log(max(rawRgb, vec3(0.0)) + vec3(1e-10)) * 0.4342944819;
    vec3 d0 = sampleCurve3(lr, 0.25);
    vec3 silver = (uIsPositive != 0) ? (uDensityMax - d0) : d0;
    vec3 y = lr - (uDirMatrixT * silver);
    return sampleCurve3(y, 0.75);
}

highp uvec3 pcg3d(highp uvec3 v) {
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return v;
}

vec3 grainNoise3(highp ivec2 p) {
    highp uint ux = uint(p.x + 16384);
    highp uint uy = uint(p.y + 16384);
    highp uvec3 h = pcg3d(uvec3(ux, uy, 0x9E3779B9u));
    const float inv65535 = 1.0 / 65535.0;
    vec3 u1 = vec3(float(h.x & 0xFFFFu), float(h.y & 0xFFFFu), float(h.z & 0xFFFFu)) * inv65535;
    vec3 u2 = vec3(float(h.x >> 16u),    float(h.y >> 16u),    float(h.z >> 16u))    * inv65535;
    return (u1 + u2 - vec3(1.0)) * 2.44948974;
}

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
    return clamp(color + (n1 - n2) / 255.0, 0.0, 1.0);
}

float applyHswbScalar(float v) {
    if (uHighlights != 0.0) { float cv = clamp(v, 0.0, 1.0); v += uHighlights * cv * cv * 0.2; }
    if (uShadows != 0.0) { float sv = 1.0 - clamp(v, 0.0, 1.0); v += uShadows * sv * sv * 0.2; }
    if (uWhites != 0.0) { v += uWhites * clamp((v - 0.5) * 2.0, 0.0, 1.0) * 0.2; }
    if (uBlacks != 0.0) { v += uBlacks * clamp((0.5 - v) * 2.0, 0.0, 1.0) * 0.2; }
    return max(0.0, v);
}

void main() {
    vec3 rawC = texture(uRawFilmTex, vTexCoord).rgb;
    if (uHasHalation != 0) {
        vec3 hal = texture(uHalAccumTex, vTexCoord).rgb;
        rawC = (rawC + uHalationStrength * hal) / (vec3(1.0) + uHalationStrength);
    }

    vec3 dCenter = developPoint(rawC);
    vec3 dens = dCenter;

    if (uMtfBlend > 0.001) {
        vec3 dN = developPoint(texture(uRawFilmTex, clamp(vTexCoord + vec2(0.0, uTexelSize.y), 0.0, 1.0)).rgb);
        vec3 dS = developPoint(texture(uRawFilmTex, clamp(vTexCoord - vec2(0.0, uTexelSize.y), 0.0, 1.0)).rgb);
        vec3 dE = developPoint(texture(uRawFilmTex, clamp(vTexCoord + vec2(uTexelSize.x, 0.0), 0.0, 1.0)).rgb);
        vec3 dW = developPoint(texture(uRawFilmTex, clamp(vTexCoord - vec2(uTexelSize.x, 0.0), 0.0, 1.0)).rgb);
        vec3 dBlur = 0.25 * (dN + dS + dE + dW);
        dens = mix(dCenter, dBlur, uMtfBlend);
    }

    if (uGrainGain > 0.0) {
        highp ivec2 basePx = ivec2(floor(gl_FragCoord.xy));
        vec3 gAcc =
            0.500 * grainNoise3(basePx) +
            0.250 * (grainNoise3(basePx + ivec2( 1,  0)) + grainNoise3(basePx + ivec2(-1,  0)) +
                     grainNoise3(basePx + ivec2( 0,  1)) + grainNoise3(basePx + ivec2( 0, -1))) +
            0.125 * (grainNoise3(basePx + ivec2( 1,  1)) + grainNoise3(basePx + ivec2(-1,  1)) +
                     grainNoise3(basePx + ivec2( 1, -1)) + grainNoise3(basePx + ivec2(-1, -1)));
        vec3 gClump = gAcc * 1.33333333;

        vec3 gFinal;
        if (uIsMono != 0) {
            gFinal = vec3(gClump.r);
        } else {
            float lN = 0.72 * gClump.r + 0.14 * (gClump.g + gClump.b);
            vec3 gMix = 0.88 * vec3(lN) + 0.12 * gClump;
            gFinal = gMix * vec3(1.2932, 1.4498, 1.4498);
        }

        float effPixUm = mix(18.0, clamp(uPixelSizeUm, 8.0, 36.0), 0.25);
        float effPixAreaUm2 = effPixUm * effPixUm;
        float f0 = max(uLayerFractions.x, 0.05);
        float f1 = max(uLayerFractions.y - uLayerFractions.x, 0.05);
        float f2 = max(1.0 - uLayerFractions.y, 0.05);
        vec3 dRange = max(uDensityMax + uGrainDMin, vec3(0.1));
        vec3 np = clamp((dens + uGrainDMin) / dRange, 0.0, 1.0);
        vec3 p0 = clamp(np / f0, 0.0, 1.0);
        vec3 p1 = clamp((np - uLayerFractions.x) / f1, 0.0, 1.0);
        vec3 p2 = clamp((np - uLayerFractions.y) / f2, 0.0, 1.0);
        vec3 v0 = p0 * max(vec3(1.0) - p0 * uGrainUniformity, vec3(0.0));
        vec3 v1 = p1 * max(vec3(1.0) - p1 * uGrainUniformity, vec3(0.0));
        vec3 v2 = p2 * max(vec3(1.0) - p2 * uGrainUniformity, vec3(0.0));
        vec3 areaCh = max(uGrainAreaUm2 * uGrainScale, vec3(1e-4));
        vec3 nPixPerEff = max(vec3(effPixAreaUm2) / areaCh, vec3(1.0));
        vec3 varComb = (dRange * dRange / nPixPerEff) * (
            (uGrainSublayerScale.x / f0) * v0 +
            (uGrainSublayerScale.y / f1) * v1 +
            (uGrainSublayerScale.z / f2) * v2
        );
        vec3 stdComb = sqrt(max(varComb, vec3(0.0))) * 0.18 * uGrainGain;
        dens = max(dens + gFinal * stdComb, -uGrainDMin);
    }

    vec3 normD = clamp((dens - uPrintDMin) / max(uPrintDMax - uPrintDMin, vec3(0.1)), 0.0, 1.0);
    vec3 lutCoord = normD * (32.0 / 33.0) + vec3(0.5 / 33.0);
    vec3 srgb = texture(uPrintScanLut33, lutCoord).rgb;

    if (uContrast != 0.0) {
        srgb = max(vec3(0.0), (srgb - 0.5) * (uContrast + 1.0) + 0.5);
    }
    if (uSaturation != 0.0) {
        float luma = dot(srgb, vec3(0.2126, 0.7152, 0.0722));
        srgb = max(vec3(0.0), luma + (srgb - luma) * (uSaturation + 1.0));
    }
    if (uHasHswb != 0) {
        srgb = vec3(applyHswbScalar(srgb.r), applyHswbScalar(srgb.g), applyHswbScalar(srgb.b));
    }
    srgb = clamp(srgb, 0.0, 1.0);
    if (uApplyDither != 0) {
        srgb = triangularDither(srgb, gl_FragCoord.xy);
    }
    fragColor = vec4(srgb, 1.0);
}
)glsl";

static const char* kFilmLensCharFragmentShader = R"glsl(#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;

uniform sampler2D uSrcTex;
uniform vec2 uImageSize;
uniform float uVigStrength;
uniform float uCaPx;
uniform float uSoftEdge;

in vec2 vTexCoord;
out vec4 fragColor;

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
    return clamp(color + (n1 - n2) / 255.0, 0.0, 1.0);
}

void main() {
    vec2 norm = (vTexCoord - 0.5) * 2.0;
    float r2 = dot(norm, norm);
    float r = sqrt(r2);
    float normScale = max(uImageSize.x, uImageSize.y) / 1000.0;
    vec2 shift = norm * (uCaPx * normScale * r2) / max(uImageSize, vec2(1.0));

    float outR = (uCaPx > 0.0) ? texture(uSrcTex, clamp(vTexCoord - shift, 0.0, 1.0)).r : texture(uSrcTex, vTexCoord).r;
    float outG = texture(uSrcTex, vTexCoord).g;
    float outB = (uCaPx > 0.0) ? texture(uSrcTex, clamp(vTexCoord + shift, 0.0, 1.0)).b : texture(uSrcTex, vTexCoord).b;
    vec3 col = vec3(outR, outG, outB);

    if (uSoftEdge > 0.0 && r > 0.45) {
        float w = clamp((r - 0.45) / 0.85, 0.0, 1.0) * uSoftEdge;
        vec2 stepUv = (1.25 * normScale) / max(uImageSize, vec2(1.0));
        vec3 avg = 0.25 * (
            texture(uSrcTex, clamp(vTexCoord + vec2(-stepUv.x, -stepUv.y), 0.0, 1.0)).rgb +
            texture(uSrcTex, clamp(vTexCoord + vec2( stepUv.x, -stepUv.y), 0.0, 1.0)).rgb +
            texture(uSrcTex, clamp(vTexCoord + vec2(-stepUv.x,  stepUv.y), 0.0, 1.0)).rgb +
            texture(uSrcTex, clamp(vTexCoord + vec2( stepUv.x,  stepUv.y), 0.0, 1.0)).rgb
        );
        col = mix(col, avg, w);
    }

    float vigBase = max(1.0 - uVigStrength * 0.25 * min(r2, 1.8), 0.30);
    float vig = vigBase * vigBase;
    col = triangularDither(clamp(col * vig, 0.0, 1.0), gl_FragCoord.xy);
    fragColor = vec4(col, 1.0);
}
)glsl";

} // namespace gpu
} // namespace darkbag
