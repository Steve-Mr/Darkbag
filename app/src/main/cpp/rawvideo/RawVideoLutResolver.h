#pragma once

#include <cmath>
#include <cstring>
#include <list>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

#include "../ColorPipe.h"
#include "../color/EverydayLut.h"
#include "../color/FilmEngine.h"
#include "ColorMath.h"

namespace darkbag {
namespace rawvideo {

struct ResolvedVideoLut {
    std::shared_ptr<const LUT3D> table;
    std::string cacheKey;
    int effectiveTargetLog = -1;
    bool effectiveTonePostLut = false;
};

inline std::string makeFilmLutCacheKey(const darkbag::color::FilmRecipeNative& recipe) {
    const int evMilli = static_cast<int>(std::lround(recipe.exposureEv * 1000.0f));
    return "film:" +
        std::to_string(recipe.stockIndex) + ":" +
        std::to_string(recipe.paperIndex) + ":" +
        std::to_string(recipe.viewMode) + ":" +
        std::to_string(evMilli);
}

inline std::shared_ptr<LUT3D> getOrBakeFilmPreviewLut(
    const darkbag::color::FilmRecipeNative& recipe,
    const std::string& key
) {
    if (!darkbag::color::isGlobalFilmPackLoaded()) {
        return nullptr;
    }
    darkbag::color::FilmResolvedState state;
    if (!darkbag::color::resolveFilmState(darkbag::color::globalFilmPack(), recipe, state)) {
        return nullptr;
    }

    static std::mutex cacheMutex;
    static std::unordered_map<std::string, std::shared_ptr<LUT3D>> cacheMap;
    static std::list<std::string> lruOrder;
    constexpr size_t kMaxCachedFilmLuts = 16;

    {
        std::lock_guard<std::mutex> lock(cacheMutex);
        auto it = cacheMap.find(key);
        if (it != cacheMap.end()) {
            lruOrder.remove(key);
            lruOrder.push_front(key);
            return it->second;
        }
    }

    constexpr int kSize = 33;
    std::vector<float> baked(static_cast<size_t>(kSize) * kSize * kSize * 3);
    if (!darkbag::color::bakePreviewLut33FLog(state, baked.data())) {
        return nullptr;
    }
    auto lut = std::make_shared<LUT3D>();
    lut->size = kSize;
    lut->data.resize(static_cast<size_t>(kSize) * kSize * kSize);
    std::memcpy(lut->data.data(), baked.data(), baked.size() * sizeof(float));

    {
        std::lock_guard<std::mutex> lock(cacheMutex);
        if (cacheMap.find(key) == cacheMap.end()) {
            if (cacheMap.size() >= kMaxCachedFilmLuts && !lruOrder.empty()) {
                cacheMap.erase(lruOrder.back());
                lruOrder.pop_back();
            }
            cacheMap[key] = lut;
            lruOrder.push_front(key);
        }
        return cacheMap[key];
    }
}

/**
 * Resolves the effective 3D LUT, target Log curve, and tonePostLut flag for both GPU and CPU
 * .rawvid renderers. Returns false if a requested built-in/user/film LUT cannot be resolved.
 */
inline bool resolveVideoLookLut(
    const RawVideoGradingParams& grading,
    const char* lutPath,
    ResolvedVideoLut& out
) {
    out.table.reset();
    out.cacheKey.clear();
    out.effectiveTargetLog = grading.targetLog;
    out.effectiveTonePostLut = grading.tonePostLut;

    if (grading.colorEngineMode == COLOR_ENGINE_C41_FILM) {
        const darkbag::color::FilmRecipeNative recipe = darkbag::color::filmRecipeFromFloatArray(
            grading.filmParams, grading.hasFilmParams ? 8 : 0
        );
        const std::string key = makeFilmLutCacheKey(recipe);
        auto filmLut = getOrBakeFilmPreviewLut(recipe, key);
        if (!filmLut || filmLut->size <= 1 || filmLut->data.empty()) {
            return false;
        }
        out.table = std::move(filmLut);
        out.cacheKey = key;
        out.effectiveTargetLog = 3; // F-Log2 Rec.2020
        out.effectiveTonePostLut = true;
        return true;
    }

    if (lutPath && lutPath[0] != '\0') {
        if (!darkbag::color::validBuiltinLook(lutPath, grading.targetLog)) {
            return false;
        }
        auto lut = get_cached_lut(lutPath);
        if (!lut || lut->size <= 1 || lut->data.size() != static_cast<size_t>(lut->size) * lut->size * lut->size) {
            return false;
        }
        out.table = std::move(lut);
        out.cacheKey = lutPath;
    }
    return true;
}

} // namespace rawvideo
} // namespace darkbag
