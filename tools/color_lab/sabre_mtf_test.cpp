// From the repository root (Mesa EGL with GLES 3.1 and RGBA16F readback):
// g++ -std=c++17 -Iapp/src/main/cpp tools/color_lab/sabre_mtf_test.cpp -lEGL -lGLESv2 -o /tmp/sabre_mtf_test
// EGL_PLATFORM=surfaceless /tmp/sabre_mtf_test
// Exercises the production Pass 4 shader in isolation, before any ColorLook.
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <cmath>
#include <iostream>
#include <random>
#include <stdexcept>
#include "sabre/GpuSabreShader.h"
#include "sabre/SabreEngine.h"

using namespace darkbag::sabre;

static void check(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}

static GLuint setup() {
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    check(eglInitialize(display, nullptr, nullptr), "eglInitialize");
    EGLConfig config;
    EGLint count;
    const EGLint attrs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                            EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
    check(eglChooseConfig(display, attrs, &config, 1, &count) && count, "eglChooseConfig");
    const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
    check(context && eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, context), "GLES context");
    std::cout << glGetString(GL_RENDERER) << " / " << glGetString(GL_VERSION) << std::endl;
    GLuint shader = glCreateShader(GL_COMPUTE_SHADER);
    glShaderSource(shader, 1, &kSabreMtfRestorationComputeShader, nullptr);
    glCompileShader(shader);
    GLint ok;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[4096] = {};
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        throw std::runtime_error(log);
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, shader);
    glLinkProgram(program);
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    check(ok, "Pass 4 link");
    glUseProgram(program);
    return program;
}

int main() {
    constexpr int w = 131, h = 129; // Include partial workgroups and clamped borders.
    const SabreConfig cfg;
    check(cfg.sharpenStrength == 0.15f, "default strength");
    GLuint program = setup();
    auto loc = [program](const char* name) { return glGetUniformLocation(program, name); };
    glUniform1i(loc("uWidth"), w);
    glUniform1i(loc("uHeight"), h);
    glUniform2f(loc("uNoiseModel"), cfg.noiseModelS, cfg.noiseModelO);
    glUniform1f(loc("uCoringThreshold"), cfg.coringThreshold);

    std::vector<float> input(w * h * 4, 1.f), output(input.size());
    std::mt19937 rng(364);
    std::normal_distribution<float> noise(0.f, 0.0057f);
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            float value;
            if (y < 32) value = x < 65 ? 0.0625f : 0.75f;
            else if (y < 64) value = 0.4f + 0.32f * std::erf(x - 64.f + (y - 48) * 0.466f);
            else if (y < 96) value = 0.22f + 0.075f * std::sin(2.2f * x);
            else if (y < 120) value = 0.22f + noise(rng);
            else value = x < 65 ? 0.f : 0x1p-14f;
            std::fill_n(input.begin() + 4 * (y * w + x), 3, value);
        }
    }
    GLuint textures[2], fbo;
    glGenTextures(2, textures);
    for (GLuint texture : textures) {
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA16F, w, h);
    }
    glBindTexture(GL_TEXTURE_2D, textures[0]);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_FLOAT, input.data());
    glBindImageTexture(0, textures[0], 0, GL_FALSE, 0, GL_READ_ONLY, GL_RGBA16F);
    glBindImageTexture(1, textures[1], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    auto attach = [](GLuint texture) {
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "RGBA16F FBO");
    };
    attach(textures[0]); // Compare against actual half-float input, independent of Pass 4.
    glReadPixels(0, 0, w, h, GL_RGBA, GL_FLOAT, input.data());
    attach(textures[1]);
    check(glGetError() == GL_NO_ERROR, "input readback");
    for (float zoom : {1.f, 2.f}) {
        glUniform1f(loc("uZoomFactor"), zoom);
        for (float strength : {0.f, cfg.sharpenStrength, 1.25f}) {
            glUniform1f(loc("uSharpenStrength"), strength);
            glDispatchCompute((w + 15) / 16, (h + 15) / 16, 1);
            glMemoryBarrier(GL_FRAMEBUFFER_BARRIER_BIT | GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            glReadPixels(0, 0, w, h, GL_RGBA, GL_FLOAT, output.data());
            check(glGetError() == GL_NO_ERROR, "Pass 4 dispatch/readback");
            if (strength == 0.f) check(input == output, "zero strength changed pixels");
            double detailIn = 0, detailOut = 0, noiseIn = 0, noiseOut = 0;
            for (int y = 0; y < h; ++y) {
                for (int x = 0; x < w; ++x) {
                    int i = 4 * (y * w + x);
                    float lo = input[i], hi = input[i];
                    for (int dy = -1; dy <= 1; ++dy) {
                        for (int dx = -1; dx <= 1; ++dx) {
                            int j = std::clamp(y + dy, 0, h - 1) * w + std::clamp(x + dx, 0, w - 1);
                            lo = std::min(lo, input[4 * j]);
                            hi = std::max(hi, input[4 * j]);
                        }
                    }
                    for (int c = 0; c < 3; ++c) {
                        // Allow one half-float rounding step at the local bound.
                        check(output[i+c] >= lo - lo / 1024.f, "dark undershoot");
                        check(output[i+c] <= hi + hi / 1024.f, "bright overshoot");
                    }
                    if (y >= 122) check(output[i] == input[i], "near-black attenuation");
                    if (y >= 66 && y < 94) {
                        detailIn += std::pow(input[i] - 0.22, 2);
                        detailOut += std::pow(output[i] - 0.22, 2);
                    }
                    if (y >= 98 && y < 118) {
                        noiseIn += std::pow(input[i] - 0.22, 2);
                        noiseOut += std::pow(output[i] - 0.22, 2);
                    }
                }
            }
            const double detail = std::sqrt(detailOut / detailIn), flat = std::sqrt(noiseOut / noiseIn);
            std::cout << zoom << "x strength=" << strength << " texture=" << detail << " noise=" << flat << std::endl;
            if (strength == cfg.sharpenStrength) {
                check(detail > 1.001 && detail < 1.15, "fine texture response");
                check(flat >= 0.99 && flat < 1.02, "flat noise response");
            }
        }
    }
}
