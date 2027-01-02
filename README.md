<div align="center">

# 🍰 像素蛋糕 PixelCake

**安卓端 AI 人像精修 App** — 对标像素蛋糕，定位类似 Snapseed 但专攻人像

[![Platform](https://img.shields.io/badge/Platform-Android%2016%2B-3DDC84?logo=android)](https://developer.android.com)
[![minSdk](https://img.shields.io/badge/minSdk-36-blue)](https://developer.android.com)
[![targetSdk](https://img.shields.io/badge/targetSdk-36-blue)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.21-7F52FF?logo=kotlin)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material3%204285F4?logo=jetpackcompose)](https://developer.android.com/jetpack/compose)
[![Version](https://img.shields.io/badge/version-v0.11.0-success)](https://github.com/hifn123p/pixel-cake-app/releases)
[![Build](https://img.shields.io/badge/Build-GitHub%20Actions-2088FF?logo=githubactions)](https://github.com/features/actions)
[![License](https://img.shields.io/badge/License-TBD-lightgrey)](#许可)

</div>

---

## 📖 项目简介

在手机上做**人像精修**：导入相册照片（JPEG / HEIF / Sony ARW）→ 非破坏式调色与美化 → 导出成片。

> **产品定位（Q1）**：**专业向手工精修 + 真 RAW + 全本地** —— 影调/色彩/曲线逐项手调、16-bit RAW 管线、零上传零账号；编辑器不做「一键美颜流水线」定位（相机连拍出片另有一条**可关闭的保守自动精修**，液化恒关，见下文「联机自动修图 MVP」）。

连接 Sony A7C II 联机拍摄：**自动出片到相册 + 现场查看修后代理图（按住看机身原图对比）+ 出片参数快照记录 + 会话内直接改出片参数**已合入（P2 / v0.11.0，**USB 真机链路仍待验证**）。

- **参考对象**：像素蛋糕（商业人像精修软件）、Snapseed（交互形态）
- **算力策略**：日常编辑**全在手机端**（CPU 分带管线 + LiteRT 端侧推理），只有「重 AI 增强 / 批量 / 老设备」才唤醒 NAS 上的 Rust 引擎
- **开发方式**：本机**不装任何开发环境**，代码全部推送 GitHub，由 **GitHub Actions** 完成编译/检查/测试/打包

> ⚠️ **接手者请先读这一条**：本仓库**没有**本地构建环境 —— **CI 是唯一的编译器**。
> 本地静态闸门已入库为 `scripts/kotlin_gates.py`（CI 也会运行；模板感知括号配平、跨文件 import /
> 调用点核对、`catch(Throwable)` 的 `CancellationException` 处理闸门、反向引用检查）；
> 该脚本只能证明语法树闭合与符号大致对得上，
> **证明不了名字解析**（详见 `docs/ENGINEERING_NOTES.md` §1.3 / §1.6）。
> 相关纪律与历史踩坑全部整理在 [`docs/ENGINEERING_NOTES.md`](docs/ENGINEERING_NOTES.md)，**改代码前请先读它**。

> 完整开发计划见 [`docs/DEV_PLAN.md`](docs/DEV_PLAN.md)（项目唯一有效计划文档）；
> 全部文档索引见本文末尾 [📄 文档](#-文档)。

---

## 📱 截图

> 真机截图待补充。设计稿参见 [`docs/UI3.1.html`](docs/UI3.1.html)（布局与层级修订稿，设计参考；**v0.9.7 UI 优化之后界面以代码为准**，已知差异见其文首「v0.9.7 UI 优化修订」）；
> UI 3.0 原稿已归档（用 `git show v0.9.7:docs/UI3.0.html` 取回）；设计语言以 `UI3.1.html` 为准。

| 调色台 | 编辑器 | 系留仪表盘 |
|---|---|---|
| *待补充* | *待补充* | *待补充* |

---

## 🚀 快速开始

```bash
# 克隆（含 LibRaw 子模块）
git clone --recurse-submodules https://github.com/hifn123p/pixel-cake-app.git

# Android Studio 打开项目根目录，Sync + Run（真机 Android 16+）
# 或命令行构建：
./gradlew assembleDebug
```

> ⚠️ 本仓库 CI 是唯一编译器，本地不装 Android 开发环境。
> 推送到 main 即触发 CI（单测 / Lint 拦门 + debug APK；配置签名 Secrets 后才产出 release APK）；
> **`Publish GitHub Release` 仅在推送 `v*` tag 时触发**。

---

## ✨ 特性

### 已实现

| 模块 | 说明 |
|---|---|
| 🖼 导入与解码 | Photo Picker / SAF；JPEG、HEIF；**EXIF 方向烘焙**（Orientation 矩阵逐像素正立，翻转类方向含镜像分量）；Sony ARW 内嵌全分辨率预览（纯 Kotlin TIFF/IFD 链遍历）与 LibRaw 全量解码（16-bit 线性） |
| 🎚 非破坏编辑 | 白平衡、明暗（曝光/对比/高光/阴影/白点/黑点/高光恢复）、颜色（自然饱和/饱和/去雾/HSL 八通道/彩色分级）、曲线（亮度 + R/G/B 分通道）、细节与效果（锐化/降噪/清晰度/纹理/暗角/颗粒）、LUT；撤销/重做、长按对比 |
| 🪄 **UI 3.0「Aperture」** | **One-Surface** 全屏画布（照片不被遮挡；编辑器一级 5 类 `AI精修/滤镜/调色/细节/工具`，默认落点 `AI精修`）；**双通道调节**（照片横拖调参 + deck 滑块同步，HUD 46sp 巨大读数）；**点哪修哪**（单击命中分割蒙版选作用域）；**强度环**（把预设的整图参数与人像精修强度向中性等比回退）；**自动增强**（直方图启发式，零模型）；**历史丝带**（步骤跳转）；**分割对比**（逐列修前修后）；**导出回执**（尺寸/格式/预设名）；曲线本体（deck 内嵌可拖曲线+直方图底）；暖石墨+琥珀主题；自适应图标三层 |
| 🔍 预览缩放 | 双指缩放（≤8×）与平移、双击 2.5×↔1×（以点击处为锚）、画笔模式下单指恒为涂抹、未放大时按住看原图；已放大时显示「已放大 N% · 复位」胶囊 |
| 🎨 调色预设 | **54 套**分类预设 + **用户预设库**（把当前调法存为自定义预设，编辑器应用/强度环、相机批量、系留默认参数三处复用；JSON 持久化），按当前照片生成真实缩略图 |
| 🧴 人像精修 | 皮肤画笔与 AI 肤色蒙版、磨皮、美白提亮、自动祛痘、478 点关键点（黑眼圈/眼袋/眼神光/牙齿）、逐脸五官与美型液化、瘦身/拉腿/轻妆（手动）、人物属性分档、追色肤色保护 |
| 🪄 对象作用域调色 | **批次 5**：同一套调色参数可作用在「整图」或识别到的对象（8 个作用域 = 模型原生 6 类 + 2 个派生），图层栈可叠加 |
| 🤖 端侧 ML | LiteRT `CompiledModel`（GPU→CPU 级联、永不崩的降级链）：6 类人体分割染色蒙版 + 人脸框 + **478 点人脸关键点**（`face_landmarks_detector.tflite`，2.55MB），三个模型随包内置 |
| 📸 **系留出片 v2 + 修后预览** | 连接 Sony A7C II → 全屏取景页 → 拍摄到达流（事件唤醒 + 2.5s 兜底轮询 → 自动下载 → 套预设 + 自动 AI 精修 → 导出相册）→ **现场修后代理图卡片（按住看原图对比）+ 参数快照读数 + 胶片条修后图**；会话页直接可调 AI 精修/白平衡氛围档/预设自适应；批量带数值进度条与取消。⚠️ USB 真机链路未验证 |
| 📷 相机直连 | **全屏取景页**：Sony 远程扩展（PC Remote 模式）下的沉浸式取景画面（角上只留 LIVE / 当前预设 / 曝光）+ 右下角**悬浮遥控快门**（仅机身声明遥控能力时出现）+ 拍完自动出片；机身照片缩略图栏（RAW / 精修 / 已出片标记，「全选 / 选星标 / 选未出片」一键挑选）→ 单张导入精修或批量套预设导出。⚠ 真机 USB 链路尚未验证，详见 `ENGINEERING_NOTES.md` §31 |
| 🤖 **联机自动修图（自动流水线）** | 系留 / 批量出片前先做代理分析（人脸 + 皮肤分割 + 关键点）→ 保守磨皮（封顶 0.35、多人降档）+ 预设追色 + 皮肤统计的曝光 / 白平衡修正（线性光口径，只救明显错的曝光）；**自动流水线液化/修形/身体修形/轻妆恒关**（编辑器手动「一键精修」含保守修形并按年龄分档，儿童不修形，两者口径不同）；前置条件不满足时标注「仅调色 + 原因」。相机页「现场出片参数」或设置页可关；真机待验 |
| 💾 导出 | JPEG / PNG（可选画质与长边档位，**导出面板与设置页均可调**）；**可取消**（逐带检查点，取消不留幽灵文件）；**最小 EXIF 回写**（机身/拍摄参数 + 方向恒正）；RAW 全分辨率分带渲染（输出为 8-bit sRGB ARGB_8888，非 16-bit TIFF），非 RAW 按设备档位选分辨率；导出成功后按钮切换形态 |
| 📊 工具 | 曲线编辑器（黑场/中间调/白场锚点）+ **RGB 三通道直方图**（明暗页，叠加显示） |
| 🐞 调试日志 | 结构化端侧日志（`files/debug/log_<session>.txt`），可通过系统分享导出 |
| ♻️ 会话恢复 | 进程死亡后重新打开 App：上次编辑的照片、参数、历史（含撤销/重做位置）与旋转完整续上（v0.7.2） |
| 🔍 云端模拟器走查 | **手动触发**（`workflow_dispatch`）在 KVM runner 上无头启动模拟器，按 PR #3 五类菜单全链路截图走查（`emulator-audit.yml`）；2026-12-27 已适配新版界面并跑绿（第 24 轮 62 PASS / 0 FAIL / 0 NOTE，见 `Github_CI.md` §1.1） |
| 🖱️ 预览优先交互 | 直方图悬浮小卡、Deck 可收起（44dp 单行；展开按内容自适应，160–330dp）、滑块 ± 步进 + 零点磁吸触感，预览面积 49%→65%（v0.7.4） |

### 规划中

- ☁️ **P3**：NAS 后台引擎 —— Docker 化 Rust 服务与任务队列（手机控 NAS、单张/批量后台修图）
- ⚡ GPU/AGSL 预览管线（当前预览是 CPU 多线程分带管线）
- 📷 **P2 真机验证**：相机直连的 USB 链路（握手 / 取景帧率 / 遥控快门）尚未在真机跑通，见 `ENGINEERING_NOTES.md` §31.6

---

## 🏗 技术栈

**客户端（主）**

- Kotlin 2.2.21 · Jetpack Compose + Material3（Compose BOM `2025.11.01`）· AGP 8.13.2 · JDK 17
- AndroidX Core / Activity Compose / Lifecycle Runtime；Compose UI、Material3、Animation
- 端侧推理：**LiteRT** `com.google.ai.edge.litert:litert`（`CompiledModel`，GPU→CPU 回退），模型随包内置
- 预览渲染：CPU 多线程分带像素管线（`BAND_ROWS = 32`，双缓冲提交）；RAW 编辑使用 LibRaw NDK/JNI 的 16-bit 线性数据
- RAW 快速预览：纯 Kotlin TIFF/IFD 解析内嵌 JPEG
- NDK **pin 在** `30.0.16248370`（CI 装同一版本，保证可复现）

**体积与响应策略**：Release 已启用 R8 / 资源收缩、限定 `arm64-v8a` 并过滤语言资源；RAW/像素编辑采用代理预览、分带读写与双缓冲。分割模型 **16.37 MB** + 人脸检测模型 **0.68 MB** + 关键点模型 **2.55 MB**，用于端侧 mmap 因而在 `noCompress` 中排除压缩。**继续明显缩包需量化 / 蒸馏分割模型 —— 在没有真机画质基准前，不应以牺牲蒙版质量换体积。**

**服务端（辅，P3）**

- Rust · `axum` · `ort`（ONNX：OpenVINO / Vulkan / CPU）· `rusqlite` · Docker（飞牛 FnOS）

---

## 🧩 架构

### 代码结构

```
com.hifn.pixelcake
├── arw/           ARW 容器解析（IFD 链择最大预览）、内嵌预览提取、全量解码编排
├── core/
│   ├── decode/    JPEG/HEIF、RAW 线性解码（RawLinearSource 分带）与导出
│   ├── edit/      参数管线（PixelProgram/ColorMath）、对象图层、预设、EditDocument JSON、会话旋转、AutoParams（自动出片的曝光 / 白平衡修正）
│   │   ├── preset/   54 套内置预设 + 用户预设库（CustomPresets，JSON 原子写）
│   │   └── retouch/  磨皮 / 液化 / 祛瑕 / 追色 + RetouchLayer 分带编排
│   ├── ml/        LiteRT 皮肤/对象分割与人脸检测；FloatGrid / 掩码 / Provider 与降级链
│   └── camera/    TetherProcessor（系留轮询纯逻辑状态机，K1/K2/K3 可测）+ AutoRetouchPolicy（自动精修决策：强度封顶 / 液化恒关 / 降级矩阵）
├── camera/        USB PTP（PtpProtocol/PtpData/PtpTransport）、Sony 远程扩展（SonyRemote）、长会话、批量处理、AutoRetouchAnalyzer（自动精修的代理分析）
├── ui/            shell（2-Tab 外壳）· home（调色台）· camera（全屏取景页：连接页 / 会话页 / 三个循环）· editor（编辑器 + 生命周期）
│                  · nav（AppScreen + NavStack）· components · settings（含模型中心）· theme
└── diag/          DebugLog（结构化日志 + 导出分享）
```

### 复用 vs 自研

| 来源 | 复用内容（路径） |
|---|---|
| `pixel-cake-android` | `ui/home/DeviceCapabilities.kt`（设备探测）· `ui/home/HomeScreen.kt` · `arw/ArwContainer.kt` · `MainActivity.kt` · `ui/theme/` · `cpp/raw_bridge.cpp`（LibRaw JNI，已接入）· `.github/workflows/android.yml` |
| `pixel-cake`（Rust） | `engine/src/retouch/{neutral_gray,beauty,color_transfer,inpaint,enhance}.rs` · `engine/src/detect/{face,landmark,segment}.rs` · `engine/src/raw.rs` · `engine/src/color/lut.rs` · `crates/scheduler`（P3 任务队列） |

- **复用**：Compose 基建、设备探测、CI 骨架、LibRaw、Rust 修图算法（P3）
- **自研**：非破坏编辑栈、预览渲染（CPU 分带 + 双缓冲）、ARW 内嵌预览解析、PTP/MTP 客户端、LUT 应用、预设系统、对象作用域图层、调试日志

### 核心原理

1. **双轨分辨率**：编辑只作用于**参数栈**（~1KB）；预览跑代理图（长边 1024–2048），导出才物化全分辨率。改滑块 = 改参数 + 重跑预览链，**绝不重解 RAW**。
2. **渲染的双缓冲与协作取消**：预览分带写、每 32 行提交一次；正在显示的位图**只读**，写入目标与显示目标两块互相轮换。「这一批画完了没有」由渲染结果**显式**带出（`completed`），与「用户还在不在看这张图」（`imageEpoch`）是**正交**的两个判据。
3. **ARW 双路径**：
   - *打开/预览* → 内嵌全分辨率 JPEG 预览（7008×4672 位于 **IFD 链第 3 个 IFD**，约 1.9MB；纯 Kotlin 沿 `next` 指针遍历后择最大，零 NDK）
   - *修图* → **LibRaw 全量真解马赛克 → 16-bit 线性**（内嵌预览已烘焙白平衡/曲线，没有修图宽容度）。16-bit 母版留 native，Kotlin 每次只拉 32 行上色
4. **对象作用域 = 单趟逐层 lerp**：每个作用域至多一层，参数按「叠加量」语义合并；暗角（画面几何）与颗粒（整幅确定性噪声）**不允许**进层。
5. **预设 = 参数栈 + LUT**：热门胶片风用自研参数栈；精确胶片模拟用 MIT/CC 可再分发 `.cube`。

---

## 🗺 路线图

| 阶段 | 状态 | 说明 |
|---|---|---|
| **P1a / P1b / P1+ / 批次 1~5** | 已完成 | 编辑链路、人像修图、RAW 全量、LiteRT 端侧模型、调色参数体系与对象图层 |
| **UI 3.0 / 3.1** | 已完成 | 「Aperture」改版与逐屏修订（真机视觉验收仍在进行） |
| **P2 相机直连** | 已完成，**真机待验** | USB PTP 传输、批量预设、全屏取景页（Sony 远程扩展实时取景 + 右下角悬浮遥控快门，仅机身声明遥控能力时出现）与联机自动修图 MVP 已合入 main，见 `ENGINEERING_NOTES.md` §31；真机 USB 链路未验证 |
| **P3 NAS 后台引擎** | 未启动 | Docker 化服务 + 任务队列（手机控 NAS、单张/批量后台修图） |

> 各阶段的详细目标与判据见 [`docs/DEV_PLAN.md`](docs/DEV_PLAN.md)；这里只区分「已完成 / 在途 / 未启动」。

### 版本历史

| 版本 | 内容 |
|---|---|
| `v0.11.0` | **审计整改 + 联机修后预览**（已发布，main `53251080830` / tag `53251533753` 全绿，模拟器走查第 5 轮 `53244559666` 全绿，584 单测）：编辑器确定性缺陷修复（单测量源/工具切页退出/横拖可见与覆盖人像参数/祛瑕独立半径与连续涂抹/工具内笔迹撤销/一键真实分档/拉腿降级透传/无皮肤蒙版不磨皮/滑杆长按归零）；联机修后代理图预览（按住看原图对比）+ 参数快照记录 + 现场快捷参数 + 进度条与取消（USB 真机待验）；走查断言加固与完成标记防假绿；原生异常保护、位图回收、OOM 复位；`NOTICE`/CDDL 全文进包与许可口径统一；CI 普通 main push 不跑签名 Release、停止回推日志、tag 版本一致性闸 |
| `v0.10.0` | **差距全量修复 + 菜单重梳 + 一键含修形**：差距全量修复 D–H（PR #3，v0.9.8 未含：编辑器 5 类菜单 / 美白提亮 + 自动祛痘 + 人物属性分档 / 478 点关键点 / 场景适配与预设强度自适应 / 组级肤色统一与基准张同步 / 瘦身拉腿与轻妆，自动恒关）+ 批次 I 菜单重梳（AI 精修拆二级页 / 滤镜去三重名 / 预设按类分组）+ PR #4 独有项移植（PR #5：一键精修含六项保守修形、降级标注、相机出片修复、主题 token、强度环手感、风格页强度环/推荐去重/基准同步）；模拟器走查 62 PASS / 0 FAIL，576 单测，CI 全绿（main `52886030571` / tag `52891567272`）。**未真机验证**（含真机 USB 相机链路） |
| `v0.9.8` | **真机测试版：自动修图口径订正 + 相机自动化补强 + 详细调试日志**：曝光修正改线性光口径、只救明显错的曝光；置信门槛取最高分；TetherProcessor v2（记账活过循环重启 / 瞬时失败重试 / RAW+JPEG 配对）；全存储卡轮询；方向核对两道闸（渲染前允许 90°、渲染后严格核对）；联机导出回写 EXIF；取景事务日志节流；胶片条「选星标 / 选未出片」；设置页「详细调试日志」开关（默认开，逐轮状态 / 皮肤统计 / 人脸框 / 渲染参数）；悬浮遥控快门恢复。真机 USB 链路仍待验证 |
| `v0.9.7` | **联机自动修图 + 全量 UI 优化**：相机全屏取景页；阶段0五项P0止血（0x9205默认不写/基线失败不误报/能力门控/SessionAlreadyOpen恢复/签名闸门）；联机自动AI修图流水线MVP（保守强度、液化关闭、降级标注）；诊断日志预留；滑杆重做（零点起填充）、首页暖石墨、相机沉浸式取景（去快门键/电量HUD）、全局样式统一。真机USB链路仍待验证 |
| `v0.9.6` | **UI 3.1 全量落地**：首页 / 编辑器 / 相机 / 设置逐屏按新版布局与层级修订稿重做；`ParamSlider` / `GlassCard` 重做，连机会话图库化补齐；`MainActivity` 导入/恢复/缩略图重推导链路整理；修剪直方图与人脸后处理冗余逻辑。新增 `docs/UI3.1.html` 设计稿；383 单测全过，两轮 CI 零红 |
| `v0.9.5` | **对标正版 UI：连机会话图库化**：CameraPanel 照片列表加**状态徽章**（RAW / 已拉取 / 已导出）+ **星标挑选**（每行 ★ + 「全部 N / ★ N」筛选 chips）+ 会话切换清空标记；随后补 Radius 导入缺失 + sRGB 路径导出标记 |
| `v0.9.4` | **真机连接诊断批**：HomeScreen USB 广播/到场探测全上日志（`usb probe {reason, count}`）+ 相机直连入口点击上日志 + 启动快照带 USB 设备计数 + 未检测到提示补一加 OTG 开关项；versionCode 归位（32） |
| `v0.9.3` | **云端走查加固 + 裁剪覆盖层修复**：P1 裁剪覆盖层被误插进 `if(pickActive)` 块（拾取模式外永不渲染）；走查脚本崩溃加固（bounds None 竞态 / dump 文本当树传 `find_contains`）+ 走查输出落盘进证据 + 导入环节整体重试 ×3 + 重试循环逃逸强化。⚠️ 本版发版漏抬 versionCode（见 v0.9.4） |
| `v0.9.2` | **审计修复批**：P0 3D LUT 并行带数据竞争（采样 21-bit 定点打包 Long，零共享缓冲）+ P2 出片计数口径 + P3 快门钮读屏语义 |

> 更早版本（`v0.1.0` ~ `v0.9.1`）的逐版内容用 `git show <tag>:` 查，或看该版本的 Release 说明。
> 逐版工程台账（v0.6.4 ~ v0.9.5）已归档，见 `ENGINEERING_NOTES.md` §7 顶部说明。
> **已发布版本**：`v0.11.0`（`versionCode = 38`，tag @ `b329ff0`，Release 页已挂 `pixelcake-v0.11.0-release.apk`；main CI `53251080830` / tag CI `53251533753` 全绿，模拟器走查第 5 轮 `53244559666` 全绿）。**真机 USB 相机链路仍待验证**；8-bit sRGB 工作流导出，不代表 16-bit TIFF 输出。
> **v0.9.8 起**：设置页新增「详细调试日志」（默认开）；调试日志导出会连同轮转后的上一份（`.old.txt`）一起分享。
> **main 现状（v0.11.0 已发布）**：PR #3 差距全量修复 D–H（merge `5157da2`）+ 批次 I 菜单重梳（`58a1b36`）+ PR #5 移植 PR #4 独有项（merge `0bc3185`）+ 2027-01 审计整改 R1~R5（`b329ff0`，v0.11.0）；**584 单测**。模拟器走查 2026-12-27 第 24 轮 62 PASS / 0 FAIL / 0 NOTE + 2027-01-02 第 5 轮 `53244559666` 全绿（0 条关键断言失败）；真机验收仍待完成（含 USB 相机链路）。

---
## 📱 设备要求

- **Android 16+（API 36）**，targetSdk / compileSdk **36**（暂对齐；CI runner 未发布 `platforms;android-37`，待官方发布后升 37）
- 推荐 **RAM ≥ 8GB**；全分辨率 33MP 解码：RGBA_8888 ≈ 131MB、RGBA_F16 ≈ 262MB
- 自适应档位：≥12GB 全分辨率+F16 ｜ 8–12GB 全分辨率 RGBA_8888 ｜ 6–8GB 全分辨率+单 Bitmap 复用 ｜ <6GB 降至长边 4096
- 调试真机：**一加15**（骁龙 8 Elite）；相机：**Sony A7C II**（33MP / 7008×4672 / 14bit）

---

## 🔨 构建与分发

> 本机**无需**任何 Android 开发环境。

```bash
git push origin main        # 推送后 GitHub Actions 自动接管
```

`.github/workflows/android.yml` 有 **5 个 job**（不是单条串行流水线）：

| Job | 职责 / 依赖 |
|---|---|
| `build` | `assembleDebug` → `testDebugUnitTest`（**拦门**）→ 上传 debug APK + 构建摘要 |
| `lint` | `lintDebug`（Android Lint **拦门**，无 `continue-on-error`），与 `build` 并行 |
| `check-signing` | 探测 `KEYSTORE_BASE64` 是否存在 |
| `release` | `needs: [build, lint, check-signing]` 且 Secrets 已配 ⇒ `assembleRelease` 签名 → `apksigner verify` 断言证书非 Android Debug（失败即红） |
| `publish` | `needs: [build, lint, release]` 且 **仅 ref 为 `v*` tag** ⇒ 发 GitHub Release |

所有 Gradle 调用都带 `--no-build-cache`（连续 rebase 后 build cache 会提供陈旧编译结果，
曾由此产生「幻影编译错」，见 `docs/ENGINEERING_NOTES.md` §5.7 与 `docs/Github_CI.md`）。

ktlint / detekt **未引入** —— 无本地构建环境时盲开容易让 CI 误红，待本地验证后再加。

- **子模块**：LibRaw 经 git 子模块引入，CI 用 `actions/checkout` 递归拉取；本机首次构建前执行 `git submodule update --init --recursive`（走 SSH 可避开代理证书问题）。
- **通知策略**：签名 APK 一律作 workflow artifact；配置 `FIREBASE_APP_ID` 等 secret 后才额外走 Firebase App Distribution（邮件 + 一键安装）。
- **密钥**：全部存放 GitHub Secrets，仓库内零 `.env`。debug keystore 入库（PKCS12 / `android`），release 走 Secrets。

### 发版一致性

`app/build.gradle.kts` 的 `versionCode` / `versionName`、git tag、`AboutSheet` 显示、CI 报告记录
**四者必须同时改**，不一致就是发版事故。

---

## 🐞 调试

App 内置调试日志（`diag/DebugLog.kt`）：

- 落盘 `files/debug/log_<session>.txt`，单文件 ~2MB 滚动
- 格式：`yyyy-MM-dd HH:mm:ss.SSS [LEVEL] TAG: msg {kv}`
- TAG：`LIFECYCLE` `IMPORT` `DECODE` `EDIT` `ML` `CAMERA` `API` `ERROR`
- 启动即 dump 设备能力 + 版本 + 分辨率选档结果；ML 段额外 dump「LiteRT 版本 / 实际选中的 accelerator / 模型 sha256 前 8 位」
- 设置页「详细调试日志」开关（v0.9.8，默认开）：开启时额外记录逐轮机身状态、每轮自动出片轮询、人脸框与分数、皮肤统计、每张渲染参数、PTP 事务明细（取景帧除外）
- 设置页可「导出调试日志」→ 系统分享（有轮转后的上一份日志时一并附上）

真机复现问题后把日志回传，即可定位。

---

## 📄 文档

> **文档政策（2026-11-07）**：`docs/` 只保留**当前技术路线与设计**——被取代 / 阶段性 / 快照
> 性质的文档一律移入本地 `docs/archive/`（见下）。

| 文档 | 作用 |
|---|---|
| [`docs/DEV_PLAN.md`](docs/DEV_PLAN.md) | **开发计划（唯一有效）**：项目介绍 / 功能矩阵 / 核心原理 / 技术路线 / 代码架构 / 设备要求 / 风险 / 文档索引 |
| [`docs/ENGINEERING_NOTES.md`](docs/ENGINEERING_NOTES.md) | **工程笔记（改代码前必读）**：仓库与协作约定、Compose 布局陷阱、渲染/并发纪律、构建与发版、相机直连（§31）。**每一条都是被真机 bug 逼出来的** |
| [`docs/UI3.1.html`](docs/UI3.1.html) | **UI 3.1 布局与层级修订稿（设计参考）**：逐屏重做后的布局 / 层级 / token（相机直连已是全屏取景页）；v0.9.7 UI 优化之后界面以代码为准，已知差异见其文首「v0.9.7 UI 优化修订」 |
| [`docs/UI_DESIGN.md`](docs/UI_DESIGN.md) | UI 规范与编号锚点：设计语言五支柱 / Token / §8 设计决策点 / §10 已知偏离（编号被代码 KDoc 引用，数值真值见 `UI3.1.html`；v0.9.7 UI 优化之后以代码为准） |
| [`docs/TONING_DESIGN.md`](docs/TONING_DESIGN.md) | 调色参数体系：参数全表、管线顺序、分批实施与落地记录（批次 1~4） |
| [`docs/OBJECT_TONE_DESIGN.md`](docs/OBJECT_TONE_DESIGN.md) | 对象作用域调色（批次 5）：作用域全表、数据模型、单趟逐层 lerp、验收方式 |
| [`docs/ONDEVICE_MODEL_PLAN.md`](docs/ONDEVICE_MODEL_PLAN.md) | **端侧模型规划**：P6/P7 候选模型表 + 体积延迟预算 + 接入架构 |
| [`docs/Github_CI.md`](docs/Github_CI.md) | **CI 现状与判据**：两条工作流、发版闭环、推送前静态闸门、网络记录、遗留 |
| [`docs/app_icon.svg`](docs/app_icon.svg) | App 图标资产（自适应三层：背景/前景/单色） |
| `docs/archive/` | **本地历史存档（不入库）**：早期规划稿、UI2.0 备选稿、UI3.0 原稿、阶段设计存档（`PHASE_DESIGN_HISTORY.md`，KDoc 编号引用的溯源处）、两份外部审计报告、旧走查证据（`audit-art-2026-11-21/`）。**被 `.gitignore` 屏蔽 ⇒ 克隆仓库看不到**；入库过的原件可 `git show <tag>:docs/<文件名>` 取回（UI3.0 用 `v0.9.7`） |

> 三层文档体系：`docs/*_DESIGN.md`（设计决策，入库）→ `docs/ENGINEERING_NOTES.md`（工程纪律）→ 代码 KDoc（实现细节）。
> 本地工作记忆（`.workbuddy/memory/`）与 `docs/archive/` 不入库，需要长期留存的结论一律提炼进上面的入库文档。

---

## 🙏 致谢

- 现成的 Rust 修图引擎 `pixel-cake`（算法与模型复用）
- 端侧模型：[MediaPipe](https://developers.google.cn/edge/mediapipe/solutions/vision/image_segmenter) `selfie_multiclass_256x256`、`face_detection_full_range_sparse` 与 `FaceMesh V2`（`face_landmarks_detector`，均 Apache-2.0，完整来源与 SHA-256 见 `NOTICE`）
- 3D LUT 与参数预设：**本项目自研公式生成**（10 个 PCB3 二进制表于提交 `1834b49` 首次入库，非第三方 LUT 库）
- RAW 解码：[LibRaw](https://www.libraw.org/)

## 许可

App 主体许可：待定（TBD，闭源/自用分发）。第三方组件：LibRaw 按上游双许可中的 **CDDL-1.0** 分支使用（源文件未修改，按 §3.1 提供上游 commit 与源码获取地址），LiteRT 与内置 3 个 MediaPipe 模型均为 **Apache-2.0**；完整声明与许可证全文已随 APK 打包在 `assets/NOTICE`、`assets/LICENSE.CDDL` 中，App「设置 → 关于 → 查看完整第三方声明与许可证全文」可直接离线阅读（与仓库根 `NOTICE` 同源）。
