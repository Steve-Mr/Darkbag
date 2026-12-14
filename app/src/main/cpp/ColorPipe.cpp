#include "ColorPipe.h"
#include "color/FilmEngine.h"
#include <tiffio.h>
#include <android/log.h>
#include <unordered_map>
#include <mutex>
#include <memory>

#define TAG "ColorPipe"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)


#include <turbojpeg.h>
#include <jpeglib.h>

#include <unistd.h>
#include <setjmp.h>

struct my_error_mgr {
    struct jpeg_error_mgr pub;
    jmp_buf setjmp_buffer;
};

static void my_error_exit(j_common_ptr cinfo) {
    my_error_mgr* myerr = (my_error_mgr*) cinfo->err;
    (*cinfo->err->output_message)(cinfo);
    longjmp(myerr->setjmp_buffer, 1);
}

std::vector<unsigned char> encode_lossless_jpeg16(const unsigned short* planarData, int width, int height, int stride_x, int stride_y, int stride_c, int num_channels) {
    std::vector<unsigned char> ljpeg_bytes;
    struct jpeg_compress_struct cinfo;
    struct my_error_mgr jerr;

    cinfo.err = jpeg_std_error(&jerr.pub);
    jerr.pub.error_exit = my_error_exit;

    if (setjmp(jerr.setjmp_buffer)) {
        LOGE("LibJPEG lossless compression error encountered");
        jpeg_destroy_compress(&cinfo);
        return {};
    }

    jpeg_create_compress(&cinfo);

    unsigned char* outbuffer = NULL;
    unsigned long outsize = 0;
    jpeg_mem_dest(&cinfo, &outbuffer, &outsize);

    cinfo.image_width = width;
    cinfo.image_height = height;
    cinfo.input_components = num_channels;
    cinfo.in_color_space = (num_channels == 1) ? JCS_GRAYSCALE : JCS_RGB;

    jpeg_set_defaults(&cinfo);
    cinfo.data_precision = 16;
    jpeg_enable_lossless(&cinfo, 1, 0);

    jpeg_start_compress(&cinfo, TRUE);

    std::vector<J16SAMPLE> rowBuffer(static_cast<size_t>(width) * num_channels);
    while (cinfo.next_scanline < cinfo.image_height) {
        int y = cinfo.next_scanline;
        if (num_channels == 1) {
            for (int x = 0; x < width; x++) {
                rowBuffer[x] = planarData[(size_t)y * stride_y + (size_t)x * stride_x];
            }
        } else {
            for (int x = 0; x < width; x++) {
                size_t r_idx = (size_t)y * stride_y + (size_t)x * stride_x + 0 * stride_c;
                size_t g_idx = (size_t)y * stride_y + (size_t)x * stride_x + 1 * stride_c;
                size_t b_idx = (size_t)y * stride_y + (size_t)x * stride_x + 2 * stride_c;
                rowBuffer[x * 3 + 0] = planarData[r_idx];
                rowBuffer[x * 3 + 1] = planarData[g_idx];
                rowBuffer[x * 3 + 2] = planarData[b_idx];
            }
        }
        J16SAMPROW row_pointer[1] = { rowBuffer.data() };
        jpeg16_write_scanlines(&cinfo, row_pointer, 1);
    }

    jpeg_finish_compress(&cinfo);

    if (outbuffer) {
        if (outsize > 0) {
            ljpeg_bytes.assign(outbuffer, outbuffer + outsize);
        }
        free(outbuffer);
    }
    jpeg_destroy_compress(&cinfo);
    return ljpeg_bytes;
}

static bool write_jpeg_turbo_fd(int fd, int width, int height, int subsamp, const unsigned char* buffer, int quality) {
    if (fd < 0) return false;
    tjhandle _jpegCompressor = tjInitCompress();
    if (!_jpegCompressor) {
        LOGE("tjInitCompress failed");
        return false;
    }

    unsigned char* jpegBuf = NULL;
    unsigned long jpegSize = 0;

    int tj_stat = tjCompress2(_jpegCompressor, buffer, width, 0, height, TJPF_RGB,
                              &jpegBuf, &jpegSize, subsamp, quality, TJFLAG_FASTDCT);

    if (tj_stat != 0) {
        LOGE("tjCompress2 failed: %s", tjGetErrorStr());
        tjDestroy(_jpegCompressor);
        if (jpegBuf) tjFree(jpegBuf);
        return false;
    }

    int dup_fd = dup(fd);
    if (dup_fd < 0) {
        LOGE("dup(fd) failed: %d", fd);
        tjDestroy(_jpegCompressor);
        tjFree(jpegBuf);
        return false;
    }

    ftruncate(dup_fd, 0);
    FILE* file = fdopen(dup_fd, "wb");
    if (!file) {
        LOGE("fdopen failed for dup_fd: %d", dup_fd);
        close(dup_fd);
        tjDestroy(_jpegCompressor);
        tjFree(jpegBuf);
        return false;
    }

    size_t written = fwrite(jpegBuf, 1, jpegSize, file);
    fflush(file);
    fclose(file);

    tjDestroy(_jpegCompressor);
    tjFree(jpegBuf);
    return written == jpegSize;
}

static bool write_jpeg_turbo(const char* filename, int width, int height, int subsamp, const unsigned char* buffer, int quality) {
    tjhandle _jpegCompressor = tjInitCompress();
    if (!_jpegCompressor) {
        LOGE("tjInitCompress failed");
        return false;
    }
    
    unsigned char* jpegBuf = NULL;
    unsigned long jpegSize = 0;
    
    int tj_stat = tjCompress2(_jpegCompressor, buffer, width, 0, height, TJPF_RGB,
                              &jpegBuf, &jpegSize, subsamp, quality, TJFLAG_FASTDCT);
                              
    if (tj_stat != 0) {
        LOGE("tjCompress2 failed: %s", tjGetErrorStr());
        tjDestroy(_jpegCompressor);
        if (jpegBuf) tjFree(jpegBuf);
        return false;
    }
    
    FILE* file = fopen(filename, "wb");
    if (!file) {
        LOGE("Failed to open %s for writing", filename);
        tjDestroy(_jpegCompressor);
        tjFree(jpegBuf);
        return false;
    }
    fwrite(jpegBuf, 1, jpegSize, file);
    fclose(file);
    
    tjDestroy(_jpegCompressor);
    tjFree(jpegBuf);
    return true;
}

static std::vector<unsigned char> encode_rgb8_jpeg(
    const std::vector<unsigned char>& rgb8,
    int width,
    int height,
    int quality
) {
    std::vector<unsigned char> jpeg_bytes;
    
    if (rgb8.empty()) return jpeg_bytes;
    
    tjhandle _jpegCompressor = tjInitCompress();
    if (!_jpegCompressor) return jpeg_bytes;
    
    unsigned char* jpegBuf = NULL;
    unsigned long jpegSize = 0;
    
    int tj_stat = tjCompress2(_jpegCompressor, rgb8.data(), width, 0, height, TJPF_RGB,
                              &jpegBuf, &jpegSize, TJSAMP_420, quality, TJFLAG_FASTDCT);
                              
    if (tj_stat == 0 && jpegBuf != NULL) {
        jpeg_bytes.assign(jpegBuf, jpegBuf + jpegSize);
        tjFree(jpegBuf);
    }
    tjDestroy(_jpegCompressor);
    
    return jpeg_bytes;
}

#include <vector>
#include <ctime>
#include <future>
#include <array>
#include <cstdio>
#include <cstdint>

// Define missing tags if needed (Standard EXIF tags)
#ifndef TIFFTAG_EXPOSURETIME
#define TIFFTAG_EXPOSURETIME 33434
#endif
#ifndef TIFFTAG_FNUMBER
#define TIFFTAG_FNUMBER 33437
#endif
#ifndef TIFFTAG_ISOSPEEDRATINGS
#define TIFFTAG_ISOSPEEDRATINGS 34855
#endif
#ifndef TIFFTAG_FOCALLENGTH
#define TIFFTAG_FOCALLENGTH 37386
#endif
#ifndef TIFFTAG_DATETIMEORIGINAL
#define TIFFTAG_DATETIMEORIGINAL 36867
#endif
#ifndef TIFFTAG_DATETIMEDIGITIZED
#define TIFFTAG_DATETIMEDIGITIZED 36868
#endif
#ifndef TIFFTAG_OFFSETTIME
#define TIFFTAG_OFFSETTIME 36880
#endif
#ifndef TIFFTAG_OFFSETTIMEORIGINAL
#define TIFFTAG_OFFSETTIMEORIGINAL 36881
#endif
#ifndef TIFFTAG_OFFSETTIMEDIGITIZED
#define TIFFTAG_OFFSETTIMEDIGITIZED 36882
#endif
#ifndef TIFFTAG_SUBSECTIME
#define TIFFTAG_SUBSECTIME 37520
#endif
#ifndef TIFFTAG_SUBSECTIMEORIGINAL
#define TIFFTAG_SUBSECTIMEORIGINAL 37521
#endif
#ifndef TIFFTAG_SUBSECTIMEDIGITIZED
#define TIFFTAG_SUBSECTIMEDIGITIZED 37522
#endif
#ifndef TIFFTAG_LENSMODEL
#define TIFFTAG_LENSMODEL 0xA434
#endif
#ifndef TIFFTAG_FOCALLENGTHIN35MMFILM
#define TIFFTAG_FOCALLENGTHIN35MMFILM 0xA405
#endif

// Define LinearRaw
#ifndef PHOTOMETRIC_LINEAR_RAW
#define PHOTOMETRIC_LINEAR_RAW 34892
#endif

#ifndef PHOTOMETRIC_CFA
#define PHOTOMETRIC_CFA 32803
#endif

// Define DNG Tags (Custom Tags 507xx)
#ifndef TIFFTAG_DNGVERSION
#define TIFFTAG_DNGVERSION 50706
#endif
#ifndef TIFFTAG_DNGBACKWARDVERSION
#define TIFFTAG_DNGBACKWARDVERSION 50707
#endif
#ifndef TIFFTAG_UNIQUECAMERAMODEL
#define TIFFTAG_UNIQUECAMERAMODEL 50708
#endif
#ifndef TIFFTAG_BLACKLEVEL
#define TIFFTAG_BLACKLEVEL 50714
#endif
#ifndef TIFFTAG_ACTIVEAREA
#define TIFFTAG_ACTIVEAREA 50829
#endif
#ifndef TIFFTAG_BLACKLEVELREPEATDIM
#define TIFFTAG_BLACKLEVELREPEATDIM 50713
#endif
#ifndef TIFFTAG_WHITELEVEL
#define TIFFTAG_WHITELEVEL 50717
#endif
#ifndef TIFFTAG_DEFAULTCROPORIGIN
#define TIFFTAG_DEFAULTCROPORIGIN 50719
#endif
#ifndef TIFFTAG_DEFAULTCROPSIZE
#define TIFFTAG_DEFAULTCROPSIZE 50720
#endif
#ifndef TIFFTAG_COLORMATRIX1
#define TIFFTAG_COLORMATRIX1 50721
#endif
#ifndef TIFFTAG_COLORMATRIX2
#define TIFFTAG_COLORMATRIX2 50722
#endif
#ifndef TIFFTAG_CAMERACALIBRATION1
#define TIFFTAG_CAMERACALIBRATION1 50723
#endif
#ifndef TIFFTAG_CAMERACALIBRATION2
#define TIFFTAG_CAMERACALIBRATION2 50724
#endif
#ifndef TIFFTAG_FORWARDMATRIX1
#define TIFFTAG_FORWARDMATRIX1 50964
#endif
#ifndef TIFFTAG_FORWARDMATRIX2
#define TIFFTAG_FORWARDMATRIX2 50965
#endif
#ifndef TIFFTAG_NOISEPROFILE
#define TIFFTAG_NOISEPROFILE 51041
#endif
#ifndef TIFFTAG_ASSHOTNEUTRAL
#define TIFFTAG_ASSHOTNEUTRAL 50728
#endif
#ifndef TIFFTAG_CALIBRATIONILLUMINANT1
#define TIFFTAG_CALIBRATIONILLUMINANT1 50778
#endif
#ifndef TIFFTAG_CALIBRATIONILLUMINANT2
#define TIFFTAG_CALIBRATIONILLUMINANT2 50779
#endif
#ifndef TIFFTAG_ANALOGBALANCE
#define TIFFTAG_ANALOGBALANCE 50727
#endif
#ifndef TIFFTAG_OPCODELIST1
#define TIFFTAG_OPCODELIST1 51008
#endif
#ifndef TIFFTAG_OPCODELIST2
#define TIFFTAG_OPCODELIST2 51009
#endif
#ifndef TIFFTAG_OPCODELIST3
#define TIFFTAG_OPCODELIST3 51022
#endif

#ifndef TIFFTAG_BASELINEEXPOSURE
#define TIFFTAG_BASELINEEXPOSURE 50730
#endif

#ifndef TIFFTAG_CFAREPEATPATTERNDIM
#define TIFFTAG_CFAREPEATPATTERNDIM 33421
#endif
#ifndef TIFFTAG_CFAPATTERN
#define TIFFTAG_CFAPATTERN 33422
#endif

static const TIFFFieldInfo dng_field_info[] = {
    { TIFFTAG_DNGVERSION, 4, 4, TIFF_BYTE, FIELD_CUSTOM, 1, 0, const_cast<char*>("DNGVersion") },
    { TIFFTAG_DNGBACKWARDVERSION, 4, 4, TIFF_BYTE, FIELD_CUSTOM, 1, 0, const_cast<char*>("DNGBackwardVersion") },
    { TIFFTAG_UNIQUECAMERAMODEL, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("UniqueCameraModel") },
    { TIFFTAG_CFAREPEATPATTERNDIM, 2, 2, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("CFARepeatPatternDim") },
    { TIFFTAG_CFAPATTERN, 4, 4, TIFF_BYTE, FIELD_CUSTOM, 1, 1, const_cast<char*>("CFAPattern") },
    { TIFFTAG_BLACKLEVELREPEATDIM, 2, 2, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("BlackLevelRepeatDim") },
    { TIFFTAG_BLACKLEVEL, -1, -1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("BlackLevel") },
    { TIFFTAG_WHITELEVEL, -1, -1, TIFF_LONG, FIELD_CUSTOM, 1, 1, const_cast<char*>("WhiteLevel") },
    { TIFFTAG_ACTIVEAREA, 4, 4, TIFF_LONG, FIELD_CUSTOM, 1, 0, const_cast<char*>("ActiveArea") },
    { TIFFTAG_DEFAULTCROPORIGIN, 2, 2, TIFF_RATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("DefaultCropOrigin") },
    { TIFFTAG_DEFAULTCROPSIZE, 2, 2, TIFF_RATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("DefaultCropSize") },
    { TIFFTAG_COLORMATRIX1, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("ColorMatrix1") },
    { TIFFTAG_COLORMATRIX2, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("ColorMatrix2") },
    { TIFFTAG_CAMERACALIBRATION1, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("CameraCalibration1") },
    { TIFFTAG_CAMERACALIBRATION2, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("CameraCalibration2") },
    { TIFFTAG_FORWARDMATRIX1, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("ForwardMatrix1") },
    { TIFFTAG_FORWARDMATRIX2, -1, -1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("ForwardMatrix2") },
    { TIFFTAG_NOISEPROFILE, -1, -1, TIFF_DOUBLE, FIELD_CUSTOM, 1, 1, const_cast<char*>("NoiseProfile") },
    { TIFFTAG_OPCODELIST2, -1, -1, TIFF_UNDEFINED, FIELD_CUSTOM, 1, 1, const_cast<char*>("OpcodeList2") },
    { TIFFTAG_OPCODELIST3, -1, -1, TIFF_UNDEFINED, FIELD_CUSTOM, 1, 1, const_cast<char*>("OpcodeList3") },
    { TIFFTAG_ASSHOTNEUTRAL, -1, -1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("AsShotNeutral") },
    { TIFFTAG_CALIBRATIONILLUMINANT1, 1, 1, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("CalibrationIlluminant1") },
    { TIFFTAG_CALIBRATIONILLUMINANT2, 1, 1, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("CalibrationIlluminant2") },
    { TIFFTAG_ANALOGBALANCE, -1, -1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 1, const_cast<char*>("AnalogBalance") },
    { TIFFTAG_BASELINEEXPOSURE, 1, 1, TIFF_SRATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("BaselineExposure") },
    { TIFFTAG_DATETIMEORIGINAL, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("DateTimeOriginal") },
    { TIFFTAG_DATETIMEDIGITIZED, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("DateTimeDigitized") },
    { TIFFTAG_OFFSETTIME, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("OffsetTime") },
    { TIFFTAG_OFFSETTIMEORIGINAL, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("OffsetTimeOriginal") },
    { TIFFTAG_OFFSETTIMEDIGITIZED, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("OffsetTimeDigitized") },
    { TIFFTAG_SUBSECTIME, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("SubSecTime") },
    { TIFFTAG_SUBSECTIMEORIGINAL, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("SubSecTimeOriginal") },
    { TIFFTAG_SUBSECTIMEDIGITIZED, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("SubSecTimeDigitized") },
    { TIFFTAG_LENSMODEL, -1, -1, TIFF_ASCII, FIELD_CUSTOM, 1, 0, const_cast<char*>("LensModel") },
    { TIFFTAG_FOCALLENGTHIN35MMFILM, 1, 1, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("FocalLengthIn35mmFilm") },
    { TIFFTAG_EXPOSURETIME, 1, 1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("ExposureTime") },
    { TIFFTAG_FNUMBER, 1, 1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("FNumber") },
    { TIFFTAG_FOCALLENGTH, 1, 1, TIFF_RATIONAL, FIELD_CUSTOM, 1, 0, const_cast<char*>("FocalLength") },
    { TIFFTAG_ISOSPEEDRATINGS, 1, 1, TIFF_SHORT, FIELD_CUSTOM, 1, 0, const_cast<char*>("ISOSpeedRatings") }
};

static void DNGTagExtender(TIFF *tif) {
    TIFFMergeFieldInfo(tif, dng_field_info, sizeof(dng_field_info) / sizeof(dng_field_info[0]));
}

static void map_cfa_pattern(int cfaPattern, uint8_t cfa_bytes[4]) {
    switch (cfaPattern) {
        case 0: // RGGB
            cfa_bytes[0] = 0; cfa_bytes[1] = 1; cfa_bytes[2] = 1; cfa_bytes[3] = 2;
            break;
        case 1: // GRBG
            cfa_bytes[0] = 1; cfa_bytes[1] = 0; cfa_bytes[2] = 2; cfa_bytes[3] = 1;
            break;
        case 2: // GBRG
            cfa_bytes[0] = 1; cfa_bytes[1] = 2; cfa_bytes[2] = 0; cfa_bytes[3] = 1;
            break;
        case 3: // BGGR
            cfa_bytes[0] = 2; cfa_bytes[1] = 1; cfa_bytes[2] = 1; cfa_bytes[3] = 0;
            break;
        default: // Default RGGB
            cfa_bytes[0] = 0; cfa_bytes[1] = 1; cfa_bytes[2] = 1; cfa_bytes[3] = 2;
            break;
    }
}

// --- Metadata Helpers ---
static void format_exif_time(int64_t millis, char* buffer) {
    time_t raw_time = (time_t)(millis / 1000);
    struct tm timeinfo;
    localtime_r(&raw_time, &timeinfo);
    strftime(buffer, 20, "%Y:%m:%d %H:%M:%S", &timeinfo);
}

static void format_exif_subsec(int64_t millis, char* buffer) {
    sprintf(buffer, "%03d", (int)(millis % 1000));
}

static void write_tiff_metadata(TIFF* tif, const ImageMetadata* metadata) {
    if (!metadata) return;

    TIFFSetField(tif, TIFFTAG_MAKE, metadata->make.c_str());
    TIFFSetField(tif, TIFFTAG_MODEL, metadata->model.c_str());
    TIFFSetField(tif, TIFFTAG_SOFTWARE, metadata->software.c_str());
    TIFFSetField(tif, TIFFTAG_IMAGEDESCRIPTION, metadata->imageDescription.c_str());
    if (!metadata->lensModel.empty()) {
        TIFFSetField(tif, TIFFTAG_LENSMODEL, metadata->lensModel.c_str());
    }

    char buffer[20];
    char subsec_buffer[4];

    format_exif_time(metadata->captureTimeMillis, buffer);
    TIFFSetField(tif, TIFFTAG_DATETIME, buffer);
    TIFFSetField(tif, TIFFTAG_DATETIMEORIGINAL, buffer);
    format_exif_subsec(metadata->captureTimeMillis, subsec_buffer);
    TIFFSetField(tif, TIFFTAG_SUBSECTIME, subsec_buffer);
    TIFFSetField(tif, TIFFTAG_SUBSECTIMEORIGINAL, subsec_buffer);

    format_exif_time(metadata->digitizedTimeMillis, buffer);
    TIFFSetField(tif, TIFFTAG_DATETIMEDIGITIZED, buffer);
    format_exif_subsec(metadata->digitizedTimeMillis, subsec_buffer);
    TIFFSetField(tif, TIFFTAG_SUBSECTIMEDIGITIZED, subsec_buffer);

    if (!metadata->offsetTime.empty()) TIFFSetField(tif, TIFFTAG_OFFSETTIME, metadata->offsetTime.c_str());
    if (!metadata->offsetTimeOriginal.empty()) TIFFSetField(tif, TIFFTAG_OFFSETTIMEORIGINAL, metadata->offsetTimeOriginal.c_str());
    if (!metadata->offsetTimeDigitized.empty()) TIFFSetField(tif, TIFFTAG_OFFSETTIMEDIGITIZED, metadata->offsetTimeDigitized.c_str());
}

// --- Matrix Math ---
Vec3 multiply(const Matrix3x3& mat, const Vec3& v) {
    return {
        mat.m[0] * v.r + mat.m[1] * v.g + mat.m[2] * v.b,
        mat.m[3] * v.r + mat.m[4] * v.g + mat.m[5] * v.b,
        mat.m[6] * v.r + mat.m[7] * v.g + mat.m[8] * v.b
    };
}

Matrix3x3 multiply(const Matrix3x3& a, const Matrix3x3& b) {
    Matrix3x3 res;
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            res.m[r * 3 + c] = a.m[r * 3 + 0] * b.m[0 * 3 + c] +
                               a.m[r * 3 + 1] * b.m[1 * 3 + c] +
                               a.m[r * 3 + 2] * b.m[2 * 3 + c];
        }
    }
    return res;
}

Matrix3x3 invert(const Matrix3x3& src) {
    float det = src.m[0] * (src.m[4] * src.m[8] - src.m[7] * src.m[5]) -
                src.m[1] * (src.m[3] * src.m[8] - src.m[5] * src.m[6]) +
                src.m[2] * (src.m[3] * src.m[7] - src.m[4] * src.m[6]);

    if (std::abs(det) < 1e-6f) return src;
    float invDet = 1.0f / det;
    Matrix3x3 res;
    res.m[0] = (src.m[4] * src.m[8] - src.m[5] * src.m[7]) * invDet;
    res.m[1] = (src.m[2] * src.m[7] - src.m[1] * src.m[8]) * invDet;
    res.m[2] = (src.m[1] * src.m[5] - src.m[2] * src.m[4]) * invDet;
    res.m[3] = (src.m[5] * src.m[6] - src.m[3] * src.m[8]) * invDet;
    res.m[4] = (src.m[0] * src.m[8] - src.m[2] * src.m[6]) * invDet;
    res.m[5] = (src.m[2] * src.m[3] - src.m[0] * src.m[5]) * invDet;
    res.m[6] = (src.m[3] * src.m[7] - src.m[4] * src.m[6]) * invDet;
    res.m[7] = (src.m[1] * src.m[6] - src.m[0] * src.m[7]) * invDet;
    res.m[8] = (src.m[0] * src.m[4] - src.m[1] * src.m[3]) * invDet;
    return res;
}

// --- Color Matrices ---
const Matrix3x3 M_sRGB_D65_to_XYZ = {
    0.41239080f, 0.35758434f, 0.18048079f,
    0.21263901f, 0.71516868f, 0.07219232f,
    0.01933082f, 0.11919478f, 0.95053215f
};

const Matrix3x3 M_XYZ_to_sRGB_D65 = invert(M_sRGB_D65_to_XYZ);

const Matrix3x3 M_ProPhoto_D50_to_XYZ = {
    0.79766723f, 0.13519223f, 0.03135253f,
    0.28803745f, 0.71187688f, 0.00008566f,
    0.00000000f, 0.00000000f, 0.82518828f
};

const Matrix3x3 M_XYZ_to_AlexaWideGamut_D65 = {
    1.78906555f, -0.48253386f, -0.20007579f,
   -0.63984866f,  1.39639996f,  0.19443229f,
   -0.04153155f,  0.08233537f,  0.87886848f
};

const Matrix3x3 M_XYZ_to_SGamut3Cine_D65 = {
    1.84677897f, -0.52598612f, -0.21054521f,
    -0.44415326f, 1.25944290f, 0.14939997f,
    0.04085542f, 0.01564089f, 0.86820725f
};

const Matrix3x3 M_XYZ_to_VGamut_D65 = {
    1.59387222f, -0.31417914f, -0.18431177f,
    -0.51815173f, 1.35539124f, 0.12587867f,
    0.01117945f, 0.00319413f, 0.90553536f
};

const Matrix3x3 M_XYZ_to_Rec2020_D65 = {
    1.71665119f, -0.35567078f, -0.25336628f,
    -0.66668435f, 1.61648124f, 0.01576855f,
    0.01763986f, -0.04277061f, 0.94210312f
};

const Matrix3x3 M_XYZ_to_Rec709_D65 = {
    3.24096994f, -1.53738318f, -0.49861076f,
    -0.96924364f, 1.87596750f, 0.04155506f,
    0.05563008f, -0.20397696f, 1.05697151f
};

const Matrix3x3 M_Bradford_D50_to_D65 = {
    0.95553939f, -0.02305835f, 0.06322404f,
    -0.02831194f, 1.00994706f, 0.02102750f,
    0.01231027f, -0.02050341f, 1.33023150f
};

// --- Color Rendering Engines ---

// 1. Khronos PBR Neutral (Industry standard neutral 1:1 fidelity with smooth highlight compression)
Vec3 apply_khronos_pbr_neutral(Vec3 color) {
    // Photographic black floor. Khronos' reference constants target 3D rendering where
    // the signal is unclamped and an 0.04 lift-to-black is harmless. On a RAW pipeline
    // that already removed the sensor black level it zeroes the origin slope below 0.08
    // and crushes shadows (linear 0.01 -> sRGB 0.008). Use a 0.003 floor with a 0.012
    // threshold instead, keeping a non-zero origin slope.
    // The shoulder entry point is coupled to the offset in the reference spec, so it must
    // move with it: otherwise compression starts ~0.04 early and eats highlight range.
    constexpr float kBlackOffset = 0.003f;
    constexpr float kBlackThreshold = 4.0f * kBlackOffset; // 0.012
    constexpr float startCompression = 0.8f - kBlackOffset;
    constexpr float desaturation = 0.15f;

    float x = std::min(color.r, std::min(color.g, color.b));
    float offset = (x < kBlackThreshold) ? (0.5f * x - 20.8333f * x * x) : kBlackOffset;
    color.r -= offset;
    color.g -= offset;
    color.b -= offset;

    float peak = std::max(color.r, std::max(color.g, color.b));
    if (peak < startCompression) {
        return { std::max(0.0f, color.r), std::max(0.0f, color.g), std::max(0.0f, color.b) };
    }

    constexpr float d = 1.0f - startCompression;
    float newPeak = 1.0f - d * d / (peak + d - startCompression);
    float scale = newPeak / peak;
    color.r *= scale;
    color.g *= scale;
    color.b *= scale;

    float g = 1.0f - 1.0f / (desaturation * (peak - newPeak) + 1.0f);
    return {
        std::clamp(color.r + (newPeak - color.r) * g, 0.0f, 1.0f),
        std::clamp(color.g + (newPeak - color.g) * g, 0.0f, 1.0f),
        std::clamp(color.b + (newPeak - color.b) * g, 0.0f, 1.0f)
    };
}

// 2. Natural Filmic (AgX-style inset -> per-channel curve -> outset)
//
// Why not a luma-domain curve: scaling all three channels by mapped_luma / luma keeps the
// colour ratios, so a highlight can never desaturate and a saturated channel still has to be
// clipped. That is the "digital" signature this engine is supposed to avoid. AgX instead
// insets the gamut toward neutral, applies a curve to each channel independently (channels
// converge toward white as they saturate, which *is* film highlight desaturation), then
// outsets to restore mid-tone chroma.
//
// The inset matrix is Blender 4.x AgX's (rows sum to 1, so neutrals pass through unchanged).
// The outset is its exact inverse, so the neutral axis round-trips bit-exactly.
const Matrix3x3 kAgxInset = {
    0.8566271533f, 0.0951212405f, 0.0482516061f,
    0.1373189729f, 0.7612419906f, 0.1014390365f,
    0.1118982130f, 0.0767994186f, 0.8113023684f
};

const Matrix3x3 kAgxOutset = {
    1.1974410769f, -0.1442615127f, -0.0531795642f,
    -0.1964746263f, 1.3540951315f, -0.1576205051f,
    -0.1465574171f, -0.1082840588f, 1.2548414759f
};

// Per-channel sigmoid f(x) = N / (N + 1) with N = x * (A*x + B).
// Chosen over a white-point-1.0 curve on purpose: with white at 1.0 a pure primary maps to
// ~0.98 and never enters the shoulder, so per-channel mapping would buy no highlight
// desaturation at all. Here the shoulder spans roughly +4 EV, which is what makes channels
// converge. Calibrated so f(0.18) = 0.18 exactly (18% grey anchor) and f'(0.18) = 1.10
// (mild micro-contrast); monotone, asymptote exactly 1.0, origin slope 0.803 (a soft toe).
inline constexpr float kAgxCurveA = 2.3134378f;
inline constexpr float kAgxCurveB = 0.8030934f;

inline float agx_curve(float x) {
    if (x <= 0.0f) return 0.0f;
    float n = x * (kAgxCurveA * x + kAgxCurveB);
    return n / (n + 1.0f);
}

Vec3 apply_natural_filmic(Vec3 c) {
    Vec3 positive = { std::max(0.0f, c.r), std::max(0.0f, c.g), std::max(0.0f, c.b) };
    Vec3 inset = multiply(kAgxInset, positive);
    Vec3 mapped = { agx_curve(inset.r), agx_curve(inset.g), agx_curve(inset.b) };
    Vec3 out = multiply(kAgxOutset, mapped);

    // The outset has negative off-diagonals, so a very saturated highlight can push one
    // channel above 1 (and another slightly below 0) even though every mapped channel is
    // <= 1. Scale by 1/peak instead of clipping the dominant channel: the scaling is anchored
    // at the origin, so hue and the channel ratios survive, the peak lands exactly on 1.0 and
    // no channel gets a flat top. (Small out-of-gamut negatives still clamp.)
    float peak = std::max({out.r, out.g, out.b});
    if (peak > 1.0f) {
        float t = 1.0f / peak;
        out.r *= t;
        out.g *= t;
        out.b *= t;
    }
    return {
        std::clamp(out.r, 0.0f, 1.0f),
        std::clamp(out.g, 0.0f, 1.0f),
        std::clamp(out.b, 0.0f, 1.0f)
    };
}

// 3. Sony Uchimura (Gran Turismo 7 piecewise photographic tone curve)
inline float uchimura_scalar(float x, float P = 1.0f, float a = 1.25f, float m = 0.22f, float l = 0.40f, float c = 1.33f, float b = 0.0f, float gain = 1.0f) {
    if (x <= 0.0f) return 0.0f;
    float l0 = ((P - m) * l) / a;
    float S0 = m + l0;
    float S1 = m + a * l0;
    float C2 = (a * P) / (P - S1);
    float CP = -C2 / (P * std::max(1.0f, gain * 0.75f));

    if (x <= m) {
        return m * std::pow(x / m, c) + b;
    } else if (x < m + l0) {
        return m + a * (x - m);
    } else {
        return P - (P - S1) * std::exp(CP * (x - S0));
    }
}

Vec3 apply_sony_uchimura(Vec3 c, float gain) {
    float luma = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
    float peak = std::max({c.r, c.g, c.b});
    if (peak <= 0.00001f) return {0.0f, 0.0f, 0.0f};

    float mapped_luma = uchimura_scalar(luma, 1.0f, 1.25f, 0.22f, 0.40f, 1.33f, 0.0f, gain);
    float mapped_peak = uchimura_scalar(peak, 1.0f, 1.25f, 0.22f, 0.40f, 1.33f, 0.0f, gain);

    // Scaling by mapped_luma / luma alone lets the dominant channel of a saturated colour
    // overshoot 1.0 and get hard-clipped (e.g. (1.0, 0.05, 0.02) -> R = 1.030), which shifts
    // hue and burns the highlight core to flat white. Bounding the scale by the peak channel's
    // own mapping keeps every channel inside the curve: uchimura_scalar is strictly < P = 1.0,
    // so peak * safe_scale <= mapped_peak < 1.0 and no clamp is ever needed afterwards.
    float luma_scale = (luma > 1e-5f) ? (mapped_luma / luma) : 1.0f;
    float peak_scale = mapped_peak / peak;
    float safe_scale = std::min(luma_scale, peak_scale);
    Vec3 out = { c.r * safe_scale, c.g * safe_scale, c.b * safe_scale };

    // Desaturate by how much the peak channel actually got compressed above the 0.22 toe anchor.
    float compression = (peak > 0.22f) ? std::max(0.0f, peak - mapped_peak) : 0.0f;
    float desat = 1.0f - 1.0f / (0.20f * compression + 1.0f);
    float out_luma = 0.2126f * out.r + 0.7152f * out.g + 0.0722f * out.b;
    float target_white = std::max(out_luma, mapped_peak);

    out.r = std::clamp(out.r + (target_white - out.r) * desat, 0.0f, 1.0f);
    out.g = std::clamp(out.g + (target_white - out.g) * desat, 0.0f, 1.0f);
    out.b = std::clamp(out.b + (target_white - out.b) * desat, 0.0f, 1.0f);
    return out;
}

// Fast spatial triangular probability density function (TPDF) dither for 8-bit quantization
inline float spatial_tpdf_dither(int x, int y, int c) {
    auto hash = [](uint32_t a, uint32_t b, uint32_t c) -> float {
        uint32_t h = (a * 1597334677U) ^ (b * 3812015801U) ^ (c * 2798796415U);
        h = (h ^ (h >> 16)) * 0x85ebca6b;
        h = (h ^ (h >> 13)) * 0xc2b2ae35;
        h = h ^ (h >> 16);
        return (h & 0x00ffffff) * (1.0f / 16777216.0f) - 0.5f;
    };
    float u1 = hash(static_cast<uint32_t>(x), static_cast<uint32_t>(y), static_cast<uint32_t>(c * 2 + 0));
    float u2 = hash(static_cast<uint32_t>(x), static_cast<uint32_t>(y), static_cast<uint32_t>(c * 2 + 1));
    return u1 + u2; // in [-1.0f, 1.0f]
}

// 4. ACES Fit (Classic cinematic display transform)
inline float aces_fit_scalar(float v) {
    float a = 2.51f, b = 0.03f, c = 2.43f, d = 0.59f, e = 0.14f;
    return std::clamp((v * (a * v + b)) / (v * (c * v + d) + e), 0.0f, 1.0f);
}

Vec3 apply_aces_fit(Vec3 c) {
    return {
        aces_fit_scalar(c.r),
        aces_fit_scalar(c.g),
        aces_fit_scalar(c.b)
    };
}

// 6. Subtractive Colour Density (film print density, applied after the tone map)
// Saturated colours carry optical density in subtractive media, so they read darker and
// calmer than the digital "everything scales with luminance" behaviour. The weight is the
// squared chroma, so neutrals (chroma 0) are untouched. Note that warm skin in scene linear
// sits near chroma 0.55, not 0.35, so 0.12 costs it about 3.7% -- visible, which is why the
// constant ships at 0.0 and the A/B has to look at skin before it moves.
inline constexpr float kColorDensityReduction = 0.0f;

Vec3 apply_subtractive_density(Vec3 c, float reduction) {
    float peak = std::max({c.r, c.g, c.b});
    float trough = std::min({c.r, c.g, c.b});
    if (peak <= 1e-4f) return c;
    float chroma = (peak - trough) / peak;
    float density = 1.0f - reduction * (chroma * chroma);
    return { c.r * density, c.g * density, c.b * density };
}

// --- Initialization ---
void init_color_pipe() {
    TIFFSetWarningHandler(nullptr);
    TIFFSetErrorHandler(nullptr);
}

// --- Fast Gamma LUT (CPU) ---
namespace {
struct SrgbLutTable {
    float table[4096];
    SrgbLutTable() {
        for (int i = 0; i < 4096; ++i) {
            float x = static_cast<float>(i) / 4095.0f;
            if (x <= 0.0031308f) {
                table[i] = 12.92f * x;
            } else {
                table[i] = 1.055f * std::pow(x, 1.0f / 2.4f) - 0.055f;
            }
        }
    }
};
const SrgbLutTable kSrgbLut;

class LutCacheManager {
public:
    static LutCacheManager& instance() {
        static LutCacheManager s_instance;
        return s_instance;
    }

    std::shared_ptr<LUT3D> get(const std::string& path) {
        if (path.empty()) return nullptr;
        std::lock_guard<std::mutex> lock(mutex_);
        auto it = cache_.find(path);
        if (it != cache_.end()) {
            return it->second;
        }
        auto lut = std::make_shared<LUT3D>(load_lut(path.c_str()));
        cache_[path] = lut;
        return lut;
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mutex_);
        cache_.clear();
    }

private:
    LutCacheManager() = default;
    std::mutex mutex_;
    std::unordered_map<std::string, std::shared_ptr<LUT3D>> cache_;
};
} // namespace

// --- Log Curves (CPU) ---
float srgb_oetf(float x) {
    if (x <= 0.0f) return 0.0f;
    if (x >= 1.0f) return 1.0f;
    float idxF = x * 4095.0f;
    int idx = static_cast<int>(idxF);
    float frac = idxF - static_cast<float>(idx);
    if (idx >= 4095) return kSrgbLut.table[4095];
    return kSrgbLut.table[idx] * (1.0f - frac) + kSrgbLut.table[idx + 1] * frac;
}

float arri_logc3(float x) {
    const float cut = 0.010591f, a = 5.555556f, b = 0.052272f, c = 0.247190f, d = 0.385537f, e = 5.367655f, f = 0.092809f;
    if (x > cut) return c * log10(a * x + b) + d;
    else return e * x + f;
}
float s_log3(float x) {
    if (x >= 0.01125000f) return (420.0f + log10((x + 0.01f) / (0.18f + 0.01f)) * 261.5f) / 1023.0f;
    else return (x * 171.2102946929f + 95.0f) / 1023.0f;
}
float f_log(float x) {
    const float a = 0.555556f, b = 0.009468f, c = 0.344676f, d = 0.790453f, cut = 0.00089f;
    if (x >= cut) return c * log10(a * x + b) + d;
    else return 8.52f * x + 0.0929f;
}
float f_log2(float x) {
    const float a = 5.555556f, b = 0.064829f, c = 0.245281f, d = 0.384316f, e = 8.799461f, f = 0.092864f, cut = 0.000889f;
    if (x >= cut) return c * log10(a * x + b) + d;
    else return e * x + f;
}
float vlog(float x) {
    const float cut = 0.01f, c = 0.241514f, b = 0.008730f, d = 0.598206f;
    if (x >= cut) return c * log10(x + b) + d;
    else return 5.6f * x + 0.125f;
}
float canon_log2(float x) {
    float xr = std::max(0.0f, x / 0.9f);
    return 0.24136077f * log10(xr * 87.09937546f + 1.0f) + 0.092864125f;
}
float canon_log3(float x) {
    float xr = std::max(0.0f, x / 0.9f);
    if (xr <= 0.014f) return 1.9754798f * xr + 0.12512219f;
    else return 0.36726845f * log10(xr * 14.98325f + 1.0f) + 0.12240537f;
}
float n_log(float x) {
    if (x < 0.328f) return (650.0f * std::pow(std::max(0.0f, x + 0.0075f), 1.0f / 3.0f)) / 1023.0f;
    else return (150.0f * logf(std::max(1e-7f, x)) + 619.0f) / 1023.0f;
}
float d_log(float x) {
    if (x <= 0.0078f) return 6.025f * x + 0.0929f;
    else return log10(x * 0.9892f + 0.0108f) * 0.256663f + 0.584555f;
}
float log3g10(float x) {
    const float a = 0.224282f, b = 155.975327f, c = 0.01f;
    if (x >= 0.0f) return a * log10(x * b + 1.0f) + c;
    else return -a * log10(-x * b + 1.0f) + c;
}
float apply_log(float x, int type) {
    // Note: Log curves handle x < 0 usually by clipping or linear extension.
    // We clamp slightly above 0 if needed, but linear extension is better for noise.
    // RED Log3G10 (type 12) has a symmetric reflection curve for negative values.
    // Use a robust check that also handles NaN (NaN > 0 is false)
    if (type != 12) {
        x = (x > 0.0f) ? x : 0.0f;
    }

    switch (type) {
        case 1: return arri_logc3(x);
        case 2: return f_log(x);
        case 3:
        case 4: return f_log2(x);
        case 5:
        case 6: return s_log3(x);
        case 7: return vlog(x);
        case 8: return canon_log2(x);
        case 9: return canon_log3(x);
        case 10: return n_log(x);
        case 11: return d_log(x);
        case 12: return log3g10(x);
        default: return srgb_oetf(x);
    }
}

// --- LUT (CPU) ---
LUT3D load_lut(const char* path) {
    LUT3D lut;
    lut.size = 0;
    std::ifstream file(path);
    if (!file.is_open()) return lut;
    char line[2048];
    int lineCount = 0;
    const int maxLines = 1000000;
    while (file.getline(line, sizeof(line)) && ++lineCount < maxLines) {
        if (line[0] == '\0' || line[0] == '#') continue;
        std::string lineStr(line);
        if (lineStr.find("LUT_3D_SIZE") != std::string::npos) {
            std::stringstream ss(lineStr); std::string temp; ss >> temp >> lut.size;
            if (lut.size > 0 && lut.size <= 64) {
                lut.data.reserve(lut.size * lut.size * lut.size);
            } else {
                lut.size = 0;
                return lut;
            }
            continue;
        }
        std::stringstream ss(lineStr); float r, g, b;
        if (ss >> r >> g >> b) lut.data.push_back({r, g, b});
    }
    if (lut.size > 0 && lut.data.size() != (size_t)(lut.size * lut.size * lut.size)) {
        LOGE("LUT size mismatch: expected %d^3=%zu, got %zu", lut.size, (size_t)(lut.size * lut.size * lut.size), lut.data.size());
        lut.size = 0;
        lut.data.clear();
    }
    return lut;
}

std::shared_ptr<LUT3D> get_cached_lut(const char* path) {
    if (!path || path[0] == '\0') return nullptr;
    return LutCacheManager::instance().get(path);
}

void clear_lut_cache() {
    LutCacheManager::instance().clear();
}

Vec3 apply_lut(const LUT3D& lut, Vec3 color) {
    if (lut.size <= 0 || lut.data.empty()) return color;
    float scale = static_cast<float>(lut.size - 1);

    // Robust clamping that handles NaN
    auto clamp01 = [](float v) {
        if (!(v > 0.0f)) return 0.0f;
        if (v > 1.0f) return 1.0f;
        return v;
    };

    float r = clamp01(color.r) * scale;
    float g = clamp01(color.g) * scale;
    float b = clamp01(color.b) * scale;
    int r0 = (int)r; int r1 = std::min(r0 + 1, lut.size - 1);
    int g0 = (int)g; int g1 = std::min(g0 + 1, lut.size - 1);
    int b0 = (int)b; int b1 = std::min(b0 + 1, lut.size - 1);
    float dr = r - r0; float dg = g - g0; float db = b - b0;

    const int stride_y = lut.size;
    const int stride_z = lut.size * lut.size;
    const int z0_offset = b0 * stride_z;
    const int z1_offset = b1 * stride_z;
    const int y0_z0 = g0 * stride_y + z0_offset;
    const int y1_z0 = g1 * stride_y + z0_offset;
    const int y0_z1 = g0 * stride_y + z1_offset;
    const int y1_z1 = g1 * stride_y + z1_offset;

    const Vec3& c000 = lut.data[r0 + y0_z0];
    const Vec3& c100 = lut.data[r1 + y0_z0];
    const Vec3& c010 = lut.data[r0 + y1_z0];
    const Vec3& c110 = lut.data[r1 + y1_z0];
    const Vec3& c001 = lut.data[r0 + y0_z1];
    const Vec3& c101 = lut.data[r1 + y0_z1];
    const Vec3& c011 = lut.data[r0 + y1_z1];
    const Vec3& c111 = lut.data[r1 + y1_z1];

    const float omt_dr = 1.0f - dr;
    const float omt_dg = 1.0f - dg;
    const float omt_db = 1.0f - db;

    Vec3 c00 = { c000.r * omt_dr + c100.r * dr, c000.g * omt_dr + c100.g * dr, c000.b * omt_dr + c100.b * dr };
    Vec3 c10 = { c010.r * omt_dr + c110.r * dr, c010.g * omt_dr + c110.g * dr, c010.b * omt_dr + c110.b * dr };
    Vec3 c01 = { c001.r * omt_dr + c101.r * dr, c001.g * omt_dr + c101.g * dr, c001.b * omt_dr + c101.b * dr };
    Vec3 c11 = { c011.r * omt_dr + c111.r * dr, c011.g * omt_dr + c111.g * dr, c011.b * omt_dr + c111.b * dr };
    Vec3 c0 = { c00.r * omt_dg + c10.r * dg, c00.g * omt_dg + c10.g * dg, c00.b * omt_dg + c10.b * dg };
    Vec3 c1 = { c01.r * omt_dg + c11.r * dg, c01.g * omt_dg + c11.g * dg, c01.b * omt_dg + c11.b * dg };
    return { c0.r * omt_db + c1.r * db, c0.g * omt_db + c1.g * db, c0.b * omt_db + c1.b * db };
}

namespace {

struct AdaptiveEdgeComp {
    bool enabled = false;
    float lumaEdgeGain = 1.0f;
    std::array<float, 3> chromaEdgeGain{1.0f, 1.0f, 1.0f};
    float centerX = 0.0f;
    float centerY = 0.0f;
    float invMaxRadius = 1.0f;
};

constexpr float kCenterRegionRadius = 0.30f;
constexpr float kEdgeRegionStartRadius = 0.72f;
constexpr float kLumaDropThreshold = 0.95f;
constexpr float kGreenShiftThreshold = 1.03f;
constexpr float kCompStrength = 0.75f;
constexpr float kMinLumaEdgeGain = 1.0f;
constexpr float kMaxLumaEdgeGain = 1.35f;
constexpr float kMinChromaGain = 0.85f;
constexpr float kMaxChromaGain = 1.25f;
constexpr int kAnalysisStep = 8;

constexpr float kRec709LinearLumaR = 0.2126f;
constexpr float kRec709LinearLumaG = 0.7152f;
constexpr float kRec709LinearLumaB = 0.0722f;

constexpr float kBlendStartRadius = 0.55f;
constexpr float kBlendEndRadius = 1.0f;

inline float safe_div(float a, float b) {
    return (b > 1e-6f) ? (a / b) : 1.0f;
}
inline float clamp01(float v) {
    if (!(v > 0.0f)) return 0.0f;
    if (v > 1.0f) return 1.0f;
    return v;
}

std::string build_debug_stage_path(const char* basePath, const char* stageSuffix) {
    if (!basePath || !stageSuffix) return {};
    std::string p(basePath);
    size_t slash = p.find_last_of("/");
    size_t dot = p.find_last_of('.');
    if (dot == std::string::npos || (slash != std::string::npos && dot < slash)) {
        dot = p.size();
    }
    return p.substr(0, dot) + stageSuffix + ".jpg";
}


AdaptiveEdgeComp calculate_adaptive_edge_comp(const unsigned short* /*planarData*/, int /*stride_x*/, int /*stride_y*/, int /*stride_c*/, int width, int height) {
    AdaptiveEdgeComp edgeComp;
    const float cx = 0.5f * (width - 1);
    const float cy = 0.5f * (height - 1);
    const float maxRadius = std::sqrt(cx * cx + cy * cy);

    edgeComp.centerX = cx;
    edgeComp.centerY = cy;
    edgeComp.invMaxRadius = (maxRadius > 1e-6f) ? (1.0f / maxRadius) : 1.0f;

    // Adaptive edge compensation is disabled in favor of sensor-calibrated hardware LensShadingCorrection.
    edgeComp.enabled = false;
    edgeComp.lumaEdgeGain = 1.0f;
    edgeComp.chromaEdgeGain = {1.0f, 1.0f, 1.0f};
    return edgeComp;
}

} // namespace

bool process_and_save_image(
    const unsigned short* planarData,
    int stride_x,
    int stride_y,
    int stride_c,
    const float* lensShadingVec,
    int lensShadingRows,
    int lensShadingCols,
    int width, int height, float gain, int targetLog, const LUT3D& lut,
    float exposure, float contrast, float saturation,
    float highlights, float shadows, float whites, float blacks,
    const char* jpgPath, const char* tiffPath, const ImageMetadata* metadata, int sourceColorSpace,
    const float* ccm, const float* wb, int orientation, unsigned char* out_rgb_buffer,
    int out_width, int out_height,
    bool isPreview, int downsampleFactor, float zoomFactor, bool mirror,
    bool enableMemoryColor,
    int colorEngineMode,
    bool faithfulHighlights,
    int outJpgFd,
    int64_t* outColorPipeMs,
    int64_t* outJpegEncodeMs,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    float physicalZoomFactor,
    const float* filmParams,
    int filmParamsCount
) {
    auto colorPipeStart = std::chrono::high_resolution_clock::now();
    LOGD("process_and_save_image: %dx%d, gain=%.2f, log=%d, lut=%d, jpg=%s, tiff=%s, preview=%d, ds=%d, zoom=%.2f, mirror=%d, memColor=%d, engineMode=%d, faithful=%d, distMode=%d",
         width, height, gain, targetLog, lut.size, jpgPath ? jpgPath : "null", tiffPath ? tiffPath : "null", isPreview, downsampleFactor, zoomFactor, mirror, enableMemoryColor, colorEngineMode, faithfulHighlights, distortionMode);
    int outW = width / downsampleFactor, outH = height / downsampleFactor;
    bool swapDims = (orientation == 90 || orientation == 270);
    int finalW = swapDims ? outH : outW, finalH = swapDims ? outW : outH;
    Matrix3x3 effective_CCM = {0}; if (sourceColorSpace == 1 && ccm) std::copy(ccm, ccm + 9, effective_CCM.m);
    thread_local std::vector<unsigned short> tls_processedImage; 
    thread_local std::vector<unsigned char> tls_previewRgb8;
    thread_local std::vector<unsigned char> tls_rgb8;

    AdaptiveEdgeComp edgeComp = calculate_adaptive_edge_comp(planarData, stride_x, stride_y, stride_c, width, height);

    // Debug stage split output (A/B/C):
    const bool enableStageDebug = false;
    std::string debugBasePath = jpgPath ? std::string(jpgPath) : std::string();
    std::string debugPathA = enableStageDebug ? build_debug_stage_path(debugBasePath.c_str(), "_debug_A_linear") : std::string();
    std::string debugPathB = enableStageDebug ? build_debug_stage_path(debugBasePath.c_str(), "_debug_B_matrix") : std::string();
    std::string debugPathC = enableStageDebug ? build_debug_stage_path(debugBasePath.c_str(), "_debug_C_log") : std::string();

    thread_local std::vector<unsigned char> tls_debugA8;
    thread_local std::vector<unsigned char> tls_debugB8;
    thread_local std::vector<unsigned char> tls_debugC8;
    
    std::vector<unsigned short>& processedImage = tls_processedImage;
    std::vector<unsigned char>& previewRgb8 = tls_previewRgb8;
    std::vector<unsigned char>& rgb8 = tls_rgb8;
    std::vector<unsigned char>& debugA8 = tls_debugA8;
    std::vector<unsigned char>& debugB8 = tls_debugB8;
    std::vector<unsigned char>& debugC8 = tls_debugC8;

    const bool hasLsc = (lensShadingVec != nullptr && lensShadingRows > 0 && lensShadingCols > 0);
    if (hasLsc) {
        edgeComp.enabled = false;
    }
    auto lsc_idx = [&](int ch, int row, int col) -> int {
        return ch * lensShadingRows * lensShadingCols + row * lensShadingCols + col;
    };
    const float exp_gain = std::pow(2.0f, exposure);

    struct LscWeight { int idx0, idx1; float w0, w1; };
    std::vector<LscWeight> lscX, lscY;
    if (hasLsc) {
        const float effZoom = (zoomFactor > 1.001f) ? zoomFactor : 1.0f;
        const float effPhys = (physicalZoomFactor > 1.001f) ? physicalZoomFactor : 1.0f;
        const float lscScale = (effPhys > effZoom + 1e-4f) ? (effZoom / effPhys) : 1.0f;

        lscX.resize(width); lscY.resize(height);
        for(int x=0; x<width; x++) {
            float ux = (width > 1) ? ((float)x / (float)(width - 1)) : 0.0f;
            float uxMapped = std::clamp(0.5f + (ux - 0.5f) * lscScale, 0.0f, 1.0f);
            float fx = uxMapped * (lensShadingCols - 1);
            lscX[x].idx0 = std::clamp((int)std::floor(fx), 0, lensShadingCols - 1);
            lscX[x].idx1 = std::min(lscX[x].idx0 + 1, lensShadingCols - 1);
            lscX[x].w1 = fx - lscX[x].idx0;
            lscX[x].w0 = 1.0f - lscX[x].w1;
        }
        for(int y=0; y<height; y++) {
            float uy = (height > 1) ? ((float)y / (float)(height - 1)) : 0.0f;
            float uyMapped = std::clamp(0.5f + (uy - 0.5f) * lscScale, 0.0f, 1.0f);
            float fy = uyMapped * (lensShadingRows - 1);
            lscY[y].idx0 = std::clamp((int)std::floor(fy), 0, lensShadingRows - 1);
            lscY[y].idx1 = std::min(lscY[y].idx0 + 1, lensShadingRows - 1);
            lscY[y].w1 = fy - lscY[y].idx0;
            lscY[y].w0 = 1.0f - lscY[y].w1;
        }
    }

    auto process_linear_rgb = [&](float r, float g, float b, int x, int y, Vec3* stageA, Vec3* stageB, Vec3* stageC) -> Vec3 {
        x = std::max(0, std::min(x, width - 1));
        y = std::max(0, std::min(y, height - 1));

        // Highlight handling: detect sensor saturation BEFORE Lens Shading Correction
        // so corner LSC gains (1.8x-3.5x) do not falsely trigger blown-highlight neutralization.
        constexpr float kSensorWhiteLevel = 65535.0f * 0.98f;
        bool sensorBlown = (std::max({r, g, b}) >= kSensorWhiteLevel);

        // Lens Shading Correction in sensor linear space
        if (hasLsc) {
            const auto& lx = lscX[x];
            const auto& ly = lscY[y];
            auto sample_ch = [&](int ch) {
                float v00 = lensShadingVec[lsc_idx(ch, ly.idx0, lx.idx0)];
                float v01 = lensShadingVec[lsc_idx(ch, ly.idx0, lx.idx1)];
                float v10 = lensShadingVec[lsc_idx(ch, ly.idx1, lx.idx0)];
                float v11 = lensShadingVec[lsc_idx(ch, ly.idx1, lx.idx1)];
                return (v00 * lx.w0 + v01 * lx.w1) * ly.w0 + (v10 * lx.w0 + v11 * lx.w1) * ly.w1;
            };
            r *= sample_ch(0);
            g *= 0.5f * (sample_ch(1) + sample_ch(2));
            b *= sample_ch(3);
        }

        // 1. Apply White Balance (no premature 65535 clamp, matching GPU pipeline)
        if (wb) {
            r *= wb[0];
            g *= wb[1];
            b *= wb[3];
        }

        // Neutralize sensor-saturated pixels after white balance so saturated channels
        // map to clean neutral gray through the white-point-preserving CCM.
        if (sensorBlown) {
            float max_wb = std::max({r, g, b});
            r = max_wb;
            g = max_wb;
            b = max_wb;
        }
        
        float norm_r = (r / 65535.0f) * gain * exp_gain;
        float norm_g = (g / 65535.0f) * gain * exp_gain;
        float norm_b = (b / 65535.0f) * gain * exp_gain;

        if (edgeComp.enabled) {
            const float nx = (x - edgeComp.centerX) * edgeComp.invMaxRadius;
            const float ny = (y - edgeComp.centerY) * edgeComp.invMaxRadius;
            float r = std::sqrt(nx * nx + ny * ny);

            // Smooth radial blend: start near 55% radius and fully applied at edges.
            float t = std::clamp((r - kBlendStartRadius) / (kBlendEndRadius - kBlendStartRadius), 0.0f, 1.0f);
            t = t * t * (3.0f - 2.0f * t); // smoothstep

            float lumaGain = 1.0f + (edgeComp.lumaEdgeGain - 1.0f) * t;
            float rGain = (1.0f + (edgeComp.chromaEdgeGain[0] - 1.0f) * t) * lumaGain;
            float gGain = (1.0f + (edgeComp.chromaEdgeGain[1] - 1.0f) * t) * lumaGain;
            float bGain = (1.0f + (edgeComp.chromaEdgeGain[2] - 1.0f) * t) * lumaGain;

            norm_r *= rGain;
            norm_g *= gGain;
            norm_b *= bGain;
        }

        Vec3 colorA = {norm_r, norm_g, norm_b};
        if (stageA) *stageA = colorA;

        Vec3 color = colorA;
        if (sourceColorSpace == 1) { if (ccm) color = multiply(effective_CCM, color); color = multiply(M_sRGB_D65_to_XYZ, color); }
        else if (sourceColorSpace == 2) { color = multiply(M_sRGB_D65_to_XYZ, color); }
        else if (sourceColorSpace == 0) { color = multiply(M_ProPhoto_D50_to_XYZ, color); color = multiply(M_Bradford_D50_to_D65, color); }

        switch (targetLog) {
            case 1: color = multiply(M_XYZ_to_AlexaWideGamut_D65, color); break;
            case 2:
            case 3:
            case 4:
            case 8:
            case 9:
            case 10:
            case 11:
            case 12: color = multiply(M_XYZ_to_Rec2020_D65, color); break;
            case 5:
            case 6: color = multiply(M_XYZ_to_SGamut3Cine_D65, color); break;
            case 7: color = multiply(M_XYZ_to_VGamut_D65, color); break;
            default: color = multiply(M_XYZ_to_Rec709_D65, color); break;
        }
        if (stageB) *stageB = color;

        // Natural Multi-Engine Pipeline (when targetLog == 0 and no 3D LUT is attached)
        if (targetLog == 0 && lut.size == 0) {
            switch (colorEngineMode) {
                case COLOR_ENGINE_PBR_NEUTRAL:
                    color = apply_khronos_pbr_neutral(color);
                    break;
                case COLOR_ENGINE_PURE_LUMA:
                    color = apply_natural_filmic(color);
                    break;
                case COLOR_ENGINE_SONY_UCHIMURA:
                    // The signal carries gain * exp_gain (see norm_* above) and the GPU hands the
                    // same product to uDigitalGain, so the shoulder must widen by the total gain.
                    color = apply_sony_uchimura(color, gain * exp_gain);
                    break;
                case COLOR_ENGINE_ACES_FIT:
                default:
                    color = apply_aces_fit(color);
                    break;
            }

            // Subtractive colour density: saturated colours carry optical density in
            // subtractive media, so they read darker and calmer than the digital
            // "everything scales with luminance" behaviour (Helmholtz-Kohlrausch inverse).
            // Applied *after* the tone map so the curve's shoulder shape is untouched, and
            // only to the Sony engine so Mode 0 keeps its 1:1 neutrality contract and Mode 1
            // keeps its own character. kColorDensityReduction is the single tuning constant;
            // it ships at 0.0 until the A/B sweep picks between 0.08 / 0.10 / 0.12.
            if (colorEngineMode == COLOR_ENGINE_SONY_UCHIMURA && kColorDensityReduction > 0.0f) {
                color = apply_subtractive_density(color, kColorDensityReduction);
            }

            // Apply sRGB OETF transfer function
            color.r = srgb_oetf(color.r);
            color.g = srgb_oetf(color.g);
            color.b = srgb_oetf(color.b);
        } else {
            // Standard Log / LUT pipeline
            // When a 3D LUT is attached (lut.size > 0), bypass tone mapping (ACES Fit)
            // and pass the standard Rec.709 signal via sRGB OETF (apply_log type 0) directly
            // into the 3D LUT, avoiding double S-curve tone compression that causes crushed shadows.
            color.r = apply_log(color.r, targetLog);
            color.g = apply_log(color.g, targetLog);
            color.b = apply_log(color.b, targetLog);
        }

        // 2. Contrast & Saturation (Log Space / Gamma Space)
        auto apply_contrast = [&](float v) {
            return std::max(0.0f, (v - 0.5f) * (contrast + 1.0f) + 0.5f);
        };
        color.r = apply_contrast(color.r);
        color.g = apply_contrast(color.g);
        color.b = apply_contrast(color.b);

        float luma = 0.2126f * color.r + 0.7152f * color.g + 0.0722f * color.b;
        color.r = std::max(0.0f, luma + (color.r - luma) * (saturation + 1.0f));
        color.g = std::max(0.0f, luma + (color.g - luma) * (saturation + 1.0f));
        color.b = std::max(0.0f, luma + (color.b - luma) * (saturation + 1.0f));

        // 3. Highlights / Shadows / Whites / Blacks (Log Space)
        if (highlights != 0.0f || shadows != 0.0f || whites != 0.0f || blacks != 0.0f) {
            auto apply_hswb = [&](float v) {
                // Highlights: affecting upper range
                if (highlights != 0.0f) {
                    float cv = std::clamp(v, 0.0f, 1.0f);
                    float weight = cv * cv;
                    v += highlights * weight * 0.2f;
                }
                // Shadows: affecting lower range
                if (shadows != 0.0f) {
                    float sv = 1.0f - std::clamp(v, 0.0f, 1.0f);
                    float weight = sv * sv;
                    v += shadows * weight * 0.2f;
                }
                // Whites: offset upper
                if (whites != 0.0f) {
                    float weight = std::clamp((v - 0.5f) * 2.0f, 0.0f, 1.0f);
                    v += whites * weight * 0.2f;
                }
                // Blacks: offset lower
                if (blacks != 0.0f) {
                    float weight = std::clamp((0.5f - v) * 2.0f, 0.0f, 1.0f);
                    v += blacks * weight * 0.2f;
                }
                return std::max(0.0f, v);
            };
            color.r = apply_hswb(color.r);
            color.g = apply_hswb(color.g);
            color.b = apply_hswb(color.b);
        }

        if (stageC) *stageC = color;

        if (lut.size > 0) color = apply_lut(lut, color);
        return color;
    };

    auto sample_planar_catmull_rom = [&](float sx, float sy, float& outR, float& outG, float& outB) {
        const float px = std::clamp(sx, 0.0f, static_cast<float>(std::max(0, width - 1)));
        const float py = std::clamp(sy, 0.0f, static_cast<float>(std::max(0, height - 1)));
        const int ix = static_cast<int>(std::floor(px));
        const int iy = static_cast<int>(std::floor(py));
        const float fx = px - static_cast<float>(ix);
        const float fy = py - static_cast<float>(iy);

        auto cubicWeights = [](float t, float w[4]) {
            const float t2 = t * t;
            const float t3 = t2 * t;
            w[0] = -0.5f * t + t2 - 0.5f * t3;
            w[1] = 1.0f - 2.5f * t2 + 1.5f * t3;
            w[2] = 0.5f * t + 2.0f * t2 - 1.5f * t3;
            w[3] = -0.5f * t2 + 0.5f * t3;
        };

        float wx[4], wy[4];
        cubicWeights(fx, wx);
        cubicWeights(fy, wy);

        int sxIdx[4];
        for (int i = 0; i < 4; ++i) {
            sxIdx[i] = std::clamp(ix + i - 1, 0, width - 1);
        }

        float sumR = 0.0f, sumG = 0.0f, sumB = 0.0f;
        float minR = 65535.0f, maxR = 0.0f;
        float minG = 65535.0f, maxG = 0.0f;
        float minB = 65535.0f, maxB = 0.0f;

        for (int j = 0; j < 4; ++j) {
            const int cy = std::clamp(iy + j - 1, 0, height - 1);
            const size_t rowOff = static_cast<size_t>(cy) * stride_y;
            float rowR = 0.0f, rowG = 0.0f, rowB = 0.0f;
            for (int i = 0; i < 4; ++i) {
                const size_t baseOff = rowOff + static_cast<size_t>(sxIdx[i]) * stride_x;
                const float rVal = static_cast<float>(planarData[baseOff + 0 * stride_c]);
                const float gVal = static_cast<float>(planarData[baseOff + 1 * stride_c]);
                const float bVal = static_cast<float>(planarData[baseOff + 2 * stride_c]);
                rowR += wx[i] * rVal;
                rowG += wx[i] * gVal;
                rowB += wx[i] * bVal;
                if ((i == 1 || i == 2) && (j == 1 || j == 2)) {
                    minR = std::min(minR, rVal); maxR = std::max(maxR, rVal);
                    minG = std::min(minG, gVal); maxG = std::max(maxG, gVal);
                    minB = std::min(minB, bVal); maxB = std::max(maxB, bVal);
                }
            }
            sumR += wy[j] * rowR;
            sumG += wy[j] * rowG;
            sumB += wy[j] * rowB;
        }
        outR = std::clamp(sumR, minR, maxR);
        outG = std::clamp(sumG, minG, maxG);
        outB = std::clamp(sumB, minB, maxB);
    };

    int cropW = (int)(width / zoomFactor);
    int cropH = (int)(height / zoomFactor);
    int cropX = (width - cropW) / 2;
    int cropY = (height - cropH) / 2;
    const float cropW_f = static_cast<float>(width) / zoomFactor;
    const float cropH_f = static_cast<float>(height) / zoomFactor;
    const float cropX_f = (static_cast<float>(width) - cropW_f) * 0.5f;
    const float cropY_f = (static_cast<float>(height) - cropH_f) * 0.5f;
    const bool useCubicLinearResample = (zoomFactor > 1.001f || distortionMode == 1);

    int finalW_zoomed = swapDims ? (cropH / downsampleFactor) : (cropW / downsampleFactor);
    int finalH_zoomed = swapDims ? (cropW / downsampleFactor) : (cropH / downsampleFactor);

    float distCx = width * 0.5f;
    float distCy = height * 0.5f;
    float distFocalPx = static_cast<float>(std::max(width, height));
    float distK1 = 0.0f, distK2 = 0.0f, distK3 = 0.0f;
    if (intrinsicCalibration) {
        float fx = intrinsicCalibration[0];
        float fy = intrinsicCalibration[1];
        if (fx > 1.0f && fy > 1.0f) distFocalPx = (fx + fy) * 0.5f;
        if (intrinsicCalibration[2] > 0.0f && intrinsicCalibration[3] > 0.0f) {
            distCx = intrinsicCalibration[2];
            distCy = intrinsicCalibration[3];
        }
    } else if (focalLength > 0.0f) {
        distFocalPx = (focalLength / 6.4f) * width;
    }
    if (distortionCoeffs) {
        distK1 = distortionCoeffs[0];
        distK2 = distortionCoeffs[1];
        distK3 = distortionCoeffs[2];
    }

    auto map_backward_coords_f = [&](float inX, float inY, float& outX, float& outY) {
        if (distortionMode == 1 && distFocalPx > 1.0f) {
            float dx = inX - distCx;
            float dy = inY - distCy;
            float ru = std::sqrt(dx * dx + dy * dy) / distFocalPx;
            if (ru > 0.001f) {
                float ru2 = ru * ru;
                float radial = 1.0f + distK1 * ru2 + distK2 * ru2 * ru2 + distK3 * ru2 * ru2 * ru2;
                outX = std::clamp(distCx + dx * radial, 0.0f, static_cast<float>(width - 1));
                outY = std::clamp(distCy + dy * radial, 0.0f, static_cast<float>(height - 1));
                return;
            }
        }
        outX = std::clamp(inX, 0.0f, static_cast<float>(width - 1));
        outY = std::clamp(inY, 0.0f, static_cast<float>(height - 1));
    };

    auto eval_output_pixel = [&](int px, int py, int targetW, int targetH, Vec3* stageA, Vec3* stageB, Vec3* stageC) -> Vec3 {
        int opx = mirror ? (targetW - 1 - px) : px;
        float sampleX_f, sampleY_f;

        if (useCubicLinearResample) {
            float fx = ((float)opx + 0.5f) / (float)targetW * (swapDims ? cropH_f : cropW_f) - 0.5f;
            float fy = ((float)py + 0.5f) / (float)targetH * (swapDims ? cropW_f : cropH_f) - 0.5f;
            float csx, csy;
            if (orientation == 90) { csx = fy; csy = (cropH_f - 1.0f) - fx; }
            else if (orientation == 180) { csx = (cropW_f - 1.0f) - fx; csy = (cropH_f - 1.0f) - fy; }
            else if (orientation == 270) { csx = (cropW_f - 1.0f) - fy; csy = fx; }
            else { csx = fx; csy = fy; }

            map_backward_coords_f(cropX_f + csx, cropY_f + csy, sampleX_f, sampleY_f);
            float linR, linG, linB;
            sample_planar_catmull_rom(sampleX_f, sampleY_f, linR, linG, linB);
            return process_linear_rgb(
                linR, linG, linB,
                static_cast<int>(std::round(sampleX_f)),
                static_cast<int>(std::round(sampleY_f)),
                stageA, stageB, stageC
            );
        }

        float fx = (float)opx / (float)targetW * (swapDims ? cropH : cropW);
        float fy = (float)py / (float)targetH * (swapDims ? cropW : cropH);
        int sx, sy;
        if (orientation == 90) { sx = (int)fy; sy = (cropH - 1) - (int)fx; }
        else if (orientation == 180) { sx = (cropW - 1) - (int)fx; sy = (cropH - 1) - (int)fy; }
        else if (orientation == 270) { sx = (cropW - 1) - (int)fy; sy = (int)fx; }
        else { sx = (int)fx; sy = (int)fy; }

        int sampleX = std::clamp(cropX + sx, 0, width - 1);
        int sampleY = std::clamp(cropY + sy, 0, height - 1);
        size_t r_idx = (size_t)sampleY * stride_y + (size_t)sampleX * stride_x + 0 * stride_c;
        size_t g_idx = (size_t)sampleY * stride_y + (size_t)sampleX * stride_x + 1 * stride_c;
        size_t b_idx = (size_t)sampleY * stride_y + (size_t)sampleX * stride_x + 2 * stride_c;
        return process_linear_rgb(
            static_cast<float>(planarData[r_idx]),
            static_cast<float>(planarData[g_idx]),
            static_cast<float>(planarData[b_idx]),
            sampleX, sampleY, stageA, stageB, stageC
        );
    };

    if (enableStageDebug) {
        size_t n = static_cast<size_t>(finalW_zoomed) * finalH_zoomed * 3;
        debugA8.resize(n);
        debugB8.resize(n);
        debugC8.resize(n);
    }

    int effectiveColorEngineMode = colorEngineMode;
    if (effectiveColorEngineMode == COLOR_ENGINE_C41_FILM && targetLog == 0 && lut.size == 0 &&
        !darkbag::color::isGlobalFilmPackLoaded()) {
        LOGW("COLOR_ENGINE_C41_FILM requested before FilmPack loaded; falling back to Sony Uchimura");
        effectiveColorEngineMode = COLOR_ENGINE_SONY_UCHIMURA;
    }

    if (effectiveColorEngineMode == COLOR_ENGINE_C41_FILM && targetLog == 0 && lut.size == 0) {
        const int renderW = (isPreview && out_rgb_buffer && out_width > 0) ? out_width : finalW_zoomed;
        const int renderH = (isPreview && out_rgb_buffer && out_height > 0) ? out_height : finalH_zoomed;
        const size_t nPix = static_cast<size_t>(renderW) * renderH;
        std::vector<float> rec2020Buf(nPix * 3);
        std::vector<float> srgbBuf(nPix * 3);

        auto sample_linear_rec2020_pixel = [&](int px, int py) -> Vec3 {
            int opx = mirror ? (renderW - 1 - px) : px;
            float r = 0.0f, g = 0.0f, b = 0.0f;
            int sxClamped = 0, syClamped = 0;
            if (useCubicLinearResample) {
                float fx = ((float)opx + 0.5f) / (float)renderW * (swapDims ? cropH_f : cropW_f) - 0.5f;
                float fy = ((float)py + 0.5f) / (float)renderH * (swapDims ? cropW_f : cropH_f) - 0.5f;
                float csx, csy;
                if (orientation == 90) { csx = fy; csy = (cropH_f - 1.0f) - fx; }
                else if (orientation == 180) { csx = (cropW_f - 1.0f) - fx; csy = (cropH_f - 1.0f) - fy; }
                else if (orientation == 270) { csx = (cropW_f - 1.0f) - fy; csy = fx; }
                else { csx = fx; csy = fy; }
                float sampleX_f = 0.0f, sampleY_f = 0.0f;
                map_backward_coords_f(cropX_f + csx, cropY_f + csy, sampleX_f, sampleY_f);
                sample_planar_catmull_rom(sampleX_f, sampleY_f, r, g, b);
                sxClamped = std::clamp(static_cast<int>(std::round(sampleX_f)), 0, width - 1);
                syClamped = std::clamp(static_cast<int>(std::round(sampleY_f)), 0, height - 1);
            } else {
                float fx = (float)opx / (float)renderW * (swapDims ? cropH : cropW);
                float fy = (float)py / (float)renderH * (swapDims ? cropW : cropH);
                int sx, sy;
                if (orientation == 90) { sx = (int)fy; sy = (cropH - 1) - (int)fx; }
                else if (orientation == 180) { sx = (cropW - 1) - (int)fx; sy = (cropH - 1) - (int)fy; }
                else if (orientation == 270) { sx = (cropW - 1) - (int)fy; sy = (int)fx; }
                else { sx = (int)fx; sy = (int)fy; }
                sxClamped = std::clamp(cropX + sx, 0, width - 1);
                syClamped = std::clamp(cropY + sy, 0, height - 1);
                size_t r_idx = (size_t)syClamped * stride_y + (size_t)sxClamped * stride_x + 0 * stride_c;
                size_t g_idx = (size_t)syClamped * stride_y + (size_t)sxClamped * stride_x + 1 * stride_c;
                size_t b_idx = (size_t)syClamped * stride_y + (size_t)sxClamped * stride_x + 2 * stride_c;
                r = static_cast<float>(planarData[r_idx]);
                g = static_cast<float>(planarData[g_idx]);
                b = static_cast<float>(planarData[b_idx]);
            }

            constexpr float kSensorWhiteLevel = 65535.0f * 0.98f;
            bool sensorBlown = (std::max({r, g, b}) >= kSensorWhiteLevel);
            if (hasLsc) {
                const auto& lx = lscX[sxClamped];
                const auto& ly = lscY[syClamped];
                auto sample_ch = [&](int ch) {
                    float v00 = lensShadingVec[lsc_idx(ch, ly.idx0, lx.idx0)];
                    float v01 = lensShadingVec[lsc_idx(ch, ly.idx0, lx.idx1)];
                    float v10 = lensShadingVec[lsc_idx(ch, ly.idx1, lx.idx0)];
                    float v11 = lensShadingVec[lsc_idx(ch, ly.idx1, lx.idx1)];
                    return (v00 * lx.w0 + v01 * lx.w1) * ly.w0 + (v10 * lx.w0 + v11 * lx.w1) * ly.w1;
                };
                r *= sample_ch(0);
                g *= 0.5f * (sample_ch(1) + sample_ch(2));
                b *= sample_ch(3);
            }
            if (wb) {
                r *= wb[0];
                g *= wb[1];
                b *= wb[3];
            }
            if (sensorBlown) {
                float max_wb = std::max({r, g, b});
                r = max_wb; g = max_wb; b = max_wb;
            }
            Vec3 color = {
                (r / 65535.0f) * gain * exp_gain,
                (g / 65535.0f) * gain * exp_gain,
                (b / 65535.0f) * gain * exp_gain
            };
            if (sourceColorSpace == 1) {
                if (ccm) color = multiply(effective_CCM, color);
                color = multiply(M_sRGB_D65_to_XYZ, color);
            } else if (sourceColorSpace == 2) {
                color = multiply(M_sRGB_D65_to_XYZ, color);
            } else if (sourceColorSpace == 0) {
                color = multiply(M_ProPhoto_D50_to_XYZ, color);
                color = multiply(M_Bradford_D50_to_D65, color);
            }
            color = multiply(M_XYZ_to_Rec2020_D65, color);
            return { std::max(0.0f, color.r), std::max(0.0f, color.g), std::max(0.0f, color.b) };
        };

        #pragma omp parallel for
        for (int py = 0; py < renderH; ++py) {
            for (int px = 0; px < renderW; ++px) {
                Vec3 c = sample_linear_rec2020_pixel(px, py);
                size_t idx = (static_cast<size_t>(py) * renderW + px) * 3;
                rec2020Buf[idx + 0] = c.r;
                rec2020Buf[idx + 1] = c.g;
                rec2020Buf[idx + 2] = c.b;
            }
        }

        darkbag::color::FilmRecipeNative recipe = darkbag::color::filmRecipeFromFloatArray(filmParams, filmParamsCount);
        darkbag::color::FilmResolvedState state;
        darkbag::color::resolveFilmState(darkbag::color::globalFilmPack(), recipe, state);
        if (state.recipe.scannerAuto) {
            std::vector<darkbag::color::FilmRgb> samples;
            samples.reserve(32 * 32);
            const int stepX = std::max(1, renderW / 32);
            const int stepY = std::max(1, renderH / 32);
            for (int y = 0; y < renderH; y += stepY) {
                for (int x = 0; x < renderW; x += stepX) {
                    size_t idx = (static_cast<size_t>(y) * renderW + x) * 3;
                    samples.push_back({rec2020Buf[idx + 0], rec2020Buf[idx + 1], rec2020Buf[idx + 2]});
                }
            }
            state.scannerExposureOffsetEv = darkbag::color::computeScannerAutoExposureEv(
                samples.data(), static_cast<int>(samples.size()), state
            );
            state.exposureScale = std::exp2(state.recipe.exposureEv + state.scannerExposureOffsetEv);
        }

        darkbag::color::processFilmImageRec2020(
            rec2020Buf.data(), srgbBuf.data(), renderW, renderH, state, true
        );

        auto apply_post_film_tone = [&](Vec3 col) -> Vec3 {
            if (contrast != 0.0f) {
                col.r = std::max(0.0f, (col.r - 0.5f) * (contrast + 1.0f) + 0.5f);
                col.g = std::max(0.0f, (col.g - 0.5f) * (contrast + 1.0f) + 0.5f);
                col.b = std::max(0.0f, (col.b - 0.5f) * (contrast + 1.0f) + 0.5f);
            }
            if (saturation != 0.0f) {
                float luma = 0.2126f * col.r + 0.7152f * col.g + 0.0722f * col.b;
                col.r = std::max(0.0f, luma + (col.r - luma) * (saturation + 1.0f));
                col.g = std::max(0.0f, luma + (col.g - luma) * (saturation + 1.0f));
                col.b = std::max(0.0f, luma + (col.b - luma) * (saturation + 1.0f));
            }
            if (highlights != 0.0f || shadows != 0.0f || whites != 0.0f || blacks != 0.0f) {
                auto apply_hswb = [&](float v) {
                    if (highlights != 0.0f) { float cv = std::clamp(v, 0.0f, 1.0f); v += highlights * cv * cv * 0.2f; }
                    if (shadows != 0.0f) { float sv = 1.0f - std::clamp(v, 0.0f, 1.0f); v += shadows * sv * sv * 0.2f; }
                    if (whites != 0.0f) { v += whites * std::clamp((v - 0.5f) * 2.0f, 0.0f, 1.0f) * 0.2f; }
                    if (blacks != 0.0f) { v += blacks * std::clamp((0.5f - v) * 2.0f, 0.0f, 1.0f) * 0.2f; }
                    return std::max(0.0f, v);
                };
                col.r = apply_hswb(col.r);
                col.g = apply_hswb(col.g);
                col.b = apply_hswb(col.b);
            }
            return { std::clamp(col.r, 0.0f, 1.0f), std::clamp(col.g, 0.0f, 1.0f), std::clamp(col.b, 0.0f, 1.0f) };
        };

        std::vector<unsigned char>& dstRgb8 = isPreview ? previewRgb8 : rgb8;
        if (tiffPath && !isPreview) {
            processedImage.resize(nPix * 3);
        } else {
            dstRgb8.resize(nPix * 3);
        }
        #pragma omp parallel for
        for (int py = 0; py < renderH; ++py) {
            for (int px = 0; px < renderW; ++px) {
                size_t idx = (static_cast<size_t>(py) * renderW + px) * 3;
                Vec3 c = apply_post_film_tone({srgbBuf[idx + 0], srgbBuf[idx + 1], srgbBuf[idx + 2]});
                float r8_f = c.r * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 0);
                float g8_f = c.g * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 1);
                float b8_f = c.b * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 2);
                unsigned char r8 = (unsigned char)std::clamp(r8_f, 0.0f, 255.0f);
                unsigned char g8 = (unsigned char)std::clamp(g8_f, 0.0f, 255.0f);
                unsigned char b8 = (unsigned char)std::clamp(b8_f, 0.0f, 255.0f);
                if (tiffPath && !isPreview) {
                    processedImage[idx + 0] = (unsigned short)std::clamp(c.r * 65535.0f, 0.0f, 65535.0f);
                    processedImage[idx + 1] = (unsigned short)std::clamp(c.g * 65535.0f, 0.0f, 65535.0f);
                    processedImage[idx + 2] = (unsigned short)std::clamp(c.b * 65535.0f, 0.0f, 65535.0f);
                } else {
                    dstRgb8[idx + 0] = r8;
                    dstRgb8[idx + 1] = g8;
                    dstRgb8[idx + 2] = b8;
                }
                if (out_rgb_buffer) {
                    size_t bIdx = (static_cast<size_t>(py) * renderW + px) * 4;
                    out_rgb_buffer[bIdx + 0] = r8;
                    out_rgb_buffer[bIdx + 1] = g8;
                    out_rgb_buffer[bIdx + 2] = b8;
                    out_rgb_buffer[bIdx + 3] = 255;
                }
            }
        }
        finalW_zoomed = renderW;
        finalH_zoomed = renderH;
    } else if (isPreview) {
        // If a bitmap buffer is provided, prioritize its dimensions.
        // This ensures no out-of-bounds writes even if Kotlin and JNI have different size expectations.
        int renderW = (out_rgb_buffer && out_width > 0) ? out_width : finalW_zoomed;
        int renderH = (out_rgb_buffer && out_height > 0) ? out_height : finalH_zoomed;

        previewRgb8.resize(static_cast<size_t>(renderW) * renderH * 3);
        #pragma omp parallel for
        for (int py = 0; py < renderH; py++) {
            for (int px = 0; px < renderW; px++) {
                Vec3 color = eval_output_pixel(px, py, renderW, renderH, nullptr, nullptr, nullptr);
                size_t outIdx = (static_cast<size_t>(py) * renderW + px) * 3;
                float r8_f = color.r * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 0);
                float g8_f = color.g * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 1);
                float b8_f = color.b * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 2);
                unsigned char r8 = (unsigned char)std::clamp(r8_f, 0.0f, 255.0f);
                unsigned char g8 = (unsigned char)std::clamp(g8_f, 0.0f, 255.0f);
                unsigned char b8 = (unsigned char)std::clamp(b8_f, 0.0f, 255.0f);

                previewRgb8[outIdx + 0] = r8;
                previewRgb8[outIdx + 1] = g8;
                previewRgb8[outIdx + 2] = b8;

                if (out_rgb_buffer) {
                    size_t bIdx = (static_cast<size_t>(py) * renderW + px) * 4;
                    out_rgb_buffer[bIdx+0] = r8;
                    out_rgb_buffer[bIdx+1] = g8;
                    out_rgb_buffer[bIdx+2] = b8;
                    out_rgb_buffer[bIdx+3] = 255;
                }
            }
        }
        // Update dimensions for JPEG writing if we used bitmap dimensions
        finalW_zoomed = renderW;
        finalH_zoomed = renderH;
    } else if (!tiffPath) {
        // High-speed single-pass path: directly render into rgb8 with spatial TPDF dither,
        // avoiding allocating 75MB 16-bit intermediate buffer and a redundant second memory pass.
        rgb8.resize(static_cast<size_t>(finalW_zoomed) * finalH_zoomed * 3);
        #pragma omp parallel for
        for (int py = 0; py < finalH_zoomed; py++) {
            for (int px = 0; px < finalW_zoomed; px++) {
                Vec3 stageA{}, stageB{}, stageC{};
                Vec3 color = eval_output_pixel(px, py, finalW_zoomed, finalH_zoomed,
                                               enableStageDebug ? &stageA : nullptr,
                                               enableStageDebug ? &stageB : nullptr,
                                               enableStageDebug ? &stageC : nullptr);
                size_t outIdx = (static_cast<size_t>(py) * finalW_zoomed + px) * 3;
                float r8_f = color.r * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 0);
                float g8_f = color.g * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 1);
                float b8_f = color.b * 255.0f + 0.5f + spatial_tpdf_dither(px, py, 2);
                unsigned char r8 = (unsigned char)std::clamp(r8_f, 0.0f, 255.0f);
                unsigned char g8 = (unsigned char)std::clamp(g8_f, 0.0f, 255.0f);
                unsigned char b8 = (unsigned char)std::clamp(b8_f, 0.0f, 255.0f);

                rgb8[outIdx + 0] = r8;
                rgb8[outIdx + 1] = g8;
                rgb8[outIdx + 2] = b8;

                if (enableStageDebug) {
                    debugA8[outIdx + 0] = (unsigned char)(clamp01(stageA.r) * 255.0f);
                    debugA8[outIdx + 1] = (unsigned char)(clamp01(stageA.g) * 255.0f);
                    debugA8[outIdx + 2] = (unsigned char)(clamp01(stageA.b) * 255.0f);

                    debugB8[outIdx + 0] = (unsigned char)(clamp01(stageB.r) * 255.0f);
                    debugB8[outIdx + 1] = (unsigned char)(clamp01(stageB.g) * 255.0f);
                    debugB8[outIdx + 2] = (unsigned char)(clamp01(stageB.b) * 255.0f);

                    debugC8[outIdx + 0] = (unsigned char)(clamp01(stageC.r) * 255.0f);
                    debugC8[outIdx + 1] = (unsigned char)(clamp01(stageC.g) * 255.0f);
                    debugC8[outIdx + 2] = (unsigned char)(clamp01(stageC.b) * 255.0f);
                }

                if (out_rgb_buffer) {
                    size_t bIdx = (static_cast<size_t>(py) * finalW_zoomed + px) * 4;
                    out_rgb_buffer[bIdx+0] = r8;
                    out_rgb_buffer[bIdx+1] = g8;
                    out_rgb_buffer[bIdx+2] = b8;
                    out_rgb_buffer[bIdx+3] = 255;
                }
            }
        }
    } else {
        processedImage.resize(static_cast<size_t>(finalW_zoomed) * finalH_zoomed * 3);
        #pragma omp parallel for
        for (int py = 0; py < finalH_zoomed; py++) {
            for (int px = 0; px < finalW_zoomed; px++) {
                Vec3 stageA{}, stageB{}, stageC{};
                Vec3 color = eval_output_pixel(px, py, finalW_zoomed, finalH_zoomed,
                                               enableStageDebug ? &stageA : nullptr,
                                               enableStageDebug ? &stageB : nullptr,
                                               enableStageDebug ? &stageC : nullptr);
                size_t outIdx = (static_cast<size_t>(py) * finalW_zoomed + px) * 3;
                processedImage[outIdx + 0] = (unsigned short)std::max(0.0f, std::min(65535.0f, color.r * 65535.0f));
                processedImage[outIdx + 1] = (unsigned short)std::max(0.0f, std::min(65535.0f, color.g * 65535.0f));
                processedImage[outIdx + 2] = (unsigned short)std::max(0.0f, std::min(65535.0f, color.b * 65535.0f));

                if (enableStageDebug) {
                    debugA8[outIdx + 0] = (unsigned char)(clamp01(stageA.r) * 255.0f);
                    debugA8[outIdx + 1] = (unsigned char)(clamp01(stageA.g) * 255.0f);
                    debugA8[outIdx + 2] = (unsigned char)(clamp01(stageA.b) * 255.0f);

                    debugB8[outIdx + 0] = (unsigned char)(clamp01(stageB.r) * 255.0f);
                    debugB8[outIdx + 1] = (unsigned char)(clamp01(stageB.g) * 255.0f);
                    debugB8[outIdx + 2] = (unsigned char)(clamp01(stageB.b) * 255.0f);

                    debugC8[outIdx + 0] = (unsigned char)(clamp01(stageC.r) * 255.0f);
                    debugC8[outIdx + 1] = (unsigned char)(clamp01(stageC.g) * 255.0f);
                    debugC8[outIdx + 2] = (unsigned char)(clamp01(stageC.b) * 255.0f);
                }

                // Note: out_rgb_buffer is usually for preview only, but we keep it here if needed.
                if (out_rgb_buffer) {
                    size_t bIdx = (static_cast<size_t>(py) * finalW_zoomed + px) * 4;
                    out_rgb_buffer[bIdx+0] = (unsigned char)std::min(255, (processedImage[outIdx+0] + 128) >> 8);
                    out_rgb_buffer[bIdx+1] = (unsigned char)std::min(255, (processedImage[outIdx+1] + 128) >> 8);
                    out_rgb_buffer[bIdx+2] = (unsigned char)std::min(255, (processedImage[outIdx+2] + 128) >> 8);
                    out_rgb_buffer[bIdx+3] = 255;
                }
            }
        }
    }

    if (outColorPipeMs) {
        *outColorPipeMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - colorPipeStart
        ).count();
    }

    bool tiffOk = true;
    if (tiffPath && !isPreview) {
        tiffOk = write_tiff(tiffPath, finalW_zoomed, finalH_zoomed, processedImage.data(), 3, finalW_zoomed*3, 1, metadata);
        if (!tiffOk) LOGE("write_tiff failed for %s", tiffPath);
        else LOGD("Successfully wrote TIFF: %s", tiffPath);
    }

    auto jpegStart = std::chrono::high_resolution_clock::now();
    const int jpegQuality = isPreview ? 78 : 95;
    bool jpgOk = true;
    if (outJpgFd >= 0) {
        LOGD("Direct single-pass writing JPEG to FileDescriptor %d", outJpgFd);
        if (isPreview && !previewRgb8.empty()) {
            jpgOk = write_jpeg_turbo_fd(outJpgFd, finalW_zoomed, finalH_zoomed, TJSAMP_422, previewRgb8.data(), jpegQuality);
        } else if (!tiffPath) {
            jpgOk = write_jpeg_turbo_fd(outJpgFd, finalW_zoomed, finalH_zoomed, TJSAMP_422, rgb8.data(), jpegQuality);
        } else {
            size_t total_pixels = static_cast<size_t>(finalW_zoomed) * finalH_zoomed;
            std::vector<unsigned char> tempRgb8(total_pixels * 3);
            #pragma omp parallel for
            for (int y = 0; y < finalH_zoomed; y++) {
                for (int x = 0; x < finalW_zoomed; x++) {
                    size_t idx = (static_cast<size_t>(y) * finalW_zoomed + x) * 3;
                    tempRgb8[idx + 0] = static_cast<unsigned char>((processedImage[idx + 0] + 128) >> 8);
                    tempRgb8[idx + 1] = static_cast<unsigned char>((processedImage[idx + 1] + 128) >> 8);
                    tempRgb8[idx + 2] = static_cast<unsigned char>((processedImage[idx + 2] + 128) >> 8);
                }
            }
            jpgOk = write_jpeg_turbo_fd(outJpgFd, finalW_zoomed, finalH_zoomed, TJSAMP_422, tempRgb8.data(), jpegQuality);
        }
        if (!jpgOk) LOGE("write_jpeg_turbo_fd failed for fd %d", outJpgFd);
    } else if (jpgPath) {
        if (isPreview && !previewRgb8.empty()) {
            jpgOk = write_jpeg_turbo(jpgPath, finalW_zoomed, finalH_zoomed, TJSAMP_422, previewRgb8.data(), jpegQuality);
        } else if (!tiffPath) {
            jpgOk = write_jpeg_turbo(jpgPath, finalW_zoomed, finalH_zoomed, TJSAMP_422, rgb8.data(), jpegQuality);
        } else {
            jpgOk = write_jpeg(jpgPath, finalW_zoomed, finalH_zoomed, processedImage.data(), 3, finalW_zoomed*3, 1, jpegQuality);
        }
        if (!jpgOk) LOGE("write_jpeg/stbi_write_jpg failed for %s", jpgPath);
        else {
            std::ifstream f(jpgPath, std::ios::binary | std::ios::ate);
            if (f.is_open()) {
                LOGD("Successfully wrote JPEG: %s, size: %lld bytes", jpgPath, (long long)f.tellg());
            } else {
                LOGE("Wrote JPEG but could not verify existence: %s", jpgPath);
            }
        }
    }
    if (enableStageDebug && !debugA8.empty()) {
        bool aOk = write_jpeg_turbo(debugPathA.c_str(), finalW_zoomed, finalH_zoomed, TJSAMP_444, debugA8.data(), 95);
        bool bOk = write_jpeg_turbo(debugPathB.c_str(), finalW_zoomed, finalH_zoomed, TJSAMP_444, debugB8.data(), 95);
        bool cOk = write_jpeg_turbo(debugPathC.c_str(), finalW_zoomed, finalH_zoomed, TJSAMP_444, debugC8.data(), 95);
        LOGD("Stage debug outputs: A=%s (%d), B=%s (%d), C=%s (%d)",
             debugPathA.c_str(), (int)aOk,
             debugPathB.c_str(), (int)bOk,
             debugPathC.c_str(), (int)cOk);
    }

    if (outJpegEncodeMs) {
        *outJpegEncodeMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - jpegStart
        ).count();
    }

    return jpgOk;
}

bool write_tiff(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c, const ImageMetadata* metadata) {
    LOGD("write_tiff: %s, %dx%d", filename, width, height);
    TIFF* tif = TIFFOpen(filename, "w");
    if (!tif) {
        LOGE("Could not open TIFF for writing: %s", filename);
        return false;
    }

    TIFFSetField(tif, TIFFTAG_IMAGEWIDTH, width);
    TIFFSetField(tif, TIFFTAG_IMAGELENGTH, height);
    TIFFSetField(tif, TIFFTAG_BITSPERSAMPLE, 16);
    TIFFSetField(tif, TIFFTAG_SAMPLESPERPIXEL, 3);
    TIFFSetField(tif, TIFFTAG_SAMPLEFORMAT, SAMPLEFORMAT_UINT);
    TIFFSetField(tif, TIFFTAG_PHOTOMETRIC, PHOTOMETRIC_RGB);
    TIFFSetField(tif, TIFFTAG_PLANARCONFIG, PLANARCONFIG_CONTIG);
    TIFFSetField(tif, TIFFTAG_COMPRESSION, COMPRESSION_NONE);
    TIFFSetField(tif, TIFFTAG_ORIENTATION, ORIENTATION_TOPLEFT);

    write_tiff_metadata(tif, metadata);

    std::vector<unsigned short> row(static_cast<size_t>(width) * 3);
    for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
            size_t r_idx = (size_t)y * stride_y + (size_t)x * stride_x + 0 * stride_c;
            size_t g_idx = (size_t)y * stride_y + (size_t)x * stride_x + 1 * stride_c;
            size_t b_idx = (size_t)y * stride_y + (size_t)x * stride_x + 2 * stride_c;
            row[x * 3 + 0] = planarData[r_idx];
            row[x * 3 + 1] = planarData[g_idx];
            row[x * 3 + 2] = planarData[b_idx];
        }
        if (TIFFWriteScanline(tif, (void*)row.data(), y, 0) < 0) {
            LOGE("Error writing TIFF scanline %d", y);
            TIFFClose(tif);
            return false;
        }
    }

    TIFFClose(tif);
    return true;
}

bool write_tiff_rgba8(const char* filename, int width, int height, const unsigned char* data, const ImageMetadata* metadata) {
    LOGD("write_tiff_rgba8: %s, %dx%d", filename, width, height);
    TIFF* tif = TIFFOpen(filename, "w");
    if (!tif) {
        LOGE("Could not open TIFF for writing: %s", filename);
        return false;
    }

    TIFFSetField(tif, TIFFTAG_IMAGEWIDTH, width);
    TIFFSetField(tif, TIFFTAG_IMAGELENGTH, height);
    TIFFSetField(tif, TIFFTAG_BITSPERSAMPLE, 8);
    TIFFSetField(tif, TIFFTAG_SAMPLESPERPIXEL, 3); // Force 3 channels (RGB)
    TIFFSetField(tif, TIFFTAG_SAMPLEFORMAT, SAMPLEFORMAT_UINT);
    TIFFSetField(tif, TIFFTAG_PHOTOMETRIC, PHOTOMETRIC_RGB);
    TIFFSetField(tif, TIFFTAG_PLANARCONFIG, PLANARCONFIG_CONTIG);
    TIFFSetField(tif, TIFFTAG_COMPRESSION, COMPRESSION_NONE);
    TIFFSetField(tif, TIFFTAG_ORIENTATION, ORIENTATION_TOPLEFT);

    write_tiff_metadata(tif, metadata);

    std::vector<unsigned char> row(static_cast<size_t>(width) * 3);
    for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
            row[x * 3 + 0] = data[(static_cast<size_t>(y) * width + x) * 4 + 0];
            row[x * 3 + 1] = data[(static_cast<size_t>(y) * width + x) * 4 + 1];
            row[x * 3 + 2] = data[(static_cast<size_t>(y) * width + x) * 4 + 2];
        }
        if (TIFFWriteScanline(tif, (void*)row.data(), y, 0) < 0) {
            TIFFClose(tif);
            return false;
        }
    }
    TIFFClose(tif);
    return true;
}

bool write_jpeg(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c, int quality) {
    LOGD("write_jpeg: %s, %dx%d", filename, width, height);
    size_t total_pixels = static_cast<size_t>(width) * height;
    thread_local std::vector<unsigned char> tls_rgb8;
    std::vector<unsigned char>& rgb8 = tls_rgb8;
    try {
        rgb8.resize(total_pixels * 3);
    } catch (const std::bad_alloc& e) {
        LOGE("Failed to allocate memory for JPEG conversion: %zu bytes", total_pixels * 3);
        return false;
    }

    #pragma omp parallel for
    for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
            size_t r_idx = (size_t)y * stride_y + (size_t)x * stride_x + 0 * stride_c;
            size_t g_idx = (size_t)y * stride_y + (size_t)x * stride_x + 1 * stride_c;
            size_t b_idx = (size_t)y * stride_y + (size_t)x * stride_x + 2 * stride_c;
            size_t dst_idx = ((size_t)y * width + x) * 3;
            float r_f = static_cast<float>(planarData[r_idx]) * (255.0f / 65535.0f) + 0.5f + spatial_tpdf_dither(x, y, 0);
            float g_f = static_cast<float>(planarData[g_idx]) * (255.0f / 65535.0f) + 0.5f + spatial_tpdf_dither(x, y, 1);
            float b_f = static_cast<float>(planarData[b_idx]) * (255.0f / 65535.0f) + 0.5f + spatial_tpdf_dither(x, y, 2);
            rgb8[dst_idx + 0] = static_cast<unsigned char>(std::clamp(r_f, 0.0f, 255.0f));
            rgb8[dst_idx + 1] = static_cast<unsigned char>(std::clamp(g_f, 0.0f, 255.0f));
            rgb8[dst_idx + 2] = static_cast<unsigned char>(std::clamp(b_f, 0.0f, 255.0f));
        }
    }
    return write_jpeg_turbo(filename, width, height, TJSAMP_422, rgb8.data(), quality);
}

int compute_preview_downsample_factor(int width, int height, int targetLongEdge) {
    if (width <= 0 || height <= 0 || targetLongEdge <= 0) return 1;
    const int longEdge = std::max(width, height);
    return std::max(1, (longEdge + targetLongEdge - 1) / targetLongEdge);
}



static std::vector<unsigned char> make_preview_rgb8(
    const unsigned short* planarData, int stride_x, int stride_y, int stride_c,
    int width,
    int height,
    int targetLongEdge,
    int orientation,
    bool mirror,
    float gain,
    int& outWidth,
    int& outHeight,
    const float* wbVec = nullptr,
    const Matrix3x3* ccmMat = nullptr
) {
    const int longEdge = std::max(width, height);
    const int scale = std::max(1, (longEdge + targetLongEdge - 1) / targetLongEdge);
    const int sampledWidth = std::max(1, width / scale);
    const int sampledHeight = std::max(1, height / scale);
    const bool swapDims = (orientation == 90 || orientation == 270);
    outWidth = swapDims ? sampledHeight : sampledWidth;
    outHeight = swapDims ? sampledWidth : sampledHeight;

    const float wb_r = wbVec ? wbVec[0] : 1.0f;
    const float wb_g = wbVec ? wbVec[1] : 1.0f;
    const float wb_b = wbVec ? wbVec[3] : 1.0f;

    std::vector<unsigned char> preview;
    preview.resize(static_cast<size_t>(outWidth) * outHeight * 3);
    #pragma omp parallel for
    for (int y = 0; y < outHeight; ++y) {
        for (int x = 0; x < outWidth; ++x) {
            int sx = x;
            int sy = y;
            const int opx = mirror ? (outWidth - 1 - x) : x;
            if (orientation == 90) {
                sx = y;
                sy = (outWidth - 1) - opx;
            } else if (orientation == 180) {
                sx = (outWidth - 1) - opx;
                sy = (outHeight - 1) - y;
            } else if (orientation == 270) {
                sx = (outHeight - 1) - y;
                sy = opx;
            } else {
                sx = opx;
            }

            const int srcX = std::min(width - 1, sx * scale);
            const int srcY = std::min(height - 1, sy * scale);
            const size_t r_idx = (size_t)srcY*stride_y + (size_t)srcX*stride_x + 0*stride_c;
            const size_t g_idx = (size_t)srcY*stride_y + (size_t)srcX*stride_x + 1*stride_c;
            const size_t b_idx = (size_t)srcY*stride_y + (size_t)srcX*stride_x + 2*stride_c;
            const size_t dstIdx = (static_cast<size_t>(y) * outWidth + x) * 3;

            float r = static_cast<float>(planarData[r_idx]);
            float g = static_cast<float>(planarData[g_idx]);
            float b = static_cast<float>(planarData[b_idx]);

            Vec3 linear = {
                (r * wb_r / 65535.0f) * gain,
                (g * wb_g / 65535.0f) * gain,
                (b * wb_b / 65535.0f) * gain
            };

            if (ccmMat) {
                linear = multiply(*ccmMat, linear);
            }

            linear = apply_khronos_pbr_neutral(linear);

            preview[dstIdx + 0] = (unsigned char)std::clamp(srgb_oetf(linear.r) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 0), 0.0f, 255.0f);
            preview[dstIdx + 1] = (unsigned char)std::clamp(srgb_oetf(linear.g) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 1), 0.0f, 255.0f);
            preview[dstIdx + 2] = (unsigned char)std::clamp(srgb_oetf(linear.b) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 2), 0.0f, 255.0f);
        }
    }
    return preview;
}

Matrix3x3 inverse_matrix(const Matrix3x3& m) {
    Matrix3x3 inv;
    float det = m.m[0]*(m.m[4]*m.m[8] - m.m[5]*m.m[7]) -
                m.m[1]*(m.m[3]*m.m[8] - m.m[5]*m.m[6]) +
                m.m[2]*(m.m[3]*m.m[7] - m.m[4]*m.m[6]);
    float invdet = (det != 0.0f) ? (1.0f / det) : 1.0f;
    inv.m[0] = (m.m[4]*m.m[8] - m.m[5]*m.m[7]) * invdet;
    inv.m[1] = (m.m[2]*m.m[7] - m.m[1]*m.m[8]) * invdet;
    inv.m[2] = (m.m[1]*m.m[5] - m.m[2]*m.m[4]) * invdet;
    inv.m[3] = (m.m[5]*m.m[6] - m.m[3]*m.m[8]) * invdet;
    inv.m[4] = (m.m[0]*m.m[8] - m.m[2]*m.m[6]) * invdet;
    inv.m[5] = (m.m[2]*m.m[3] - m.m[0]*m.m[5]) * invdet;
    inv.m[6] = (m.m[3]*m.m[7] - m.m[4]*m.m[6]) * invdet;
    inv.m[7] = (m.m[1]*m.m[6] - m.m[0]*m.m[7]) * invdet;
    inv.m[8] = (m.m[0]*m.m[4] - m.m[1]*m.m[3]) * invdet;
    return inv;
}

std::vector<unsigned char> make_bayer_preview_rgb8(
    const unsigned short* bayerData, int stride_x, int stride_y,
    int width,
    int height,
    int cfaPattern,
    int targetLongEdge,
    int orientation,
    bool mirror,
    float gain,
    int& outWidth,
    int& outHeight,
    const float* wbVec,
    const Matrix3x3* ccmMat,
    const float* blackLevelPattern,
    int whiteLevel
) {
    const int longEdge = std::max(width, height);
    const int baseScale = std::max(1, (longEdge + targetLongEdge - 1) / targetLongEdge);
    // Align scale to an even factor >= 2 so each sample step maps to a 2x2 Bayer quad
    const int bayerScale = std::max(2, ((baseScale + 1) / 2) * 2);

    const int sampledWidth = std::max(1, width / bayerScale);
    const int sampledHeight = std::max(1, height / bayerScale);
    const bool swapDims = (orientation == 90 || orientation == 270);
    outWidth = swapDims ? sampledHeight : sampledWidth;
    outHeight = swapDims ? sampledWidth : sampledHeight;

    const float wb_r = wbVec ? wbVec[0] : 1.0f;
    const float wb_g0 = (wbVec && wbVec[1] > 0.0f) ? wbVec[1] : 1.0f;
    const float wb_g1 = (wbVec && wbVec[2] > 0.0f) ? wbVec[2] : wb_g0;
    const float wb_g = 0.5f * (wb_g0 + wb_g1);
    const float wb_b = wbVec ? wbVec[3] : 1.0f;

    float bl00 = blackLevelPattern ? blackLevelPattern[0] : 64.0f;
    float bl10 = blackLevelPattern ? blackLevelPattern[1] : 64.0f;
    float bl01 = blackLevelPattern ? blackLevelPattern[2] : 64.0f;
    float bl11 = blackLevelPattern ? blackLevelPattern[3] : 64.0f;
    if (bl00 <= 0.0f && bl10 <= 0.0f && bl01 <= 0.0f && bl11 <= 0.0f) {
        bl00 = 64.0f; bl10 = 64.0f; bl01 = 64.0f; bl11 = 64.0f;
    }

    const float wl = (whiteLevel > 0) ? (float)whiteLevel : 65535.0f;
    const float norm00 = 1.0f / std::max(1.0f, wl - bl00);
    const float norm10 = 1.0f / std::max(1.0f, wl - bl10);
    const float norm01 = 1.0f / std::max(1.0f, wl - bl01);
    const float norm11 = 1.0f / std::max(1.0f, wl - bl11);

    std::vector<unsigned char> preview;
    preview.resize(static_cast<size_t>(outWidth) * outHeight * 3);

    #pragma omp parallel for
    for (int y = 0; y < outHeight; ++y) {
        for (int x = 0; x < outWidth; ++x) {
            int sx = x;
            int sy = y;
            const int opx = mirror ? (outWidth - 1 - x) : x;
            if (orientation == 90) {
                sx = y;
                sy = (outWidth - 1) - opx;
            } else if (orientation == 180) {
                sx = (outWidth - 1) - opx;
                sy = (outHeight - 1) - y;
            } else if (orientation == 270) {
                sx = (outHeight - 1) - y;
                sy = opx;
            } else {
                sx = opx;
            }

            const int srcX = std::max(0, std::min(width - 2, (sx * bayerScale) & ~1));
            const int srcY = std::max(0, std::min(height - 2, (sy * bayerScale) & ~1));

            float p00 = static_cast<float>(bayerData[(size_t)srcY * stride_y + (size_t)srcX * stride_x]);
            float p10 = static_cast<float>(bayerData[(size_t)srcY * stride_y + (size_t)(srcX + 1) * stride_x]);
            float p01 = static_cast<float>(bayerData[(size_t)(srcY + 1) * stride_y + (size_t)srcX * stride_x]);
            float p11 = static_cast<float>(bayerData[(size_t)(srcY + 1) * stride_y + (size_t)(srcX + 1) * stride_x]);

            float c00 = std::max(0.0f, p00 - bl00) * norm00;
            float c10 = std::max(0.0f, p10 - bl10) * norm10;
            float c01 = std::max(0.0f, p01 - bl01) * norm01;
            float c11 = std::max(0.0f, p11 - bl11) * norm11;

            float r = 0.0f, g = 0.0f, b = 0.0f;
            switch (cfaPattern) {
                case 0: // RGGB: (0,0)=R, (1,0)=Gr, (0,1)=Gb, (1,1)=B
                    r = c00;
                    g = 0.5f * (c10 + c01);
                    b = c11;
                    break;
                case 1: // GRBG: (0,0)=Gr, (1,0)=R, (0,1)=B, (1,1)=Gb
                    r = c10;
                    g = 0.5f * (c00 + c11);
                    b = c01;
                    break;
                case 2: // GBRG: (0,0)=Gb, (1,0)=B, (0,1)=R, (1,1)=Gr
                    r = c01;
                    g = 0.5f * (c00 + c11);
                    b = c10;
                    break;
                case 3: // BGGR: (0,0)=B, (1,0)=Gb, (0,1)=Gr, (1,1)=R
                    r = c11;
                    g = 0.5f * (c10 + c01);
                    b = c00;
                    break;
                default: // Default RGGB
                    r = c00;
                    g = 0.5f * (c10 + c01);
                    b = c11;
                    break;
            }

            Vec3 linear = {
                (r * wb_r) * gain,
                (g * wb_g) * gain,
                (b * wb_b) * gain
            };

            if (ccmMat) {
                linear = multiply(*ccmMat, linear);
            }

            linear = apply_khronos_pbr_neutral(linear);

            const size_t dstIdx = (static_cast<size_t>(y) * outWidth + x) * 3;
            preview[dstIdx + 0] = (unsigned char)std::clamp(srgb_oetf(linear.r) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 0), 0.0f, 255.0f);
            preview[dstIdx + 1] = (unsigned char)std::clamp(srgb_oetf(linear.g) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 1), 0.0f, 255.0f);
            preview[dstIdx + 2] = (unsigned char)std::clamp(srgb_oetf(linear.b) * 255.0f + 0.5f + spatial_tpdf_dither(x, y, 2), 0.0f, 255.0f);
        }
    }

    return preview;
}

static inline uint32_t swap_u32(uint32_t val) {
    return ((val & 0xFF000000) >> 24) |
           ((val & 0x00FF0000) >> 8)  |
           ((val & 0x0000FF00) << 8)  |
           ((val & 0x000000FF) << 24);
}

static inline uint64_t swap_u64(uint64_t val) {
    return ((val & 0xFF00000000000000ULL) >> 56) |
           ((val & 0x00FF000000000000ULL) >> 40) |
           ((val & 0x0000FF0000000000ULL) >> 24) |
           ((val & 0x000000FF00000000ULL) >> 8)  |
           ((val & 0x00000000FF000000ULL) << 8)  |
           ((val & 0x0000000000FF0000ULL) << 24) |
           ((val & 0x000000000000FF00ULL) << 40) |
           ((val & 0x00000000000000FFULL) << 56);
}

static inline uint32_t swap_f32(float val) {
    uint32_t u = 0;
    memcpy(&u, &val, 4);
    return swap_u32(u);
}

static inline uint64_t swap_f64(double val) {
    uint64_t u = 0;
    memcpy(&u, &val, 8);
    return swap_u64(u);
}

static std::vector<uint8_t> build_dng_gainmap_opcodes(
    const float* lensShadingMap,
    int rows,
    int cols,
    int imageWidth,
    int imageHeight,
    int cfaPattern
) {
    if (!lensShadingMap || rows <= 1 || cols <= 1) return {};

    const uint32_t numOpcodes = 4;
    const uint32_t pointsCount = static_cast<uint32_t>(rows * cols);
    const uint32_t mapDataBytes = pointsCount * 4;
    const uint32_t paramBytes = 40 + 32 + 4 + mapDataBytes;
    const uint32_t opcodeTotalBytes = 16 + paramBytes;
    const uint32_t totalBufferSize = 4 + numOpcodes * opcodeTotalBytes;

    std::vector<uint8_t> buf(totalBufferSize, 0);
    uint8_t* ptr = buf.data();

    uint32_t numOpsBe = swap_u32(numOpcodes);
    memcpy(ptr, &numOpsBe, 4);
    ptr += 4;

    const double mapSpacingV = 1.0 / static_cast<double>(rows - 1);
    const double mapSpacingH = 1.0 / static_cast<double>(cols - 1);

    for (int ch = 0; ch < 4; ++ch) {
        uint32_t top = 0, left = 0;
        switch(cfaPattern) {
            case 0: // RGGB
                if (ch == 0) { top = 0; left = 0; }
                else if (ch == 1) { top = 0; left = 1; }
                else if (ch == 2) { top = 1; left = 0; }
                else { top = 1; left = 1; }
                break;
            case 1: // GRBG
                if (ch == 0) { top = 0; left = 1; }
                else if (ch == 1) { top = 0; left = 0; }
                else if (ch == 2) { top = 1; left = 1; }
                else { top = 1; left = 0; }
                break;
            case 2: // GBRG
                if (ch == 0) { top = 1; left = 0; }
                else if (ch == 1) { top = 0; left = 0; }
                else if (ch == 2) { top = 1; left = 1; }
                else { top = 0; left = 1; }
                break;
            case 3: // BGGR
                if (ch == 0) { top = 1; left = 1; }      // Red
                else if (ch == 1) { top = 0; left = 1; } // Green_even (Gr)
                else if (ch == 2) { top = 1; left = 0; } // Green_odd (Gb)
                else { top = 0; left = 0; }               // Blue
                break;
            default:
                if (ch == 0) { top = 0; left = 0; }
                else if (ch == 1) { top = 0; left = 1; }
                else if (ch == 2) { top = 1; left = 0; }
                else { top = 1; left = 1; }
                break;
        }

        uint32_t opId = swap_u32(9); // GainMap
        uint32_t dngVer = swap_u32(0x01030000); // DNG 1.3.0.0
        uint32_t flags = swap_u32(1);
        uint32_t pBytes = swap_u32(paramBytes);

        memcpy(ptr, &opId, 4); ptr += 4;
        memcpy(ptr, &dngVer, 4); ptr += 4;
        memcpy(ptr, &flags, 4); ptr += 4;
        memcpy(ptr, &pBytes, 4); ptr += 4;

        uint32_t pTop = swap_u32(top);
        uint32_t pLeft = swap_u32(left);
        uint32_t pBottom = swap_u32(static_cast<uint32_t>(imageHeight));
        uint32_t pRight = swap_u32(static_cast<uint32_t>(imageWidth));
        uint32_t pPlane = swap_u32(0);
        uint32_t pPlanes = swap_u32(1);
        uint32_t pRowPitch = swap_u32(2);
        uint32_t pColPitch = swap_u32(2);
        uint32_t pPointsV = swap_u32(static_cast<uint32_t>(rows));
        uint32_t pPointsH = swap_u32(static_cast<uint32_t>(cols));

        memcpy(ptr, &pTop, 4); ptr += 4;
        memcpy(ptr, &pLeft, 4); ptr += 4;
        memcpy(ptr, &pBottom, 4); ptr += 4;
        memcpy(ptr, &pRight, 4); ptr += 4;
        memcpy(ptr, &pPlane, 4); ptr += 4;
        memcpy(ptr, &pPlanes, 4); ptr += 4;
        memcpy(ptr, &pRowPitch, 4); ptr += 4;
        memcpy(ptr, &pColPitch, 4); ptr += 4;
        memcpy(ptr, &pPointsV, 4); ptr += 4;
        memcpy(ptr, &pPointsH, 4); ptr += 4;

        uint64_t pSpacingV = swap_f64(mapSpacingV);
        uint64_t pSpacingH = swap_f64(mapSpacingH);
        uint64_t pOriginV = swap_f64(0.0);
        uint64_t pOriginH = swap_f64(0.0);

        memcpy(ptr, &pSpacingV, 8); ptr += 8;
        memcpy(ptr, &pSpacingH, 8); ptr += 8;
        memcpy(ptr, &pOriginV, 8); ptr += 8;
        memcpy(ptr, &pOriginH, 8); ptr += 8;

        uint32_t pMapPlanes = swap_u32(1);
        memcpy(ptr, &pMapPlanes, 4); ptr += 4;

        const float* chMap = lensShadingMap + (static_cast<size_t>(ch) * pointsCount);
        for (uint32_t i = 0; i < pointsCount; ++i) {
            uint32_t gVal = swap_f32(chMap[i]);
            memcpy(ptr, &gVal, 4);
            ptr += 4;
        }
    }

    return buf;
}

bool parse_dng_gainmap_opcodes(
    const uint8_t* data,
    size_t len,
    std::vector<float>& outMap,
    int& outRows,
    int& outCols,
    int cfaPattern
) {
    if (!data || len < 4) return false;
    uint32_t numOpcodes = 0;
    memcpy(&numOpcodes, data, 4);
    numOpcodes = swap_u32(numOpcodes);
    if (numOpcodes == 0 || numOpcodes > 16) return false;

    size_t offset = 4;
    outRows = 0;
    outCols = 0;

    for (uint32_t op = 0; op < numOpcodes; ++op) {
        if (offset + 16 > len) return false;
        uint32_t opId = 0, dngVer = 0, flags = 0, pBytes = 0;
        memcpy(&opId, data + offset, 4); opId = swap_u32(opId);
        memcpy(&dngVer, data + offset + 4, 4); dngVer = swap_u32(dngVer);
        memcpy(&flags, data + offset + 8, 4); flags = swap_u32(flags);
        memcpy(&pBytes, data + offset + 12, 4); pBytes = swap_u32(pBytes);
        offset += 16;

        if (offset + pBytes > len) return false;
        size_t nextOpOffset = offset + pBytes;

        if (opId == 9) { // GainMap
            if (pBytes < 76) { offset = nextOpOffset; continue; }
            uint32_t top = 0, left = 0, bottom = 0, right = 0;
            uint32_t plane = 0, planes = 0, rowPitch = 0, colPitch = 0;
            uint32_t rows = 0, cols = 0;
            memcpy(&top, data + offset, 4); top = swap_u32(top);
            memcpy(&left, data + offset + 4, 4); left = swap_u32(left);
            memcpy(&bottom, data + offset + 8, 4); bottom = swap_u32(bottom);
            memcpy(&right, data + offset + 12, 4); right = swap_u32(right);
            memcpy(&plane, data + offset + 16, 4); plane = swap_u32(plane);
            memcpy(&planes, data + offset + 20, 4); planes = swap_u32(planes);
            memcpy(&rowPitch, data + offset + 24, 4); rowPitch = swap_u32(rowPitch);
            memcpy(&colPitch, data + offset + 28, 4); colPitch = swap_u32(colPitch);
            memcpy(&rows, data + offset + 32, 4); rows = swap_u32(rows);
            memcpy(&cols, data + offset + 36, 4); cols = swap_u32(cols);

            size_t dataOffset = offset + 40 + 32 + 4; // 40 coords + 32 spacing/origin + 4 mapPlanes
            size_t requiredBytes = static_cast<size_t>(rows) * cols * sizeof(float);
            if (dataOffset + requiredBytes > len) { offset = nextOpOffset; continue; }

            if (outRows == 0) {
                outRows = static_cast<int>(rows);
                outCols = static_cast<int>(cols);
                outMap.assign(4 * rows * cols, 1.0f);
            } else if (rows != static_cast<uint32_t>(outRows) || cols != static_cast<uint32_t>(outCols)) {
                offset = nextOpOffset;
                continue;
            }

            int ch = -1;
            switch (cfaPattern) {
                case 0: // RGGB: (0,0)=R, (0,1)=Gr, (1,0)=Gb, (1,1)=B
                    if (top == 0 && left == 0) ch = 0;
                    else if (top == 0 && left == 1) ch = 1;
                    else if (top == 1 && left == 0) ch = 2;
                    else if (top == 1 && left == 1) ch = 3;
                    break;
                case 1: // GRBG: (0,1)=R, (0,0)=Gr, (1,1)=Gb, (1,0)=B
                    if (top == 0 && left == 1) ch = 0;
                    else if (top == 0 && left == 0) ch = 1;
                    else if (top == 1 && left == 1) ch = 2;
                    else if (top == 1 && left == 0) ch = 3;
                    break;
                case 2: // GBRG: (1,0)=R, (0,0)=Gr, (1,1)=Gb, (0,1)=B
                    if (top == 1 && left == 0) ch = 0;
                    else if (top == 0 && left == 0) ch = 1;
                    else if (top == 1 && left == 1) ch = 2;
                    else if (top == 0 && left == 1) ch = 3;
                    break;
                case 3: // BGGR: (1,1)=R, (0,1)=Gr, (1,0)=Gb, (0,0)=B
                    if (top == 1 && left == 1) ch = 0;
                    else if (top == 0 && left == 1) ch = 1;
                    else if (top == 1 && left == 0) ch = 2;
                    else if (top == 0 && left == 0) ch = 3;
                    break;
                default:
                    if (top == 0 && left == 0) ch = 0;
                    else if (top == 0 && left == 1) ch = 1;
                    else if (top == 1 && left == 0) ch = 2;
                    else if (top == 1 && left == 1) ch = 3;
                    break;
            }

            if (ch < 0) ch = static_cast<int>(op % 4);

            for (uint32_t r = 0; r < rows; ++r) {
                for (uint32_t c = 0; c < cols; ++c) {
                    uint32_t valU32 = 0;
                    memcpy(&valU32, data + dataOffset + (r * cols + c) * 4, 4);
                    valU32 = swap_u32(valU32);
                    float gainVal = 1.0f;
                    memcpy(&gainVal, &valU32, 4);
                    outMap[ch * rows * cols + r * cols + c] = gainVal;
                }
            }
        }
        offset = nextOpOffset;
    }
    return (outRows > 1 && outCols > 1 && !outMap.empty());
}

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
) {
    return darkbag::color::compute_render_ccm(
        forwardMatrix1,
        forwardMatrix2,
        colorMatrix1,
        colorMatrix2,
        calibIllum1,
        calibIllum2,
        neutralColorPoint,
        wb,
        outCcm
    );
}

bool parse_dng_warp_opcodes(
    const uint8_t* data,
    size_t len,
    int imageWidth,
    int imageHeight,
    float outCoeffs[5],
    float outIntrinsic[5]
) {
    if (!data || len < 4 || imageWidth <= 0 || imageHeight <= 0 || !outCoeffs || !outIntrinsic) {
        return false;
    }

    uint32_t numOpcodes = 0;
    memcpy(&numOpcodes, data, 4);
    numOpcodes = swap_u32(numOpcodes);
    if (numOpcodes == 0 || numOpcodes > 16) return false;

    size_t offset = 4;
    for (uint32_t op = 0; op < numOpcodes; ++op) {
        if (offset + 16 > len) return false;
        uint32_t opId = 0, dngVer = 0, flags = 0, pBytes = 0;
        memcpy(&opId, data + offset, 4); opId = swap_u32(opId);
        memcpy(&dngVer, data + offset + 4, 4); dngVer = swap_u32(dngVer);
        memcpy(&flags, data + offset + 8, 4); flags = swap_u32(flags);
        memcpy(&pBytes, data + offset + 12, 4); pBytes = swap_u32(pBytes);
        offset += 16;

        if (offset + pBytes > len) return false;
        size_t nextOpOffset = offset + pBytes;

        if (opId == 1) { // WarpRectilinear
            if (pBytes < 4 + 64) {
                offset = nextOpOffset;
                continue;
            }
            uint32_t numPlanes = 0;
            memcpy(&numPlanes, data + offset, 4);
            numPlanes = swap_u32(numPlanes);
            if (numPlanes != 1) {
                // Guard: skip multi-plane chromatic aberration warps
                offset = nextOpOffset;
                continue;
            }

            auto readBeF64 = [&](size_t bytePos) -> double {
                uint64_t raw = 0;
                memcpy(&raw, data + bytePos, 8);
                raw = swap_u64(raw);
                double d = 0.0;
                memcpy(&d, &raw, 8);
                return d;
            };

            const size_t base = offset + 4;
            double kr0 = readBeF64(base + 0);
            double kr1 = readBeF64(base + 8);
            double kr2 = readBeF64(base + 16);
            double kr3 = readBeF64(base + 24);
            double kt0 = readBeF64(base + 32);
            double kt1 = readBeF64(base + 40);
            double normCx = readBeF64(base + 48);
            double normCy = readBeF64(base + 56);

            bool allFinite = std::isfinite(kr0) && std::isfinite(kr1) && std::isfinite(kr2) &&
                             std::isfinite(kr3) && std::isfinite(kt0) && std::isfinite(kt1) &&
                             std::isfinite(normCx) && std::isfinite(normCy);
            if (!allFinite) {
                offset = nextOpOffset;
                continue;
            }

            if (std::abs(kr0 - 1.0) > 0.01 ||
                normCx < 0.2 || normCx > 0.8 ||
                normCy < 0.2 || normCy > 0.8 ||
                std::abs(kr1) >= 2.0 || std::abs(kr2) >= 2.0 || std::abs(kr3) >= 2.0) {
                offset = nextOpOffset;
                continue;
            }

            if (std::abs(kr1) <= 1e-6 && std::abs(kr2) <= 1e-6 && std::abs(kr3) <= 1e-6) {
                return false;
            }

            double cx = normCx * static_cast<double>(imageWidth);
            double cy = normCy * static_cast<double>(imageHeight);
            double d0 = std::hypot(cx, cy);
            double d1 = std::hypot(static_cast<double>(imageWidth) - cx, cy);
            double d2 = std::hypot(cx, static_cast<double>(imageHeight) - cy);
            double d3 = std::hypot(static_cast<double>(imageWidth) - cx, static_cast<double>(imageHeight) - cy);
            double m = std::max({d0, d1, d2, d3});
            if (m <= 1.0) return false;

            outIntrinsic[0] = static_cast<float>(m);
            outIntrinsic[1] = static_cast<float>(m);
            outIntrinsic[2] = static_cast<float>(cx);
            outIntrinsic[3] = static_cast<float>(cy);
            outIntrinsic[4] = 0.0f;

            outCoeffs[0] = static_cast<float>(kr1);
            outCoeffs[1] = static_cast<float>(kr2);
            outCoeffs[2] = static_cast<float>(kr3);
            outCoeffs[3] = static_cast<float>(kt0);
            outCoeffs[4] = static_cast<float>(kt1);
            return true;
        }
        offset = nextOpOffset;
    }
    return false;
}

static std::vector<uint8_t> build_dng_warp_opcodes(
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength,
    int imageWidth,
    int imageHeight
) {
    if (distortionMode == 0 || imageWidth <= 0 || imageHeight <= 0) return {};

    double cx = imageWidth * 0.5;
    double cy = imageHeight * 0.5;
    double f = std::max(imageWidth, imageHeight);

    if (intrinsicCalibration) {
        float fx = intrinsicCalibration[0];
        float fy = intrinsicCalibration[1];
        if (fx > 1.0f && fy > 1.0f) {
            f = (fx + fy) * 0.5;
        }
        if (intrinsicCalibration[2] > 0.0f && intrinsicCalibration[3] > 0.0f) {
            cx = intrinsicCalibration[2];
            cy = intrinsicCalibration[3];
        }
    } else if (focalLength > 0.0f) {
        f = (static_cast<double>(focalLength) / 6.4) * imageWidth;
    }

    if (f <= 1.0) return {};

    double norm_cx = cx / static_cast<double>(imageWidth);
    double norm_cy = cy / static_cast<double>(imageHeight);

    // Compute m: maximum Euclidean distance in pixels from optical center to any corner
    double d0 = std::hypot(cx, cy);
    double d1 = std::hypot(static_cast<double>(imageWidth) - cx, cy);
    double d2 = std::hypot(cx, static_cast<double>(imageHeight) - cy);
    double d3 = std::hypot(static_cast<double>(imageWidth) - cx, static_cast<double>(imageHeight) - cy);
    double m = std::max({d0, d1, d2, d3});
    if (m <= 0.001) return {};

    double mf = m / f;
    double mf2 = mf * mf;
    double mf4 = mf2 * mf2;

    double k0 = 1.0;
    double k1 = 0.0;
    double k2 = 0.0;
    double k3 = 0.0;
    double kt0 = 0.0;
    double kt1 = 0.0;

    if (distortionMode == 1 && distortionCoeffs) {
        // Mode 1 (Polynomial from Camera2 LENS_DISTORTION or custom calibration):
        k1 = static_cast<double>(distortionCoeffs[0]) * mf2;
        k2 = static_cast<double>(distortionCoeffs[1]) * mf4;
        k3 = static_cast<double>(distortionCoeffs[2]) * mf2 * mf4;
        kt0 = static_cast<double>(distortionCoeffs[3]) * mf;
        kt1 = static_cast<double>(distortionCoeffs[4]) * mf;
    } else {
        return {};
    }

    // Binary layout:
    // uint32 numOpcodes = 1; (4 bytes)
    // Opcode header:
    //   uint32 opId = 1; (4 bytes, WarpRectilinear)
    //   uint32 dngVer = 0x01030000; (4 bytes)
    //   uint32 flags = 1; (4 bytes, optional)
    //   uint32 paramBytes = 4 + 64; (4 bytes)
    // Opcode parameters:
    //   uint32 N = 1; (4 bytes)
    //   8 * real64 (64 bytes): kr0, kr1, kr2, kr3, kt0, kt1, cx, cy
    const uint32_t totalBufferSize = 4 + 16 + 4 + 64; // 88 bytes
    std::vector<uint8_t> buf(totalBufferSize, 0);
    uint8_t* ptr = buf.data();

    uint32_t numOpsBe = swap_u32(1);
    memcpy(ptr, &numOpsBe, 4); ptr += 4;

    uint32_t opId = swap_u32(1);
    uint32_t dngVer = swap_u32(0x01030000);
    uint32_t flags = swap_u32(1);
    uint32_t paramBytes = swap_u32(4 + 64);

    memcpy(ptr, &opId, 4); ptr += 4;
    memcpy(ptr, &dngVer, 4); ptr += 4;
    memcpy(ptr, &flags, 4); ptr += 4;
    memcpy(ptr, &paramBytes, 4); ptr += 4;

    uint32_t numPlanes = swap_u32(1);
    memcpy(ptr, &numPlanes, 4); ptr += 4;

    uint64_t pk0 = swap_f64(k0);
    uint64_t pk1 = swap_f64(k1);
    uint64_t pk2 = swap_f64(k2);
    uint64_t pk3 = swap_f64(k3);
    uint64_t pkt0 = swap_f64(kt0);
    uint64_t pkt1 = swap_f64(kt1);
    uint64_t pcx = swap_f64(norm_cx);
    uint64_t pcy = swap_f64(norm_cy);

    memcpy(ptr, &pk0, 8); ptr += 8;
    memcpy(ptr, &pk1, 8); ptr += 8;
    memcpy(ptr, &pk2, 8); ptr += 8;
    memcpy(ptr, &pk3, 8); ptr += 8;
    memcpy(ptr, &pkt0, 8); ptr += 8;
    memcpy(ptr, &pkt1, 8); ptr += 8;
    memcpy(ptr, &pcx, 8); ptr += 8;
    memcpy(ptr, &pcy, 8); ptr += 8;

    return buf;
}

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
    bool mirror,
    float baselineExposure,
    const float* wbVec,
    const float* colorMatrix1,
    const float* colorMatrix2,
    const float* forwardMatrix1,
    const float* forwardMatrix2,
    int calibIllum1,
    int calibIllum2,
    const float* neutralColorPoint,
    int outFd,
    int dngCompressionMode,
    bool isBayer,
    int cfaPattern,
    const float* blackLevelPattern,
    const double* noiseProfile,
    const int* activeArea,
    const float* lensShadingMap,
    int lensShadingRows,
    int lensShadingCols,
    int distortionMode,
    const float* distortionCoeffs,
    const float* intrinsicCalibration,
    float focalLength
) {
    static std::once_flag extender_flag;
    std::call_once(extender_flag, [](){
        TIFFSetTagExtender(DNGTagExtender);
    });

    TIFF* tif = nullptr;
    if (outFd >= 0) {
        int dup_fd = dup(outFd);
        if (dup_fd < 0) {
            LOGE("dup(outFd) failed for DNG writing: %d", outFd);
            return false;
        }
        ftruncate(dup_fd, 0);
        tif = TIFFFdOpen(dup_fd, "DNG_Stream", "w");
        if (!tif) {
            close(dup_fd);
            return false;
        }
    } else if (filename) {
        tif = TIFFOpen(filename, "w");
        if (!tif) return false;
    } else {
        return false;
    }

    if (!planarData) {
        LOGE("write_dng failed: planarData is null");
        if (tif) TIFFClose(tif);
        return false;
    }

    // Pre-encode preview images first to calculate SubIFDs offsets
    const struct PreviewSpec {
        int targetLongEdge;
        const char* description;
    } previewSpecs[] = {
        {1024, "Darkbag Embedded JPEG Preview"},
    };

    Matrix3x3 sensor_to_srgb = {0};
    bool has_sensor_to_srgb = false;
    if (ccm.size() >= 9) {
        sensor_to_srgb = {
            ccm[0], ccm[1], ccm[2],
            ccm[3], ccm[4], ccm[5],
            ccm[6], ccm[7], ccm[8]
        };
        has_sensor_to_srgb = true;
    }

    struct PreEncodedPreview {
        int w, h;
        std::vector<unsigned char> jpegBytes;
        const char* desc;
    };
    std::vector<PreEncodedPreview> encodedPreviews;
    encodedPreviews.reserve(1);

    for (const auto& spec : previewSpecs) {
        int pw = 0, ph = 0;
        std::vector<unsigned char> previewRgb8;
        if (isBayer) {
            previewRgb8 = make_bayer_preview_rgb8(
                planarData, stride_x, stride_y, width, height, cfaPattern, spec.targetLongEdge,
                orientation, mirror, std::pow(2.0f, baselineExposure), pw, ph,
                wbVec, has_sensor_to_srgb ? &sensor_to_srgb : nullptr, blackLevelPattern, whiteLevel
            );
        } else {
            previewRgb8 = make_preview_rgb8(
                planarData, stride_x, stride_y, stride_c, width, height, spec.targetLongEdge,
                orientation, mirror, std::pow(2.0f, baselineExposure), pw, ph,
                wbVec, has_sensor_to_srgb ? &sensor_to_srgb : nullptr
            );
        }
        if (!previewRgb8.empty()) {
            std::vector<unsigned char> jpegPreview = encode_rgb8_jpeg(previewRgb8, pw, ph, 82);
            if (!jpegPreview.empty()) {
                encodedPreviews.push_back({pw, ph, std::move(jpegPreview), spec.description});
            }
        }
    }

    // IFD0 (Main RAW Image) Configuration
    TIFFSetField(tif, TIFFTAG_IMAGEWIDTH, width);
    TIFFSetField(tif, TIFFTAG_IMAGELENGTH, height);
    TIFFSetField(tif, TIFFTAG_BITSPERSAMPLE, 16);

    // Set compression and backward version based on mode:
    // Mode 0: Lossless JPEG (COMPRESSION_JPEG = 7), Mode 1 / Mode 2: Uncompressed (COMPRESSION_NONE = 1)
    // Note: Deflate (COMPRESSION_ADOBE_DEFLATE = 8) is prohibited for 16-bit integer RAW per Adobe DNG specification.
    uint16_t tiffCompression = COMPRESSION_JPEG;
    uint8_t backwardVersion[4] = {1, 1, 0, 0};

    if (dngCompressionMode == 1 || dngCompressionMode == 2) {
        tiffCompression = COMPRESSION_NONE;
        backwardVersion[0] = 1; backwardVersion[1] = 1; backwardVersion[2] = 0; backwardVersion[3] = 0;
    } else {
        // Default Lossless JPEG
        tiffCompression = COMPRESSION_JPEG;
        backwardVersion[0] = 1; backwardVersion[1] = 1; backwardVersion[2] = 0; backwardVersion[3] = 0;
    }

    TIFFSetField(tif, TIFFTAG_COMPRESSION, tiffCompression);

    uint16_t tiffOrientation = 1;
    switch (orientation) {
        case 90: tiffOrientation = mirror ? 5 : 6; break;
        case 180: tiffOrientation = mirror ? 4 : 3; break;
        case 270: tiffOrientation = mirror ? 7 : 8; break;
        default: tiffOrientation = mirror ? 2 : 1; break;
    }
    TIFFSetField(tif, TIFFTAG_ORIENTATION, tiffOrientation);

    if (isBayer) {
        TIFFSetField(tif, TIFFTAG_PHOTOMETRIC, PHOTOMETRIC_CFA);
        TIFFSetField(tif, TIFFTAG_SAMPLESPERPIXEL, 1);
        uint16_t cfa_repeat_dim[2] = {2, 2};
        TIFFSetField(tif, TIFFTAG_CFAREPEATPATTERNDIM, cfa_repeat_dim);
        uint8_t cfa_bytes[4] = {0};
        map_cfa_pattern(cfaPattern, cfa_bytes);
        TIFFSetField(tif, TIFFTAG_CFAPATTERN, 4, cfa_bytes);
        uint16_t bl_repeat_dim[2] = {2, 2};
        TIFFSetField(tif, TIFFTAG_BLACKLEVELREPEATDIM, bl_repeat_dim);
        float bl_vals[4] = {64.0f, 64.0f, 64.0f, 64.0f};
        if (blackLevelPattern) {
            bl_vals[0] = std::max(0.0f, blackLevelPattern[0]);
            bl_vals[1] = std::max(0.0f, blackLevelPattern[1]);
            bl_vals[2] = std::max(0.0f, blackLevelPattern[2]);
            bl_vals[3] = std::max(0.0f, blackLevelPattern[3]);
        }
        if (bl_vals[0] <= 0.0f && bl_vals[1] <= 0.0f && bl_vals[2] <= 0.0f && bl_vals[3] <= 0.0f) {
            bl_vals[0] = 64.0f; bl_vals[1] = 64.0f; bl_vals[2] = 64.0f; bl_vals[3] = 64.0f;
        }
        TIFFSetField(tif, TIFFTAG_BLACKLEVEL, 4, bl_vals);
    } else {
        TIFFSetField(tif, TIFFTAG_PHOTOMETRIC, PHOTOMETRIC_LINEAR_RAW);
        TIFFSetField(tif, TIFFTAG_SAMPLESPERPIXEL, 3);
        float black_level_vals[3] = {0.0f, 0.0f, 0.0f};
        TIFFSetField(tif, TIFFTAG_BLACKLEVEL, 3, black_level_vals);
    }

    float identityCalib[9] = {1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f};
    TIFFSetField(tif, TIFFTAG_CAMERACALIBRATION1, 9, identityCalib);
    TIFFSetField(tif, TIFFTAG_CAMERACALIBRATION2, 9, identityCalib);

    if (activeArea) {
        uint32_t aa[4] = {
            (uint32_t)std::max(0, activeArea[0]), // top
            (uint32_t)std::max(0, activeArea[1]), // left
            (uint32_t)std::max(0, activeArea[2]), // bottom
            (uint32_t)std::max(0, activeArea[3])  // right
        };
        TIFFSetField(tif, TIFFTAG_ACTIVEAREA, aa);

        const float margin = 8.0f;
        float cropOrigin[2] = {0.0f, 0.0f};
        float cropSize[2] = {(float)width, (float)height};
        if (width > 16 && height > 16) {
            cropOrigin[0] = margin;
            cropOrigin[1] = margin;
            cropSize[0] = (float)(width - 16);
            cropSize[1] = (float)(height - 16);
        }
        TIFFSetField(tif, TIFFTAG_DEFAULTCROPORIGIN, cropOrigin);
        TIFFSetField(tif, TIFFTAG_DEFAULTCROPSIZE, cropSize);
    }

    if (noiseProfile) {
        double rgbNoise[6] = {0};
        int r_idx = 0, g0_idx = 1, g1_idx = 2, b_idx = 3;
        switch(cfaPattern) {
            case 0: r_idx=0; g0_idx=1; g1_idx=2; b_idx=3; break; // RGGB
            case 1: g0_idx=0; r_idx=1; b_idx=2; g1_idx=3; break; // GRBG
            case 2: g0_idx=0; b_idx=1; r_idx=2; g1_idx=3; break; // GBRG
            case 3: b_idx=0; g0_idx=1; g1_idx=2; r_idx=3; break; // BGGR
        }
        rgbNoise[0] = noiseProfile[r_idx * 2];
        rgbNoise[1] = noiseProfile[r_idx * 2 + 1];
        if (noiseProfile[g0_idx * 2] >= noiseProfile[g1_idx * 2]) {
            rgbNoise[2] = noiseProfile[g0_idx * 2];
            rgbNoise[3] = noiseProfile[g0_idx * 2 + 1];
        } else {
            rgbNoise[2] = noiseProfile[g1_idx * 2];
            rgbNoise[3] = noiseProfile[g1_idx * 2 + 1];
        }
        rgbNoise[4] = noiseProfile[b_idx * 2];
        rgbNoise[5] = noiseProfile[b_idx * 2 + 1];

        TIFFSetField(tif, TIFFTAG_NOISEPROFILE, (uint16_t)6, rgbNoise);
    }

    if (isBayer && lensShadingMap && lensShadingRows > 1 && lensShadingCols > 1) {
        std::vector<uint8_t> opcodeList = build_dng_gainmap_opcodes(
            lensShadingMap, lensShadingRows, lensShadingCols, width, height, cfaPattern
        );
        if (!opcodeList.empty()) {
            TIFFSetField(tif, TIFFTAG_OPCODELIST2, (uint32_t)opcodeList.size(), opcodeList.data());
            LOGI("write_dng: successfully written OpcodeList2 GainMap (%dx%d, %zu bytes, cfa=%d)",
                 lensShadingCols, lensShadingRows, opcodeList.size(), cfaPattern);
        } else {
            LOGW("write_dng: build_dng_gainmap_opcodes returned empty buffer");
        }
    } else {
        LOGW("write_dng: OpcodeList2 GainMap skipped (isBayer=%d, mapPtr=%p, rows=%d, cols=%d)",
             isBayer, lensShadingMap, lensShadingRows, lensShadingCols);
    }

    if (distortionMode != 0) {
        std::vector<uint8_t> opcodeList3 = build_dng_warp_opcodes(
            distortionMode, distortionCoeffs, intrinsicCalibration, focalLength, width, height
        );
        if (!opcodeList3.empty()) {
            TIFFSetField(tif, TIFFTAG_OPCODELIST3, (uint32_t)opcodeList3.size(), opcodeList3.data());
            LOGI("write_dng: successfully written OpcodeList3 WarpRectilinear (mode=%d, %zu bytes)",
                 distortionMode, opcodeList3.size());
        } else {
            LOGW("write_dng: build_dng_warp_opcodes returned empty buffer (mode=%d)", distortionMode);
        }
    }

    TIFFSetField(tif, TIFFTAG_PLANARCONFIG, PLANARCONFIG_CONTIG);
    TIFFSetField(tif, TIFFTAG_ROWSPERSTRIP, height); // Single strip for raw
    TIFFSetField(tif, TIFFTAG_SUBFILETYPE, 0);

    if (!encodedPreviews.empty()) {
        std::vector<uint64_t> subifd_offsets(encodedPreviews.size(), 0);
        TIFFSetField(tif, TIFFTAG_SUBIFD, static_cast<uint16_t>(subifd_offsets.size()), subifd_offsets.data());
    }

    write_tiff_metadata(tif, &metadata);

    static const uint8_t dng_version[] = {1, 4, 0, 0};
    TIFFSetField(tif, TIFFTAG_DNGVERSION, dng_version);
    TIFFSetField(tif, TIFFTAG_DNGBACKWARDVERSION, backwardVersion);
    TIFFSetField(tif, TIFFTAG_UNIQUECAMERAMODEL, metadata.uniqueCameraModel.c_str());

    uint32_t white_level_val = (uint32_t)whiteLevel;
    if (white_level_val == 0) white_level_val = 65535;
    TIFFSetField(tif, TIFFTAG_WHITELEVEL, 1, &white_level_val);

    float as_shot_neutral[3];
    if (neutralColorPoint != nullptr) {
        as_shot_neutral[0] = neutralColorPoint[0];
        as_shot_neutral[1] = neutralColorPoint[1];
        as_shot_neutral[2] = neutralColorPoint[2];
    } else {
        as_shot_neutral[0] = wbVec ? (1.0f / std::max(1e-4f, wbVec[0])) : 1.0f;
        as_shot_neutral[1] = wbVec ? (1.0f / std::max(1e-4f, wbVec[1])) : 1.0f;
        as_shot_neutral[2] = wbVec ? (1.0f / std::max(1e-4f, wbVec[3])) : 1.0f;
    }
    TIFFSetField(tif, TIFFTAG_ASSHOTNEUTRAL, 3, as_shot_neutral);

    if (colorMatrix1 != nullptr) {
        TIFFSetField(tif, TIFFTAG_COLORMATRIX1, 9, colorMatrix1);
        const float* cm2 = colorMatrix2 ? colorMatrix2 : colorMatrix1;
        TIFFSetField(tif, TIFFTAG_COLORMATRIX2, 9, cm2);
        TIFFSetField(tif, TIFFTAG_CALIBRATIONILLUMINANT1, (uint16_t)calibIllum1);
        TIFFSetField(tif, TIFFTAG_CALIBRATIONILLUMINANT2, (uint16_t)calibIllum2);
        if (forwardMatrix1 != nullptr) {
            TIFFSetField(tif, TIFFTAG_FORWARDMATRIX1, 9, forwardMatrix1);
        }
        if (forwardMatrix2 != nullptr) {
            TIFFSetField(tif, TIFFTAG_FORWARDMATRIX2, 9, forwardMatrix2);
        }
        float analogBalance[3] = {1.0f, 1.0f, 1.0f};
        TIFFSetField(tif, TIFFTAG_ANALOGBALANCE, 3, analogBalance);
    } else {
        Matrix3x3 colorMatrix1Fallback = M_XYZ_to_sRGB_D65;
        if (has_sensor_to_srgb) {
            Matrix3x3 srgb_to_sensor = inverse_matrix(sensor_to_srgb);
            colorMatrix1Fallback = multiply(srgb_to_sensor, M_XYZ_to_sRGB_D65);
        }
        
        for (int r = 0; r < 3; r++) {
            colorMatrix1Fallback.m[r * 3 + 0] *= as_shot_neutral[r];
            colorMatrix1Fallback.m[r * 3 + 1] *= as_shot_neutral[r];
            colorMatrix1Fallback.m[r * 3 + 2] *= as_shot_neutral[r];
        }
        TIFFSetField(tif, TIFFTAG_COLORMATRIX1, 9, colorMatrix1Fallback.m);

        TIFFSetField(tif, TIFFTAG_CALIBRATIONILLUMINANT1, 21);
    }
    float exposureTimeSec = (float)metadata.exposureTime / 1000000000.0f;
    TIFFSetField(tif, TIFFTAG_EXPOSURETIME, exposureTimeSec);
    TIFFSetField(tif, TIFFTAG_FNUMBER, metadata.fNumber);
    TIFFSetField(tif, TIFFTAG_FOCALLENGTH, metadata.focalLength);
    if (metadata.focalLengthIn35mmFilm > 0) {
        TIFFSetField(tif, TIFFTAG_FOCALLENGTHIN35MMFILM, (uint16_t)metadata.focalLengthIn35mmFilm);
    }

    float safeBaselineExposure = std::clamp(baselineExposure, 0.0f, 4.0f);
    TIFFSetField(tif, TIFFTAG_BASELINEEXPOSURE, safeBaselineExposure);

    unsigned short iso_short = (unsigned short)metadata.iso;
    TIFFSetField(tif, TIFFTAG_ISOSPEEDRATINGS, iso_short);

    // Write Main RAW Data based on selected compression mode
    if (dngCompressionMode == 0) {
        // Mode 0: Lossless JPEG 16-bit
        int num_channels = isBayer ? 1 : 3;
        std::vector<unsigned char> ljpegData = encode_lossless_jpeg16(planarData, width, height, stride_x, stride_y, stride_c, num_channels);
        if (ljpegData.empty() || TIFFWriteRawStrip(tif, 0, ljpegData.data(), static_cast<tmsize_t>(ljpegData.size())) < 0) {
            LOGE("Failed to write Lossless JPEG raw strip");
            TIFFClose(tif);
            return false;
        }
    } else {
        // Mode 1 (Adobe Deflate) & Mode 2 (Uncompressed): Scanline writing
        TIFFSetField(tif, TIFFTAG_ROWSPERSTRIP, 64);
        if (isBayer) {
            std::vector<unsigned short> rowBuffer(width);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    rowBuffer[x] = planarData[(size_t)y * stride_y + (size_t)x * stride_x];
                }
                if (TIFFWriteScanline(tif, rowBuffer.data(), y, 0) < 0) {
                    TIFFClose(tif);
                    return false;
                }
            }
        } else {
            std::vector<unsigned short> rowBuffer(width * 3);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                     size_t r_idx = (size_t)y*stride_y + (size_t)x*stride_x + 0*stride_c;
                     size_t g_idx = (size_t)y*stride_y + (size_t)x*stride_x + 1*stride_c;
                     size_t b_idx = (size_t)y*stride_y + (size_t)x*stride_x + 2*stride_c;

                     rowBuffer[x*3+0] = planarData[r_idx];
                     rowBuffer[x*3+1] = planarData[g_idx];
                     rowBuffer[x*3+2] = planarData[b_idx];
                }
                if (TIFFWriteScanline(tif, rowBuffer.data(), y, 0) < 0) {
                    TIFFClose(tif);
                    return false;
                }
            }
        }
    }

    if (!TIFFWriteDirectory(tif)) {
        TIFFClose(tif);
        return false;
    }

    // Write Preview SubIFDs sequentially after IFD0 is committed
    for (const auto& prev : encodedPreviews) {
        TIFFSetField(tif, TIFFTAG_SUBFILETYPE, FILETYPE_REDUCEDIMAGE);
        TIFFSetField(tif, TIFFTAG_IMAGEWIDTH, prev.w);
        TIFFSetField(tif, TIFFTAG_IMAGELENGTH, prev.h);
        TIFFSetField(tif, TIFFTAG_BITSPERSAMPLE, 8);
        TIFFSetField(tif, TIFFTAG_COMPRESSION, COMPRESSION_JPEG);
        TIFFSetField(tif, TIFFTAG_ORIENTATION, ORIENTATION_TOPLEFT);
        TIFFSetField(tif, TIFFTAG_PHOTOMETRIC, PHOTOMETRIC_YCBCR);
        TIFFSetField(tif, TIFFTAG_SAMPLESPERPIXEL, 3);
        TIFFSetField(tif, TIFFTAG_PLANARCONFIG, PLANARCONFIG_CONTIG);
        TIFFSetField(tif, TIFFTAG_ROWSPERSTRIP, prev.h);
        TIFFSetField(tif, TIFFTAG_JPEGCOLORMODE, JPEGCOLORMODE_RGB);
        TIFFSetField(tif, TIFFTAG_MAKE, metadata.make.c_str());
        TIFFSetField(tif, TIFFTAG_MODEL, metadata.model.c_str());
        TIFFSetField(tif, TIFFTAG_SOFTWARE, metadata.software.c_str());
        TIFFSetField(tif, TIFFTAG_IMAGEDESCRIPTION, prev.desc);

        if (TIFFWriteRawStrip(tif, 0, const_cast<unsigned char*>(prev.jpegBytes.data()), static_cast<tmsize_t>(prev.jpegBytes.size())) < 0) {
            TIFFClose(tif);
            return false;
        }

        if (!TIFFWriteDirectory(tif)) {
            TIFFClose(tif);
            return false;
        }
    }

    TIFFClose(tif);
    return true;
}


bool write_bmp(const char* filename, int width, int height, const unsigned short* planarData, int stride_x, int stride_y, int stride_c) {
    std::ofstream file(filename, std::ios::binary);
    if (!file.is_open()) return false;

    size_t padded_width = (static_cast<size_t>(width) * 3 + 3) & (~3);
    size_t size = 54 + padded_width * height;

    unsigned char header[54] = {0};
    header[0] = 'B';
    header[1] = 'M';
    *(int*)&header[2] = static_cast<int>(size);
    *(int*)&header[10] = 54;
    *(int*)&header[14] = 40;
    *(int*)&header[18] = width;
    *(int*)&header[22] = height;
    *(short*)&header[26] = 1;
    *(short*)&header[28] = 24;

    file.write((char*)header, 54);

    std::vector<unsigned char> line(padded_width, 0);
    for (int y = height - 1; y >= 0; y--) {
        for (int x = 0; x < width; x++) {
            size_t r_idx = (size_t)y * stride_y + (size_t)x * stride_x + 0 * stride_c;
            size_t g_idx = (size_t)y * stride_y + (size_t)x * stride_x + 1 * stride_c;
            size_t b_idx = (size_t)y * stride_y + (size_t)x * stride_x + 2 * stride_c;
            line[static_cast<size_t>(x) * 3 + 0] = (unsigned char)std::min(255, (planarData[b_idx] + 128) >> 8);
            line[static_cast<size_t>(x) * 3 + 1] = (unsigned char)std::min(255, (planarData[g_idx] + 128) >> 8);
            line[static_cast<size_t>(x) * 3 + 2] = (unsigned char)std::min(255, (planarData[r_idx] + 128) >> 8);
        }
        file.write((char*)line.data(), padded_width);
    }

    bool result = file.good();
    file.close();
    return result;
}
