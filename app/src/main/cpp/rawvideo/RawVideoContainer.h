#pragma once

#include <cstdint>
#include <vector>
#include <string>
#include <fstream>
#include <mutex>

namespace darkbag {
namespace rawvideo {

#pragma pack(push, 1)

constexpr uint64_t RAWVID_MAGIC = 0x4449565741524244ULL; // "DBRAWVID" in little endian
constexpr uint32_t RAWVID_VERSION = 3;
constexpr uint32_t RAWVID_GRADING_FLAG_EXTENDED = 1u << 0;
constexpr uint32_t RAWVID_GRADING_FLAG_COLOR_ENGINE = 1u << 1;
constexpr uint32_t RAWVID_GRADING_FLAG_FILM_RECIPE = 1u << 2;
constexpr uint32_t RAWVID_GRADING_FLAG_WB = 1u << 3;
constexpr uint32_t RAWVID_GRADING_FLAG_HSWB = 1u << 4;
constexpr uint32_t CHUNK_VIDEO_FRAME = 0x4D524656; // "VFRM"
constexpr uint32_t CHUNK_AUDIO_PACKET = 0x4F445541; // "AUDO"
constexpr uint32_t CHUNK_LSC_MAP = 0x504D534C; // "LSMP"
constexpr uint64_t RAWVID_INDEX_MAGIC = 0x5844495741524244ULL; // "DBRAWIDX"
constexpr uint64_t RAWVID_FOOTER_MAGIC = 0x444E455741524244ULL; // "DBRAWEND"

enum class CfaPattern : uint32_t {
    RGGB = 0,
    GRBG = 1,
    GBRG = 2,
    BGGR = 3
};

enum class CompressionType : uint32_t {
    NONE = 0,
    NEON_DPCM_LZ4 = 1
};

struct FileHeader {
    uint64_t magic = RAWVID_MAGIC;
    uint32_t version = RAWVID_VERSION;
    uint32_t headerSize = sizeof(FileHeader);
    uint32_t width = 0;
    uint32_t height = 0;
    uint32_t bitDepth = 10;
    uint32_t cfaPattern = static_cast<uint32_t>(CfaPattern::RGGB);
    float fps = 24.0f;
    uint32_t compressionType = static_cast<uint32_t>(CompressionType::NEON_DPCM_LZ4);
    uint32_t audioSampleRate = 48000;
    uint32_t audioChannels = 1;
    uint32_t audioBitDepth = 16;
    uint32_t whiteLevel = 1023;
    float blackLevel[4] = {64.0f, 64.0f, 64.0f, 64.0f}; // Spatial 2x2 [TL(0,0), TR(1,0), BL(0,1), BR(1,1)]
    float colorMatrix1[9] = {1,0,0, 0,1,0, 0,0,1};
    float colorMatrix2[9] = {1,0,0, 0,1,0, 0,0,1};
    float forwardMatrix1[9] = {1,0,0, 0,1,0, 0,0,1};
    float forwardMatrix2[9] = {1,0,0, 0,1,0, 0,0,1};
    float neutralColorPoint[3] = {1.0f, 1.0f, 1.0f};
    char activeLutName[64] = {0};
    char activeLogName[32] = {0};
    uint32_t frameCount = 0;
    uint64_t indexOffset = 0;
    uint32_t orientation = 0; // 0, 90, 180, 270 degrees
    uint32_t calibrationIlluminant1 = 21; // 21 = D65, 17 = Standard Light A
    uint32_t calibrationIlluminant2 = 17;
    float baselineExposure = 0.0f;
    float exposure = 0.0f;
    float contrast = 0.0f;
    float saturation = 0.0f;
    char make[32] = {0};
    char model[64] = {0};
    uint32_t lscRows = 0;
    uint32_t lscCols = 0;
    uint64_t lscOffset = 0;
    uint32_t gradingFlags = 0;         // 4B: RAWVID_GRADING_FLAG_*
    uint8_t colorEngineMode = 0;       // 1B: 0..3 Standard, 4 Film, 5 Everyday
    uint8_t filmStock = 0;             // 1B: FilmStock index
    uint8_t filmViewMode = 0;          // 1B: 0=Positive, 1=Negative
    uint8_t wbMode = 0;                // 1B: 0=Neutral, 1=Ambience, 2=Manual
    float filmExposureEv = 0.0f;       // 4B
    float highlights = 0.0f;           // 4B
    float shadows = 0.0f;              // 4B
    float whites = 0.0f;               // 4B
    float blacks = 0.0f;               // 4B
    float wbTempOffset = 0.0f;         // 4B
    float wbTintOffset = 0.0f;         // 4B
    float wbManualTempK = 5500.0f;     // 4B
    uint8_t filmGrainScaleU8 = 100;    // 1B (scaled 0..200 for 0.0..2.0)
    uint8_t filmHalationScaleU8 = 100; // 1B (scaled 0..200 for 0.0..2.0)
    uint8_t reserved[6] = {0};         // 6B (total 48B exact)
};
static_assert(sizeof(FileHeader) == 524, "FileHeader size must remain ABI-compatible with v1");

struct VideoFrameHeader {
    uint32_t chunkType = CHUNK_VIDEO_FRAME;
    uint32_t frameIndex = 0;
    uint64_t timestampNs = 0;
    uint64_t exposureTimeNs = 0;
    uint32_t iso = 100;
    float neutralColorPoint[3] = {1.0f, 1.0f, 1.0f};
    uint32_t uncompressedSize = 0;
    uint32_t payloadSize = 0;
    float fNumber = 0.0f;
    float focalLength = 0.0f;
    uint8_t reserved[16] = {0};
};

struct AudioPacketHeader {
    uint32_t chunkType = CHUNK_AUDIO_PACKET;
    uint64_t timestampNs = 0;
    uint32_t sampleCount = 0;
    uint32_t payloadSize = 0;
};

struct FrameIndexEntry {
    uint32_t frameIndex;
    uint64_t fileOffset;
    uint64_t timestampNs;
    uint32_t payloadSize;
    uint32_t uncompressedSize;
};

struct AudioIndexEntry {
    uint64_t fileOffset;
    uint64_t timestampNs;
    uint32_t sampleCount;
    uint32_t payloadSize;
};

#pragma pack(pop)

class RawVideoWriter {
public:
    RawVideoWriter();
    ~RawVideoWriter();

    bool open(const std::string& filePath, const FileHeader& header);
    bool writeVideoFrame(const VideoFrameHeader& frameHeader, const uint8_t* payloadData, size_t payloadSize);
    bool writeAudioPacket(const AudioPacketHeader& audioHeader, const uint8_t* pcmData, size_t pcmSize);
    void setLensShadingMap(const float* data, uint32_t rows, uint32_t cols);
    bool close();

    uint32_t getWrittenFrameCount() const { return frameCount_; }

private:
    std::string filePath_;
    std::ofstream file_;
    FileHeader header_;
    uint32_t frameCount_ = 0;
    std::vector<FrameIndexEntry> frameIndex_;
    std::vector<AudioIndexEntry> audioIndex_;
    std::vector<float> lscMap_;
    uint32_t lscRows_ = 0;
    uint32_t lscCols_ = 0;
    std::mutex writeMutex_;
    bool isOpen_ = false;
};

class RawVideoReader {
public:
    RawVideoReader();
    ~RawVideoReader();

    bool open(const std::string& filePath);
    bool openFd(int fd);
    bool readHeader(FileHeader& outHeader);
    const FileHeader& getHeader() const { return header_; }
    const std::vector<FrameIndexEntry>& getFrameIndex() const { return frameIndex_; }
    const std::vector<AudioIndexEntry>& getAudioIndex() const { return audioIndex_; }
    const std::vector<float>& getLensShadingMap() const { return lscMap_; }
    uint32_t getLscRows() const { return lscRows_; }
    uint32_t getLscCols() const { return lscCols_; }

    bool readVideoFrame(uint32_t frameIndex, VideoFrameHeader& outHeader, std::vector<uint8_t>& outPayload);
    bool readAudioPacket(uint32_t packetIndex, AudioPacketHeader& outHeader, std::vector<uint8_t>& outPcm);

    void close();
    bool isOpen() const { return isOpen_; }

private:
    std::string filePath_;
    std::ifstream file_;
    int fd_ = -1;
    FileHeader header_;
    std::vector<FrameIndexEntry> frameIndex_;
    std::vector<AudioIndexEntry> audioIndex_;
    std::vector<float> lscMap_;
    uint32_t lscRows_ = 0;
    uint32_t lscCols_ = 0;
    std::mutex readMutex_;
    bool isOpen_ = false;
};

} // namespace rawvideo
} // namespace darkbag
