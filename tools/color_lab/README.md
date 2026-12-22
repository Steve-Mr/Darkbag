# Darkbag Color Lab (`tools/color_lab`)

Controlled synthetic calibration & regression suite for Darkbag's C++ and GLSL color pipelines (`ModernFilm`, `Standard` engines, `Log` curves, and `3D LUT`s).

## Quick Start

```bash
python3 tools/color_lab/run_color_lab.py --pipelines all --check-shaders
```

Outputs are written to `tools/color_lab/out/` (git-ignored):
- `color_lab_report.md` / `color_lab_report.json`
- `dashboard_film.png`
- `dashboard_standard.png`
- `contact_sheet.png`

For full methodology, metric thresholds, and on-device GPU parity testing instructions, see [`docs/COLOR_PIPELINE_VERIFICATION.md`](../../docs/COLOR_PIPELINE_VERIFICATION.md).
