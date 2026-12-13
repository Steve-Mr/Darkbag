# Stage 4 实施规范：跨模式协同、预设绑定与全量验收

> [!NOTE]
> 上级总纲：[MASTER_SPEC.md](file:///home/maary/Build/Darkbag/docs/digital_film/MASTER_SPEC.md)
> 本阶段目标：完成数字胶片系统的工程收口与跨模块协同——打通 `ScenePreset` 绑定、修补多摄 EXIF 遗漏与图库批量调色隔离、实现半格模式“同卷同底片 + 双联负片条”、补齐 CinemaDNG 单帧导出与动态照片交互细节，并通过全量单测、质量门禁、双视角审查与真机验收清单。

---

## 1. 阶段范围与边界隔离（Scope & Non-Scope）

### 1.1 本阶段交付（In Scope）
1. **`ScenePreset` 绑定数字胶片配方**：
   - 扩展 [ScenePreset.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/models/ScenePreset.kt)、[ScenePresetRepository.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/repository/ScenePresetRepository.kt)（向后兼容 JSON）、[ScenePresetDraftMapper.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/preset/ScenePresetDraftMapper.kt)、[CameraRuntimeStateHolder.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/camera/state/CameraRuntimeStateHolder.kt) 与 [CameraPresetController.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/camera/delegate/CameraPresetController.kt)，支持保存/套用预设时完整携带 `digitalFilmRecipe` 与 `enableLutOpticalFinish`；
   - 暗房 [DarkroomEditorViewModel.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/editor/DarkroomEditorViewModel.kt) 的 `handleApplyScenePreset` 同步套用预设中的数字胶片配方并刷新 `canUseDigitalFilmViewModes`。
2. **多摄模式 EXIF 断链修补**：
   - 修补 [CameraMultiCaptureDispatcher.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/camera/dispatch/CameraMultiCaptureDispatcher.kt) 构造 `currentEditConfig` 时遗漏 `digitalFilmRecipe` 与 `enableLutOpticalFinish` 的问题，确保多摄成片进入暗房查看/编辑时色彩配方零跳变。
3. **图库批量调色修复与隔离**：
   - 修复 [GalleryBatchActionHelper.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/fragments/gallery/GalleryBatchActionHelper.kt) 调用 `ColorRecipeBottomSheet.show(...)` 时未传 `persistToPrefs = false` 导致的相机全局偏好污染，并接入 `onFilmRecipeSelected` 与 `onLutOpticalFinishChanged`，使批量调色支持完整写入 `digitalFilmRecipe`。
4. **半格模式“同卷同底片”会话与双联负片条**：
   - 在 [HalfFrameSessionStore.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/utils/HalfFrameSessionStore.kt) 与 [PreferenceKeys.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/repository/PreferenceKeys.kt) 中记录第 1 格拍摄时的卷级 `digitalFilmRecipeJson`，第 2 格合并时两格沿用同一卷配方；
   - 升级 [HalfFrameUtils.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/utils/HalfFrameUtils.kt)、[HalfFrameComposer.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/composer/HalfFrameComposer.kt) 与 [DarkroomRenderEngine.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/darkroom/DarkroomRenderEngine.kt)：当半格处于 `NEGATIVE` 视图或导出数字负片时，**合并为一张双联负片条**，中间隔条自动采用当前底片未曝光片基透射色（彩色 C-41 为琥珀橙，银盐黑白为透亮中性灰）并跳过正片后期日期水印/漏光叠层。
5. **媒体边缘协同与 UI 安全区打磨**：
   - [CinemaDngFrameExporter.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/rawvideo/CinemaDngFrameExporter.kt) 单帧调色 JPG 导出补传 `colorEngineMode`、`digitalFilmParams` 与 `useGpu`；
   - [ImageViewerFragment.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/fragments/ImageViewerFragment.kt) 在动态照片切换至 `SPLIT_CURTAIN` / `NEGATIVE` 时调用 `adapter.stopAllMotionVideos()` 避免视频图层覆盖负片拉帘；
   - [ViewerChromeAndInsetsDelegate.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/chrome/ViewerChromeAndInsetsDelegate.kt) 为 `filmWorkbenchPanel` 补齐 `systemBottomInset` 底边距与 `updateViewportPadding()` 高度避让（Stage 3 审查的非阻塞打磨项）。
6. **全量单测、质量门禁、双视角审查与真机验收清单**。

### 1.2 明确不做（Out of Scope，独立后续演进项）
- **Raw Video 整段视频播放器与 MP4 重编码（`RawVideoPlayer.kt` / `RawVideoExporter.kt` / `RawVideoNative`）**：
  - 视频连续帧若直接复用静态照片的数字胶片管线，会遭遇**逐帧自动测光亮度呼吸闪烁**与**静态 Blue Noise 颗粒贴屏“脏玻璃效应”及码率爆炸**问题，且需升级独立 C++ 视频 GL 渲染器与容器文件头。该能力单列为后续 `Motion Picture Film` 独立专项，**不在 Stage 4 强行并入**，以免阻塞主线合入。
- **Stage 5+ 端侧单目深度散景（Bokeh）**：维持延后。

---

## 2. 核心架构决策与契约细节

### 2.1 `ScenePreset` 与数字胶片配方绑定契约
1. **模型与向后兼容**：
   - `ScenePreset` 新增可空字段：`val digitalFilmRecipe: DigitalFilmRecipe? = null`、`val enableLutOpticalFinish: Boolean? = null`。
   - `ScenePresetRepository` 读写 JSON 时，旧版或内置未指定该字段的预设反序列化为 `null`（回退全局配方，零破坏）。
2. **相机运行时解析**：
   - `CameraRuntimeStateHolder` 新增 `effectiveDigitalFilmRecipe(defaultRecipe: DigitalFilmRecipe): DigitalFilmRecipe`：当 `activeScenePreset != null && presetApplyScope.applyColor && !isPresetLutOverridden` 且 `activeScenePreset.digitalFilmRecipe != null` 时返回预设配方，否则返回全局配方 `defaultRecipe`。
   - [CameraLutController.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/camera/delegate/CameraLutController.kt)、[CameraTaskSpecAssembler.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/camera/dispatch/CameraTaskSpecAssembler.kt) 与 `CameraMultiCaptureDispatcher.kt` 统一通过 `effectiveDigitalFilmRecipe(...)` 获取当前配方，保证「取景器预览 = 单拍成片 = 多摄成片」。
   - `CameraPresetController.saveCurrentAsCustomPreset()` 持久化当前 `prefs.resolveDigitalFilmRecipe()` 与 `prefs.lutOpticalFinishEnabled`。
3. **暗房套用预设**：
   - `DarkroomEditorViewModel.handleApplyScenePreset(preset)` 在同步 `renderAdjustments` / `colorEngineMode` / `log` / `lut` 的同时，若 `preset.digitalFilmRecipe != null` 且预设未指定外部 `log`/`lut`，将 `digitalFilmRecipe` 与 `enableLutOpticalFinish` 写入 `updatedConfig` 并重新计算 `canUseDigitalFilmViewModes`。

### 2.2 多摄 EXIF 补漏与图库批量调色隔离
1. **多摄 EXIF 同步（`CameraMultiCaptureDispatcher.kt`）**：
   - 在构造 `currentEditConfig` 时补齐：
     - `digitalFilmRecipe = effectiveRecipe`
     - `enableLutOpticalFinish = effectiveOpticalFinish`
   - 渲染 DNG 时传入 `effectiveRecipe.toNativeFloatArray()`，使每个镜头导出的 JPG 与写入 EXIF 的 `EditConfig` 完全一致。
2. **图库批量调色（`GalleryBatchActionHelper.kt`）**：
   - 调用 `ColorRecipeBottomSheet.show(..., persistToPrefs = false, onLutOpticalFinishChanged = { ... }, onFilmRecipeSelected = { ... })`：
     - 选中 Digital Film 配方时，批量写入 `log = "None"`, `lut = "None"`, `digitalFilmRecipe = recipe`, `colorEngineMode = DigitalFilmRecipe.resolveNativeColorEngineMode(opticalFinish)`；
     - 选中 Log & LUT 时，批量写入 `log`, `lut`, `enableLutOpticalFinish`；
     - 全程严禁修改 `SettingsRepository` 中的相机全局偏好。

### 2.3 半格双联负片条（35mm Half-Frame Negative Strip）与同卷协同
1. **同卷同底片会话锁定（`HalfFrameSessionStore.kt`）**：
   - `Session` 新增 `val digitalFilmRecipeJson: String? = null`（对应 `PreferenceKeys.halfFrameDigitalFilmRecipeKey(profile)`）；
   - 拍第 1 格进入 `step = 1` 时记录当时选中的 `DigitalFilmRecipe` JSON；拍第 2 格与合成拼图时，优先读取该卷级配方作为拼图两格的统一 `digitalFilmRecipe` 并写入合并后 EXIF（`clearProfile` 时清理）。
2. **双联负片条拼接（`HalfFrameUtils.kt` / `HalfFrameComposer.kt` / `DarkroomRenderEngine.kt`）**：
   - 为 `HalfFrameUtils.composeBitmaps` 与 `HalfFrameComposer.compose` 增加可选参数 `dividerColor: Int = Color.BLACK`；
   - 在 `DarkroomRenderEngine.renderHalfFrame` 中，当 `spec.digitalFilmViewMode == DigitalFilmViewMode.NEGATIVE` 时：
     - 计算当前配方未曝光片基透射 sRGB 颜色：
       `val baseSrgb = DigitalFilmRuntimeResolver.evaluateCoreRec2020(floatArrayOf(1e-6f, 1e-6f, 1e-6f), DigitalFilmRuntimeResolver.resolve(recipe, DigitalFilmViewMode.NEGATIVE))`
       转换为 `Color.rgb(...)` 传入 `dividerColor`（彩色 C-41 底片得到琥珀橙片基隔条，银盐黑白得到中性灰片基隔条）；
     - 将 `showTimestamp = false`、`flareType = -1` 传入 `HalfFrameComposer.compose`，跳过正片日期水印与漏光叠层，呈现纯粹的 35mm 半格双联负片条；
     - 在 `POSITIVE` 模式下完全保持原样（`Color.BLACK` 隔条 + 用户设置的日期水印/漏光）。

### 2.4 媒体边缘协同与安全区打磨
- **`CinemaDngFrameExporter.kt`**：在 `ColorProcessor.processRaw(...)` 补传 `useGpu = SettingsRepository.getInstance(context).current().useGpu`、`colorEngineMode = editConfig?.colorEngineMode ?: DigitalFilmRecipe.resolveNativeColorEngineMode(true)`、`digitalFilmParams = (editConfig?.digitalFilmRecipe ?: DigitalFilmRecipe.DEFAULT).toNativeFloatArray()`。
- **动态照片（Motion Photo）**：在 `ImageViewerFragment` 切入 `SPLIT_CURTAIN` 或 `NEGATIVE` 时调用 `adapter.stopAllMotionVideos()`，确保底层视频播放器不会覆盖拉帘与负片视图。
- **`ViewerChromeAndInsetsDelegate.kt`**：在 `setupEdgeToEdge()` 中为 `binding.filmWorkbenchPanel` 设置 `bottomMargin = systemBottomInset + 12dp` 并监听其高度变化，在 `updateViewportPadding()` 中于 `isFilmWorkbenchOpen()` 时使用 `filmWorkbenchPanel.height` 计算底部留白。

---

## 3. 分步工程实施清单

1. **Step 4.1 — `ScenePreset` 绑定数字胶片配方**
   - 文件：`ScenePreset.kt`、`ScenePresetRepository.kt`、`ScenePresetDraftMapper.kt`、`CameraRuntimeStateHolder.kt`、`CameraPresetController.kt`、`CameraLutController.kt`、`CameraTaskSpecAssembler.kt`、`DarkroomEditorViewModel.kt`。
2. **Step 4.2 — 多摄 EXIF 补漏与图库批量调色修复**
   - 文件：`CameraMultiCaptureDispatcher.kt`、`GalleryBatchActionHelper.kt`。
3. **Step 4.3 — 半格同卷协同与双联负片条化**
   - 文件：`PreferenceKeys.kt`、`HalfFrameSessionStore.kt`、`HalfFrameModeCoordinator.kt`、`HalfFrameUtils.kt`、`HalfFrameComposer.kt`、`DarkroomRenderEngine.kt`。
4. **Step 4.4 — CinemaDNG 单帧补齐、Motion Photo 暂停与安全区打磨**
   - 文件：`CinemaDngFrameExporter.kt`、`ImageViewerFragment.kt`、`ViewerChromeAndInsetsDelegate.kt`。
5. **Step 4.5 — Stage 4 专项单元测试**
   - 新增/扩展测试：
     - `ScenePresetDigitalFilmTest.kt`（JSON 向后兼容、`effectiveDigitalFilmRecipe` 作用域、暗房套用预设刷新视图模式）；
     - `HalfFrameNegativeStripTest.kt`（C-41 琥珀橙与银盐黑白片基色隔条计算、负片态跳过日期水印/漏光、`HalfFrameSessionStore` 同卷配方保留与清理）；
     - `GalleryBatchActionHelper` / `CameraMultiCaptureDispatcher` 配置构造单测。
6. **Step 4.6 — 全量质量门禁、双视角审查与提交推送**

---

## 4. 真机验收基准清单（Device Verification Playbook）

在完成代码门禁后，真机手动点检需覆盖以下 6 项核心场景：
1. **取景器 vs 成片 vs 暗房一致性**：切换 `Air` / `Amber` / `Nocturne` / `Silver Mono` 与 `Balanced` / `Crisp` / `Deep Print`，确认取景器、直出 JPG、暗房初次预览色彩与颗粒一致。
2. **暗房 `Positive | Split | Negative` 拉帘交互**：拖拽拉帘 60fps 顺滑、双指缩放与平移时左右像素级对齐、双击分割线复位 50%、左右滑页不误触。
3. **半格双联负片条**：拍摄两格半格照片进入暗房，切换 `Negative` 与 `Split`，验证两格拼合为单张双联图且负片隔条呈现真实片基色、无正像日期水印穿帮。
4. **多摄进暗房零跳变**：多摄模式拍摄（含 DNG），进入暗房打开调节或拉帘对比，确认初始底片与直出 JPG 完全一致。
5. **ScenePreset 一键切换**：保存包含数字底片的自定义 `ScenePreset`，在相机与暗房两处套用并校验。
6. **夜景黑位保护**：暗光夜景拍摄或暗房开启 `Auto Metering`，确认夜空不出现明显发灰抬黑。

---

## 5. Stage 4 专项验收核对清单（Exit Criteria）

- [x] `ScenePreset` 完整支持 `digitalFilmRecipe` 与 `enableLutOpticalFinish`（含旧 JSON 向后兼容、相机保存/套用与暗房 `ApplyScenePreset`）。
- [x] `CameraMultiCaptureDispatcher.kt` 写入多摄 EXIF 时完整携带 `digitalFilmRecipe` 与 `enableLutOpticalFinish`。
- [x] `GalleryBatchActionHelper.kt` 使用 `persistToPrefs = false` 且完整写入批量 `digitalFilmRecipe` / `enableLutOpticalFinish`。
- [x] 半格模式具备同卷配方锁定；`NEGATIVE` 视图与导出合并为双联负片条，采用真实片基色隔条并跳过正片水印/漏光。
- [x] `CinemaDngFrameExporter` 单帧导出、Motion Photo 负片态暂停、`ViewerChromeAndInsetsDelegate` 安全区边距全部就位；Raw Video 整段视频确认留在独立后续演进项。
- [x] `app/src/main/cpp/hdr-plus` 零改动；严格遵守 `AGENTS.md` Invariants 1–5。
- [x] `./gradlew testDebugUnitTest --rerun-tasks` — **100% PASS**。
- [x] `./gradlew ":app:buildCMakeRelease[arm64-v8a]"` — **0 错误、0 警告**。
- [x] `design_and_code_reviewer` 子代理双视角审查签核 **`APPROVED`**，完成 Stage 4 原子提交与推送。
