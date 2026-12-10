# Stage 1 实施规范：三层领域模型与双段式物理核心（`Digital Negative → Darkroom Print`）

> [!NOTE]
> 上级总纲：[MASTER_SPEC.md](file:///home/maary/Build/Darkbag/docs/digital_film/MASTER_SPEC.md)
> 本阶段目标：在不改变现有 JNI 函数签名、不破坏 2 层 Log/LUT 正交逻辑、不触碰 `hdr-plus` 的前提下，将 Digital Film 的领域模型与 C++ / GPU / 预览三端核心升级为「数字负片显影 → 暗房印放反演」双段式物理内核。

---

## 1. 阶段范围与边界隔离（Scope & Non-Scope）

### 1.1 本阶段交付（In Scope）
1. **三层正交领域模型与目录**（`top.maary.darkbag.pipeline.model`）：
   - `DigitalFilmRecipe`（`schemaVersion = 2`）、`EmulsionOverrides`、`PrintAdjustments`、`LensOpticsParams`、`DigitalFilmViewMode`；
   - `DigitalEmulsionCatalog`（6 款原创数字底片：`default` / `neutral` / `air` / `amber` / `nocturne` / `silver_mono`）；
   - `DigitalPrintCatalog`（3 种原创暗房印放：`balanced` / `crisp` / `deep_print`）。
2. **零签名膨胀的 18-Float JNI 紧凑协议**：
   - 复用 `ColorProcessor.kt`、`native-lib.cpp`、`HdrPlusJNI.cpp` 既有的 `jfloatArray digitalFilmParamsArr` 通道，升级为 18 维 `schemaVersion = 2.0f` 打包格式。
3. **原生双段式物理核心（Linear Rec.2020 工作空间）**：
   - 升级 [DigitalFilmEngine.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.h) 与 [DigitalFilmEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.cpp)，引入帧级预计算结构体 `DigitalFilmResolvedRuntime`（将 `d_seen_base`、`d_seen_mid18`、`d_anchor_neg`、`k_hd`、`gamma_print_eff` 等常量在 CPU 预计算一次后直接上传为 GPU Uniform，消除像素循环内冗余幂运算）。
   - CPU（[ColorPipe.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/ColorPipe.cpp)）与 GPU（[GpuColorPipeEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeEngine.cpp) / [GpuColorPipeShader.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeShader.h)）在进入 Digital Film 核心时路由至 **Linear Rec.2020**（复用已有 `M_XYZ_to_Rec2020_D65`），同时保持老引擎 Mode `0..3` 与 Flat Log / 3D LUT 行为 100% 不变。
   - 保留现有 1/4 分辨率 Glow/Halation 与现有颗粒过渡，直到 Stage 2 统一升级。
4. **实时取景器同源同步**：
   - 更新 [LutSurfaceProcessor.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/processor/LutSurfaceProcessor.kt) 与 [LutGlShaderPipeline.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/processor/LutGlShaderPipeline.kt)（OES 与 RAW Bayer 双路径），通过 `M_709_TO_2020` 转入 Rec.2020 后运行完全同源的 Stage 2+3 核心，保持 60fps。
5. **最小化字符串资源补充**：
   - 在 `values/strings.xml` 与 `values-zh-rCN/strings.xml` 补齐 `amber` 与 3 种印放风格名，使现有 UI 在 Stage 1 结束后即可直接编译展示全部 6 款底片。
6. **核心自动化测试**：
   - 覆盖 `DigitalFilmRecipeTest`、H-D 单调性、C-41 色罩透射顺序、18% 中灰锚定、三端同源常数与 `EditConfig` 序列化往返。

### 1.2 明确不做（Out of Scope，留待 Stage 2–4）
- **Stage 2**：径向横向色差（CA）、边缘柔化、$\cos^4$ 自然渐晕 Pass、CPU/取景器双尺度 Halation 对齐、128×128 Blue Noise 密度域物理颗粒、64×64 缩略图场景键控自动测光。
- **Stage 3**：`ColorRecipeBottomSheet` 2×3 + 3 列印放网格重构、暗房 `Positive | Split | Negative` 悬浮胶囊与 `NegativeCurtainOverlayView`、暗房工作台滑块、自定义配方仓库与分屏导出。
- **Stage 4**：`ScenePreset` 绑定、半格/多摄协同与 `CameraMultiCaptureDispatcher.kt` EXIF 遗漏修补、全量真机基准测试。

---

## 2. 冻结的数据模型与 18-Float JNI 紧凑协议

### 2.1 Kotlin 领域模型（`app/src/main/java/top/maary/darkbag/pipeline/model/`）

```kotlin
enum class DigitalFilmViewMode(val wireIndex: Int) {
    POSITIVE(0),
    NEGATIVE(1),
    SPLIT_CURTAIN(2)
}

@Parcelize
data class EmulsionOverrides(
    val exposureRatingEv: Float = 0.0f, // [-1.0f, +2.0f]
    val developmentPush: Float = 0.0f,  // [-1.0f, +2.0f]
    val grainScale: Float = 1.0f        // [0.0f, 2.0f]
) : Parcelable

@Parcelize
data class PrintAdjustments(
    val autoMetering: Boolean = true,
    val densityOffset: Float = 0.0f,    // [-0.35f, +0.35f]
    val printerLightR: Float = 0.0f,    // [-0.20f, +0.20f]
    val printerLightG: Float = 0.0f,    // [-0.20f, +0.20f]
    val printerLightB: Float = 0.0f,    // [-0.20f, +0.20f]
    val contrastOffset: Float = 0.0f    // [-0.30f, +0.30f]
) : Parcelable

@Parcelize
data class LensOpticsParams(
    val caStrength: Float = 0.0f,       // [0.0f, 1.0f]
    val edgeSoftness: Float = 0.0f,     // [0.0f, 1.0f]
    val vignette: Float = 0.0f,         // [0.0f, 1.0f]
    val glow: Float = 0.16f,            // [0.0f, 1.0f]
    val halation: Float = 0.05f         // [0.0f, 1.0f]
) : Parcelable

@Parcelize
data class DigitalFilmRecipe(
    val schemaVersion: Int = 2,
    val emulsionId: String = DigitalEmulsionCatalog.ID_DEFAULT,
    val printStyleId: String = DigitalPrintCatalog.ID_BALANCED,
    val emulsionOverrides: EmulsionOverrides = EmulsionOverrides(),
    val printAdjustments: PrintAdjustments = PrintAdjustments(),
    val optics: LensOpticsParams = DigitalEmulsionCatalog.findById(emulsionId).defaultOptics
) : Parcelable
```

- **向后解析兜底**：`DigitalFilmRecipe.fromJson(obj)` 若读取到旧版 v1 字段（无 `schema_version` 或 `schema_version < 2`），直接映射 `preset_id` 到最接近的新 `emulsionId`（`default` / `neutral` / `air` / `nocturne` / `silver_mono`）并回落默认印放风格，确保任何本地测试 JSON 不崩溃。

### 2.2 18-Float JNI Wire Layout（`SCHEMA_V2_FLOAT_ARRAY_SIZE = 18`）

| 索引 | 字段 | 取值 / 索引映射 | 说明 |
| :---: | :--- | :--- | :--- |
| `0` | `schemaVersion` | `2.0f` | 协议版本号 |
| `1` | `emulsionIndex` | `0=default, 1=neutral, 2=air, 3=amber, 4=nocturne, 5=silver_mono` | 原生表索引 |
| `2` | `printStyleIndex` | `0=balanced, 1=crisp, 2=deep_print` | 印放表索引 |
| `3` | `viewModeIndex` | `0=POSITIVE, 1=NEGATIVE, 2=SPLIT_CURTAIN` | 默认传 `0`；暗房传瞬态视图 |
| `4` | `exposureRatingEv` | `-1.0f .. +2.0f` | 底片曝光评定偏移 |
| `5` | `developmentPush` | `-1.0f .. +2.0f` | 化学显影迫冲/减冲 |
| `6` | `grainScale` | `0.0f .. 2.0f` | 颗粒倍率 |
| `7` | `autoMeteringFlag` | `1.0f` / `0.0f` | 自动测光开关（Stage 2 接入缩略图统计） |
| `8` | `densityOffset` | `-0.35f .. +0.35f` | 印放密度偏移 |
| `9` | `printerLightR` | `-0.20f .. +0.20f` | 校色头 Red/Cyan |
| `10` | `printerLightG` | `-0.20f .. +0.20f` | 校色头 Green/Magenta |
| `11` | `printerLightB` | `-0.20f .. +0.20f` | 校色头 Blue/Yellow |
| `12` | `contrastOffset` | `-0.30f .. +0.30f` | 印放反差微调 |
| `13` | `caStrength` | `0.0f .. 1.0f` | 横向色差（Stage 2 激活） |
| `14` | `edgeSoftness` | `0.0f .. 1.0f` | 边缘柔化（Stage 2 激活） |
| `15` | `vignette` | `0.0f .. 1.0f` | 自然渐晕（Stage 2 激活） |
| `16` | `glow` | `0.0f .. 1.0f` | 高光漫射 |
| `17` | `halation` | `0.0f .. 1.0f` | 片基红橙光晕 |

### 2.3 C++ 原生契约（`app/src/main/cpp/color/DigitalFilmEngine.h`）
- `DigitalFilmRecipeNative`：`fromFloatArray(const float* arr, int len)` 解析上述 18 维数组并夹紧边界。
- `DigitalFilmResolvedRuntime`：由 `resolveDigitalFilmRuntime(const DigitalFilmRecipeNative&)` 在**每帧开始前计算一次**，包含：
  - 静态/有效矩阵：`m_sens[9]`、`m_dir[9]`、`dye_cross[9]`、`m_print[9]`；
  - 负片曲线预计算：`d_min[3]`、`d_max[3]`、`k_hd[3]`、`e0[3]`、`nu[3]`、`ev_shift_eff[3]`（含 `baseExposureRatingEv + exposureRatingEv`）、`d_mask[3]`、`mask_consume`；
  - 印放预计算参考基准：`d_seen_base[3]`、`d_seen_mid18[3]`、`d_anchor_neg[3]`、`gamma_print_eff`、`printer_lights[3]`、`density_offset`、`black_lift`、`shoulder_softness`、`shadow_tint[3]`、`highlight_tint[3]`、`mono`、`view_mode`、`grain_eff`、`glow`、`halation`。
- 核心入口函数：
  - `Vec3 applyDigitalFilmCoreRec2020(Vec3 linearRec2020, const DigitalFilmResolvedRuntime& rt);`（返回 sRGB `[0, 1]`）
  - `Vec3 applyDigitalFilmNeutralLutBase(Vec3 linearRec709);`（保留用于 `targetLog == 0 && hasLut` 的 Rec.709 创意 LUT 高光保护基座）

---

## 3. 六款原创底片 × 三种印放标定参数基准表

### 3.1 六款数字底片静态表（Row-Normalized `m_sens` & Row-Sum-1.0 `m_dir`）

| ID | `baseRatingEv` | `ev_shift` (R,G,B) | `gamma` (R,G,B) | `e0` (R,G,B) | `nu` (R,G,B) | `d_mask` (R,G,B) | `defaultOptics` (`ca/soft/vig/glow/hal`) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `default` | `0.00` | `(0.000, 0.000, 0.000)` | `(0.56, 0.58, 0.60)` | `(0.00, 0.00, 0.01)` | `(1.05, 1.02, 0.98)` | `(0.14, 0.56, 0.98)` | `(0.22, 0.18, 0.25, 0.18, 0.14)` |
| `neutral` | `0.00` | `(0.000, 0.000, 0.000)` | `(0.52, 0.52, 0.52)` | `(0.00, 0.00, 0.00)` | `(1.00, 1.00, 1.00)` | `(0.12, 0.50, 0.90)` | `(0.10, 0.08, 0.12, 0.08, 0.04)` |
| `air` | `+0.70` | `(0.005, 0.000, -0.005)` | `(0.52, 0.54, 0.56)` | `(-0.02, 0.00, 0.02)` | `(0.95, 0.94, 0.92)` | `(0.13, 0.54, 0.95)` | `(0.18, 0.22, 0.15, 0.42, 0.10)` |
| `amber` | `0.00` | `(0.028, 0.008, -0.028)` | `(0.62, 0.64, 0.65)` | `(-0.02, 0.00, 0.03)` | `(1.15, 1.10, 1.02)` | `(0.15, 0.58, 1.02)` | `(0.28, 0.24, 0.30, 0.20, 0.18)` |
| `nocturne` | `0.00` | `(-0.035, 0.000, 0.045)` | `(0.58, 0.60, 0.62)` | `(0.01, 0.00, -0.02)` | `(1.08, 1.04, 0.96)` | `(0.13, 0.52, 0.94)` | `(0.26, 0.22, 0.32, 0.28, 0.68)` |
| `silver_mono` | `0.00` | `(0.000, 0.000, 0.000)` | `(0.66, 0.66, 0.66)` | `(0.00, 0.00, 0.00)` | `(1.15, 1.15, 1.15)` | `(0.06, 0.06, 0.06)` | `(0.20, 0.22, 0.34, 0.22, 0.00)` |

- 注：`air` 的默认 `baseRatingEv = +0.70f`（克制甜点值，而非极端的 `+1.5f`）；`default` 严格为 `0.00f`；`silver_mono` 使用全色黑白光谱权重 `(0.30, 0.58, 0.12)`、`mono = true`、`mask_consume = 0.0`。

### 3.2 三种暗房印放静态表

| ID | `gamma_print` | `black_lift` | `shoulder_softness` | `shadow_tint` (R,G,B) | `highlight_tint` (R,G,B) | 18% 灰 (`default` 下 $\Delta C$) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `balanced` | `1.72` | `0.000` | `0.55` | `(0.000, 0.000, 0.000)` | `(0.004, 0.002, -0.004)` | `< 0.005` |
| `crisp` | `1.84` | `0.001` | `0.52` | `(-0.006, 0.008, 0.004)` | `(0.008, 0.002, -0.008)` | `~0.024`（微清亮） |
| `deep_print` | `2.02` | `0.000` | `0.48` | `(0.003, -0.002, -0.004)` | `(0.010, 0.004, -0.008)` | 扎实暗房反差 |

---

## 4. 有序工程实施步骤与触达文件清单

1. **Step 1.1 — Kotlin 领域模型、目录与持久化接线**
   - 新增 `DigitalFilmRecipe.kt`、`DigitalEmulsionCatalog.kt`、`DigitalPrintCatalog.kt`；
   - 更新 `RenderRecipe.kt`、`ImageGroup.kt`（`EditConfig.digitalFilmRecipe` + EXIF `"digital_film_recipe"` 键）、`DarkbagPreferences.kt`、`SettingsRepository.kt`、`ExifMetadataApplier.kt`、`ImageRepository.kt`；
   - 移除或重构过渡期 `DigitalFilmParams.kt` 引用，确保无遗留死代码。
2. **Step 1.2 — 相机与暗房参数传导接线**
   - 更新 `CameraUiState.kt`、`CameraViewModel.kt`、`CameraLutController.kt`、`CameraTaskSpecAssembler.kt`、`DarkroomRenderEngine.kt`、`ImageUtils.kt`、`ColorProcessor.kt`、`BentoDeckPreviewBinder.kt`、`ColorRecipeBottomSheet.kt`（暂保留现有列表结构展示 6 款底片，UI 布局升级留待 Stage 3）；
   - 在 `values/strings.xml` 与 `values-zh-rCN/strings.xml` 补齐 `amber` 与印放风格词条。
3. **Step 1.3 — 原生 C++ 双段式核心与 JNI 协议解析**
   - 重构 `DigitalFilmEngine.h` / `DigitalFilmEngine.cpp` 实现 6 底片 × 3 印放静态表、`resolveDigitalFilmRuntime`、`applyDigitalFilmCoreRec2020` 与 `applyDigitalFilmNeutralLutBase`；
   - 更新 `native-lib.cpp` 与 `HdrPlusJNI.cpp` 解析 18-float 数组并构造 `DigitalFilmRecipeNative`。
4. **Step 1.4 — CPU 与 GPU 管线 Rec.2020 路由与 Uniform 同步**
   - `ColorPipe.cpp`：当 `targetLog == 0 && lut.size == 0 && isDigitalFilmEngine(colorEngineMode)` 时，目标色域选 `M_XYZ_to_Rec2020_D65` 并调用 `applyDigitalFilmCoreRec2020(color, dfRuntime)`；其余分支（Mode `0..3`、Flat Log、Rec.709 Creative LUT）保持原路径完全不变；
   - `GpuColorPipeEngine.cpp` & `GpuColorPipeShader.h`：同步在 Rec.2020 域执行 Digital Film 核心，帧前上传 `DigitalFilmResolvedRuntime` 精简 Uniform（含 `mat3` 与 `vec4` 组）。
5. **Step 1.5 — 实时取景器 GLSL 同源同步**
   - 更新 `LutSurfaceProcessor.kt` 与 `LutGlShaderPipeline.kt`（OES + RAW Bayer 双着色器）：在 Digital Film 分支先将 `linearRgb`（Rec.709）乘以 `M_709_TO_2020`，再执行完全同源的 Stage 2+3 核心，保持 60fps。
6. **Step 1.6 — 自动化测试与双视角审查**
   - 编写并运行 `DigitalFilmRecipeTest.kt`、`ColorEngineMathTest.kt`、`ColorRecipeSyncAndIsolationTest.kt`；
   - 执行 `./gradlew testDebugUnitTest --rerun-tasks` 与 `./gradlew :app:buildCMakeRelease[arm64-v8a]`；
   - 调用 `design_and_code_reviewer` 进行双视角审查直至 `APPROVED`，随后完成原子提交与推送并更新 `MASTER_SPEC.md` 第 7 节。

---

## 5. Stage 1 专项验收核对清单（Entry & Exit Gate）

### Entry Criteria（开工前提）
- [x] `MASTER_SPEC.md` 已冻结产品矩阵、正交模型与防偏移准则。
- [x] Stage 0 桌面原型已在 8 张真机 DNG 上验证视觉与定量自检通过。

### Exit Criteria（Stage 1 收工门禁）
- [x] `DigitalFilmRecipe` 18-float JNI 往返、JSON / `Parcelable` 往返与边界夹紧测试 100% 通过。
- [x] 6 款底片 H-D 曲线在 $[10^{-6}, 64.0]$ 严格单调递增；彩色底片未曝光色罩满足 $T_R > T_G > T_B$；`silver_mono` 满足 $\Delta C = 0.0000$；`default + balanced` 18% 灰 $\Delta C < 0.005$。
- [x] `DigitalFilmEngine.cpp`、`GpuColorPipeShader.h`、`LutGlShaderPipeline.kt` 核心数学与常数三端同源一致。
- [x] Mode `0..3`、Flat Log（`targetLog > 0 && !hasLut`）与 Rec.709 Creative LUT 行为零回归。
- [x] `app/src/main/cpp/hdr-plus` 零修改；无商业品牌商标文案；单语言 `@string/...` 完整。
- [x] `./gradlew testDebugUnitTest --rerun-tasks` 100% PASS；`./gradlew :app:buildCMakeRelease[arm64-v8a]` 0 警告、0 错误。
- [x] `design_and_code_reviewer` 子代理签核 `APPROVED`，且已执行 Stage 1 原子提交与远程推送。
