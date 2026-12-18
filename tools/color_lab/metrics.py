"""Objective color, tone, grain FFT, halation, and continuity metrics for Darkbag Color Lab."""

from __future__ import annotations

from typing import Dict, List, Tuple

import numpy as np

from targets import PatchRegion

# sRGB -> CIE XYZ (D65)
M_SRGB_TO_XYZ = np.array([
    [0.4124564, 0.3575761, 0.1804375],
    [0.2126729, 0.7151522, 0.0721750],
    [0.0193339, 0.1191920, 0.9503041],
], dtype=np.float64)

D65_WHITE_XYZ = np.array([0.95047, 1.00000, 1.08883], dtype=np.float64)


def srgb_to_linear(img: np.ndarray) -> np.ndarray:
    c = np.clip(img.astype(np.float64), 0.0, 1.0)
    return np.where(c <= 0.04045, c / 12.92, np.power((c + 0.055) / 1.055, 2.4))


def linear_to_srgb(img: np.ndarray) -> np.ndarray:
    c = np.clip(img.astype(np.float64), 0.0, 1.0)
    return np.where(c <= 0.0031308, 12.92 * c, 1.055 * np.power(c, 1.0 / 2.4) - 0.055)


def linear_srgb_to_lab(rgb: np.ndarray) -> np.ndarray:
    xyz = np.einsum("ij,...j->...i", M_SRGB_TO_XYZ, np.clip(rgb, 0.0, None))
    n = xyz / D65_WHITE_XYZ
    eps = 216.0 / 24389.0
    kappa = 24389.0 / 27.0
    f = np.where(n > eps, np.cbrt(n), (kappa * n + 16.0) / 116.0)
    L = 116.0 * f[..., 1] - 16.0
    a = 500.0 * (f[..., 0] - f[..., 1])
    b = 200.0 * (f[..., 1] - f[..., 2])
    return np.stack([L, a, b], axis=-1)


def srgb_to_lab(srgb: np.ndarray) -> np.ndarray:
    return linear_srgb_to_lab(srgb_to_linear(srgb))


def ciede2000(lab1: np.ndarray, lab2: np.ndarray) -> np.ndarray:
    """Vectorized CIEDE2000 color difference (L*, a*, b* on last axis)."""
    L1, a1, b1 = lab1[..., 0], lab1[..., 1], lab1[..., 2]
    L2, a2, b2 = lab2[..., 0], lab2[..., 1], lab2[..., 2]

    C1 = np.sqrt(a1 * a1 + b1 * b1)
    C2 = np.sqrt(a2 * a2 + b2 * b2)
    Cbar = 0.5 * (C1 + C2)
    Cbar7 = Cbar ** 7
    G = 0.5 * (1.0 - np.sqrt(Cbar7 / (Cbar7 + 25.0 ** 7)))

    a1p = (1.0 + G) * a1
    a2p = (1.0 + G) * a2
    C1p = np.sqrt(a1p * a1p + b1 * b1)
    C2p = np.sqrt(a2p * a2p + b2 * b2)

    h1p = np.degrees(np.arctan2(b1, a1p)) % 360.0
    h2p = np.degrees(np.arctan2(b2, a2p)) % 360.0

    dLp = L2 - L1
    dCp = C2p - C1p
    dhp = np.where(
        (C1p * C2p) == 0.0,
        0.0,
        np.where(np.abs(h2p - h1p) <= 180.0, h2p - h1p, np.where(h2p - h1p > 180.0, h2p - h1p - 360.0, h2p - h1p + 360.0)),
    )
    dHp = 2.0 * np.sqrt(C1p * C2p) * np.sin(np.radians(0.5 * dhp))

    Lbarp = 0.5 * (L1 + L2)
    Cbarp = 0.5 * (C1p + C2p)
    hbarp = np.where(
        (C1p * C2p) == 0.0,
        h1p + h2p,
        np.where(np.abs(h1p - h2p) <= 180.0, 0.5 * (h1p + h2p), np.where((h1p + h2p) < 360.0, 0.5 * (h1p + h2p + 360.0), 0.5 * (h1p + h2p - 360.0))),
    )

    T = (
        1.0
        - 0.17 * np.cos(np.radians(hbarp - 30.0))
        + 0.24 * np.cos(np.radians(2.0 * hbarp))
        + 0.32 * np.cos(np.radians(3.0 * hbarp + 6.0))
        - 0.20 * np.cos(np.radians(4.0 * hbarp - 63.0))
    )
    dtheta = 30.0 * np.exp(-(((hbarp - 275.0) / 25.0) ** 2))
    Cbarp7 = Cbarp ** 7
    RC = 2.0 * np.sqrt(Cbarp7 / (Cbarp7 + 25.0 ** 7))
    SL = 1.0 + (0.015 * ((Lbarp - 50.0) ** 2)) / np.sqrt(20.0 + ((Lbarp - 50.0) ** 2))
    SC = 1.0 + 0.045 * Cbarp
    SH = 1.0 + 0.015 * Cbarp * T
    RT = -np.sin(np.radians(2.0 * dtheta)) * RC

    return np.sqrt((dLp / SL) ** 2 + (dCp / SC) ** 2 + (dHp / SH) ** 2 + RT * (dCp / SC) * (dHp / SH))


def sample_patches(img: np.ndarray, patches: List[PatchRegion]) -> Tuple[np.ndarray, np.ndarray]:
    out_srgb = []
    ref_lin = []
    for p in patches:
        crop = img[p.y0 : p.y1, p.x0 : p.x1, :]
        out_srgb.append(crop.mean(axis=(0, 1)))
        ref_lin.append(p.ref_linear_srgb)
    return np.array(out_srgb, dtype=np.float64), np.array(ref_lin, dtype=np.float64)


def analyze_gray_wedge(gray_out: np.ndarray, evs: np.ndarray, patches: List[PatchRegion], is_mono: bool = False) -> Dict[str, object]:
    means, _ = sample_patches(gray_out, patches)
    labs = srgb_to_lab(means)
    L = labs[:, 0]
    a = labs[:, 1]
    b = labs[:, 2]
    chroma = np.sqrt(a * a + b * b)

    zero_idx = int(np.argmin(np.abs(evs)))
    mid_L = float(L[zero_idx])
    shadow_L = float(L[0])
    highlight_L = float(L[-1])
    monotonic_drops = int(np.sum(np.diff(L) < -0.5))

    # Mid-band (-2 EV .. +2 EV) neutral axis deviation
    mid_mask = (evs >= -2.0) & (evs <= 2.0)
    max_mid_chroma = float(np.max(chroma[mid_mask]))
    max_rgb_spread_mono = float(np.max(np.ptp(means, axis=1))) if is_mono else 0.0

    # Highlight chroma drift (+2.5 .. +5 EV)
    hi_mask = evs >= 2.5
    max_hi_chroma = float(np.max(chroma[hi_mask]))

    return {
        "L": L.tolist(),
        "a": a.tolist(),
        "b": b.tolist(),
        "srgb": means.tolist(),
        "mid_gray_L": mid_L,
        "shadow_floor_L": shadow_L,
        "highlight_ceil_L": highlight_L,
        "monotonic_drops": monotonic_drops,
        "max_mid_chroma": max_mid_chroma,
        "max_hi_chroma": max_hi_chroma,
        "max_mono_rgb_spread": max_rgb_spread_mono,
    }


def analyze_colorchecker(
    cc_out: np.ndarray,
    cc_patches: List[PatchRegion],
    skin_patches: List[PatchRegion],
) -> Dict[str, object]:
    out_srgb, ref_lin = sample_patches(cc_out, cc_patches)
    out_lab = srgb_to_lab(out_srgb)
    ref_lab = linear_srgb_to_lab(ref_lin)
    de00 = ciede2000(ref_lab, out_lab)

    skin_srgb, skin_ref_lin = sample_patches(cc_out, skin_patches)
    skin_lab = srgb_to_lab(skin_srgb)
    skin_ref_lab = linear_srgb_to_lab(skin_ref_lin)
    skin_hue = np.degrees(np.arctan2(skin_lab[:, 2], skin_lab[:, 1])) % 360.0
    skin_de = ciede2000(skin_ref_lab, skin_lab)

    return {
        "cc_srgb": out_srgb.tolist(),
        "cc_lab": out_lab.tolist(),
        "cc_ref_lab": ref_lab.tolist(),
        "mean_de00": float(np.mean(de00)),
        "max_de00": float(np.max(de00)),
        "skin_hue_min": float(np.min(skin_hue)),
        "skin_hue_max": float(np.max(skin_hue)),
        "skin_mean_de00": float(np.mean(skin_de)),
    }


def analyze_grain_and_fft(flat_grain_off: np.ndarray, flat_grain_on: np.ndarray) -> Dict[str, float]:
    luma_off = 0.2126 * flat_grain_off[..., 0] + 0.7152 * flat_grain_off[..., 1] + 0.0722 * flat_grain_off[..., 2]
    luma_on = 0.2126 * flat_grain_on[..., 0] + 0.7152 * flat_grain_on[..., 1] + 0.0722 * flat_grain_on[..., 2]

    mean_drift_255 = float(np.abs(np.mean(luma_on) - np.mean(luma_off)) * 255.0)
    rgb_cast_drift_255 = float(np.max(np.abs(np.mean(flat_grain_on, axis=(0, 1)) - np.mean(flat_grain_off, axis=(0, 1)))) * 255.0)

    resid = (luma_on - np.mean(luma_on)) * 255.0
    resid_std = float(np.std(resid))

    # 2D FFT axial grid power ratio (horizontal + vertical axes excluding DC)
    F = np.fft.fftshift(np.fft.fft2(resid))
    P = np.abs(F) ** 2
    h, w = P.shape
    cy, cx = h // 2, w // 2
    P[cy, cx] = 0.0
    total_power = float(np.sum(P)) + 1e-12
    axial_power = float(np.sum(P[cy - 1 : cy + 2, :]) + np.sum(P[:, cx - 1 : cx + 2]) - np.sum(P[cy - 1 : cy + 2, cx - 1 : cx + 2]))
    axial_ratio = axial_power / total_power

    # Row/col mean variance vs pixel variance ratio (periodic stripe detector)
    row_std = float(np.std(np.mean(resid, axis=1)))
    col_std = float(np.std(np.mean(resid, axis=0)))
    line_corr_ratio = max(row_std, col_std) / (resid_std + 1e-6)

    return {
        "mean_drift_255": mean_drift_255,
        "rgb_cast_drift_255": rgb_cast_drift_255,
        "resid_std_255": resid_std,
        "axial_fft_ratio": axial_ratio,
        "line_corr_ratio": line_corr_ratio,
    }


def analyze_halation(hal_off: np.ndarray, hal_on: np.ndarray, cy: int, cx: int, rad: int) -> Dict[str, float]:
    h, w, _ = hal_on.shape
    yy, xx = np.mgrid[0:h, 0:w]
    dist = np.sqrt((yy - cy) ** 2 + (xx - cx) ** 2)
    annulus = (dist >= rad + 1) & (dist <= rad + 8)
    diff = np.clip(hal_on - hal_off, -1.0, 1.0)
    ring_rgb = diff[annulus].mean(axis=0) * 255.0
    return {
        "ring_r_255": float(ring_rgb[0]),
        "ring_g_255": float(ring_rgb[1]),
        "ring_b_255": float(ring_rgb[2]),
        "peak_diff_255": float(np.max(np.abs(diff)) * 255.0),
    }


def analyze_gradient(grad_out: np.ndarray) -> Dict[str, float]:
    nan_inf_count = int(np.sum(~np.isfinite(grad_out)))
    clean = np.nan_to_num(grad_out, nan=0.0, posinf=1.0, neginf=0.0)
    dx = np.abs(np.diff(clean, axis=1))
    max_step = float(np.max(dx))
    p99_step = float(np.percentile(dx, 99.0))
    return {
        "nan_inf_count": nan_inf_count,
        "max_step": max_step,
        "p99_step": p99_step,
    }


def analyze_negative_view(gray_pos: np.ndarray, gray_neg: np.ndarray, patches: List[PatchRegion], is_mono: bool) -> Dict[str, float]:
    pos_means, _ = sample_patches(gray_pos, patches)
    neg_means, _ = sample_patches(gray_neg, patches)
    neg_luma = 0.2126 * neg_means[:, 0] + 0.7152 * neg_means[:, 1] + 0.0722 * neg_means[:, 2]
    # Negative should invert tone: shadows brighter than highlights
    tone_inverted = bool(neg_luma[2] > neg_luma[-3])
    # C-41 color negative orange base mask: unexposed base (step 0) has R > G > B
    base_rgb = neg_means[0]
    has_orange_mask = bool(is_mono or (base_rgb[0] > base_rgb[1] > base_rgb[2]))
    return {
        "tone_inverted": 1.0 if tone_inverted else 0.0,
        "has_orange_mask": 1.0 if has_orange_mask else 0.0,
        "base_r": float(base_rgb[0]),
        "base_g": float(base_rgb[1]),
        "base_b": float(base_rgb[2]),
    }


def evaluate_film_gates(
    stock_name: str,
    is_mono: bool,
    is_slide: bool,
    gray: Dict[str, object],
    cc: Dict[str, object],
    grain_mid: Dict[str, float],
    grain_dark: Dict[str, float],
    grain_bright: Dict[str, float],
    hal: Dict[str, float],
    grad: Dict[str, float],
    neg: Dict[str, float] | None,
) -> Tuple[str, List[str]]:
    issues: List[str] = []
    status = "PASS"

    def fail(msg: str) -> None:
        nonlocal status
        status = "FAIL"
        issues.append(f"FAIL: {msg}")

    def warn(msg: str) -> None:
        nonlocal status
        if status == "PASS":
            status = "WARN"
        issues.append(f"WARN: {msg}")

    if int(grad["nan_inf_count"]) > 0:
        fail(f"NaN/Inf pixels detected ({grad['nan_inf_count']})")
    if float(grad["max_step"]) > 0.08:
        fail(f"Gradient discontinuity max_step={grad['max_step']:.4f}")

    if int(gray["monotonic_drops"]) > 0:
        fail(f"Gray wedge non-monotonic ({gray['monotonic_drops']} drops)")

    mid_L = float(gray["mid_gray_L"])
    if not (34.0 <= mid_L <= 66.0):
        fail(f"0 EV mid-gray L*={mid_L:.1f} out of [34, 66]")

    if is_mono and float(gray["max_mono_rgb_spread"]) > 0.005:
        fail(f"Mono stock has RGB spread={gray['max_mono_rgb_spread']:.4f}")

    if stock_name == "Standard" and float(gray["max_mid_chroma"]) > 7.0:
        warn(f"Standard stock mid-gray chroma={gray['max_mid_chroma']:.2f} > 7.0")

    if not is_mono:
        smin, smax = float(cc["skin_hue_min"]), float(cc["skin_hue_max"])
        if smin < 20.0 or smax > 84.0:
            fail(f"Skin tone hue range [{smin:.1f}°, {smax:.1f}°] outside [20°, 84°]")

    for label, g in [("mid", grain_mid), ("dark", grain_dark), ("bright", grain_bright)]:
        if g["mean_drift_255"] > 1.0:
            fail(f"Grain ({label}) mean drift={g['mean_drift_255']:.2f}/255")
        if g["rgb_cast_drift_255"] > 1.5:
            fail(f"Grain ({label}) RGB cast drift={g['rgb_cast_drift_255']:.2f}/255")
        if g["axial_fft_ratio"] > 0.08:
            fail(f"Grain ({label}) periodic grid FFT axial_ratio={g['axial_fft_ratio']:.4f}")
        if g["line_corr_ratio"] > 0.25:
            fail(f"Grain ({label}) line correlation ratio={g['line_corr_ratio']:.3f}")

    # Emulsion envelope: mid-tone grain should exceed deep shadow/bright highlight extremes or be well-behaved
    if grain_mid["resid_std_255"] < 0.3:
        warn(f"Mid-tone grain amplitude very weak ({grain_mid['resid_std_255']:.2f}/255)")

    if is_mono:
        if hal["peak_diff_255"] > 0.5:
            fail(f"Mono stock leaked halation peak={hal['peak_diff_255']:.2f}/255")
    else:
        if hal["ring_r_255"] <= 0.05 or not (hal["ring_r_255"] >= hal["ring_g_255"] >= hal["ring_b_255"] - 0.05):
            warn(f"Halation spectral decay unusual R/G/B=({hal['ring_r_255']:.2f}, {hal['ring_g_255']:.2f}, {hal['ring_b_255']:.2f})")

    if neg is not None and not is_slide:
        if neg["tone_inverted"] < 0.5:
            fail("Negative view failed tone inversion check")
        if neg["has_orange_mask"] < 0.5:
            fail(f"Negative view missing orange mask R>G>B ({neg['base_r']:.3f}, {neg['base_g']:.3f}, {neg['base_b']:.3f})")

    return status, issues


def evaluate_standard_gates(
    engine_name: str,
    is_neutral_spec: bool,
    gray: Dict[str, object],
    cc: Dict[str, object],
    grad: Dict[str, float],
) -> Tuple[str, List[str]]:
    issues: List[str] = []
    status = "PASS"

    def fail(msg: str) -> None:
        nonlocal status
        status = "FAIL"
        issues.append(f"FAIL: {msg}")

    if int(grad["nan_inf_count"]) > 0:
        fail(f"NaN/Inf pixels detected ({grad['nan_inf_count']})")
    if float(grad["max_step"]) > 0.08:
        fail(f"Gradient discontinuity max_step={grad['max_step']:.4f}")
    if int(gray["monotonic_drops"]) > 0:
        fail(f"Gray wedge non-monotonic ({gray['monotonic_drops']} drops)")
    if float(gray["max_mid_chroma"]) > 1.5:
        fail(f"{engine_name} mid-gray chroma={gray['max_mid_chroma']:.2f} > 1.5")
    if is_neutral_spec and float(cc["mean_de00"]) > 6.5:
        fail(f"{engine_name} ColorChecker mean ΔE00={cc['mean_de00']:.2f} > 6.5")
    return status, issues


def evaluate_log_gates(
    log_name: str,
    expected_mid_range: Tuple[float, float],
    gray: Dict[str, object],
    grad: Dict[str, float],
) -> Tuple[str, List[str]]:
    issues: List[str] = []
    status = "PASS"
    if int(grad["nan_inf_count"]) > 0:
        status = "FAIL"
        issues.append(f"FAIL: NaN/Inf detected")
    if int(gray["monotonic_drops"]) > 0:
        status = "FAIL"
        issues.append(f"FAIL: Log curve non-monotonic")
    mid_srgb = float(np.mean(gray["srgb"][10]))  # 0 EV = 18% gray
    lo, hi = expected_mid_range
    if not (lo <= mid_srgb <= hi):
        status = "FAIL"
        issues.append(f"FAIL: {log_name} 18% gray code={mid_srgb:.3f} outside [{lo:.3f}, {hi:.3f}]")
    return status, issues
