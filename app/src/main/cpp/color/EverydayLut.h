#pragma once

#include <string_view>

#include "../ColorPipe.h"

namespace darkbag::color {

inline constexpr std::string_view kEverydayV1 = "builtin://everyday-v1";
inline constexpr int kEverydayLog = 3; // F-Log2, Rec.2020
inline constexpr int kEverydaySize = 64;

// The built-in namespace never falls through to a filesystem path or another version.
inline bool isBuiltinLut(std::string_view path) {
    return path.rfind("builtin://", 0) == 0;
}

inline bool validBuiltinLook(std::string_view path, int log) {
    return !isBuiltinLut(path) || (path == kEverydayV1 && log == kEverydayLog);
}

std::shared_ptr<LUT3D> everydayLut();

} // namespace darkbag::color
