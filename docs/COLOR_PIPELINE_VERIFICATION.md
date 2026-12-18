# Darkbag Color Pipeline Verification & Real-Device GPU Testing Guide

Darkbag uses a **two-layer controlled synthetic verification architecture** so any color pipeline (`ColorLook.Everyday`, `ColorLook.ModernFilm`, `ColorLook.Standard`, `ColorLook.LogLut`, and future looks) can be objectively evaluated without relying on ad-hoc real-world snapshots:

1. **Layer 1 — Desktop Color Lab (`tools/color_lab/`)**: Compiles Darkbag's pure C++ color math (`FilmEngine.cpp`, `ColorPipeMath.cpp`) directly on Linux/macOS, feeds 5 controlled Linear Rec.2020 synthetic targets, validates GLSL fragment shaders with `glslangValidator`, and outputs quantitative PASS/WARN/FAIL reports plus visual dashboards in seconds.
2. **Layer 2 — On-Device GPU Parity (`ColorPipelineGpuParityTest`)**: An Android instrumented test that compares the production GPU path against a CPU reference for Bayer DNG, then checks CPU-only Linear DNG and TIFF paths separately. Run it on real mobile GPU drivers (Mali, Adreno, Xclipse, PowerVR).

---

## Layer 1: Desktop Color Lab (`tools/color_lab/`)

### Everyday and natural detail

Run the [Everyday calibration and Sabre shader checks](../tools/color_lab/EVERYDAY.md) separately from `run_color_lab.py`. The reference samples the shipped RGB16 table, not a user-installed LUT. Engine 5 identifies Everyday in edits and presets; its internal F-Log2 index 3 and `builtin://everyday-v1` URI are execution parameters only. RAWVID uses the reserved `builtin:5` header token. Keep 0–3 as legacy identities and 4 as Film. Never overwrite an old edit just by opening the selector.

On device, run `everyday_matchesCpuAndRejectsInvalidBuiltinRecipes` to check the Bayer path, including bare-Log and invalid-recipe controls. Check live preview, single-frame, HDR+, multi-camera and darkroom JPEG against the same exposure and white balance. Reopen an Everyday capture, a saved legacy engine, and a Film preset. Switch a RAWVID with a user LUT to Everyday, reopen and compare its thumbnail, playback, exported MP4 and CinemaDNG frame. Verify Film remains available for CinemaDNG still JPEG but cannot be silently discarded by MP4 export.

Compare 1× and cropped zoom with Sabre off, strength 0, and the 0.15 default. Record the actual backend for each run and inspect bright/dark overshoot, foliage texture and flat-field noise separately. The desktop compute test only exercises Pass 4; verify the production Pass 3 bypass and texture handoff on hardware. Compilation, NumPy half-node simulation and desktop GLES do not establish mobile GPU parity.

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

The [instrumented tests](../app/src/androidTest/java/top/maary/darkbag/color/ColorPipelineGpuParityTest.kt) synthesize a `512×512` 16-bit RGGB Bayer DNG via `ColorProcessor.nativeWriteRawImageDng`. No external sample photos are needed.

`useGpu` requests a backend. The return value from [`processRaw`](../app/src/main/cpp/native-lib.cpp) identifies the color renderer that actually produced the output, not the RAW decoder or JPEG encoder:

| Result | Meaning | Test expectation |
| --- | --- | --- |
| `0` | GPU rendered successfully | Required for every GPU parity sample. |
| `1` | CPU rendered successfully, by request or fallback | Required for every CPU reference. A GPU request returning `1` **fails parity**, regardless of PSNR. |
| `-1` | Could not decode, render or save | Never count as a fallback success. |

**Bayer parity:** The test checks the backend and a non-constant gray wedge before comparing images.

1. `filmStocks_grainOff_gpuMatchesCpu` — all 6 Modern Film stocks (`PSNR >= 34 dB`, `meanAbsDiff <= 4.0/255`).
2. `filmStocks_grainOn_gpuHasNoPeriodicGridOrColorCast` — grain must change the output; all 6 stocks on flat 18% gray (`meanDrift <= 1.8/255`, `rgbCastDrift <= 2.2/255`, `lineCorrRatio <= 0.30`).
3. `filmStocks_negativeView_gpuMatchesCpuAndHasOrangeMask` — all 5 non-slide stocks (`PSNR >= 33 dB`, C-41 orange mask `R > G > B` on color negatives).
4. `standardColorEngines_gpuMatchesCpu` — Standard engines `0..3` (`PSNR >= 38 dB`).
5. `logCurves_gpuMatchesCpu` — `F-Log2`, `S-Log3`, `V-Log` (`PSNR >= 38 dB`).

**Fallback and failure controls** (not GPU parity evidence):

- `linearDng_cpuFallbackPreservesFilmRecipe` uses the [single-frame Halide route](../app/src/main/cpp/HdrPlusJNI.cpp) and native `write_dng` to generate a lossless Linear DNG. It checks the main image's `PhotometricInterpretation = 34892` and reopens the bytes through LibRaw. With GPU requested, this CPU-only path must return `1`. Mono must neutralize a red patch (channel means within 2/255 of green), and changing only the last packed film parameter from −1 to +1 EV must increase the 18% gray patch's green mean by more than 1/255. Identical outputs indicate a discarded or truncated recipe.
- `bayerDng_tiffReportsCpuFallbackAndWriteFailure` requests GPU rendering to a TIFF file. A nonempty TIFF and `1` are required. Using a directory as the output file must return `-1`.
- `invalidDng_reportsFailureNotFallback` requires `-1` for invalid RAW bytes under both backend requests.

### Prerequisites

1. Enable **Developer Options → USB Debugging** (or **Wireless Debugging**) on the test phone.
2. Verify device connection:
   ```bash
   adb devices
   ```

### Method 1: Single-Command Gradle Run (Recommended)

Runs only `ColorPipelineGpuParityTest` on the connected device:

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
   CPU/GPU comparison pairs save `<tag>_cpu.png`, `<tag>_gpu.png`, `<tag>_diff10x.png`, and suite-level `parity_report_*.json`. Grain-on comparisons save GPU PNGs; fallback and failure controls use instrumentation assertions only.
3. Record the device model, build revision, instrumentation result and the `ColorPipelineParity` log lines (`useGpu` and `ret`) from the **same run**. Old PNGs, a passing desktop report, compiled test APKs or successful CPU controls alone do not establish GPU parity. If no phone was connected, report Layer 2 as **not run**.

### Troubleshooting Common Real-Device Failures

- **`Expected native GPU execution (ret == 0), got 1`**: The sample ran on CPU. Check GPU availability, shader compilation and render/readback failures with `adb logcat -s ColorPipelineParity ColorProcessorNative GpuFilmPipeline GpuColorPipeEngine GpuProgram`.
- **`Expected native CPU execution (ret == 1), got 0`**: Check that the installed native library implements the current backend contract. Older builds returned `0` for CPU success too.
- **`GPU grain periodic grid detected` / `RGB cast drift too large`**: Indicates a GPU driver precision issue (e.g., `mediump` 16-bit integer/float overflow or texture wrap/filter mismatch) in `GpuFilmShader.h`.
- **Low PSNR on a single stock or engine**: Inspect `<tag>_diff10x.png` to distinguish spatial alignment/MTF edge differences from tone/LUT divergence.

---

## Adding a New `ColorLook` Pipeline to Verification

1. Add the pipeline runner branch in `tools/color_lab/color_lab_cli.cpp` and register its configuration + expected profile in `tools/color_lab/run_color_lab.py`.
2. Add a corresponding CPU-vs-GPU parity test in `app/src/androidTest/java/top/maary/darkbag/color/ColorPipelineGpuParityTest.kt`.
3. Run Layer 1 (`run_color_lab.py --pipelines all --check-shaders`) and Layer 2 (`ColorPipelineGpuParityTest`) before committing.
