#include "ColorPipe.h"
#include "color/FilmEngine.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

namespace {

const Matrix3x3 kM_Rec2020_to_XYZ = {
    0.63695805f, 0.14461690f, 0.16888098f,
    0.26270021f, 0.67799807f, 0.05930172f,
    0.00000000f, 0.02807269f, 1.06098506f
};

const Matrix3x3 kM_XYZ_to_Rec709 = {
     3.24096994f, -1.53738318f, -0.49861076f,
    -0.96924364f,  1.87596750f,  0.04155506f,
     0.05563008f, -0.20397696f,  1.05697151f
};

const Matrix3x3 kM_XYZ_to_AWG = {
     1.78906555f, -0.48253386f, -0.20007579f,
    -0.63984866f,  1.39639996f,  0.19443229f,
    -0.04153155f,  0.08233537f,  0.87886848f
};

const Matrix3x3 kM_XYZ_to_SGamut3Cine = {
     1.84677897f, -0.52598612f, -0.21054521f,
    -0.44415326f,  1.25944290f,  0.14939997f,
     0.04085542f,  0.01564089f,  0.86820725f
};

const Matrix3x3 kM_XYZ_to_VGamut = {
     1.59387222f, -0.31417914f, -0.18431177f,
    -0.51815173f,  1.35539124f,  0.12587867f,
     0.01117945f,  0.00319413f,  0.90553536f
};

const Matrix3x3 kM_Rec2020_to_Rec709 = multiply(kM_XYZ_to_Rec709, kM_Rec2020_to_XYZ);

bool readImageBin(const std::string& path, int32_t& w, int32_t& h, std::vector<float>& pixels) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    in.read(reinterpret_cast<char*>(&w), sizeof(int32_t));
    in.read(reinterpret_cast<char*>(&h), sizeof(int32_t));
    if (!in || w <= 0 || h <= 0) return false;
    const size_t count = static_cast<size_t>(w) * static_cast<size_t>(h) * 3;
    pixels.resize(count);
    in.read(reinterpret_cast<char*>(pixels.data()), static_cast<std::streamsize>(count * sizeof(float)));
    return static_cast<bool>(in);
}

bool writeImageBin(const std::string& path, int32_t w, int32_t h, const std::vector<float>& pixels) {
    std::ofstream out(path, std::ios::binary);
    if (!out) return false;
    out.write(reinterpret_cast<const char*>(&w), sizeof(int32_t));
    out.write(reinterpret_cast<const char*>(&h), sizeof(int32_t));
    out.write(reinterpret_cast<const char*>(pixels.data()), static_cast<std::streamsize>(pixels.size() * sizeof(float)));
    return static_cast<bool>(out);
}

void printUsage(const char* argv0) {
    std::cerr << "Usage:\n"
              << "  " << argv0 << " --mode film --pack <pack.bin> --stock <0..5> --paper <0..3> "
              << "--view <0|1> --grain <float> --halation <float> --ev <float> --in <in.bin> --out <out.bin>\n"
              << "  " << argv0 << " --mode standard --engine <0..3> --in <in.bin> --out <out.bin>\n"
              << "  " << argv0 << " --mode log --log <1..12> [--lut <file.cube>] --in <in.bin> --out <out.bin>\n";
}

} // namespace

int main(int argc, char** argv) {
    std::string mode;
    std::string packPath;
    std::string lutPath;
    std::string inPath;
    std::string outPath;
    int stock = 0;
    int paper = 1;
    int view = 0;
    float grain = 1.0f;
    float halation = 1.0f;
    float ev = 0.0f;
    int engine = 2;
    int logType = 0;
    bool spatial = true;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        auto needVal = [&](const char* name) -> std::string {
            if (i + 1 >= argc) {
                std::cerr << "Missing value for " << name << "\n";
                std::exit(2);
            }
            return argv[++i];
        };
        if (arg == "--mode") mode = needVal("--mode");
        else if (arg == "--pack") packPath = needVal("--pack");
        else if (arg == "--lut") lutPath = needVal("--lut");
        else if (arg == "--in") inPath = needVal("--in");
        else if (arg == "--out") outPath = needVal("--out");
        else if (arg == "--stock") stock = std::stoi(needVal("--stock"));
        else if (arg == "--paper") paper = std::stoi(needVal("--paper"));
        else if (arg == "--view") view = std::stoi(needVal("--view"));
        else if (arg == "--grain") grain = std::stof(needVal("--grain"));
        else if (arg == "--halation") halation = std::stof(needVal("--halation"));
        else if (arg == "--ev") ev = std::stof(needVal("--ev"));
        else if (arg == "--engine") engine = std::stoi(needVal("--engine"));
        else if (arg == "--log") logType = std::stoi(needVal("--log"));
        else if (arg == "--no-spatial") spatial = false;
        else {
            std::cerr << "Unknown arg: " << arg << "\n";
            printUsage(argv[0]);
            return 2;
        }
    }

    if (mode.empty() || inPath.empty() || outPath.empty()) {
        printUsage(argv[0]);
        return 2;
    }

    int32_t w = 0, h = 0;
    std::vector<float> input;
    if (!readImageBin(inPath, w, h, input)) {
        std::cerr << "Failed to read input binary: " << inPath << "\n";
        return 1;
    }

    std::vector<float> output(input.size(), 0.0f);
    const size_t numPixels = static_cast<size_t>(w) * static_cast<size_t>(h);

    if (mode == "film") {
        if (packPath.empty()) {
            std::cerr << "--pack is required in film mode\n";
            return 2;
        }
        darkbag::color::FilmPack pack;
        if (!pack.loadFromFile(packPath)) {
            std::cerr << "Failed to load film pack: " << packPath << "\n";
            return 1;
        }
        darkbag::color::FilmRecipeNative recipe;
        recipe.stockIndex = stock;
        recipe.paperIndex = paper;
        recipe.viewMode = view;
        recipe.grainScale = grain;
        recipe.halationScale = halation;
        recipe.exposureEv = ev;

        darkbag::color::FilmResolvedState state;
        if (!darkbag::color::resolveFilmState(pack, recipe, state)) {
            std::cerr << "Failed to resolve film state for stock=" << stock << "\n";
            return 1;
        }
        darkbag::color::processFilmImageRec2020(input.data(), output.data(), w, h, state, spatial);
    } else if (mode == "standard") {
        const float expGain = std::exp2(ev);
        for (size_t i = 0; i < numPixels; ++i) {
            Vec3 rec2020 = {
                input[i * 3 + 0] * expGain,
                input[i * 3 + 1] * expGain,
                input[i * 3 + 2] * expGain
            };
            Vec3 c = multiply(kM_Rec2020_to_Rec709, rec2020);
            c.r = std::max(0.0f, c.r);
            c.g = std::max(0.0f, c.g);
            c.b = std::max(0.0f, c.b);

            Vec3 mapped;
            switch (engine) {
                case COLOR_ENGINE_PBR_NEUTRAL: mapped = apply_khronos_pbr_neutral(c); break;
                case COLOR_ENGINE_PURE_LUMA: mapped = apply_natural_filmic(c); break;
                case COLOR_ENGINE_SONY_UCHIMURA: mapped = apply_sony_uchimura(c, 1.0f); break;
                case COLOR_ENGINE_ACES_FIT: mapped = apply_aces_fit(c); break;
                default: mapped = c; break;
            }
            output[i * 3 + 0] = srgb_oetf(std::clamp(mapped.r, 0.0f, 1.0f));
            output[i * 3 + 1] = srgb_oetf(std::clamp(mapped.g, 0.0f, 1.0f));
            output[i * 3 + 2] = srgb_oetf(std::clamp(mapped.b, 0.0f, 1.0f));
        }
    } else if (mode == "log") {
        LUT3D lut;
        if (!lutPath.empty()) {
            lut = load_lut(lutPath.c_str());
            if (lut.size <= 0) {
                std::cerr << "Failed to load LUT: " << lutPath << "\n";
                return 1;
            }
        }
        Matrix3x3 xyzToTarget = kM_XYZ_to_Rec709;
        bool isRec2020Target = false;
        switch (logType) {
            case 1: xyzToTarget = kM_XYZ_to_AWG; break;
            case 2: case 3: case 4: case 8: case 9: case 10: case 11: case 12:
                isRec2020Target = true;
                break;
            case 5: case 6: xyzToTarget = kM_XYZ_to_SGamut3Cine; break;
            case 7: xyzToTarget = kM_XYZ_to_VGamut; break;
            default: break;
        }
        const Matrix3x3 m = isRec2020Target
            ? Matrix3x3{1, 0, 0, 0, 1, 0, 0, 0, 1}
            : multiply(xyzToTarget, kM_Rec2020_to_XYZ);
        const float expGain = std::exp2(ev);
        for (size_t i = 0; i < numPixels; ++i) {
            Vec3 rec2020 = {
                input[i * 3 + 0] * expGain,
                input[i * 3 + 1] * expGain,
                input[i * 3 + 2] * expGain
            };
            Vec3 c = multiply(m, rec2020);
            Vec3 encoded = {
                apply_log(c.r, logType),
                apply_log(c.g, logType),
                apply_log(c.b, logType)
            };
            if (lut.size > 0) {
                encoded = apply_lut(lut, encoded);
            }
            output[i * 3 + 0] = std::clamp(encoded.r, 0.0f, 1.0f);
            output[i * 3 + 1] = std::clamp(encoded.g, 0.0f, 1.0f);
            output[i * 3 + 2] = std::clamp(encoded.b, 0.0f, 1.0f);
        }
    } else {
        std::cerr << "Unknown mode: " << mode << "\n";
        return 2;
    }

    if (!writeImageBin(outPath, w, h, output)) {
        std::cerr << "Failed to write output binary: " << outPath << "\n";
        return 1;
    }
    return 0;
}
