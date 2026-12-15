# Darkbag Color Pipeline Verification & Real-Device GPU Testing Guide

Darkbag uses a **two-layer controlled synthetic verification architecture** so any color pipeline (`ColorLook.ModernFilm`, `ColorLook.Standard`, `ColorLook.LogLut`, and future looks) can be objectively evaluated without relying on ad-hoc real-world snapshots:

1. **Layer 1 — Desktop Color Lab (`tools/color_lab/`)**: Compiles Darkbag's pure C++ color math (`FilmEngine.cpp`, `ColorPipeMath.cpp`) directly on Linux/macOS, feeds 5 controlled Linear Rec.2020 synthetic targets, validates GLSL fragment shaders with `glslangValidator`, and outputs quantitative PASS/WARN/FAIL reports plus visual dashboards in seconds.
2. **Layer 2 — On-Device GPU Parity (`ColorPipelineGpuParityTest`)**: An Android Instrumented Test (`androidTest`, excluded from release APKs) that synthesizes a 16-bit Bayer RGGB calibration DNG on-device and verifies `useGpu = true` against `useGpu = false` on real mobile GPU drivers (Mali, Adreno, Xclipse, PowerVR).

---

## Layer 1: Desktop Color Lab (`tools/color_lab/`)

### Synthetic Calibration Targets (Linear Rec.2020)

| Target | Specification | Primary Checks |
| --- | --- | --- |
| **1. 21-Step Gray Wedge** | `-5.0 EV` to `+5.0 EV` (`0.5 EV` steps, `0 EV = 0.18`) | 0 EV mid-gray `L*`, monotonicity, highlight roll-off, neutral axis `a*/b*` drift, monochrome `R=G=B` |
| **2. ColorChecker 24 + 6 Skin Tones** | Standard D65 24 patches + Fitzpatrick I–VI skin ramp | `ΔE00` accuracy (neutral engines) or style distinctiveness matrix (film), skin hue safety (`20°–84°`) |
| **3. Uniform Gray Fields (256×256)** | Dark (`0.045`), Mid (`0.18`), Bright (`0.54`) | Grain zero-mean (`drift <= 1.0/255`), RGB cast drift (`<= 1.5/255`), 2D FFT axial grid power (`<= 0.08`), line-correlation ratio (`<= 0.25`) |
| **4. Halation Target** | Dark field (`0.005`) + `+5 EV` (`6.0`) circular hotspot | Red-orange spectral decay (`R > G > B`), zero leakage on `Mono` / `halation = 0` |
| **5. Continuous Gradient Ramp** | Smooth exposure (`0.002..2.5`) + hue sweep (`512×64`) | NaN/Inf count (`0`), max step discontinuity (`<= 0.08`), LUT/curve banding |

### Running Desktop Verification

```bash
# Run all pipelines + GLSL shader precision/syntax checks
python3 tools/color_lab/run_color_lab.py --pipelines all --check-shaders

# Run only Modern Film or Standard Engines
python3 tools/color_lab/run_color_lab.py --pipelines film
python3 tools/color_lab/run_color_lab.py --pipelines standard
```

Generated artifacts in `tools/color_lab/out/` (git-ignored):
- `color_lab_report.md` & `color_lab_report.json`
- `dashboard_film.png` (S-curves, `a*/b*` gray balance, ColorChecker `a*/b*`, grain envelope)
- `dashboard_standard.png`
- `contact_sheet.png`

---

## Layer 2: Real-Device GPU Parity Testing (`androidTest`)

Desktop tests cannot catch mobile GLES 3.0 driver bugs (for example, ARM Mali's 16-bit `mediump uint` bit-shift overflow that corrupted `pcg3d` grain on-device). **Always run Layer 2 on a real device after modifying `GpuFilmShader.h`, `GpuFilmPipeline.cpp`, `GpuColorPipeShader.h`, or `GpuColorPipeEngine.cpp`.**

### What `ColorPipelineGpuParityTest` Verifies

Located at `app/src/androidTest/java/top/maary/darkbag/color/ColorPipelineGpuParityTest.kt`:
- Synthesizes a `512×512` 16-bit RGGB Bayer DNG in app cache via `ColorProcessor.nativeWriteRawImageDng` (no external sample photos needed).
- Asserts `ColorProcessor.processRaw(..., useGpu = true)` returns `0` (native GPU success, **not** silent CPU fallback `1`).
- Verifies:
  1. `filmStocks_grainOff_gpuMatchesCpu` — all 6 Modern Film stocks (`PSNR >= 34 dB`, `meanAbsDiff <= 4.0/255`).
  2. `filmStocks_grainOn_gpuHasNoPeriodicGridOrColorCast` — all 6 stocks on flat 18% gray (`meanDrift <= 1.8/255`, `rgbCastDrift <= 2.2/255`, `lineCorrRatio <= 0.30`).
  3. `filmStocks_negativeView_gpuMatchesCpuAndHasOrangeMask` — all 5 non-slide stocks (`PSNR >= 33 dB`, C-41 orange mask `R > G > B`).
  4. `standardColorEngines_gpuMatchesCpu` — Standard engines `0..3` (`PSNR >= 38 dB`).
  5. `logCurves_gpuMatchesCpu` — `F-Log2`, `S-Log3`, `V-Log` (`PSNR >= 38 dB`).

### Prerequisites

1. Enable **Developer Options → USB Debugging** (or **Wireless Debugging**) on the test phone.
2. Verify device connection:
   ```bash
   adb devices
   ```

### Method 1: Single-Command Gradle Run (Recommended)

Runs only `ColorPipelineGpuParityTest` on the connected device (typically 20–40 seconds):

```bash
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=top.maary.darkbag.color.ColorPipelineGpuParityTest
```

If multiple devices/emulators are attached, select a specific serial with `ANDROID_SERIAL`:

```bash
ANDROID_SERIAL=<device-serial> ./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=top.maary.darkbag.color.ColorPipelineGpuParityTest
```

### Method 2: Build Once, Test Across Multiple Phones (Mali / Adreno)

Compile the debug & test APKs once, then run on any number of phones without re-running Gradle:

```bash
./gradlew assembleDebug assembleDebugAndroidTest

adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb -s <serial> shell am instrument -w \
  -e class top.maary.darkbag.color.ColorPipelineGpuParityTest \
  top.maary.darkbag.test/androidx.test.runner.AndroidJUnitRunner
```

### Inspecting On-Device Reports & Diff Heatmaps

1. **Gradle HTML Test Report**:
   - Open `app/build/reports/androidTests/connected/debug/index.html`
2. **Pull CPU vs GPU Images, 10× Diff Heatmaps & JSON Parity Report**:
   ```bash
   adb pull /sdcard/Android/data/top.maary.darkbag/files/color_lab_parity/ ./color_lab_device_out/
   ```
   Each test pair saves `<tag>_cpu.png`, `<tag>_gpu.png`, `<tag>_diff10x.png`, and `parity_report_*.json`.

### Troubleshooting Common Real-Device Failures

- **`Expected native GPU execution (ret == 0), got 1`**: The GPU shader failed to compile/link or `GpuColorPipeEngine` fell back to CPU. Check `adb logcat -s GpuFilmPipeline GpuColorPipeEngine GpuProgram` for the GLSL compiler error.
- **`GPU grain periodic grid detected` / `RGB cast drift too large`**: Indicates a GPU driver precision issue (e.g., `mediump` 16-bit integer/float overflow or texture wrap/filter mismatch) in `GpuFilmShader.h`.
- **Low PSNR on a single stock or engine**: Inspect `<tag>_diff10x.png` to distinguish spatial alignment/MTF edge differences from tone/LUT divergence.

---

## Adding a New `ColorLook` Pipeline to Verification

1. Add the pipeline runner branch in `tools/color_lab/color_lab_cli.cpp` and register its configuration + expected profile in `tools/color_lab/run_color_lab.py`.
2. Add a corresponding CPU-vs-GPU parity test in `app/src/androidTest/java/top/maary/darkbag/color/ColorPipelineGpuParityTest.kt`.
3. Run Layer 1 (`run_color_lab.py --pipelines all --check-shaders`) and Layer 2 (`ColorPipelineGpuParityTest`) before committing.
