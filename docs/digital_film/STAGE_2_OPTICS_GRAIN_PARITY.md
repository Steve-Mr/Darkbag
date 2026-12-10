# Stage 2 实施规范：线性光学前置、Blue Noise 物理颗粒、自动测光与 GPU 暗房预览

> [!NOTE]
> 上级总纲：[MASTER_SPEC.md](file:///home/maary/Build/Darkbag/docs/digital_film/MASTER_SPEC.md)
> 本阶段目标：在 Stage 1 双段式色彩核心基础上，补齐真实的镜头光学像差、分辨率无关 Blue Noise 负片密度域颗粒、场景键控自动测光；同时打通 GPU-First 暗房实时预览、解除 3D LUT 光学串味、并在取景器端实现所见即所得（WYSIWYG）光学对齐。

---

## 1. 核心设计决策与边界（Frozen Contracts）

1. **3D LUT 与数字底片兼容性契约**
   - **Layer 1 互斥**：`Log / 3D LUT` 与 `Digital Negative → Darkroom Print` 在物理上互斥，不串联。
   - **Layer 2 独立解耦**：当 `hasLut == true` 且开启 `Mode 4` 时，使用独立的中性 LUT 专属光学配置（`resolveLutOpticalFinishRuntime`：`ca=0.10, soft=0.08, vig=0.12, glow=0.14, halation=0.06, grain=0.18, mono=false`），彻底阻断从上一次 `Nocturne` 或 `Silver Mono` 切到 3D LUT 时的串味 Bug。
   - **纯净中性 Rec.709 LUT 基座**：`applyDigitalFilmNeutralLutBase` 移除旧 DIR 与纯度衰减残留，仅保留零色偏 18% 灰锚定 AgX 高光滚落保护。
2. **GPU-First 渲染与 CPU-as-Fallback**
   - `GpuColorPipeEngine` 新增 `processToBitmap(...)` 直接通过 `AHardwareBuffer` 渲染并回写 `outputBitmap`（跳过 libjpeg-turbo 编码）；
   - `native-lib.cpp` 对全分辨率 JPG 导出与暗房预览（`outputBitmap != null`）均优先走 GPU，确保暗房实时调色与最终导出 100% 一致；CPU `ColorPipe.cpp` 仅作为 Fallback 保留并同步核心能力。
3. **取景器优先所见即所得（WYSIWYG）**
   - `LutGlShaderPipeline.kt` OES 路径同步上线内联 CA、自然渐晕、边缘柔化、1/4 分辨率 FBO 双尺度 Glow/Halation（含 FBO 不支持时的自动降级）与 128×128 `GL_R8` Blue Noise 颗粒；RAW Bayer 调试取景器同步自然渐晕、LUT 解耦与密度域 Blue Noise 颗粒。
   - 取景器不运行 64×64 缩略图回读测光（由硬件 AE 负责且避免逐帧阻塞）。
4. **`Default` 底片光学克制标定**
   - `default` 默认光学收紧为克制且有品格的定焦镜头尺度：`ca=0.16, soft=0.12, vig=0.20, glow=0.16, halation=0.10`。

---

## 2. 分步工程实施清单

1. **Step 2.1 — GPU-First 暗房预览（`GpuColorPipeEngine.h/.cpp` + `native-lib.cpp`）**
   - 新增 `GpuColorPipeEngine::processToBitmap(..., unsigned char* outRgbaBuffer, int outWidth, int outHeight, ...)`；
   - `executePipeline` 支持 `(outRgbaBuffer, outWidth, outHeight)` 目标尺寸覆盖，完成渲染后直接 `memcpy` 4 字节 RGBA 行至 `outRgbaBuffer`。
2. **Step 2.2 — LUT 光学解耦、纯净基座、克制 `Default` 与 Blue Noise 生成器（`DigitalFilmEngine.*` + Kotlin 模型）**
   - 更新 `DigitalEmulsionCatalog` / `DigitalFilmRecipe` / `DigitalFilmEngine.cpp` 的 `default` 光学默认值；
   - 实现 C++ `resolveLutOpticalFinishRuntime()` 与 Kotlin `DigitalFilmRuntimeResolver.resolveLutOpticalFinish()`；
   - 净化三端 `applyDigitalFilmNeutralLutBase`；
   - 实现确定性 128×128 可平铺高通 `generateTileableBlueNoise128`（C++ 与 Kotlin 双端同源）。
3. **Step 2.3 — 线性光学 Pass、双尺度 Halation 与密度域 Blue Noise 颗粒（`GpuProgram.*` + `GpuColorPipeEngine.cpp` + `GpuColorPipeShader.h`）**
   - `GpuColorPipeEngine` 懒加载并管理 `blueNoiseTexId_`（`GL_R8`, `GL_REPEAT`），并在 `release()` 中释放；
   - Pass 2 升级为紧致（`1.5 texel`）+ 宽广（`3.5 texel`）双尺度模糊；Pass 1 Halation 阈值 `0.65`、红橙权重 `(1.0, 0.20, 0.02)`；
   - Pass 3 在线性光域执行径向 CA、径向边缘柔化与 $\cos^4$ 自然渐晕；
   - Digital Film 直出时在负片密度域 `deltaDir` 注入分辨率无关 Blue Noise 颗粒（正片与负片视图同享）；3D LUT Mode 4 时在 LUT 之后叠加同一套 Blue Noise 颗粒。
4. **Step 2.4 — 64×64 场景键控自动测光（`DigitalFilmEngine.*` + `GpuColorPipeEngine.cpp` + `ColorPipe.cpp` + `DigitalFilmRuntimeResolver.kt`）**
   - 实现 `computeSceneKeyAutoMeter`，对 `med_d < -0.22` 的低照度夜景抑制正向提亮（上限 `+0.04`），普通场景夹紧 `[-0.10, +0.08]`，色平衡夹紧 `[-0.05, +0.05]`；
   - GPU 路径在 `planarRgb` 路径直接采样 64×64 网格，在 `isTextureInput` 路径通过懒加载 64×64 `GL_RGBA8`（Reinhard 可逆打包）FBO 极速读取 16KB 缩略图计算并折叠进 `density_offset` 与 `printer_lights`。
5. **Step 2.5 — 所见即所得取景器同步（`LutGlShaderPipeline.kt`）**
   - 上传 `GL_R8` Blue Noise 纹理并建立 1/4 分辨率 Glow/Halation FBO Ping-Pong（完整 `releaseGlResources()` 释放）；
   - OES 路径同步线性光学前置（CA、边缘柔化、渐晕、1/4-res Glow/Halation）、LUT 解耦与密度域 Blue Noise 颗粒；RAW Bayer 路径同步自然渐晕、LUT 解耦与密度域 Blue Noise 颗粒。
6. **Step 2.6 — 单元测试、质量门禁与审查签核**

---

## 3. Stage 2 专项验收核对清单（Exit Criteria）

- [x] `DigitalFilmRecipeTest` 新增通过：LUT 光学解耦测试、纯净中性 LUT 基座测试、夜景自动测光黑位保护测试、`generateTileableBlueNoise128` 确定性与分布测试、三端共享常数测试。
- [x] `GpuColorPipeEngine::processToBitmap` 成功接管暗房预览，且所有新增 `GLuint`（`blueNoiseTexId_`、`meterFbo_`、`meterTex_`、取景器 `vfGlow*`）在 `release()` / `releaseGlResources()` 中完整释放。
- [x] `app/src/main/cpp/hdr-plus` 零改动；Mode `0..3` 与 Flat Log 零回归。
- [x] `./gradlew testDebugUnitTest --rerun-tasks` — **100% PASS**。
- [x] `./gradlew ":app:buildCMakeRelease[arm64-v8a]"` — **0 错误、0 警告**。
- [x] `design_and_code_reviewer` 子代理双视角审查签核 **`APPROVED`**，完成 Stage 2 原子提交与推送。
