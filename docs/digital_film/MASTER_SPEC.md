# Darkbag Digital Film 系统架构总纲与基准核对规范（Master Spec）

> [!IMPORTANT]
> 本文档为 `feat/digital-film-engine` 分支（方案 A：直接内核升级）的**唯一防偏移总纲（Single Source of Truth）**与**基准核对工具**。所有后续分阶段小文档与代码实现均以本文档冻结的愿景、矩阵、领域契约、数学不变量与 UI 规范为最高准绳；未经过本文档显式修订，任何阶段不得擅自变更核心方向或缩水验收标准。

---

## 1. 文档体系与防偏移使用规范（Document Governance & Anti-Drift Protocol）

### 1.1 两级文档结构
为了避免长对话与多轮次迭代导致目标偏移，项目文档严格分为**总纲（Master Spec）**、**分阶段小文档（Stage Sub-Docs）**与**研究归档**三类：

| 层级 | 文档路径 | 职责边界 | 状态 |
| :--- | :--- | :--- | :--- |
| **总纲（基准大文档）** | [MASTER_SPEC.md](file:///home/maary/Build/Darkbag/docs/digital_film/MASTER_SPEC.md) | 冻结北极星愿景、坚决不做清单、产品矩阵、三层正交领域模型、物理数学公式、UI 嵌入规范与全局验收门禁 | **已建立（基准）** |
| **Stage 1 小文档** | [STAGE_1_ENGINE_CORE.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_1_ENGINE_CORE.md) | 三层领域模型实现、C++ / GPU 双段式物理内核（`LensOptics` → `DigitalNegative` → `DarkroomPrint`）、2 层 Log/LUT 融合与核心单测 | **已完成** |
| **Stage 2 小文档** | [STAGE_2_OPTICS_GRAIN_PARITY.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_2_OPTICS_GRAIN_PARITY.md) | 线性域像差 Pass（CA / 渐晕 / 边缘柔化 / 双尺度 Halation）、Blue Noise 物理颗粒、场景键控自动测光、LUT 光学解耦与 GPU 暗房预览 | **已完成** |
| **Stage 3 小文档** | [STAGE_3_DARKROOM_UI_WORKBENCH.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_3_DARKROOM_UI_WORKBENCH.md) | 相机 `ColorRecipeBottomSheet` 矩阵升级、暗房 `Positive \| Split \| Negative` 胶囊与 `NegativeCurtainOverlayView` 实时拉帘对比、暗房独立工作台与导出支持 | **已完成** |
| **Stage 4 小文档** | [STAGE_4_PRESETS_MODES_VERIFY.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_4_PRESETS_MODES_VERIFY.md) | `ScenePreset` 绑定、半格同卷与双联负片条、多摄 EXIF 补漏、图库批量调色修复、CinemaDNG 单帧/动态照片协同与全量验收 | **已完成** |
| **前置研究归档** | [DIGITAL_FILM_VIRTUAL_NEGATIVE_REPORT.md](file:///home/maary/Build/Darkbag/docs/DIGITAL_FILM_VIRTUAL_NEGATIVE_REPORT.md) | 可行性论证、开源生态调研（Spektrafilm / vkdt / negadoctor / IPOL）与许可证洁净室红线 | 已归档 |

### 1.2 会话开始与结束核对规则（Session Audit Rule）
1. **开工前核对**：任何阶段开始编码或编写子文档前，必须先通读本 `MASTER_SPEC.md` 第 2–6 节与对应 `STAGE_N_*.md`，确认无目标偏移。
2. **收工前核对**：任何阶段宣告完成前，必须逐条核对第 8 节（Gate A–E）与对应小文档的 Exit Criteria，并在第 7 节《全流程阶段追踪总表》更新状态后，方可执行阶段原子提交与推送。

---

## 2. 北极星愿景与「坚决不做」清单（North Star Vision & Non-Goals）

### 2.1 北极星愿景（North Star Vision）
借鉴真实模拟摄影的**双阶段物理工艺**（`镜头光学前置 → 数字负片显影 → 暗房印放/扫描`），但**不去模仿或贴牌具体的商业胶卷与扫描仪**，而是构建一套**服务于现代高动态范围屏幕、拥有 Darkbag 独立审美品格的原创新一代「数字胶片（Digital Film）」系统**：
- **底片阶段**赋予画面真实的减色法色彩密度、三通道独立肩趾宽容度、层间化学分离感、物理尺度颗粒与光学像差；
- **印放阶段**实现“一次显影、自由重印”的暗房工艺体验，并支持暗房正片 / 橙色色罩数字负片拉帘对比。

### 2.2 分支策略（已冻结 — 方案 A）
直接在尚未合入主干且未对外发版的 `feat/digital-film-engine`（PR `#362`）上就地升级内核：
- **完整复用既有底座提交**（`d2433b53`、`c7f7e2fc`、`fa0eb76f`）：`GpuColorPipeEngine` 3-Pass `GL_RGBA16F` FBO 框架、2 层 Log/LUT 正交逻辑、老引擎 UI 退场、`ColorRecipeBottomSheet` 双标签 Bento 骨架、`DarkroomEditor` 隔离模式与 EXIF JSON 持久化；
- **消除历史包袱**：跳过原计划为 14 维启发式正片滑块制作编辑器，直接一步到位升级至三层正交物理模型，避免未来永久维护两套并存 Digital Film 引擎。

### 2.3 「坚决不做」清单（Anti-Drift Guardrails）
- **不做商标仿制**：UI 文案、预设名称与公开 API 中**严禁出现**商业胶片/扫描仪品牌或型号（如 Kodak / Portra / Gold / Cinestill / Fuji / Noritsu / Frontier）。
- **不做旧启发式编辑器**：严禁围绕旧 14 维单阶段滑块开发自定义配方编辑器或持久化仓库。
- **Stage 1–4 不引入计算散景（Bokeh）与端侧 ML 深度模型**：散景列为远期可选 Stage 5+ 独立实验项，不污染当前包体体积（零 AI 运行时依赖）与拍照快门延迟。
- **不触碰 `app/src/main/cpp/hdr-plus`**：严格遵守跨仓库架构边界（`AGENTS.md` Section 2）。
- **不向 `MediaStore` 自动写入多余的 8-bit 负片 JPG**：严格遵守 `CaptureSink` 契约（Invariant 1），负片与拉帘对比均在暗房基于 16-bit DNG 实时渲染。
- **严禁拷贝 GPLv3 / AGPL 源码或 CC BY-SA 4.0 数据集**：所有物理方程与胶卷/印放参数均采用洁净室（Clean-Room）独立推导与桌面 DNG 实验室标定。
- **严禁双语混排文案**：严格遵守 Invariant 5 纯正单语言 `@string/...` 规范。

---

## 3. 产品矩阵冻结决策（6 款原创数字底片 × 3 种暗房印放风格）

### 3.1 关键产品决策：`Amber`（琥珀）归属分析
- **冻结结论**：**`Amber`（琥珀）作为第 6 款原创数字底片（Film Stock）加入目录，而非作为印放风格（Print Style）。**
- **三点核心依据**：
  1. **物理正交性**：乳剂（Emulsion）掌管光谱灵敏度、三通道非对称 H-D 交错曲线、DIR 色彩分离与基础颗粒；印放风格（Print Style）掌管输出反差、黑位与高光滚落性格（`Balanced` / `Crisp` / `Deep Print`），且必须能无冲突地组合到**每一款**底片上（包括 `Silver Mono` 与 `Nocturne`）。若把 `Warm/Amber` 做成印放风格，既会污染黑白底片的中性银盐，又会与 `Nocturne` 的冷调夜色性格冲突。
  2. **组合自由度**：将 `Amber` 放入底片目录后，用户可以自由组合「`Amber + Balanced`（温润日常）」、「`Amber + Crisp`（明快晴日暖调）」或「`Amber + Deep Print`（浓郁金色反差）」。
  3. **Bento 矩阵几何对称性**：6 款内置数字底片在相机/暗房面板中恰好构成 **2×3（或 3×2）完全对称的瓷白网格**，无孤立空位。

### 3.2 六款原创数字底片（`DigitalEmulsionCatalog`）

| ID | 英文名 (`values`) | 中文名 (`values-zh-rCN`) | 默认搭配印放 | 核心物理与审美品格 |
| :--- | :--- | :--- | :--- | :--- |
| `default` | `Default` | `标准` | `balanced` | 日光均衡宽容度基线，中性护肤色（18% 灰近零偏色），柔和肩部与克制细颗粒 |
| `neutral` | `Neutral` | `中性` | `balanced` | 档案级低干预宽动态数字底片，专为高自由度暗房重印与二次校色设计 |
| `air` | `Air` | `空气` | `crisp` | 较高基调曝光评定（天然带轻微过曝空气感）、柔和高光肩部与通透发光感 |
| `amber` | `Amber` | `琥珀` | `crisp` | 暖阳金调中亮部平衡、略明快的中间调反差与经典中等颗粒质感 |
| `nocturne` | `Nocturne` | `夜曲` | `balanced` | 偏冷青暗部倾向、强红橙片基反射光晕（Halation）与深邃夜空黑位保护 |
| `silver_mono` | `Silver Mono` | `银盐黑白` | `deep_print` | 全色银盐光谱黑白响应、中性透灰片基、高微反差与立体银盐颗粒 |

### 3.3 三种原创暗房印放风格（`DigitalPrintStyle`）

| ID | 英文名 (`values`) | 中文名 (`values-zh-rCN`) | 核心印放特征 |
| :--- | :--- | :--- | :--- |
| `balanced` | `Balanced` | `均衡` | 高宽容度中性扫描反演，18% 中灰 $\Delta C < 0.005$，忠实保留底片原本色偏性格 |
| `crisp` | `Crisp` | `清亮` | 更利落的微反差、通透肤色高光与微清冷暗部通透感 |
| `deep_print` | `Deep Print` | `暗房相纸` | 光学放大机相纸级厚重 S 曲线反差、扎实黑位与浓郁减色法色彩密度 |

- **开箱默认组合（已冻结）**：`default`（标准底片）+ `balanced`（均衡印放）+ 底片默认光学参数。
- **暗房检视视图模式（`DigitalFilmViewMode`，仅暗房内使用）**：
  - `POSITIVE`：正片成片（默认，也是相机拍摄与常规导出的唯一默认模式）
  - `SPLIT_CURTAIN`：正片 | 数字负片实时拉帘对比
  - `NEGATIVE`：数字负片视图（彩色底片保留经典暖橙色罩以提供高辨识度物理直觉，黑白底片呈现中性透灰片基）

---

## 4. 核心架构与三层正交领域模型（Domain Contract & Invariant Compliance）

### 4.1 端到端数据流（含 2 层 Log/LUT 正交分流）

```mermaid
flowchart TD
    Raw["Scene-Referred Linear RAW (LSC + WB + CCM)"] --> Gamut["转换至 Linear Rec.2020 工作空间"]
    Gamut --> Check{"targetLog 与 LUT 分流"}

    Check -->|"targetLog > 0 且无 LUT (Flat Log)"| FlatLog["直接 Log 编码输出 (旁路光学与负片)"]
    Check -->|"targetLog == 0 且有 LUT (Creative LUT)"| LutBase["中性胶片高光滚落基座 -> 3D LUT"]
    Check -->|"targetLog > 0 且有 LUT"| LogLut["Log 编码 -> 3D LUT"]
    Check -->|"targetLog == 0 且无 LUT (Digital Film)"| Optics["Stage 1: 镜头光学前置 (CA / 边缘柔化 / 渐晕 / Glow & Halation)"]

    LutBase --> OptFinish{"Mode 4 (光学开) / Mode 5 (关)"}
    LogLut --> OptFinish
    OptFinish -->|"Mode 4"| GrainTail["叠加密度域物理颗粒 -> TPDF 抖动"]
    OptFinish -->|"Mode 5"| TpdfOnly["直接 TPDF 抖动输出"]

    Optics --> Neg["Stage 2: 数字负片显影 (光谱矩阵 -> H-D -> DIR -> 物理颗粒 -> 色罩)"]
    Neg -->|"暗房模式: NEGATIVE"| NegView["透射率 10^(-D_neg) -> sRGB 负片视图"]
    Neg -->|"默认模式: POSITIVE / SPLIT"| Print["Stage 3: 暗房印放反演 (去罩 -> 场景键控自动测光 -> Printer Lights -> 印放曲线)"]
    Print --> GrainTail2["TPDF 空间抖动 -> sRGB 成片"]
```

### 4.2 三层正交领域模型（遵循 Invariant 2）
取代旧的 14 维扁平 `DigitalFilmParams`，在 `top.maary.darkbag.pipeline.model` 下建立版本化、不可变的三层领域模型（`schemaVersion = 2`），挂载于 `RenderRecipe` 与 `EditConfig`：

1. **`DigitalFilmRecipe`（顶层配方容器，`@Parcelize`）**：
   - `schemaVersion: Int = 2`
   - `emulsionId: String = "default"`
   - `emulsionOverrides: EmulsionOverrides`：
     - `exposureRatingEv: Float = 0.0f`（底片曝光评定偏移，范围 `-1.0 .. +2.0 EV`；见 5.2 节）
     - `developmentPush: Float = 0.0f`（化学显影迫冲/减冲，范围 `-1.0 .. +2.0` 档；见 5.2 节）
     - `grainScale: Float = 1.0f`（相对颗粒缩放系数，`0.0 .. 2.0`）
   - `printStyleId: String = "balanced"`
   - `printAdjustments: PrintAdjustments`：
     - `autoMetering: Boolean = true`（整帧缩略图场景键控自动平衡）
     - `densityOffset: Float = 0.0f`（印放总密度偏移，`-0.35 .. +0.35`）
     - `printerLightR: Float = 0.0f` / `printerLightG: Float = 0.0f` / `printerLightB: Float = 0.0f`（暗房校色头，`-0.20 .. +0.20`）
     - `contrastOffset: Float = 0.0f`（印放反差微调，`-0.30 .. +0.30`）
   - `optics: LensOpticsParams`：
     - `caStrength: Float`（横向色差，`0.0 .. 1.0` 归一化UI强度）
     - `edgeSoftness: Float`（边缘像场柔化，`0.0 .. 1.0`）
     - `vignette: Float`（物理自然渐晕，`0.0 .. 1.0`）
     - `glow: Float`（线性高光漫射，`0.0 .. 1.0`）
     - `halation: Float`（片基红橙光晕，`0.0 .. 1.0`）
   - **瞬态视图状态（不持久化进相机默认配方）**：`DarkroomViewMode`（`POSITIVE` / `SPLIT_CURTAIN` / `NEGATIVE`）仅作为 `DarkroomEditorUiState` 与 `DarkroomRenderSpec` 的运行时参数，确保相机拍摄和默认导出永远是正片。

2. **JNI 紧凑传输协议（零原始参数爆炸）**：
   - 跨 JNI（`ColorProcessor` → `native-lib.cpp` / `HdrPlusJNI.cpp`）不展开 30+ 原始浮点参数，而是通过**紧凑打包数组 + ID 索引**（或固定 `DigitalFilmNativeSpec` 打包数组）在原生层查询静态标定好的 `FilmStockNativeProfile` 与 `PrintStyleNativeProfile`。
   - 保留 `ColorEngineMode` 4（LUT 光学质感开）与 5（LUT 光学质感关）契约，同时直接将 `applyDigitalFilmCore` 升级为本双段式内核（方案 A 无旧用户兼容包袱；单元测试同步更新锁定新基准）。

### 4.3 3D LUT 与数字底片兼容性契约（Stage 2 冻结）
- **Layer 1 色彩核心严格互斥**：`Log / 3D LUT`（外部 .cube 调色科学）与 `Digital Negative → Darkroom Print`（内部物理乳剂色彩科学）在物理上**不兼容且不可串联**，继续保持层内互斥。
- **Layer 2 光学质感完全解耦**：当 `hasLut == true` 且开启 `Mode 4 (Optical Finish ON)` 时，系统**严禁继承**用户上一次在 Digital Film 页选中的底片参数（防止 `Nocturne` 重红光晕或 `Silver Mono` 黑白颗粒串味到彩色 3D LUT），而是使用独立的中性 LUT 专属光学配置（`ca=0.10, soft=0.08, vig=0.12, glow=0.14, halation=0.06, grain=0.18, mono=false`）。
- **Rec.709 Creative LUT 纯净前置基座**：`applyDigitalFilmNeutralLutBase` 去除旧启发式残留的 DIR 与纯度压暗，仅保留零色偏的 18% 灰锚定 AgX 高光滚落保护。
- **颗粒注入分工**：Digital Film 直出时颗粒注入 **Stage 2 负片密度域**（正片与负片视图同步携带颗粒）；`3D LUT + Mode 4` 时颗粒注入 **LUT 之后**。

---

## 5. 物理与数学规范冻结（Frozen Mathematical Specification）

以下数学规范经桌面原型（`virtual_negative_lab.py`）在 8 张真机 DNG 上验证定案，C++ / GPU / 预览三端必须逐字同源实现：

### 5.1 Stage 1：线性光域光学前置（Linear Rec.2020）
1. **横向色差（CA）**：以光心 `(0.5, 0.5)` 按归一化半径平方 $r^2$ 对 R 通道向外、B 通道向内做径向 UV 偏移采样。
2. **边缘柔化与 $\cos^4$ 自然渐晕**：按 `smoothstep(0.45, 1.35, r)` 混合轻微低通；按 $(1 - k_{\text{vig}} r^2)^2$ 施加物理渐晕（补偿手机系统 LSC 对边缘暗角的过度拉平）。
3. **双尺度 Glow + Halation**：在 1/4 分辨率 `GL_RGBA16F` FBO Ping-Pong 上提取超阈值线性高光，经紧致 + 宽广两级高斯散射后回混：Glow 偏中性微暖，Halation 强偏红橙 `(1.0, 0.20, 0.02)`。

### 5.2 Stage 2：数字负片曝光与显影（关键区分：`Exposure Rating` vs `Chemical Push`）
为精准回应原型第 6 格（`+1.5 EV`）展现的出色质感并避免物理概念混淆，规范中**严格分离**两个独立控制维度：

1. **底片曝光评定偏移（`exposureRatingEv`，即原型中第 6 格执行的机制）**：
   $$e_c = \log_{10}\!\left(\frac{\max((M_{\text{sens}}\mathbf{L})_c,\; 10^{-6})}{0.18}\right) + \Delta\text{EV}_{\text{rating}} \cdot \log_{10}(2) + \text{ev\_shift}_c$$
   - **物理原理与视觉效果**：把场景整体向负片 H-D 曲线上方推 `+1.0 ~ +1.5 EV`，能把原本落在低反差、易噪的趾部暗部细节抬升进线性区（暗部更干净、颗粒更细腻），同时让高光自然滑入平缓的肩部（呈现通透、柔润、粉嫩的胶片高光，即胶片摄影经典的“宁过勿欠”宽容度美学）。
   - 该机制既用于塑造 `Air` 底片的固有基调，也作为暗房「曝光评定（Exposure Rating）」滑块开放给用户。
2. **化学显影迫冲/减冲（`developmentPush`）**：
   $$\gamma_{\text{eff}, c} = \gamma_c \cdot (1 + 0.12 \cdot p_{\text{push}}), \quad g_{\text{eff}} = g_{\text{base}} \cdot (1 + 0.25 \cdot \max(p_{\text{push}}, 0))$$
   - **物理原理与视觉效果**：模拟暗房延长/缩短显影液时间，在保持暗部趾部锚点的同时提高负片斜率 $\gamma$ 与银盐颗粒存在感，适合 `Nocturne` 暗光提反差与 `Silver Mono` 硬朗影调。
3. **三通道独立广义 Logistic H-D 曲线 + 密度域 DIR + 物理颗粒 + C-41 色罩**：
   - 解析斜率锁定广义 Logistic 曲线保证 $[10^{-6}, 64.0]$ 严格单调与 $C^\infty$ 连续；
   - 密度域 $3\times 3$ 行和为 1 的 DIR 矩阵塑造邻近色分离；
   - 128×128 可平铺 Blue Noise + 团簇低频混合，按 35mm 画幅宽度归一化（分辨率无关）并受局部密度与暗部增益调制，直接注入净染料密度 $\Delta D$；
   - 消耗耦合色罩 $D_{\text{neg}} = D_{\min} + \Delta D + D_{\text{mask}}(1 - c_{\text{mask}} u)$（`silver_mono` 无橙罩，$D_{\text{mask}}$ 为中性低透灰）。

### 5.3 Stage 3：暗房印放反演与数字负片视图
1. **染料副吸收与解析基准扣除**：
   经染料吸收矩阵 $A_{\text{dye}}$ 得到扫描透射密度 $D_{\text{seen}}$，减去解析 $D_{\text{seen, base}}$（去橙罩）并与 `ev_shift=0` 的 18% 中灰基准 $D_{\text{mid, ref}}$ 对齐得到 $D_{\text{rel}}$（保留每款底片自身的冷暖色温性格）。
2. **场景键控自动测光（Scene-Key-Aware Auto Metering）**：
   统计 1/8 或 64×64 缩略图相对密度中位数 `med_d`；**当 `med_d < -0.22`（低照度夜景）时强制抑制正向自动提亮（上限 `+0.04`）**，防止夜空发灰；普通场景柔顺夹紧于 `[-0.10, +0.08]`，色平衡偏移夹紧于 `[-0.05, +0.05]`。
3. **Printer Lights 校色与宽色域印放肩部**：
   线性印放暴露 $E_{\text{print}} = 0.18 \cdot 10^{\gamma_{\text{print}} D_{\text{rel}}}$ → 印放色彩科学矩阵 $M_{\text{print}}$ → `Rec.2020 -> Rec.709` → AgX 风格高光肩部压缩 → sRGB + TPDF 抖动。
4. **数字负片视图（`NEGATIVE` 模式）**：
   以透射率 $T = 10^{-(D_{\text{seen}} - D_{\text{anchor}})}$ 直接呈现已显影负片，其中未曝光 C-41 片基锚定至温润琥珀橙（~sRGB `(0.74, 0.34, 0.15)`），黑白底片锚定至透亮中性灰（~`0.74`）。

### 5.4 GPU-First 渲染与所见即所得取景器策略（Stage 2 冻结）
- **GPU-First 主路径 + CPU 降级兜底**：不仅全分辨率拍照/导出，**暗房实时预览（`outputBitmap != null`）也优先由 `GpuColorPipeEngine` 离屏执行**，确保暗房预览与最终导出 100% 所见即所得；`ColorPipe.cpp` 明确收敛为无 GPU 上下文或 TIFF 等特殊场景下的 Fallback 路径（作为未来逐步下线 CPU 渲染的演进方向）。
- **取景器优先所见即所得（WYSIWYG Viewfinder）**：实时取景器（`LutGlShaderPipeline.kt` OES 与 RAW Bayer）不迁就未维护的实验性 60fps 模式，完整同步 Stage 1 线性光学前置（CA / 渐晕 / 边缘柔化 / 1/4-res FBO Glow & Halation）、Stage 2+3 核心以及 Blue Noise 物理颗粒；仅 64×64 自动测光保留在成片/暗房导出路径（取景器由硬件 AE 控光且严禁每帧阻塞回读）。

---

## 6. UI 嵌入与交互规范（Bento Matrix & M3 Expressive — Invariant 5）

所有 UI 改动严格遵守 `AGENTS.md` Invariant 5：**M3 Expressive 语义容器填充（`strokeWidth = 0`）+ 瓷白内块（`?attr/colorSurface`）+ 同心圆角（26dp/18dp 容器，14dp→10dp 激活态 Squircle）+ 8dp 间距 + 纯正单语言 `@string/...`**。

### 6.1 相机端（保持轻量快拍）
- **取景器 Bento Deck（`CameraBentoDeckView` / `BentoDeckPreviewBinder`）**：**不展示**负片或拉帘等干扰构图的元素；沿用现有配方卡片显示当前选中的数字底片名称与激活态 Squircle 描边。
- **相机配方面板（[ColorRecipeBottomSheet.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/ui/ColorRecipeBottomSheet.kt)）**：
  - `Digital Film` 标签页：上方为 **2×3 瓷白网格**展示 6 款原创数字底片；下方紧接紧凑的 **3 列印放风格条（`Balanced` | `Crisp` | `Deep Print`）**（选定某款底片时自动高亮其默认印放，也支持拍照前随手切换）；底部保留 `Customize` 入口按钮。
  - `Log & LUT` 标签页：保持现有 `switch_lut_optical_finish`（Layer 2 光学质感开关）及 Flat Log 自动禁用提示。

### 6.2 暗房编辑器端（释放完整“数字暗房”能力）
嵌入在 [DarkroomEditorController.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/editor/DarkroomEditorController.kt) 与 [DarkroomEditorPanelDelegate.kt](file:///home/maary/Build/Darkbag/app/src/main/java/top/maary/darkbag/viewer/editor/DarkroomEditorPanelDelegate.kt) 中，**严格以 `persistToPrefs = false` 运行，与相机全局预设和 Playground 完全隔离**：

1. **视口内「正片 / 拉帘 / 负片」三态悬浮胶囊**：
   - 仅当当前照片**拥有 DNG 原片且处于 Digital Film 模式**时，在照片视口下缘（`editAdjustmentPanel` 上方安全距离）显示一个紧凑 M3 瓷白三态分段胶囊：`Positive`（正片）| `Split`（对比）| `Negative`（负片）。
   - 切换到 Log/LUT 模式或纯 JPG 照片时自动隐藏。
2. **实时正负片拉帘对比层（`NegativeCurtainOverlayView`）**：
   - 选中 `Split` 时，在看图画布上方叠加极简 1.5dp 垂直分割线与 M3 圆形拖拽手柄；左侧实时显示**当前暗房印放正片**，右侧显示**同一份已显影的数字负片**。
   - 拖拽分割线 60fps 实时裁剪合成，无需重解 RAW；双击分割线复位 50%；当用户在下方调整「印放风格 / 校色头 / 曝光评定 / 迫冲」时，左侧正片即时响应刷新，右侧负片同步体现底片密度变化。
3. **暗房三组正交调节面板（接入 `editAdjustmentPanel` 或独立数字暗房面板）**：
   - **底片与显影**：6 款底片切换、`曝光评定 (-1.0..+2.0 EV)`、`显影迫冲 (-1.0..+2.0)`、`颗粒尺度`。
   - **印放与校色头**：`Balanced / Crisp / Deep Print`、自动测光开关、`印放密度`、`校色头 C-R / M-G / Y-B`。
   - **镜头光学**：`横向色差 CA`、`自然渐晕`、`边缘柔化`、`高光 Glow`、`片基 Halation`。
4. **导出集成（`ViewerExportCoordinator`）**：
   - 常规保存永远导出正片（`POSITIVE`）；
   - 仅当用户在导出中心显式选择时，可额外导出「正负片分屏对比图」或「数字负片图」，绝不自动污染 `MediaStore`。

### 6.3 国际化术语基准表（严禁双语混排）

| 语义键 | `values/strings.xml` (EN) | `values-zh-rCN/strings.xml` (ZH) |
| :--- | :--- | :--- |
| 底片组标题 | `DIGITAL EMULSION` | `数字底片` |
| 6 款底片 | `Default` / `Neutral` / `Air` / `Amber` / `Nocturne` / `Silver Mono` | `标准` / `中性` / `空气` / `琥珀` / `夜曲` / `银盐黑白` |
| 印放组标题 | `DARKROOM PRINT` | `暗房印放` |
| 3 种印放 | `Balanced` / `Crisp` / `Deep Print` | `均衡` / `清亮` / `暗房相纸` |
| 视图胶囊 | `Positive` / `Split` / `Negative` | `正片` / `对比` / `负片` |
| 显影滑块 | `Exposure Rating` / `Development Push` / `Grain` | `曝光评定` / `显影迫冲` / `颗粒` |
| 校色头 | `Auto Metering` / `Print Density` / `Color Head` | `自动测光` / `印放密度` / `校色头` |
| 光学滑块 | `Chromatic Aberration` / `Vignette` / `Edge Softness` / `Glow` / `Halation` | `横向色差` / `自然暗角` / `边缘柔化` / `高光辉光` / `片基光晕` |

---

## 7. 全流程阶段追踪总表（Master Stage Ledger）

| 阶段 | 范围与目标 | 对应子文档 | 关键触达文件（预估） | 状态 |
| :--- | :--- | :--- | :--- | :---: |
| **Stage 0** | 桌面原型仿真实验室（8 张真机 DNG 验证正负片、3 种印放、CA/Halation/颗粒与定量自检） | [virtual_negative_prototype_lab.md](file:///home/maary/.gemini/antigravity/brain/8ee141ac-8b9b-4533-94ef-89e7555d3fc7/virtual_negative_prototype_lab.md) | 仅桌面原型脚本与对比图（零源码改动） | **已完成** |
| **Stage 1** | 三层领域模型（`DigitalFilmRecipe`）重构 + C++/GPU 双段式物理核心（`DigitalNegative` + `DarkroomPrint`）+ 2 层 Log/LUT 对齐 + 核心数学单测 | [STAGE_1_ENGINE_CORE.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_1_ENGINE_CORE.md) | `pipeline/model/*`、`DigitalFilmEngine.*`、`ColorPipe.cpp`、`GpuColorPipe*`、`RenderRecipe.kt`、`ImageGroup.kt`、`ExifMetadataApplier.kt` | **已完成** |
| **Stage 2** | 线性光学 Pass（CA / 渐晕 / 边缘柔化 / 双尺度 Halation）、Blue Noise 物理颗粒、场景键控自动测光、LUT 光学解耦与 GPU 暗房预览 | [STAGE_2_OPTICS_GRAIN_PARITY.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_2_OPTICS_GRAIN_PARITY.md) | `GpuColorPipeEngine.*`、`GpuColorPipeShader.h`、`native-lib.cpp`、`DigitalFilmEngine.*`、`ColorPipe.cpp`、`LutGlShaderPipeline.kt` | **已完成** |
| **Stage 3** | 相机 `ColorRecipeBottomSheet`（2×3 底片 + 3 列印放）、暗房 `Positive\|Split\|Negative` 胶囊 + `NegativeCurtainOverlayView`、暗房工作台面板、自定义配方仓库与分屏导出 | [STAGE_3_DARKROOM_UI_WORKBENCH.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_3_DARKROOM_UI_WORKBENCH.md) | `ColorRecipeBottomSheet.kt`、`DarkroomEditorController.kt`、`DarkroomEditorPanelDelegate.kt`、`DarkroomRenderEngine.kt`、`ViewerExportCoordinator.kt`、`strings.xml` | **已完成** |
| **Stage 4** | `ScenePreset` 绑定、半格同卷协同与双联负片条、多摄 EXIF 修补、图库批量调色修复、CinemaDNG 单帧/动态照片协同与真机验收 | [STAGE_4_PRESETS_MODES_VERIFY.md](file:///home/maary/Build/Darkbag/docs/digital_film/STAGE_4_PRESETS_MODES_VERIFY.md) | `ScenePreset*`、`CameraMultiCaptureDispatcher.kt`、`GalleryBatchActionHelper.kt`、`HalfFrame*`、`CinemaDngFrameExporter.kt`、全量单测与真机验证 | **已完成** |
| **Stage 5+** | （远期可选实验）端侧单目深度估计 + 线性 HDR 计算散景（Bokeh），动态模型下发，不阻塞主线 | — | 独立实验模块 | **已延后** |

---

## 8. 全局基准核对清单（Master Verification & Audit Checklist）

每一阶段交付前，实施方与 `design_and_code_reviewer` 必须逐项核对以下 5 道门禁：

### Gate A — 架构红线核对（`AGENTS.md` Invariants 1–5 + 跨仓库边界）
- [ ] **Invariant 1**：计算管线无 `MediaStore` / `ContentResolver` 直接写入；不自动导出多余负片 JPG；DNG 导出走 `write_dng`。
- [ ] **Invariant 2**：跨层与 JNI 均传递正交领域对象/紧凑打包结构，无 10+ 原始参数列表。
- [ ] **Invariant 3**：`CameraFragment` 无新增模式分支逻辑。
- [ ] **Invariant 4**：无主线程 Camera2 IPC 或阻塞式纹理回读；`DarkroomEditor` 状态通过 MVI `StateFlow` 驱动。
- [ ] **Invariant 5**：所有 UI 遵循 M3 Expressive 容器角色、瓷白内块、同心圆角、纯正单语言 `@string/...`、最多 2 行遥测；无商标词汇。
- [ ] **跨仓库边界**：`app/src/main/cpp/hdr-plus` 零修改。

### Gate B — 物理与定量数学门禁
- [ ] 4–6 款数字底片 H-D 曲线在 $[10^{-6}, 64.0]$ 区间严格单调递增，无 `NaN`/`Inf`。
- [ ] 彩色底片未曝光处色罩透射率严格满足 $T_R > T_G > T_B$；`silver_mono` 保持中性透灰且所有印放模式满足 $\Delta C = 0.0000$。
- [ ] `default + balanced` 在 18% 中灰往返锚定误差 $\Delta C < 0.005$。
- [ ] 低照度夜景自动测光不出现夜空发灰抬黑（`med_d < -0.22` 保护生效）。
- [ ] `exposureRatingEv` 与 `developmentPush` 物理行为符合定义；CPU / GPU / 取景器共享常数完全同源。

### Gate C — 工程与构建门禁
- [ ] `./gradlew testDebugUnitTest --rerun-tasks` — **100% PASS**。
- [ ] `./gradlew :app:buildCMakeRelease[arm64-v8a]` — **0 警告、0 链接错误**。
- [ ] 新增/更新 `DigitalFilmRecipe` JSON & `Parcelable` 往返测试、数学同源测试、暗房隔离测试（`persistToPrefs = false` 不污染相机与 Playground）。
- [ ] GPU `GL_RGBA16F` FBO 与纹理缓存具备完整 `release()` 生命周期，无显存泄漏。

### Gate D — 性能与真机预算门禁
- [ ] 12MP 全分辨率 GPU 端到端增量耗时 **< 35 ms**。
- [ ] 1080p 实时取景器（OES & RAW Bayer）稳定 **60fps**。

### Gate E — 审查签核与原子提交门禁
- [ ] 独立 `design_and_code_reviewer` 子代理双视角审查获得明确 **`APPROVED`**。
- [ ] 本阶段形成干净语义化 Git Commit 并及时推送远端分支，同时更新本文档第 7 节追踪表。
