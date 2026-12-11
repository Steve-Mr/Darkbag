#ifndef COLOR_PIPE_H
#define COLOR_PIPE_H

#include <vector>
#include <string>
#include <cstdint>
#include <fstream>
#include <sstream>
#include <cmath>
#include <algorithm>
#include <iostream>
#include <memory>
#include "color/WhiteBalanceEngine.h"

namespace darkbag {
namespace color {
struct DigitalFilmRecipeNative;
}
}

// --- File Writers ---
struct ImageMetadata {
    int iso = 0;
    int64_t exposureTime = 0;
    float fNumber = 0.0f;
    float focalLength = 0.0f;
    int focalLengthIn35mmFilm = 0;
    int64_t captureTimeMillis = 0;
    int64_t digitizedTimeMillis = 0;
    std::string offsetTime;
    std::string offsetTimeOriginal;
    std::string offsetTimeDigitized;
    std::string make;
    std::string model;
    std::string uniqueCameraModel;
    std::string lensModel;
    std::string software;
    std::string imageDescription;
};

struct Vec3 {
    float r, g, b;
};

struct Matrix3x3 {
    float m[9]; // Row-major: m[0]*x + m[1]*y + m[2]*z
};

Vec3 multiply(const Matrix3x3& mat, const Vec3& v);
Matrix3x3 multiply(const Matrix3x3& a, const Matrix3x3& b);
Matrix3x3 invert(const Matrix3x3& src);

// --- Log Curves ---
float srgb_oetf(float x);
float arri_logc3(float x);
float s_log3(float x);
float f_log(float x);
float vlog(float x);
float apply_log(float x, int type);

// --- LUT ---
struct LUT3D {
    int size = 0;
    std::vector<Vec3> data;
};

LUT3D load_lut(const char* path);
std::shared_ptr<LUT3D> get_cached_lut(const char* path);
void clear_lut_cache();
Vec3 apply_lut(const LUT3D& lut, Vec3 color);

// --- Color Rendering Engines ---
enum ColorEngineMode {
    COLOR_ENGINE_PBR_NEUTRAL = 0,   // Khronos PBR Neutral (Industry standard neutral 1:1 fidelity)
    COLOR_ENGINE_PURE_LUMA = 1,     // Natural Filmic / Luma Preserving (Hasselblad/Leica micro-contrast)
    COLOR_ENGINE_SONY_UCHIMURA = 2, // Sony Polyphony Digital (Gran Turismo 7)
    COLOR_ENGINE_ACES_FIT = 3,                  // Legacy ACES Filmic Fit (Original Darkbag default)
    COLOR_ENGINE_DIGITAL_FILM = 4,              // Darkbag Digital Film Engine (LUT Optical Finish ON)
    COLOR_ENGINE_DIGITAL_FILM_NO_LUT_OPTICS = 5 // Darkbag Digital Film Engine (LUT Optical Finish OFF)
};

Vec3 apply_khronos_pbr_neutral(Vec3 color);
Vec3 apply_natural_filmic(Vec3 c);
Vec3 apply_sony_uchimura(Vec3 c, float gain = 1.0f);
Vec3 apply_aces_fit(Vec3 c);

// --- Initialization ---
void init_color_pipe();

// --- Shared Pipeline ---
bool process_and_save_image(
    const unsigned short* planarData,
    int stride_x,
    int stride_y,
    int stride_c,
    const float* lensShadingVec,
    int lensShadingRows,
    int lensShadingCols,
    int width,
    int height,
    float gain,
    int targetLog,
    const LUT3D& lut,
    float exposure = 0.0f,
    float contrast = 0.0f,
    float saturation = 0.0f,
    float highlights = 0.0f,
    float shadows = 0.0f,
    float whites = 0.0f,
    float blacks = 0.0f,
    const char* jpgPath = nullptr,
    const char* tiffPath = nullptr,
    const ImageMetadata* metadata = nullptr,
    int sourceColorSpace = 0,
    const float* ccm = nullptr,
    const float* wb = nullptr,
    int orientation = 0,
    unsigned char* out_rgb_buffer = nullptr,
    int out_width = 0,
    int out_height = 0,
    bool isPreview = false,
    int downsampleFactor = 1,
    float zoomFactor = 1.0f,
    bool mirror = false,
    bool enableMemoryColor = false,
    int colorEngineMode = 0,
    // Minimal, spec-faithful single-frame path: keep the sensor data linear
    // (no knee) and neutralize sensor-saturated pixels point-wise instead of
    // applying the display-oriented highlight desaturation ramp.
    bool faithfulHighlights = false,
    int outJpgFd = -1,
    int64_t* outColorPipeMs = nullptr,
    int64_t* outJpegEncodeMs = nullptr,
    int distortionMode = 0,
    const float* distortionCoeffs = nullptr,
    const float* intrinsicCalibration = nullptr,
    float focalLength = 0.0f,
    float physicalZoomFactor = 1.0f,
    const darkbag::color::DigitalFilmRecipeNative* digitalFilmRecipe = nullptr
);

bool write_dng(
    const char* filename,
    int width,
    int height,
    const unsigned short* planarData,
    int stride_x,
    int stride_y,
    int stride_c,
    int whiteLevel,
    const std::vector<float>& ccm,
    const ImageMetadata& metadata,
    int orientation,
    bool mirror = false,
    float baselineExposure = 0.0f,
    const float* wbVec = nullptr,
    const float* colorMatrix1 = nullptr,
    const float* colorMatrix2 = nullptr,
    const float* forwardMatrix1 = nullptr,
    const float* forwardMatrix2 = nullptr,
    int calibIllum1 = 21,
    int calibIllum2 = 17,
    const float* neutralColorPoint = nullptr,
    int outFd = -1,
    int dngCompressionMode = 0,
    bool isBayer = false,
    int cfaPattern = 0,
    const float* blackLevelPattern = nullptr,
    const double* noiseProfile = nullptr,
    const int* activeArea = nullptr,
    const float* lensShadingMap = nullptr,
    int lensShadingRows = 0,
    int lensShadingCols = 0,
    int distortionMode = 0,
    const float* distortionCoeffs = nullptr,
    const float* intrinsicCalibration = nullptr,
    float focalLength = 0.0f
);

std::vector<unsigned char> encode_lossless_jpeg16(
    const unsigned short* planarData,
    int width,
    int height,
    int stride_x,
    int stride_y,
    int stride_c,
    int num_channels = 3
);

std::vector<unsigned char> make_bayer_preview_rgb8(
    const unsigned short* bayerData,
    int stride_x,
    int stride_y,
    int width,
    int height,
    int cfaPattern,
    int targetLongEdge,
    int orientation,
    bool mirror,
    float gain,
    int& outWidth,
    int& outHeight,
    const float* wbVec = nullptr,
    const Matrix3x3* ccmMat = nullptr,
    const float* blackLevelPattern = nullptr,
    int whiteLevel = 65535
);

bool write_bmp(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c);

bool write_jpeg(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c, int quality);

bool write_tiff(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c, const ImageMetadata* metadata = nullptr);

bool write_tiff_rgba8(const char* filename, int width, int height, const unsigned char* data, const ImageMetadata* metadata = nullptr);

int compute_preview_downsample_factor(int width, int height, int targetLongEdge);

// --- DNG Calibration & Opcode Extraction ---
bool parse_dng_gainmap_opcodes(
    const uint8_t* data,
    size_t len,
    std::vector<float>& outMap,
    int& outRows,
    int& outCols,
    int cfaPattern = 0
);

bool parse_dng_warp_opcodes(
    const uint8_t* data,
    size_t len,
    int imageWidth,
    int imageHeight,
    float outCoeffs[5],
    float outIntrinsic[5]
);

bool compute_render_ccm(
    const float* forwardMatrix1,
    const float* forwardMatrix2,
    const float* colorMatrix1,
    const float* colorMatrix2,
    int calibIllum1,
    int calibIllum2,
    const float* neutralColorPoint,
    const float* wb,
    float* outCcm
);

#endif // COLOR_PIPE_H
