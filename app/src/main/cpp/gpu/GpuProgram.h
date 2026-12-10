#pragma once

#include <GLES3/gl3.h>
#include <string>

namespace darkbag {
namespace gpu {

struct ColorPipeUniforms {
    GLint uTexR = -1;
    GLint uTexG = -1;
    GLint uTexB = -1;
    GLint uTexUnifiedRgb = -1;
    GLint uTexLsc = -1;
    GLint uHasLsc = -1;
    GLint uInputLayout = -1;
    GLint uLut3D = -1;
    GLint uHasLut = -1;
    GLint uLutSize = -1;
    GLint uWbGain = -1;
    GLint uDigitalGain = -1;
    GLint uColorTransform = -1;
    GLint uTargetLog = -1;
    GLint uColorEngineMode = -1;
    GLint uContrast = -1;
    GLint uSaturation = -1;
    GLint uHasHswb = -1;
    GLint uHighlights = -1;
    GLint uShadows = -1;
    GLint uWhites = -1;
    GLint uBlacks = -1;
    GLint uOrientation = -1;
    GLint uMirror = -1;
    GLint uZoomFactor = -1;
    GLint uPhysicalZoomFactor = -1;
    GLint uDistortionMode = -1;
    GLint uDistortionK = -1;
    GLint uDistortionCenter = -1;
    GLint uDistortionFocalPx = -1;
    GLint uDistortionFitScale = -1;
    GLint uImageSize = -1;
    // Digital Film & Optical Multi-Pass Uniforms
    GLint uTexOpticalGlow = -1;
    GLint uHasOpticalGlow = -1;
    GLint uDfOptics = -1; // extractProgram_ Pass 1: shoulder, glow, halation, grain
    GLint uDfSensMat = -1;
    GLint uDfDirMat = -1;
    GLint uDfDyeCrossMat = -1;
    GLint uDfPrintMat = -1;
    GLint uDfDMin = -1;       // d_min.rgb, mask_consume
    GLint uDfDMax = -1;       // d_max.rgb, gamma_print_eff
    GLint uDfKHd = -1;        // k_hd.rgb, black_lift
    GLint uDfE0 = -1;         // e0.rgb, shoulder_softness
    GLint uDfNu = -1;         // nu.rgb, density_offset
    GLint uDfEvShift = -1;    // ev_shift_eff.rgb, mono (0 or 1)
    GLint uDfDMask = -1;      // d_mask.rgb, view_mode (0/1/2)
    GLint uDfBaseAnchor = -1; // d_seen_base.rgb, grain_eff
    GLint uDfMidRef = -1;     // d_seen_mid18.rgb, reserved
    GLint uDfNegAnchor = -1;  // d_anchor_neg.rgb, reserved
    GLint uDfPrinterLights = -1;
    GLint uDfShadowTint = -1;
    GLint uDfHighlightTint = -1;
    GLint uDfLensOptics = -1; // caStrength, edgeSoftness, vignette, reserved
    GLint uTexBlueNoise = -1;
    GLint uHasBlueNoise = -1;
    GLint uAspectRatio = -1;
    GLint uApplyOpticalGrain = -1;
    GLint uTexSrc = -1;
    GLint uTexelStep = -1;
};

class GpuProgram {
public:
    GpuProgram();
    ~GpuProgram();

    bool build(const char* vertexSrc, const char* fragmentSrc);
    void use();
    void release();

    GLuint getProgramId() const { return programId_; }
    const ColorPipeUniforms& uniforms() const { return uniforms_; }

    void drawQuad();

private:
    GLuint compileShader(GLenum type, const char* src);

    GLuint programId_ = 0;
    GLuint vao_ = 0;
    GLuint vbo_ = 0;
    ColorPipeUniforms uniforms_;
};

} // namespace gpu
} // namespace darkbag
