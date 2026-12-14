# Stage 3 实施规范：暗房工作台、正负片拉帘与相机配方矩阵

> [!NOTE]
> 上级总纲：[MASTER_SPEC.md](file:///home/maary/Build/Darkbag/docs/digital_film/MASTER_SPEC.md)
> 本阶段目标：将 Stage 1–2 的双段式数字胶片物理引擎完整交付到相机快拍与暗房后期工作流中——包括相机 `ColorRecipeBottomSheet` 2×3 底片 + 3 列印放升级、自定义配方仓库、暗房 GPU-First 接入、Viewer Bento 负片二态切换、独立三组正交数字胶片工作台，以及显式负片导出。（注：早期规划的 `SPLIT_CURTAIN` / `NegativeCurtainOverlayView` / `_split` 导出已在后续交互精简中移除，统一收敛为 Bento 二态切换与工作台顶栏切换。）

---

## 1. 阶段范围与边界隔离（Scope & Non-Scope）

### 1.1 本阶段交付（In Scope）
1. **相机配方面板升级与自定义配方仓库**：
   - 升级 [ColorRecipeBottomSheet.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/ui/ColorRecipeBottomSheet.kt) 的 `Digital Film` 标签页为 **2×3 瓷白底片网格 + 3 列印放风格条（`Balanced` | `Crisp` | `Deep Print`）+ 已保存自定义配方横向胶囊条 + `Customize` 入口**；
   - 新增 `DigitalFilmRecipeRepository`（自定义配方持久化 CRUD）并在 `PreferenceKeys` / `DarkbagPreferences` / `SettingsRepository` 支持完整 `DigitalFilmRecipe` JSON 序列化（保留 `KEY_DIGITAL_FILM_PRESET` 兼容回退）。
2. **暗房 GPU-First 接入与正负片双缓冲**：
   - `DarkroomRenderSpec` 新增 `digitalFilmViewMode: DigitalFilmViewMode = DigitalFilmViewMode.POSITIVE`，`fromImageGroup(...)` 默认对齐 `SettingsRepository.current().useGpu`（默认 `true`），激活 Stage 2 的 `GpuColorPipeEngine::processToBitmap`；
   - `DarkroomEditorViewModel` 拆分负片层指纹与印放层指纹：在 `SPLIT_CURTAIN` 下调印放/校色头时复用已显影的 `negativePreviewBitmap`，仅重渲左侧正片；退出对比模式或切换照片时立即释放缓存防 OOM。
3. **视口内三态悬浮胶囊与 `NegativeCurtainOverlayView`**：
   - 在 [fragment_image_viewer.xml](file:///home/maary/Build/Darkbag/app/src/main/res/layout/fragment_image_viewer.xml) 视口下缘增加 `Positive | Split | Negative` 三态悬浮胶囊（仅对含 DNG 且处于 Digital Film 模式的图像可见）；
   - 新增 `NegativeCurtainOverlayView`，放置于 [item_image_group.xml](file:///home/maary/Build/Darkbag/app/src/main/res/layout/item_image_group.xml) 的 `image_container` 内紧邻 `ZoomableImageView`，绑定同一 `ImageDisplayGeometry` 与 `imageMatrix` 实现缩放/平移时像素级 1:1 对齐。
4. **暗房独立三组正交数字胶片工作台**：
   - 新增 `DarkroomFilmWorkbenchController`，严格以 `persistToPrefs = false` 运行，与相机全局偏好零污染；
   - 提供三组正交控制页签：**底片与显影（Emulsion & Dev）**、**印放与校色头（Print & Color Head）**、**镜头光学（Lens Optics）**，支持保存为自定义配方与重置。
5. **导出中心显式分屏/负片导出（严守 Invariant 1）**：
   - 常规保存/导出 JPG 永远只输出正片（`POSITIVE`），绝不自动生成多余负片污染 `MediaStore`；
   - 在 [ViewerChromeAndInsetsDelegate.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/chrome/ViewerChromeAndInsetsDelegate.kt) 的 `BentoViewerActionMenu` 与 [ViewerExportCoordinator.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/export/ViewerExportCoordinator.kt) 新增显式选项：**导出正负片对比图（`_split`）**与**导出数字负片（`_negative`）**，统一经由 `ExportSink` 交付。
6. **单语言国际化资源与单元测试**：
   - 补齐 `values/strings.xml` 与 `values-zh-rCN/strings.xml`（严禁双语混排与任何商业胶片/扫描仪商标词）；
   - 覆盖 `ColorRecipeBottomSheet`、自定义配方仓库、`DarkroomEditorViewModel` 视图模式/双缓冲、拉帘命中带几何与分屏合成单测。

### 1.2 明确不做（Out of Scope，留待 Stage 4 / Stage 5+）
- **Stage 4**：`ScenePreset` 与自定义配方绑定、半格同卷/多摄镜头一致性协同、`CameraMultiCaptureDispatcher.kt` EXIF 遗漏修补、真机性能基准测试与全量验收。
- **Stage 5+**：端侧单目深度估计与线性 HDR 计算散景（Bokeh）。

---

## 2. 核心架构决策与交互契约

### 2.1 相机端轻量化与自定义配方隔离
- **相机取景器保持零干扰**：相机端 `CameraBentoDeckView` 与 `ColorRecipeBottomSheet` **严禁**出现负片视图、拉帘对比或繁杂的校色头滑块，保持轻量快拍定位。
- **2×3 底片 + 3 列印放风格条**：
  - 上方 2×3 瓷白网格展示 6 款内置底片（`Default` / `Neutral` / `Air` / `Amber` / `Nocturne` / `Silver Mono`），选中态使用 `colorPrimaryContainer` + `1.5dp` `colorPrimary` 描边 + `10dp` Squircle 圆角；
  - 下方 3 列印放分段条（`Balanced` | `Crisp` | `Deep Print`）：选中底片时自动联动高亮其 `defaultPrintStyleId`，同时允许用户拍照前独立切换印放风格；
  - 若存在用户自定义配方，在印放条下方显示紧凑横向滚动胶囊条；点击 `Customize` 可从相机直接打开轻量配方微调弹窗（或跳转自定义页）。
- **状态持久化**：
  - `PreferenceKeys.KEY_DIGITAL_FILM_RECIPE_JSON` 保存完整 `DigitalFilmRecipe` JSON；`PreferenceKeys.KEY_DIGITAL_FILM_PRESET` 继续作为 `emulsionId` 索引同步更新；
  - `CameraLutController` 从 `SettingsRepository` 读取完整配方并下发 `ColorProcessor.updateDigitalFilmRecipe(...)`。

### 2.2 暗房 GPU-First 接入与正负片双缓冲缓存
- **GPU-First 默认开启**：`DarkroomRenderSpec.fromImageGroup(...)` 默认采用 `SettingsRepository.current().useGpu`（默认 `true`），使暗房防抖预览和全分辨率导出统一走 `GpuColorPipeEngine::processToBitmap` / `processAndSaveImage`，仅在 GPU 不可用或特殊路径回退 CPU `ColorPipe.cpp`。
- **两级渲染缓存指纹（`DarkroomEditorViewModel`）**：
  - **负片指纹（`NegativeFingerprint`）**：`emulsionId`、`emulsionOverrides`（`exposureRatingEv` / `developmentPush` / `grainScale`）、`optics`、`exposure`、`wbMode`/`wbTempOffset`/`wbTintOffset`、`activeGroup.baseName`、`selectedHalfFrameIndex`；
  - **印放指纹（`PrintFingerprint`）**：`printStyleId`、`printAdjustments`（`autoMetering` / `densityOffset` / `printerLightR/G/B` / `contrastOffset`）、常规 `EditConfig` 调色项（`contrast`/`saturation`/`highlights`/`shadows`/`whites`/`blacks`）。
  - 在 `SPLIT_CURTAIN` 模式下：若仅印放指纹变化而负片指纹未变，**直接复用 `negativePreviewBitmap`**，仅并发重渲左侧正片 `previewBitmap`，大幅降低交互延迟；离开 `SPLIT_CURTAIN`/`NEGATIVE` 模式或调用 `SetActiveGroup` 切图时立即清空并释放 `negativePreviewBitmap`。

### 2.3 视口内三态悬浮胶囊与 `NegativeCurtainOverlayView`
1. **三态悬浮胶囊（`layout_film_view_mode_capsule`）**：
   - 位于 `fragment_image_viewer.xml` 图像视口下缘居中（动态避让 `viewer_bento_deck`、`edit_adjustment_panel` 与 `film_workbench_panel`）；
   - 显示规则：`hasDng && currentLog == "None" && currentLut == "None"` 时显示 `Positive | Split | Negative`；切换至 `Log & LUT` 模式或纯 JPG 照片时自动隐藏并将 `digitalFilmViewMode` 复位为 `POSITIVE`。
2. **`NegativeCurtainOverlayView` 坐标对齐与手势隔离**：
   - 参照 [HalfFrameDimOverlayView.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/ui/HalfFrameDimOverlayView.kt) 放置于 `item_image_group.xml` 的 `image_container` 中紧邻 `ZoomableImageView`；
   - 绑定与正片 `ZoomableImageView` 完全一致的 `ImageDisplayGeometry`（`contentRect` / `visibleRect` / `outlineRect` / `outlineRadius`）与变换矩阵，在右侧 `[splitX, contentRect.right]` 区域内裁剪绘制已显影的 `negativePreviewBitmap`；
   - 绘制 `1.5dp` 垂直分割线（带 `1dp` 深色细描边保证亮暗背景均清晰可读）与居中 M3 圆形拖拽手柄；
   - **触摸冲突处理**：仅当 `ACTION_DOWN` 落在分割线水平命中带 `[splitX - 28dp, splitX + 28dp]` 内时接管事件并调用 `parent?.requestDisallowInterceptTouchEvent(true)`（防止触发 `ViewPager2` 左右翻页或 `ZoomableImageView` 平移）；命中带外完全透传给下层 `ZoomableImageView`；双击分割线平滑复位 `splitRatio = 0.5f`。

### 2.4 暗房独立三组正交数字胶片工作台
- 保持原有 `edit_adjustment_panel`（`Light` / `Range` / `Tone` / `WB` / `Color`）简洁不变；在暗房底部操作栏新增「Digital Film」工作台入口（仅当当前照片含 DNG 且非 Log/LUT 锁定，或用户主动从配方切换进入 Digital Film 时可用），展开独立的 Bento 浮岛工作台 `film_workbench_panel`：
  - **Group 0 · 底片与显影（`Emulsion & Dev`）**：6 款底片横向胶囊选择器 + `Exposure Rating`（`-1.0..+2.0 EV`）+ `Development Push`（`-1.0..+2.0`）+ `Grain`（`0.0..2.0`）；
  - **Group 1 · 印放与校色头（`Print & Color Head`）**：`Balanced | Crisp | Deep Print` 3 列按钮 + `Auto Metering` 开关 + `Print Density`（`-0.35..+0.35`）+ `Color Head C–R / M–G / Y–B`（`-0.20..+0.20`）+ `Print Contrast`（`-0.30..+0.30`）；
  - **Group 2 · 镜头光学（`Lens Optics`）**：`Chromatic Aberration` + `Vignette` + `Edge Softness` + `Glow` + `Halation`（均 `0.0..1.0`）。
- 底部动作行：`Save Recipe`（保存为自定义配方）| `Reset`（复位为当前底片默认参数）| `Cancel` / `Done`（均严格 `persistToPrefs = false`）。

### 2.5 导出中心显式分屏/负片导出
- 在 [ViewerChromeAndInsetsDelegate.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/chrome/ViewerChromeAndInsetsDelegate.kt) 的 `BentoViewerActionMenu` 中，当且仅当当前图像含 DNG 且处于 Digital Film 模式时，追加两项 `Role.ROW` 菜单项：
  - `MENU_EXPORT_SPLIT`（导出正负片对比图）
  - `MENU_EXPORT_NEGATIVE`（导出数字负片）
- [ViewerExportCoordinator.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/export/ViewerExportCoordinator.kt) 执行全分辨率导出：
  - **数字负片**：以 `digitalFilmViewMode = DigitalFilmViewMode.NEGATIVE` 调用 `DarkroomRenderEngine.render`，经 `MediaStoreExportSink` 写入 `${baseName}_negative.jpg`；
  - **正负片对比图**：分别全分辨率渲染 `POSITIVE` 与 `NEGATIVE`（单帧尺寸），在离屏 `Canvas` 按当前 `splitRatio` 合成并绘制 `2px` 中性分割线后编码 JPEG，经 `MediaStoreExportSink` 写入 `${baseName}_split.jpg`，并立即 `recycle()` 两个中间全尺寸 `Bitmap`。

---

## 3. MVI 状态与意图契约

### 3.1 `DarkroomEditorUiState` 新增字段
```kotlin
val digitalFilmViewMode: DigitalFilmViewMode = DigitalFilmViewMode.POSITIVE,
val splitCurtainRatio: Float = 0.5f,          // [0.05f, 0.95f]
val isFilmWorkbenchOpen: Boolean = false,
val selectedFilmWorkbenchGroup: Int = 0,      // 0: Emulsion, 1: Print, 2: Optics
val negativePreviewBitmap: Bitmap? = null,
val negativePreviewVersion: Long = 0L,
val canUseDigitalFilmViewModes: Boolean = false
```

### 3.2 `DarkroomEditorUserIntent` 新增意图
- `SetDigitalFilmViewMode(val mode: DigitalFilmViewMode)`
- `UpdateSplitCurtainRatio(val ratio: Float)`
- `SetFilmWorkbenchOpen(val open: Boolean)`
- `SelectFilmWorkbenchGroup(val groupIndex: Int)`
- `UpdateDigitalFilmRecipe(val recipe: DigitalFilmRecipe)`
- `ResetDigitalFilmRecipe`

---

## 4. 分步工程实施清单

1. **Step 3.1 — 自定义配方仓库与相机端持久化**
   - 文件：`app/src/main/java/top/maary/darkbag/repository/DigitalFilmRecipeRepository.kt`（新增）、`PreferenceKeys.kt`、`DarkbagPreferences.kt`、`SettingsRepository.kt`、`CameraLutController.kt`；
   - 实现自定义配方的增删改查（JSON 文件存储于 `filesDir/digital_film_recipes.json`）与 `KEY_DIGITAL_FILM_RECIPE_JSON` 持久化。
2. **Step 3.2 — 相机 `ColorRecipeBottomSheet` 矩阵升级与国际化字符串**
   - 文件：`app/src/main/java/top/maary/darkbag/ui/ColorRecipeBottomSheet.kt`、`app/src/main/res/values/strings.xml`、`app/src/main/res/values-zh-rCN/strings.xml`；
   - 升级 `Digital Film` 标签页为「2×3 底片 + 3 列印放条 + 自定义配方胶囊 + `Customize`」；严守 Invariant 5（M3 Expressive 容器、瓷白内块、纯正单语言、零商标词）。
3. **Step 3.3 — `DarkroomRenderSpec` GPU-First 与视图模式贯通**
   - 文件：`DarkroomRenderSpec.kt`、`DarkroomRenderEngine.kt`、`DarkroomEditorUiState.kt`、`DarkroomEditorUserIntent.kt`、`DarkroomEditorViewModel.kt`；
   - 接入 `digitalFilmViewMode`、默认对齐 `useGpu`、实现负片/印放双指纹防抖缓存渲染与内存释放。
4. **Step 3.4 — `NegativeCurtainOverlayView` 与三态悬浮胶囊**
   - 文件：`app/src/main/java/top/maary/darkbag/ui/NegativeCurtainOverlayView.kt`（新增）、`item_image_group.xml`、`ImageViewerAdapter.kt`、`fragment_image_viewer.xml`、`ImageViewerFragment.kt`；
   - 实现 1:1 `ImageDisplayGeometry` 裁剪渲染、28dp 命中带触摸拦截、双击复位与三态胶囊交互。
5. **Step 3.5 — 暗房独立三组数字胶片工作台与显式分屏/负片导出**
   - 文件：`app/src/main/java/top/maary/darkbag/viewer/editor/DarkroomFilmWorkbenchController.kt`（新增）、`DarkroomEditorPanelDelegate.kt`、`ViewerChromeAndInsetsDelegate.kt`、`ViewerExportCoordinator.kt`；
   - 构建 `Emulsion & Dev` / `Print & Color Head` / `Lens Optics` 三组 Bento 工作台（`persistToPrefs = false`），并接入 `BentoViewerActionMenu` 的 `_split` / `_negative` 显式导出。
6. **Step 3.6 — 单元测试、质量门禁与审查签核**
   - 文件：`app/src/test/java/...`（补全仓库 CRUD、`ColorRecipeBottomSheet.RecipeSelectionSession`、`DarkroomEditorViewModel` 缓存与视图切换、`NegativeCurtainOverlayView` 命中几何等测试）。

---

## 5. 关键工程风险与防坑指南

1. **触摸冲突（`ViewPager2` vs `ZoomableImageView` vs 拉帘）**：
   - `NegativeCurtainOverlayView` 仅在 `[splitX - 28dp, splitX + 28dp]` 内返回 `true` 并调用 `parent?.requestDisallowInterceptTouchEvent(true)`；命中带外必须返回 `false` 保持单指平移、双指缩放与左右翻页流畅。
2. **全分辨率分屏导出 OOM 防护**：
   - 合成 `_split` 全分辨率图时必须使用 `Dispatchers.IO`，合成完毕立即对临时 `posBitmap` / `negBitmap` 调用 `recycle()`，避免同时驻留三张 12MP–50MP ARGB_8888 位图。
3. **半格双联照片与拉帘互斥策略**：
   - 半格照片在暗房编辑态下已有 `HalfFrameDimOverlayView` 高亮单帧选区；若当前为半格且处于 `SPLIT_CURTAIN` 模式，由 `DarkroomRenderEngine` 对整张半格合成图分别渲染正片与负片后再交由 `NegativeCurtainOverlayView` 对比，禁止与 `hf_dim_overlay` 同时激活遮挡手势。
4. **单语言与商标合规红线（Invariant 5）**：
   - 禁止双 `TextView` 拼装中英混排标题，禁止在按钮内用 `\n` 拼接中英文，禁止出现任何商业胶片型号或商业扫描仪品牌名称。

---

## 6. Stage 3 专项验收核对清单（Exit Criteria）

- [x] `ColorRecipeBottomSheet` 展示 2×3 底片网格 + 3 列印放风格条 + 自定义配方胶囊，切换底片自动联动默认印放且可独立调整。
- [x] `DarkroomRenderSpec` 默认对齐 `useGpu`；暗房切换 `Positive | Split | Negative` 胶囊与拖拽 `NegativeCurtainOverlayView` 60fps 流畅、缩放平移像素级对齐、无 `ViewPager2` 手势冲突。
- [x] 暗房三组正交数字胶片工作台严格以 `persistToPrefs = false` 运行，与相机全局预设零污染。
- [x] 常规保存仅输出正片；仅通过菜单显式触发时才经 `MediaStoreExportSink` 导出 `_split` 或 `_negative` JPG，无中间内存泄漏。
- [x] `values/strings.xml` 与 `values-zh-rCN/strings.xml` 纯正单语言、无商标词；`app/src/main/cpp/hdr-plus` 零改动。
- [x] `./gradlew testDebugUnitTest --rerun-tasks` — **100% PASS**。
- [x] `./gradlew ":app:buildCMakeRelease[arm64-v8a]"` — **0 错误、0 警告**。
- [x] `design_and_code_reviewer` 子代理双视角审查签核 **`APPROVED`**，完成 Stage 3 原子提交与推送。
