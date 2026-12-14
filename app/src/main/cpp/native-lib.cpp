#include <jni.h>
#include <android/log.h>
#include <vector>
#include <string>
#include <cmath>
#include <algorithm>
#include <fstream>
#include <sstream>
#include <iostream>
#include <memory>
#include <android/bitmap.h>
#include <libraw/libraw.h>
#include "ColorPipe.h"
#include "color/FilmEngine.h"
#include "color/WhiteBalanceEngine.h"
#include "demosaic/RcdDemosaic.h"
#include "gpu/GpuColorPipeEngine.h"

#define TAG "ColorProcessorNative"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct CaptureMetadataFieldIDs {
    jfieldID iso;
    jfieldID exposureTime;
    jfieldID fNumber;
    jfieldID focalLength;
    jfieldID focalLengthIn35mmFilm;
    jfieldID dateTimeOriginal;
    jfieldID dateTimeDigitized;
    jfieldID offsetTime;
    jfieldID offsetTimeOriginal;
    jfieldID offsetTimeDigitized;
    jfieldID make;
    jfieldID model;
    jfieldID uniqueCameraModel;
    jfieldID lensModel;
    jfieldID software;
    jfieldID imageDescription;
} g_metadataFields;

struct BoxedMethodIDs {
    jmethodID intValue;
    jmethodID longValue;
    jmethodID floatValue;
} g_boxedMethods;

jclass g_integerClass = nullptr;
jclass g_longClass = nullptr;
jclass g_floatClass = nullptr;
jclass g_metadataClass = nullptr;

std::string getStringField(JNIEnv* env, jobject obj, jfieldID fieldID, const std::string& defaultValue) {
    jstring jstr = (jstring)env->GetObjectField(obj, fieldID);
    if (!jstr) return defaultValue;
    const char* cstr = env->GetStringUTFChars(jstr, nullptr);
    std::string result = cstr ? cstr : defaultValue;
    if (cstr) env->ReleaseStringUTFChars(jstr, cstr);
    env->DeleteLocalRef(jstr);
    return result;
}

int getIntField(JNIEnv* env, jobject obj, jfieldID fieldID, int defaultValue) {
    jobject boxed = env->GetObjectField(obj, fieldID);
    if (!boxed) return defaultValue;
    int result = env->CallIntMethod(boxed, g_boxedMethods.intValue);
    env->DeleteLocalRef(boxed);
    return result;
}

int64_t getLongField(JNIEnv* env, jobject obj, jfieldID fieldID, int64_t defaultValue) {
    jobject boxed = env->GetObjectField(obj, fieldID);
    if (!boxed) return defaultValue;
    int64_t result = (int64_t)env->CallLongMethod(boxed, g_boxedMethods.longValue);
    env->DeleteLocalRef(boxed);
    return result;
}

float getFloatField(JNIEnv* env, jobject obj, jfieldID fieldID, float defaultValue) {
    jobject boxed = env->GetObjectField(obj, fieldID);
    if (!boxed) return defaultValue;
    float result = env->CallFloatMethod(boxed, g_boxedMethods.floatValue);
    env->DeleteLocalRef(boxed);
    return result;
}

void ensureIDsInitialized(JNIEnv* env) {
    static bool initialized = false;
    if (initialized) return;

    jclass integerClass = env->FindClass("java/lang/Integer");
    g_boxedMethods.intValue = env->GetMethodID(integerClass, "intValue", "()I");

    jclass longClass = env->FindClass("java/lang/Long");
    g_boxedMethods.longValue = env->GetMethodID(longClass, "longValue", "()J");

    jclass floatClass = env->FindClass("java/lang/Float");
    g_boxedMethods.floatValue = env->GetMethodID(floatClass, "floatValue", "()F");

    jclass metadataClazz = env->FindClass("top/maary/darkbag/models/CaptureMetadata");
    g_metadataFields.iso = env->GetFieldID(metadataClazz, "iso", "Ljava/lang/Integer;");
    g_metadataFields.exposureTime = env->GetFieldID(metadataClazz, "exposureTime", "Ljava/lang/Long;");
    g_metadataFields.fNumber = env->GetFieldID(metadataClazz, "fNumber", "Ljava/lang/Float;");
    g_metadataFields.focalLength = env->GetFieldID(metadataClazz, "focalLength", "Ljava/lang/Float;");
    g_metadataFields.focalLengthIn35mmFilm = env->GetFieldID(metadataClazz, "focalLengthIn35mmFilm", "Ljava/lang/Integer;");
    g_metadataFields.dateTimeOriginal = env->GetFieldID(metadataClazz, "dateTimeOriginal", "Ljava/lang/Long;");
    g_metadataFields.dateTimeDigitized = env->GetFieldID(metadataClazz, "dateTimeDigitized", "Ljava/lang/Long;");
    g_metadataFields.offsetTime = env->GetFieldID(metadataClazz, "offsetTime", "Ljava/lang/String;");
    g_metadataFields.offsetTimeOriginal = env->GetFieldID(metadataClazz, "offsetTimeOriginal", "Ljava/lang/String;");
    g_metadataFields.offsetTimeDigitized = env->GetFieldID(metadataClazz, "offsetTimeDigitized", "Ljava/lang/String;");
    g_metadataFields.make = env->GetFieldID(metadataClazz, "make", "Ljava/lang/String;");
    g_metadataFields.model = env->GetFieldID(metadataClazz, "model", "Ljava/lang/String;");
    g_metadataFields.uniqueCameraModel = env->GetFieldID(metadataClazz, "uniqueCameraModel", "Ljava/lang/String;");
    g_metadataFields.lensModel = env->GetFieldID(metadataClazz, "lensModel", "Ljava/lang/String;");
    g_metadataFields.software = env->GetFieldID(metadataClazz, "software", "Ljava/lang/String;");
    g_metadataFields.imageDescription = env->GetFieldID(metadataClazz, "imageDescription", "Ljava/lang/String;");

    initialized = true;
}

ImageMetadata metadataFromJava(JNIEnv* env, jobject metadataObj) {
    ImageMetadata meta;
    if (!metadataObj) return meta;

    ensureIDsInitialized(env);

    meta.iso = getIntField(env, metadataObj, g_metadataFields.iso, 100);
    meta.exposureTime = getLongField(env, metadataObj, g_metadataFields.exposureTime, 10000000L);
    meta.fNumber = getFloatField(env, metadataObj, g_metadataFields.fNumber, 1.8f);
    meta.focalLength = getFloatField(env, metadataObj, g_metadataFields.focalLength, 0.0f);
    meta.focalLengthIn35mmFilm = getIntField(env, metadataObj, g_metadataFields.focalLengthIn35mmFilm, 0);
    meta.captureTimeMillis = getLongField(env, metadataObj, g_metadataFields.dateTimeOriginal, 0);
    meta.digitizedTimeMillis = getLongField(env, metadataObj, g_metadataFields.dateTimeDigitized, meta.captureTimeMillis);
    meta.offsetTime = getStringField(env, metadataObj, g_metadataFields.offsetTime, "");
    meta.offsetTimeOriginal = getStringField(env, metadataObj, g_metadataFields.offsetTimeOriginal, meta.offsetTime);
    meta.offsetTimeDigitized = getStringField(env, metadataObj, g_metadataFields.offsetTimeDigitized, meta.offsetTime);
    meta.make = getStringField(env, metadataObj, g_metadataFields.make, "Unknown");
    meta.model = getStringField(env, metadataObj, g_metadataFields.model, "Unknown");
    meta.uniqueCameraModel = getStringField(env, metadataObj, g_metadataFields.uniqueCameraModel, meta.model);
    meta.lensModel = getStringField(env, metadataObj, g_metadataFields.lensModel, "");
    meta.software = getStringField(env, metadataObj, g_metadataFields.software, "Darkbag");
    meta.imageDescription = getStringField(env, metadataObj, g_metadataFields.imageDescription, "Processed by Darkbag");

    return meta;
}

} // namespace


extern "C" JNIEXPORT jint JNICALL
Java_top_maary_darkbag_processor_ColorProcessor_processRaw(
        JNIEnv* env,
        jobject /* this */,
        jbyteArray dngData,
        jint targetLog,
        jstring lutPath,
        jfloat exposure,
        jfloat contrast,
        jfloat saturation,
        jfloat highlights,
        jfloat shadows,
        jfloat whites,
        jfloat blacks,
        jfloat digitalGain,
        jstring outputJpgPath,
        jstring outputTiffPath,
        jboolean useGpu, // Ignored in new pipeline
        jint orientation,
        jboolean mirror,
        jobject outputBitmap,
        jint downsampleFactor,
        jfloat zoomFactor,
        jobject metadataObj,
        jboolean enableMemoryColor,
        jint colorEngineMode,
        jfloatArray lensShadingMap,
        jint lensShadingRows,
        jint lensShadingCols,
        jfloatArray wbParams,
        jfloatArray filmParams
) {
    LOGD("Native processRaw started using LibRaw (enableMemoryColor=%d, colorEngineMode=%d).", enableMemoryColor, colorEngineMode);

    // Get DNG Bytes
    jsize len = env->GetArrayLength(dngData);
    if (len <= 0) return -1;

    unsigned char* buf = new unsigned char[len];
    env->GetByteArrayRegion(dngData, 0, len, (jbyte*)buf);

    // LibRaw Processing
    LibRaw RawProcessor;

    // Open buffer
    if (RawProcessor.open_buffer(buf, len) != LIBRAW_SUCCESS) {
        LOGE("LibRaw open_buffer failed");
        delete[] buf;
        return -1;
    }

    // Unpack
    if (RawProcessor.unpack() != LIBRAW_SUCCESS) {
        LOGE("LibRaw unpack failed");
        RawProcessor.recycle();
        delete[] buf;
        return -1;
    }

    const bool isDng = (RawProcessor.imgdata.idata.dng_version > 0);
    const bool isBayer = (RawProcessor.imgdata.idata.filters != 0);
    const bool hasRawImage = (RawProcessor.imgdata.rawdata.raw_image != nullptr);

    if (isDng && isBayer && hasRawImage) {
        LOGD("processRaw: Fast-path unified capture pipeline for Bayer DNG.");
        int width = RawProcessor.imgdata.sizes.raw_width;
        int height = RawProcessor.imgdata.sizes.raw_height;
        if (width <= 0 || height <= 0) {
            width = RawProcessor.imgdata.sizes.width;
            height = RawProcessor.imgdata.sizes.height;
        }

        auto normCfaColor = [&](int idx) -> int {
            if (idx >= 0 && idx < 4) {
                char ch = RawProcessor.imgdata.idata.cdesc[idx];
                if (ch == 'R' || ch == 'r') return 0;
                if (ch == 'G' || ch == 'g') return 1;
                if (ch == 'B' || ch == 'b') return 2;
            }
            return (idx == 3) ? 1 : idx;
        };
        int cfaPattern = 0;
        int c00 = normCfaColor(RawProcessor.COLOR(0, 0));
        int c01 = normCfaColor(RawProcessor.COLOR(0, 1));
        int c10 = normCfaColor(RawProcessor.COLOR(1, 0));
        int c11 = normCfaColor(RawProcessor.COLOR(1, 1));
        if (c00 == 0 && c01 == 1 && c10 == 1 && c11 == 2) cfaPattern = 0;      // RGGB
        else if (c00 == 1 && c01 == 0 && c10 == 2 && c11 == 1) cfaPattern = 1; // GRBG
        else if (c00 == 1 && c01 == 2 && c10 == 0 && c11 == 1) cfaPattern = 2; // GBRG
        else if (c00 == 2 && c01 == 1 && c10 == 1 && c11 == 0) cfaPattern = 3; // BGGR
        else if (c00 == 0 && c01 == 1) cfaPattern = 0;
        else if (c00 == 1 && c01 == 0) cfaPattern = 1;
        else if (c00 == 1 && c01 == 2) cfaPattern = 2;
        else if (c00 == 2 && c01 == 1) cfaPattern = 3;

        uint16_t bl_array[4] = {64, 64, 64, 64};
        bool blFound = false;

        // 1. Check if 2x2 repeat dimension black levels exist in dng_cblack[6..9] (store in canonical 2x2 spatial order)
        if (RawProcessor.imgdata.color.dng_levels.dng_cblack[4] == 2 &&
            RawProcessor.imgdata.color.dng_levels.dng_cblack[5] == 2) {
            for (int r = 0; r < 2; ++r) {
                for (int c = 0; c < 2; ++c) {
                    uint32_t val = RawProcessor.imgdata.color.dng_levels.dng_cblack[6 + r * 2 + c];
                    bl_array[r * 2 + c] = static_cast<uint16_t>(val);
                }
            }
            blFound = true;
        } else if (RawProcessor.imgdata.color.cblack[4] == 2 &&
                   RawProcessor.imgdata.color.cblack[5] == 2) {
            for (int r = 0; r < 2; ++r) {
                for (int c = 0; c < 2; ++c) {
                    uint32_t val = RawProcessor.imgdata.color.cblack[6 + r * 2 + c];
                    bl_array[r * 2 + c] = static_cast<uint16_t>(val);
                }
            }
            blFound = true;
        }

        // 2. Check 4-channel dng_cblack or cblack if not found (map LibRaw channel index to 2x2 spatial order)
        if (!blFound) {
            if (RawProcessor.imgdata.color.dng_levels.dng_cblack[0] > 0 ||
                RawProcessor.imgdata.color.dng_levels.dng_cblack[1] > 0 ||
                RawProcessor.imgdata.color.dng_levels.dng_cblack[2] > 0 ||
                RawProcessor.imgdata.color.dng_levels.dng_cblack[3] > 0) {
                for (int r = 0; r < 2; ++r) {
                    for (int c = 0; c < 2; ++c) {
                        int ch = std::clamp(RawProcessor.COLOR(r, c), 0, 3);
                        uint32_t v = RawProcessor.imgdata.color.dng_levels.dng_cblack[ch];
                        bl_array[r * 2 + c] = static_cast<uint16_t>(
                            v > 0 ? v : RawProcessor.imgdata.color.dng_levels.dng_black
                        );
                    }
                }
                blFound = true;
            } else if (RawProcessor.imgdata.color.cblack[0] > 0 ||
                       RawProcessor.imgdata.color.cblack[1] > 0 ||
                       RawProcessor.imgdata.color.cblack[2] > 0 ||
                       RawProcessor.imgdata.color.cblack[3] > 0) {
                for (int r = 0; r < 2; ++r) {
                    for (int c = 0; c < 2; ++c) {
                        int ch = std::clamp(RawProcessor.COLOR(r, c), 0, 3);
                        uint32_t v = RawProcessor.imgdata.color.cblack[ch];
                        bl_array[r * 2 + c] = static_cast<uint16_t>(
                            v > 0 ? v : RawProcessor.imgdata.color.black
                        );
                    }
                }
                blFound = true;
            }
        }

        // 3. Fallback to scalar black
        if (!blFound) {
            uint32_t scalarBlack = 0;
            if (RawProcessor.imgdata.color.dng_levels.dng_black > 0) {
                scalarBlack = RawProcessor.imgdata.color.dng_levels.dng_black;
            } else if (RawProcessor.imgdata.color.black > 0) {
                scalarBlack = RawProcessor.imgdata.color.black;
            }
            if (scalarBlack > 0) {
                for (int i = 0; i < 4; ++i) {
                    bl_array[i] = static_cast<uint16_t>(scalarBlack);
                }
                blFound = true;
            }
        }

        uint16_t wl = static_cast<uint16_t>(
            RawProcessor.imgdata.color.dng_levels.dng_whitelevel[0] > 0
                ? RawProcessor.imgdata.color.dng_levels.dng_whitelevel[0]
                : (RawProcessor.imgdata.color.maximum > 0
                    ? RawProcessor.imgdata.color.maximum
                    : 1023)
        );

        LOGI("processRaw: CFA=%d, BlackLevel=[%u, %u, %u, %u], WhiteLevel=%u",
             cfaPattern, bl_array[0], bl_array[1], bl_array[2], bl_array[3], wl);

        std::vector<float> wbVec(4, 1.0f);
        float canonicalNeutral[3] = {1.0f, 1.0f, 1.0f};
        const float* asn = RawProcessor.imgdata.color.dng_levels.asshotneutral;
        float camMul[4] = {
            static_cast<float>(RawProcessor.imgdata.color.cam_mul[0]),
            static_cast<float>(RawProcessor.imgdata.color.cam_mul[1]),
            static_cast<float>(RawProcessor.imgdata.color.cam_mul[1]),
            static_cast<float>(RawProcessor.imgdata.color.cam_mul[2])
        };
        darkbag::color::resolve_canonical_wb(asn, camMul, wbVec.data(), canonicalNeutral);

        std::vector<float> lensShadingVec;
        const float* lens_shading_ptr = nullptr;
        int lsRows = lensShadingRows;
        int lsCols = lensShadingCols;
        if (lensShadingMap && lensShadingRows > 1 && lensShadingCols > 1) {
            int lsSize = env->GetArrayLength(lensShadingMap);
            int expected = 4 * lensShadingRows * lensShadingCols;
            if (lsSize >= expected) {
                lensShadingVec.resize(expected);
                env->GetFloatArrayRegion(lensShadingMap, 0, expected, lensShadingVec.data());
                lens_shading_ptr = lensShadingVec.data();
            }
        }
        if (!lens_shading_ptr && RawProcessor.imgdata.color.dng_levels.rawopcodes[1].data != nullptr) {
            if (parse_dng_gainmap_opcodes(
                    static_cast<const uint8_t*>(RawProcessor.imgdata.color.dng_levels.rawopcodes[1].data),
                    RawProcessor.imgdata.color.dng_levels.rawopcodes[1].len,
                    lensShadingVec, lsRows, lsCols, cfaPattern)) {
                lens_shading_ptr = lensShadingVec.data();
                LOGI("processRaw: successfully extracted OpcodeList2 GainMap (%dx%d, %zu elements)", lsCols, lsRows, lensShadingVec.size());
            }
        }

        float distCoeffs[5] = {0.0f};
        float distIntrinsic[5] = {0.0f};
        int distMode = 0;
        if (RawProcessor.imgdata.color.dng_levels.rawopcodes[2].data != nullptr &&
            RawProcessor.imgdata.color.dng_levels.rawopcodes[2].len > 0) {
            if (parse_dng_warp_opcodes(
                    static_cast<const uint8_t*>(RawProcessor.imgdata.color.dng_levels.rawopcodes[2].data),
                    RawProcessor.imgdata.color.dng_levels.rawopcodes[2].len,
                    width, height, distCoeffs, distIntrinsic)) {
                distMode = 1;
                LOGI("processRaw: successfully extracted OpcodeList3 WarpRectilinear (k=[%.4f, %.4f, %.4f])",
                     distCoeffs[0], distCoeffs[1], distCoeffs[2]);
            }
        }

        std::vector<float> ccmVec(9, 0.0f);
        float fm1[9] = {0}, fm2[9] = {0}, cm1[9] = {0}, cm2[9] = {0};
        for (int r = 0; r < 3; ++r) {
            for (int c = 0; c < 3; ++c) {
                fm1[r * 3 + c] = RawProcessor.imgdata.color.dng_color[0].forwardmatrix[r][c];
                fm2[r * 3 + c] = RawProcessor.imgdata.color.dng_color[1].forwardmatrix[r][c];
                cm1[r * 3 + c] = RawProcessor.imgdata.color.dng_color[0].colormatrix[r][c];
                cm2[r * 3 + c] = RawProcessor.imgdata.color.dng_color[1].colormatrix[r][c];
            }
        }
        int illum1 = RawProcessor.imgdata.color.dng_color[0].illuminant;
        int illum2 = RawProcessor.imgdata.color.dng_color[1].illuminant;

        darkbag::color::WhiteBalanceParams wbConfig;
        wbConfig.mode = darkbag::color::WhiteBalanceMode::NEUTRAL;
        if (wbParams) {
            jsize pLen = env->GetArrayLength(wbParams);
            if (pLen >= 4) {
                float pBuf[4];
                env->GetFloatArrayRegion(wbParams, 0, 4, pBuf);
                wbConfig.mode = static_cast<darkbag::color::WhiteBalanceMode>(static_cast<int>(pBuf[0]));
                wbConfig.tempOffsetMired = pBuf[1];
                wbConfig.tintOffset = pBuf[2];
                wbConfig.manualTempK = pBuf[3];
            }
        }

        darkbag::color::WhiteBalanceResult wbRes;
        darkbag::color::compute_white_balance(
            fm1, fm2, cm1, cm2,
            illum1 ? illum1 : 21, illum2 ? illum2 : 17,
            canonicalNeutral, wbVec.data(),
            wbConfig, wbRes
        );
        for (int i = 0; i < 9; ++i) {
            ccmVec[i] = wbRes.renderCcm[i];
        }

        std::vector<uint16_t> planarRgb(static_cast<size_t>(width) * height * 3);
        darkbag::demosaic::rcd_demosaic(
            RawProcessor.imgdata.rawdata.raw_image,
            width,
            height,
            cfaPattern,
            bl_array,
            wl,
            wbVec.data(), // Internal temporary WB guidance
            planarRgb.data()
        );

        float effGain = digitalGain;
        if (effGain <= 0.0f) {
            float baselineExp = RawProcessor.imgdata.color.dng_levels.baseline_exposure;
            effGain = (baselineExp != 0.0f) ? std::pow(2.0f, baselineExp) : 1.0f;
        }

        std::string lutPathStr;
        const char* lut_path_cstr = (lutPath) ? env->GetStringUTFChars(lutPath, 0) : nullptr;
        LUT3D lut;
        if (lut_path_cstr) {
            lutPathStr = lut_path_cstr;
            auto cached = get_cached_lut(lut_path_cstr);
            if (cached) lut = *cached;
            env->ReleaseStringUTFChars(lutPath, lut_path_cstr);
        }

        const char* jpg_path_cstr = (outputJpgPath) ? env->GetStringUTFChars(outputJpgPath, 0) : nullptr;
        const char* tiff_path_cstr = (outputTiffPath) ? env->GetStringUTFChars(outputTiffPath, 0) : nullptr;

        AndroidBitmapInfo info;
        int out_w = 0, out_h = 0;
        unsigned char* bitmapPixels = nullptr;
        if (outputBitmap) {
            AndroidBitmap_getInfo(env, outputBitmap, &info);
            out_w = info.width;
            out_h = info.height;
            if (AndroidBitmap_lockPixels(env, outputBitmap, (void**)&bitmapPixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
                bitmapPixels = nullptr;
            }
        }

        ImageMetadata meta;
        if (metadataObj) {
            meta = metadataFromJava(env, metadataObj);
        }

        std::vector<float> filmParamsVec;
        if (filmParams != nullptr) {
            jsize fLen = env->GetArrayLength(filmParams);
            if (fLen > 0) {
                filmParamsVec.resize(fLen);
                env->GetFloatArrayRegion(filmParams, 0, fLen, filmParamsVec.data());
            }
        }
        const float* film_params_ptr = filmParamsVec.empty() ? nullptr : filmParamsVec.data();
        const int film_params_count = static_cast<int>(filmParamsVec.size());

        bool saveOk = false;
        int64_t measuredColorPipe = 0;
        int64_t measuredJpegEncode = 0;

        if (useGpu && !tiff_path_cstr && darkbag::gpu::GpuColorPipeEngine::instance().isAvailable()) {
            if (outputBitmap != nullptr && !jpg_path_cstr && bitmapPixels != nullptr &&
                out_w > 0 && out_h > 0 &&
                info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
                info.stride == static_cast<uint32_t>(out_w) * 4) {
                saveOk = darkbag::gpu::GpuColorPipeEngine::instance().processToBitmap(
                    planarRgb.data(),
                    width, height,
                    1, width, width * height,
                    effGain, targetLog,
                    lutPathStr, &lut,
                    exposure, contrast, saturation,
                    highlights, shadows, whites, blacks,
                    bitmapPixels, out_w, out_h,
                    ccmVec.data(), wbVec.data(),
                    (int)orientation, (bool)mirror, (float)zoomFactor,
                    (int)colorEngineMode, false,
                    lens_shading_ptr, lsRows, lsCols,
                    1.0f, distMode, distMode != 0 ? distCoeffs : nullptr, distMode != 0 ? distIntrinsic : nullptr, 0.0f,
                    film_params_ptr, film_params_count
                );
            } else if (jpg_path_cstr) {
                saveOk = darkbag::gpu::GpuColorPipeEngine::instance().processAndSaveImage(
                    planarRgb.data(),
                    width, height,
                    1, width, width * height,
                    effGain, targetLog,
                    lutPathStr, &lut,
                    exposure, contrast, saturation,
                    highlights, shadows, whites, blacks,
                    jpg_path_cstr, -1,
                    ccmVec.data(), wbVec.data(),
                    (int)orientation, (bool)mirror, (float)zoomFactor,
                    (int)colorEngineMode, false,
                    &measuredColorPipe, &measuredJpegEncode,
                    lens_shading_ptr, lsRows, lsCols,
                    1.0f, distMode, distMode != 0 ? distCoeffs : nullptr, distMode != 0 ? distIntrinsic : nullptr, 0.0f,
                    film_params_ptr, film_params_count
                );
            }
        }

        if (!saveOk) {
            saveOk = process_and_save_image(
                planarRgb.data(), 1, width, width * height,
                lens_shading_ptr, lsRows, lsCols,
                width, height,
                effGain,
                targetLog, lut,
                exposure, contrast, saturation, highlights, shadows, whites, blacks,
                jpg_path_cstr, tiff_path_cstr, metadataObj ? &meta : nullptr,
                1, // sourceColorSpace = 1 (Sensor Linear RGB)
                ccmVec.data(), wbVec.data(), (int)orientation,
                bitmapPixels, out_w, out_h,
                outputBitmap != nullptr, (int)downsampleFactor, (float)zoomFactor, (bool)mirror,
                (bool)enableMemoryColor, (int)colorEngineMode,
                false, -1, nullptr, nullptr,
                distMode, distMode != 0 ? distCoeffs : nullptr, distMode != 0 ? distIntrinsic : nullptr, 0.0f, 1.0f,
                film_params_ptr, film_params_count
            );
        }

        if (bitmapPixels) AndroidBitmap_unlockPixels(env, outputBitmap);
        if (outputJpgPath) env->ReleaseStringUTFChars(outputJpgPath, jpg_path_cstr);
        if (outputTiffPath) env->ReleaseStringUTFChars(outputTiffPath, tiff_path_cstr);

        RawProcessor.recycle();
        delete[] buf;
        return saveOk ? 0 : -1;
    }

    // Configure params (fallback for non-Bayer / non-DNG RAW files)
    RawProcessor.imgdata.params.output_bps = 16;
    RawProcessor.imgdata.params.gamm[0] = 1.0;
    RawProcessor.imgdata.params.gamm[1] = 1.0;
    RawProcessor.imgdata.params.no_auto_bright = 1;
    RawProcessor.imgdata.params.use_camera_wb = 1;
    RawProcessor.imgdata.params.output_color = 4; // ProPhotoRGB
    RawProcessor.imgdata.params.user_flip = 0;    // Disable internal rotation to avoid double-rotation with Kotlin

    // Process
    if (RawProcessor.dcraw_process() != LIBRAW_SUCCESS) {
        LOGE("LibRaw dcraw_process failed");
        RawProcessor.recycle();
        delete[] buf;
        return -1;
    }

    // Get Mem Image
    int ret = 0;
    libraw_processed_image_t* image = RawProcessor.dcraw_make_mem_image(&ret);
    if (!image) {
        LOGE("LibRaw make_mem_image failed: %d", ret);
        RawProcessor.recycle();
        delete[] buf;
        return -1;
    }

    // Check Format
    if (image->type != LIBRAW_IMAGE_BITMAP || image->colors != 3 || image->bits != 16) {
        LOGE("LibRaw output format mismatch: Type=%d, Colors=%d, Bits=%d", image->type, image->colors, image->bits);
        LibRaw::dcraw_clear_mem(image);
        RawProcessor.recycle();
        delete[] buf;
        return -1;
    }

    // Load LUT
    const char* lut_path_cstr = (lutPath) ? env->GetStringUTFChars(lutPath, 0) : nullptr;
    LUT3D lut;
    if (lut_path_cstr) {
        auto cached = get_cached_lut(lut_path_cstr);
        if (cached) lut = *cached;
        env->ReleaseStringUTFChars(lutPath, lut_path_cstr);
    } else if (lutPath) {
        LOGE("GetStringUTFChars failed for lutPath");
        LibRaw::dcraw_clear_mem(image);
        RawProcessor.recycle();
        delete[] buf;
        return -1;
    }

    // Copy LibRaw data to std::vector for shared processing
    std::vector<unsigned short> rawImage(image->width * image->height * 3);
    unsigned short* src = (unsigned short*)image->data;
    std::copy(src, src + (image->width * image->height * 3), rawImage.begin());

    // Paths
    const char* jpg_path_cstr = (outputJpgPath) ? env->GetStringUTFChars(outputJpgPath, 0) : nullptr;
    if (outputJpgPath && !jpg_path_cstr) { LOGE("GetStringUTFChars failed for outputJpgPath"); }
    const char* tiff_path_cstr = (outputTiffPath) ? env->GetStringUTFChars(outputTiffPath, 0) : nullptr;
    if (outputTiffPath && !tiff_path_cstr) { LOGE("GetStringUTFChars failed for outputTiffPath"); }

    AndroidBitmapInfo info;
    int out_w = 0, out_h = 0;
    unsigned char* bitmapPixels = nullptr;
    if (outputBitmap) {
        AndroidBitmap_getInfo(env, outputBitmap, &info);
        out_w = info.width;
        out_h = info.height;
        if (AndroidBitmap_lockPixels(env, outputBitmap, (void**)&bitmapPixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
            bitmapPixels = nullptr;
        }
    }

    ImageMetadata meta;
    if (metadataObj) {
        meta = metadataFromJava(env, metadataObj);
    }

    std::vector<float> lensShadingVec;
    const float* lens_shading_ptr = nullptr;
    if (lensShadingMap && lensShadingRows > 0 && lensShadingCols > 0) {
        int lsSize = env->GetArrayLength(lensShadingMap);
        int expected = 4 * lensShadingRows * lensShadingCols;
        if (lsSize >= expected) {
            lensShadingVec.resize(expected);
            env->GetFloatArrayRegion(lensShadingMap, 0, expected, lensShadingVec.data());
            lens_shading_ptr = lensShadingVec.data();
        }
    }

    // Use Shared Pipeline
    bool saveOk = process_and_save_image(
        rawImage.data(), 3, image->width * 3, 1,
        lens_shading_ptr, lensShadingRows, lensShadingCols,
        image->width,
        image->height,
        digitalGain,
        targetLog,
        lut,
        exposure, contrast, saturation, highlights, shadows, whites, blacks,
        jpg_path_cstr,
        tiff_path_cstr,
        metadataObj ? &meta : nullptr,
        0, // sourceColorSpace = ProPhoto (LibRaw output_color=4)
        nullptr, // ccm is not used for ProPhoto path
        nullptr, // wb is not used for ProPhoto path (LibRaw handles it)
        (int)orientation,
        bitmapPixels, // out_rgb_buffer
        out_w,
        out_h,
        outputBitmap != nullptr, // isPreview
        (int)downsampleFactor, // downsampleFactor
        (float)zoomFactor, // zoomFactor
        (bool)mirror,
        (bool)enableMemoryColor,
        (int)colorEngineMode
    );

    if (bitmapPixels) AndroidBitmap_unlockPixels(env, outputBitmap);

    // Release Strings
    if (outputJpgPath) env->ReleaseStringUTFChars(outputJpgPath, jpg_path_cstr);
    if (outputTiffPath) env->ReleaseStringUTFChars(outputTiffPath, tiff_path_cstr);

    // Cleanup
    LibRaw::dcraw_clear_mem(image);
    RawProcessor.recycle();
    delete[] buf;

    return saveOk ? 0 : -1;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_top_maary_darkbag_processor_ColorProcessor_loadLutData(
        JNIEnv* env,
        jobject /* this */,
        jstring lutPath) {

    const char* path = env->GetStringUTFChars(lutPath, 0);
    LUT3D lut;
    if (path) {
        auto cached = get_cached_lut(path);
        if (cached) lut = *cached;
        env->ReleaseStringUTFChars(lutPath, path);
    }

    if (lut.size == 0) return nullptr;

    std::vector<float> floatData;
    floatData.reserve(lut.data.size() * 3);
    for (const auto& vec : lut.data) {
        floatData.push_back(vec.r);
        floatData.push_back(vec.g);
        floatData.push_back(vec.b);
    }

    jfloatArray result = env->NewFloatArray(floatData.size());
    env->SetFloatArrayRegion(result, 0, floatData.size(), floatData.data());
    return result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_processor_ColorProcessor_saveBitmapToTiff(
        JNIEnv* env,
        jobject /* this */,
        jobject bitmap,
        jstring outputTiffPath,
        jobject metadataObj) {

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) < 0) return false;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return false;

    void* pixels;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) return false;

    const char* path = env->GetStringUTFChars(outputTiffPath, 0);
    bool ok = false;
    if (path) {
        ImageMetadata meta = metadataFromJava(env, metadataObj);
        ok = write_tiff_rgba8(path, info.width, info.height, (unsigned char*)pixels, &meta);
        env->ReleaseStringUTFChars(outputTiffPath, path);
    } else {
        LOGE("GetStringUTFChars failed for outputTiffPath in saveBitmapToTiff");
    }
    AndroidBitmap_unlockPixels(env, bitmap);

    return ok;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_processor_ColorProcessor_nativeInitFilmPack(
        JNIEnv* env,
        jobject /* this */,
        jbyteArray data) {
    if (!data) return JNI_FALSE;
    const jsize len = env->GetArrayLength(data);
    if (len <= 0) return JNI_FALSE;
    std::vector<uint8_t> buf(static_cast<size_t>(len));
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(buf.data()));
    return darkbag::color::initGlobalFilmPackFromMemory(buf.data(), buf.size()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_top_maary_darkbag_processor_ColorProcessor_nativeBakeFilmPreviewLut(
        JNIEnv* env,
        jobject /* this */,
        jfloatArray filmParams) {
    if (!darkbag::color::isGlobalFilmPackLoaded()) return nullptr;
    std::vector<float> paramsVec;
    if (filmParams != nullptr) {
        const jsize fLen = env->GetArrayLength(filmParams);
        if (fLen > 0) {
            paramsVec.resize(static_cast<size_t>(fLen));
            env->GetFloatArrayRegion(filmParams, 0, fLen, paramsVec.data());
        }
    }
    darkbag::color::FilmRecipeNative recipe = darkbag::color::filmRecipeFromFloatArray(
        paramsVec.empty() ? nullptr : paramsVec.data(), static_cast<int>(paramsVec.size())
    );
    darkbag::color::FilmResolvedState state;
    if (!darkbag::color::resolveFilmState(darkbag::color::globalFilmPack(), recipe, state)) {
        return nullptr;
    }
    constexpr int kLutFloatCount = 33 * 33 * 33 * 3;
    std::vector<float> lut(kLutFloatCount);
    if (!darkbag::color::bakePreviewLut33FLog(state, lut.data())) {
        return nullptr;
    }
    jfloatArray out = env->NewFloatArray(kLutFloatCount);
    if (out != nullptr) {
        env->SetFloatArrayRegion(out, 0, kLutFloatCount, lut.data());
    }
    return out;
}
