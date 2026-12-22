#!/usr/bin/env python3
"""Automated desktop calibration & regression runner for Darkbag color pipelines."""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import tempfile
from typing import Any, Dict, List

import numpy as np

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(SCRIPT_DIR, "..", ".."))
CPP_ROOT = os.path.join(REPO_ROOT, "app", "src", "main", "cpp")
PACK_PATH = os.path.join(REPO_ROOT, "app", "src", "main", "assets", "film", "darkbag_film_pack.bin")
BUILD_DIR = os.path.join(SCRIPT_DIR, "build")
CLI_BIN = os.path.join(BUILD_DIR, "color_lab_cli")

sys.path.insert(0, SCRIPT_DIR)
import metrics  # noqa: E402
import report  # noqa: E402
import targets  # noqa: E402

FILM_STOCKS = [
    {"index": 0, "name": "Standard", "paper": 1, "is_slide": False, "is_mono": False},
    {"index": 1, "name": "Warm", "paper": 1, "is_slide": False, "is_mono": False},
    {"index": 2, "name": "Vivid", "paper": 0, "is_slide": True, "is_mono": False},
    {"index": 3, "name": "Night", "paper": 2, "is_slide": False, "is_mono": False},
    {"index": 4, "name": "Soft", "paper": 3, "is_slide": False, "is_mono": False},
    {"index": 5, "name": "Mono", "paper": 0, "is_slide": False, "is_mono": True},
]

STANDARD_ENGINES = [
    {"index": 0, "name": "Khronos Neutral", "is_neutral_spec": True},
    {"index": 1, "name": "Natural Filmic", "is_neutral_spec": False},
    {"index": 2, "name": "Sony Uchimura", "is_neutral_spec": False},
    {"index": 3, "name": "Legacy ACES", "is_neutral_spec": False},
]

LOG_CURVES = [
    {"type": 1, "name": "ARRI LogC3", "mid_range": (0.36, 0.42)},
    {"type": 3, "name": "Fujifilm F-Log2", "mid_range": (0.36, 0.41)},
    {"type": 5, "name": "Sony S-Log3", "mid_range": (0.39, 0.44)},
    {"type": 7, "name": "Panasonic V-Log", "mid_range": (0.40, 0.45)},
]


def ensure_cli_built() -> str:
    os.makedirs(BUILD_DIR, exist_ok=True)
    srcs = [
        os.path.join(SCRIPT_DIR, "color_lab_cli.cpp"),
        os.path.join(CPP_ROOT, "color", "FilmEngine.cpp"),
        os.path.join(CPP_ROOT, "color", "ColorPipeMath.cpp"),
        os.path.join(CPP_ROOT, "color", "FilmEngine.h"),
        os.path.join(CPP_ROOT, "ColorPipe.h"),
    ]
    need_build = not os.path.exists(CLI_BIN)
    if not need_build:
        bin_mtime = os.path.getmtime(CLI_BIN)
        need_build = any(os.path.getmtime(s) > bin_mtime for s in srcs)
    if need_build:
        cmd = [
            "g++", "-std=c++17", "-O3",
            f"-I{CPP_ROOT}",
            os.path.join(SCRIPT_DIR, "color_lab_cli.cpp"),
            os.path.join(CPP_ROOT, "color", "FilmEngine.cpp"),
            os.path.join(CPP_ROOT, "color", "ColorPipeMath.cpp"),
            "-o", CLI_BIN,
        ]
        print("[ColorLab] Compiling desktop CLI:", " ".join(cmd))
        subprocess.run(cmd, check=True)
    return CLI_BIN


def run_cli(args: List[str]) -> None:
    subprocess.run([CLI_BIN] + args, check=True)


def check_glsl_shaders() -> List[Dict[str, str]]:
    results: List[Dict[str, str]] = []
    film_shader_h = os.path.join(CPP_ROOT, "gpu", "GpuFilmShader.h")
    pipe_shader_h = os.path.join(CPP_ROOT, "gpu", "GpuColorPipeShader.h")

    has_validator = subprocess.run(["which", "glslangValidator"], capture_output=True).returncode == 0
    for header_path in [film_shader_h, pipe_shader_h]:
        with open(header_path, "r", encoding="utf-8") as f:
            text = f.read()
        blocks = re.findall(
            r'(?:static\s+)?const\s+char\*\s+(?:const\s+)?(\w+)\s*=\s*R"glsl\((.*?)\)glsl";',
            text,
            flags=re.S | re.IGNORECASE,
        )
        for name, src in blocks:
            is_vertex = "Vertex" in name
            if not is_vertex and "precision highp int;" not in src:
                results.append({"name": name, "status": "FAIL", "detail": "Missing `precision highp int;` (Mali 16-bit uint hazard)"})
                continue
            if has_validator:
                stage = "vert" if is_vertex else "frag"
                with tempfile.NamedTemporaryFile("w", suffix=f".{stage}", delete=False) as tf:
                    tf.write(src)
                    tf_path = tf.name
                try:
                    proc = subprocess.run(["glslangValidator", "-S", stage, tf_path], capture_output=True, text=True)
                    if proc.returncode == 0:
                        detail = "glslangValidator OK" if is_vertex else "glslangValidator OK + highp int"
                        results.append({"name": name, "status": "PASS", "detail": detail})
                    else:
                        results.append({"name": name, "status": "FAIL", "detail": proc.stdout.strip() or proc.stderr.strip()})
                finally:
                    os.unlink(tf_path)
            else:
                detail = "OK" if is_vertex else "highp int OK (glslangValidator not installed)"
                results.append({"name": name, "status": "PASS", "detail": detail})
    return results


def main() -> int:
    parser = argparse.ArgumentParser(description="Darkbag Color Lab calibration suite")
    parser.add_argument("--pipelines", choices=["all", "film", "standard", "log"], default="all")
    parser.add_argument("--check-shaders", action="store_true")
    parser.add_argument("--out", default=os.path.join(SCRIPT_DIR, "out"))
    args = parser.parse_args()

    ensure_cli_built()
    bundle = targets.build_all_targets()
    thumbnails: List[Dict[str, Any]] = []
    summary: Dict[str, Any] = {"overall_status": "PASS", "shader_checks": [], "film": [], "standard": [], "log": []}

    with tempfile.TemporaryDirectory() as tmp:
        in_gray = os.path.join(tmp, "gray.bin")
        in_cc = os.path.join(tmp, "cc.bin")
        in_hal = os.path.join(tmp, "hal.bin")
        in_grad = os.path.join(tmp, "grad.bin")
        targets.write_image_bin(in_gray, bundle.gray_wedge)
        targets.write_image_bin(in_cc, bundle.colorchecker)
        targets.write_image_bin(in_hal, bundle.halation_target)
        targets.write_image_bin(in_grad, bundle.gradient_ramp)

        flat_in_paths = {}
        for k, arr in bundle.flat_gray_bands.items():
            p = os.path.join(tmp, f"flat_{k}.bin")
            targets.write_image_bin(p, arr)
            flat_in_paths[k] = p

        out_bin = os.path.join(tmp, "out.bin")
        out_off_bin = os.path.join(tmp, "out_off.bin")

        if args.check_shaders:
            summary["shader_checks"] = check_glsl_shaders()
            if any(sc["status"] == "FAIL" for sc in summary["shader_checks"]):
                summary["overall_status"] = "FAIL"

        if args.pipelines in ("all", "film"):
            for st in FILM_STOCKS:
                common = ["--mode", "film", "--pack", PACK_PATH, "--stock", str(st["index"]), "--paper", str(st["paper"])]
                run_cli(common + ["--view", "0", "--grain", "1.0", "--halation", "1.0", "--in", in_gray, "--out", out_bin])
                gray_out = targets.read_image_bin(out_bin)

                run_cli(common + ["--view", "0", "--grain", "0.0", "--halation", "0.0", "--in", in_cc, "--out", out_bin])
                cc_out = targets.read_image_bin(out_bin)

                run_cli(common + ["--view", "0", "--grain", "0.0", "--halation", "0.0", "--in", in_grad, "--out", out_bin])
                grad_out = targets.read_image_bin(out_bin)

                run_cli(common + ["--view", "0", "--grain", "0.0", "--halation", "0.0", "--in", in_hal, "--out", out_off_bin])
                hal_off = targets.read_image_bin(out_off_bin)
                run_cli(common + ["--view", "0", "--grain", "0.0", "--halation", "1.0", "--in", in_hal, "--out", out_bin])
                hal_on = targets.read_image_bin(out_bin)

                grain_metrics = {}
                for k, flat_in in flat_in_paths.items():
                    run_cli(common + ["--view", "0", "--grain", "0.0", "--halation", "0.0", "--in", flat_in, "--out", out_off_bin])
                    f_off = targets.read_image_bin(out_off_bin)
                    run_cli(common + ["--view", "0", "--grain", "1.0", "--halation", "0.0", "--in", flat_in, "--out", out_bin])
                    f_on = targets.read_image_bin(out_bin)
                    grain_metrics[k] = metrics.analyze_grain_and_fft(f_off, f_on)

                neg_metric = None
                if not st["is_slide"]:
                    run_cli(common + ["--view", "1", "--grain", "0.0", "--halation", "0.0", "--in", in_gray, "--out", out_bin])
                    neg_gray = targets.read_image_bin(out_bin)
                    neg_metric = metrics.analyze_negative_view(gray_out, neg_gray, bundle.gray_patches, st["is_mono"])

                gray_m = metrics.analyze_gray_wedge(gray_out, bundle.gray_evs, bundle.gray_patches, is_mono=st["is_mono"])
                cc_m = metrics.analyze_colorchecker(cc_out, bundle.cc_patches, bundle.skin_patches)
                cy, cx, rad = bundle.halation_meta["center"]
                hal_m = metrics.analyze_halation(hal_off, hal_on, cy, cx, rad)
                grad_m = metrics.analyze_gradient(grad_out)

                status, issues = metrics.evaluate_film_gates(
                    st["name"], st["is_mono"], st["is_slide"], gray_m, cc_m,
                    grain_metrics["mid_180"], grain_metrics["dark_045"], grain_metrics["bright_540"],
                    hal_m, grad_m, neg_metric,
                )
                if status == "FAIL":
                    summary["overall_status"] = "FAIL"
                elif status == "WARN" and summary["overall_status"] == "PASS":
                    summary["overall_status"] = "WARN"

                summary["film"].append({
                    "name": st["name"],
                    "status": status,
                    "issues": issues,
                    "gray": gray_m,
                    "cc": cc_m,
                    "grain_dark": grain_metrics["dark_045"],
                    "grain_mid": grain_metrics["mid_180"],
                    "grain_bright": grain_metrics["bright_540"],
                    "halation": hal_m,
                    "gradient": grad_m,
                    "negative": neg_metric,
                })
                thumbnails.append({"label": f"Film · {st['name']}", "gray_img": gray_out, "cc_img": cc_out})

            # Inter-stock distinctiveness matrix
            dist_mat: Dict[str, Dict[str, float]] = {}
            for r1 in summary["film"]:
                lab1 = np.array(r1["cc"]["cc_lab"])
                dist_mat[r1["name"]] = {}
                for r2 in summary["film"]:
                    lab2 = np.array(r2["cc"]["cc_lab"])
                    dist_mat[r1["name"]][r2["name"]] = float(np.mean(metrics.ciede2000(lab1, lab2)))
            summary["film_distinctiveness"] = dist_mat

        if args.pipelines in ("all", "standard"):
            for eng in STANDARD_ENGINES:
                common = ["--mode", "standard", "--engine", str(eng["index"])]
                run_cli(common + ["--in", in_gray, "--out", out_bin])
                gray_out = targets.read_image_bin(out_bin)
                run_cli(common + ["--in", in_cc, "--out", out_bin])
                cc_out = targets.read_image_bin(out_bin)
                run_cli(common + ["--in", in_grad, "--out", out_bin])
                grad_out = targets.read_image_bin(out_bin)

                gray_m = metrics.analyze_gray_wedge(gray_out, bundle.gray_evs, bundle.gray_patches)
                cc_m = metrics.analyze_colorchecker(cc_out, bundle.cc_patches, bundle.skin_patches)
                grad_m = metrics.analyze_gradient(grad_out)
                status, issues = metrics.evaluate_standard_gates(eng["name"], eng["is_neutral_spec"], gray_m, cc_m, grad_m)
                if status == "FAIL":
                    summary["overall_status"] = "FAIL"
                summary["standard"].append({
                    "name": eng["name"],
                    "status": status,
                    "issues": issues,
                    "gray": gray_m,
                    "cc": cc_m,
                    "gradient": grad_m,
                })
                thumbnails.append({"label": f"Standard · {eng['name']}", "gray_img": gray_out, "cc_img": cc_out})

        if args.pipelines in ("all", "log"):
            for lc in LOG_CURVES:
                common = ["--mode", "log", "--log", str(lc["type"])]
                run_cli(common + ["--in", in_gray, "--out", out_bin])
                gray_out = targets.read_image_bin(out_bin)
                run_cli(common + ["--in", in_grad, "--out", out_bin])
                grad_out = targets.read_image_bin(out_bin)

                gray_m = metrics.analyze_gray_wedge(gray_out, bundle.gray_evs, bundle.gray_patches)
                grad_m = metrics.analyze_gradient(grad_out)
                status, issues = metrics.evaluate_log_gates(lc["name"], lc["mid_range"], gray_m, grad_m)
                if status == "FAIL":
                    summary["overall_status"] = "FAIL"
                summary["log"].append({
                    "name": lc["name"],
                    "status": status,
                    "issues": issues,
                    "gray": gray_m,
                    "gradient": grad_m,
                })

    report.write_reports(args.out, summary, bundle.gray_evs, thumbnails)

    print(f"\n[ColorLab] Overall Status: {summary['overall_status']}")
    print(f"[ColorLab] Report written to: {os.path.join(args.out, 'color_lab_report.md')}")
    for sec in ("film", "standard", "log"):
        for r in summary.get(sec, []):
            issue_str = "; ".join(r["issues"]) if r["issues"] else "OK"
            print(f"  - [{sec}] {r['name']}: {r['status']} ({issue_str})")
    for sc in summary.get("shader_checks", []):
        print(f"  - [shader] {sc['name']}: {sc['status']} ({sc['detail']})")

    return 1 if summary["overall_status"] == "FAIL" else 0


if __name__ == "__main__":
    raise SystemExit(main())
