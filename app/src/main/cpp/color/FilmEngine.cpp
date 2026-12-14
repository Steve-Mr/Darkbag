#include "FilmEngine.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <fstream>
#include <mutex>
#include <thread>

namespace darkbag {
namespace color {

namespace {

constexpr char kPackMagic[4] = {'D', 'B', 'F', 'P'};
constexpr uint32_t kPackVersion = 1;
constexpr float kLog10_2 = 0.3010299957f;
constexpr float kLn10 = 2.302585093f;

class BinaryReader {
public:
    BinaryReader(const uint8_t* data, size_t size) : data_(data), size_(size) {}

    bool readBytes(void* dst, size_t n) {
        if (offset_ + n > size_) return false;
        std::memcpy(dst, data_ + offset_, n);
        offset_ += n;
        return true;
    }

    template <typename T>
    bool readVal(T& out) {
        return readBytes(&out, sizeof(T));
    }

    bool readFloats(float* dst, size_t count) {
        return readBytes(dst, count * sizeof(float));
    }

    size_t remaining() const { return size_ - offset_; }

private:
    const uint8_t* data_;
    size_t size_;
    size_t offset_ = 0;
};

inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline FilmRgb mul3x3(const float m[9], FilmRgb v) {
    return {
        m[0] * v.r + m[1] * v.g + m[2] * v.b,
        m[3] * v.r + m[4] * v.g + m[5] * v.b,
        m[6] * v.r + m[7] * v.g + m[8] * v.b
    };
}

inline float linearToSrgb(float c) {
    c = std::max(0.0f, c);
    if (c <= 0.0031308f) return 12.92f * c;
    return clampf(1.055f * std::pow(c, 1.0f / 2.4f) - 0.055f, 0.0f, 1.0f);
}

inline float interp1D(const float* curve, int len, float x, float xMin, float xMax) {
    if (len <= 1) return curve[0];
    if (!(x >= xMin)) return curve[0];
    if (x >= xMax) return curve[len - 1];
    const float t = ((x - xMin) / (xMax - xMin)) * static_cast<float>(len - 1);
    const int i0 = std::clamp(static_cast<int>(t), 0, len - 2);
    const float f = clampf(t - static_cast<float>(i0), 0.0f, 1.0f);
    return curve[i0] * (1.0f - f) + curve[i0 + 1] * f;
}

inline FilmRgb interpCurve3(const float curves[3][256], int len, float xMin, float xMax, FilmRgb logRaw) {
    return {
        interp1D(curves[0], len, logRaw.r, xMin, xMax),
        interp1D(curves[1], len, logRaw.g, xMin, xMax),
        interp1D(curves[2], len, logRaw.b, xMin, xMax)
    };
}

// Fast OkLab <-> Linear sRGB for perceptual lightness & hue-preserving gamut containment
inline void linearSrgbToOklab(FilmRgb c, float& L, float& a, float& b) {
    const float l = 0.4122214708f * c.r + 0.5363325363f * c.g + 0.0514459929f * c.b;
    const float m = 0.2119034982f * c.r + 0.6806995451f * c.g + 0.1073969566f * c.b;
    const float s = 0.0883024619f * c.r + 0.2817188376f * c.g + 0.6299787005f * c.b;
    const float l_ = std::cbrtf(l);
    const float m_ = std::cbrtf(m);
    const float s_ = std::cbrtf(s);
    L = 0.2104542553f * l_ + 0.7936177850f * m_ - 0.0040720468f * s_;
    a = 1.9779984951f * l_ - 2.4285922050f * m_ + 0.4505937099f * s_;
    b = 0.0259040371f * l_ + 0.7827717662f * m_ - 0.8086757660f * s_;
}

inline FilmRgb oklabToLinearSrgb(float L, float a, float b) {
    const float l_ = L + 0.3963377774f * a + 0.2158037573f * b;
    const float m_ = L - 0.1055613458f * a - 0.0638541728f * b;
    const float s_ = L - 0.0894841775f * a - 1.2914855480f * b;
    const float l = l_ * l_ * l_;
    const float m = m_ * m_ * m_;
    const float s = s_ * s_ * s_;
    return {
        +4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
        -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
        -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s
    };
}

inline FilmRgb compressOutputSrgbLinear(FilmRgb rgbLin) {
    float L, a, b;
    linearSrgbToOklab(rgbLin, L, a, b);
    if (L <= 0.0f) {
        return {0.0f, 0.0f, 0.0f};
    }

    // One-sided soft lightness roll-off above tL=0.88 (keeps 0.0..0.88 untouched, 8.0+ smoothly -> 1.0)
    constexpr float tL = 0.88f;
    if (L > tL) {
        constexpr float span = 1.0f - tL;
        const float u = (L - tL) / span;
        constexpr float p = 5.0f;
        L = tL + span * (u / std::pow(1.0f + std::pow(u, p), 1.0f / p));
    }

    if (L >= 0.9999f) {
        a = 0.0f;
        b = 0.0f;
    }

    // Exact OkLch chroma Reinhard knee (threshold=0.0, limit=1.0, power=6.0) matching spektrafilm
    const float C = std::hypot(a, b);
    if (C > 1e-6f && L > 1e-5f && L < 0.9999f) {
        const float cosH = a / C;
        const float sinH = b / C;
        // Find exact sRGB cube boundary C_max(L, h) via binary search
        float lo = 0.0f;
        float hi = 0.55f;
        for (int it = 0; it < 12; ++it) {
            const float mid = 0.5f * (lo + hi);
            const FilmRgb cand = oklabToLinearSrgb(L, mid * cosH, mid * sinH);
            if (cand.r >= 0.0f && cand.g >= 0.0f && cand.b >= 0.0f &&
                cand.r <= 1.0f && cand.g <= 1.0f && cand.b <= 1.0f) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        const float cMax = std::max(lo, 1e-6f);
        const float d = C / cMax;
        const float d6 = std::pow(d, 6.0f);
        const float dComp = d / std::pow(1.0f + d6, 1.0f / 6.0f);
        const float cNew = dComp * cMax;
        a = cNew * cosH;
        b = cNew * sinH;
    }

    FilmRgb out = oklabToLinearSrgb(L, a, b);
    return {
        clampf(out.r, 0.0f, 1.0f),
        clampf(out.g, 0.0f, 1.0f),
        clampf(out.b, 0.0f, 1.0f)
    };
}

inline void spectralTransmittance(const FilmStockData& s, FilmRgb d, float outT[81]) {
    for (int l = 0; l < 81; ++l) {
        const float dens = d.r * s.channelDensity[0][l] +
                           d.g * s.channelDensity[1][l] +
                           d.b * s.channelDensity[2][l] +
                           s.baseDensity[l];
        outT[l] = std::exp(-dens * kLn10);
    }
}

inline void spectralTransmittancePaper(const FilmPaperData& p, FilmRgb d, float outT[81]) {
    for (int l = 0; l < 81; ++l) {
        const float dens = d.r * p.channelDensity[0][l] +
                           d.g * p.channelDensity[1][l] +
                           d.b * p.channelDensity[2][l] +
                           p.baseDensity[l];
        outT[l] = std::exp(-dens * kLn10);
    }
}

// Fast separable Gaussian blur (3-pass box approximation or exact truncated kernel) on 3-channel float buffer
void gaussianBlurRgb(const float* src, float* dst, int w, int h, const float sigma[3]) {
    if (w <= 0 || h <= 0) return;
    std::vector<float> tmp(static_cast<size_t>(w) * h * 3);

    for (int ch = 0; ch < 3; ++ch) {
        const float s = sigma[ch];
        if (s < 0.35f) {
            for (int i = 0; i < w * h; ++i) {
                dst[i * 3 + ch] = src[i * 3 + ch];
            }
            continue;
        }
        const int radius = std::min(std::max(1, static_cast<int>(std::ceil(s * 2.5f))), 128);
        std::vector<float> kernel(radius + 1);
        const float inv2s2 = 1.0f / (2.0f * s * s);
        float wsum = 1.0f;
        kernel[0] = 1.0f;
        for (int k = 1; k <= radius; ++k) {
            kernel[k] = std::exp(-static_cast<float>(k * k) * inv2s2);
            wsum += 2.0f * kernel[k];
        }
        const float invW = 1.0f / wsum;
        for (int k = 0; k <= radius; ++k) kernel[k] *= invW;

        // Horizontal
        for (int y = 0; y < h; ++y) {
            const float* rowIn = src + static_cast<size_t>(y) * w * 3;
            float* rowOut = tmp.data() + static_cast<size_t>(y) * w * 3;
            for (int x = 0; x < w; ++x) {
                float acc = kernel[0] * rowIn[x * 3 + ch];
                for (int k = 1; k <= radius; ++k) {
                    const int xl = std::max(0, x - k);
                    const int xr = std::min(w - 1, x + k);
                    acc += kernel[k] * (rowIn[xl * 3 + ch] + rowIn[xr * 3 + ch]);
                }
                rowOut[x * 3 + ch] = acc;
            }
        }
        // Vertical
        for (int y = 0; y < h; ++y) {
            float* rowOut = dst + static_cast<size_t>(y) * w * 3;
            for (int x = 0; x < w; ++x) {
                float acc = kernel[0] * tmp[(static_cast<size_t>(y) * w + x) * 3 + ch];
                for (int k = 1; k <= radius; ++k) {
                    const int yt = std::max(0, y - k);
                    const int yb = std::min(h - 1, y + k);
                    acc += kernel[k] * (
                        tmp[(static_cast<size_t>(yt) * w + x) * 3 + ch] +
                        tmp[(static_cast<size_t>(yb) * w + x) * 3 + ch]
                    );
                }
                rowOut[x * 3 + ch] = acc;
            }
        }
    }
}

// Fast 3D PCG hash (matches vkdt filmsim) for non-periodic continuous physical grain
inline void pcg3d(uint32_t vx, uint32_t vy, uint32_t vz, uint32_t& ox, uint32_t& oy, uint32_t& oz) {
    vx = vx * 1664525U + 1013904223U;
    vy = vy * 1664525U + 1013904223U;
    vz = vz * 1664525U + 1013904223U;
    vx += vy * vz;
    vy += vz * vx;
    vz += vx * vy;
    vx ^= vx >> 16U;
    vy ^= vy >> 16U;
    vz ^= vz >> 16U;
    vx += vy * vz;
    vy += vz * vx;
    vz += vx * vy;
    ox = vx;
    oy = vy;
    oz = vz;
}

inline float evalFLogToLinear(float x) {
    // Fujifilm F-Log (matches LutGlShaderPipeline.kt targetLog == 3)
    constexpr float a = 5.555556f;
    constexpr float b = 0.064829f;
    constexpr float c = 0.245281f;
    constexpr float d = 0.384316f;
    constexpr float cutX = 0.000889f;
    constexpr float slope = 8.799461f;
    constexpr float offset = 0.092864f;
    constexpr float cutY = slope * cutX + offset; // 0.10068672f
    if (x < cutY) {
        return std::max(0.0f, (x - offset) / slope);
    }
    return std::max(0.0f, (std::exp(((x - d) / c) * kLn10) - b) / a);
}

} // namespace

bool FilmPack::loadFromMemory(const uint8_t* data, size_t size) {
    loaded_ = false;
    stocks_.clear();
    papers_.clear();
    pairs_.clear();

    if (!data || size < 32) return false;
    BinaryReader rd(data, size);

    char magic[4] = {};
    uint32_t ver = 0, nStocks = 0, nPapers = 0, nBands = 0, cLen = 0, lutRes = 0;
    float leMin = -3.0f, leMax = 4.0f;
    if (!rd.readBytes(magic, 4) || std::memcmp(magic, kPackMagic, 4) != 0) return false;
    if (!rd.readVal(ver) || ver != kPackVersion) return false;
    if (!rd.readVal(nStocks) || !rd.readVal(nPapers) || !rd.readVal(nBands)) return false;
    if (!rd.readVal(cLen) || !rd.readVal(lutRes) || !rd.readVal(leMin) || !rd.readVal(leMax)) return false;
    if (nStocks == 0 || nStocks > 64 || nPapers == 0 || nPapers > 32 || nBands != 81 || cLen != 256 || lutRes != 64) {
        return false;
    }

    numBands_ = static_cast<int>(nBands);
    curveLen_ = static_cast<int>(cLen);
    expLutRes_ = static_cast<int>(lutRes);
    logExpMin_ = leMin;
    logExpMax_ = leMax;

    stocks_.resize(nStocks);
    for (uint32_t i = 0; i < nStocks; ++i) {
        FilmStockData& s = stocks_[i];
        char idBuf[32] = {};
        uint8_t flags[4] = {};
        if (!rd.readBytes(idBuf, 32) || !rd.readBytes(flags, 4)) return false;
        idBuf[31] = '\0';
        s.id = idBuf;
        s.isPositive = (flags[0] != 0);
        s.isMono = (flags[1] != 0);
        s.isCine = (flags[2] != 0);

        if (!rd.readFloats(s.rec2020ToXyz, 9)) return false;
        s.exposureLut64.resize(static_cast<size_t>(lutRes) * lutRes * 3);
        if (!rd.readFloats(s.exposureLut64.data(), s.exposureLut64.size())) return false;
        if (!rd.readFloats(&s.channelDensity[0][0], 3 * 81)) return false;
        if (!rd.readFloats(s.baseDensity, 81)) return false;
        if (!rd.readFloats(&s.densityCurves[0][0], 3 * 256)) return false;
        if (!rd.readFloats(&s.densityCurvesBeforeDir[0][0], 3 * 256)) return false;
        if (!rd.readFloats(s.dirMatrix, 9)) return false;
        if (!rd.readFloats(s.densityMax, 3)) return false;
        if (!rd.readVal(s.dirDiffusionUm)) return false;
        if (!rd.readVal(s.grainAreaUm2)) return false;
        if (!rd.readFloats(s.grainScale, 3)) return false;
        if (!rd.readFloats(s.grainSublayerScale, 3)) return false;
        if (!rd.readFloats(s.grainDMin, 3)) return false;
        if (!rd.readFloats(s.grainUniformity, 3)) return false;
        if (!rd.readFloats(s.layerFractions, 3)) return false;
        if (!rd.readVal(s.scatterAmount)) return false;
        if (!rd.readFloats(s.scatterCoreUm, 3)) return false;
        if (!rd.readFloats(s.scatterTailUm, 3)) return false;
        if (!rd.readFloats(s.scatterTailWeight, 3)) return false;
        if (!rd.readFloats(s.halationStrength, 3)) return false;
        if (!rd.readFloats(s.halationSigmaUm, 3)) return false;
        uint32_t nBounces = 1;
        if (!rd.readVal(nBounces) || !rd.readVal(s.halationBounceDecay)) return false;
        s.halationNBounces = static_cast<int>(nBounces);
        if (!rd.readFloats(&s.scanFactorFilm[0][0], 3 * 81)) return false;
        if (!rd.readFloats(s.xyzToSrgbFilm, 9)) return false;
        if (!rd.readVal(s.bwCorrMFilm) || !rd.readVal(s.bwCorrQFilm) || !rd.readVal(s.posExpCorr)) return false;
    }

    papers_.resize(nPapers);
    for (uint32_t j = 0; j < nPapers; ++j) {
        FilmPaperData& p = papers_[j];
        char idBuf[32] = {};
        if (!rd.readBytes(idBuf, 32)) return false;
        idBuf[31] = '\0';
        p.id = idBuf;
        if (!rd.readFloats(&p.channelDensity[0][0], 3 * 81)) return false;
        if (!rd.readFloats(p.baseDensity, 81)) return false;
        if (!rd.readFloats(&p.densityCurves[0][0], 3 * 256)) return false;
        if (!rd.readFloats(&p.scanFactorPaper[0][0], 3 * 81)) return false;
        if (!rd.readFloats(p.xyzToSrgbPaper, 9)) return false;
    }

    pairs_.resize(static_cast<size_t>(nStocks) * nPapers);
    for (size_t k = 0; k < pairs_.size(); ++k) {
        if (!rd.readFloats(&pairs_[k].enlargerFactor[0][0], 3 * 81)) return false;
        if (!rd.readVal(pairs_[k].bwCorrM) || !rd.readVal(pairs_[k].bwCorrQ)) return false;
    }

    loaded_ = (rd.remaining() == 0);
    return loaded_;
}

bool FilmPack::loadFromFile(const std::string& path) {
    std::ifstream ifs(path, std::ios::binary | std::ios::ate);
    if (!ifs) return false;
    const std::streamsize sz = ifs.tellg();
    if (sz <= 0) return false;
    ifs.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf(static_cast<size_t>(sz));
    if (!ifs.read(reinterpret_cast<char*>(buf.data()), sz)) return false;
    return loadFromMemory(buf.data(), buf.size());
}

const FilmStockData& FilmPack::stock(int idx) const {
    const int safe = std::clamp(idx, 0, static_cast<int>(stocks_.size()) - 1);
    return stocks_[safe];
}

const FilmPaperData& FilmPack::paper(int idx) const {
    const int safe = std::clamp(idx, 0, static_cast<int>(papers_.size()) - 1);
    return papers_[safe];
}

const FilmPairData& FilmPack::pair(int stockIdx, int paperIdx) const {
    const int s = std::clamp(stockIdx, 0, static_cast<int>(stocks_.size()) - 1);
    const int p = std::clamp(paperIdx, 0, static_cast<int>(papers_.size()) - 1);
    return pairs_[static_cast<size_t>(s) * papers_.size() + p];
}

bool resolveFilmState(const FilmPack& pack, const FilmRecipeNative& recipe, FilmResolvedState& outState) {
    if (!pack.isLoaded()) return false;
    outState.pack = &pack;
    outState.recipe = recipe;
    outState.recipe.stockIndex = std::clamp(recipe.stockIndex, 0, pack.numStocks() - 1);
    outState.recipe.paperIndex = std::clamp(recipe.paperIndex, 0, pack.numPapers() - 1);
    outState.recipe.grainScale = clampf(recipe.grainScale, 0.0f, 2.0f);
    outState.recipe.halationScale = clampf(recipe.halationScale, 0.0f, 2.0f);
    outState.recipe.exposureEv = clampf(recipe.exposureEv, -3.0f, 3.0f);
    outState.stock = &pack.stock(outState.recipe.stockIndex);
    outState.paper = &pack.paper(outState.recipe.paperIndex);
    outState.pair = &pack.pair(outState.recipe.stockIndex, outState.recipe.paperIndex);
    outState.exposureScale = std::exp2(outState.recipe.exposureEv + outState.scannerExposureOffsetEv);
    return true;
}

FilmRgb exposeRec2020(FilmRgb linearRec2020, const FilmResolvedState& state) {
    const FilmStockData& s = *state.stock;
    const FilmRgb clamped = {
        std::max(0.0f, linearRec2020.r),
        std::max(0.0f, linearRec2020.g),
        std::max(0.0f, linearRec2020.b)
    };
    const FilmRgb xyz = mul3x3(s.rec2020ToXyz, clamped);
    const float b = xyz.r + xyz.g + xyz.b;
    if (b <= 1e-10f) return {0.0f, 0.0f, 0.0f};

    const float invB = 1.0f / b;
    const float tx = xyz.r * invB;
    const float ty = xyz.g * invB;
    const float denom = std::max(1.0f - tx, 1e-10f);
    const float qx = clampf((1.0f - tx) * (1.0f - tx), 0.0f, 1.0f);
    const float qy = clampf(ty / denom, 0.0f, 1.0f);

    const int n = state.pack->expLutRes();
    const float fx = qx * static_cast<float>(n - 1);
    const float fy = qy * static_cast<float>(n - 1);
    const int i0 = std::min(static_cast<int>(fx), n - 2);
    const int j0 = std::min(static_cast<int>(fy), n - 2);
    const float u = fx - static_cast<float>(i0);
    const float v = fy - static_cast<float>(j0);

    const float* lut = s.exposureLut64.data();
    const size_t idx00 = (static_cast<size_t>(i0) * n + j0) * 3;
    const size_t idx10 = (static_cast<size_t>(i0 + 1) * n + j0) * 3;
    const size_t idx01 = (static_cast<size_t>(i0) * n + (j0 + 1)) * 3;
    const size_t idx11 = (static_cast<size_t>(i0 + 1) * n + (j0 + 1)) * 3;

    auto sampleCh = [&](int c) -> float {
        const float v00 = lut[idx00 + c];
        const float v10 = lut[idx10 + c];
        const float v01 = lut[idx01 + c];
        const float v11 = lut[idx11 + c];
        const float row0 = v00 * (1.0f - u) + v10 * u;
        const float row1 = v01 * (1.0f - u) + v11 * u;
        return (row0 * (1.0f - v) + row1 * v) * b;
    };

    const float scale = state.exposureScale * (s.isPositive ? s.posExpCorr : 1.0f);
    return {
        sampleCh(0) * scale,
        sampleCh(1) * scale,
        sampleCh(2) * scale
    };
}

void applyHalationImage(float* rawRgb, int width, int height, const FilmResolvedState& state) {
    if (!rawRgb || width <= 0 || height <= 0 || state.recipe.halationScale <= 0.0f) return;
    const FilmStockData& s = *state.stock;
    if (s.isMono) return;

    const int longEdge = std::max(width, height);
    const float pixelSizeUm = 36000.0f / static_cast<float>(longEdge);
    const size_t nPix = static_cast<size_t>(width) * height;

    // 1. In-emulsion scatter (energy-preserving core + tail)
    if (s.scatterAmount > 0.0f) {
        const float sigCore[3] = {
            s.scatterCoreUm[0] / pixelSizeUm,
            s.scatterCoreUm[1] / pixelSizeUm,
            s.scatterCoreUm[2] / pixelSizeUm
        };
        const float sigTail[3] = {
            s.scatterTailUm[0] / pixelSizeUm,
            s.scatterTailUm[1] / pixelSizeUm,
            s.scatterTailUm[2] / pixelSizeUm
        };
        std::vector<float> coreBuf(nPix * 3);
        std::vector<float> tailBuf(nPix * 3);
        gaussianBlurRgb(rawRgb, coreBuf.data(), width, height, sigCore);
        gaussianBlurRgb(rawRgb, tailBuf.data(), width, height, sigTail);
        const float sa = s.scatterAmount;
        for (size_t i = 0; i < nPix; ++i) {
            for (int c = 0; c < 3; ++c) {
                const float w = s.scatterTailWeight[c];
                const float scat = (1.0f - w) * coreBuf[i * 3 + c] + w * tailBuf[i * 3 + c];
                rawRgb[i * 3 + c] = (1.0f - sa) * rawRgb[i * 3 + c] + sa * scat;
            }
        }
    }

    // 2. Multi-bounce back-reflection halation (downsampled 1/4 res for fast physical spread)
    const float aTot[3] = {
        s.halationStrength[0] * state.recipe.halationScale,
        s.halationStrength[1] * state.recipe.halationScale,
        s.halationStrength[2] * state.recipe.halationScale
    };
    if (aTot[0] <= 1e-6f && aTot[1] <= 1e-6f && aTot[2] <= 1e-6f) return;

    const int dw = std::max(1, width / 4);
    const int dh = std::max(1, height / 4);
    const float dsPixUm = 36000.0f / static_cast<float>(std::max(dw, dh));
    std::vector<float> dsSrc(static_cast<size_t>(dw) * dh * 3, 0.0f);
    for (int y = 0; y < dh; ++y) {
        const int sy = std::min(y * 4, height - 1);
        for (int x = 0; x < dw; ++x) {
            const int sx = std::min(x * 4, width - 1);
            const size_t srcIdx = (static_cast<size_t>(sy) * width + sx) * 3;
            const size_t dstIdx = (static_cast<size_t>(y) * dw + x) * 3;
            dsSrc[dstIdx + 0] = rawRgb[srcIdx + 0];
            dsSrc[dstIdx + 1] = rawRgb[srcIdx + 1];
            dsSrc[dstIdx + 2] = rawRgb[srcIdx + 2];
        }
    }

    const int nBounces = std::clamp(s.halationNBounces, 1, 6);
    float wSum = 0.0f;
    float wArr[6] = {};
    for (int k = 0; k < nBounces; ++k) {
        wArr[k] = std::pow(s.halationBounceDecay, static_cast<float>(k));
        wSum += wArr[k];
    }
    std::vector<float> halAccum(static_cast<size_t>(dw) * dh * 3, 0.0f);
    std::vector<float> bounceBuf(static_cast<size_t>(dw) * dh * 3);
    for (int k = 0; k < nBounces; ++k) {
        const float wk = wArr[k] / wSum;
        const float mul = std::sqrt(static_cast<float>(k + 1));
        const float sig[3] = {
            (s.halationSigmaUm[0] * mul) / dsPixUm,
            (s.halationSigmaUm[1] * mul) / dsPixUm,
            (s.halationSigmaUm[2] * mul) / dsPixUm
        };
        gaussianBlurRgb(dsSrc.data(), bounceBuf.data(), dw, dh, sig);
        for (size_t i = 0; i < static_cast<size_t>(dw) * dh * 3; ++i) {
            halAccum[i] += wk * bounceBuf[i];
        }
    }

    // Bilinear upsample halAccum and inject into linear raw exposure before log10
    for (int y = 0; y < height; ++y) {
        const float gy = (static_cast<float>(y) / static_cast<float>(std::max(1, height - 1))) * static_cast<float>(dh - 1);
        const int y0 = std::min(static_cast<int>(gy), std::max(0, dh - 2));
        const int y1 = std::min(y0 + 1, dh - 1);
        const float fy = gy - static_cast<float>(y0);
        for (int x = 0; x < width; ++x) {
            const float gx = (static_cast<float>(x) / static_cast<float>(std::max(1, width - 1))) * static_cast<float>(dw - 1);
            const int x0 = std::min(static_cast<int>(gx), std::max(0, dw - 2));
            const int x1 = std::min(x0 + 1, dw - 1);
            const float fx = gx - static_cast<float>(x0);
            const size_t i00 = (static_cast<size_t>(y0) * dw + x0) * 3;
            const size_t i10 = (static_cast<size_t>(y0) * dw + x1) * 3;
            const size_t i01 = (static_cast<size_t>(y1) * dw + x0) * 3;
            const size_t i11 = (static_cast<size_t>(y1) * dw + x1) * 3;
            const size_t outIdx = (static_cast<size_t>(y) * width + x) * 3;
            for (int c = 0; c < 3; ++c) {
                const float h0 = halAccum[i00 + c] * (1.0f - fx) + halAccum[i10 + c] * fx;
                const float h1 = halAccum[i01 + c] * (1.0f - fx) + halAccum[i11 + c] * fx;
                const float hVal = h0 * (1.0f - fy) + h1 * fy;
                rawRgb[outIdx + c] = (rawRgb[outIdx + c] + aTot[c] * hVal) / (1.0f + aTot[c]);
            }
        }
    }
}

FilmRgb developFilmPoint(FilmRgb logRaw, const FilmResolvedState& state) {
    const FilmStockData& s = *state.stock;
    const int cLen = state.pack->curveLen();
    const float xMin = state.pack->logExpMin();
    const float xMax = state.pack->logExpMax();

    const FilmRgb d0 = interpCurve3(s.densityCurves, cLen, xMin, xMax, logRaw);
    const FilmRgb silver = s.isPositive
        ? FilmRgb{s.densityMax[0] - d0.r, s.densityMax[1] - d0.g, s.densityMax[2] - d0.b}
        : d0;

    // dirMatrix: donor row, receiver column -> receiver_m = sum_k silver_k * M[k, m]
    const float* M = s.dirMatrix;
    const FilmRgb corr = {
        silver.r * M[0] + silver.g * M[3] + silver.b * M[6],
        silver.r * M[1] + silver.g * M[4] + silver.b * M[7],
        silver.r * M[2] + silver.g * M[5] + silver.b * M[8]
    };
    const FilmRgb y = {
        logRaw.r - corr.r,
        logRaw.g - corr.g,
        logRaw.b - corr.b
    };
    return interpCurve3(s.densityCurvesBeforeDir, cLen, xMin, xMax, y);
}

void developFilmAndGrainImage(
    const float* logRawRgb,
    float* outDensityCmy,
    int width,
    int height,
    const FilmResolvedState& state,
    bool applySpatialEffects
) {
    if (!logRawRgb || !outDensityCmy || width <= 0 || height <= 0) return;
    const FilmStockData& s = *state.stock;
    const int cLen = state.pack->curveLen();
    const float xMin = state.pack->logExpMin();
    const float xMax = state.pack->logExpMax();
    const size_t nPix = static_cast<size_t>(width) * height;
    const float pixelSizeUm = 36000.0f / static_cast<float>(std::max(width, height));

    // 1. Initial H-D curve + spatial DIR coupler diffusion
    std::vector<float> silverBuf(nPix * 3);
    for (size_t i = 0; i < nPix; ++i) {
        const FilmRgb lr = {logRawRgb[i * 3 + 0], logRawRgb[i * 3 + 1], logRawRgb[i * 3 + 2]};
        const FilmRgb d0 = interpCurve3(s.densityCurves, cLen, xMin, xMax, lr);
        silverBuf[i * 3 + 0] = s.isPositive ? (s.densityMax[0] - d0.r) : d0.r;
        silverBuf[i * 3 + 1] = s.isPositive ? (s.densityMax[1] - d0.g) : d0.g;
        silverBuf[i * 3 + 2] = s.isPositive ? (s.densityMax[2] - d0.b) : d0.b;
    }

    if (applySpatialEffects && s.dirDiffusionUm > 0.0f) {
        const float sig = s.dirDiffusionUm / pixelSizeUm;
        if (sig >= 0.35f) {
            const float sig3[3] = {sig, sig, sig};
            std::vector<float> diffused(nPix * 3);
            gaussianBlurRgb(silverBuf.data(), diffused.data(), width, height, sig3);
            silverBuf.swap(diffused);
        }
    }

    const float* M = s.dirMatrix;
    for (size_t i = 0; i < nPix; ++i) {
        const float sr = silverBuf[i * 3 + 0];
        const float sg = silverBuf[i * 3 + 1];
        const float sb = silverBuf[i * 3 + 2];
        const FilmRgb y = {
            logRawRgb[i * 3 + 0] - (sr * M[0] + sg * M[3] + sb * M[6]),
            logRawRgb[i * 3 + 1] - (sr * M[1] + sg * M[4] + sb * M[7]),
            logRawRgb[i * 3 + 2] - (sr * M[2] + sg * M[5] + sb * M[8])
        };
        const FilmRgb d = interpCurve3(s.densityCurvesBeforeDir, cLen, xMin, xMax, y);
        outDensityCmy[i * 3 + 0] = d.r;
        outDensityCmy[i * 3 + 1] = d.g;
        outDensityCmy[i * 3 + 2] = d.b;
    }

    if (!applySpatialEffects) return;

    // 2. Physical 35mm-equivalent emulsion MTF light softening ("image is made of grain")
    const float mtfSigma = clampf((3.2f * std::sqrt(std::max(s.grainAreaUm2, 0.04f) / 0.2f)) / pixelSizeUm, 0.0f, 1.8f);
    if (mtfSigma >= 0.25f) {
        const float sig3[3] = {mtfSigma, mtfSigma, mtfSigma};
        std::vector<float> soft(nPix * 3);
        gaussianBlurRgb(outDensityCmy, soft.data(), width, height, sig3);
        for (size_t i = 0; i < nPix * 3; ++i) {
            outDensityCmy[i] = 0.72f * outDensityCmy[i] + 0.28f * soft[i];
        }
    }

    // 3. Resolution-independent 3-sublayer physical silver halide grain (continuous PCG3D kernel, zero tiling)
    if (state.recipe.grainScale <= 0.0f) return;

    const float pixAreaUm2 = pixelSizeUm * pixelSizeUm;
    const float grainGain = state.recipe.grainScale;
    const float f0 = std::max(s.layerFractions[0], 0.05f);
    const float f1 = std::max(s.layerFractions[1] - s.layerFractions[0], 0.05f);
    const float f2 = std::max(1.0f - s.layerFractions[1], 0.05f);

    // Physical lattice coordinate step in 35mm emulsion space (normalized to short/long edge, zero 128px tiling)
    const float latticeScale = pixelSizeUm / 12.0f;
    const int particlesPerCell = 6;

    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const size_t idx = (static_cast<size_t>(y) * width + x) * 3;
            const float px = static_cast<float>(x) * latticeScale + 17.3f;
            const float py = static_cast<float>(y) * latticeScale + 31.7f;
            const int ix = static_cast<int>(std::floor(px));
            const int iy = static_cast<int>(std::floor(py));
            const float fx = px - static_cast<float>(ix);
            const float fy = py - static_cast<float>(iy);

            float acc[3] = {0.0f, 0.0f, 0.0f};
            float wsq = 0.0f;
            for (int dy = -1; dy <= 1; ++dy) {
                const float dyg = static_cast<float>(dy) - fy;
                for (int dx = -1; dx <= 1; ++dx) {
                    const float dxg = static_cast<float>(dx) - fx;
                    const float dist2 = dxg * dxg + dyg * dyg;
                    const float wWin = std::max(0.0f, 1.0f - dist2 * 0.28f);
                    const float win = wWin * wWin;
                    if (win <= 0.0f) continue;

                    const uint32_t cx = static_cast<uint32_t>(ix + dx + 10000);
                    const uint32_t cy = static_cast<uint32_t>(iy + dy + 10000);
                    float cAcc[3] = {0.0f, 0.0f, 0.0f};
                    float cWsq = 0.0f;
                    for (int k = 0; k < particlesPerCell; ++k) {
                        uint32_t hx, hy, hz;
                        pcg3d(cx, cy, static_cast<uint32_t>(k) * 97U + 13U, hx, hy, hz);
                        const float jx = static_cast<float>(hx & 0xFFFU) * (1.0f / 4096.0f) - 0.5f;
                        const float jy = static_cast<float>((hx >> 12U) & 0xFFFU) * (1.0f / 4096.0f) - 0.5f;
                        const float nr = static_cast<float>(hy & 0xFFU) * (2.0f / 255.0f) - 1.0f;
                        const float ng = static_cast<float>((hy >> 8U) & 0xFFU) * (2.0f / 255.0f) - 1.0f;
                        const float nb = static_cast<float>((hy >> 16U) & 0xFFU) * (2.0f / 255.0f) - 1.0f;
                        const float rx = dxg + jx;
                        const float ry = dyg + jy;
                        const float wp = std::exp(-(rx * rx + ry * ry) * 2.2f);
                        if (s.isMono) {
                            cAcc[0] += nr * wp;
                            cAcc[1] += nr * wp;
                            cAcc[2] += nr * wp;
                        } else {
                            // Correlated luminance + subtle dye-cloud chroma variance
                            const float lN = 0.72f * nr + 0.14f * (ng + nb);
                            cAcc[0] += (0.85f * lN + 0.15f * nr) * wp;
                            cAcc[1] += (0.85f * lN + 0.15f * ng) * wp;
                            cAcc[2] += (0.85f * lN + 0.15f * nb) * wp;
                        }
                        cWsq += wp * wp;
                    }
                    acc[0] += cAcc[0] * win;
                    acc[1] += cAcc[1] * win;
                    acc[2] += cAcc[2] * win;
                    wsq += cWsq * (win * win);
                }
            }

            const float invStd = 1.0f / std::sqrt(std::max(wsq, 1e-6f));
            for (int c = 0; c < 3; ++c) {
                const float dVal = outDensityCmy[idx + c];
                const float dRange = std::max(s.densityMax[c] + s.grainDMin[c], 0.1f);
                const float np = clampf((dVal + s.grainDMin[c]) / dRange, 0.0f, 1.0f);
                const float p0 = clampf(np / f0, 0.0f, 1.0f);
                const float p1 = clampf((np - s.layerFractions[0]) / f1, 0.0f, 1.0f);
                const float p2 = clampf((np - s.layerFractions[1]) / f2, 0.0f, 1.0f);
                const float u = s.grainUniformity[c];
                const float v0 = p0 * std::max(1.0f - p0 * u, 0.0f);
                const float v1 = p1 * std::max(1.0f - p1 * u, 0.0f);
                const float v2 = p2 * std::max(1.0f - p2 * u, 0.0f);
                const float areaCh = s.grainAreaUm2 * s.grainScale[c] * grainGain;
                const float nPixPerEff = std::max(pixAreaUm2 / std::max(areaCh, 1e-4f), 1.0f);
                const float varComb = (dRange * dRange / nPixPerEff) * (
                    (s.grainSublayerScale[0] / f0) * v0 +
                    (s.grainSublayerScale[1] / f1) * v1 +
                    (s.grainSublayerScale[2] / f2) * v2
                );
                const float stdComb = std::sqrt(std::max(varComb, 0.0f)) * 0.52f;
                outDensityCmy[idx + c] = std::max(dVal + acc[c] * invStd * stdComb, -s.grainDMin[c]);
            }
        }
    }
}

FilmRgb printAndScan(FilmRgb densityCmy, const FilmResolvedState& state) {
    const FilmStockData& s = *state.stock;
    const FilmPaperData& p = *state.paper;
    const FilmPairData& pair = *state.pair;

    float tFilm[81];
    spectralTransmittance(s, densityCmy, tFilm);

    FilmRgb rgbLin;
    if (state.recipe.viewMode == FILM_VIEW_NEGATIVE || s.isPositive) {
        FilmRgb xyz = {0.0f, 0.0f, 0.0f};
        for (int l = 0; l < 81; ++l) {
            const float tl = tFilm[l];
            xyz.r += tl * s.scanFactorFilm[0][l];
            xyz.g += tl * s.scanFactorFilm[1][l];
            xyz.b += tl * s.scanFactorFilm[2][l];
        }
        if (s.isPositive) {
            const float y = xyz.g;
            const float yc = clampf(s.bwCorrMFilm * y + s.bwCorrQFilm, 0.0f, 1.0f);
            const float sc = yc / std::max(y, 1e-10f);
            xyz.r *= sc;
            xyz.g *= sc;
            xyz.b *= sc;
        }
        rgbLin = mul3x3(s.xyzToSrgbFilm, xyz);
    } else {
        // Enlarger spectral exposure -> paper H-D curve -> paper spectral scan
        float rawP[3] = {0.0f, 0.0f, 0.0f};
        for (int l = 0; l < 81; ++l) {
            const float tl = tFilm[l];
            rawP[0] += tl * pair.enlargerFactor[0][l];
            rawP[1] += tl * pair.enlargerFactor[1][l];
            rawP[2] += tl * pair.enlargerFactor[2][l];
        }
        const FilmRgb logRawP = {
            std::log10(std::max(rawP[0], 0.0f) + 1e-10f),
            std::log10(std::max(rawP[1], 0.0f) + 1e-10f),
            std::log10(std::max(rawP[2], 0.0f) + 1e-10f)
        };
        const FilmRgb dPaper = interpCurve3(
            p.densityCurves, state.pack->curveLen(), state.pack->logExpMin(), state.pack->logExpMax(), logRawP
        );
        float tPaper[81];
        spectralTransmittancePaper(p, dPaper, tPaper);

        FilmRgb xyz = {0.0f, 0.0f, 0.0f};
        for (int l = 0; l < 81; ++l) {
            const float tp = tPaper[l];
            xyz.r += tp * p.scanFactorPaper[0][l];
            xyz.g += tp * p.scanFactorPaper[1][l];
            xyz.b += tp * p.scanFactorPaper[2][l];
        }
        const float y = xyz.g;
        const float yc = clampf(pair.bwCorrM * y + pair.bwCorrQ, 0.0f, 1.0f);
        const float sc = yc / std::max(y, 1e-10f);
        xyz.r *= sc;
        xyz.g *= sc;
        xyz.b *= sc;
        rgbLin = mul3x3(p.xyzToSrgbPaper, xyz);
    }

    if (s.isMono) {
        const float yMono = 0.2126f * rgbLin.r + 0.7152f * rgbLin.g + 0.0722f * rgbLin.b;
        rgbLin = {yMono, yMono, yMono};
    }

    const FilmRgb compressed = compressOutputSrgbLinear(rgbLin);
    return {
        linearToSrgb(compressed.r),
        linearToSrgb(compressed.g),
        linearToSrgb(compressed.b)
    };
}

void applyLensCharacterImage(float* srgbRgb, int width, int height, const FilmResolvedState& state) {
    if (!srgbRgb || width <= 0 || height <= 0) return;
    const int lc = state.recipe.lensCharacter;
    if (lc == FILM_LENS_CLEAN) return;

    float vigStrength = 0.0f;
    float caPx = 0.0f;
    float softEdge = 0.0f;
    if (lc == FILM_LENS_SLR) {
        vigStrength = 0.16f;
        caPx = 0.35f;
        softEdge = 0.08f;
    } else if (lc == FILM_LENS_COMPACT) {
        vigStrength = 0.28f;
        caPx = 0.70f;
        softEdge = 0.16f;
    } else if (lc == FILM_LENS_DISPOSABLE) {
        vigStrength = 0.44f;
        caPx = 1.40f;
        softEdge = 0.28f;
    }

    std::vector<float> src(srgbRgb, srgbRgb + static_cast<size_t>(width) * height * 3);
    auto sampleBilinear = [&](float fx, float fy, int ch) -> float {
        const float cx = clampf(fx, 0.0f, static_cast<float>(width - 1));
        const float cy = clampf(fy, 0.0f, static_cast<float>(height - 1));
        const int x0 = std::min(static_cast<int>(cx), std::max(0, width - 2));
        const int y0 = std::min(static_cast<int>(cy), std::max(0, height - 2));
        const int x1 = std::min(x0 + 1, width - 1);
        const int y1 = std::min(y0 + 1, height - 1);
        const float u = cx - static_cast<float>(x0);
        const float v = cy - static_cast<float>(y0);
        const float v00 = src[(static_cast<size_t>(y0) * width + x0) * 3 + ch];
        const float v10 = src[(static_cast<size_t>(y0) * width + x1) * 3 + ch];
        const float v01 = src[(static_cast<size_t>(y1) * width + x0) * 3 + ch];
        const float v11 = src[(static_cast<size_t>(y1) * width + x1) * 3 + ch];
        return (v00 * (1.0f - u) + v10 * u) * (1.0f - v) + (v01 * (1.0f - u) + v11 * u) * v;
    };

    const float halfW = 0.5f * static_cast<float>(width);
    const float halfH = 0.5f * static_cast<float>(height);
    const float normScale = static_cast<float>(std::max(width, height)) / 1000.0f;

    for (int y = 0; y < height; ++y) {
        const float ny = (static_cast<float>(y) - halfH) / std::max(halfH, 1.0f);
        for (int x = 0; x < width; ++x) {
            const float nx = (static_cast<float>(x) - halfW) / std::max(halfW, 1.0f);
            const float r2 = nx * nx + ny * ny;
            const float r = std::sqrt(r2);
            const float shift = caPx * normScale * r2;
            const float rVal = (caPx > 0.0f) ? sampleBilinear(static_cast<float>(x) - nx * shift, static_cast<float>(y) - ny * shift, 0) : src[(static_cast<size_t>(y) * width + x) * 3 + 0];
            const float gVal = src[(static_cast<size_t>(y) * width + x) * 3 + 1];
            const float bVal = (caPx > 0.0f) ? sampleBilinear(static_cast<float>(x) + nx * shift, static_cast<float>(y) + ny * shift, 2) : src[(static_cast<size_t>(y) * width + x) * 3 + 2];

            float outR = rVal, outG = gVal, outB = bVal;
            if (softEdge > 0.0f && r > 0.45f) {
                const float w = clampf((r - 0.45f) / 0.85f, 0.0f, 1.0f) * softEdge;
                const float step = 1.25f * normScale;
                for (int c = 0; c < 3; ++c) {
                    const float avg = 0.25f * (
                        sampleBilinear(x - step, y - step, c) +
                        sampleBilinear(x + step, y - step, c) +
                        sampleBilinear(x - step, y + step, c) +
                        sampleBilinear(x + step, y + step, c)
                    );
                    if (c == 0) outR = outR * (1.0f - w) + avg * w;
                    if (c == 1) outG = outG * (1.0f - w) + avg * w;
                    if (c == 2) outB = outB * (1.0f - w) + avg * w;
                }
            }
            const float vig = std::pow(std::max(1.0f - vigStrength * 0.25f * std::min(r2, 1.8f), 0.30f), 2.0f);
            const size_t idx = (static_cast<size_t>(y) * width + x) * 3;
            srgbRgb[idx + 0] = clampf(outR * vig, 0.0f, 1.0f);
            srgbRgb[idx + 1] = clampf(outG * vig, 0.0f, 1.0f);
            srgbRgb[idx + 2] = clampf(outB * vig, 0.0f, 1.0f);
        }
    }
}

void processFilmImageRec2020(
    const float* linearRec2020,
    float* outSrgb,
    int width,
    int height,
    const FilmResolvedState& state,
    bool applySpatialEffects
) {
    if (!linearRec2020 || !outSrgb || width <= 0 || height <= 0 || !state.pack) return;
    const size_t nPix = static_cast<size_t>(width) * height;
    std::vector<float> rawBuf(nPix * 3);
    for (size_t i = 0; i < nPix; ++i) {
        const FilmRgb in = {linearRec2020[i * 3 + 0], linearRec2020[i * 3 + 1], linearRec2020[i * 3 + 2]};
        const FilmRgb ex = exposeRec2020(in, state);
        rawBuf[i * 3 + 0] = ex.r;
        rawBuf[i * 3 + 1] = ex.g;
        rawBuf[i * 3 + 2] = ex.b;
    }

    if (applySpatialEffects) {
        applyHalationImage(rawBuf.data(), width, height, state);
    }

    for (size_t i = 0; i < nPix * 3; ++i) {
        rawBuf[i] = std::log10(std::max(rawBuf[i], 0.0f) + 1e-10f);
    }

    std::vector<float> densBuf(nPix * 3);
    developFilmAndGrainImage(rawBuf.data(), densBuf.data(), width, height, state, applySpatialEffects);

    for (size_t i = 0; i < nPix; ++i) {
        const FilmRgb d = {densBuf[i * 3 + 0], densBuf[i * 3 + 1], densBuf[i * 3 + 2]};
        const FilmRgb srgb = printAndScan(d, state);
        outSrgb[i * 3 + 0] = srgb.r;
        outSrgb[i * 3 + 1] = srgb.g;
        outSrgb[i * 3 + 2] = srgb.b;
    }

    if (applySpatialEffects) {
        applyLensCharacterImage(outSrgb, width, height, state);
    }
}

bool bakePreviewLut33FLog(const FilmResolvedState& state, float* outLut33x33x33x3) {
    if (!outLut33x33x33x3 || !state.pack || !state.stock) return false;
    constexpr int N = 33;
    const unsigned int nThreads = std::min(6u, std::max(1u, std::thread::hardware_concurrency()));
    auto worker = [&](int bStart, int bEnd) {
        for (int b = bStart; b < bEnd; ++b) {
            const float lb = evalFLogToLinear(static_cast<float>(b) / static_cast<float>(N - 1));
            for (int g = 0; g < N; ++g) {
                const float lg = evalFLogToLinear(static_cast<float>(g) / static_cast<float>(N - 1));
                for (int r = 0; r < N; ++r) {
                    const float lr = evalFLogToLinear(static_cast<float>(r) / static_cast<float>(N - 1));
                    const FilmRgb ex = exposeRec2020({lr, lg, lb}, state);
                    const FilmRgb logRaw = {
                        std::log10(std::max(ex.r, 0.0f) + 1e-10f),
                        std::log10(std::max(ex.g, 0.0f) + 1e-10f),
                        std::log10(std::max(ex.b, 0.0f) + 1e-10f)
                    };
                    const FilmRgb dens = developFilmPoint(logRaw, state);
                    const FilmRgb srgb = printAndScan(dens, state);
                    const size_t idx = (static_cast<size_t>(b) * N * N + static_cast<size_t>(g) * N + r) * 3;
                    outLut33x33x33x3[idx + 0] = srgb.r;
                    outLut33x33x33x3[idx + 1] = srgb.g;
                    outLut33x33x33x3[idx + 2] = srgb.b;
                }
            }
        }
    };
    if (nThreads <= 1) {
        worker(0, N);
        return true;
    }
    std::vector<std::thread> threads;
    threads.reserve(nThreads);
    const int chunk = (N + static_cast<int>(nThreads) - 1) / static_cast<int>(nThreads);
    for (unsigned int t = 0; t < nThreads; ++t) {
        const int b0 = static_cast<int>(t) * chunk;
        const int b1 = std::min(N, b0 + chunk);
        if (b0 < b1) {
            threads.emplace_back(worker, b0, b1);
        }
    }
    for (auto& th : threads) th.join();
    return true;
}

bool bakePrintScanLut33(
    const FilmResolvedState& state,
    float* outLut33x33x33x3,
    float outDMin[3],
    float outDMax[3]
) {
    if (!outLut33x33x33x3 || !outDMin || !outDMax || !state.pack || !state.stock) return false;
    const FilmStockData& s = *state.stock;
    for (int c = 0; c < 3; ++c) {
        outDMin[c] = -s.grainDMin[c] - 0.05f;
        outDMax[c] = s.densityMax[c] + 0.15f;
    }
    constexpr int N = 33;
    const float span[3] = {
        std::max(outDMax[0] - outDMin[0], 0.1f),
        std::max(outDMax[1] - outDMin[1], 0.1f),
        std::max(outDMax[2] - outDMin[2], 0.1f)
    };
    const unsigned int nThreads = std::min(6u, std::max(1u, std::thread::hardware_concurrency()));
    auto worker = [&](int bStart, int bEnd) {
        for (int b = bStart; b < bEnd; ++b) {
            const float db = outDMin[2] + (static_cast<float>(b) / static_cast<float>(N - 1)) * span[2];
            for (int g = 0; g < N; ++g) {
                const float dg = outDMin[1] + (static_cast<float>(g) / static_cast<float>(N - 1)) * span[1];
                for (int r = 0; r < N; ++r) {
                    const float dr = outDMin[0] + (static_cast<float>(r) / static_cast<float>(N - 1)) * span[0];
                    const FilmRgb srgb = printAndScan({dr, dg, db}, state);
                    const size_t idx = (static_cast<size_t>(b) * N * N + static_cast<size_t>(g) * N + r) * 3;
                    outLut33x33x33x3[idx + 0] = srgb.r;
                    outLut33x33x33x3[idx + 1] = srgb.g;
                    outLut33x33x33x3[idx + 2] = srgb.b;
                }
            }
        }
    };
    if (nThreads <= 1) {
        worker(0, N);
        return true;
    }
    std::vector<std::thread> threads;
    threads.reserve(nThreads);
    const int chunk = (N + static_cast<int>(nThreads) - 1) / static_cast<int>(nThreads);
    for (unsigned int t = 0; t < nThreads; ++t) {
        const int b0 = static_cast<int>(t) * chunk;
        const int b1 = std::min(N, b0 + chunk);
        if (b0 < b1) {
            threads.emplace_back(worker, b0, b1);
        }
    }
    for (auto& th : threads) th.join();
    return true;
}

FilmRecipeNative filmRecipeFromFloatArray(const float* params, int count) {
    FilmRecipeNative r;
    if (!params || count < 7) return r;
    r.stockIndex = static_cast<int>(std::lround(params[0]));
    r.paperIndex = static_cast<int>(std::lround(params[1]));
    r.viewMode = static_cast<int>(std::lround(params[2])) == FILM_VIEW_NEGATIVE
        ? FILM_VIEW_NEGATIVE
        : FILM_VIEW_POSITIVE;
    r.grainScale = clampf(params[3], 0.0f, 2.0f);
    r.halationScale = clampf(params[4], 0.0f, 2.0f);
    r.scannerAuto = (params[5] > 0.5f);
    r.lensCharacter = std::clamp(static_cast<int>(std::lround(params[6])), 0, 3);
    if (count >= 8) {
        r.exposureEv = clampf(params[7], -3.0f, 3.0f);
    }
    return r;
}

namespace {
std::mutex gFilmPackMutex;
std::atomic<bool> gFilmPackLoaded{false};
FilmPack gFilmPack;
} // namespace

bool initGlobalFilmPackFromMemory(const uint8_t* data, size_t size) {
    std::lock_guard<std::mutex> lock(gFilmPackMutex);
    if (gFilmPackLoaded.load(std::memory_order_acquire) && gFilmPack.isLoaded()) {
        return true;
    }
    const bool ok = gFilmPack.loadFromMemory(data, size);
    gFilmPackLoaded.store(ok, std::memory_order_release);
    return ok;
}

bool isGlobalFilmPackLoaded() {
    return gFilmPackLoaded.load(std::memory_order_acquire);
}

const FilmPack& globalFilmPack() {
    return gFilmPack;
}

float computeScannerAutoExposureEv(
    const FilmRgb* rec2020Samples,
    int sampleCount,
    const FilmResolvedState& state
) {
    if (!rec2020Samples || sampleCount <= 0 || !state.pack) return 0.0f;
    std::vector<float> luma(sampleCount);
    for (int i = 0; i < sampleCount; ++i) {
        const FilmRgb c = rec2020Samples[i];
        luma[i] = std::max(0.2627f * c.r + 0.6780f * c.g + 0.0593f * c.b, 1e-6f);
    }
    const int mid = sampleCount / 2;
    std::nth_element(luma.begin(), luma.begin() + mid, luma.end());
    const float medY = luma[mid];
    // Restrained exposure-only scanner density nudge (never fights stock color cast)
    const float evDiff = std::log2(0.18f / medY);
    return clampf(evDiff * 0.35f, -0.60f, 0.60f);
}

} // namespace color
} // namespace darkbag
