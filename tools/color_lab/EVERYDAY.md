# Everyday v1 desktop calibration

Run offline from the repository root with Python 3, NumPy and g++ (C++17):

```sh
python3 -B tools/color_lab/check_everyday.py --lut app/src/main/cpp/color/everyday-v1.rgb16le
```

The test compiles the desktop color lab CLI in a temporary directory for the
Standard engine 2 reference. It generates the held-out R3 D65 Lab rings (1,060
in-gamut colors and 224 synthetic skin colors) at nine exposures, −1 to +1 EV
in ¼-stop steps. The separate neutral wedge spans ±8 EV around 18% in 1/16 stops.

Linear Rec.2020 channels use F-Log2 (project index 3). The headerless 64³
little-endian RGB UNORM16 table has red varying fastest. Trilinear interpolation
at `63 * code` returns encoded sRGB. The second run rounds nodes to binary16
before interpolation. Both runs simulate the LUT in NumPy; neither measures
device shader precision. Any failed gate exits nonzero.

| Metric | Gate | v1 UNORM16 | v1 half nodes |
|---|---:|---:|---:|
| 18% gray L* | 50–56 | 50.75286 | 50.75344 |
| Peak neutral C* | ≤2 | 1.01180 | 0.99430 |
| Neutral L* drops larger than 0.001 | 0 | 0 | 0 |
| Median color ΔE00 vs Standard at 0 EV | 1.5–3.5 | 1.95705 | 1.95511 |
| P95 color drift within ±0.5 EV | ≤1.5 | 0.25096 | 0.25729 |
| P95 color drift within ±1 EV | ≤3 | 0.45528 | 0.45699 |
| Worst skin drift within ±1 EV | ≤3.5 | 1.32421 | 1.31034 |

For the last four rows, normalize linear sRGB to Y = 0.18 before Lab conversion.
Drift is each sample's maximum ΔE00 from its own 0 EV result before aggregating.
These synthetic checks measure exposure stability, not portrait preference.

For the separate pre-grading Sabre Pass 4 test, use EGL/GLES 3.1 with RGBA16F
readback. The executable prints the renderer, texture and noise ratios:

```sh
g++ -std=c++17 -Iapp/src/main/cpp tools/color_lab/sabre_mtf_test.cpp -lEGL -lGLESv2 -o /tmp/sabre_mtf_test
EGL_PLATFORM=surfaceless /tmp/sabre_mtf_test
```
