#pragma once

#include <android/log.h>
#include <jni.h>
#include <string>

#include "EverydayLut.h"

namespace darkbag::color {

// Hold the cache entry through GPU submission and any CPU retry. A null or empty
// path means no LUT; a requested LUT must resolve before we touch output buffers.
struct RenderLut {
    std::string path;
    std::shared_ptr<const LUT3D> table;

    bool resolve(JNIEnv* env, jstring request, int targetLog) {
        path.clear();
        table.reset();
        if (!request) return true;
        const char* chars = env->GetStringUTFChars(request, nullptr);
        if (!chars) return false;
        path = chars;
        env->ReleaseStringUTFChars(request, chars);
        if (path.empty()) return true;
        if (validBuiltinLook(path, targetLog)) table = get_cached_lut(path.c_str());
        if (!table || table->size <= 1 || table->data.empty()) {
            __android_log_print(ANDROID_LOG_ERROR, "DarkbagLUT", "Invalid LUT '%s' for Log %d", path.c_str(), targetLog);
            return false;
        }
        return true;
    }

    const LUT3D& value() const {
        static const LUT3D empty{};
        return table ? *table : empty;
    }
};

} // namespace darkbag::color
