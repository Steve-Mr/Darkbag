"""Offline Everyday calibration on synthetic held-out D65 Lab rings."""
import argparse
from pathlib import Path
import subprocess
import struct
import tempfile

import numpy as np

import metrics as m
import targets as t

ROOT = Path(__file__).resolve().parents[2]
CPP = ROOT / 'app/src/main/cpp'
SIZE = 64


def ring(levels, hues, chromas):
    light, angle, radius = np.meshgrid(levels, np.deg2rad(hues), chromas, indexing='ij')
    y = (light + 16) / 116
    q = np.stack([y + radius * np.cos(angle) / 500, y, y - radius * np.sin(angle) / 200], -1)
    xyz = np.where(q > 6/29, q**3, 3 * (6/29)**2 * (q - 4/29)) * m.D65_WHITE_XYZ
    rgb = xyz @ np.linalg.inv(m.M_SRGB_TO_XYZ).T
    return rgb[np.all((rgb >= 0) & (rgb <= 1), axis=-1)]


def standard(scene):
    # Use the same engine 2 baseline as calibration, without hardcoding its output.
    with tempfile.TemporaryDirectory() as tmp:
        exe = Path(tmp) / 'lab'
        subprocess.run(['g++', '-std=c++17', '-O2', '-I', CPP,
                        ROOT / 'tools/color_lab/color_lab_cli.cpp', CPP / 'color/FilmEngine.cpp',
                        CPP / 'color/ColorPipeMath.cpp', '-o', exe], check=True)
        data = struct.pack('<ii', len(scene), 1) + scene.astype('<f4').tobytes()
        result = subprocess.check_output([exe, '--mode', 'standard', '--engine', '2',
                                          '--in', '/dev/stdin', '--out', '/dev/stdout'], input=data)
    return m.srgb_to_linear(np.frombuffer(result, '<f4', offset=8).reshape(scene.shape))


def sample(table, scene):
    # Project log index 3: F-Log2, applied directly to linear Rec.2020.
    scene = np.maximum(scene, 0)
    code = np.where(scene < 0.000889, 8.799461 * scene + 0.092864,
                    0.245281 * np.log10(5.555556 * scene + 0.064829) + 0.384316)
    pos = np.clip(code, 0, 1) * (SIZE - 1)
    base = np.minimum(pos.astype(int), SIZE - 2)
    frac = pos - base
    out = np.zeros_like(pos, dtype=float)
    for corner in np.ndindex(2, 2, 2):
        r, g, b = np.moveaxis(base + corner, -1, 0)
        weight = np.prod(np.where(corner, frac, 1 - frac), axis=-1)
        out += weight[..., None] * table[b, g, r]
    return m.srgb_to_linear(out)


def normalized_lab(rgb):
    luminance = rgb @ m.M_SRGB_TO_XYZ[1]
    return m.linear_srgb_to_lab(rgb * (0.18 / np.maximum(luminance, 1e-12))[..., None])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lut', type=Path, default=CPP / 'color/everyday-v1.rgb16le')
    path = parser.parse_args().lut
    if path.stat().st_size != SIZE**3 * 3 * 2:
        raise SystemExit('Expected a headerless 64³ RGB16LE table')
    table = np.fromfile(path, '<u2').reshape(SIZE, SIZE, SIZE, 3) / 65535.0
    colors = ring([30, 38, 45, 52, 61, 67], np.arange(4.3, 360, 6), [12.5, 19.5, 25.5])
    skins = ring([31, 39, 50, 58, 65, 74, 80], np.arange(33.75, 72, 5), [15, 20, 26, 30])
    ev = np.arange(-4, 5) / 4
    scene = t.linear_srgb_to_rec2020(np.vstack([colors, skins])[:, None, :] * 2**ev[None, :, None])
    n = len(colors)
    reference = normalized_lab(standard(scene[:n, 4]))
    grey = 0.18 * 2**(np.arange(-128, 129)[:, None] / 16) * np.ones(3)
    print(f'{path}: {n} colors, {len(skins)} skin samples, {len(ev)} exposures')
    failed = []
    for name, grid in [('unorm16', table), ('fp16', table.astype(np.float16).astype(float))]:
        lab = normalized_lab(sample(grid, scene))
        neutral = m.linear_srgb_to_lab(sample(grid, grey))
        drift = m.ciede2000(lab, lab[:, 4:5])
        checks = {
            'mid': (neutral[128, 0], 50, 56),
            'gray_peak': (np.linalg.norm(neutral[:, 1:], axis=1).max(), 0, 2),
            'falls': (np.count_nonzero(np.diff(neutral[:, 0]) < -0.001), 0, 0),
            'style': (np.median(m.ciede2000(lab[:n, 4], reference)), 1.5, 3.5),
            'drift05': (np.percentile(drift[:n, 2:7].max(axis=1), 95), 0, 1.5),
            'drift1': (np.percentile(drift[:n].max(axis=1), 95), 0, 3),
            'skin_worst': (drift[n:].max(), 0, 3.5),
        }
        for key, (value, low, high) in checks.items():
            print(f'{name} {key}: {value:.5f} [{low}, {high}]')
            if not low <= value <= high:
                failed.append(f'{name}/{key}')
    if failed:
        raise SystemExit('Failed: ' + ', '.join(failed))


if __name__ == '__main__':
    main()
