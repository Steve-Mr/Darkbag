# Expressive Bento 2.0 Refinement Master Specification (防漂移实施大纲)

> **Purpose**: Single source of truth for the post-v2 refinement pass on Darkbag. Always re-read this document before starting or resuming any stage (especially after context compaction) so no decision drifts and no explicitly excluded feature is accidentally implemented.

- **Branch**: `feat/bento-m3-expressive` (PR [#368](https://github.com/Steve-Mr/Darkbag/pull/368))
- **Baseline HEAD**: `1ce518d8` (Expressive Bento 2.0 Phases A–E complete, 875/875 unit tests passing, 0 warnings)
- **HTML Demo**: **DO NOT update** `docs/expressive_bento_v2_demo.html` (frozen as historical reference).
- **Mandatory Policy**: Strict compliance with `AGENTS.md` Invariants 1–6 (especially Invariant 5 single-language `@string/...`, `tools:text`, zero UI-thread blocking, portrait/landscape ViewBinding parity, dual-loop `design_and_code_reviewer` `VERDICT: APPROVED`, 3 quality gates, atomic commit + push per stage).

---

## 1. Scope Matrix (Included vs. Explicitly Excluded)

### Included (Finalized)

| ID | Area | Decision |
|----|------|----------|
| **R1** | Viewer Layout Bugs | Fix bottom text clipping in `Widget.Darkbag.Bento.ViewerTile` and cancel-button wrapping in `fragment_image_viewer.xml` (portrait + landscape). |
| **R2** | Connected Lens Option B & Unified Squircle | Keep `MaterialButtonGroup.Connected` on lens strip, switch **outer corners to rounded rectangle (`14dp`)** instead of ellipse/pill (`24dp`), inner connected corners `6dp` (or M3E inner corner state list). Revert `mode_switch_button` & `camera_switch_button_alt` from `24dp` circles to `14dp` porcelain squircles (`14dp` resting ↔ `10dp` active). |
| **R3** | Full-Tile Liquid Meter PRO Blocks | Remove bottom thin progress rail on `ProTelemetryButton`. Turn the entire rounded Bento tile into a live liquid fill meter (Auto = pure porcelain; unipolar ISO/S/MF = L→R fill with dual-ink `clipRect`; bipolar EV/WB = center-outward from `0.5`). |
| **R4** | Expanded Dynamic Color (`ExpressiveColorHarmonizer`) | Use full M3 Dynamic Color roles (`primaryFixed`/`secondaryFixed`/`tertiaryFixed`, `inverseSurface`/`inverseOnSurface`, 5-step `surfaceContainerLowest..Highest`) plus `MaterialColors.harmonize(seedColor, colorPrimary)` for semantic optical accents (Film Amber, Optical Cyan, Darkroom Signal Red, Focus/Lock Emerald). |
| **R5** | 3-Tier Structural Personality + In-Place Dial + Half-Frame Shutter Preview | True 2D layout divergence for `P&S` / `FILM` / `PRO`, in-place morphing dial replacing lower deck rows to minimize/eliminate viewfinder jump, and `ExpressiveShutterButton` physical 2-frame split preview showing Frame 1 thumbnail after capture. |
| **R6** | Color Recipe Bottom Sheet Overhaul | Rebuild `ColorRecipeBottomSheet.kt` content to match the visual standard: `HeroTitle` header + capsule reset button, `Connected` category toggle (`14dp` outer squircle), 2-column visual Look cards with `CameraLookSwatch` + semantic container fill (`strokeWidth = 0`), and `Slider.Medium` for grain/halation. |
| **R7** | Settings Bold Expressive Bento Overhaul | 2×2 visual mini-deck UI tier cards, tall dual optical format cards (`JPG` / `16-bit DNG`), visual Color/LUT/Presets dashboard with `CameraLookSwatch` & oversized `tnum` counts, 2-column compact expressive toggle tile matrix (`BentoSwitchTile`), Half-Frame live composition preview window, and storage/cache visual bar card. |

### Explicitly Excluded (DO NOT IMPLEMENT)

- **NO** updates to `docs/expressive_bento_v2_demo.html`.
- **NO** Camera top EVF status bar *(original idea 7.1 excluded)*.
- **NO** Shutter burst/HDR+ progress halo or edge ring *(original idea 7.3 burst state excluded)*.
- **NO** Shutter vertical/horizontal zoom or EV scrub gesture *(original idea 7.3 scrub gesture excluded)*.
- **NO** Swipe gesture on `P&S` / `FILM` / `PRO` tier button *(original idea 7.4 excluded)*.
- **NO** Inline Film Roll horizontal strip on viewfinder *(original idea 7.5 excluded)*.

---

## 2. Detailed Technical Design Contracts

### R1 — Viewer Layout Bug Fixes
- **`app/src/main/res/values/styles.xml`**:
  - In `Widget.Darkbag.Bento.ViewerTile`, add explicit `android:paddingTop="2dp"` and `android:paddingBottom="2dp"` (or `android:paddingVertical="2dp"`). M3E `TonalButton` defaults to `10–14dp` vertical padding, which previously clipped 2-line telemetry text inside `48dp` rows.
- **`app/src/main/res/layout/fragment_image_viewer.xml` & `layout-land/fragment_image_viewer.xml`**:
  - Raise primary action row height from `48dp` to `minHeight="52dp"` (`layout_height="wrap_content"` or `52dp`) so `btn_3d_lut` and `btn_adjust_tofu` have clean vertical breathing room.
  - On `btn_edit_cancel` and `btn_edit_done`, add `android:paddingHorizontal="6dp"`, `android:minWidth="0dp"`, `android:maxLines="1"`, `android:ellipsize="end"` to override M3E `TonalButton`'s `24dp` horizontal padding and prevent "取消" / "Cancel" from wrapping.

### R2 — Connected Lens Strip Option B & Unified Concentric Squircle Deck
- **Geometry hierarchy**: Outer Bento tray `26dp` → inner tiles & Connected outer ends `14dp` → Connected inner seams `6dp` (active tile morphs toward `10dp`) → Shutter / Gallery tiles `18–20dp`.
- **`app/src/main/res/values/styles.xml`**:
  - Define `Widget.Darkbag.Bento.ButtonGroup.Connected.Squircle` (or update `Widget.Darkbag.Bento.ButtonGroup.Connected`) with `shapeAppearance="@style/ShapeAppearance.Darkbag.BentoTile"` (`14dp` outer rounded rectangle corners, **never** pill/ellipse) and inner connected corner size `6dp` / M3E inner corner state list.
- **`camera_ui_container.xml` & `layout-land/camera_ui_container.xml`**:
  - Set `lens_controls_card` `app:cardCornerRadius="14dp"`.
  - Switch `mode_switch_button` and `camera_switch_button_alt` from `Widget.Darkbag.Bento.CircleButton` (`24dp`) to `14dp` porcelain squircle buttons (`Widget.Darkbag.BentoTile.Button` / `cornerRadius="14dp"`, `minWidth="0dp"`, `padding="0dp"`).
  - Always filter out `MaterialButtonGroup.OVERFLOW_BUTTON_TAG` when counting or iterating children of `MaterialButtonGroup`.
- **`BentoDeckStylingEngine.kt` & `CameraBentoDeckViewTest.kt`**:
  - Update mode/flip button styling and test assertions from `24dp`/`14dp` circle ear back to `14dp`/`10dp` squircle tile.

### R3 — Full-Tile Liquid Meter PRO Parameter Blocks (`ProTelemetryButton`)
- **`app/src/main/java/top/maary/darkbag/ui/ProTelemetryButton.kt`**:
  - Remove the bottom `2.5dp` rail + pill dot drawing completely.
  - Clip canvas to the button's rounded rectangle (`Path` matching current corner radius).
  - **Auto state (`fraction == null`)**: pure porcelain `colorSurface` (dark-theme aware), no liquid fill.
  - **Unipolar mode (`ISO`, `Shutter`, `Focus`)**: left-to-right fill from `0f` to `fraction` (RTL-mirrored) using `colorPrimaryContainer` (or harmonized accent); draw label & value twice with `canvas.clipRect` so text over the filled region renders in `colorOnPrimaryContainer` and text over the unfilled region renders in `colorOnSurface`.
  - **Bipolar mode (`EV`, `WB`)**: center-outward fill from `0.5f`. Left (`< 0.5f`: underexposed / cool) fills with harmonized optical cyan / `tertiaryContainer`; right (`> 0.5f`: overexposed / warm) fills with `primaryContainer` / harmonized amber.
  - Preserve Scrub-on-Tile horizontal drag gesture and live `ProDialWheelView` sync (`readout?.invalidate()`).

### R4 — Expanded Dynamic Color System (`ExpressiveColorHarmonizer`)
- Create `app/src/main/java/top/maary/darkbag/ui/bento/ExpressiveColorHarmonizer.kt`:
  - Uses `MaterialColors.harmonize(seedColor, colorPrimary)` (built into `com.google.android.material:material:1.14.0`) to produce wallpaper-harmonized semantic optical accents:
    - **Film Amber** (film look / EV positive / date stamp glow)
    - **Optical Cyan** (white balance cool / EV negative / focus peaking)
    - **Darkroom Signal Red** (video recording / highlight warning)
    - **Lock Emerald** (locked AE/AF / multi-cam sync / steady state)
  - Leverages full M3 Dynamic Color roles (`primaryFixed`, `secondaryFixed`, `tertiaryFixed`, `inverseSurface`, `inverseOnSurface`, and 5-step `surfaceContainerLowest..Highest`) in light & dark themes.
  - Adds subtle harmonized Look tinting on `FILM` mode's Look card while keeping text contrast WCAG-compliant.

### R5 — 3-Tier Structural Personality + In-Place Morphing Dial + Half-Frame Shutter Preview
- **`P&S` (Minimal 2-Row Deck)**:
  - Maximizes viewfinder height; renders compact Connected squircle lens row + tall prominent shutter dock (`84–86dp`), hiding secondary toggles and PRO telemetry.
- **`FILM` (Hero Film Back Window)**:
  - Promotes Look card into a full-width / hero "Film Back Window" with enlarged `CameraLookSwatch`, bold stock name, subtle harmonized mood tint (`R4`), and compact grain/halation metadata when `ModernFilm` is active. Quick toggles (`HDR+`, Flash/UE, Live) sit cleanly alongside or in a compact sub-row so `FILM` looks unmistakably distinct from `PRO` and `P&S`.
- **`PRO` (Instrument Deck + In-Place Morphing Dial)**:
  - Top dense telemetry strip using full-tile liquid meter blocks (`R3`).
  - **In-Place Morphing Dial**: when a PRO dial opens, fold/hide `bento_film_row` and `lens_control_row` inside `CameraTierController.updateBentoFolding(...)` so the dial wheel occupies the existing deck height cleanly with minimal or zero viewfinder height jump.
- **`ExpressiveShutterButton`**:
  - Normal state: high-contrast tofu block with restrained optical center mark / subtle active Look accent dot.
  - Half-Frame state: physical 2-frame split preview — add `setHalfFramePreviewBitmap(bitmap: Bitmap?)` so once Frame 1 is captured, the first half displays a rounded-clipped thumbnail preview of Frame 1 while the second half stays highlighted awaiting Frame 2. (Recycle/clear cleanly on reset or detach; **no** burst progress halo and **no** shutter zoom/EV scrub gestures.)

### R6 — Color Recipe Bottom Sheet Overhaul (`ColorRecipeBottomSheet.kt`)
- Upgrade header to `TextAppearance.Darkbag.Bento.HeroTitle` + capsule reset button.
- Retain `view_recipe_category_group.xml` `Connected` toggle (inherits `14dp` outer squircle corners from `R2`).
- Replace plain-text `MaterialButton` tiles in the Looks grid with **2-column visual Look cards**:
  - Embed `CameraLookSwatch` color strip + category subtitle + bold Look name.
  - Selected state uses semantic container fill (`primaryContainer` / `tertiaryContainer`) with `strokeWidth = 0` (no harsh white-with-border fallback).
- Upgrade film grain/halation sliders to `Widget.Darkbag.Bento.Slider.Medium`.
- Preserve `RecipeSelectionSession` state machine, `ColorLook` contract (Invariant 6), and all `ColorLookCapabilities` flags.

### R7 — Settings Bold Expressive Bento Overhaul
- **7a. UI Tier 2×2 Visual Mini-Deck Cards**: miniature geometric deck schematics for `P&S` / `FILM` / `PRO` / `Custom` (keep `btn_tier_ps`, `btn_tier_film`, `btn_tier_pro`, `btn_tier_custom` IDs and selection state contract).
- **7b. Output Format (`JPG` / `16-bit DNG`) Tall Dual Optical Cards**: `minHeight="84dp"`, oversized typography (`JPG`, `DNG`), live compression/size estimate and active Look inclusion summary.
- **7c. Color Science / LUT / Presets Visual Dashboard**: embed `CameraLookSwatch` in `btn_menu_color_look`; display oversized `tnum` counts (`06`, `13`) + circular trailing arrow on LUT & Scene Preset cards.
- **7d. 2-Column Expressive Toggle Tile Matrix**: extend `BentoSwitchTile` with compact grid mode (`app:bentoSwitchCompactTile="true"`): resting porcelain `16dp` ↔ checked semantic container fill + spring corner morph. Group dense single-column switches (Motion Photo, Audio, Mirror Front, OIS, Location, Half-Frame toggles) into 2-column Bento rows while keeping 100% of existing IDs, `isChecked`, `badgeText` (including `"AUDIO"`), and listener contracts.
- **7e. Half-Frame Live Composition Preview Window**: lightweight custom view inside `card_tray_half_frame` rendering live SBS/TB schematic that reflects `halfFrameDateStamp` (`98 12 21` corner glow), `halfFrameLightLeak` (soft warm edge leak), and layout orientation.
- **7f. Storage & Cache Visual Bar Card**: visual capacity/cache bar + oversized `tnum` readout + inline `LoadingIndicator.Contained` feedback during clear.

---

## 3. Staged Execution Roadmap

Each stage ends with:
1. All 3 quality gates green:
   - `./gradlew testDebugUnitTest --rerun-tasks` (100% pass, 0 Kotlin warnings)
   - `./gradlew :app:buildCMakeRelease[arm64-v8a]` (0 errors)
   - `./gradlew :app:assembleDebug` (0 errors)
2. Fresh `design_and_code_reviewer` subagent returning **`VERDICT: APPROVED`**.
3. Atomic Git commit + immediate `git push origin feat/bento-m3-expressive`.

- **Stage 1 — Immediate Fixes & Visual Foundations (`R1` + `R2` + `R4`)**
  - Viewer clipping & wrap fixes, Connected Squircle Option B (`14dp` outer / `6dp` inner) + squircle mode/flip tiles, `ExpressiveColorHarmonizer` + unit tests.
- **Stage 2 — Camera 3-Tier Personality, Full-Tile Liquid Meter & In-Place Dial + Half-Frame Shutter Preview (`R3` + `R5`)**
  - `ProTelemetryButton` liquid meter (unipolar + bipolar), true P&S/FILM/PRO structural divergence, in-place morphing dial, Half-Frame shutter Frame 1 thumbnail slot.
- **Stage 3 — Color Recipe Bottom Sheet Visual Overhaul (`R6`)**
  - `HeroTitle` header, 2-column `CameraLookSwatch` Look cards with container fills, `Slider.Medium` film sliders.
- **Stage 4 — Settings Expressive Visual Dashboard & 2-Column Toggle Matrix (`R7`)**
  - 2×2 mini-deck tier cards, tall dual optical format cards, visual Color/LUT/Presets dashboard, 2-column compact `BentoSwitchTile` matrix, Half-Frame live preview window, storage/cache bar card.

---

## 4. Test & Invariant Guardrails

- **Always preserve & update cleanly**:
  - `CameraBentoDeckViewTest.kt` (lens group `OVERFLOW_BUTTON_TAG` filter, squircle corner radius `14dp`/`10dp`, `sideSlotPx`).
  - `SettingsFragmentTest.kt` (`binding.switchMotionPhotoAudio.badgeText == "AUDIO"`, `OpticalValueTile` binding, `tileFormatJpg`, `btnMenuColorLook`, `btnManageLuts`, Sabre Lab tray).
  - `DarkroomEditorPanelDelegateTest.kt` (double-tap slider reset, `groupEditTabs` parity, `btnBack.contentDescription`).
  - `OnboardingAndPermissionsTest.kt` (`"BUILT-IN"` badge, elastic progress capsules `weight == 2.0f`).
  - `ColorRecipeBottomSheetTest` / recipe session unit tests (`RecipeSelectionSession`, `ColorLook` contract).
- **Critical `MaterialButtonGroup` quirks (`material:1.14.0`)**:
  - XML spacing attribute is `android:spacing="3dp"` (not `app:spacing`).
  - Always filter out `tag == MaterialButtonGroup.OVERFLOW_BUTTON_TAG` when counting or iterating children.
  - Keep `marginStart = 0; marginEnd = 0` on children inside `MaterialButtonGroup`.
- **Cross-repository boundary**: `app/src/main/cpp/hdr-plus` must remain strictly Android-free.
