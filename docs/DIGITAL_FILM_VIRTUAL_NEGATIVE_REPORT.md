# Darkbag 物理胶片管线演进报告：从启发式 Digital Film 到「虚拟负片 → 扫描印放」

> [!NOTE]
> 本文档为纯技术调研与架构可行性报告，基于当前仓库 `DigitalFilmEngine`、`ColorPipe`、`GpuColorPipeEngine`、`LutGlShaderPipeline`、`RenderRecipe` 及 `AGENTS.md` 架构契约编写，不直接修改任何源码。

---

## 1. 文档定位与核心结论（Executive Summary）

### 1.1 对标目标（C-41 推文路线）
Ryo Nakae（`@ryo_dg`）发布的 **C-41** 应用核心描述如下：
> 「不使用预设或 LUT，而是基于实存胶片的特性从 RAW 生成虚拟负片，并采用与实际胶片扫描仪相同的机制进行反转与印放；实现色彩、粒状感、像差、散景等真实胶片级照片。」

其配图展示了标志性的**正片 / 橙色色罩负片分屏对比**与模拟胶片机操作界面。

### 1.2 核心结论与方向判断
对照 Darkbag 现有实现（[DigitalFilmEngine.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.h)、[DigitalFilmEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.cpp)、[GpuColorPipeShader.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeShader.h)），**目前尚未达到推文所描述的“虚拟负片 → 扫描反转”双段式流程**：

1. **色彩管线**：当前 `applyDigitalFilmCore` 是一套**单阶段正片直出（Single-Stage Positive Filmic）**启发式色调映射器（固定 `kDirMatrix` + 肤色保护纯度衰减 + 三通道共享参数的 AgX H-D 曲线 + sRGB 冷暖分离），缺少分通道非对称肩/趾部、C-41 橙色色罩以及虚拟扫描仪/相纸反演阶段。
2. **光学像差与颗粒**：仅 GPU 路径（[GpuColorPipeEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeEngine.cpp)）拥有 1/4 分辨率 Glow 与暖红 Halation；CPU 路径（[ColorPipe.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/ColorPipe.cpp)）与实时取景器（[LutGlShaderPipeline.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/processor/LutGlShaderPipeline.kt)）均缺失 Glow/Halation；横向色差（CA）、自然渐晕、边缘柔化三端均未实现；颗粒为 sRGB 尾部 2×2 像素晶格噪声，未与负片密度和物理画幅尺度耦合。
3. **散景（Bokeh）**：仓库中无深度估计与计算散景渲染管线。

**可行性与投入产出比（ROI）总评**：
- **极高可行性 / 强烈建议落地**：「**镜头光学前置 → 虚拟负片显影 → 虚拟扫描仪/RA-4 印放 + 物理多尺度颗粒**」完全建立在 Darkbag 现有的 **16-bit Linear RAW + Sabre 多帧融合 + `GpuColorPipeEngine` 16F 多 Pass FBO** 之上，无需引入重型第三方依赖，12MP 全分辨率 GPU 额外开销可控在 **~20–35 ms** 内，能彻底把 Digital Film 升级为真正可切换负片/扫描仪的数字暗房系统。
- **建议延后为可选实验项**：**计算散景（Bokeh）**。受限于 Android 生态深度流碎片化、需引入 30–60 MB 端侧深度模型（目前 [app/build.gradle](file:///home/maary/Build/Darkbag/app/build.gradle) 零 AI 运行时依赖）、显著的推理耗时与发热，以及复杂边缘抠图穿帮对“纯粹光学真实感”的破坏风险，不建议作为近期主线阻塞项。

---

## 2. C-41 物理胶片路线的端到端技术拆解（理论与工程实现）

### 2.1 端到端物理管线总览

```mermaid
flowchart TD
    Raw["Scene-Referred Linear RAW (16-bit)"] --> Prep["LSC + 线性 WB + CCM -> Linear Rec.2020 / XYZ"]
    Prep --> Optics["Stage 1: 镜头光学前置 (线性光域)"]

    subgraph Stage1["Stage 1: Lens Optics (Linear Radiance)"]
        CA["横向色差 (径向 RGB UV 偏移)"]
        Edge["边缘像场柔化 & cos^4 自然渐晕"]
        HalGlow["高光提取 + 双尺度 Glow & 偏红橙 Halation"]
        CA --> Edge --> HalGlow
    end

    Optics --> Neg["Stage 2: 虚拟负片曝光与显影"]

    subgraph Stage2["Stage 2: Virtual Negative"]
        Spec["3x3 乳剂光谱矩阵 -> log10(E)"]
        HD["三通道独立 H-D 曲线 (Toe/Shoulder/Gamma)"]
        DIR["密度域 DIR 层间抑制矩阵"]
        Grain["分辨率无关物理颗粒 (密度域耦合)"]
        Mask["C-41 橙色色罩 D_mask 耦合"]
        Spec --> HD --> DIR --> Grain --> Mask
    end

    Mask -->|"模式 A: 负片直出 / 拉帘对比"| NegView["透射率 10^(-D_neg) -> sRGB 橙底负片"]
    Mask -->|"模式 B: 暗房扫描与印放"| Scan["Stage 3: 虚拟扫描仪 / RA-4 印放"]

    subgraph Stage3["Stage 3: Virtual Scanner / Print"]
        Stat["低分缩略图统计 (自动密度/色平衡)"]
        Trans["染料副吸收透射 & 扣除片基 D_min"]
        Inv["对数密度反演 + Printer Lights (Y/M/C)"]
        Curve["扫描仪/相纸曲线 (Frontier / Noritsu / RA-4)"]
        Stat -.-> Inv
        Trans --> Inv --> Curve
    end

    Curve --> Tail["Stage 4: 用户微调 (HSWB) + TPDF 抖动 -> sRGB 成片"]
```

### 2.2 Stage 1：线性光域光学前置（Lens Optics Pass）
所有光学像差与散射**必须发生在负片非线性压缩之前**（即线性辐射度域），才能保证强光源产生真实的胶片光晕与色散高光边缘：

1. **横向色差（Lateral Chromatic Aberration, CA）**：
   以光心 $\mathbf{c} = (0.5, 0.5)$ 为原点，按归一化半径 $r = \|\mathbf{u} - \mathbf{c}\|$ 对 R/B 通道施加径向缩放偏移：
   $$\mathbf{u}_R = \mathbf{c} + (\mathbf{u} - \mathbf{c})(1 + k_{\text{ca}} r^2), \quad \mathbf{u}_B = \mathbf{c} + (\mathbf{u} - \mathbf{c})(1 - k_{\text{ca}} r^2)$$
2. **边缘像场柔化与自然渐晕（Edge Softness & Natural Vignetting）**：
   - 边缘柔化：基于距中心半径 $r$ 的 `smoothstep` 权重，将原图与低通纹理混合，模拟老镜头边缘球差/慧差分辨率下降。
   - 物理渐晕：手机系统 LSC（Lens Shading Correction）通常会把镜头暗角完全拉平；复古胶片镜头感需要在线性域乘回可控的 $\cos^4\theta$ 衰减因子 $V(r) = (1 - \alpha_{\text{vig}} r^2)^2$。
3. **双尺度 Glow 与片基反射 Halation**：
   - 在 1/4 分辨率 `GL_RGBA16F` FBO 中提取超阈值线性高光 $\max(C - \tau, 0)$，经可分离高斯模糊后叠加回线性光：
     - **Glow**：中性或微暖色、较大半径的乳剂层扩散；
     - **Halation**：强偏红橙权重（如 `(1.0, 0.25, 0.04)`），模拟光线穿过乳剂在片基背面反射回感红层的物理现象（无 Remjet 防光晕层胶卷如 Cinestill 800T 显著增强）。

### 2.3 Stage 2：虚拟负片曝光与显影（Virtual Negative）
1. **工作色域与紧凑乳剂光谱矩阵**：
   - 先将线性传感器信号转入宽色域 **Linear Rec.2020**（[ColorPipe.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/ColorPipe.cpp#L1220-L1227) 已有 `M_XYZ_to_Rec2020_D65`），避免在 Rec.709 下提前裁切高饱和霓虹灯、晚霞或花朵的高光通道。
   - 通过离线全光谱仿真（Spectral Upsampling $\times$ 厂商 datasheet 三层光谱灵敏度曲线 $S_{B,G,R}(\lambda)$ 积分）拟合出每款胶卷的 $3\times 3$ 紧凑乳剂灵敏度矩阵 $M_{\text{sens}}$，计算对数曝光量：
     $$e_c = \log_{10}\!\big(\max((M_{\text{sens}} \mathbf{L})_c,\; 10^{-6})\big) + \Delta\text{EV}_{\text{stock}, c}$$
2. **三通道独立 H-D 特性曲线（Sensitometric Curve）**：
   每层乳剂拥有独立的趾部（Toe）、线性斜率（$\gamma_c$）、肩部（Shoulder）与最小密度（$D_{\min, c}$）。可用参数化广义 Logistic 函数或 **256 点 1D 浮点纹理**表达：
   $$D_c^{\text{raw}} = D_{\min, c} + \frac{D_{\max, c} - D_{\min, c}}{\big(1 + \exp(-k_c (e_c - e_{0,c}))\big)^{\nu_c}}$$
   当红/绿/蓝三层的 $e_{0,c}$、$\gamma_c$ 与肩趾非对称度不同时，欠曝暗部偏青绿、过曝高光暖黄柔和衰减等**真实胶片色偏（Color Crossover）**会自然涌现，无需硬编码肤色/高光补丁。
3. **密度域 DIR 层间化学抑制**：
   显影过程中释放的抑制剂在**密度域**形成 $3\times 3$ 交叉耦合（而非仅线性光域饱和度矩阵）：
   $$\mathbf{D}_{\text{dye}} = \mathbf{D}_{\min} + M_{\text{DIR}} \cdot (\mathbf{D}^{\text{raw}} - \mathbf{D}_{\min})$$
4. **C-41 橙色色罩（Orange Masking Couplers）**：
   真实彩负的未曝光成色剂呈深橙色，随 CMY 染料生成按比例消耗，其净密度贡献可建模为：
   $$D_{\text{neg}, c} = D_{\text{dye}, c} + D_{\text{mask}, c} \cdot \left(1 - \frac{D_{\text{dye}, c} - D_{\min, c}}{D_{\max, c} - D_{\min, c}}\right)$$
   当需要**直接查看虚拟负片**时，仅需将负片透射率 $T_c = 10^{-D_{\text{neg}, c}}$ 经 sRGB OETF 输出，即可得到与实体底片扫描完全一致的橙底负片。

### 2.4 Stage 3：虚拟扫描仪反转与暗房印放（Virtual Scanner / RA-4 Print）
同一卷底片经不同冲洗店设备会呈现截然不同的审美性格，核心在于**扫描仪/相纸模型**：

- **路线 A：虚拟胶片扫描仪（如 Frontier SP-3000 / Noritsu HS-1800 风格）**
  1. **染料副吸收与扫描仪光源采样**：模拟染料吸收光谱矩阵 $A_{\text{dye}}$（青/品红/黄染料在非主波段的副吸收）与扫描仪 RGB 光源：
     $$T_{\text{scan}, c} = 10^{-(A_{\text{dye}} \mathbf{D}_{\text{neg}})_c}$$
  2. **去片基橙罩与对数密度反演（参考 Cineon / Darktable `negadoctor`）**：
     采样或读取片基未曝光透射率 $T_{\text{base}, c} = 10^{-D_{\text{base}, c}}$，做比值归一化消除橙罩，并施加 **Printer Lights（Y/M/C 校色光）** 与扫描反差幂次 $\gamma_{\text{scan}, c}$：
     $$I_{\text{inv}, c} = \left(\frac{T_{\text{base}, c}}{T_{\text{scan}, c}}\right)^{\gamma_{\text{scan}, c}} \cdot g_{\text{printer}, c}$$
  3. **扫描仪色彩科学映射与输出曲线**：施加扫描仪专有 $3\times 3$ 矩阵与 S 型输出曲线（如 Frontier 偏青绿高光与通透肤色、Noritsu 高宽容度中性影调）。
- **路线 B：虚拟暗房相纸放大印放（RA-4 Optical Enlarger）**
  将负片透射光经放大机色温滤片投影至相纸（如 Kodak Endura / Fuji Crystal Archive）的高反差 H-D 曲线上，呈现更浓重的暗部密度与油润反差。
- **关键工程机制——整帧自动测光与色平衡（Whole-Frame Auto-Scanner Calibration）**：
  负片具有 12–14 档宽容度，若硬套固定扫描偏置，用户稍有欠曝或过曝成片就会发灰或严重偏色。参考真实扫描仪逻辑，在 Stage 2 后对 **1/8 或 64×64 低分辨率负片缩略图**统计 5%–95% 分位密度，自动求解基础扫描曝光与 RGB 平衡偏置；同时提供“**锁定曝光 / 手动 Printer Lights**”开关，供高阶用户主动探索欠曝偏绿或过曝氛围。

### 2.5 Stage 4：分辨率无关物理颗粒（Resolution-Independent Physical Grain）
- **注入位置**：颗粒应当注入在**负片密度域**（而非 sRGB 末尾），随后经过扫描仪反差曲线放大，这样颗粒才会与暗部/亮部反差天然融为一体。
- **物理尺度归一化**：以 35mm 全画幅底片对角线（43.27 mm）为基准，根据当前渲染分辨率（12MP、48MP 或 1080p 预览）计算等效像素物理尺寸缩放因子 $s_{\text{frame}}$，确保不同分辨率与裁剪比例下颗粒粗细观感一致。
- **低成本 GPU 近似**：用 1 张 128×128 可平铺 **Blue Noise 纹理**混合两级频带（高频银盐微粒 + 低频染料云团簇），幅值随负片局部曝光/密度与 ISO 调制（欠曝暗部更粗、高光更细）。

### 2.6 Stage 5：计算散景（Computational Bokeh）
手机小底主摄物理景深极深，若要模拟 35mm f/1.4–f/2 散景，必须走独立深度管线：
$$\text{线性 RGB} \xrightarrow{\text{单目深度估计 / 双摄深度}} \text{Depth Map} \xrightarrow{\text{合焦距离 + 虚拟光圈}} \text{CoC Map} \xrightarrow{\text{线性 HDR 域分层弥散圆渲染}} \text{散景图}$$
**硬性约束**：散景渲染必须位于 **Stage 1/2 之前的线性 HDR 域**（否则背景点光源不会散开成明亮的胶片圆形光斑，只会变成灰暗糊团）。

---

## 3. Darkbag 现状审计与定向修正方案

### 3.1 当前代码逐层审计

| 层级 | 现有实现位置 | 现状与问题 |
| :--- | :--- | :--- |
| **C++ 色彩核心** | [DigitalFilmEngine.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.h)<br>[DigitalFilmEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/color/DigitalFilmEngine.cpp) | `applyDigitalFilmCore` 在线性 Rec.709 直接走正片曲线（固定 `kDirMatrix` + 肤色保护纯度衰减 + 共享形状 AgX H-D 曲线 + sRGB 分离）；`applyDigitalFilmGrain` 在 sRGB 域做 2×2 晶格噪声（`amp = 0.030f * p.grain * env`），无物理尺度归一化。 |
| **GPU 多 Pass 管线** | [GpuColorPipeEngine.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeEngine.h)<br>[GpuColorPipeEngine.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeEngine.cpp)<br>[GpuColorPipeShader.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuColorPipeShader.h)<br>[GpuLutTextureManager.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/gpu/GpuLutTextureManager.h) | 已有 1/4 分辨率 `GL_RGBA16F` 2-Pass Glow/Halation（`extractProgram_` + `blurProgram_`），可直接复用扩展；`uDistortionMode` 目前仅用于镜头畸变矫正；`GpuLutTextureManager` 已具备 3D 纹理缓存基础设施，可扩展用于缓存 1D 胶片曲线纹理与 Blue Noise 纹理。 |
| **三端一致性现状** | [ColorPipe.cpp](file:///home/maary/Build/Darkbag/app/src/main/cpp/ColorPipe.cpp)<br>[LutGlShaderPipeline.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/processor/LutGlShaderPipeline.kt) | 违反 [DEFAULT_COLOR_ENGINE_REMEDIATION_PLAN.md](file:///home/maary/Build/Darkbag/docs/DEFAULT_COLOR_ENGINE_REMEDIATION_PLAN.md) 不变量 I3：CPU 路径（`ColorPipe.cpp`）和取景器（`LutGlShaderPipeline.kt`）均**没有 Glow/Halation**，只有 Grain。 |
| **Kotlin 领域模型** | [DigitalFilmParams.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/model/DigitalFilmParams.kt)<br>[DigitalFilmCatalog.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/model/DigitalFilmCatalog.kt)<br>[RenderRecipe.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/model/RenderRecipe.kt)<br>[ImageGroup.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/models/ImageGroup.kt) | 14 维浮点扁平结构将乳剂特性、光学特性、颗粒强绑定在一起；`ColorPipe.h` 定义了 `ColorEngineMode` 0..5（Mode 4/5 为当前 Digital Film）。 |

### 3.2 结合 Darkbag 架构红线的定向修正方案

#### (1) 领域参数正交化（严格遵守 Invariant 2：`CaptureTaskSpec`）
严禁向 JNI/C++ 堆砌数十个零散原始参数。将配方正交拆分为三层不可变配置，嵌入 [RenderRecipe.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/pipeline/model/RenderRecipe.kt) 与 `EditConfig`（[ImageGroup.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/models/ImageGroup.kt)），跨 JNI 层通过紧凑浮点缓冲区或原生缓存结构体 ID 传递：
- **`FilmStockProfile`（胶卷乳剂特性）**：$3\times 3$ 乳剂光谱矩阵、三通道独立 H-D 曲线参数/查找表、密度域 DIR 矩阵、C-41 橙色色罩系数、颗粒物理尺度与底色灰雾 $D_{\min}$、防光晕特性。
- **`ScannerPrintProfile`（扫描仪与暗房印放配置）**：输出目标枚举（`FRONTIER` / `NORITSU` / `RA4_PRINT` / `NEGATIVE_VIEW`）、自动测光开关、Printer Lights（`cyan` / `magenta` / `yellow` / `density`）、扫描反差与色偏矩阵。
- **`LensOpticsProfile`（镜头光学配置）**：`chromaticAberration`、`edgeSoftness`、`vignette`、`glow`、`halation`（以及远期预留 `bokehAperture`）。

#### (2) 引擎版本化与历史照片向后兼容（关键补充）
**绝对不能直接静默修改现有 `COLOR_ENGINE_DIGITAL_FILM`（Mode 4/5）的数学公式**——否则用户在相册中重新打开或重渲染历史 DNG 时，旧照片的色调会突然发生不可预期的突变。
- **正确做法**：在 [ColorPipe.h](file:///home/maary/Build/Darkbag/app/src/main/cpp/ColorPipe.h) 新增独立引擎槽位（如 `COLOR_ENGINE_VIRTUAL_NEGATIVE = 6` 与 `COLOR_ENGINE_VIRTUAL_NEGATIVE_NO_LUT_OPTICS = 7`），或在 `RenderRecipe` / `EditConfig` 中显式记录 `emulsionEngineVersion`：
  - 历史照片（无新字段或 Mode 4/5）100% 保持原算法精确复现；
  - 新拍摄或用户在暗房主动切换至虚拟负片胶卷时，启用双段式物理管线。

#### (3) 充分利用现有无损工作流，不污染 `MediaStore`（遵守 Invariant 1：`CaptureSink`）
- **无需为“查看负片”额外保存一张 8-bit 负片 JPG**：拍摄时继续通过 `DirectMediaStoreSink` 输出主 JPG + 16-bit 无损压缩 DNG。
- 借助 Darkbag 已有的 DNG 无损重渲染管线，直接在 **暗房编辑器**（`DarkroomEditorController` / `DarkroomEditorViewModel`）中切换 `ScannerPrintProfile` 的输出模式，即可**实时无损生成正片、橙色色罩负片、以及左右拉帘对比视图**，且允许用户在拍完后像真实暗房一样对同一张底片更换扫描仪（Frontier ↔ Noritsu ↔ RA-4）并微调 Printer Lights。

#### (4) 借力 Sabre HDR+ 与宽色域管线优势（关键补充）
- **Sabre 多帧融合的高信噪比红利**：单帧手机 RAW 在暗部提亮 2–3 档后容易爆发彩噪；而 Darkbag 的 Sabre 多帧 RAW 融合（位于 `app/src/main/cpp/hdr-plus`）提供了远超单帧的线性暗部信噪比与动态范围，极其适合虚拟负片的**迫冲（Push/Pull）**与大宽容度扫描仪自动密度平衡。
- **跨仓库边界红线（`AGENTS.md` Section 2）**：所有物理负片、扫描仪、光学像差与颗粒改动**严格限制在 `app/src/main/cpp/color/`、`app/src/main/cpp/gpu/` 与 `app/src/main/java/`**，`app/src/main/cpp/hdr-plus` 保持零侵入与平台无关性。

#### (5) 与 Darkbag 现有拍摄模式的协同（关键补充）
- **半格模式（Half-Frame，`EditConfig.adjustments`）**：两格共用同一个 `FilmStockProfile`（同一卷胶卷），但允许单格独立调整曝光、Printer Lights 与漏光/时间戳（`flareType` / `showTimestamp`），完美还原“一卷胶卷两张连续底片”。
- **多摄模式（Multi-Camera，`MultiCamColorHarmonizer`）**：主副摄白平衡/照度统一后，共同喂入相同的 `FilmStockProfile + ScannerPrintProfile`，消除跨焦段色彩割裂感。

#### (6) UI 与设计规范落地（遵守 Invariant 5：Bento 矩阵与 M3 Expressive）
在 [ColorRecipeBottomSheet.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/ui/ColorRecipeBottomSheet.kt) 与 `DarkroomEditorPanelDelegate.kt` 中扩展「胶卷 / 扫描仪 / 光学」选项时：
- 外层容器使用语义化 M3 Expressive 容器色（`colorSurfaceContainer` / `colorTertiaryContainer` 等，`strokeWidth = 0`），内层点选块使用 `?attr/colorSurface` 瓷白块与动态圆角切换；
- **严格纯正单语言（i18n）**：所有胶卷/扫描仪名称、暗房术语均通过 `@string/...` 绑定单一 `TextView`，严禁中英双语混排或冗余括号说明；
- 遥测微标签保持简明专业（如 `STOCK` / `SCANNER` / `OPTICS`），严格限制最多 2 行并加 `ellipsize="end"`。

---

## 4. 现有开源生态与可参考算法库（含许可证合规边界）

| 项目 / 论文 | 来源 | 核心技术价值 | 对 Darkbag 的借鉴方式与合规边界 |
| :--- | :--- | :--- | :--- |
| **Spektrafilm**（原 `agx-emulsion`） | `github.com/andreavolpato/spektrafilm` | **物理胶片模拟事实标杆**。完整实现光谱升采样 → 胶卷 datasheet 光谱灵敏度 → DIR/橙罩显影 → 光晕/颗粒 → RA-4 相纸印放 → 扫描。 | **理论与模型参考**。<br>⚠️ **合规红线**：代码为 **GPLv3**、JSON 胶卷数据为 **CC BY-SA 4.0**。若 Darkbag 不采用 GPLv3 开源，**严禁直接拷贝其源码或数据文件**，必须依据公开光学/化学公式及胶片厂商公开 PDF datasheet 自行重新拟合参数。 |
| **Spectral Film LUT** | `github.com/JanLohse/spectral_film_lut` | Python 桌面工具，将胶片 datasheet 数字化并生成全光谱仿真结果与 `.cube` LUT。 | 可用作**离线验证基准台**：在桌面端对比 Darkbag 移动端紧凑物理模型与全光谱仿真的 $\Delta E$ 色差，指导参数校准。 |
| **`vkdt`（`filmsim` 模块）** | `github.com/hanatos/vkdt` | **实时 GPU 实现最佳参考**。将物理光谱胶片模拟编译为 Vulkan/GLSL 计算着色器，验证了该路线在 GPU 上可达实时交互帧率。 | 参考其**预计算曲线纹理 + 低 Pass GPU 管线组织方式**，迁移至 Darkbag 的 OpenGL ES 3.0 管线。 |
| **Darktable `negadoctor`** | `github.com/darktable-org/darktable` | 成熟的开源**负片扫描反转算法**，基于 Cineon 对数密度模型：片基去橙罩 $D_{\min}$、对数反演、Printer Lights（C/M/Y）、相纸 $D_{\max}$。 | 直接借鉴其数学公式骨架，构建 Darkbag Stage 3 虚拟扫描仪反转器（注意同样需洁净室自行实现）。 |
| **NegaFlow / FreeCCR / `open-pakon-invert`** | GitHub 同名项目 | 专注真实底片扫描的反转软件，处理自动白平衡、两步锚定与色彩平衡（`open-pakon-invert` 参考了 Kodak Ansel 管线）。 | 借鉴**整帧负片直方图自动测光与色平衡算法**，解决过曝/欠曝场景下扫描直出偏色问题。 |
| **Realistic Film Grain Rendering** | Newson et al., IPOL 2017 (`film_grain_rendering_gpu`) | 论文级物理颗粒模型：基于非齐次泊松圆盘的卤化银晶体渲染，完全分辨率无关。 | 借鉴其**画幅尺寸归一化与密度调制功率谱理论**，移动端用「Blue Noise + 双频带混合」在单次着色器采样内高效近似。 |
| **Depth Anything V2 Small** | `DepthAnything/Depth-Anything-V2` | 轻量级单目深度估计模型（ViT-S ~25M 参数，量化后 ~25–50 MB）。 | 仅作为远期 Phase 4 **散景实验模式**的候选深度模型，不进入当前主干依赖。 |

---

## 5. Android 移动端可行性深度论证

### 5.1 分模块性能、体积与 ROI 评估矩阵

| 模块 | 技术可行性 | 12MP 拍照 GPU 耗时 | 1080p 预览耗时 | APK / 依赖代价 | 画质提升 ROI | 结论 |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **① 虚拟负片 + 扫描仪双段引擎** | **极高** | **< 12–15 ms** | **< 1.5 ms** | **~0 KB**（纯 C++/GLSL + 几十 KB 曲线参数） | **极高** | **Phase 1 核心落地** |
| **② 扫描仪自动测光/色平衡统计** | **极高** | **< 5 ms**（1/8 缩略图） | 复用帧间平滑 | **0 KB** | **极高** | **Phase 1–2 必须配套** |
| **③ 密度域物理多尺度颗粒** | **极高** | **< 6–8 ms** | **< 1.0 ms** | **~48 KB**（1 张 128×128 Blue Noise 纹理） | **高** | **Phase 2 同步落地** |
| **④ 光学像差（CA/渐晕/边缘/Halation）** | **高** | **15–25 ms**（含 1/4 模糊） | **2–4 ms** | **0 KB**（复用现有 FBO） | **高** | **Phase 2 同步落地** |
| **⑤ 计算散景（Bokeh）** | **中（高风险）** | 深度推理 **150–600 ms** + 散景渲染 **40–100 ms** | **无法稳 30fps**，明显发热 | **+30–60 MB**（需引入 LiteRT/ONNX + 模型） | **低～中**（易穿帮） | **Phase 4 独立实验项** |

### 5.2 五大核心技术风险与工程对策

1. **风险一：手机传感器 CFA 光谱未知，全光谱逐像素积分是“伪精确”**
   - **分析**：Camera2 仅暴露标定好的 $3\times 3$ CCM/ForwardMatrix（已把光谱信息投影为 3 维色度），手机厂商并不公开 CMOS 滤光片光谱曲线；在手机端逐像素做 81 波段循环既耗尽带宽又没有真实前置光谱支撑。
   - **对策**：采用**“离线全光谱拟合 + 端侧物理紧凑参数化”**。在桌面端用真实胶片 datasheet 跑完整光谱仿真，提取出紧凑的「$3\times 3$ 乳剂入轨矩阵 + 256 点三通道 H-D 1D 纹理 + DIR 矩阵 + 橙罩向量 + 扫描仪参数」，运行时开销极低且保留 100% 暗房物理可调性。

2. **风险二：缺少扫描仪自动校准会导致大宽容度负片极难用**
   - **分析**：没有自动测光的固定参数扫描仪在面对 -1.5 EV 欠曝或 +2.0 EV 过曝时，成片会发灰或严重偏色。
   - **对策**：在 Stage 2 结束后生成低分辨率负片缩略图统计分位密度，自动求解扫描基准增益与 RGB 平衡；并把“自动 / 手动锁定”交给用户选择。

3. **风险三：实时取景器（8-bit ISP 流）与 RAW 成片（16-bit 线性）动态范围鸿沟**
   - **分析**：[LutGlShaderPipeline.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/processor/LutGlShaderPipeline.kt) 接收的是硬件 ISP 处理后的 8-bit `SurfaceTexture`，高光已经被厂商曲线压平，无法完全还原 16-bit RAW 的高光光晕能量与宽容度。
   - **对策**：遵循 `DEFAULT_COLOR_ENGINE_REMEDIATION_PLAN.md` 的 `TONEMAP_PRESET_CURVE_SRGB` + 能力探测方案尽量还原线性空间，取景器运行同一套核心数学的轻量版 GLSL（低分辨率 Glow/Halation + CA + 负片/扫描核心），做到**色相、影调与风格一致**，高光极限延展仍以 RAW 成片为权威。

4. **风险四：为什么在 Android 上暂不建议为了对标 C-41 而硬上计算散景**
   - **分析**：iOS 上的 C-41 可直接调用苹果原生的 LiDAR / 双摄 `AVDepthData` 与系统级深度人像管线，几乎零包体代价且边缘稳定；而 Android 绝大多数设备不向第三方 App 开放 Camera2 多摄深度流。自研端侧深度模型不仅让 APK 膨胀 30–60 MB、拉高拍照延迟，而且头发丝、眼镜框、树叶缝隙一旦抠图穿帮，会瞬间摧毁 Darkbag 主打的“真实光学摄影”口碑。
   - **对策**：发挥 Darkbag 独有的**物理多摄长焦无缝切换 + Sabre HDR+ 融合 + 真实光学像差与虚拟负片**优势，待未来架构需要时再以动态下发模型方式探索可选散景模式。

5. **风险五：开源协议污染风险**
   - **对策**：明确建立**洁净室（Clean-Room）隔离原则**，只参考论文与开源项目的公开数学物理原理，不直接引入 GPLv3/AGPL 代码或 CC BY-SA 4.0 数据集文件。

---

## 6. 质量门禁与自动化验证体系设计

所有后续阶段修改必须继续严格通过 `AGENTS.md` 定义的自动化门禁：
- 单元测试：`./gradlew testDebugUnitTest --rerun-tasks`（100% 通过）
- 原生编译：`./gradlew :app:buildCMakeRelease[arm64-v8a]`（0 警告、0 链接错误）

在此基础上，针对新管线在现有测试套件（[DigitalFilmParamsTest.kt](file:///home/maary/Build/Darkbag/app/src/test/java/top/maary/darkbag/pipeline/model/DigitalFilmParamsTest.kt)、[ColorEngineMathTest.kt](file:///home/maary/Build/Darkbag/app/src/test/java/top/maary/darkbag/processor/ColorEngineMathTest.kt)、[ColorRecipeSyncAndIsolationTest.kt](file:///home/maary/Build/Darkbag/app/src/test/java/top/maary/darkbag/ui/ColorRecipeSyncAndIsolationTest.kt)）中增设以下自动化校验：
1. **18% 中灰往返锚定校验**：中性 18% 灰输入经过「负片显影 → 默认扫描仪反转」后，输出应保持中性灰（$\Delta C < 10^{-3}$）且处于合理中灰亮度区间。
2. **H-D 曲线单调性与极端 HDR 数值稳定性**：验证输入范围 $[10^{-6}, 64.0]$ 下无 `NaN`/`Inf`，且密度随曝光严格单调递增。
3. **C-41 橙色色罩物理合理性校验**：在 $D_{\min}$ 未曝光处，虚拟负片透射率严格满足 $T_R > T_G > T_B$（真实橙红底色）。
4. **三端数学同源一致性校验**：校验 C++ `DigitalFilmEngine`、GPU `GpuColorPipeShader.h` 与取景器 `LutGlShaderPipeline.kt` 的核心常数与参考输入向量输出误差在容限内。
5. **模型序列化向后兼容测试**：确保旧版 `EditConfig` / `DigitalFilmParams` JSON 与 `Parcelable` 往返解析 100% 不丢失、不改变历史模式行为。

---

## 7. 分阶段实施路线图（Phased Roadmap）

### Phase 1：双段式物理引擎核心（「虚拟负片 → 虚拟扫描仪」）
- **目标**：搭建独立版本化的 `FilmStockProfile` + `ScannerPrintProfile` 领域模型与原生内核，保留 Mode 4/5 历史兼容。
- **交付内容**：
  - 3–5 卷标定好的代表性胶卷配方（如：日光人像负片、暖调消费负片、灯光电影负片 800T、全色黑白银盐）× 3 套扫描/印放风格（Frontier 风格、Noritsu 风格、RA-4 相纸）；
  - Darkroom 编辑器支持**正片 / 橙罩负片 / 左右拉帘对比**与**无损重扫**。

### Phase 2：光学像差、物理颗粒与三端一致性补齐
- **目标**：补齐推文中的「粒状感」与「像差（CA / 渐晕 / 边缘柔化 / 物理 Halation）」，并消除 GPU/CPU/取景器三端漂移。
- **交付内容**：
  - `GpuColorPipeEngine` 线性前置 `LensOpticsPass`（CA、边缘柔化、渐晕、双尺度 Glow/Halation）并同步到取景器与 CPU 路径；
  - 负片密度域、画幅尺度归一化的 Blue Noise 双频带物理颗粒；
  - 1/8 缩略图统计驱动的虚拟扫描仪自动曝光/白平衡。

### Phase 3：暗房进阶控制与多模式协同
- **目标**：释放虚拟负片的可玩性与专业暗房体验。
- **交付内容**：
  - 暗房手动 Printer Lights（C/M/Y/Density）微调、迫冲（Push/Pull ±2 EV）模拟、自定义配方保存；
  - 半格模式同卷统一胶卷 + 独立单格扫描曝光、多摄模式统一胶片与扫描链路。

### Phase 4（远期可选实验）：计算散景实验模式
- **目标**：在主包体与快门延迟零受影响的前提下，验证端侧单目深度 + 线性 HDR 散景的实用性。
- **准入标准**：端侧深度模型通过动态按需下载提供，12MP 全流程增量耗时与复杂边缘抠图质量达到预设门禁后方可转正。
