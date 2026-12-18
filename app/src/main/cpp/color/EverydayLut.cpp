#include "EverydayLut.h"

#include <cstdint>

// Android's Clang integrated assembler embeds the checked, immutable calibration in
// native-lib. No Context, asset extraction, filesystem lookup or .cube parsing at runtime.
// Calibration attribution: app/src/main/assets/film/CHANGELOG.txt (CC BY-SA 4.0).
asm(".pushsection .rodata.darkbag_everyday,\"a\",%progbits\n"
    ".balign 2\n"
    ".hidden darkbag_everyday_v1\n"
    "darkbag_everyday_v1:\n"
    ".incbin \"" DARKBAG_EVERYDAY_BLOB "\"\n"
    ".popsection\n");

extern "C" const std::uint8_t darkbag_everyday_v1[];

namespace darkbag::color {

std::shared_ptr<LUT3D> everydayLut() {
    // A single thread-safe decode shared by preview, GPU uploads and the CPU fallback.
    static const auto lut = [] {
        auto table = std::make_shared<LUT3D>();
        table->size = kEverydaySize;
        table->data.resize(kEverydaySize * kEverydaySize * kEverydaySize);
        const auto* src = darkbag_everyday_v1;
        const auto readChannel = [&src] {
            const auto code = src[0] | (src[1] << 8);
            src += 2;
            return static_cast<float>(code) * (1.0f / 65535.0f);
        };
        // .cube and OpenGL both store the red lattice coordinate fastest.
        for (auto& node : table->data) {
            node = {readChannel(), readChannel(), readChannel()};
        }
        return table;
    }();
    return lut;
}

} // namespace darkbag::color
