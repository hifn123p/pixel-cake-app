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

> **已发布**：`v0.11.0`（`versionCode 38`，tag @ `b329ff0`，main CI `53251080830` / tag CI `53251533753` 全绿、Release 页已挂 `pixelcake-v0.11.0-release.apk`；上一已发布 `v0.10.0` / 37）。发版四者对齐规则见 `ENGINEERING_NOTES.md` §5.2。
> 版本号一律现查：`grep versionName app/build.gradle.kts`、`git describe --tags`。
>
> **v0.11.0 内容（本轮整改）**：按 2027-01-01 最终审计结论全量修复确定性 UI/状态/走查护栏/许可/CI 问题，并落地联机修后代理图预览与参数记录：
> ① 编辑器：`photoBottomPx` 单测量源、画布工具切分类自动退出、横拖支持人像参数且可见当前目标/无目标提示、祛瑕点每点独立半径 + 支持连续涂抹、笔迹工具内独立撤销（不改动主撤销契约）、一键精修 Auto 真实跑分档分类（儿童不修形真生效）、拉腿降级原因透传并优先展示；无皮肤蒙版不执行磨皮/美白/祛痘（不再回退 FullMask 误磨全图）；滑杆长按归零、极值步进钮真禁用、开关行整行可点。
> ② 联机拍摄：修后代理图落盘（`filesDir/camera_previews`）+ 参数快照记录 + 按住缩略图看机身原图对比 + 胶片条修后预览优先与「精修预览」角标；会话页直接可调 AI 精修/白平衡氛围档/预设自适应三个出片开关；批量数值进度条 + 取消按钮；演示网关跑真实 sRGB 渲染管线供走查验证修后预览。
> ③ 工程与合规：走查断言全面对齐当前文案、加完成标记防假绿；`raw_bridge.cpp` C++ 异常捕获；导出原解码位图回收；ML 模型换图复位 OOM 禁用；`NOTICE` 与 LibRaw CDDL-1.0 全文打包进 APK 并在关于页离线可读；CI 普通 main push 不再跑签名 Release、纯文档改动不触发构建、停止 `ci-log` 机器人推 main、新增 tag 与 versionName 一致性闸、静态闸门脚本入库 `scripts/kotlin_gates.py`；备份规则只 include 具体配置文件。
> 单测：**584**（较 v0.10.0 的 576 净增 8 个：笔迹撤销 6 + 参数摘要 2，均以 CI 实际运行数为准）。
> **真机 USB 链路仍待验证** —— 见 `ENGINEERING_NOTES.md` §31。
>
> | 阶段 | 状态 | 说明 |
> |---|---|---|
> | M0a / M0b / P1a / P1b / P1+ | 已完成 | 最小编辑链路 → LibRaw 全量 RAW + 人像算子 → LiteRT 端侧模型（分割 / 人脸框 / 478 点关键点） |
> | P2 相机直连 | 传输与批量已完成，**真机待验** | USB PTP 传输 / 批量预设 / 全屏取景页 + 联机自动修图 MVP（§31） |
> | 调色批次 1~5 | 已完成 | 参数体系 81 项 + 对象作用域图层（8 作用域），见 `TONING_DESIGN.md` / `OBJECT_TONE_DESIGN.md` |
> | UI 3.0 / 3.1 | 已完成 | 设计参考 `UI3.1.html`（v0.9.7 UI 优化之后以代码为准）；真机逐屏视觉验收仍在进行 |
> | P3 NAS 后台引擎 | 未启动 | Docker 化 Rust 引擎 + 任务队列 |
> | 端侧模型 P6/P7 | 规划中 | 见 `ONDEVICE_MODEL_PLAN.md` |
> | **审计整改 R1~R5（2027-01-01 定）** | **已实施，CI 分批通过** | 编辑器确定性缺陷 / 无蒙版口径与原生合规 / 联机预览与现场参数 / 走查与滑杆护栏 / 文档清理，见 §11 |
> | **后续能力路线 F1~F6（规划）** | **未启动** | 频率分离磨皮 / 局部调整与几何 / 修复画笔 / 身材姿态 / 背景非生成式 / 高位深导出，见 §11.5 |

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
| 皮肤磨皮（当前为表面模糊近似，频率分离属路线 F1）/ 美型液化 / 祛瑕 / 追色 | | ✅ | | |
| 对象作用域图层（8 个 ML 语义槽位）+ 皮肤画笔蒙版（CPU `RasterMask`；局部调色控制点/画笔属路线 F2） | | ✅ | | |
| 内置人像预设（**54 套**：参数栈，按分类组织） | | ✅ | | |
| A7C2 直连（USB PTP 拉图 + 批量套预设导出） | | | ✅ | |
| 边拍边看修后效果（实时取景 + 悬浮遥控快门 + v0.11.0 修后代理图预览/参数快照；USB 真机链路待验） | | | ⚠ 真机待验 | |
| 联机自动修图（系留 / 批量出片：人脸 + 关键点 + 皮肤分割 → 保守磨皮/美白/祛痘 + 预设追色 + 曝光 / 白平衡修正；自动修形恒关；降级标注原因） | | | ⚠ 真机待验 | |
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
  > **「不做生成式」不等于「不做背景」**：用户 2026-12-29 拍板 —— **背景要做，但只做端侧非生成式**（虚化 / 换纯色底 / 背景清理 / 背景增强调色）。
  > **当前进度**：背景能力**尚未实施**（256² 蒙版精度与邻域图层架构门槛未过，列入 `DEV_PLAN.md` §11.5 路线 F5，验收达标后才上菜单）。
  > 方案见 `ONDEVICE_MODEL_PLAN.md` §6，路线见本文 §11.5（F5）。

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
├── session/SessionStore.kt                 # 活动会话一次性凭据（v0.7.2 进程死亡恢复，独立于 AppSettings）
│   └── ProjectArchive.kt                  # 多项目最近档案（按 srcUri 归档，最多 6 条，commit 落盘）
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
| LibRaw 静态链接合规（LGPL-2.1/CDDL-1.0） | P1b | 低 | 已收口：按 **CDDL-1.0** 分支使用（仓库根 `NOTICE` 第 1 条），CDDL 允许静态链接，不触发 LGPL relink；`assets/NOTICE`、`assets/LICENSE.CDDL` 随包保留归因与许可全文（审查台账 F10，子模块 pin `dde798dd`/`eb98e432`） |

---

## 9. 文档索引（只列现行文档）

> 三层体系：`docs/*_DESIGN.md`（**设计决策**，随仓库走）→ `docs/ENGINEERING_NOTES.md`（**工程纪律**）
> → 代码 KDoc（**实现细节**）。
> **文档政策（2026-11-07）**：`docs/` 只保留当前技术路线与设计。历史设计（阶段稿 / UI2.0 备选 /
> 审计快照）已移入本地 `docs/archive/`（`.gitignore` 屏蔽）；阶段性审计稿不入库（结论直接沉淀进现行文档）；入库过的历史设计原件可
> `git show v0.6.4:docs/<文件名>` 取回，溯源表见 `docs/archive/README.md`。
> ⚠️ 本地工作记忆（`.workbuddy/memory/`）与 `docs/archive/` 都不入库 ——
> 任何需要长期留存的结论都必须落进下表里的入库文档。

| 文档 | 作用 | 何时读 |
|---|---|---|
| [`DEV_PLAN.md`](DEV_PLAN.md) | **本文**：唯一有效计划 | 想了解「要做什么、做到哪了」 |
| [`ENGINEERING_NOTES.md`](ENGINEERING_NOTES.md) | **工程纪律**：仓库与协作约定（CI 是唯一编译器）、Compose 布局陷阱、渲染/并发纪律、构建与发版、相机直连（§31）；§7 起历史台账已归档 | **动代码之前必读** |
| [`UI3.1.html`](UI3.1.html) | **UI 3.1 布局与层级修订稿（设计参考）**：逐屏重做后的布局 / 层级 / token（含相机全屏取景页）；v0.9.7 UI 优化之后以代码为准，已知差异见其文首「v0.9.7 UI 优化修订」 | **改 UI 前先看这份** |
| [`UI_DESIGN.md`](UI_DESIGN.md) | UI 规范与**编号锚点**：§1 竞品基线 / §2 设计语言五支柱 / §5 动效 / §6 无障碍 / §8 设计决策点 / §9 静态预览 / §10 已知偏离（含 §10.1 2026-12-29 新登记）；**§4.5 菜单重梳（含 R1/R4 整改）+ §4.6 联机拍摄布局（批次 J 修后预览已落地，真机待验）**；§4.0.x 修正表的**编号**被代码 KDoc 引用（数值已由 UI3.1 接管） | 查一个被 KDoc 引用的规范条目时；改菜单或联机布局前 |
| [`TONING_DESIGN.md`](TONING_DESIGN.md) | 调色参数体系：参数全表 / 管线顺序 / 批次 1~4 落地记录 | 改 tonal 参数或管线顺序时 |
| [`OBJECT_TONE_DESIGN.md`](OBJECT_TONE_DESIGN.md) | 对象作用域调色（批次 5）：作用域全表 / 数据模型 / 单趟逐层 lerp / 哪些参数不能进层 / 验收方式 | 改对象图层或蒙版作用域时 |
| [`ONDEVICE_MODEL_PLAN.md`](ONDEVICE_MODEL_PLAN.md) | 端侧模型规划：P6/P7 候选模型表 + 体积延迟预算 + 接入架构；**M8 姿态估计（2026-12-29 新增）+ M5 景深提前 + §6 背景能力（端侧非生成式）** | 接入新端侧模型时；做背景能力前 |
| [`Github_CI.md`](Github_CI.md) | **CI 现状与判据**：两条工作流、发版闭环、推送前静态闸门、网络记录、遗留 | 想知道上一次 CI 红/绿与原因 |
| `ENGINEERING_NOTES.md` §31 | 相机直连全屏取景页（v0.9.7）：分层、传输层加固、取景与遥控快门、验证边界；§31.12–31.13：阶段0 P0 修复与联机自动 AI 修图流水线 MVP；§31.14–31.16：批次 C/D 自动化与详细日志、差距全量修复 D–H | 改相机 / USB / PTP / AI 修图代码之前 |
| `docs/archive/` | **本地历史存档（不入库）**：`PLAN.md` 等最早规划 + `PHASE_DESIGN_HISTORY.md`（KDoc 编号 `F01~F24`/`R01~R10`/`D01~D10` 溯源处）+ `UI2.0.html` + `UI3.0.html`（v0.9.8 起归档，`git show v0.9.7:docs/UI3.0.html` 可取回）+ 两份外部审计报告 + 旧 UI 审计报告 / 旧版文档快照 + 旧走查证据 | 追历史决策时（取回命令见其 `README.md`）。⚠️ `PHASE_DESIGN_HISTORY.md`（代码注释中的 `F01~F24` 编号出处）原件可用 `git show v0.6.4:docs/PHASE_DESIGN_HISTORY.md` 取回；本机 `docs/archive/` 不入库、内容以入库文档为准 |

## 10. 当前版本与待验收

- **已发布版本**：`v0.11.0`（`versionCode = 38`，tag @ `b329ff0`，Release 页已挂 `pixelcake-v0.11.0-release.apk` 36,211,022 字节；main CI `53251080830` / tag CI `53251533753` 全绿）。**发版四者必须同时改**：`build.gradle.kts` 的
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
- **未启动（路线规划）**：P3（NAS Docker 化 Rust 引擎）；端侧模型 P6/P7（`ONDEVICE_MODEL_PLAN.md`）；后续能力路线 **F1~F6（§11.5，需先定义样片、质量指标与性能预算再立项）**。

---

## 11. 批次状态与后续能力路线（2027-01-01 全量重整）

> 本节为唯一现行批次台账。2026-12-29 的批次 I~O 原始规划已归档或被替代：批次 I（菜单重梳）已随 v0.10.0 发布；
> 联机预览（原批次 J）与确定性缺陷整改已在 v0.11.0 落地（§11.1）；其余算法/模型/架构类增强属于**后续能力路线 F1~F6**（§11.5），
> 按最终审计要求先定义样片、质量指标与性能预算后再立项，**未实施不写成已落地**。

### 11.1 2027-01-01 审计整改（R1~R5）—— **已实施，分批次 CI**

| 批次 | 范围 | 落地要点 | 验证 |
|---|---|---|---|
| **R1 编辑器确定性缺陷与笔迹撤销** | 编辑器状态、手势、一键分档、降级透传 | `photoBottomPx` 删整屏列 `onSizeChanged` 残留只留把手单源；切 Rail 自动退出画布工具并在读数带常驻工具模式提示；`ParamAdjust` 放开 RetouchState 写回（磨皮/美白/祛痘/瘦脸/大眼可照片横拖），画布动态无障碍说明 + 无目标/工具态横拖提示；祛痘擦回保留主撤销栈（本就在 `retouch.blemishExclusions`），皮肤画笔与祛瑕点提供工具内独立「撤销上一笔 / 重做」（`ToolStrokeUndo`）；祛瑕点升级 `InpaintSpot(nx, ny, rNorm)` 每点独立半径并支持拖动连续涂抹；一键精修 Auto 真调 `PersonProfile.resolve`（人脸占比+肤色统计）并显示判定档位；`RetouchLayer`→`EditEngine`→预览链路接 `notesOut` 透传拉腿降级原因并在读数带优先于常驻自动蒙版提示展示 | CI 绿（commit `11342a1`）；`ToolStrokeUndoTest` 6 例通过 |
| **R2 口径统一、原生安全、许可与 CI** | 磨皮蒙版口径 / native 护栏 / 内存回收 / ML OOM / 许可 / 备份规则 / CI | 编辑器 `RetouchScale.skinMask` / `editorSkinMask` 无蒙版返回 `null` 不再回退 `FullMask`（无皮肤蒙版不磨皮/美白/祛痘，文案明示；`skinMask` 预设缩略图显式传 `FullMask` 不受影响）；`raw_bridge.cpp` `openLinear` 包 `try/catch` 防 C++ 异常穿 JNI SIGABRT；sRGB 导出 `finally` 回收原始 `decoded.bitmap`（消除旋转/裁剪多留一张 33MP 位图）；人脸/关键点 `invalidate()` 复位 `disabled`；LibRaw 统一按 CDDL-1.0 分支写明源码获取地址，LUT 统一为自研（1834b49），补列 FaceMesh V2 许可，`assets/NOTICE` + `assets/LICENSE.CDDL` 进包并在关于页可离线弹窗阅读；备份规则只 include `pixelcake_settings.xml` + `custom_presets.json`（修掉 `data_extraction_rules.xml` 根级 `<exclude>` 错位）；CI：普通 main push 跳过 `Signed Release`、docs/README 走 `paths-ignore`、tag 不 cancel、删除 `ci-log` 推 main 改为写 Step Summary、静态闸门入库 `scripts/kotlin_gates.py` 进 CI、tag 与 versionName 一致性校验、`setup-android-toolchain` 幂等安装 | CI 绿（commit `61f302a`）；`RetouchScaleTest` 改新口径通过；`Signed Release` 在普通 main push 正确 skipped |
| **R3 联机修后预览与现场控制** | 联机代理图、参数记录、前后对比、现场开关、进度/取消 | 新增 `CameraPreviewStore`（存 `filesDir/camera_previews`，长边 ≤1440 修后 JPEG + 原图 JPEG + `index.json` 参数快照记录，上限 300 条，不受 cache 1 小时清理影响）；`CameraBatch.export` 落代理图，`ItemResult` 增加 `proxyPath`/`originalPath`/`paramSummary`；`CameraController` 维护 `retouchedThumbs`、`LastShot` 带 `retouched`/`originalForCompare`/`paramSummary`，重连恢复落盘索引；`LastShotCard` 默认显示修后代理图、按住缩略图看机身原图对比、显示参数读数、状态/参数可展开；胶片条优先显示修后图并加「精修预览」角标；会话页新增「现场出片参数」三开关直写 `AppSettings`；手动批量接数值进度与 `LinearProgressIndicator`，自动出片接阶段进度与取消；`SimCameraGateway.batch` 改跑真实 `EditEngine.renderIntoSrgb` 生成修后代理图（不写相册）；相机批量 JPEG 质量读取设置值 | CI 绿（commit `8dfe591`）；`CameraPreviewSummaryTest` 2 例通过 |
| **R4 走查护栏与交互手感** | 走查脚本与 workflow、开关/滑杆/设置页 | 脚本：`AI BASELINE SYNC` 对齐「应用基准到当前照片 / 后续出片同步」、`MY PRESETS TAB` 精确断言「存为预设 + 导入」、`DIAL DRAG` 改向上回滚找环 + 相对角切向手势断言单调增减、`visible_node` 加屏幕 x 范围过滤、AI 二级 chip 横向溢出横滑查找、胶片查找兼容失败态后缀、一键常驻断言改诚实「页首可见」口径、删假日志项、新增 `CAMERA QUICK PARAMS` / `CAMERA RETOUCHED PREVIEW` / 关于页离线许可可读断言；末尾写 `walkthrough-completed.flag`，`emulator-audit.yml` 缺完成标记判失败；产品：预设强度自适应开关去 `activePresetId != "none"` 限制常驻并换 `ParamSwitchRow`，`ParamSlider` 数值胶囊长按归零 + 定宽 + `±` 到限真禁用；设置页补「导出长边」行、「默认导出格式 / 主题模式」与重置弹窗 15 项对齐、「模型中心」挪到「恢复默认」上方且副标题补齐关键点模型 | Android CI 绿（commit `a2714ec`）；**模拟器走查第 5 轮 `53244559666`（@ `5852f5e`）全绿（0 条关键断言失败）**，收敛过程见 `Github_CI.md` §1.1 |

### 11.2 本轮刻意不改的历史契约（已拍板）

- **画笔描迹与手动祛瑕点仍不进主 `EditSnapshot`**（撤销主时间线不跳动），改由工具内独立撤销承接；祛痘擦回因存于 `RetouchState` 本就随主撤销回退，同时也可被工具内撤销管理。
- **相机页「机身原图」与「修后代理图」并存显示**：修后代理图用于现场预览效果，成片仍按设置写入相册或仅生成演示预览；修后代理图代表导出同管线的小尺寸预览，不等同 7008px 原尺寸文件（原尺寸文件在相册）。

### 11.3 与旧批次 I~O 的对应关系

- 批次 I（菜单重梳）：已随 v0.10.0 发布；R1/R4 修正了其中被后续改动影响的开关条件、文档计数与走查断言。
- 批次 J（联机预览）：R3 已落地「代理图 + 参数记录 + 前后对比 + 现场参数 + 进度/取消 + 演示网关真管线」；**USB 单锁下载期取景阻塞与后台批量保活仍属未解决的工程风险**（见 §11.4 与 `ENGINEERING_NOTES.md` §31.18）。
- 批次 K / L / M / N / O：转入 §11.5 后续能力路线 F1~F6，不视为已启动。

### 11.4 工程风险挂账（未实施，需真机或测量支撑）

1. **USB 下载期取景阻塞**：`CameraSession` 单 `io` Mutex 包住整段 RAW 下载（`CameraSession.kt:527`）。不可盲目在单事务传输中释放锁交错取景（会导致 PTP Bulk 流失步）；可行方向是「下载期明确进度提示 + 下载/渲染流水解耦」，需真机验证。
2. **后台批量保活（部分收口）**：批量导出/联机出片仍在页面协程中执行、无前台服务/WorkManager，进程被杀会中断当前正在拉取的一张；但自本批起每次批量收场（完成 / 取消 / 异常）均按 `storeTag` 落盘 `CameraBatchLedgerStore`，重连后可在「出片设置 → 上次批量出片 → 重试未完成」按句柄恢复未成功项，`CameraPreviewStore.Record.exported` 亦已跨会话持久化。真机长批量退后台的 OS 级保活仍待前台服务/WorkManager 验证。
3. **手动 pull 缓存 1 小时清理**：只下载模式拉取的 RAW 在 `cacheDir/camera` 受 `pruneOldFiles` 1 小时清理约束，状态文案需提示或改持久目录（未改）。
4. **JVM 护栏盲区**：`EditEngine` 三个入口直接绑定 `android.graphics.Bitmap` 尚无直接 JVM 单测（建议未来抽 `PixelStore` 接口）；`RetouchLayerTest` 整幅参照只覆盖 4 个老算子；`EditHistory.seekTo` 无直接测试。
5. **一键分档信号范围**：编辑器一键的启发式判档只在 `faceCount == 1` 且信号达强阈值时判出儿童/长辈；多人或未检出人脸时回中性成人档，文案已如实标注。

### 11.5 后续能力路线 F1~F6（未启动，立项前先过门槛）

> 按 2027-01-01 最终审计 §4 要求：**每项先定义样片、质量指标、性能预算与设备覆盖，再决定是否进主线**。不打包塞进 UI 修复批次。

| 路线 | 能力目标 | 立项门槛（样片 / 质量指标 / 性能预算） | 架构前置 |
|---|---|---|---|
| **F1 频率分离磨皮与祛痘重建**（原 K） | 高低频分离 + 独立「保留纹理」滑杆 + 低频明暗均衡（dodge&burn）；祛痘加连通域尺寸过滤 | 样片：20 组不同光线/肤质/年龄人像。质量指标：高频纹理能量保留率 ≥ 阈值、平坦区肤色 ΔE 改善、无 8-bit 断层。性能预算：预览单帧增量 ≤ 80ms（旗舰代理 2048）。保住 `bandedMatchesFullFrame` 逐位等价（参照同步更新） | 现有分带 halo 骨架可复用；图层叠加改到量化前工作域可另评 |
| **F2 局部调整与几何矫正**（原 N/O 局部部分 + 透视） | 局部调色画笔（复用 `RasterMask`）+ 局部控制点（径向 × 亮度相似度蒙版）；任意角度旋转/水平矫正（最大内接矩形）+ 垂直/水平透视矫正 + 白平衡吸管 | 样片：建筑竖直线条/地平线/逆光背光场景。质量指标：透视四角映射与互逆误差 < 1px；控制点外像素逐位不变。性能预算：单应矩阵在预览渲染开销 < 5ms | 纯 Kotlin 几何 + 既有对象图层/蒙版体系，无需新模型，是 F1 之后性价比最高的方向 |
| **F3 修复画笔重建**（已落地纯算法层，待真机盲评） | `Inpaint` 已替换为外环均值 + 边缘 smoothstep 羽化 + `seed` 可复现方向纹理合成，算法层 `MAX_RADIUS=64` 硬上限 | 样片：50 处不同纹理背景（皮肤/毛发/布料/木纹）瑕疵待真机盲评；JVM 单测已钉住平坦区逐位等价、外环零改动、seed 可复现与半径上限。性能预算：单点 r≤64px（≤ 2.3 万像素）处理 ≤ 30ms | 现有逐点 patch 通道已透传 `seed`；`RetouchScale` 与 `MainActivity` 换算同步夹取 `MAX_RADIUS` |
| **F4 身材重做（BlazePose lite）**（原 L） | 引入姿态模型定位真腰线/膝踝拉腿/臂段瘦臂/肩颈，替代写死的 bbox 52% 髋线 | 样片：站姿/坐姿/长裙/抱物/多人 50 张。质量指标：腰线定位偏差降低，失效样片 100% 触发降级不形变。性能预算：单模型推理 ≤ 120ms（GPU 档），包体 +~2.7MB（实测为准）。**全套降级回轮廓法并标注** | 按批次 F 纪律实测官方模型 SHA-256 与张量契约并登记 `NOTICE`；姿态缓存 key 不用 Bitmap 身份 |
| **F5 背景端侧非生成式**（原 M） | 背景增强专属算子与羽化 + 抠图 bokeh 虚化 + 换纯色底（先过发丝边缘关）+ 低频祛褶皱 | 样片：发丝/镜框/逆光人像 30 张 + 棚拍褶皱背景 20 张。质量指标：发丝边缘白边 ΔE 与主观评分达标；虚化前景边缘无脏边。**不达标不上菜单**。性能预算：预览虚化 ≤ 120ms | 邻域型图层架构（与现有逐像素层并列，保留暗角/颗粒/细节整图专属规则）；256² 分割蒙版须先做边缘 refine 或评估升分辨率 |
| **F6 高位深与广色域导出** | Display P3 ICC 正确处理、16-bit PNG/TIFF 或 10-bit 输出选项 | 样片：广色域原图与 RAW 高动态范围图。质量指标：16-bit 输出确认灰阶级数与 ICC 一致。性能预算：33MP 导出 Java 堆峰值不高于现有 8-bit 路径 +30% | 当前 `ARGB_8888` 工作缓冲先量化后精修/叠层，真高位深需工作缓冲改浮点/F16，属中大型架构改造 |

### 11.6 明确不做（口径已定）

生成式修复 / 生成式换背景 / 换天空 / 闭眼修复 / 牙齿再生 / 完整妆容 / **展开（Expand，端侧非生成式做不到智能补全，不做假填充）** / 排版交付 / FTP 兜底通道 / NAS 后台引擎（P3，保持原规划未启动）。
理由统一：端侧算力边界 + 「全端侧、离线、免费、16-bit RAW 输入」的差异化定位（见 §2.2）。

「堆栈中间步原位重编辑（全量 op 重放）」也不列入近中期路线：当前快照栈 + `seekTo` 线性回跳简单可靠，改造成非交换算子重放风险大、收益有限；如未来需要，先做「历史步可读命名 + 中间步另存分支」。
