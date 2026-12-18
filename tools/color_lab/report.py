"""Markdown, JSON, and diagnostic visualization generator for Darkbag Color Lab."""

from __future__ import annotations

import json
import os
from typing import Any, Dict, List

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np


def _save_film_dashboard(out_dir: str, film_results: List[Dict[str, Any]], evs: np.ndarray) -> None:
    if not film_results:
        return
    fig, axes = plt.subplots(2, 2, figsize=(14, 10), dpi=130)
    fig.suptitle("Darkbag Color Lab — Modern Film Calibration Dashboard", fontsize=14, fontweight="bold")

    ax_tone, ax_chroma, ax_hue, ax_fft = axes.ravel()
    colors = ["#4E79A7", "#F28E2B", "#E15759", "#76B7B2", "#59A14F", "#495057"]

    # 1. Tone S-Curves (L* vs EV)
    for idx, res in enumerate(film_results):
        ax_tone.plot(evs, res["gray"]["L"], marker="o", markersize=3, label=res["name"], color=colors[idx % len(colors)])
    ax_tone.axvline(0.0, color="#888888", linestyle="--", linewidth=0.8)
    ax_tone.set_title("Gray Wedge Tone Curve (CIELAB L* vs EV)")
    ax_tone.set_xlabel("Exposure (EV)")
    ax_tone.set_ylabel("CIELAB L*")
    ax_tone.grid(alpha=0.25)
    ax_tone.legend(fontsize=8)

    # 2. Neutral Axis Chroma Drift (a* vs b*)
    for idx, res in enumerate(film_results):
        a = np.array(res["gray"]["a"])
        b = np.array(res["gray"]["b"])
        ax_chroma.plot(a, b, marker=".", label=res["name"], color=colors[idx % len(colors)])
    ax_chroma.axhline(0.0, color="#888888", linestyle="--", linewidth=0.8)
    ax_chroma.axvline(0.0, color="#888888", linestyle="--", linewidth=0.8)
    ax_chroma.set_title("Gray Axis Color Balance (a* vs b*)")
    ax_chroma.set_xlabel("a* (Green <-> Red)")
    ax_chroma.set_ylabel("b* (Blue <-> Yellow)")
    ax_chroma.set_xlim(-14, 14)
    ax_chroma.set_ylim(-14, 14)
    ax_chroma.grid(alpha=0.25)
    ax_chroma.legend(fontsize=8)

    # 3. ColorChecker a* vs b* shift for Standard vs Vivid vs Warm
    ref_lab = np.array(film_results[0]["cc"]["cc_ref_lab"])
    ax_hue.scatter(ref_lab[:18, 1], ref_lab[:18, 2], c="black", marker="x", s=28, label="D65 Reference")
    for idx, res in enumerate(film_results):
        if res["name"] == "Mono":
            continue
        cc_lab = np.array(res["cc"]["cc_lab"])
        ax_hue.scatter(cc_lab[:18, 1], cc_lab[:18, 2], s=18, alpha=0.8, label=res["name"], color=colors[idx % len(colors)])
    ax_hue.axhline(0.0, color="#888888", linestyle="--", linewidth=0.6)
    ax_hue.axvline(0.0, color="#888888", linestyle="--", linewidth=0.6)
    ax_hue.set_title("ColorChecker 18 Chromatic Patches (a* vs b*)")
    ax_hue.set_xlabel("a*")
    ax_hue.set_ylabel("b*")
    ax_hue.grid(alpha=0.25)
    ax_hue.legend(fontsize=8)

    # 4. Grain Std Across Luminance + Axial FFT Ratio
    names = [r["name"] for r in film_results]
    x = np.arange(len(names))
    w = 0.25
    ax_fft.bar(x - w, [r["grain_dark"]["resid_std_255"] for r in film_results], width=w, label="Dark (0.045)")
    ax_fft.bar(x, [r["grain_mid"]["resid_std_255"] for r in film_results], width=w, label="Mid (0.180)")
    ax_fft.bar(x + w, [r["grain_bright"]["resid_std_255"] for r in film_results], width=w, label="Bright (0.540)")
    ax_fft.set_xticks(x)
    ax_fft.set_xticklabels(names, fontsize=9)
    ax_fft.set_title("Emulsion Grain Residual Std (0-255)")
    ax_fft.set_ylabel("Std (DN)")
    ax_fft.grid(axis="y", alpha=0.25)
    ax_fft.legend(fontsize=8)

    fig.tight_layout(rect=[0, 0, 1, 0.96])
    fig.savefig(os.path.join(out_dir, "dashboard_film.png"))
    plt.close(fig)


def _save_standard_dashboard(out_dir: str, std_results: List[Dict[str, Any]], evs: np.ndarray) -> None:
    if not std_results:
        return
    fig, (ax_tone, ax_de) = plt.subplots(1, 2, figsize=(13, 5), dpi=130)
    fig.suptitle("Darkbag Color Lab — Standard Rendering Engines", fontsize=13, fontweight="bold")
    for res in std_results:
        ax_tone.plot(evs, res["gray"]["L"], marker="o", markersize=3, label=res["name"])
    ax_tone.axvline(0.0, color="#888888", linestyle="--", linewidth=0.8)
    ax_tone.set_title("Tone Curve (L* vs EV)")
    ax_tone.set_xlabel("EV")
    ax_tone.set_ylabel("CIELAB L*")
    ax_tone.grid(alpha=0.25)
    ax_tone.legend(fontsize=8)

    names = [r["name"] for r in std_results]
    means = [r["cc"]["mean_de00"] for r in std_results]
    ax_de.bar(names, means, color="#4E79A7")
    ax_de.set_title("ColorChecker Mean ΔE00")
    ax_de.set_ylabel("Mean ΔE00")
    ax_de.tick_params(axis="x", rotation=15)
    ax_de.grid(axis="y", alpha=0.25)

    fig.tight_layout(rect=[0, 0, 1, 0.94])
    fig.savefig(os.path.join(out_dir, "dashboard_standard.png"))
    plt.close(fig)


def _save_contact_sheet(out_dir: str, thumbnails: List[Dict[str, Any]]) -> None:
    if not thumbnails:
        return
    cols = 2
    rows = len(thumbnails)
    fig, axes = plt.subplots(rows, cols, figsize=(10, 2.6 * rows), dpi=120)
    if rows == 1:
        axes = np.array([axes])
    fig.suptitle("Darkbag Color Lab — Synthetic ColorChecker & Gray Wedge Contact Sheet", fontsize=13, fontweight="bold")
    for r, item in enumerate(thumbnails):
        axes[r, 0].imshow(np.clip(item["gray_img"], 0.0, 1.0))
        axes[r, 0].set_title(f"{item['label']} — Gray Wedge", fontsize=9)
        axes[r, 0].axis("off")

        axes[r, 1].imshow(np.clip(item["cc_img"], 0.0, 1.0))
        axes[r, 1].set_title(f"{item['label']} — ColorChecker + Skin", fontsize=9)
        axes[r, 1].axis("off")

    fig.tight_layout(rect=[0, 0, 1, 0.96])
    fig.savefig(os.path.join(out_dir, "contact_sheet.png"))
    plt.close(fig)


def write_reports(
    out_dir: str,
    summary: Dict[str, Any],
    evs: np.ndarray,
    thumbnails: List[Dict[str, Any]],
) -> None:
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "color_lab_report.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2, ensure_ascii=False)

    lines: List[str] = [
        "# Darkbag Color Lab Calibration Report",
        "",
        f"**Overall Status**: `{summary['overall_status']}`",
        "",
    ]

    if summary.get("shader_checks"):
        lines.extend(["## GLSL Shader Checks", ""])
        for sc in summary["shader_checks"]:
            lines.append(f"- `{sc['name']}`: **{sc['status']}** ({sc['detail']})")
        lines.append("")

    if summary.get("film"):
        lines.extend([
            "## Modern Film Stocks",
            "",
            "| Stock | Status | 0EV L* | Mid Chroma | Mean ΔE00 | Skin Hue | Grain Mid (std/FFT) | Halation R/G/B | Neg Mask |",
            "| --- | --- | ---: | ---: | ---: | --- | --- | --- | --- |",
        ])
        for r in summary["film"]:
            g = r["gray"]
            cc = r["cc"]
            gm = r["grain_mid"]
            hal = r["halation"]
            neg = r.get("negative")
            neg_str = "Slide" if neg is None else f"R>G>B={neg['base_r']:.2f}/{neg['base_g']:.2f}/{neg['base_b']:.2f}"
            lines.append(
                f"| {r['name']} | **{r['status']}** | {g['mid_gray_L']:.1f} | {g['max_mid_chroma']:.2f} | "
                f"{cc['mean_de00']:.2f} | {cc['skin_hue_min']:.0f}°–{cc['skin_hue_max']:.0f}° | "
                f"{gm['resid_std_255']:.2f} / {gm['axial_fft_ratio']:.4f} | "
                f"{hal['ring_r_255']:.1f}/{hal['ring_g_255']:.1f}/{hal['ring_b_255']:.1f} | {neg_str} |"
            )
        lines.append("")

    if summary.get("film_distinctiveness"):
        lines.extend(["## Modern Film Inter-Stock Distinctiveness (Mean ColorChecker ΔE00)", ""])
        names = list(summary["film_distinctiveness"].keys())
        lines.append("| Stock | " + " | ".join(names) + " |")
        lines.append("| --- | " + " | ".join(["---:"] * len(names)) + " |")
        for n1 in names:
            row = [f"{summary['film_distinctiveness'][n1][n2]:.2f}" for n2 in names]
            lines.append(f"| {n1} | " + " | ".join(row) + " |")
        lines.append("")

    if summary.get("standard"):
        lines.extend([
            "## Standard Color Engines",
            "",
            "| Engine | Status | 0EV L* | Max Mid Chroma | Mean ΔE00 | Max Grad Step |",
            "| --- | --- | ---: | ---: | ---: | ---: |",
        ])
        for r in summary["standard"]:
            g = r["gray"]
            cc = r["cc"]
            gr = r["gradient"]
            lines.append(
                f"| {r['name']} | **{r['status']}** | {g['mid_gray_L']:.1f} | {g['max_mid_chroma']:.2f} | "
                f"{cc['mean_de00']:.2f} | {gr['max_step']:.4f} |"
            )
        lines.append("")

    if summary.get("log"):
        lines.extend([
            "## Log Curves",
            "",
            "| Log Curve | Status | 18% Gray Code | Monotonic Drops | Max Grad Step |",
            "| --- | --- | ---: | ---: | ---: |",
        ])
        for r in summary["log"]:
            g = r["gray"]
            gr = r["gradient"]
            mid_code = float(np.mean(g["srgb"][10]))
            lines.append(
                f"| {r['name']} | **{r['status']}** | {mid_code:.3f} | {g['monotonic_drops']} | {gr['max_step']:.4f} |"
            )
        lines.append("")

    with open(os.path.join(out_dir, "color_lab_report.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines))

    _save_film_dashboard(out_dir, summary.get("film", []), evs)
    _save_standard_dashboard(out_dir, summary.get("standard", []), evs)
    _save_contact_sheet(out_dir, thumbnails)
