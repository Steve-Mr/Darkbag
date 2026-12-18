#!/usr/bin/env python3
"""
Compiles curated upstream `spektrafilm` (CC BY-SA 4.0) spectral film & paper
profiles into Darkbag's compact little-endian binary pack:
  app/src/main/assets/film/darkbag_film_pack.bin

Usage:
  PYTHONPATH=/path/to/spektrafilm/src /path/to/venv/bin/python \
    scripts/compile_spektrafilm_pack.py
"""

from __future__ import annotations

import os
import struct
import sys
import types
from pathlib import Path

import colour
import numpy as np

# Stub optional IO / numba modules when running in lightweight environments
for mod in ("exiv2", "rawpy", "lensfunpy"):
    if mod not in sys.modules:
        sys.modules[mod] = types.ModuleType(mod)
if "numba" not in sys.modules:
    numba_mod = types.ModuleType("numba")
    numba_mod.njit = (
        lambda *a, **k: a[0] if (len(a) == 1 and callable(a[0]) and not k) else (lambda f: f)
    )
    numba_mod.jit = numba_mod.njit
    numba_mod.prange = range
    sys.modules["numba"] = numba_mod

from spektrafilm.config import LOG_EXPOSURE, SPECTRAL_SHAPE, STANDARD_OBSERVER_CMFS
from spektrafilm.model.couplers import (
    compute_density_curves_before_dir_couplers,
    compute_dir_couplers_matrix,
)
from spektrafilm.model.develop import compute_density_spectral, develop_simple
from spektrafilm.model.illuminants import standard_illuminant
from spektrafilm.runtime.params_builder import digest_params, init_params
from spektrafilm.utils.conversions import density_to_light
from spektrafilm.utils.gamut_compression import InputGamutCompressSpec
from spektrafilm.utils.spectral_upsampling import (
    _illuminant_to_xy,
    compute_hanatos2025_tc_lut,
)

MAGIC = b"DBFP"
VERSION = 1
NUM_BANDS = 81  # 380..780 nm, 5 nm step
CURVE_LEN = 256  # LOG_EXPOSURE linspace(-3, 4, 256)
EXP_LUT_RES = 64

STOCKS = [
    # (stock_id, base_profile, is_mono, paper_id, d_scale, black_lvl, white_lvl, y_shift, m_shift, dir_scale, print_exp_scale, grain_area, grain_scale, hal_strength, hal_sigma)
    (
        "darkbag_standard", "kodak_portra_400", False, "kodak_portra_endura",
        0.84, 0.030, 0.985, -0.008, 0.004, 0.92, 0.78,
        0.16, (1.1, 1.1, 1.4), (0.015, 0.005, 0.000), (65.0, 65.0, 65.0),
    ),
    (
        "darkbag_warm", "kodak_gold_200", False, "kodak_portra_endura",
        0.86, 0.032, 0.985, -0.030, -0.008, 1.05, 0.76,
        0.20, (1.2, 1.2, 1.5), (0.025, 0.008, 0.001), (70.0, 70.0, 70.0),
    ),
    (
        "darkbag_vivid", "fujifilm_provia_100f", False, "kodak_endura_premier",
        0.86, 0.018, 0.985, 0.000, 0.000, 1.00, 1.00,
        0.12, (1.0, 1.0, 1.2), (0.008, 0.002, 0.000), (50.0, 50.0, 50.0),
    ),
    (
        "darkbag_night", "kodak_vision3_500t", False, "kodak_2383",
        0.84, 0.028, 0.985, 0.014, 0.014, 1.00, 0.74,
        0.24, (1.3, 1.3, 1.6), (0.048, 0.014, 0.002), (85.0, 85.0, 85.0),
    ),
    (
        "darkbag_soft", "fujifilm_pro_400h", False, "fujifilm_crystal_archive_typeii",
        0.76, 0.055, 0.975, 0.006, 0.004, 0.88, 0.74,
        0.16, (1.0, 1.0, 1.3), (0.018, 0.006, 0.001), (65.0, 65.0, 65.0),
    ),
    (
        "darkbag_mono", "kodak_portra_160", True, "kodak_endura_premier",
        0.86, 0.028, 0.985, 0.000, 0.000, 1.00, 0.78,
        0.30, (1.2, 1.2, 1.2), (0.000, 0.000, 0.000), (50.0, 50.0, 50.0),
    ),
]

PAPERS = [
    "kodak_endura_premier",
    "kodak_portra_endura",
    "kodak_2383",
    "fujifilm_crystal_archive_typeii",
]


def _downsample_64(lut_full: np.ndarray) -> np.ndarray:
    """Resample (N, N, 3) tc LUT onto (64, 64, 3) grid via bilinear interpolation."""
    n = lut_full.shape[0]
    if n == EXP_LUT_RES:
        return lut_full.astype(np.float32)
    coords = np.linspace(0.0, n - 1.0, EXP_LUT_RES)
    gi, gj = np.meshgrid(coords, coords, indexing="ij")
    i0 = np.floor(gi).astype(np.int32)
    j0 = np.floor(gj).astype(np.int32)
    i1 = np.minimum(i0 + 1, n - 1)
    j1 = np.minimum(j0 + 1, n - 1)
    fi = (gi - i0)[..., None]
    fj = (gj - j0)[..., None]
    c00 = lut_full[i0, j0]
    c10 = lut_full[i1, j0]
    c01 = lut_full[i0, j1]
    c11 = lut_full[i1, j1]
    out = (c00 * (1.0 - fi) + c10 * fi) * (1.0 - fj) + (c01 * (1.0 - fi) + c11 * fi) * fj
    return out.astype(np.float32)


def _xyz_to_srgb_matrix(illuminant_label: str) -> np.ndarray:
    """Exact 3x3 matrix mapping CIE XYZ (under viewing illuminant) to linear sRGB D65."""
    scan_ill = standard_illuminant(illuminant_label)
    norm = np.sum(scan_ill * STANDARD_OBSERVER_CMFS[:, 1], axis=0)
    ill_xyz = np.einsum("k,kl->l", scan_ill, STANDARD_OBSERVER_CMFS[:]) / norm
    ill_xy = colour.XYZ_to_xy(ill_xyz)
    basis = np.eye(3, dtype=np.float64)
    cols = colour.XYZ_to_RGB(
        basis,
        colourspace="sRGB",
        apply_cctf_encoding=False,
        illuminant=ill_xy,
    )
    # colour.XYZ_to_RGB(I) produces rows = RGB for each XYZ basis vector -> transpose for M * xyz
    return cols.T.astype(np.float32)


def _compute_scan_factors(illuminant_label: str) -> np.ndarray:
    """Returns (3, 81) matrix mapping spectral transmittance T(lambda) to CIE XYZ."""
    scan_ill = standard_illuminant(illuminant_label)
    norm = np.sum(scan_ill * STANDARD_OBSERVER_CMFS[:, 1], axis=0)
    # CMFS shape is (81, 3) -> transpose to (3, 81)
    factors = (STANDARD_OBSERVER_CMFS[:].T * scan_ill[None, :]) / norm
    return factors.astype(np.float32)


def _rec2020_to_adapted_xyz_matrix(illuminant_label: str) -> np.ndarray:
    """Exact 3x3 matrix mapping linear Rec.2020 D65 to CAT16-adapted CIE XYZ under film reference illuminant."""
    ill_xy = _illuminant_to_xy(illuminant_label)
    basis = np.eye(3, dtype=np.float64)
    cols = colour.RGB_to_XYZ(
        basis,
        colourspace="ITU-R BT.2020",
        apply_cctf_decoding=False,
        illuminant=ill_xy,
        chromatic_adaptation_transform="CAT16",
    )
    return cols.T.astype(np.float32)


def _compute_film_exposure_lut(p) -> np.ndarray:
    """Compute exact Hanatos2025 64x64x3 exposure LUT matching FilmingStage._rgb_to_film_raw."""
    adapt = p.film.hanatos2025_adaptation()
    adapt.apply_window = p.settings.apply_hanatos2025_adaptation_window
    adapt.apply_surface = p.settings.apply_hanatos2025_adaptation_surface
    adapt.spectral_gaussian_blur = p.settings.spectral_gaussian_blur
    tc_lut = compute_hanatos2025_tc_lut(
        10.0 ** p.film.data.log_sensitivity,
        adapt,
        gamut_compress=InputGamutCompressSpec(),
    )
    return _downsample_64(tc_lut)


def _compute_mono_exposure_lut(p_base) -> np.ndarray:
    """Compute panchromatic B&W spectral exposure LUT (all 3 channels identical luminance)."""
    # Use neutral luminance weights from CIE Y (or Rec.2020 Y) via a clean panchromatic sensitivity
    tc_lut = _compute_film_exposure_lut(p_base)
    y_luma = 0.2627 * tc_lut[..., 0] + 0.6780 * tc_lut[..., 1] + 0.0593 * tc_lut[..., 2]
    mono_lut = np.stack([y_luma, y_luma, y_luma], axis=-1).astype(np.float32)
    return mono_lut


def _srgb_level_to_linear(val: float) -> float:
    return float(
        colour.RGB_to_RGB(
            val * np.ones((1, 1, 3)),
            "sRGB",
            "sRGB",
            apply_cctf_decoding=True,
            apply_cctf_encoding=False,
        ).mean()
    )


def _solve_bw_correction_and_enlarger(
    p,
    film_norm_curves: np.ndarray,
    exp_lut: np.ndarray,
    rec2020_to_xyz: np.ndarray,
    is_mono: bool = False,
):
    """
    Matches PrintingStage + ColorReferenceService (black_correction=True, white_correction=True)
    and returns:
      enlarger_factor (3, 81), bw_m (float), bw_q (float)
    """
    from spektrafilm.model.color_filters import color_enlarger

    ill_src = standard_illuminant(p.enlarger.illuminant)
    if is_mono:
        print_ill = ill_src
    else:
        c_f = p.enlarger.c_filter_neutral
        m_f = p.enlarger.m_filter_neutral + p.enlarger.m_filter_shift
        y_f = p.enlarger.y_filter_neutral + p.enlarger.y_filter_shift
        print_ill = color_enlarger(ill_src, np.array([c_f, m_f, y_f]))

    sens = np.nan_to_num(10.0 ** p.print.data.log_sensitivity)  # (81, 3)

    # Mid-gray film exposure via exact Hanatos2025 LUT (matching FilmingStage._simple_rgb_to_density_spectral)
    xyz_mid = rec2020_to_xyz @ np.array([0.184, 0.184, 0.184], dtype=np.float64)
    b_mid = float(np.sum(xyz_mid))
    tx, ty = xyz_mid[0] / b_mid, xyz_mid[1] / b_mid
    qx = np.clip((1.0 - tx) ** 2, 0.0, 1.0)
    qy = np.clip(ty / max(1.0 - tx, 1e-10), 0.0, 1.0)
    n = exp_lut.shape[0]
    fx, fy = qx * (n - 1), qy * (n - 1)
    i0, j0 = min(int(fx), n - 2), min(int(fy), n - 2)
    u, v = fx - i0, fy - j0
    raw_midgray_film = (
        (exp_lut[i0, j0] * (1 - u) + exp_lut[i0 + 1, j0] * u) * (1 - v)
        + (exp_lut[i0, j0 + 1] * (1 - u) + exp_lut[i0 + 1, j0 + 1] * u) * v
    ) * b_mid
    mid_exp = np.log10(np.fmax(raw_midgray_film, 0.0) + 1e-10).reshape(1, 1, 3)

    mid_cmy = develop_simple(mid_exp, p.film.data.log_exposure, film_norm_curves)
    dens_spec_mid = compute_density_spectral(
        p.film.data.channel_density, mid_cmy, base_density=p.film.data.base_density
    )
    light_mid = density_to_light(dens_spec_mid, print_ill)
    raw_mid = np.fmax(np.einsum("ijk,kl->ijl", light_mid, sens), 1e-10)
    if is_mono:
        factor_ch = 1.0 / raw_mid[0, 0, :]
    else:
        # Geometric mean (exact match to printing.py:_exposure_factor)
        factor_midgray = float(1.0 / np.exp(np.mean(np.log(raw_mid))))

    # Print exposure correction (ColorReferenceService.black_white_printing_exposure_correction)
    cmy_film_black = np.zeros((1, 1, 3)) - np.array(p.film_render.grain.density_min)
    cmy_film_white = np.nanmax(film_norm_curves, axis=0)[None, None, :]

    def film_cmy_to_log_raw(cmy):
        ds = compute_density_spectral(
            p.film.data.channel_density, cmy, base_density=p.film.data.base_density
        )
        lt = density_to_light(ds, print_ill)
        if is_mono:
            rw = np.einsum("ijk,kl->ijl", lt, sens) * factor_ch[None, None, :]
        else:
            rw = np.einsum("ijk,kl->ijl", lt, sens) * factor_midgray
        return np.log10(np.fmax(rw, 0.0) + 1e-10)

    lr_black = film_cmy_to_log_raw(cmy_film_black)
    lr_white = film_cmy_to_log_raw(cmy_film_white)

    p_curves = np.nan_to_num(p.print.data.density_curves)
    cmy_print_black = develop_simple(lr_black, p.print.data.log_exposure, p_curves)
    cmy_print_white = develop_simple(lr_white, p.print.data.log_exposure, p_curves)

    scan_ill_p = standard_illuminant(p.print.info.viewing_illuminant)
    norm_p = np.sum(scan_ill_p * STANDARD_OBSERVER_CMFS[:, 1], axis=0)

    def print_cmy_to_y(cmy):
        ds = compute_density_spectral(
            p.print.data.channel_density, cmy, base_density=p.print.data.base_density
        )
        lt = density_to_light(ds, scan_ill_p)
        xyz = np.einsum("ijk,kl->ijl", lt, STANDARD_OBSERVER_CMFS[:]) / norm_p
        return float(xyz[0, 0, 1])

    y_black = print_cmy_to_y(cmy_print_black)
    y_white = print_cmy_to_y(cmy_print_white)
    black_level_lin = _srgb_level_to_linear(p.scanner.black_level)
    white_level_lin = _srgb_level_to_linear(p.scanner.white_level)
    m_bw = float((white_level_lin - black_level_lin) / (y_white - y_black + 1e-10))
    q_bw = float(black_level_lin - m_bw * y_black)
    midgray_bw_corr = (0.184 - q_bw) / m_bw

    density_mid = -np.log10(0.184)
    density_mid_corr = -np.log10(max(midgray_bw_corr, 1e-6))
    with np.errstate(invalid="ignore"):
        d_curve_av = np.nanmean(p_curves, axis=1)
        d_min_av = np.nanmean(p.print.data.base_density)
    le_corr = np.interp(density_mid_corr - d_min_av, d_curve_av, p.print.data.log_exposure)
    le_orig = np.interp(density_mid - d_min_av, d_curve_av, p.print.data.log_exposure)
    exp_corr = float(10.0 ** (le_corr - le_orig))

    if is_mono:
        enlarger_factor = (sens.T * print_ill[None, :]) * (factor_ch[:, None] * exp_corr)
    else:
        enlarger_factor = (sens.T * print_ill[None, :]) * (factor_midgray * exp_corr)
    assert np.all(np.isfinite(enlarger_factor)), f"Non-finite enlarger_factor for {p.film.info.stock} x {p.print.info.stock}"
    return enlarger_factor.astype(np.float32), m_bw, q_bw


def pack_str32(s: str) -> bytes:
    b = s.encode("utf-8")[:31]
    return b + b"\x00" * (32 - len(b))


def main() -> None:
    repo_root = Path(__file__).resolve().parents[1]
    out_path = repo_root / "app/src/main/assets/film/darkbag_film_pack.bin"
    out_path.parent.mkdir(parents=True, exist_ok=True)

    assert len(SPECTRAL_SHAPE.wavelengths) == NUM_BANDS
    assert len(LOG_EXPOSURE) == CURVE_LEN

    # Do NOT replace NaN densities with 0 (NaN means zero transmission in spektrafilm's density_to_light).
    # Instead, set NaN wavelengths to density=50.0 so 10^(-50) == 0.0 in C++!
    # Wait: keep raw NaNs during _solve_bw_correction_and_enlarger so density_to_light matches Oracle bit-for-bit.
    def _opaque_nans(arr: np.ndarray) -> np.ndarray:
        return np.where(np.isnan(arr), 50.0, arr).astype(np.float32)

    buf = bytearray()
    buf += struct.pack("<4sIIII", MAGIC, VERSION, len(STOCKS), len(PAPERS), NUM_BANDS)
    buf += struct.pack("<IIf", CURVE_LEN, EXP_LUT_RES, float(LOG_EXPOSURE[0]))
    buf += struct.pack("<f", float(LOG_EXPOSURE[-1]))

    film_norm_curves_map: dict[str, np.ndarray] = {}
    film_exp_lut_map: dict[str, np.ndarray] = {}
    film_r2xyz_map: dict[str, np.ndarray] = {}

    # 1. Write Stocks
    for (
        stock_id, load_id, is_mono, paired_paper_id, d_scale,
        black_lvl, white_lvl, y_shift, m_shift, dir_scale, print_exp_scale,
        t_grain_area, t_grain_scale, t_hal_strength, t_hal_sigma,
    ) in STOCKS:
        p = init_params(film_profile=load_id, print_profile=paired_paper_id)
        p.scanner.black_correction = True
        p.scanner.white_correction = True
        p.scanner.black_level = black_lvl
        p.scanner.white_level = white_lvl
        p = digest_params(p)

        is_positive = 1 if (not is_mono and p.film.info.type == "positive") else 0
        is_cine = 1 if (not is_mono and p.film.info.use == "cine") else 0

        if is_mono:
            exp_lut = _compute_mono_exposure_lut(p)
            # Neutral panchromatic silver halide base & dye (keep NaN at opaque UV wavelengths)
            with np.errstate(invalid="ignore"):
                cd_mean = np.nanmean(p.film.data.channel_density, axis=1, keepdims=True)
            ch_dens = _opaque_nans(np.tile(cd_mean, (1, 3)))
            base_dens = np.where(np.isnan(cd_mean[:, 0]), 50.0, 0.08).astype(np.float32)
            d_raw = np.nan_to_num(p.film.data.density_curves)
            d_avg = np.mean(d_raw, axis=1, keepdims=True)
            d_norm = np.tile(d_avg - np.min(d_avg), (1, 3)).astype(np.float32)
            # Rich panchromatic silver contrast boost
            d_norm *= float(d_scale)
            m_dir = np.eye(3, dtype=np.float32) * 0.12
            d_before_dir = compute_density_curves_before_dir_couplers(
                d_norm, LOG_EXPOSURE, m_dir, positive=False
            ).astype(np.float32)
            d_max = np.max(d_norm, axis=0).astype(np.float32)
            layer_frac = np.array([0.33, 0.66, 1.0], dtype=np.float32)
            grain_area = float(t_grain_area)
            grain_scale = np.array(t_grain_scale, dtype=np.float32)
            grain_sub = np.array([3.0, 1.0, 0.3], dtype=np.float32)
            grain_dmin = np.array([0.04, 0.04, 0.04], dtype=np.float32)
            grain_unif = np.array([0.96, 0.96, 0.96], dtype=np.float32)
            hal_strength = np.array(t_hal_strength, dtype=np.float32)
            hal_sigma = np.array(t_hal_sigma, dtype=np.float32)
            scat_amt = 0.0
            scat_core = np.array([0.0, 0.0, 0.0], dtype=np.float32)
            scat_tail = np.array([0.0, 0.0, 0.0], dtype=np.float32)
            scat_w = np.array([0.0, 0.0, 0.0], dtype=np.float32)
            hal_n = 1
            hal_rho = 0.5
        else:
            exp_lut = _compute_film_exposure_lut(p)
            ch_dens = _opaque_nans(p.film.data.channel_density)  # (81, 3)
            base_dens = _opaque_nans(p.film.data.base_density)  # (81,)
            d_raw = np.nan_to_num(p.film.data.density_curves)
            d_norm = ((d_raw - np.nanmin(d_raw, axis=0)) * float(d_scale)).astype(np.float32)
            m_dir = (compute_dir_couplers_matrix(p.film_render.dir_couplers) * float(dir_scale)).astype(np.float32)
            d_before_dir = compute_density_curves_before_dir_couplers(
                d_norm, LOG_EXPOSURE, m_dir, positive=(is_positive == 1)
            ).astype(np.float32)
            d_max = np.nanmax(d_norm, axis=0).astype(np.float32)
            # Sublayer fractions for grain variance
            d_layers = np.nan_to_num(p.film.data.density_curves_layers)  # (256, 3, 3)
            layer_max = np.max(d_layers, axis=0)  # (3, 3) [sub, ch]
            ch_sum = np.maximum(np.sum(layer_max, axis=0), 1e-6)
            f0 = np.mean(layer_max[0] / ch_sum)
            f1 = np.mean((layer_max[0] + layer_max[1]) / ch_sum)
            layer_frac = np.array([f0, f1, 1.0], dtype=np.float32)
            gr = p.film_render.grain
            grain_area = float(t_grain_area)
            grain_scale = np.array(t_grain_scale, dtype=np.float32)
            grain_sub = np.array(gr.particle_scale_layers, dtype=np.float32)
            grain_dmin = np.array(gr.density_min, dtype=np.float32)
            grain_unif = np.array(gr.uniformity, dtype=np.float32)
            hl = p.film_render.halation
            hal_strength = np.array(t_hal_strength, dtype=np.float32)
            hal_sigma = np.array(t_hal_sigma, dtype=np.float32)
            scat_amt = float(hl.scatter_amount)
            scat_core = np.array(hl.scatter_core_um, dtype=np.float32)
            scat_tail = np.array(hl.scatter_tail_um, dtype=np.float32)
            scat_w = np.array(hl.scatter_tail_weight, dtype=np.float32)
            hal_n = int(hl.halation_n_bounces)
            hal_rho = float(hl.halation_bounce_decay)

        film_norm_curves_map[stock_id] = d_norm.astype(np.float64)
        film_exp_lut_map[stock_id] = exp_lut

        scan_fac_film = _compute_scan_factors(p.film.info.viewing_illuminant)
        xyz2srgb_film = _xyz_to_srgb_matrix(p.film.info.viewing_illuminant)
        rec2020_to_xyz_film = _rec2020_to_adapted_xyz_matrix(
            "D65" if is_mono else p.film.info.reference_illuminant
        )
        film_r2xyz_map[stock_id] = rec2020_to_xyz_film.astype(np.float64)

        # Slide / Positive stock bw correction & exposure correction
        bw_m_film = 1.0
        bw_q_film = 0.0
        pos_exp_corr = 1.0
        if is_positive == 1:
            cmy_b = np.max(d_norm, axis=0)[None, None, :]
            cmy_w = np.zeros((1, 1, 3))
            scan_ill_f = standard_illuminant(p.film.info.viewing_illuminant)
            norm_f = np.sum(scan_ill_f * STANDARD_OBSERVER_CMFS[:, 1], axis=0)

            def film_cmy_to_y(cmy):
                ds = compute_density_spectral(
                    p.film.data.channel_density, cmy, base_density=p.film.data.base_density
                )
                lt = density_to_light(ds, scan_ill_f)
                xyz = np.einsum("ijk,kl->ijl", lt, STANDARD_OBSERVER_CMFS[:]) / norm_f
                return float(xyz[0, 0, 1])

            yb = film_cmy_to_y(cmy_b)
            yw = film_cmy_to_y(cmy_w)
            black_level_lin = _srgb_level_to_linear(p.scanner.black_level)
            white_level_lin = _srgb_level_to_linear(p.scanner.white_level)
            bw_m_film = float((white_level_lin - black_level_lin) / (yw - yb + 1e-10))
            bw_q_film = float(black_level_lin - bw_m_film * yb)
            mid_corr = (0.184 - bw_q_film) / bw_m_film
            d_mid = -np.log10(0.184)
            d_mid_c = -np.log10(max(mid_corr, 1e-6))
            with np.errstate(invalid="ignore"):
                d_av = np.mean(d_norm, axis=1)
                d_min_av = np.nanmean(p.film.data.base_density)
            le_c = -np.interp(-(d_mid_c - d_min_av), -d_av, LOG_EXPOSURE)
            le_o = -np.interp(-(d_mid - d_min_av), -d_av, LOG_EXPOSURE)
            pos_exp_corr = float(1.0 / (10.0 ** (le_c - le_o))) * 1.15

        buf += pack_str32(stock_id)
        buf += struct.pack("<BBBB", is_positive, 1 if is_mono else 0, is_cine, 0)
        buf += rec2020_to_xyz_film.tobytes(order="C")  # (3, 3)
        buf += exp_lut.astype(np.float32).tobytes(order="C")
        buf += ch_dens.T.astype(np.float32).tobytes(order="C")  # (3, 81)
        buf += base_dens.astype(np.float32).tobytes(order="C")  # (81,)
        buf += d_norm.T.astype(np.float32).tobytes(order="C")   # (3, 256)
        buf += d_before_dir.T.astype(np.float32).tobytes(order="C")  # (3, 256)
        buf += m_dir.astype(np.float32).tobytes(order="C")      # (3, 3)
        buf += d_max.astype(np.float32).tobytes(order="C")      # (3,)
        buf += struct.pack("<f", float(p.film_render.dir_couplers.diffusion_size_um))
        buf += struct.pack("<f", grain_area)
        buf += grain_scale.tobytes()
        buf += grain_sub.tobytes()
        buf += grain_dmin.tobytes()
        buf += grain_unif.tobytes()
        buf += layer_frac.tobytes()
        buf += struct.pack("<f", scat_amt)
        buf += scat_core.tobytes()
        buf += scat_tail.tobytes()
        buf += scat_w.tobytes()
        buf += hal_strength.tobytes()
        buf += hal_sigma.tobytes()
        buf += struct.pack("<If", hal_n, hal_rho)
        buf += scan_fac_film.tobytes(order="C")   # (3, 81)
        buf += xyz2srgb_film.tobytes(order="C")   # (3, 3)
        buf += struct.pack("<fff", bw_m_film, bw_q_film, pos_exp_corr)

    # 2. Write Papers
    for paper_id in PAPERS:
        p = init_params(film_profile="kodak_portra_400", print_profile=paper_id)
        p = digest_params(p)
        ch_dens_p = _opaque_nans(p.print.data.channel_density)
        base_dens_p = _opaque_nans(p.print.data.base_density)
        p_curves = np.nan_to_num(p.print.data.density_curves).astype(np.float32)
        scan_fac_p = _compute_scan_factors(p.print.info.viewing_illuminant)
        xyz2srgb_p = _xyz_to_srgb_matrix(p.print.info.viewing_illuminant)

        buf += pack_str32(paper_id)
        buf += ch_dens_p.T.astype(np.float32).tobytes(order="C")  # (3, 81)
        buf += base_dens_p.astype(np.float32).tobytes(order="C")  # (81,)
        buf += p_curves.T.astype(np.float32).tobytes(order="C")   # (3, 256)
        buf += scan_fac_p.tobytes(order="C")                      # (3, 81)
        buf += xyz2srgb_p.tobytes(order="C")                      # (3, 3)

    # 3. Write (Stock, Paper) Pairs
    for (
        stock_id, load_id, is_mono, paired_paper_id, d_scale,
        black_lvl, white_lvl, y_shift, m_shift, dir_scale, print_exp_scale,
        t_grain_area, t_grain_scale, t_hal_strength, t_hal_sigma,
    ) in STOCKS:
        for paper_id in PAPERS:
            p = init_params(film_profile=load_id, print_profile=paper_id)
            p.scanner.black_correction = True
            p.scanner.white_correction = True
            p.scanner.black_level = black_lvl
            p.scanner.white_level = white_lvl
            p = digest_params(p)
            p.enlarger.y_filter_shift += y_shift
            p.enlarger.m_filter_shift += m_shift
            if is_mono:
                # Replace film dye/base with mono neutral silver so enlarger balances neutrally
                with np.errstate(invalid="ignore"):
                    cd_mean = np.nanmean(p.film.data.channel_density, axis=1, keepdims=True)
                p.film.data.channel_density = np.tile(cd_mean, (1, 3))
                p.film.data.base_density = np.where(np.isnan(cd_mean[:, 0]), np.nan, 0.08)
            enlarger_fac, bw_m, bw_q = _solve_bw_correction_and_enlarger(
                p, film_norm_curves_map[stock_id], film_exp_lut_map[stock_id], film_r2xyz_map[stock_id], is_mono=is_mono
            )
            enlarger_fac = (enlarger_fac * float(print_exp_scale)).astype(np.float32)
            buf += enlarger_fac.tobytes(order="C")  # (3, 81)
            buf += struct.pack("<ff", bw_m, bw_q)

    out_path.write_bytes(buf)
    print(f"Wrote {out_path} ({len(buf) / 1024.0:.1f} KB) for {len(STOCKS)} stocks x {len(PAPERS)} papers.")


if __name__ == "__main__":
    main()
