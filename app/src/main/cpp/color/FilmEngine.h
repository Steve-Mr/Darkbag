#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace darkbag {
namespace color {

struct FilmRgb {
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
};

enum FilmViewMode {
    FILM_VIEW_POSITIVE = 0,
    FILM_VIEW_NEGATIVE = 1
};

enum FilmLensCharacter {
    FILM_LENS_CLEAN = 0,
    FILM_LENS_SLR = 1,
    FILM_LENS_COMPACT = 2,
    FILM_LENS_DISPOSABLE = 3
};

struct FilmRecipeNative {
    int stockIndex = 1;       // 0..7 (default 1 = kodak_portra_400)
    int paperIndex = 0;       // 0..3 (default 0 = kodak_portra_endura)
    int lensCharacter = FILM_LENS_CLEAN;
    int viewMode = FILM_VIEW_POSITIVE;
    float exposureEv = 0.0f;
    float grainScale = 1.0f;
    float halationScale = 1.0f;
    bool scannerAuto = false;
};

struct FilmStockData {
    std::string id;
    bool isPositive = false;
    bool isMono = false;
    bool isCine = false;
    float rec2020ToXyz[9] = {};          // row-major 3x3
    std::vector<float> exposureLut64;    // 64 * 64 * 3
    float channelDensity[3][81] = {};
    float baseDensity[81] = {};
    float densityCurves[3][256] = {};
    float densityCurvesBeforeDir[3][256] = {};
    float dirMatrix[9] = {};             // row-major 3x3 (donor row, receiver col)
    float densityMax[3] = {};
    float dirDiffusionUm = 10.0f;
    float grainAreaUm2 = 0.2f;
    float grainScale[3] = {1.0f, 1.0f, 1.0f};
    float grainSublayerScale[3] = {3.0f, 1.0f, 0.3f};
    float grainDMin[3] = {0.03f, 0.03f, 0.03f};
    float grainUniformity[3] = {0.96f, 0.96f, 0.96f};
    float layerFractions[3] = {0.33f, 0.66f, 1.0f};
    float scatterAmount = 0.0f;
    float scatterCoreUm[3] = {};
    float scatterTailUm[3] = {};
    float scatterTailWeight[3] = {};
    float halationStrength[3] = {};
    float halationSigmaUm[3] = {};
    int halationNBounces = 1;
    float halationBounceDecay = 0.5f;
    float scanFactorFilm[3][81] = {};
    float xyzToSrgbFilm[9] = {};         // row-major 3x3
    float bwCorrMFilm = 1.0f;
    float bwCorrQFilm = 0.0f;
    float posExpCorr = 1.0f;
};

struct FilmPaperData {
    std::string id;
    float channelDensity[3][81] = {};
    float baseDensity[81] = {};
    float densityCurves[3][256] = {};
    float scanFactorPaper[3][81] = {};
    float xyzToSrgbPaper[9] = {};        // row-major 3x3
};

struct FilmPairData {
    float enlargerFactor[3][81] = {};
    float bwCorrM = 1.0f;
    float bwCorrQ = 0.0f;
};

class FilmPack {
public:
    bool loadFromMemory(const uint8_t* data, size_t size);
    bool loadFromFile(const std::string& path);

    bool isLoaded() const { return loaded_; }
    int numStocks() const { return static_cast<int>(stocks_.size()); }
    int numPapers() const { return static_cast<int>(papers_.size()); }
    int curveLen() const { return curveLen_; }
    int expLutRes() const { return expLutRes_; }
    float logExpMin() const { return logExpMin_; }
    float logExpMax() const { return logExpMax_; }

    const FilmStockData& stock(int idx) const;
    const FilmPaperData& paper(int idx) const;
    const FilmPairData& pair(int stockIdx, int paperIdx) const;

private:
    bool loaded_ = false;
    int numBands_ = 81;
    int curveLen_ = 256;
    int expLutRes_ = 64;
    float logExpMin_ = -3.0f;
    float logExpMax_ = 4.0f;
    std::vector<FilmStockData> stocks_;
    std::vector<FilmPaperData> papers_;
    std::vector<FilmPairData> pairs_;
};

struct FilmResolvedState {
    const FilmPack* pack = nullptr;
    const FilmStockData* stock = nullptr;
    const FilmPaperData* paper = nullptr;
    const FilmPairData* pair = nullptr;
    FilmRecipeNative recipe;
    float exposureScale = 1.0f;
    float scannerExposureOffsetEv = 0.0f;
};

bool resolveFilmState(const FilmPack& pack, const FilmRecipeNative& recipe, FilmResolvedState& outState);

/**
 * Stage 1: Linear Rec.2020 -> Film Layer Exposure (Hanatos2025 64x64 spectral upsampling).
 */
FilmRgb exposeRec2020(FilmRgb linearRec2020, const FilmResolvedState& state);

/**
 * Stage 1b: Resolution-independent physical scatter & multi-bounce halation in linear exposure domain.
 * Operates in-place on interleaved RGB float buffer (width * height * 3).
 */
void applyHalationImage(float* rawRgb, int width, int height, const FilmResolvedState& state);

/**
 * Stage 2 (point): Develop log10 exposure -> CMY density (with DIR coupler inhibition).
 */
FilmRgb developFilmPoint(FilmRgb logRaw, const FilmResolvedState& state);

/**
 * Stage 2 (image): Develop log10 exposure buffer with spatial DIR coupler diffusion,
 * 35mm-equivalent emulsion MTF softening, and 3-sublayer physical silver halide grain.
 */
void developFilmAndGrainImage(
    const float* logRawRgb,
    float* outDensityCmy,
    int width,
    int height,
    const FilmResolvedState& state,
    bool applySpatialEffects = true
);

/**
 * Stage 3: Print (enlarger + paper) & spectral scan -> sRGB [0, 1].
 * Handles positive prints, reversal slides, and authentic orange-masked negatives.
 */
FilmRgb printAndScan(FilmRgb densityCmy, const FilmResolvedState& state);

/**
 * Optional lens character (vignette / edge softness / lateral CA) in sRGB [0, 1].
 * No-op when lensCharacter == FILM_LENS_CLEAN.
 */
void applyLensCharacterImage(float* srgbRgb, int width, int height, const FilmResolvedState& state);

/**
 * Full-image convenience pipeline (Linear Rec.2020 -> sRGB [0, 1]).
 */
void processFilmImageRec2020(
    const float* linearRec2020,
    float* outSrgb,
    int width,
    int height,
    const FilmResolvedState& state,
    bool applySpatialEffects = true
);

/**
 * Bake 33x33x33x3 F-Log Rec.2020 -> sRGB 3D LUT for zero-duplication live viewfinder parity.
 */
bool bakePreviewLut33FLog(const FilmResolvedState& state, float* outLut33x33x33x3);

/**
 * Bake 33x33x33x3 CMY film density -> sRGB 3D LUT for GPU enlarger/paper/scanner parity.
 */
bool bakePrintScanLut33(
    const FilmResolvedState& state,
    float* outLut33x33x33x3,
    float outDMin[3],
    float outDMax[3]
);

/**
 * Parse 8-float JNI/pipeline recipe array:
 * [stockIndex, paperIndex, viewMode, grainScale, halationScale, scannerAuto (>0.5), lensCharacter, exposureEv]
 */
FilmRecipeNative filmRecipeFromFloatArray(const float* params, int count);

/**
 * Thread-safe global FilmPack registry populated once from Android AssetManager.
 */
bool initGlobalFilmPackFromMemory(const uint8_t* data, size_t size);
bool isGlobalFilmPackLoaded();
const FilmPack& globalFilmPack();

/**
 * Compute restrained exposure-only scanner auto-offset from linear Rec.2020 samples.
 */
float computeScannerAutoExposureEv(
    const FilmRgb* rec2020Samples,
    int sampleCount,
    const FilmResolvedState& state
);

} // namespace color
} // namespace darkbag
