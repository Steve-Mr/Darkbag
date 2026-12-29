#include <jni.h>
#include <android/log.h>
#include "../color/RenderLut.h"
#include <android/bitmap.h>
#include <string>
#include <vector>
#include <cmath>
#include <cstring>
#include <algorithm>
#include <unistd.h>

#include <omp.h>
#include <android/native_window_jni.h>
#include "RawVideoContainer.h"
#include "RawVideoRecorder.h"
#include "BayerProcessor.h"
#include "RawVideoGLRenderer.h"
#include "ColorMath.h"
#include "RawVideoLutResolver.h"
#include "../ColorPipe.h"

#define TAG "RawVideoJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

using namespace darkbag::rawvideo;

namespace {
// Packed 18-float layout matching RawVideoHeaderGrading in RawVideoNative.kt:
// [0] gradingFlags, [1] colorEngineMode, [2] filmStock, [3] filmViewMode,
// [4] filmExposureEv, [5] filmGrainScale, [6] filmHalationScale,
// [7] exposure, [8] contrast, [9] saturation,
// [10] highlights, [11] shadows, [12] whites, [13] blacks,
// [14] wbMode, [15] wbTempOffset, [16] wbTintOffset, [17] wbManualTempK
void applyHeaderGradingArray(FileHeader& header, JNIEnv* env, jfloatArray jGrading) {
    if (!jGrading || env->GetArrayLength(jGrading) < 18) return;
    jfloat g[18];
    env->GetFloatArrayRegion(jGrading, 0, 18, g);
    header.gradingFlags = static_cast<uint32_t>(std::max(0, static_cast<int>(std::lround(g[0]))));
    header.colorEngineMode = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[1])), 0, 255));
    header.filmStock = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[2])), 0, 255));
    header.filmViewMode = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[3])), 0, 1));
    header.filmExposureEv = std::clamp(g[4], -3.0f, 3.0f);
    header.filmGrainScaleU8 = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[5] * 100.0f)), 0, 200));
    header.filmHalationScaleU8 = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[6] * 100.0f)), 0, 200));
    header.exposure = g[7];
    header.contrast = g[8];
    header.saturation = g[9];
    header.highlights = g[10];
    header.shadows = g[11];
    header.whites = g[12];
    header.blacks = g[13];
    header.wbMode = static_cast<uint8_t>(std::clamp(static_cast<int>(std::lround(g[14])), 0, 2));
    header.wbTempOffset = g[15];
    header.wbTintOffset = g[16];
    header.wbManualTempK = g[17] > 100.0f ? g[17] : 5500.0f;
}

inline void applyToneAdjustmentsCpu(
    float& r, float& g, float& b,
    float contrast, float saturation,
    float highlights, float shadows, float whites, float blacks
) {
    if (contrast != 0.0f) {
        const float cf = contrast + 1.0f;
        r = std::max(0.0f, (r - 0.5f) * cf + 0.5f);
        g = std::max(0.0f, (g - 0.5f) * cf + 0.5f);
        b = std::max(0.0f, (b - 0.5f) * cf + 0.5f);
    }
    if (saturation != 0.0f) {
        const float sf = saturation + 1.0f;
        const float luma = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        r = std::max(0.0f, luma + (r - luma) * sf);
        g = std::max(0.0f, luma + (g - luma) * sf);
        b = std::max(0.0f, luma + (b - luma) * sf);
    }
    if (highlights != 0.0f || shadows != 0.0f || whites != 0.0f || blacks != 0.0f) {
        auto applyHswb = [&](float v) {
            if (highlights != 0.0f) {
                const float cv = std::clamp(v, 0.0f, 1.0f);
                v += highlights * (cv * cv) * 0.2f;
            }
            if (shadows != 0.0f) {
                const float sv = 1.0f - std::clamp(v, 0.0f, 1.0f);
                v += shadows * (sv * sv) * 0.2f;
            }
            if (whites != 0.0f) {
                const float wW = std::clamp((v - 0.5f) * 2.0f, 0.0f, 1.0f);
                v += whites * wW * 0.2f;
            }
            if (blacks != 0.0f) {
                const float wB = std::clamp((0.5f - v) * 2.0f, 0.0f, 1.0f);
                v += blacks * wB * 0.2f;
            }
            return std::max(0.0f, v);
        };
        r = applyHswb(r);
        g = applyHswb(g);
        b = applyHswb(b);
    }
}
} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeStartRecording(
        JNIEnv* env,
        jobject /* thiz */,
        jstring jOutputPath,
        jint width,
        jint height,
        jint bitDepth,
        jint cfaPattern,
        jfloat fps,
        jint compressionType,
        jint audioSampleRate,
        jint audioChannels,
        jint audioBitDepth,
        jint whiteLevel,
        jfloatArray jBlackLevel,
        jfloatArray jColorMatrix1,
        jfloatArray jColorMatrix2,
        jfloatArray jForwardMatrix1,
        jfloatArray jForwardMatrix2,
        jfloatArray jNeutralPoint,
        jstring jLutName,
        jstring jLogName,
        jint orientation,
        jint calibrationIlluminant1,
        jint calibrationIlluminant2,
        jfloat baselineExposure,
        jstring jMake,
        jstring jModel,
        jint downsampleMode,
        jfloatArray jGradingMetadata
) {
    const char* outputPathStr = env->GetStringUTFChars(jOutputPath, nullptr);
    if (!outputPathStr) return 0;

    FileHeader header{};
    header.width = static_cast<uint32_t>(width);
    header.height = static_cast<uint32_t>(height);
    header.bitDepth = static_cast<uint32_t>(bitDepth);
    header.cfaPattern = static_cast<uint32_t>(cfaPattern);
    header.fps = fps;
    header.compressionType = static_cast<uint32_t>(compressionType);
    header.audioSampleRate = static_cast<uint32_t>(audioSampleRate);
    header.audioChannels = static_cast<uint32_t>(audioChannels);
    header.audioBitDepth = static_cast<uint32_t>(audioBitDepth);
    header.whiteLevel = static_cast<uint32_t>(whiteLevel);
    header.orientation = static_cast<uint32_t>(orientation);
    header.calibrationIlluminant1 = static_cast<uint32_t>(calibrationIlluminant1);
    header.calibrationIlluminant2 = static_cast<uint32_t>(calibrationIlluminant2);
    header.baselineExposure = baselineExposure;

    if (jBlackLevel) {
        jfloat* bl = env->GetFloatArrayElements(jBlackLevel, nullptr);
        for (int i = 0; i < 4 && i < env->GetArrayLength(jBlackLevel); ++i) {
            header.blackLevel[i] = bl[i];
        }
        env->ReleaseFloatArrayElements(jBlackLevel, bl, JNI_ABORT);
    }

    if (jColorMatrix1) {
        jfloat* cm1 = env->GetFloatArrayElements(jColorMatrix1, nullptr);
        for (int i = 0; i < 9 && i < env->GetArrayLength(jColorMatrix1); ++i) {
            header.colorMatrix1[i] = cm1[i];
        }
        env->ReleaseFloatArrayElements(jColorMatrix1, cm1, JNI_ABORT);
    }

    if (jColorMatrix2) {
        jfloat* cm2 = env->GetFloatArrayElements(jColorMatrix2, nullptr);
        for (int i = 0; i < 9 && i < env->GetArrayLength(jColorMatrix2); ++i) {
            header.colorMatrix2[i] = cm2[i];
        }
        env->ReleaseFloatArrayElements(jColorMatrix2, cm2, JNI_ABORT);
    }

    if (jForwardMatrix1) {
        jfloat* fm1 = env->GetFloatArrayElements(jForwardMatrix1, nullptr);
        for (int i = 0; i < 9 && i < env->GetArrayLength(jForwardMatrix1); ++i) {
            header.forwardMatrix1[i] = fm1[i];
        }
        env->ReleaseFloatArrayElements(jForwardMatrix1, fm1, JNI_ABORT);
    }

    if (jForwardMatrix2) {
        jfloat* fm2 = env->GetFloatArrayElements(jForwardMatrix2, nullptr);
        for (int i = 0; i < 9 && i < env->GetArrayLength(jForwardMatrix2); ++i) {
            header.forwardMatrix2[i] = fm2[i];
        }
        env->ReleaseFloatArrayElements(jForwardMatrix2, fm2, JNI_ABORT);
    }

    if (jNeutralPoint) {
        jfloat* np = env->GetFloatArrayElements(jNeutralPoint, nullptr);
        for (int i = 0; i < 3 && i < env->GetArrayLength(jNeutralPoint); ++i) {
            header.neutralColorPoint[i] = np[i];
        }
        env->ReleaseFloatArrayElements(jNeutralPoint, np, JNI_ABORT);
    }

    if (jLutName) {
        const char* lutStr = env->GetStringUTFChars(jLutName, nullptr);
        if (lutStr) {
            strncpy(header.activeLutName, lutStr, sizeof(header.activeLutName) - 1);
            env->ReleaseStringUTFChars(jLutName, lutStr);
        }
    }

    if (jLogName) {
        const char* logStr = env->GetStringUTFChars(jLogName, nullptr);
        if (logStr) {
            strncpy(header.activeLogName, logStr, sizeof(header.activeLogName) - 1);
            env->ReleaseStringUTFChars(jLogName, logStr);
        }
    }

    if (jMake) {
        const char* makeStr = env->GetStringUTFChars(jMake, nullptr);
        if (makeStr) {
            strncpy(header.make, makeStr, sizeof(header.make) - 1);
            env->ReleaseStringUTFChars(jMake, makeStr);
        }
    }

    if (jModel) {
        const char* modelStr = env->GetStringUTFChars(jModel, nullptr);
        if (modelStr) {
            strncpy(header.model, modelStr, sizeof(header.model) - 1);
            env->ReleaseStringUTFChars(jModel, modelStr);
        }
    }

    if (jGradingMetadata) {
        applyHeaderGradingArray(header, env, jGradingMetadata);
    }

    auto* recorder = new RawVideoRecorder();
    auto mode = static_cast<DownsampleMode>(downsampleMode);
    if (!recorder->startRecording(outputPathStr, header, mode)) {
        delete recorder;
        env->ReleaseStringUTFChars(jOutputPath, outputPathStr);
        return 0;
    }

    env->ReleaseStringUTFChars(jOutputPath, outputPathStr);
    return reinterpret_cast<jlong>(recorder);
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativePushVideoFrame(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jobject jBayerBuffer,
        jint dataSize,
        jint width,
        jint height,
        jint rowStride,
        jlong timestampNs,
        jlong exposureTimeNs,
        jint iso,
        jfloatArray jNeutralColorPoint,
        jfloat fNumber,
        jfloat focalLength
) {
    auto* recorder = reinterpret_cast<RawVideoRecorder*>(handle);
    if (!recorder) return JNI_FALSE;

    auto* bufferPtr = static_cast<uint8_t*>(env->GetDirectBufferAddress(jBayerBuffer));
    if (!bufferPtr) return JNI_FALSE;

    float neutralPoint[3] = {1.0f, 1.0f, 1.0f};
    if (jNeutralColorPoint) {
        jfloat* np = env->GetFloatArrayElements(jNeutralColorPoint, nullptr);
        for (int i = 0; i < 3 && i < env->GetArrayLength(jNeutralColorPoint); ++i) {
            neutralPoint[i] = np[i];
        }
        env->ReleaseFloatArrayElements(jNeutralColorPoint, np, JNI_ABORT);
    }

    bool success = recorder->pushVideoFrame(
            bufferPtr,
            static_cast<size_t>(dataSize),
            static_cast<uint32_t>(width),
            static_cast<uint32_t>(height),
            static_cast<uint32_t>(rowStride),
            static_cast<uint64_t>(timestampNs),
            static_cast<uint64_t>(exposureTimeNs),
            static_cast<uint32_t>(iso),
            neutralPoint,
            fNumber,
            focalLength
    );

    return success ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativePushAudioPacket(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jobject jPcmBuffer,
        jint dataSize,
        jlong timestampNs,
        jint sampleCount
) {
    auto* recorder = reinterpret_cast<RawVideoRecorder*>(handle);
    if (!recorder) return JNI_FALSE;

    auto* bufferPtr = static_cast<uint8_t*>(env->GetDirectBufferAddress(jPcmBuffer));
    if (!bufferPtr) return JNI_FALSE;

    bool success = recorder->pushAudioPacket(
            bufferPtr,
            static_cast<size_t>(dataSize),
            static_cast<uint64_t>(timestampNs),
            static_cast<uint32_t>(sampleCount)
    );

    return success ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeSetRecordingLsc(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jfloatArray jLscMap,
        jint rows,
        jint cols
) {
    auto* recorder = reinterpret_cast<RawVideoRecorder*>(handle);
    if (!recorder || !jLscMap || rows < 2 || cols < 2) return;
    const jsize expected = rows * cols * 4;
    if (env->GetArrayLength(jLscMap) < expected) return;
    std::vector<float> buf(expected);
    env->GetFloatArrayRegion(jLscMap, 0, expected, buf.data());
    recorder->setLensShadingMap(buf.data(), static_cast<uint32_t>(rows), static_cast<uint32_t>(cols));
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeStopRecording(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle
) {
    auto* recorder = reinterpret_cast<RawVideoRecorder*>(handle);
    if (!recorder) return JNI_FALSE;

    bool success = recorder->stopRecording();
    delete recorder;
    return success ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeOpenReader(
        JNIEnv* env,
        jobject /* thiz */,
        jstring jFilePath
) {
    const char* filePathStr = env->GetStringUTFChars(jFilePath, nullptr);
    if (!filePathStr) return 0;

    auto* reader = new RawVideoReader();
    if (!reader->open(filePathStr)) {
        delete reader;
        env->ReleaseStringUTFChars(jFilePath, filePathStr);
        return 0;
    }

    env->ReleaseStringUTFChars(jFilePath, filePathStr);
    return reinterpret_cast<jlong>(reader);
}

JNIEXPORT jlong JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeOpenReaderFd(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jint fd
) {
    auto* reader = new RawVideoReader();
    if (!reader->openFd(fd)) {
        delete reader;
        return 0;
    }
    return reinterpret_cast<jlong>(reader);
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeGetHeader(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jintArray jIntParams,    // [width, height, bitDepth, cfaPattern, compressionType, audioSampleRate, audioChannels, whiteLevel, frameCount, orientation, calibrationIlluminant1, calibrationIlluminant2]
        jfloatArray jFloatParams, // [fps, blackLevel(4), neutralPoint(3), baselineExposure, colorMatrix1(9), colorMatrix2(9), forwardMatrix1(9), forwardMatrix2(9)]
        jobjectArray jStringParams // [activeLutName, activeLogName, make, model]
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (!reader) return JNI_FALSE;

    FileHeader header{};
    if (!reader->readHeader(header)) return JNI_FALSE;

    if (jIntParams && env->GetArrayLength(jIntParams) >= 12) {
        const int intLen = env->GetArrayLength(jIntParams);
        std::vector<jint> intData(intLen, 0);
        intData[0] = static_cast<jint>(header.width);
        intData[1] = static_cast<jint>(header.height);
        intData[2] = static_cast<jint>(header.bitDepth);
        intData[3] = static_cast<jint>(header.cfaPattern);
        intData[4] = static_cast<jint>(header.compressionType);
        intData[5] = static_cast<jint>(header.audioSampleRate);
        intData[6] = static_cast<jint>(header.audioChannels);
        intData[7] = static_cast<jint>(header.whiteLevel);
        intData[8] = static_cast<jint>(header.frameCount);
        intData[9] = static_cast<jint>(header.orientation);
        intData[10] = static_cast<jint>(header.calibrationIlluminant1);
        intData[11] = static_cast<jint>(header.calibrationIlluminant2);
        if (intLen >= 14) {
            intData[12] = static_cast<jint>(reader->getLscRows());
            intData[13] = static_cast<jint>(reader->getLscCols());
        }
        if (intLen >= 19) {
            intData[14] = static_cast<jint>(header.gradingFlags);
            intData[15] = static_cast<jint>(header.colorEngineMode);
            intData[16] = static_cast<jint>(header.filmStock);
            intData[17] = static_cast<jint>(header.filmViewMode);
            intData[18] = static_cast<jint>(header.wbMode);
        }
        env->SetIntArrayRegion(jIntParams, 0, intLen, intData.data());
    }

    if (jFloatParams && env->GetArrayLength(jFloatParams) >= 45) {
        int len = env->GetArrayLength(jFloatParams);
        std::vector<jfloat> floatData(len, 0.0f);
        floatData[0] = header.fps;
        for (int i = 0; i < 4; ++i) floatData[1 + i] = header.blackLevel[i];
        for (int i = 0; i < 3; ++i) floatData[5 + i] = header.neutralColorPoint[i];
        floatData[8] = header.baselineExposure;
        for (int i = 0; i < 9; ++i) floatData[9 + i] = header.colorMatrix1[i];
        for (int i = 0; i < 9; ++i) floatData[18 + i] = header.colorMatrix2[i];
        for (int i = 0; i < 9; ++i) floatData[27 + i] = header.forwardMatrix1[i];
        for (int i = 0; i < 9; ++i) floatData[36 + i] = header.forwardMatrix2[i];
        if (len >= 48) {
            floatData[45] = header.exposure;
            floatData[46] = header.contrast;
            floatData[47] = header.saturation;
        }
        if (len >= 58) {
            floatData[48] = header.filmExposureEv;
            floatData[49] = static_cast<float>(header.filmGrainScaleU8) / 100.0f;
            floatData[50] = static_cast<float>(header.filmHalationScaleU8) / 100.0f;
            floatData[51] = header.highlights;
            floatData[52] = header.shadows;
            floatData[53] = header.whites;
            floatData[54] = header.blacks;
            floatData[55] = header.wbTempOffset;
            floatData[56] = header.wbTintOffset;
            floatData[57] = header.wbManualTempK > 100.0f ? header.wbManualTempK : 5500.0f;
        }
        env->SetFloatArrayRegion(jFloatParams, 0, len, floatData.data());
    }

    if (jStringParams && env->GetArrayLength(jStringParams) >= 4) {
        jstring lutStr = env->NewStringUTF(header.activeLutName);
        jstring logStr = env->NewStringUTF(header.activeLogName);
        jstring makeStr = env->NewStringUTF(header.make);
        jstring modelStr = env->NewStringUTF(header.model);
        env->SetObjectArrayElement(jStringParams, 0, lutStr);
        env->SetObjectArrayElement(jStringParams, 1, logStr);
        env->SetObjectArrayElement(jStringParams, 2, makeStr);
        env->SetObjectArrayElement(jStringParams, 3, modelStr);
    }

    return JNI_TRUE;
}

JNIEXPORT jfloatArray JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeGetLensShadingMap(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (!reader) return nullptr;
    const auto& lsc = reader->getLensShadingMap();
    if (lsc.empty()) return nullptr;
    jfloatArray out = env->NewFloatArray(static_cast<jsize>(lsc.size()));
    if (!out) return nullptr;
    env->SetFloatArrayRegion(out, 0, static_cast<jsize>(lsc.size()), lsc.data());
    return out;
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeUpdateHeaderMetadata(
        JNIEnv* env,
        jobject /* thiz */,
        jint fd,
        jstring activeLog,
        jstring activeLut,
        jfloat exposure,
        jfloat contrast,
        jfloat saturation,
        jfloatArray jGradingMetadata
) {
    if (fd < 0) return JNI_FALSE;

    FileHeader header{};
    off_t seekRes = lseek(fd, 0, SEEK_SET);
    if (seekRes < 0) {
        LOGE("nativeUpdateHeaderMetadata: failed to seek to start of fd %d", fd);
        return JNI_FALSE;
    }

    ssize_t readBytes = read(fd, &header, sizeof(FileHeader));
    if (readBytes != sizeof(FileHeader) || header.magic != RAWVID_MAGIC) {
        LOGE("nativeUpdateHeaderMetadata: failed to read valid FileHeader from fd %d", fd);
        return JNI_FALSE;
    }

    if (activeLog) {
        const char* logStr = env->GetStringUTFChars(activeLog, nullptr);
        if (logStr) {
            memset(header.activeLogName, 0, sizeof(header.activeLogName));
            strncpy(header.activeLogName, logStr, sizeof(header.activeLogName) - 1);
            env->ReleaseStringUTFChars(activeLog, logStr);
        }
    }

    if (activeLut) {
        const char* lutStr = env->GetStringUTFChars(activeLut, nullptr);
        if (lutStr) {
            memset(header.activeLutName, 0, sizeof(header.activeLutName));
            strncpy(header.activeLutName, lutStr, sizeof(header.activeLutName) - 1);
            env->ReleaseStringUTFChars(activeLut, lutStr);
        }
    }

    header.exposure = exposure;
    header.contrast = contrast;
    header.saturation = saturation;
    if (jGradingMetadata) {
        applyHeaderGradingArray(header, env, jGradingMetadata);
    }

    seekRes = lseek(fd, 0, SEEK_SET);
    if (seekRes < 0) {
        LOGE("nativeUpdateHeaderMetadata: failed to seek before write on fd %d", fd);
        return JNI_FALSE;
    }

    ssize_t written = write(fd, &header, sizeof(FileHeader));
    if (written != sizeof(FileHeader)) {
        LOGE("nativeUpdateHeaderMetadata: failed to write updated FileHeader to fd %d", fd);
        return JNI_FALSE;
    }

    fsync(fd);
    LOGI("nativeUpdateHeaderMetadata: successfully updated fd %d header (log=%s, lut=%s, exp=%.2f)", fd, header.activeLogName, header.activeLutName, exposure);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeGetFrameCount(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (!reader) return 0;
    return static_cast<jint>(reader->getFrameIndex().size());
}

JNIEXPORT jint JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeReadFrame(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jint frameIndex,
        jlongArray jMetadata, // [timestampNs, exposureTimeNs, iso, fNumberBits, focalLengthBits]
        jobject jOutBuffer
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (!reader) return -1;

    auto* outBufferPtr = static_cast<uint8_t*>(env->GetDirectBufferAddress(jOutBuffer));
    if (!outBufferPtr) return -1;
    jlong bufferCapacity = env->GetDirectBufferCapacity(jOutBuffer);

    VideoFrameHeader vh{};
    std::vector<uint8_t> payload;
    if (!reader->readVideoFrame(static_cast<uint32_t>(frameIndex), vh, payload)) {
        return -1;
    }

    if (jMetadata) {
        const jsize metaLen = env->GetArrayLength(jMetadata);
        if (metaLen >= 8) {
            uint32_t fnBits = 0, flBits = 0;
            uint32_t np0Bits = 0, np1Bits = 0, np2Bits = 0;
            float fn = vh.fNumber;
            float fl = vh.focalLength;
            std::memcpy(&fnBits, &fn, sizeof(float));
            std::memcpy(&flBits, &fl, sizeof(float));
            std::memcpy(&np0Bits, &vh.neutralColorPoint[0], sizeof(float));
            std::memcpy(&np1Bits, &vh.neutralColorPoint[1], sizeof(float));
            std::memcpy(&np2Bits, &vh.neutralColorPoint[2], sizeof(float));
            jlong meta[8] = {
                    static_cast<jlong>(vh.timestampNs),
                    static_cast<jlong>(vh.exposureTimeNs),
                    static_cast<jlong>(vh.iso),
                    static_cast<jlong>(fnBits),
                    static_cast<jlong>(flBits),
                    static_cast<jlong>(np0Bits),
                    static_cast<jlong>(np1Bits),
                    static_cast<jlong>(np2Bits)
            };
            env->SetLongArrayRegion(jMetadata, 0, 8, meta);
        } else if (metaLen >= 5) {
            uint32_t fnBits = 0, flBits = 0;
            float fn = vh.fNumber;
            float fl = vh.focalLength;
            std::memcpy(&fnBits, &fn, sizeof(float));
            std::memcpy(&flBits, &fl, sizeof(float));
            jlong meta[5] = {
                    static_cast<jlong>(vh.timestampNs),
                    static_cast<jlong>(vh.exposureTimeNs),
                    static_cast<jlong>(vh.iso),
                    static_cast<jlong>(fnBits),
                    static_cast<jlong>(flBits)
            };
            env->SetLongArrayRegion(jMetadata, 0, 5, meta);
        } else if (metaLen >= 3) {
            jlong meta[3] = {
                    static_cast<jlong>(vh.timestampNs),
                    static_cast<jlong>(vh.exposureTimeNs),
                    static_cast<jlong>(vh.iso)
            };
            env->SetLongArrayRegion(jMetadata, 0, 3, meta);
        }
    }

    const auto& header = reader->getHeader();
    if (header.compressionType == static_cast<uint32_t>(CompressionType::NEON_DPCM_LZ4)) {
        if (vh.uncompressedSize > static_cast<uint32_t>(bufferCapacity)) {
            LOGE("Buffer capacity (%lld) too small for uncompressed frame (%u)", (long long)bufferCapacity, vh.uncompressedSize);
            return -1;
        }

        size_t decompressed = RawVideoRecorder::decompressFrame(
                payload.data(), payload.size(), outBufferPtr, static_cast<size_t>(bufferCapacity), true);
        return static_cast<jint>(decompressed);
    } else {
        if (payload.size() > static_cast<size_t>(bufferCapacity)) {
            return -1;
        }
        std::memcpy(outBufferPtr, payload.data(), payload.size());
        return static_cast<jint>(payload.size());
    }
}

JNIEXPORT jint JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeReadAudioPacket(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jint packetIndex,
        jobject jOutByteBuffer
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (!reader || packetIndex < 0) return -1;

    void* outBufferPtr = env->GetDirectBufferAddress(jOutByteBuffer);
    jlong bufferCapacity = env->GetDirectBufferCapacity(jOutByteBuffer);
    if (!outBufferPtr || bufferCapacity <= 0) return -1;

    AudioPacketHeader ah{};
    std::vector<uint8_t> pcm;
    if (!reader->readAudioPacket(static_cast<uint32_t>(packetIndex), ah, pcm)) {
        return -1;
    }

    if (pcm.size() > static_cast<size_t>(bufferCapacity)) {
        return -1;
    }

    std::memcpy(outBufferPtr, pcm.data(), pcm.size());
    return static_cast<jint>(pcm.size());
}

JNIEXPORT void JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeCloseReader(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle
) {
    auto* reader = reinterpret_cast<RawVideoReader*>(handle);
    if (reader) {
        reader->close();
        delete reader;
    }
}

// Fast Demosaicing of 16-bit RAW_SENSOR / Linear Bayer to RGBA_8888 Android Bitmap with White Balance, Tone Curves, and 3D LUT
JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeDebayerFrameToBitmapImpl(
        JNIEnv* env,
        jobject /* thiz */,
        jobject jBayerBuffer,
        jint width,
        jint height,
        jint orientation,
        jint cfaPattern,
        jint whiteLevel,
        jfloat blackLevel,
        jfloatArray jBlackLevels,
        jfloatArray jNeutralPoint,
        jfloatArray jForwardMatrix1,
        jfloatArray jForwardMatrix2,
        jfloatArray jColorMatrix1,
        jfloatArray jColorMatrix2,
        jint calibIllum1,
        jint calibIllum2,
        jfloatArray jLscMap,
        jint lscRows,
        jint lscCols,
        jint targetLog,
        jstring jLutPath,
        jfloat exposure,
        jfloat contrast,
        jfloat saturation,
        jobject jOutBitmap,
        jfloatArray jGradingParams,
        jfloatArray jFilmParams
) {
    auto* rawBytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(jBayerBuffer));
    if (!rawBytes || !jOutBitmap || width <= 0 || height <= 0) return JNI_FALSE;

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, jOutBitmap, &info) < 0) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;

    std::vector<float> gradingVec;
    if (jGradingParams && env->GetArrayLength(jGradingParams) > 0) {
        const jsize gLen = env->GetArrayLength(jGradingParams);
        gradingVec.resize(static_cast<size_t>(gLen));
        env->GetFloatArrayRegion(jGradingParams, 0, gLen, gradingVec.data());
    }
    std::vector<float> filmVec;
    if (jFilmParams && env->GetArrayLength(jFilmParams) > 0) {
        const jsize fLen = env->GetArrayLength(jFilmParams);
        filmVec.resize(static_cast<size_t>(fLen));
        env->GetFloatArrayRegion(jFilmParams, 0, fLen, filmVec.data());
    }
    const RawVideoGradingParams grading = parseGradingParams(
        targetLog,
        gradingVec.empty() ? nullptr : gradingVec.data(), static_cast<int>(gradingVec.size()),
        filmVec.empty() ? nullptr : filmVec.data(), static_cast<int>(filmVec.size()),
        exposure, contrast, saturation
    );

    const char* lutPathC = nullptr;
    if (jLutPath) {
        lutPathC = env->GetStringUTFChars(jLutPath, nullptr);
        if (!lutPathC) return JNI_FALSE;
    }
    ResolvedVideoLut resolvedLut;
    const bool lutOk = resolveVideoLookLut(grading, lutPathC, resolvedLut);
    if (lutPathC) {
        env->ReleaseStringUTFChars(jLutPath, lutPathC);
    }
    if (!lutOk) {
        LOGE("Invalid video look/LUT for CPU render (engine=%d, log=%d)", grading.colorEngineMode, targetLog);
        return JNI_FALSE;
    }
    const auto& lut = resolvedLut.table;
    const int effectiveTargetLog = resolvedLut.effectiveTargetLog;
    const bool effectiveTonePostLut = resolvedLut.effectiveTonePostLut;

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, jOutBitmap, &pixels) < 0) return JNI_FALSE;

    auto* outPixels = static_cast<uint32_t*>(pixels);
    const int outWidth = static_cast<int>(info.width);
    const int outHeight = static_cast<int>(info.height);

    // 1. Calculate White Balance Gains and Adaptive Color Matrix via WhiteBalanceEngine
    jfloat npVals[3] = {0.5f, 1.0f, 0.7f};
    bool hasNp = false;
    if (jNeutralPoint) {
        jsize npLen = env->GetArrayLength(jNeutralPoint);
        if (npLen >= 3) {
            env->GetFloatArrayRegion(jNeutralPoint, 0, 3, npVals);
            hasNp = true;
        }
    }

    jfloat fm1Vals[9];
    bool hasFm1 = false;
    if (jForwardMatrix1 && env->GetArrayLength(jForwardMatrix1) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix1, 0, 9, fm1Vals);
        hasFm1 = true;
    }

    jfloat fm2Vals[9];
    bool hasFm2 = false;
    if (jForwardMatrix2 && env->GetArrayLength(jForwardMatrix2) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix2, 0, 9, fm2Vals);
        hasFm2 = true;
    }

    jfloat cm1Vals[9];
    bool hasCm1 = false;
    if (jColorMatrix1 && env->GetArrayLength(jColorMatrix1) >= 9) {
        env->GetFloatArrayRegion(jColorMatrix1, 0, 9, cm1Vals);
        hasCm1 = true;
    }

    jfloat cm2Vals[9];
    bool hasCm2 = false;
    if (jColorMatrix2 && env->GetArrayLength(jColorMatrix2) >= 9) {
        env->GetFloatArrayRegion(jColorMatrix2, 0, 9, cm2Vals);
        hasCm2 = true;
    }

    float bl[4] = {blackLevel, blackLevel, blackLevel, blackLevel};
    if (jBlackLevels && env->GetArrayLength(jBlackLevels) >= 4) {
        env->GetFloatArrayRegion(jBlackLevels, 0, 4, bl);
    }

    std::vector<float> lscVals;
    bool hasLsc = false;
    if (jLscMap && lscRows >= 2 && lscCols >= 2) {
        const jsize expected = lscRows * lscCols * 4;
        if (env->GetArrayLength(jLscMap) >= expected) {
            lscVals.resize(expected);
            env->GetFloatArrayRegion(jLscMap, 0, expected, lscVals.data());
            hasLsc = true;
        }
    }

    float wbGains[3] = {2.0f, 1.0f, 1.6f};
    float colorMat[9];
    computeAdaptiveColorMatrixWithWb(
        hasNp ? npVals : nullptr,
        hasFm1 ? fm1Vals : nullptr,
        hasFm2 ? fm2Vals : nullptr,
        calibIllum1,
        calibIllum2,
        grading,
        wbGains,
        colorMat,
        nullptr,
        hasCm1 ? cm1Vals : nullptr,
        hasCm2 ? cm2Vals : nullptr
    );
    const float wbR = wbGains[0];
    const float wbG = wbGains[1];
    const float wbB = wbGains[2];

    float gamutMat[9];
    getWideGamutMatrixForLog(effectiveTargetLog, gamutMat);

    float exposureMult = std::pow(2.0f, grading.exposure);
    float denom0 = std::max(1.0f, static_cast<float>(whiteLevel) - bl[0]);
    float denom1 = std::max(1.0f, static_cast<float>(whiteLevel) - bl[1]);
    float denom2 = std::max(1.0f, static_cast<float>(whiteLevel) - bl[2]);
    float denom3 = std::max(1.0f, static_cast<float>(whiteLevel) - bl[3]);

    const size_t rowStride = static_cast<size_t>(width) * 2; // 16-bit RAW_SENSOR (2 bytes per pixel)
    const bool swapDims = (orientation == 90 || orientation == 270);
    const size_t lscGridSize = hasLsc ? static_cast<size_t>(lscRows) * lscCols : 0;

    // Fast 2x2 Bayer downsampled debayering directly to target bitmap size with orientation mapping
    #pragma omp parallel for schedule(dynamic, 16)
    for (int y = 0; y < outHeight; ++y) {
        for (int x = 0; x < outWidth; ++x) {
            int sx = x;
            int sy = y;
            if (orientation == 90) {
                sx = y;
                sy = (outWidth - 1) - x;
            } else if (orientation == 180) {
                sx = (outWidth - 1) - x;
                sy = (outHeight - 1) - y;
            } else if (orientation == 270) {
                sx = (outHeight - 1) - y;
                sy = x;
            }

            int srcX = swapDims ? ((sx * width) / outHeight) : ((sx * width) / outWidth);
            int srcY = swapDims ? ((sy * height) / outWidth) : ((sy * height) / outHeight);

            srcX = std::min(width - 2, std::max(0, srcX & ~1));
            srcY = std::min(height - 2, std::max(0, srcY & ~1));

            const auto* row0 = reinterpret_cast<const uint16_t*>(rawBytes + srcY * rowStride);
            const auto* row1 = reinterpret_cast<const uint16_t*>(rawBytes + (srcY + 1) * rowStride);

            float p00n = std::clamp((static_cast<float>(row0[srcX])     - bl[0]) / denom0, 0.0f, 1.0f);
            float p01n = std::clamp((static_cast<float>(row0[srcX + 1]) - bl[1]) / denom1, 0.0f, 1.0f);
            float p10n = std::clamp((static_cast<float>(row1[srcX])     - bl[2]) / denom2, 0.0f, 1.0f);
            float p11n = std::clamp((static_cast<float>(row1[srcX + 1]) - bl[3]) / denom3, 0.0f, 1.0f);

            // Compute highlight desaturation trigger BEFORE LSC gain
            float maxRaw = std::max({p00n, p01n, p10n, p11n});

            float rawR = 0.0f, rawGe = 0.0f, rawGo = 0.0f, rawB = 0.0f;
            if (cfaPattern == static_cast<int>(CfaPattern::RGGB)) {
                rawR = p00n; rawGe = p01n; rawGo = p10n; rawB = p11n;
            } else if (cfaPattern == static_cast<int>(CfaPattern::BGGR)) {
                rawB = p00n; rawGe = p01n; rawGo = p10n; rawR = p11n;
            } else if (cfaPattern == static_cast<int>(CfaPattern::GRBG)) {
                rawGe = p00n; rawR = p01n; rawB = p10n; rawGo = p11n;
            } else { // GBRG
                rawGe = p00n; rawB = p01n; rawR = p10n; rawGo = p11n;
            }

            if (hasLsc) {
                float u = static_cast<float>(srcX) / static_cast<float>(std::max(1, width - 2));
                float v = static_cast<float>(srcY) / static_cast<float>(std::max(1, height - 2));
                float fx = std::clamp(u, 0.0f, 1.0f) * static_cast<float>(lscCols - 1);
                float fy = std::clamp(v, 0.0f, 1.0f) * static_cast<float>(lscRows - 1);
                int lx0 = static_cast<int>(fx);
                int ly0 = static_cast<int>(fy);
                int lx1 = std::min(lscCols - 1, lx0 + 1);
                int ly1 = std::min(lscRows - 1, ly0 + 1);
                float wx = fx - static_cast<float>(lx0);
                float wy = fy - static_cast<float>(ly0);
                auto sampleLsc = [&](int ch) {
                    const float* m = lscVals.data() + static_cast<size_t>(ch) * lscGridSize;
                    float c00 = m[ly0 * lscCols + lx0];
                    float c01 = m[ly0 * lscCols + lx1];
                    float c10 = m[ly1 * lscCols + lx0];
                    float c11 = m[ly1 * lscCols + lx1];
                    float top = c00 + (c01 - c00) * wx;
                    float bot = c10 + (c11 - c10) * wx;
                    return top + (bot - top) * wy;
                };
                rawR *= sampleLsc(0);
                rawGe *= sampleLsc(1);
                rawGo *= sampleLsc(2);
                rawB *= sampleLsc(3);
            }
            float rawG = (rawGe + rawGo) * 0.5f;

            // 1) Apply Exposure and White Balance Gains in linear sensor domain
            float r = rawR * exposureMult * wbR;
            float g = rawG * exposureMult * wbG;
            float b = rawB * exposureMult * wbB;

            // 2) Apply 3x3 Adaptive Color Matrix Transform (Sensor WB RGB -> sRGB -> Wide Gamut before clamping)
            float sR = colorMat[0] * r + colorMat[1] * g + colorMat[2] * b;
            float sG = colorMat[3] * r + colorMat[4] * g + colorMat[5] * b;
            float sB = colorMat[6] * r + colorMat[7] * g + colorMat[8] * b;
            if (effectiveTargetLog > 0) {
                float wR = gamutMat[0] * sR + gamutMat[1] * sG + gamutMat[2] * sB;
                float wG = gamutMat[3] * sR + gamutMat[4] * sG + gamutMat[5] * sB;
                float wB = gamutMat[6] * sR + gamutMat[7] * sG + gamutMat[8] * sB;
                sR = wR; sG = wG; sB = wB;
            }
            r = std::max(0.0f, sR);
            g = std::max(0.0f, sG);
            b = std::max(0.0f, sB);

            // 3) Highlight Desaturation protection to prevent pink/magenta fringes on clipped highlights
            if (maxRaw > 0.92f) {
                float t = std::clamp((maxRaw - 0.92f) / (1.0f - 0.92f), 0.0f, 1.0f);
                float blendFactor = t * t * (3.0f - 2.0f * t);
                float peakLuma = std::max({r, g, b});
                r = r * (1.0f - blendFactor) + peakLuma * blendFactor;
                g = g * (1.0f - blendFactor) + peakLuma * blendFactor;
                b = b * (1.0f - blendFactor) + peakLuma * blendFactor;
            }

            // 2. Log Tone Curve or Standard Tone Mapper + sRGB Gamma
            if (effectiveTargetLog >= 0) {
                r = apply_log(r, effectiveTargetLog);
                g = apply_log(g, effectiveTargetLog);
                b = apply_log(b, effectiveTargetLog);
            } else {
                if (!lut || lut->size <= 0) {
                    Vec3 mapped;
                    if (grading.colorEngineMode == COLOR_ENGINE_PBR_NEUTRAL) {
                        mapped = apply_khronos_pbr_neutral({r, g, b});
                    } else if (grading.colorEngineMode == COLOR_ENGINE_PURE_LUMA) {
                        mapped = apply_natural_filmic({r, g, b});
                    } else if (grading.colorEngineMode == COLOR_ENGINE_ACES_FIT) {
                        mapped = apply_aces_fit({r, g, b});
                    } else {
                        mapped = apply_sony_uchimura({r, g, b}, 1.0f);
                    }
                    r = mapped.r;
                    g = mapped.g;
                    b = mapped.b;
                }
                r = srgb_oetf(r);
                g = srgb_oetf(g);
                b = srgb_oetf(b);
            }

            // 3. Unified Log/Gamma-domain Contrast, Saturation, HSWB & 3D LUT ordering matching GPU
            if (lut && lut->size > 0) {
                if (effectiveTonePostLut) {
                    Vec3 graded = apply_lut(*lut, {r, g, b});
                    r = graded.r; g = graded.g; b = graded.b;
                    applyToneAdjustmentsCpu(
                        r, g, b,
                        grading.contrast, grading.saturation,
                        grading.highlights, grading.shadows, grading.whites, grading.blacks
                    );
                } else {
                    applyToneAdjustmentsCpu(
                        r, g, b,
                        grading.contrast, grading.saturation,
                        grading.highlights, grading.shadows, grading.whites, grading.blacks
                    );
                    Vec3 graded = apply_lut(*lut, {r, g, b});
                    r = graded.r; g = graded.g; b = graded.b;
                }
            } else {
                applyToneAdjustmentsCpu(
                    r, g, b,
                    grading.contrast, grading.saturation,
                    grading.highlights, grading.shadows, grading.whites, grading.blacks
                );
            }

            uint32_t ru = static_cast<uint32_t>(std::clamp(r * 255.0f, 0.0f, 255.0f));
            uint32_t gu = static_cast<uint32_t>(std::clamp(g * 255.0f, 0.0f, 255.0f));
            uint32_t bu = static_cast<uint32_t>(std::clamp(b * 255.0f, 0.0f, 255.0f));
            uint32_t au = 0xFF;

            outPixels[y * outWidth + x] = (au << 24) | (bu << 16) | (gu << 8) | ru;
        }
    }

    AndroidBitmap_unlockPixels(env, jOutBitmap);
    return JNI_TRUE;
}

JNIEXPORT jlong JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeCreateGLRenderer(
        JNIEnv* env,
        jobject /* thiz */
) {
    auto* renderer = new RawVideoGLRenderer();
    return reinterpret_cast<jlong>(renderer);
}

JNIEXPORT void JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeSetGLSurface(
        JNIEnv* env,
        jobject /* thiz */,
        jlong rendererHandle,
        jobject jSurface
) {
    auto* renderer = reinterpret_cast<RawVideoGLRenderer*>(rendererHandle);
    if (!renderer) return;

    if (!jSurface) {
        renderer->releaseSurface();
        return;
    }

    ANativeWindow* window = ANativeWindow_fromSurface(env, jSurface);
    if (!window) {
        LOGE("Failed to get ANativeWindow from Surface");
        return;
    }

    renderer->setSurface(window);
    ANativeWindow_release(window);
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeRenderGLFrame(
        JNIEnv* env,
        jobject /* thiz */,
        jlong rendererHandle,
        jobject jBayerBuffer,
        jint width,
        jint height,
        jint orientation,
        jint cfaPattern,
        jint whiteLevel,
        jfloatArray jBlackLevels,
        jfloatArray jNeutralPoint,
        jfloatArray jForwardMatrix1,
        jfloatArray jForwardMatrix2,
        jfloatArray jColorMatrix1,
        jfloatArray jColorMatrix2,
        jint calibIllum1,
        jint calibIllum2,
        jfloatArray jLscMap,
        jint lscRows,
        jint lscCols,
        jint targetLog,
        jstring jLutPath,
        jfloat exposure,
        jfloat contrast,
        jfloat saturation,
        jlong ptsNs,
        jfloatArray jGradingParams,
        jfloatArray jFilmParams
) {
    auto* renderer = reinterpret_cast<RawVideoGLRenderer*>(rendererHandle);
    if (!renderer || !jBayerBuffer || width <= 0 || height <= 0) return JNI_FALSE;

    auto* rawBytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(jBayerBuffer));
    if (!rawBytes) return JNI_FALSE;

    jfloat blVals[4] = {64.0f, 64.0f, 64.0f, 64.0f};
    bool hasBl = false;
    if (jBlackLevels && env->GetArrayLength(jBlackLevels) >= 4) {
        env->GetFloatArrayRegion(jBlackLevels, 0, 4, blVals);
        hasBl = true;
    } else if (jBlackLevels && env->GetArrayLength(jBlackLevels) >= 1) {
        jfloat singleBl = 64.0f;
        env->GetFloatArrayRegion(jBlackLevels, 0, 1, &singleBl);
        blVals[0] = blVals[1] = blVals[2] = blVals[3] = singleBl;
        hasBl = true;
    }

    jfloat npVals[3];
    bool hasNp = false;
    if (jNeutralPoint && env->GetArrayLength(jNeutralPoint) >= 3) {
        env->GetFloatArrayRegion(jNeutralPoint, 0, 3, npVals);
        hasNp = true;
    }

    jfloat fm1Vals[9];
    bool hasFm1 = false;
    if (jForwardMatrix1 && env->GetArrayLength(jForwardMatrix1) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix1, 0, 9, fm1Vals);
        hasFm1 = true;
    }

    jfloat fm2Vals[9];
    bool hasFm2 = false;
    if (jForwardMatrix2 && env->GetArrayLength(jForwardMatrix2) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix2, 0, 9, fm2Vals);
        hasFm2 = true;
    }

    jfloat cm1Vals[9];
    bool hasCm1 = false;
    if (jColorMatrix1 && env->GetArrayLength(jColorMatrix1) >= 9) {
        env->GetFloatArrayRegion(jColorMatrix1, 0, 9, cm1Vals);
        hasCm1 = true;
    }

    jfloat cm2Vals[9];
    bool hasCm2 = false;
    if (jColorMatrix2 && env->GetArrayLength(jColorMatrix2) >= 9) {
        env->GetFloatArrayRegion(jColorMatrix2, 0, 9, cm2Vals);
        hasCm2 = true;
    }

    std::vector<float> lscVals;
    bool hasLsc = false;
    if (jLscMap && lscRows >= 2 && lscCols >= 2) {
        const jsize expected = lscRows * lscCols * 4;
        if (env->GetArrayLength(jLscMap) >= expected) {
            lscVals.resize(expected);
            env->GetFloatArrayRegion(jLscMap, 0, expected, lscVals.data());
            hasLsc = true;
        }
    }

    const char* lutPathC = nullptr;
    if (jLutPath) {
        lutPathC = env->GetStringUTFChars(jLutPath, nullptr);
        if (!lutPathC) return JNI_FALSE;
    }

    std::vector<float> gradingVec;
    if (jGradingParams && env->GetArrayLength(jGradingParams) > 0) {
        const jsize gLen = env->GetArrayLength(jGradingParams);
        gradingVec.resize(static_cast<size_t>(gLen));
        env->GetFloatArrayRegion(jGradingParams, 0, gLen, gradingVec.data());
    }
    std::vector<float> filmVec;
    if (jFilmParams && env->GetArrayLength(jFilmParams) > 0) {
        const jsize fLen = env->GetArrayLength(jFilmParams);
        filmVec.resize(static_cast<size_t>(fLen));
        env->GetFloatArrayRegion(jFilmParams, 0, fLen, filmVec.data());
    }

    bool ok = renderer->renderFrame(
        rawBytes,
        width,
        height,
        orientation,
        cfaPattern,
        whiteLevel,
        hasBl ? blVals : nullptr,
        hasNp ? npVals : nullptr,
        hasFm1 ? fm1Vals : nullptr,
        hasFm2 ? fm2Vals : nullptr,
        hasCm1 ? cm1Vals : nullptr,
        hasCm2 ? cm2Vals : nullptr,
        calibIllum1,
        calibIllum2,
        hasLsc ? lscVals.data() : nullptr,
        hasLsc ? lscRows : 0,
        hasLsc ? lscCols : 0,
        targetLog,
        lutPathC,
        exposure,
        contrast,
        saturation,
        static_cast<int64_t>(ptsNs),
        gradingVec.empty() ? nullptr : gradingVec.data(),
        static_cast<int>(gradingVec.size()),
        filmVec.empty() ? nullptr : filmVec.data(),
        static_cast<int>(filmVec.size())
    );

    if (lutPathC) {
        env->ReleaseStringUTFChars(jLutPath, lutPathC);
    }

    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeDestroyGLRenderer(
        JNIEnv* env,
        jobject /* thiz */,
        jlong rendererHandle
) {
    auto* renderer = reinterpret_cast<RawVideoGLRenderer*>(rendererHandle);
    if (renderer) {
        delete renderer;
    }
}

JNIEXPORT jint JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeProcessRawMotionBayer(
        JNIEnv* env,
        jobject /* thiz */,
        jobject jSrcBuffer,
        jint srcWidth,
        jint srcHeight,
        jint srcRowStride,
        jobject jDstBuffer,
        jint qualityMode
) {
    if (!jSrcBuffer || !jDstBuffer || srcWidth < 8 || srcHeight < 8) return 0;

    const size_t minRowBytes = static_cast<size_t>(srcWidth) * sizeof(uint16_t);
    if (srcRowStride < 0 || static_cast<size_t>(srcRowStride) < minRowBytes) {
        LOGE("Invalid srcRowStride %d for srcWidth %d", srcRowStride, srcWidth);
        return 0;
    }

    auto* srcBytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(jSrcBuffer));
    auto* dstBytes = static_cast<uint8_t*>(env->GetDirectBufferAddress(jDstBuffer));
    if (!srcBytes || !dstBytes) return 0;

    const size_t requiredSrcBytes =
        static_cast<size_t>(srcHeight - 1) * static_cast<size_t>(srcRowStride) + minRowBytes;
    jlong srcCapacity = env->GetDirectBufferCapacity(jSrcBuffer);
    if (srcCapacity < 0 || static_cast<size_t>(srcCapacity) < requiredSrcBytes) {
        LOGE("Source buffer capacity %lld is insufficient for %zu bytes",
             static_cast<long long>(srcCapacity), requiredSrcBytes);
        return 0;
    }

    uint32_t dstWidth = 0;
    uint32_t dstHeight = 0;

    if (qualityMode == 1) { // 2x2 Binning
        dstWidth = ((static_cast<uint32_t>(srcWidth) / 2) & ~1u);
        dstHeight = ((static_cast<uint32_t>(srcHeight) / 2) & ~1u);
    } else if (qualityMode == 2) { // Native 1x1
        dstWidth = (static_cast<uint32_t>(srcWidth) & ~1u);
        dstHeight = (static_cast<uint32_t>(srcHeight) & ~1u);
    } else { // 0: 4x4 Subsample
        dstWidth = ((static_cast<uint32_t>(srcWidth) / 4) & ~1u);
        dstHeight = ((static_cast<uint32_t>(srcHeight) / 4) & ~1u);
    }
    if (dstWidth == 0 || dstHeight == 0) return 0;

    const size_t requiredBytes = static_cast<size_t>(dstWidth) * dstHeight * sizeof(uint16_t);

    jlong dstCapacity = env->GetDirectBufferCapacity(jDstBuffer);
    if (dstCapacity < 0 || static_cast<size_t>(dstCapacity) < requiredBytes) {
        LOGE("Destination buffer capacity %lld is insufficient for %zu bytes (mode %d)",
             static_cast<long long>(dstCapacity), requiredBytes, qualityMode);
        return 0;
    }

    if (qualityMode == 1) {
        // bayer2x2BinningNEON outputs srcW/2 x srcH/2; pass even-aligned dstWidth*2 x dstHeight*2
        // to match requiredBytes and prevent odd-row stride or OOB writes when dim % 4 >= 2.
        BayerProcessor::bayer2x2BinningNEON(
            srcBytes,
            dstWidth * 2,
            dstHeight * 2,
            static_cast<uint32_t>(srcRowStride),
            dstBytes
        );
    } else if (qualityMode == 2) {
        if (static_cast<uint32_t>(srcRowStride) == dstWidth * sizeof(uint16_t)) {
            std::memcpy(dstBytes, srcBytes, requiredBytes);
        } else {
            const size_t rowBytes = dstWidth * sizeof(uint16_t);
            #if defined(_OPENMP)
            #pragma omp parallel for schedule(static)
            #endif
            for (uint32_t y = 0; y < dstHeight; ++y) {
                std::memcpy(dstBytes + y * rowBytes,
                            srcBytes + y * static_cast<size_t>(srcRowStride),
                            rowBytes);
            }
        }
    } else {
        BayerProcessor::bayer4x4SubsampleNEON(
            srcBytes,
            static_cast<uint32_t>(srcWidth),
            static_cast<uint32_t>(srcHeight),
            static_cast<uint32_t>(srcRowStride),
            dstBytes
        );
    }

    return (static_cast<jint>(dstWidth) << 16) | static_cast<jint>(dstHeight);
}

JNIEXPORT jint JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeSubsampleBayer4x4(
        JNIEnv* env,
        jobject thiz,
        jobject jSrcBuffer,
        jint srcWidth,
        jint srcHeight,
        jint srcRowStride,
        jobject jDstBuffer
) {
    return Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeProcessRawMotionBayer(
        env, thiz, jSrcBuffer, srcWidth, srcHeight, srcRowStride, jDstBuffer, 0
    );
}

JNIEXPORT jboolean JNICALL
Java_top_maary_darkbag_rawvideo_RawVideoNative_nativeComputeAdaptiveColorMatrix(
        JNIEnv* env,
        jobject /* thiz */,
        jfloatArray jNeutralPoint,
        jfloatArray jForwardMatrix1,
        jfloatArray jForwardMatrix2,
        jint illum1,
        jint illum2,
        jfloatArray jOutColMajor
) {
    if (!jOutColMajor || env->GetArrayLength(jOutColMajor) < 9) return JNI_FALSE;

    float npVals[3] = {1.0f, 1.0f, 1.0f};
    const float* npPtr = nullptr;
    if (jNeutralPoint && env->GetArrayLength(jNeutralPoint) >= 3) {
        env->GetFloatArrayRegion(jNeutralPoint, 0, 3, npVals);
        npPtr = npVals;
    }

    float fm1Vals[9];
    const float* fm1Ptr = nullptr;
    if (jForwardMatrix1 && env->GetArrayLength(jForwardMatrix1) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix1, 0, 9, fm1Vals);
        fm1Ptr = fm1Vals;
    }

    float fm2Vals[9];
    const float* fm2Ptr = nullptr;
    if (jForwardMatrix2 && env->GetArrayLength(jForwardMatrix2) >= 9) {
        env->GetFloatArrayRegion(jForwardMatrix2, 0, 9, fm2Vals);
        fm2Ptr = fm2Vals;
    }

    float colMajor[9] = {1,0,0, 0,1,0, 0,0,1};
    bool ok = darkbag::rawvideo::computeAdaptiveColorMatrix(
        npPtr,
        fm1Ptr,
        fm2Ptr,
        illum1,
        illum2,
        nullptr,
        colMajor
    );

    env->SetFloatArrayRegion(jOutColMajor, 0, 9, colMajor);
    return ok ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
