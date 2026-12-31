---
title: 像素蛋糕 App — 开发计划（唯一有效文档 v3.1）
status: active
created: 2026-09-05
updated: 2026-12-31
project: D:\AI_Project
replaces: [PLAN.md, FEASIBILITY_REPORT.md, P1_MVP_DESIGN.md, PLAN_REVIEW.md]
description: 像素蛋糕（AI 人像精修）安卓应用的唯一开发计划：项目介绍、功能矩阵、核心原理、技术路线、代码架构（当前真实模块树）、设备要求、交付调试与风险、文档索引。历史设计（阶段稿 / UI2.0 备选稿 / 外部审计快照）已移至本地 docs/archive/（不入库），原件可 git show 取回。
---

# 像素蛋糕 App — 开发计划（v3.2）

> **本文是本项目唯一有效的开发计划**，已合并此前的 `PLAN.md` / `FEASIBILITY_REPORT.md` / `P1_MVP_DESIGN.md` / `PLAN_REVIEW.md`。
> **文档政策（2026-11-07）**：`docs/` 只保留**当前技术路线与设计**；被取代 / 阶段性 / 快照性质的
> 文档一律移入本地 `docs/archive/`（`.gitignore` 屏蔽、不入库）——含阶段设计存档
> `PHASE_DESIGN_HISTORY.md`（KDoc 编号 `F01~F24` / `R01~R10` / `D01~D10` 的溯源处，取回命令见
> `docs/archive/README.md`）、`UI2.0.html` 备选稿、两份外部审计报告（整改结论已沉淀进
> `ENGINEERING_NOTES.md` §2 / §3 的现行纪律，逐批台账见其 §7 顶部说明）。
> **本稿（v3.2，2026-12-12）的修订范围**：进度只写「当前状态 + 在途」，不写逐版本链条；
> 代码架构树改为当前真实模块；文档索引只列现行文档。逐版本内容在 `README.md` 版本历史表与各 tag。
>
> v3.0 保留的关键决策（仍然生效）：
> 1. **ARW 修图必须走全量 RAW**（LibRaw 真解马赛克），内嵌预览**只用于打开/快速预览**，不作为修图数据源。
> 2. **SDK：minSdk 36；compileSdk / targetSdk 暂对齐 36**（CI runner 镜像尚未发布 `platforms;android-37`，待官方发布后升回 37）。
> 3. A7C II 规格（33MP / 7008×4672 / 14bit）；**导出最高 8/10-bit**（内部 16-bit 保精度，不承诺 16-bit 文件导出）。

---

## 0. 当前进度

> **已发布**：`v0.10.0`（`versionCode 37`，tag @ `8fe1522`，CI 全绿、Release 页已挂签名 APK；上一已发布 `v0.9.8`/36）。发版四者对齐规则见 `ENGINEERING_NOTES.md` §5.2。
> 版本号一律现查：`grep versionName app/build.gradle.kts`、`git describe --tags`。
>
> **v0.10.0 内容**：差距全量修复 D–H（PR #3，v0.9.8 未含：编辑器 5 类菜单、美白/祛痘/478 点关键点、场景适配与组级一致性、瘦身拉腿与轻妆）+ 批次 I 菜单重梳（AI 精修二级页 / 滤镜去三重名 / 预设分组）+ PR #4 独有项移植（PR #5：一键含六项保守修形 / 降级标注 / 相机出片 / 主题 token / 强度环 / 风格页）；模拟器走查 62 PASS（2026-12-27 第 24 轮，PR #3 界面时点），576 单测，**未真机验证**。详见 `ENGINEERING_NOTES.md` §31.16。
> **main 现状（v0.10.0 已发布）**：main = PR #5 合并（`0bc3185`）+ 发版提交 `8fe1522`（tag `v0.10.0`）；批次 I 已实施随本版发布，批次 J~O 未启动（§11）。
> **真机 USB 链路尚未验证** —— 见 `ENGINEERING_NOTES.md` §31。
>
> | 阶段 | 状态 | 说明 |
> |---|---|---|
> | M0a / M0b / P1a / P1b / P1+ | 已完成 | 最小编辑链路 → LibRaw 全量 RAW + 人像算子 → LiteRT 端侧模型（分割 / 人脸框 / 478 点关键点） |
> | P2 相机直连 | 传输与批量已完成，**真机待验** | USB PTP 传输 / 批量预设 / 全屏取景页 + 联机自动修图 MVP（§31） |
> | 调色批次 1~5 | 已完成 | 参数体系 81 项 + 对象作用域图层（8 作用域），见 `TONING_DESIGN.md` / `OBJECT_TONE_DESIGN.md` |
> | UI 3.0 / 3.1 | 已完成 | 设计参考 `UI3.1.html`（v0.9.7 UI 优化之后以代码为准）；真机逐屏视觉验收仍在进行 |
> | P3 NAS 后台引擎 | 未启动 | Docker 化 Rust 引擎 + 任务队列 |
> | 端侧模型 P6/P7 | 规划中 | 见 `ONDEVICE_MODEL_PLAN.md` |
> | **批次 I~O（2026-12-29 定）** | **I 已实施（随 v0.10.0），J~O 未启动** | 菜单重梳（I，已落地）/ 联机预览 / 中性灰重建 / 身材重做 / 背景 / Snapseed 三项 / 堆栈重编辑，见 §11 |

> 逐版本「改了什么」看 `README.md` 版本历史表；逐批工程台账已归档（`ENGINEERING_NOTES.md` §7 顶部）。

> LibRaw master API 注意（仍然生效）：`dcraw_make_mem_image()` 的返回产物必须用 `LibRaw::dcraw_clear_mem()` 释放，`free_image()` 只释放内部 `imgdata.image`、二者不可混用；Kotlin `val version` 与 native `getVersion()` JVM 签名冲突，已改名 `librawVersion`。

## 1. 项目介绍

### 1.1 目标
做一款**安卓端 AI 人像精修 App**（对标商业软件"像素蛋糕"，定位类似 Snapseed 但专攻人像），并逐步扩展到：相机直连即拍即修 → 云端 NAS 批量修图。

### 1.2 分阶段产品形态
| 阶段 | 形态 | 说明 |
|---|---|---|
| **P1** | 纯手机端单机 App | 导入相册照片（JPEG / HEIF / ARW）→ 修图 → 导出。全端侧、无后端 |
| **P2** | 相机直连 | 连接 Sony A7C II，拍完直传手机 → 套预设模板 → 边拍边看成片 |
| **P3** | 云端 NAS | 手机控制 NAS 目录，单张/批量提交后台修图（Docker 化 Rust 引擎） |

### 1.3 硬约束（必须遵守）
- **本地零开发环境**：开发机只写代码、不装任何构建环境；编译/检查/测试/打包全在 **GitHub Actions**。
- **全部代码经 git 推送 GitHub**；Action 结束后通知，自行下载到真机调试。
- **调试机：一加15**（Android 16+，骁龙 8 Elite，NPU 充足）。
- **App 必须内置调试日志模块**（可导出分享）——这是"无本地构建"下唯一的联调回路。
- 项目管理走 wb-issues 计划面板。

### 1.4 现有资产
| 仓库 | 内容 | 成熟度 |
|---|---|---|
| `hifn123p/pixel-cake-android` | Kotlin + Compose 安卓**脚手架** | 仅骨架（设备探测 + 首页 + RAW 元数据），无编辑功能 |
| `hifn123p/pixel-cake` | Rust **修图引擎**（Tauri 桌面应用） | **算法完整**，M1–M6 ✅，含 ONNX 推理与 16-bit 管线 |

---

## 2. 功能范围

### 2.1 功能矩阵
| 功能 | P1a | P1b | P2 | P3 |
|---|---|---|---|---|
| 相册导入（Photo Picker） | ✅ | | | |
| JPEG / HEIF 解码 | ✅ | | | |
| ARW **打开/快速预览**（内嵌 JPEG 预览，零 NDK） | ✅ | | | |
| ARW **修图**（LibRaw 全量真解马赛克，16-bit） | | ✅ | | |
| 曝光 / 曲线 / LUT | ✅ | | | |
| 非破坏编辑栈 + 撤销重做 + 原图对比 | ✅ | | | |
| 代理图实时预览（CPU 多线程逐像素 band 渲染，分带拉取 16-bit 线性；GPU/RenderEffect/AGSL 后置） | ✅ | | | |
| 导出到相册（JPEG / PNG 可选；**不支持 HEIF 导出**） | ✅ | | | |
| 自适应导出分辨率（按设备档位） | ✅ | | | |
| 调试日志模块（落盘 + 导出分享） | ✅ | | | |
| 中性灰磨皮 / 美型液化 / 祛瑕 / 追色 | | ✅ | | |
| 局部调整 + 手动画笔蒙版（CPU `RasterMask` 描迹蒙版；AGSL 未采用） | | ✅ | | |
| 内置人像预设（**54 套**：参数栈，按分类组织） | | ✅ | | |
| A7C2 直连（USB PTP 拉图 + 批量套预设导出） | | | ✅ | |
| 边拍边预览（沉浸式实时取景 + 右下角悬浮遥控快门（仅机身声明遥控能力时出现）；Sony 远程扩展，v0.9.7 已合入） | | | ⚠ 真机待验 | |
| 联机自动修图 MVP（系留 / 批量出片：人脸 + 皮肤分割 → 保守磨皮 + 预设追色 + 曝光 / 白平衡修正；液化恒关；仅调色时标注原因） | | | ⚠ 真机待验 | |
| NAS 目录控制 / 单张·批量后台修图 | | | | ✅ |
| ML 自动皮肤蒙版（P1p-1：LiteRT + MediaPipe 皮肤分割；编辑器「自动蒙版」开关，默认开） | | ✅(P1+) | | |
| ML 人脸检测 / 关键点（P1p-2：喂液化 `centroid`） | | ✅(P1+) | | |
| **预览缩放与平移**（双指缩放 ≤8×、双击 2.5×↔1×、按住看原图；UI v2.1） | | ✅ | | |
| **RGB 三通道直方图**（明暗页叠加显示；UI v2.1） | | ✅ | | |

### 2.2 明确不做
- P1 阶段不涉及任何后端/网络（**照片在手机上，全程本地**）。
- 不做 16-bit 文件导出（TIFF/DNG 编码不在范围内）。
- 不做视频、不做社交/云同步。
- **不做生成式内容**（2026-12-29 澄清）：生成式修复 / 生成式换背景 / 换天空 / 闭眼修复 /
  牙齿再生 / 完整妆容 / 排版交付 —— 端侧算力边界 + 「全端侧、离线、免费、16-bit RAW」的差异化定位。
  > ⚠️ **「不做生成式」不等于「不做背景」。** 归档审计 `docs/archive/AUDIT_GAP_PIXCAKE.md` §7
  > 曾写「明确不追生成式修复/换背景」，被读成「背景完全不做」。
  > 用户 2026-12-29 拍板：**背景要做，但只做端侧非生成式** —— 虚化 / 换纯色底 / 背景清理 / 背景增强调色。
  > 方案见 `ONDEVICE_MODEL_PLAN.md` §6，施工批次见本文 §11 批次 M。

---

## 3. 核心原理

### 3.1 双轨分辨率：代理图交互 + 全分辨率导出
编辑**只作用在参数栈**（JSON，~1KB）上，像素只在两处物化：
- **预览**：在**代理图**（长边按设备档 1024–2048）上跑 **CPU 多线程逐像素 band 渲染**（分带拉取 16-bit 线性 + PixelProgram 查表上色），保证滑块节流跟手（GPU/RenderEffect/AGSL 规划中，见 §2.1）；
- **导出**：把同一参数栈重放到**全分辨率**位图后编码写盘。
> 改一个滑块 = 改一个 op 参数 + 重编译预览链，**绝不重新解 RAW**。

### 3.2 ARW 双路径（v3.0 关键修正）
| 用途 | 数据源 | 实现 | 精度 |
|---|---|---|---|
| **打开 / 快速预览 / 相册缩略图** | ARW **内嵌全分辨率 JPEG 预览**（7008×4672） | 纯 Kotlin 解析 TIFF/IFD（tag `0x0201` PreviewImageStart / `0x0202` PreviewImageLength）取字节 → 系统 `ImageDecoder`。**零 NDK、零 LibRaw** | 8-bit，相机已烘焙（白平衡/锐化/曲线已应用） |
| **修图** | **全量 RAW 传感器数据** | **LibRaw NDK 真解马赛克** → 16-bit 线性 → 白平衡/色调映射。`RawNative.kt` + `raw_bridge.cpp` + `app/src/main/cpp/third_party/LibRaw` 子模块 | 16-bit 线性，保留完整宽容度 |

> **A7C II 内嵌预览的 IFD 位置（F04/D07 实测事实）**：A7C II 的 ARW 含 3 张内嵌 JPEG 预览，最大一张（**7008×4672，约 1.9MB**）位于 **IFD 链的「第 3 个 IFD」**——需沿 TIFF `next` 指针遍历整条 IFD 链、比较各预览尺寸后择取。`ArwContainer.kt` 的 IFD 遍历即按此逻辑取最大预览；若只看首个 IFD 会拿到较小的缩略图而非全分辨率预览。

> **为什么修图必须全量**：内嵌预览是相机处理过的 JPEG，白平衡与色调曲线已固化，无法重新设定白平衡、无法大范围拉回曝光/高光——**没有修图所需的编辑宽容度**。因此"全量解码"是 ARW 修图的必需项，只是不阻塞首个 APK。

### 3.3 非破坏编辑栈
有序操作列表，序列化为 JSON（P1/P2/P3 与预设模板共用同一格式）：
```json
{
  "version": 1,
  "source": { "uri": "content://...", "type": "jpeg|heif|arw", "w": 0, "h": 0 },
  "operations": [
    { "op": "exposure",       "params": { "ev": 0.3 } },
    { "op": "curves",         "params": { "luma": [[0,0],[128,140],[255,255]] } },
    { "op": "lut",            "params": { "lutId": "portrait_warm", "intensity": 0.8 } },
    { "op": "agsl",           "params": { "shader": "skin_soften", "amount": 0.5, "mask": "skin" } },
    { "op": "neutral_gray",   "params": { "strength": 0.4, "mask": "skin" } },
    { "op": "beauty",         "params": { "warp": "slim_face", "amount": 0.2 } },
    { "op": "color_transfer", "params": { "ref": "portrait_film" } },
    { "op": "inpaint",        "params": { "strokes": [{ "x":0,"y":0,"r":8 }] } }
  ],
  "preset": { "id": "wedding_soft" }
}
```

### 3.4 预设 = 参数栈 + LUT（两种形态）
- **(A) 参数栈预设**：自研、零授权风险，用于小红书/Ins 热门风（Portra 800 / Fuji / 复古褪色 / 莫兰迪 / 日系…）。实现要点：曲线 + 橙色明度/饱和微调（Orange Luminance +12~18 保肤色）+ `color_transfer` 取参考帧。
- **(B) `.cube` 3D LUT**：仅取 **MIT / CC 可再分发**源（如 `shravankumar147/photo-edit-app` 的 `cinematic.cube`、`fuji_fp-100c_alt.cube`；`mv-lab/NILUT` CC4.0）。构建期转 3D LUT（33³/64³ half-float）打包为 asset，运行时 GPU 采样 + 三线性插值。
- ⚠️ 打包前逐个核许可并保留 LICENSE/NOTICE；**社区流传的 Lightroom DNG/XMP 预设不是 `.cube`**，不可直接内置（且多为付费/来源不明）→ 一律不用。

### 3.5 轻量 ML（P1+；已落地，模块见 `core/ml/`）
> **⚠️ 口径更正（2026-09-12）**：原定「TFLite + NNAPI delegate（NNAPI→GPU→CPU 降级）」**已过期** ——
> **NNAPI 自 Android 15 起被官方废弃**（LiteRT 的 NNAPI delegate 页已重定向到迁移指南），TFLite 本体进入维护模式（只收安全/稳定性修复）。
> 现行栈是 **LiteRT**：`com.google.ai.edge.litert:litert:2.x`，用 **`CompiledModel`** API，accelerator 走 **`GPU → CPU` 级联**（NPU 需 `BuiltinNpuAcceleratorProvider` + 厂商 delegate，列为后续可选）。

**模型选型**：直接用 MediaPipe 官方 **`selfie_multiclass_256x256`**（Apache-2.0；输入 `[1,256,256,3]` RGB÷255；输出 6 类：背景/头发/`body-skin`/`face-skin`/衣服/其它）产出**皮肤蒙版**。
**不再依赖**把 Rust 仓库 `detect/*.rs` 的 ONNX 权重转 TFLite（该转换链降级为可选后置项，规避了原「ONNX→TFLite 转换」风险）。

`RetouchMask` 接口已就绪，接入 **UI 零改动**。分阶段：**P1p-1** 自动皮肤蒙版（`MlSkinMask : RetouchMask`）→ **P1p-2** 人脸检测/关键点（喂液化的 `centroid`）→ **P1p-3** 可选精修 / NPU。

### 3.6 混合算力（P3 及以后）
日常编辑全端侧；仅"GPEN 增强 / 批量 / 老设备"才唤醒 NAS 上的 Rust 引擎。网络模型：**RAW 一次落盘 + 代理图 + 参数栈回传**，绝不做"每步回传整张 RAW"（A7C II ARW ~35–57MB，远程回传 ~10–12s/张，不可交互）。

---

## 4. 技术路线

```
M0a  SDK 升 minSdk36 / target36 / compile36 + CI 出首个可装 APK
      目标：先跑通「编码 → push → Action → 拿 APK → 真机装 → 日志回传」闭环
M0b  ARW 内嵌预览解码（纯 Kotlin TIFF/IFD，零 NDK）  ← 只服务「打开/预览」
──────────────────────────────────────────────────────
P1a  最小可用编辑链路 → 首个真机可测 APK
      导入 / 解码(JPEG·HEIF) + 曝光·曲线·LUT + 导出 + 调试日志 + 自适应分辨率
      （ARW 此时仅「可打开预览」，修图暂不支持）
P1b  完整人像修图 + ARW 全量修图
      LibRaw NDK 全量解码 → 16-bit 管线
      中性灰磨皮 / 液化 / 祛瑕 / 追色 / 局部 + 内置预设 54 套
P1+  ML 自动蒙版（LiteRT + MediaPipe 现成 .tflite，UI 零改动）
──────────────────────────────────────────────────────
P2   A7C2 直连（USB PTP 拉图，先 PoC）+ 预设套用 + 边拍边看
P3   NAS Docker 化 + axum API（注意 API 37 本地网络权限）
```

**验收口径**
- M0a：一加15 能装、能开、调试日志可导出回传。
- P1a：导入 JPEG/HEIF → 调曝光/曲线/LUT → 导出到相册；ARW 能打开预览。
- P1b：ARW 能**全量修图并导出**；预设可用；磨皮/液化/祛瑕/追色可用。

---

## 5. 代码架构

### 5.1 复用清单（现有仓库 · 具体路径）

#### A. `pixel-cake-android`（安卓脚手架，直接在此基础上开发）
| 路径 | 内容 | 复用方式 |
|---|---|---|
| `app/src/main/java/com/hifn/pixelcake/MainActivity.kt` | 入口 Activity | 保留，接入 Navigation |
| `app/src/main/java/com/hifn/pixelcake/PixelCakeApp.kt` | Application | 保留，接入 Hilt |
| `app/src/main/java/com/hifn/pixelcake/ui/home/DeviceCapabilities.kt` | **设备能力探测**（广色域/HDR/内存预算） | **保留并扩展**——自适应分辨率与 NPU 分级都依赖它 |
| `app/src/main/java/com/hifn/pixelcake/ui/home/HomeScreen.kt` | 首页（能力面板+权限+路线图） | 保留，改路由入口 |
| `app/src/main/java/com/hifn/pixelcake/arw/ArwContainer.kt` · `ArwFullDecoder.kt` · `ArwPreviewDecoder.kt` · `ArwPreviewExtractor.kt` | ARW 容器 / 全量解码 / 内嵌预览解析（纯 Kotlin IFD 遍历 + LibRaw 封装） | 现网真实模块（无独立 `raw/RawInfo.kt`） |
| `app/src/main/java/com/hifn/pixelcake/ui/theme/{Color,Theme,Type}.kt` | Compose 主题 | 保留 |
| `app/src/main/cpp/raw_bridge.cpp` | LibRaw JNI 实现（`openLinear` / `readLinearRows` / `closeLinear` 分带会话） | **P1b 已接入并启用**（externalNativeBuild 编译） |
| `app/src/main/cpp/CMakeLists.txt` | native 构建脚本（静态链接 LibRaw + LibRaw-cmake） | P1b 已启用（见 F10 / 根 `NOTICE`） |
| `app/src/main/cpp/third_party/LibRaw`（master `dde798dd`）· `LibRaw-cmake`（`eb98e432`） | LibRaw 子模块 | **已接入并 pin**（子模块为空是本地工作树未 `submodule update`，CI 递归拉取正常） |
| `.github/workflows/android.yml` | CI 骨架 | 强化（ktlint/detekt/单测/签名/通知条件化） |
| `app/build.gradle.kts`、`gradle/libs.versions.toml` | 构建与版本目录 | compileSdk/targetSdk **36**、minSdk 36（§0/§6.1，待 API 37 平台发布升回）；NDK 已 pin `30.0.16248370`（F12） |

#### B. `pixel-cake`（Rust 修图引擎，P3 复用；算法可作端侧实现参考）
| 路径 | 内容 | 复用方式 |
|---|---|---|
| `crates/engine/src/retouch/neutral_gray.rs` | 中性灰磨皮 | 算法参考 + P3 直接复用 |
| `crates/engine/src/retouch/beauty.rs` | 美型液化 | 同上 |
| `crates/engine/src/retouch/color_transfer.rs` | 追色 | 同上 |
| `crates/engine/src/retouch/inpaint.rs` | 祛瑕 | 同上 |
| `crates/engine/src/retouch/enhance.rs` | GPEN 增强 | P3 重 AI 通道 |
| `crates/engine/src/detect/{face,landmark,segment}.rs` | SCRFD / 2DFAN4 / BiSeNet | 权重转 TFLite 后供端侧；P3 直接用 |
| `crates/engine/src/raw.rs` | LibRaw 解 RAW | P3 服务端解码 |
| `crates/engine/src/color/lut.rs` | LUT 应用 | 参考其插值实现 |
| `crates/engine/src/{pipeline,export,image,infer}.rs` | 管线 / 导出 / 图像 / 推理 | P3 复用 |
| `crates/scheduler/src/` | 异步任务调度 | P3 批量任务队列 |
| `crates/{bus,storage}/src/` | 消息总线 / 存储(SQLite) | P3 复用 |

> P3 需"去 Tauri 化"：新增 `axum` HTTP 层替换 Tauri IPC，ONNX EP 从 CUDA/DirectML 改为 **OpenVINO / Vulkan / CPU**。

### 5.2 代码架构（当前真实模块树，2026-12-26 复核）

```
com.hifn.pixelcake
├── MainActivity.kt · PixelCakeApp.kt      # 入口 / Application / 编辑页宿主（含渲染协程与导出编排）
├── arw/                                    # ARW 解析（纯 Kotlin + LibRaw）
│   ├── ArwContainer.kt                     #   IFD 链遍历，择最大内嵌 JPEG 预览
│   ├── ArwFullDecoder.kt                   #   全量解码编排 + 缓存（落盘 → LibRaw / releaseCache）
│   ├── ArwPreviewDecoder.kt                #   内嵌预览解码（秒开占位图）
│   └── ArwPreviewExtractor.kt              #   预览字节提取（JVM 单测覆盖）
├── camera/                                 # Sony USB PTP 直连（11 文件 + gateway/）
│   ├── PtpProtocol / PtpData / PtpTransport#   协议层（事务 / 数据集 / USB 传输，整包对齐读）
│   ├── SonyRemote                            #   Sony 远程扩展的纯逻辑：0x9209 属性块解析 / 取景帧 / 遥控开关量
│   ├── CameraSession / CameraConnection    #   长会话（握手 / 列图 / 拉图 / 取景 / 快门，I/O 串行化）+ 体检
│   ├── CameraBatch / CameraPhoto(List|Filter) / CameraPtpReport
│   ├── AutoRetouchAnalyzer                   #   自动精修的代理分析（≤1024 长边代理 → 人脸 + 皮肤分割 → AutoRetouchPolicy 决策）
│   ├── gateway/                            #   CameraGateway + Real / Sim（界面唯一入口；Sim 供演示模式）
│   └── CameraProbe / UsbCameraScanner / UsbPermission
├── core/
│   ├── decode/                             # 解码与导出
│   │   ├── Decoder.kt                      #   路由 JPEG/HEIF/ARW + EXIF 方向烘焙（applyExifOrientation）
│   │   ├── Exporter.kt                     #   相册导出（取消双检查点 + 最小 EXIF 回写）
│   │   ├── LinearImage.kt / RawLinearSource.kt / RawNative.kt   # 16-bit 线性母版（分带）
│   ├── edit/                               # 编辑管线（20 文件）
│   │   ├── EditModel.kt                    #   EditParams(81 项)/HslMix/ColorGrading（@Serializable）
│   │   ├── EditEngine.kt                   #   三条渲染入口（sRGB/Linear/LinearFile，分带 + 取消）
│   │   ├── EditSnapshotJson.kt             #   T1：EditDocument(version+params+retouch+layers) ⇄ JSON
│   │   ├── SessionPersistence.kt           #   v0.7.2 会话可持久化记录（进程死亡恢复）
│   │   ├── PixelProgram / ColorMath        #   预编译逐像素程序 + 查表数学
│   │   ├── DetailPass / DetailApply        #   细节（锐化/降噪/清晰度/纹理）邻域 pass
│   │   ├── Histogram / ToneCurve           #   直方图 + 曲线锚点
│   │   ├── CubeLut.kt                      #   v0.9.0 3D cube LUT（自制 PCB3 二进制表 + 三线性采样）
│   │   ├── EditCrop.kt / EditRotation.kt   #   v0.8.0 裁剪 / Q5 旋转的纯几何层（JVM 可测）
│   │   ├── Mask / ObjectLayers / RetouchScale / RetouchState / EditLerp / AutoEnhance / AutoParams（自动出片的曝光 / 白平衡修正）
│   │   ├── preset/Presets.kt               #   54 套分类预设（参数栈）
│   │   └── retouch/                        #   磨皮/液化/祛瑕/追色（NeutralGray/Beauty/Inpaint/ColorTransfer/RetouchLayer）
│   ├── ml/                                 # LiteRT 端侧推理（15 文件）
│   │   ├── MlMaskProvider / MlSkinMask / SkinMaskModel / LiteRtSkinMaskModel / SkinMaskPostProcess
│   │   ├── ObjectMasks.kt                  #   6 类分割 → 8 作用域蒙版 + scopeAt 命中 + coveredScopes 判空
│   │   ├── MaskContour.kt                  #   蒙版等值线（marching squares，拾取可视化虚线轮廓）
│   │   └── FaceDetection* / FaceDetector / LiteRtFaceDetector / FaceAnchors / MlFaceProvider / Letterbox / FloatGrid
│   └── camera/                             #   系留 + 自动精修决策（纯 Kotlin，可 JVM 单测）
│       ├── TetherProcessor.kt              #   系留轮询状态机 v2（在途 / 终结分账、瞬时失败重试、RAW+JPEG 配对）
│       ├── AutoRetouchPolicy.kt            #   自动精修决策（磨皮强度封顶 / 液化恒关 / 降级矩阵 / 方向核对）
│       ├── HandleQueryMerge.kt             #   多存储卡句柄合并（任一卡失败整体失败）
│       └── PhotoSelection.kt               #   胶片条一键选择（全选 / 选星标 / 选未出片）
├── session/SessionStore.kt                 # 编辑会话记录落盘（v0.7.2 进程死亡恢复，独立于 AppSettings）
├── diag/DebugLog.kt                        # 结构化日志落盘 + 导出分享
└── ui/                                     # （35 文件）
    ├── shell/AppShell.kt                   #   2-Tab 工作台外壳
    ├── nav/AppNav.kt                       #   AppScreen sealed（Workspace/Editor/Camera）+ NavStack（push/pop/replaceTop）
    ├── home/                               #   HomeScreen（暖石墨主卡 + 三入口卡 + 最近 / 自动出片区）/ DeviceCapabilities / ResolutionProfile（CameraPanel / CameraSheet 已随全屏取景页删除）
    ├── editor/                             #   EditorScreen（One-Surface + 双通道手势 + 拾取）/ EditorSession（生命周期决策）/ ParamPanel / Rail（PathParser 图标引擎）/ ParamAdjust / EditorToolbar / ExportSheet
    ├── components/                         #   ParamSlider（双层 56dp：标签/数值行 + 3dp 轨道，± 步进钮 26dp 视觉 / 48dp 命中）/ CurveEditor / GlassCard / GlassChipRow / PresetThumbRow / StrengthDial（ActionTile / GlassCircleButton 已于 v0.9.7 删除）
    ├── settings/                           #   SettingsScreen / AppSettings（版本化迁移）/ AboutSheet / ModelCenterSheet
    └── theme/                              #   Color / Type / Spacing / Radius / Glass / Motion / Theme / Backdrop（暖石墨+琥珀）
```

**依赖现状**（2026-12-06 复核）：`androidx.core-ktx` / `activity-compose` / `lifecycle-runtime-ktx` /
Compose BOM(Material3 + animation) / **`com.google.ai.edge.litert:litert` 2.2.0** /
**`androidx.exifinterface` 1.3.7（P0-2 EXIF 层）** / **`kotlinx-serialization-json` 1.7.3 +
`kotlin.plugin.serialization` 编译器插件（T1）** / JUnit(测试)。
Hilt · Room · Coil · Navigation · ktlint · detekt · ONNX-RT 均**未引入**（规划中，引入前需本地验证）。
NDK pin `30.0.16248370`；LibRaw 子模块静态链接。

### 5.3 复用 vs 自研 决策表
| 能力 | 决策 | 理由 |
|---|---|---|
| Compose 基建 / 主题 / 设备探测 | **复用** | 脚手架已有 |
| CI 骨架 | **复用并强化** | `android.yml` 已能出包 |
| ARW 快速预览 | **自研（纯 Kotlin）** | 零 NDK、零 LibRaw，秒开 |
| ARW 全量解码 | **复用 LibRaw**（修复孤儿 native） | 成熟解码器，不重造 |
| 编辑算法（磨皮/液化/追色/祛瑕） | **P1 自研（GPU/AGSL），P3 复用 Rust 引擎** | 端侧要实时；服务端复用省事 |
| LUT 应用 | **自研**（参考 `color/lut.rs`） | 需 GPU 实时 |
| 检测/分割 | **自研端侧（TFLite）+ 复用 Rust 权重** | 权重转换后置 |
| 批量/任务队列 | **P3 复用 `scheduler`** | 已实现 |

---

## 6. 设备要求

### 6.1 平台
| 项 | 值 |
|---|---|
| minSdk | **36（Android 16）** |
| targetSdk / compileSdk | **36（Android 16；CI runner 镜像尚未发布 `platforms;android-37`，待官方发布后升 37，代码已预留非致命安装尝试）** |
| Kotlin / AGP | 2.2.21 / 8.13.2（随 API 36 对齐） |
| 构建 | JDK 17，AGSL 需 31+（已满足） |
| 分发注意 | minSdk 36 是硬门槛（仅 Android 16+ 可装）。**Q6 决策**：12 个月内不对公开渠道发布，保留 36 为自用档（调试机一加15 = Android 16+）；将来扩用户面可下调到 33/34（无 API>31 强依赖），下调成本低 |

### 6.2 真机与硬件档位
- **主力调试机**：一加15（Android 16+，骁龙 8 Elite，NPU 充足，RAM ≥12GB）。
- **相机**：Sony **A7C II / ILCE-7CM2** —— **33.0MP（有效）/ 34.1MP（总），7008×4672，14bit**；ARW 压缩 ~35–45MB / 无损 ~50–60MB / 未压缩 ~57MB。

**自适应分辨率档位**（全分辨率 RGBA_8888 ≈ **131MB**，RGBA_F16 ≈ **262MB**）：
| 设备档 | 策略 |
|---|---|
| 旗舰 ≥12GB（一加15） | 全分辨率 + RGBA_F16（~262MB，安全） |
| 中高 8–12GB | 全分辨率 RGBA_8888（~131MB），避免 F16 翻倍 |
| 中端 6–8GB | 全分辨率 RGBA_8888 + 单 Bitmap 复用、禁并行多份、导出即 recycle |
| 低 <6GB | cap long-edge 4096 或走代理图，UI 提示 |
| 代理图长边 | 旗舰 2048 / 中端 1536 / 低 1024 |

> **F05 内存重算（按 P1b 分带管线）**：全分辨率 **16-bit 线性**结果（7008×4672×3×2B ≈ **196MB**）始终留在 **native 侧**（`raw_bridge.cpp` 会话内），Kotlin 每次只 `readLinearRows` 拉 **BAND_ROWS=32** 行（≈32×7008×3×2B ≈ **1.3MB**）上色后写入目标 Bitmap。因此 Kotlin 侧峰值 ≈ 单张 8-bit 目标 Bitmap（**131MB**）+ 极小分带缓冲，**不再**同时持有 196MB+131MB+131MB 多份中间缓冲，33MP 导出峰值从 ~500MB+ 降到 ~130MB 量级，未开 `largeHeap` 也可在 ≥8GB 机型安全导出（F05）。
>
### 6.3 升级到 targetSdk 37 时需注意的变更（前瞻）
1. ≥600dp 大屏**强制自由方向** → 勿硬锁 `orientation`。
2. **`ACCESS_LOCAL_NETWORK` 变运行时权限** → **直接影响 P3 手机连 NAS / 局域网发现**。
3. `System.load()` 加载的 native 库**必须只读** → 影响 LibRaw / ONNX-RT 动态库加载。
4. 静态 final 不可反射修改、MessageQueue 锁无关实现 → 老三方库/反射有风险。

---

## 7. 交付与调试

- **CI**：强化 `android.yml` —— **unit tests 必过**（`testDebugUnitTest`）+ **Android Lint 拦门**（`lintDebug`，去掉 `continue-on-error`）；`assembleRelease` 签名（`KEYSTORE_BASE64` secret）；compileSdk/targetSdk 36。ktlint/detekt 待本地验证后引入（当前未启用，避免无本地构建下盲开导致 CI 误红）。
- **通知（条件化）**：签名 APK 一律作 workflow artifact（保留 90 天）+ 构建摘要通知；**仅当配置了 `FIREBASE_APP_ID` 等 secret 才额外走 Firebase App Distribution**（自动邮件 + 一键安装）。首包不依赖外部账号配置。
- **调试日志模块**（`diag/DebugLog.kt`，必须与首包同时就位）：
  - 落盘 `files/debug/log_<session>.txt`（环形，单文件 ~2MB 滚动）；
  - 格式 `yyyy-MM-dd HH:mm:ss.SSS [LEVEL] TAG: msg {kv}`，级别 DEBUG/INFO/WARN/ERROR；
  - Tags：`LIFECYCLE` `IMPORT` `DECODE`（含走内嵌预览 or LibRaw）`EDIT` `ML` `CAMERA` `API` `ERROR`；
  - 启动快照 dump `DeviceCapabilities` + 版本 + **分辨率选档结果**（便于排查 OOM）；
  - "导出调试日志" → `Downloads/` + `FileProvider` 系统分享；
  - Release 下通过隐藏手势/设置项开启。
- **密钥**：全 GitHub Secrets；本地零 `.env`；`.gitignore` 锁 keystore / `.cxx`。

---

## 8. 风险清单

| 风险 | 阶段 | 等级 | 缓解 |
|---|---|---|---|
| LibRaw 接入（NDK + 子模块 + ILCE-7CM2 机型配置） | P1b | **高** | 先在 P1a 只做 JPEG/HEIF 修图、ARW 仅预览；P1b 再接入；CI 编译耗时需评估 |
| `app/src/main/cpp/third_party/LibRaw` 子模块为空 | P1b | 中 | `git submodule add` 官方 LibRaw，确认版本含 A7C II |
| 相机 API / liveview 可用性 | P2 | 中 | 取景已按 Sony 远程扩展（PC Remote 模式，`0x92xx` 指令族）实现，`ENGINEERING_NOTES.md` §31；**真机 USB 链路尚未验证**，不行则退回"拍完拉图"（标准 PTP 拉图不受影响） |
| ONNX → TFLite 模型转换 | P1+ | **低** | **已规避**：改用 MediaPipe 现成 `.tflite` 模型（见 §3.5；模型与降级链实现见 `core/ml/`），转换链降级为可选后置项 |
| 端侧 GPEN 设备分化 | P1+ | 中 | 设备分级；弱机转 P3 |
| NAS 算力（i5-8600T + UHD630） | P3 | 中 | INT8 量化 + 低分辨率 + 批量串行 |
| targetSdk 37 破坏性变更 | 全 | 中 | 见 §6.3 逐项验证 |
| minSdk 36 分发面窄 | 全 | 低 | 自用阶段无碍；将来下调成本低 |
| LUT 许可 | P1b | 低 | 只用 MIT/CC 可再分发源，保留 LICENSE/NOTICE；DNG/XMP 不用 |
| LibRaw 静态链接合规（LGPL-2.1/CDDL-1.0） | P1b | 中 | 闭源 APK 静态链接触发 LGPL「可重新链接」义务；仓库根 `NOTICE` 已附许可与子模块 pin（`dde798dd`/`eb98e432`），分发前需复核 relink 可行性并提供对应 native 构建脚本（审查台账 F10） |

---

## 9. 文档索引（只列现行文档）

> 三层体系：`docs/*_DESIGN.md`（**设计决策**，随仓库走）→ `docs/ENGINEERING_NOTES.md`（**工程纪律**）
> → 代码 KDoc（**实现细节**）。
> **文档政策（2026-11-07）**：`docs/` 只保留当前技术路线与设计。历史设计（阶段稿 / UI2.0 备选 /
> 审计快照）已移入本地 `docs/archive/`（`.gitignore` 屏蔽）；入库过的原件可
> `git show v0.6.4:docs/<文件名>` 取回，溯源表见 `docs/archive/README.md`。
> ⚠️ 本地工作记忆（`.workbuddy/memory/`）与 `docs/archive/` 都不入库 ——
> 任何需要长期留存的结论都必须落进下表里的入库文档。

| 文档 | 作用 | 何时读 |
|---|---|---|
| [`DEV_PLAN.md`](DEV_PLAN.md) | **本文**：唯一有效计划 | 想了解「要做什么、做到哪了」 |
| [`ENGINEERING_NOTES.md`](ENGINEERING_NOTES.md) | **工程纪律**：仓库与协作约定（CI 是唯一编译器）、Compose 布局陷阱、渲染/并发纪律、构建与发版、相机直连（§31）；§7 起历史台账已归档 | **动代码之前必读** |
| [`UI3.1.html`](UI3.1.html) | **UI 3.1 布局与层级修订稿（设计参考）**：逐屏重做后的布局 / 层级 / token（含相机全屏取景页）；v0.9.7 UI 优化之后以代码为准，已知差异见其文首「v0.9.7 UI 优化修订」 | **改 UI 前先看这份** |
| [`UI_DESIGN.md`](UI_DESIGN.md) | UI 规范与**编号锚点**：§1 竞品基线 / §2 设计语言五支柱 / §5 动效 / §6 无障碍 / §8 设计决策点 / §9 静态预览 / §10 已知偏离（含 §10.1 2026-12-29 新登记）；**§4.5 菜单重梳 + §4.6 联机拍摄布局（2026-12-29 方案，未实施）**；§4.0.x 修正表的**编号**被代码 KDoc 引用（数值已由 UI3.1 接管） | 查一个被 KDoc 引用的规范条目时；改菜单或联机布局前 |
| [`TONING_DESIGN.md`](TONING_DESIGN.md) | 调色参数体系：参数全表 / 管线顺序 / 批次 1~4 落地记录 | 改 tonal 参数或管线顺序时 |
| [`OBJECT_TONE_DESIGN.md`](OBJECT_TONE_DESIGN.md) | 对象作用域调色（批次 5）：作用域全表 / 数据模型 / 单趟逐层 lerp / 哪些参数不能进层 / 验收方式 | 改对象图层或蒙版作用域时 |
| [`ONDEVICE_MODEL_PLAN.md`](ONDEVICE_MODEL_PLAN.md) | 端侧模型规划：P6/P7 候选模型表 + 体积延迟预算 + 接入架构；**M8 姿态估计（2026-12-29 新增）+ M5 景深提前 + §6 背景能力（端侧非生成式）** | 接入新端侧模型时；做背景能力前 |
| [`Github_CI.md`](Github_CI.md) | **CI 现状与判据**：两条工作流、发版闭环、推送前静态闸门、网络记录、遗留 | 想知道上一次 CI 红/绿与原因 |
| `ENGINEERING_NOTES.md` §31 | 相机直连全屏取景页（v0.9.7）：分层、传输层加固、取景与遥控快门、验证边界；§31.12–31.13：阶段0 P0 修复与联机自动 AI 修图流水线 MVP；§31.14–31.16：批次 C/D 自动化与详细日志、差距全量修复 D–H | 改相机 / USB / PTP / AI 修图代码之前 |
| `docs/archive/` | **本地历史存档（不入库）**：`PLAN.md` 等最早规划 + `PHASE_DESIGN_HISTORY.md`（KDoc 编号 `F01~F24`/`R01~R10`/`D01~D10` 溯源处）+ `UI2.0.html` + `UI3.0.html`（v0.9.8 起归档，`git show v0.9.7:docs/UI3.0.html` 可取回）+ 两份外部审计报告 + 旧 UI 审计报告 / 旧版文档快照 + 旧走查证据 | 追历史决策或审计证据链时（取回命令见其 `README.md`） |

## 10. 当前版本与待验收

- **已发布版本**：`v0.10.0`（`versionCode = 37`，tag @ `8fe1522`，Release 页已挂签名 APK；上一已发布 `v0.9.8`/36）。**发版四者必须同时改**：`build.gradle.kts` 的
  `versionCode`/`versionName` → git tag → `AboutSheet` 显示 → CI 报告记录。真机相机链路仍待验证。
  ⚠️ 任何「记忆里的版本号 / 尺寸」用前先 `git grep` 复核（`ENGINEERING_NOTES.md` §5.5）。
- **待真机验收（至今未闭环）**：A2 涂抹落点 / A1 导出内存日志 / 自动蒙版（P1p-1c）/ 人脸锚点（P1p-2c）/
  A7C2 直连（P2）/ 批次 3 预览↔导出一致性 / 批次 4 锐化必须晚于磨皮 /
  批次 5 的 6 条 / 预览缩放手势 / UI3.0 逐屏（`UI_DESIGN.md` §10 已知偏离）；
  **v0.6.4 新增（hy4 整改判据）**：
  `Orientation=6` 竖拍片进 App 是正的、导出也是正的（同名 ARW/JPEG 方向一致）/
  导出中点取消后相册**没有**该文件 / 卡上有旧片时打开系留**不产生任何下载** /
  混有目录对象时轮询仍能推进 / 拖滑块时直方图与画面同代、GC 抖动消失 /
  图里没有的对象作用域 chip 呈禁用态。
  **v0.7.0 新增**：系统返回键 = 安全退出编辑器（BackHandler）/
  编辑器内再次导图不叠栈 / 模型中心页能读到加速器与 OOM 计数 / 预设导入后 id 冲突重生成。
  **v0.7.1 新增**：旋转 4 次回到原图（零累积损失）/
  `Orientation=6` 与手动旋转叠加结果正确 / 旋转后画笔描迹与人脸锚点仍落在原位 /
  RAW 导出旋转后 16-bit 线性无精度损失 / **release 变体跑一次性能基线**（M-2/T5 仍未闭环）。
  **v0.9.7 新增（至今未闭环）**：阶段0 批次A 五项 P0（0x9205 默认不写 / 基线失败不误报 / 能力门控 /
  SessionAlreadyOpen 恢复 / 签名闸门）与批次B 联机自动修图的真机日志验收（按 `ENGINEERING_NOTES.md`
  §31.12–31.13 的 grep 清单）/ 全量 UI 优化（首页 / 滑杆 / 相机页 / 设置）与其后的悬浮遥控快门
  只做过 CI 编译验证，**未真机、未做视觉验收**；模拟器走查已按新版界面适配，2026-12-27 第 24 轮全绿（62 PASS / 0 FAIL / 0 NOTE，见 `Github_CI.md` §1.1）。
  **v0.9.8 新增（至今未闭环）**：自动修图口径（§31.14）与相机自动化补强（记账活过循环重启 / 全卡轮询 /
  RAW+JPEG 配对 / 方向核对 / EXIF 回写 / 挑片芯片）的真机验收，按 `ENGINEERING_NOTES.md` §31.14 的 grep 清单；
  设置页「详细调试日志」默认开，真机回传日志时保留。
- **未启动**：P3（NAS Docker 化 Rust 引擎）；端侧模型 P6/P7（`ONDEVICE_MODEL_PLAN.md`）；**批次 J~O（§11，批次 I 已随 v0.10.0 实施）**。

---

## 11. 下一阶段批次计划（2026-12-29 定，**未实施**）

> 来源：`docs/archive/UI_RETRO_AUDIT_2026-12-29.md`（临时审计，不入库）+ 用户 2026-12-29 六项拍板。
> **本节是计划，不是现状。** 每批落地时须把「已实施」状态与验收结论回写本文与 `ENGINEERING_NOTES.md`。
> 通用纪律（每批都适用）：不改相机协议 / P0 逻辑；新参数字段带默认值（旧 JSON / 预设 / 会话可读）；
> 预览与导出同一算子同一参数口径；自动流水线只做保守档且**降级必须标注**（日志 kv + 状态文案），不静默；
> **CI 是唯一编译器**，每批提交前跑 `ENGINEERING_NOTES.md` §1.6 的五条静态闸门，推送后以 CI 为准。

### 11.0 排序与依赖

| 批次 | 内容 | 依赖 | 风险 |
|---|---|---|---|
| **I** | 菜单重梳 | 无 | 纯 UI 重组，零引擎风险 |
| **J** | 联机预览 | I（面板复用） | 缓存策略；下载期取景阻塞；**演示网关不跑真管线 ⇒ CI 无法验证** |
| **K** | 中性灰重建 | 无 | 8-bit 断层；须保住逐位等价护栏 |
| **L** | 身材重做 | 姿态模型入包 | 第 4 个模型耗时/内存；失效须整套降级 |
| **M** | 背景 | K（蒙版分辨率） | 邻域图层是架构改动 |
| **N** | Snapseed 三项 | I（工具页入口） | 纹理合成耗时；手势冲突 |
| **O** | 堆栈重编辑 + 透视/展开 | N | **架构改动最大** |

排序理由：I 感知最强且零引擎风险；J 是用户明确要的联机预览；K 是用户明确要的中性灰；
L / M 按模型与架构依赖；N / O 改动面最大放最后。

### 11.1 批次 I：菜单重梳 —— **已随 v0.10.0 发布（CI 全绿），未真机**

- **目标**：AI精修 拆二级 chip 行、滤镜消除三重名并按 `PresetCategory` 分组、
  消除同参双滑杆、**修作用域 chip 在 Deck 收起态消失**、清理死代码与死参数。
- **实际改动文件**（10 个）：
  | 文件 | 改动 |
  |---|---|
  | `core/edit/RetouchState.kt` | 删 `BodyPartBeautyParams`（13 字段，仅 `eyeEnlarge` 生效）与 `RetouchSwitches`（7 开关**零读取**）两个死类 + 7 个顶层占位字段；`wiredEyeEnlarge` 合并量删除，`hasWiredLiquify` 直读 `eyeEnlarge` |
  | `core/edit/preset/Presets.kt` | 清掉 9 处 `bodyParts=` / 9 处 `switches=` / 10 处死字段赋值（54 套预设数量与分类分布不变） |
  | `core/edit/retouch/Beauty.kt` | `eyeAmt` 改读 `params.eyeEnlarge` |
  | `core/edit/EditLerp.kt` | 强度环回退去掉 `bodyParts` 一行 |
  | `core/edit/SessionPersistence.kt` | `SessionRecord` 加 `eraseRadius`（带默认值） |
  | `ui/editor/ParamPanel.kt` | 新增 `AiTab` 枚举 + `PanelSelection.aiTab`；`ParamSubBar` 加 AI精修 二级行；`AiRetouchParams` 拆 5 页；`PresetTab` 改名；风格预设按 6 类分组；高级层 4 处重复滑杆改说明；`ToolsParams` 两半径拆状态 |
  | `ui/editor/EditorScreen.kt` | 收起态保留作用域行（**安全约束缺陷修复**）；删 `EditorTopBar` 两个未用形参；`eraseRadius` 接线 |
  | `ui/editor/Rail.kt` | 删 3 个零引用图标（`User` / `Sun` / `Curve`）；标签改读 `EditorCategory.label`（消除重复硬编码） |
  | `ui/components/GlassChipRow.kt` | 删 `singleRow` 死分支与形参 + 5 个随之无用的 import |
  | `MainActivity.kt` | `eraseRadius` 状态 + 复位 / 存档 / 恢复 / 回调接线 |
- **算法与参数**：纯 UI 重组 + 死代码清理，**无新算子**。
  **控件计数与重构前逐项一致**（AI精修 页 21 滑杆 / 2 开关 / 3 chip 行 / 3 按钮 / 11 Hint / 9 组标题），
  滑杆调用点全文件 70 → 66（删掉的 4 只是重复项）。
- **与原计划的偏差（两处，均已在代码注释里说明理由）**：
  1. **AI精修 只做 5 个二级页，不是 6 个** —— 「背景」页**故意不做**：背景算子属批次 M，
     当前一个都不存在，给一个只有说明的空页等于给一个点进去什么都没有的入口
     （与「宁可不给，不给假的」相悖）。`AiTab` 里也没有 `Background` 项，批次 M 落地时再补。
  2. **预设分组让「风格预设」页变高了** —— 原 54 张 / 3 列 = 18 行；现 19 行网格 + 6 个组标题 ≈ 25 行。
     换来的是 6 个地标（平铺时找「黑白」只能逐张扫）。若真机反馈「滚动变累」，
     正确下一步是把组标题改成**分类筛选 chip**，而不是回退平铺。
- **验收判据（本地已核对，CI 已全绿，真机待跑）**：
  | # | 判据 | 状态 |
  |---|---|---|
  | ① | 打开编辑器默认落在 AI精修 → 肤质 | ✅ `PanelSelection.aiTab` 默认 `AiTab.Skin` |
  | ② | AI精修 二级 chip 行恰 5 项且钉在滚动外 | ✅ `ParamSubBar` 走 `inline = true`，由 deck-top 的 `horizontalScroll` 承载 |
  | ③ | 每页滑杆 ≤ 9 条 | ✅ 肤质 5 / 面部 9 / 身材 3 / 妆容 2 / 追色 1（+ 顶部一键强度 1） |
  | ④ | 滤镜三个 tab 文案为「风格预设 / LUT 滤镜 / 我的预设」 | ✅ |
  | ⑤ | 风格预设按 6 类分组 | ✅ 风格 12 / 人像 9 / 风景 12 / 食物 5 / 黑白 6 / 电影 10；自定义预设不再重复出现（在「我的预设」页） |
  | ⑥ | 同参双滑杆清零 | ✅ 删 4 只（锐化强度 / 清晰度 / 暗角强度 / 颗粒强度）；`nrLuminance`+`nrColor` 的平铺/高级并存**保留**并加了「同一组参数」说明；工具页两半径已拆成 `inpaintRadius` / `eraseRadius` |
  | ⑦ | **Deck 收起态下作用域 chip 仍在** | ✅ 收起态改为渲染「展开钮 + 作用域行 + 二级 chips」 |
  | ⑧ | 死代码/死字段清零且旧 JSON 读入不崩 | ✅ 全仓零残留；`EditSnapshotJson` / `CustomPresets` 均 `ignoreUnknownKeys = true`，测试零引用被删字段 |
  | ⑨ | 走查脚本断言同步 | ✅ AI 段改为逐二级 chip 断言（删掉 30 次滚动逻辑）；滤镜 tab / 预设分组 / 预设卡片定位（电影类移到末位）已改 |
  | ⑩ | 本地静态闸门 | ✅ `kotlin_gates.py --root app/src`：`unbalanced=0, import_issues=0, arity_issues=0, ce_issues=0` |
| ⑪ | 云端 CI | ✅ 批次 I 首推 `58a1b36` 红（run `52557700467`：`MainActivity.kt:1586` 未解析 `onEraseRadiusChange`，本地静态闸门查不出名字解析）→ `bd777ef` 补 `EditorScreen` 形参后 `52558964176` 全绿 → 随 PR #5 移植与 v0.10.0 发版 `8fe1522`：main `52886030571`、tag `52891567272` 全绿（576 单测） |
- **⚠️ 未验证边界**：**未真机**、走查脚本改动未在模拟器上跑过（CI 已在 `bd777ef` / `8fe1522` 跑绿，576 单测通过）。
  特别待验：① 拆页后各二级页在 330dp Deck 内的实际高度；② 收起态加了作用域行后 44dp 单行是否仍装得下
  （作用域 9 项 + 二级 chips 需要横滑）；③ 预设分组后「风格预设」页的滚动距离；④ 旧存档（无 `eraseRadius` 键）恢复。
- **风险与降级**：AI精修 拆页会打断肌肉记忆 —— 二级 chip 行钉在滚动外缓解；
  `PanelSelection` 加字段漏改 `copy` = 编译错（CI 拦）；删死字段的兼容性靠 `ignoreUnknownKeys`
  （已核）；单页出问题可单独回退该页布局。

### 11.2 批次 J：联机预览（代理图 + 参数记录）

- **目标**：摄影师在拍摄现场能**看见修后效果**并**改参数**，而不是只看到机身原图 + 一行文字。
- **改动文件**：`camera/CameraBatch.kt`（保留代理图 + 产出 `ShotRecord`，不再导出即弃）、
  `ui/camera/CameraController.kt`（`processNewPhotoLocked` 落盘代理图与记录 / 补真实进度回调 /
  修 `refreshPhotos()` 无调用点）、`ui/camera/CameraSessionPane.kt`（出片参数区 / 效果预览 /
  胶片条改修后图 / 进度条）、`camera/gateway/SimCameraGateway.kt`（**扩展跑真分析+渲染**）、
  `camera/AutoRetouchAnalyzer.kt`（`Outcome` 已有全部字段，需确保进 `ShotRecord`）。
- **算法与参数**：
  - 代理图：≤1024 长边，与 `AutoRetouchAnalyzer` 的 `PROXY_LONG_EDGE` 同口径（避免二次分析）；
  - `ShotRecord` 至少含：预设 id / 实际 `EditParams` / `RetouchState` / 蒙版 / landmarks /
    场景标签 / 降级原因 / `analyzeMs` / 导出 Uri；
  - 会话内参数面板：预设 + 强度 + 自动精修开关 + 白平衡档 + 预设自适应（现在只在设置页）；
  - 缓存：会话级环形缓冲（建议 12 张 LRU），**缓存键用 `handle + 文件名 + 大小 + mtime`**，
    **不得用 `Bitmap` 实例身份**（`ENGINEERING_NOTES.md` §3.5）。
- **验收判据**：① 拍完一张后会话页显示**修后代理图**（与原图不同）；② 长按/点按可看原图与前后对比；
  ③ 胶片条缩略图是修后图，且「已精修 / 仅调色+原因」与「已出片」同屏；④ 改参数后已拍照片能重渲；
  ⑤ 进度条显示四阶段（下载/分析/渲染/导出）+ 字节进度 + 可取消；⑥ **演示网关跑真管线后
  走查脚本能断言「修后图 ≠ 原图」与「参数记录含降级原因」**；⑦ 断开/离开页面时缓存清空、无泄漏。
- **风险与降级**：① **单条 USB 会话 + 一把 Mutex**（`CameraSession.kt:64`）让下载期间取景/状态/缩略图全阻塞 ——
  须评估分片让锁或明示降级；② `maxPerRound = 3`（`TetherProcessor.kt:49`）连拍积压；③ 离开相机页 = 释放会话 + 取消批量，
  页面无提示；④ 代理图内存（12 × 1024² ≈ 48MB）须进内存预算；⑤ **演示网关不跑真管线 ⇒ 改造在 CI 无法验证**，
  这是本批的前置条件而非可选项。

### 11.3 批次 K：中性灰重建

- **目标**：把「中性灰磨皮」从名字变成实现 —— 真高低频分离 + 观察层 dodge&burn + 「保留纹理」滑杆。
- **改动文件**：`core/edit/retouch/NeutralGray.kt`（**只换 `applyFull:79-103` 的内核**，分带 halo 骨架原样复用）、
  `core/edit/RetouchState.kt`（`NeutralGrayParams` 加「保留纹理」字段，带默认值）、
  `ui/editor/ParamPanel.kt`（肤质页加滑杆）、`core/edit/EditLerp.kt`（强度环回退新字段）、
  单测 `NeutralGrayTest` / `RetouchLayerTest`。
- **算法与参数**：
  - 低频层 = 高斯/双边（**不是盒式**）模糊；高频层 = 原图 − 低频，**全强度保留**；
  - 瑕疵只在低频层上抹除 ⇒ 毛孔与细纹（高频）不随强度丢失；
  - 观察层 dodge&burn：对低频层做局部亮度重塑（亮部压暗 / 暗部提亮），强度保守；
  - 「保留纹理」滑杆 0..1 控制高频层回加比例；强度 0 = 逐像素不变；`mask == null` = 不执行。
- **验收判据**：① 强磨皮下毛孔纹理**可见保留**（须有合成纹理测试，不只是「方差下降」）；
  ② 边缘不糊（现有 `preservesHardEdge` 保持绿）；③ **`NeutralGrayTest.bandedMatchesFullFrame` 与
  `RetouchLayerTest` 逐位等价护栏必须保绿**；④ 强度 0 逐像素不变；⑤ 预览/导出同一算子同一参数；
  ⑥ 8-bit 下强磨皮无明显断层（或补抖动）。
- **风险与降级**：8-bit sRGB 运算在强磨皮后有断层风险（`DetailPass.kt:22-29` 已为阈值判据辩护过 8-bit）；
  高斯/双边比盒式贵，须重新核 33MP 的内存与耗时账；换内核会改像素，必须保住逐位等价护栏；
  降级：整批可关（新算子强度 0 = 回到现有实现）。

### 11.4 批次 L：身材重做（引入姿态模型）

- **目标**：用 BlazePose lite 的 33 点替换轮廓法的三处近似（腰线写死 bbox 52–54%、手臂与躯干不分、拉腿整段下半身一起拉）。
- **改动文件**：`app/src/main/assets/models/`（新模型入包）、`core/ml/`（新增 `PoseLandmarkModel` /
  `LiteRtPoseLandmarkModel` / `MlPoseProvider`，**照抄 `MlLandmarkProvider` 的既有模式**）、
  `core/edit/retouch/BodyShaping.kt`（`analyze` 改用姿态锚点）、`core/edit/RetouchState.kt`
  （新增肩颈 / 斜方肌字段，带默认值）、`ui/editor/ParamPanel.kt`（身材页）、`NOTICE`（第 6 条）、
  单测 `BodyShapingTest`。
- **算法与参数**：
  - **模型引入必须按批次 F（M2）口径**：官方源下载 → SHA-256 → 本地实测张量契约（输入/输出形状、归一化）→
    登记 `NOTICE`；**不凭记忆入包**。体积与延迟是公开资料量级（~2.7MB 级），须实测。
  - 瘦腰定位到真实腰线（髋/腰锚点）；瘦臂按臂段形变（不再误缩躯干）；拉腿只拉小腿段（膝→踝）；
  - 新增肩颈 / 斜方肌；位移仍按人体宽度封顶，背景保护检查沿用 `backgroundComplexity`。
  - 姿态失效（遮挡 / 多人 / 半身照）⇒ **整套降级回轮廓法**并标注原因，不半残。
- **验收判据**：① 坐姿 / 弯腰 / 半身照样本上腰线落点正确；② 瘦臂不再改变躯干轮廓；
  ③ 拉腿只影响小腿段且背景直线不弯；④ 姿态不可用时降级回轮廓法且状态行标注；⑤ 强度 0 逐像素不变；
  ⑥ 包体增量实测 ≤ 3MB；⑦ 模型中心可见第 4 个模型的状态/耗时/OOM 计数。
- **风险与降级**：第 4 个模型叠加推理耗时/内存；多人场景姿态关键点不可靠；ROI 裁剪与帧变换要复制一份批次 F 管线；
  降级：姿态模型整批可关（开关关闭 = 回到现有轮廓法，逐位不变）。

### 11.5 批次 M：背景（端侧非生成式）

- **目标**：背景虚化 / 换纯色底 / 背景清理 / 背景增强调色。**不追生成式换背景与换天空。**
- **改动文件**：`core/edit/ObjectLayers.kt`（**新增邻域型图层类型**）、
  `core/edit/retouch/`（新增背景算子）、`core/edit/RetouchState.kt`（背景字段，带默认值）、
  `ui/editor/ParamPanel.kt`（AI精修 → 背景页）、单测。
- **算法与参数**（详见 `ONDEVICE_MODEL_PLAN.md` §6）：
  - 背景增强调色：复用 `ObjectScope.Background`，扩展专属算子（去噪/提亮/降饱和/压暗）—— 零新模型；
  - 人像抠图虚化：人物蒙版外做模糊 + 边缘羽化 —— 零新模型，**需邻域型图层**；
  - 换纯色底：人物蒙版 + 羽化 + 纯色填充 —— 零新模型，**需先解决 256² 蒙版分辨率**；
  - 背景清理：低频阴影校正 + 高频异常检测，复用 `AutoBlemish`（`SkinEnhance.kt:103`）的残差思路；
  - **自动出片恒关**（同液化 / 修形 / 瘦身 / 轻妆口径）。
- **验收判据**：① 四项算子强度 0 逐像素不变；② 蒙版不可用时不执行并标注；③ **邻域型图层与
  「细节/暗角/颗粒整幅专属」的边界写清**（邻域图层只允许模糊类算子）；④ 换纯色底在 7008px 导出下
  主体边缘无明显白边（或如实标注分辨率限制）；⑤ 自动流水线恒关 + 日志 kv 标注；⑥ 背景直线不被虚化拉弯。
- **风险与降级**：**邻域型图层是架构改动**（`ObjectLayers.kt:296` 的 `withoutWholeImageStages` 从结构上
  禁止邻域算子进层）；256² 蒙版精度不足（7008px 下每 texel ≈27px）；虚化/换底是不可逆观感决策，
  误执行会毁掉整组照片；降级：逐项可关，整批可停在「背景增强调色」这一项。

### 11.6 批次 N：Snapseed 三项（修复画笔 / 局部控制点 / 局部调整画笔）

- **目标**：把「手动局部」从「单击落点 + 纯色圆盘」升级到 Snapseed 的 Brush / Selective / Healing 水平。
- **改动文件**：`core/edit/retouch/Inpaint.kt`（**替换外环均值填纯色圆盘**为邻域纹理合成）、
  `core/edit/Mask.kt`（径向渐变蒙版）、`core/edit/ObjectLayers.kt`（控制点层）、
  `ui/editor/ParamPanel.kt`（工具页）、`ui/editor/EditorScreen.kt`（手势：画笔模式与缩放平移的冲突）、
  单测。
- **算法与参数**：
  - 修复画笔：涂抹式（不是单击落点）+ 邻域纹理合成（**至少做到「低频色回填 + 高频纹理移植」**，
    替换现在的单一均值填色）；画笔大小与羽化可调；可擦回；
  - 局部控制点：任意位置加控制点 + 半径 + 逐点独立参数；实现上复用 `ObjectLayer` + 径向渐变 `RasterMask`；
  - 局部调整画笔：加亮 / 加深 / 饱和 / 色温四类，作用在画笔蒙版上（现有 `RasterMask` / `MaxMask` 机制可复用，
    但目前只接了皮肤蒙版）。
- **验收判据**：① 修复画笔在有纹理的皮肤上不留下纯色圆盘；② 跨边缘涂抹不产生明显错位；
  ③ 控制点可加 / 可删 / 可调半径 / 可逐点设不同参数；④ 局部画笔四类效果可见且强度 0 不变；
  ⑤ 画笔模式下双指仍可缩放平移（单指恒为涂抹）；⑥ 自动出片恒关。
- **风险与降级**：纹理合成端侧耗时（全幅 33MP 须限定在包围盒内）；画笔与现有皮肤画笔 / 祛瑕落点的手势冲突
  （`EditorScreen.kt:2599` 的单一手势状态机须扩展）；降级：三项各自可关，最差退回现有单击祛瑕。

### 11.7 批次 O：堆栈重编辑 + 透视 / 展开

- **目标**：Snapseed 式的「每一步都能回来重调」+ 几何校正。
- **改动文件**：`core/edit/EditModel.kt`（**`EditHistory` 从快照栈改为可重入编辑**）、
  `core/edit/EditSnapshotJson.kt`、`core/edit/SessionPersistence.kt`、
  `core/edit/EditRotation.kt` / `EditCrop.kt`（透视 / 自由旋转）、`ui/editor/EditorScreen.kt`（历史面板）、
  单测。
- **算法与参数**：
  - 堆栈重编辑：现状 `EditHistory` 是**快照栈 + `seekTo`**，改中间步会截断后续。
    需改为 op 序列或差异重放（改中间步后重放后续 op）；
  - 透视：单应变换（homography），在 pristine 空间定义，与现有旋转 / 裁剪解耦；
  - 自由旋转：任意角度（现状只有 90° 步进），须重算裁剪窗口；
  - **展开（Expand）需 outpainting，端侧做不到** ⇒ 如实降级为「留白」或「边缘镜像延伸」，
    **或直接不做** —— 不许假装能做。
- **验收判据**：① 改历史中间某一步后，后续步骤仍保留并重放；② 撤销/重做/丝带跳转语义不变；
  ③ 会话持久化 round-trip 仍绿；④ 透视与自由旋转不破坏裁剪与蒙版坐标；
  ⑤ **展开的降级口径如实标注**（或明确不做）。
- **风险与降级**：**本批架构改动最大** —— `EditHistory` 是编辑器的核心，
  `EditSnapshot` / `exportTimeline` / `importTimeline` / 会话恢复 / 强度环回退全部依赖它；
  降级：堆栈重编辑可单独回退到快照栈（只保留透视 / 旋转）。

### 11.8 明确不追（口径已定）

生成式修复 / 生成式换背景 / 换天空 / 闭眼修复 / 牙齿再生 / 完整妆容 / 排版交付 / FTP 兜底通道 /
NAS 后台引擎（P3）/ 端侧模型 P6/P7 的其余项（M1/M4/M6/M7）。
理由统一：端侧算力边界 + 「全端侧、离线、免费、16-bit RAW」的差异化定位（见 §2.2 与
`docs/archive/UI_RETRO_AUDIT_2026-12-29.md` §1.3）。
