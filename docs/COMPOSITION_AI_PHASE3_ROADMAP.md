# Darkbag Composition AI — Phase 3 Roadmap

## 1. Strategic Positioning

Darkbag splits composition assistance into three decoupled phases so that zero-overhead shooting UX ships first and heavyweight AI remains strictly optional:

| Phase | Scope | Status |
| :--- | :--- | :--- |
| **Phase 1** | Parametric geometric grids, minimalist vector pose/placement silhouettes, live IMU pitch/roll HUD, reference-image Onion Skin / Sobel edge-trace, and orthogonal `ScenePreset` linkage | Implemented on `feat/composition-templates-phase1` |
| **Phase 2** | Continuous 30 fps skeleton/subject tracking (MediaPipe BlazePose / YOLO11n-pose) for live pose matching | Intentionally deferred |
| **Phase 3** | Smart aesthetic framing recommendation & on-demand on-device VLM photography coach | Future roadmap (this document) |

Phase 1 establishes the stable rendering and interaction substrate (`CompositionTemplate`, `CompositionOverlayView`, `CameraCompositionController`, and `ScenePreset.compositionTemplateId`). Any future Phase 3 intelligence should feed suggestions into this existing UI layer rather than coupling ML runtimes to `CameraFragment` or `HdrPlusProcessingService`.

---

## 2. Track A — On-Device Aesthetic Framing & Pan/Zoom Recommendation

**Goal:** Automatically analyze a low-resolution preview frame and suggest **pan left/right, tilt up/down, or zoom in/out** to reach a stronger composition without locking the user into a fixed template.

### Candidate Open-Source Foundations
- **GAIC** (`bo-zhang-cs/GAIC-Pytorch`): Grid Anchor-based Image Cropping. Evaluates a dense grid of candidate crop boxes inside the current frame; high-scoring crops directly encode pan + zoom deltas relative to the viewfinder.
- **CACNet** (`bo-zhang-cs/CACNet-Pytorch`): *"Composing Photos Like a Photographer"* (CVPR). Combines composition pattern classification with anchor-point crop regression.
- **CADB / SAMP-Net** (`bcmi/Image-Composition-Assessment-Dataset-CADB`): Fine-art composition dataset and saliency-augmented multi-pattern network. Useful for predicting *which* Phase 1 `GeometryKind` best matches the current scene.
- **Human-Centric Cropping** (`bcmi/Human-Centric-Image-Cropping`): Enforces subject/body-integrity constraints so recommendations avoid awkward head/joint cuts.
- **PhotoGuider** (`NTUneillee/PhotoGuider`) & **PPC** (`vivoCameraResearch/PPC-Official`): Longer-term research references extending 2D crop scoring into interpretable criteria and 3D camera-perspective recommendations.
- **Index:** `bcmi/Awesome-Aesthetic-Evaluation-and-Cropping`.

### Mobile Deployment Architecture
- Replace heavyweight research backbones with **MobileNetV3-Small / ShuffleNetV2** trained/distilled on GAICD + CADB.
- Export to **LiteRT (TFLite)** FP16/INT8 running on the **GPU delegate**.
- Feed downsampled preview frames (`~224×224` or `256×256`) at **2–5 fps** (throttled when device thermal headroom drops or during HDR+ capture).
- Target inference budget: **20–50 ms/frame**, binary footprint **< 8 MB**.

### UX Mapping to Phase 1 Overlay
- Compute offset `(dx, dy)` and scale delta `zoomRatio` between the top-1 recommended crop box and the full viewfinder.
- Render a subtle floating target bracket and directional arrow inside `CompositionOverlayView`, snapping to `colorTertiary` when aligned within tolerance.
- Suppress recommendations automatically during active touch-to-focus, manual dial adjustment, or Reference Adjust Mode.

---

## 3. Track B — On-Demand On-Device VLM Photography Coach

**Goal:** Provide semantic, scene-aware **placement & posing advice** (e.g., *"Move the coffee cup slightly lower-right and step lower to catch window backlight"*) triggered explicitly by the user—never continuously in the background.

### Candidate Open-Source Models
- **FastVLM-0.5B** (Apple): Hybrid FastViT visual encoder designed to shrink high-resolution image encoding latency.
- **SmolVLM2 (256M / 500M)** (Hugging Face): Compact multimodal architectures tuned for mobile/browser memory envelopes.
- **Gemma 3n / Qwen2.5-VL small quantized variants**: Strong instruction-following for structured JSON output.

### Runtime & Hardware Partitioning
- **LiteRT-LM** (or **MNN** / **ExecuTorch**): Split-delegate execution keeps memory bandwidth and heat manageable:
  - Vision encoder -> **GPU delegate (INT8)**
  - Language decoder -> **NPU (Hexagon / APU) or optimized CPU (INT4)**
- **Strict Single-Shot Trigger UX:**
  - User taps an optional Coach button (or holds steady when prompted).
  - Single preview frame captured asynchronously -> **200–800 ms** TTFT target.
  - Model outputs a compact structured suggestion card (1–2 concise actionable bullets + optional recommended `CompositionTemplate` ID and `LensType`).
- **Model Delivery:** Optional downloadable extension pack (300 MB–1 GB+) managed outside the base APK so Darkbag remains lightweight for photographers who do not opt in.

---

## 4. Architectural Contracts & Guardrails

Any Phase 3 implementation MUST uphold Darkbag's architectural invariants (`AGENTS.md`):

1. **Zero UI-Thread Blocking (Invariant 4):** All frame sampling, model loading, and inference run on dedicated background dispatchers/executors. Preview Surface delivery and shutter dispatch take strict priority.
2. **Pipeline Isolation (Invariant 1):** Composition AI never touches `HdrPlusProcessingService`, `ColorProcessor`, DNG output, or native `app/src/main/cpp/hdr-plus`.
3. **Thermal & Power Discipline:**
   - Pause inference while `isBurstActive` or `pendingForegroundTasksCount > 0`.
   - Respect `PowerManager.thermalStatusListener` to gracefully step down FPS (Track A) or disable auto-suggestions (Track B) under `THERMAL_STATUS_MODERATE+`.
4. **Proposed Decoupled Interface:**
   ```kotlin
   sealed interface CompositionSuggestion {
       data class FramingVector(
           val targetRectNorm: RectF,
           val recommendedLens: LensType?,
           val confidence: Float
       ) : CompositionSuggestion

       data class CoachTip(
           val message: String,
           val suggestedTemplateId: String? = null,
           val recommendedLens: LensType? = null
       ) : CompositionSuggestion
   }

   interface CompositionSuggestionProvider {
       val isAvailable: Boolean
       suspend fun analyzeFrame(frame: PreviewFrameSnapshot): CompositionSuggestion?
       fun release()
   }
   ```
   `CompositionOverlayView` consumes `CompositionSuggestion` purely as passive render state, keeping Phase 1 deterministic guides functional with zero ML dependency.
