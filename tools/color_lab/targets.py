"""Controlled synthetic Linear Rec.2020 calibration targets for Darkbag Color Lab."""

from __future__ import annotations

import struct
from dataclasses import dataclass
from typing import Dict, List, Tuple

import numpy as np

# Linear sRGB (D65) -> Linear Rec.2020 (D65)
M_SRGB_TO_REC2020 = np.array([
    [0.62740390, 0.32928304, 0.04331307],
    [0.06909729, 0.91954040, 0.01136232],
    [0.01639144, 0.08801331, 0.89559525],
], dtype=np.float32)

# Standard 24-patch ColorChecker (Babylon/BabelColor D65 sRGB values, converted to linear sRGB)
COLORCHECKER_SRGB = np.array([
    # Row 1: Dark Skin, Light Skin, Blue Sky, Foliage, Blue Flower, Bluish Green
    [115, 82, 68], [194, 150, 130], [98, 122, 157], [87, 108, 67], [133, 128, 177], [103, 189, 170],
    # Row 2: Orange, Purplish Blue, Moderate Red, Purple, Yellow Green, Orange Yellow
    [214, 126, 44], [80, 91, 166], [193, 90, 99], [94, 60, 108], [157, 188, 64], [224, 163, 46],
    # Row 3: Blue, Green, Red, Yellow, Magenta, Cyan
    [56, 61, 150], [70, 148, 73], [175, 54, 60], [231, 199, 31], [187, 86, 149], [8, 133, 161],
    # Row 4: White, Neutral 8, Neutral 6.5, Neutral 5, Neutral 3.5, Black
    [243, 243, 242], [200, 200, 200], [160, 160, 160], [122, 122, 121], [85, 85, 85], [52, 52, 52],
], dtype=np.float32) / 255.0

COLORCHECKER_NAMES = [
    "Dark Skin", "Light Skin", "Blue Sky", "Foliage", "Blue Flower", "Bluish Green",
    "Orange", "Purplish Blue", "Moderate Red", "Purple", "Yellow Green", "Orange Yellow",
    "Blue", "Green", "Red", "Yellow", "Magenta", "Cyan",
    "White 9.5", "Neutral 8", "Neutral 6.5", "Neutral 5", "Neutral 3.5", "Black 2",
]

# Extra 6 synthetic skin-tone patches spanning Fitzpatrick I-VI in sRGB
SKIN_TONE_SRGB = np.array([
    [244, 214, 193],
    [224, 178, 148],
    [198, 146, 114],
    [164, 114, 84],
    [125, 82, 58],
    [82, 53, 39],
], dtype=np.float32) / 255.0


def srgb_to_linear(c: np.ndarray) -> np.ndarray:
    return np.where(c <= 0.04045, c / 12.92, np.power(np.clip((c + 0.055) / 1.055, 0.0, 10.0), 2.4)).astype(np.float32)


def linear_srgb_to_rec2020(rgb: np.ndarray) -> np.ndarray:
    return np.einsum("ij,...j->...i", M_SRGB_TO_REC2020, rgb).astype(np.float32)


def write_image_bin(path: str, img_rec2020: np.ndarray) -> None:
    h, w, c = img_rec2020.shape
    assert c == 3
    with open(path, "wb") as f:
        f.write(struct.pack("<ii", w, h))
        f.write(np.ascontiguousarray(img_rec2020, dtype=np.float32).tobytes())


def read_image_bin(path: str) -> np.ndarray:
    with open(path, "rb") as f:
        w, h = struct.unpack("<ii", f.read(8))
        data = np.frombuffer(f.read(w * h * 3 * 4), dtype=np.float32)
    return data.reshape((h, w, 3)).copy()


@dataclass
class PatchRegion:
    name: str
    y0: int
    y1: int
    x0: int
    x1: int
    ref_linear_srgb: np.ndarray


@dataclass
class TargetBundle:
    gray_wedge: np.ndarray
    gray_evs: np.ndarray
    gray_patches: List[PatchRegion]
    colorchecker: np.ndarray
    cc_patches: List[PatchRegion]
    skin_patches: List[PatchRegion]
    flat_gray_bands: Dict[str, np.ndarray]
    halation_target: np.ndarray
    halation_meta: Dict[str, Tuple[int, int, int]]
    gradient_ramp: np.ndarray


def build_all_targets() -> TargetBundle:
    # 1. 21-step gray wedge from -5.0 EV to +5.0 EV (0 EV = 0.18)
    evs = np.linspace(-5.0, 5.0, 21, dtype=np.float32)
    patch_w, patch_h = 32, 64
    gray_img = np.zeros((patch_h, patch_w * len(evs), 3), dtype=np.float32)
    gray_patches: List[PatchRegion] = []
    for idx, ev in enumerate(evs):
        val = float(0.18 * (2.0 ** float(ev)))
        x0, x1 = idx * patch_w, (idx + 1) * patch_w
        gray_img[:, x0:x1, :] = val
        gray_patches.append(PatchRegion(f"{ev:+.1f}EV", 4, patch_h - 4, x0 + 4, x1 - 4, np.array([val, val, val], dtype=np.float32)))

    # 2. ColorChecker (4x6) + 6 Skin Tones (row 5) = 5x6 grid of 48x48 patches
    p = 48
    cc_img = np.zeros((p * 5, p * 6, 3), dtype=np.float32)
    cc_lin_srgb = srgb_to_linear(COLORCHECKER_SRGB)
    cc_rec2020 = linear_srgb_to_rec2020(cc_lin_srgb)
    cc_patches: List[PatchRegion] = []
    for idx in range(24):
        r, c = divmod(idx, 6)
        y0, y1, x0, x1 = r * p, (r + 1) * p, c * p, (c + 1) * p
        cc_img[y0:y1, x0:x1, :] = cc_rec2020[idx]
        cc_patches.append(PatchRegion(COLORCHECKER_NAMES[idx], y0 + 6, y1 - 6, x0 + 6, x1 - 6, cc_lin_srgb[idx]))

    skin_lin_srgb = srgb_to_linear(SKIN_TONE_SRGB)
    skin_rec2020 = linear_srgb_to_rec2020(skin_lin_srgb)
    skin_patches: List[PatchRegion] = []
    for idx in range(6):
        y0, y1, x0, x1 = 4 * p, 5 * p, idx * p, (idx + 1) * p
        cc_img[y0:y1, x0:x1, :] = skin_rec2020[idx]
        skin_patches.append(PatchRegion(f"Skin_{idx+1}", y0 + 6, y1 - 6, x0 + 6, x1 - 6, skin_lin_srgb[idx]))

    # 3. Uniform flat gray fields (256x256) for grain / FFT / color-cast diagnostics
    flat_gray_bands = {
        "dark_045": np.full((256, 256, 3), 0.045, dtype=np.float32),
        "mid_180": np.full((256, 256, 3), 0.180, dtype=np.float32),
        "bright_540": np.full((256, 256, 3), 0.540, dtype=np.float32),
    }

    # 4. Halation target: dark background (0.005) with +5 EV circular hotspot (6.0)
    hal_h, hal_w = 256, 256
    yy, xx = np.mgrid[0:hal_h, 0:hal_w]
    cy, cx, rad = hal_h // 2, hal_w // 2, 24
    dist2 = (yy - cy) ** 2 + (xx - cx) ** 2
    hal_img = np.full((hal_h, hal_w, 3), 0.005, dtype=np.float32)
    hal_img[dist2 <= rad ** 2] = 6.0

    # 5. Smooth 16-bit-like continuous gradient ramp (luminance + hue)
    grad_w, grad_h = 512, 64
    t = np.linspace(0.0, 1.0, grad_w, dtype=np.float32)[None, :]
    grad_img = np.zeros((grad_h, grad_w, 3), dtype=np.float32)
    # Top half: continuous exposure ramp 0.002 .. 2.5
    lum = 0.002 * ((2.5 / 0.002) ** t)
    grad_img[: grad_h // 2, :, :] = lum[:, :, None]
    # Bottom half: smooth hue sweep at 0.25 luminance
    ang = t * 2.0 * np.pi
    hue_srgb = np.stack([
        0.5 + 0.35 * np.cos(ang),
        0.5 + 0.35 * np.cos(ang - 2.0 * np.pi / 3.0),
        0.5 + 0.35 * np.cos(ang + 2.0 * np.pi / 3.0),
    ], axis=-1) * 0.35
    grad_img[grad_h // 2 :, :, :] = linear_srgb_to_rec2020(np.broadcast_to(hue_srgb, (grad_h // 2, grad_w, 3)))

    return TargetBundle(
        gray_wedge=gray_img,
        gray_evs=evs,
        gray_patches=gray_patches,
        colorchecker=cc_img,
        cc_patches=cc_patches,
        skin_patches=skin_patches,
        flat_gray_bands=flat_gray_bands,
        halation_target=hal_img,
        halation_meta={"center": (cy, cx, rad)},
        gradient_ramp=grad_img,
    )
