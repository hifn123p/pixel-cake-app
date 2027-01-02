---
title: 像素蛋糕 App — 工程笔记（硬约束与踩坑清单）
status: active
created: 2026-10-06
updated: 2026-11-14
project: D:\AI_Project
description: 从本地工作记忆（.workbuddy/memory）提炼的、跨会话持久有效的工程纪律——仓库与工具链约定、推送/CI/发版实操、Compose 布局陷阱、渲染/并发纪律、设置与构建。这些条目每一条都是被真机 bug 或一次返工逼出来的，改动相关代码前请先读完对应小节。
---

# 工程笔记（硬约束与踩坑清单）

> **这份文档的存在理由**：本地工作记忆（`.workbuddy/memory/`）在 `.gitignore` 里，**不入库**。
> 换机器 / 换 IDE 之后那份记忆会断档，于是把**跨会话持久有效**的部分提炼到这里，随仓库一起走。
>
> 阅读顺序建议：**§1 先看**（它决定了「改完谁来编译」这个根本前提），然后按需要跳到 §2~§5；
> §7 是已归档的逐批审查台账（只留取回方式）；当前新增的是 §31 相机直连。
> **本文每一条都是被一次真机 bug 或一轮返工逼出来的**，不是风格偏好 —— 看到「⚠️」请当作硬约束。
>
> 相关文档：[`DEV_PLAN.md`](DEV_PLAN.md)（计划）、[`UI_DESIGN.md`](UI_DESIGN.md)（界面规范：Token / §8 决策点 / §10 已知偏离）、
> [`TONING_DESIGN.md`](TONING_DESIGN.md)、[`OBJECT_TONE_DESIGN.md`](OBJECT_TONE_DESIGN.md)、
> [`Github_CI.md`](Github_CI.md)（**CI 现状与判据**）。
> ⚠️ 阶段设计存档 `PHASE_DESIGN_HISTORY.md` **不在 `docs/`**：已按文档政策移入本地
> 本地归档（不入库）。代码 KDoc 里的 `F01~F24` / `R01~R10` / `D01~D10` 编号仍按原文引用，
> 溯源用 git 历史取回：`git show v0.6.4:docs/PHASE_DESIGN_HISTORY.md`（克隆仓库同样可用，不依赖本地归档目录）。

## 目录

| 节 | 内容 |
|---|---|
| [§1](#1-仓库与工具链决定了一切前提) | 仓库与工具链（决定了一切前提） |
| [§2](#2-compose-布局硬约束) | Compose 布局硬约束 |
| [§3](#3-渲染与并发纪律) | 渲染与并发纪律（含 §3.9 USB 传输） |
| [§4](#4-设置模型与依赖) | 设置、模型与依赖 |
| [§5](#5-构建ci-与发版) | 构建、CI 与发版 |
| [§6](#6-排障姿态三句话) | 排障姿态（三句话） |
| §7 | 历史审查与批次台账（**已归档**，说明与取回方式） |
| §31 | **相机直连**：全屏取景页 + Sony 远程扩展（v0.9.7，已合入 main，真机待验） |
| §31.12 | 阶段0批次A：五项 P0 修复与真机诊断日志（2026-12-25，未真机验证） |
| §31.13 | 批次B：自动 AI 修图流水线 MVP（2026-12-25 落地，已随 PR #1 合并、CI 编译通过；未真机验证） |
| §31.14 | 批次C：自动修图口径 + 相机自动化补强（2026-12-26，已推 main，CI 全绿；未真机验证） |
| §31.15 | 批次D / v0.9.8：详细调试日志 + 仓库清理与归档（2026-12-26；未真机验证） |
| §31.16 | 批次 E–H 合并：差距全量修复 D–H（PR #3，2026-12-26 合并 main；未真机验证） |
| §31.17 | 下一步工作建议（真机验收 → 发版；走查脚本适配已完成） |
| [§31.18](#3118-联机预览改造的纪律与未验证边界2026-12-29-方案未实施) | 联机预览纪律与未验证边界（**批次 J 修后预览已落地 v0.11.0，真机待验**；USB 锁与后台保活仍挂账） |
| [§32](#32-修图算子重建的纪律2026-12-29-新增) | **修图算子重建的纪律**（中性灰 / 身材 / 背景 / 局部调整，2026-12-29 新增） |

> §N 用 `## §N` 全文搜索定位（目录不生成中文锚点，避免死链）。

> **历史编号死链说明（2027-01-01 补）**：代码 KDoc / 注释与 `AndroidManifest.xml` 中约 39 处引用的
> `docs/PHASE_DESIGN_HISTORY.md`（`F01~F24` / `R01~R10` / `D01~D10` 编号来源）已于 v0.6.4 之后归档。
> 它在 tag `v0.6.4` 的 git 历史里永久存在，取回命令：`git show v0.6.4:docs/PHASE_DESIGN_HISTORY.md`。
> 本地 `docs/archive/`（被 `.gitignore` 屏蔽）中的同名副本只供本机查阅；阶段性审计稿不入库，结论一律沉淀到本文与 `DEV_PLAN.md`。

## §1 仓库与工具链（决定了一切前提）

### 1.1 本地没有开发环境 —— **CI 是唯一的编译器**

- 开发机**不装任何 Android 构建环境**（无 SDK / 无 JDK 工具链 / 无 gradle 缓存）。
  编译、单测、Lint、打包**全部**在 GitHub Actions 上跑。
- ⇒ 任何「我改完了」的说法，其真实含义只能是：
  **「文本层面已自洽」**，而不是「能编译」。措辞上不要写「编译通过」。
- ⇒ 本地能做的静态检查只有两条（见 §1.3）：**模板感知的括号配平** + **跨文件 import / 调用点签名核对**。
  配平只能证明语法树闭合，**证明不了名字解析**（函数/属性是否存在、签名是否匹配）。

### 1.2 提交与发版：**当前由助手执行**（用户口头授权），但每一步都要可复核

- 仓库：`hifn123p/pixel-cake-app`（private，主分支 `main`）。
- **本仓库当前的工作模式**：用户说一声「push」或「发布 0.x.y」即视为授权，助手直接
  `git add -A` → `commit` → `push` →（main 跑绿后）`tag` → `push tag` **全程执行**，不再逐项征求确认。
  ⚠️ 但**每一步都要留下可复核的痕迹**：命令与关键回显（sha / job 结论）写进汇报，
  发版过程落进 `docs/Github_CI.md`（见 §5.4）。
- ⚠️ **历史提醒（别被旧记忆带偏）**：本项目**早期**是「助手只改代码、写一句『未提交，等你 push』，
  commit/push 由用户自己做」。模式在 v0.4.5 / v0.4.6 期间已切换为「助手全托管」。
  **接手时若不确定当前是哪种模式，默认走保守模式**（改完即停、列出待 `git add` 文件清单、等用户），
  并在第一次发言里问清 —— **不要凭记忆假设**。
- 发版规则：CI 五个 job，其中 `Publish GitHub Release` **只在 tag 上触发**（发版两步走见 §5.4）。

### 1.3 本地静态检查（唯一可用的两道闸门）

> **订正（2026-11-14）**：①② 是脚本**最初**的两道检查；后来又加了
> `catch(Throwable)` 的 `CancellationException` 处理闸门，脚本另有反向引用检查
> （`check_used_classes`，当前只报告、不计入退出码）。标题保留「两道」是为不破坏锚点，
> 实际以 `scripts/kotlin_gates.py --selftest` 的输出与脚本 `main()` 为准。
> ✅ **已入库（2027-01-01 R2 起）**：脚本入库在 `scripts/kotlin_gates.py`，CI `build` job 在编译前跑
> `python3 scripts/kotlin_gates.py --selftest` 与 `--root app/src`（本地工作区 `.workbuddy/tools/` 副本保留作离线备用）；
> 它只能证明语法树闭合与符号大致对得上，**证明不了名字解析**（`README.md` 已同步）。

- **① 模板感知的栈式括号配平**：逐类型计数对 `([)]` 这种交叉错配会**假绿**；
  朴素「剥字符串再数」对 Kotlin 模板 `"${x ?: "?"}"` 也**假绿**。
  ⇒ 必须用**模板感知的栈式**实现（技能 `kotlin-offline-syntax-gate` 的 §2.1 脚本）。
- **② 跨文件 import / 调用点签名全量核对**：新增或改了函数签名，逐个调用点比对参数个数与顺序。
- ⚠️ 闸门脚本放 `%TEMP%` 下的副本**会被系统清掉** ⇒ 每次重跑先重建，不要假设它还在。
- ⚠️ 脚本自带**反向自测**：必须先跑坏例（应当被抓）与好例（应当静默），
  看到 `selftest=N/N passed` 全过、`scanned>0`、`unbalanced=0`、`exit=0`，绿灯才有意义。
  （历史上正是因为先跑了反向自测，才抓到闸门脚本自身在「交叉错配」分支上报 `TypeError` 崩溃 ——
  而它在配平正确的工程上一直返回「无事」，绿灯看不出异常。）
- ⚠️ **中文注释会干扰「逐行」计数**：PowerShell 的 `Get-Content` 会合并含中文注释的行。
  任何逐行源码统计在中文文件上不可信，**改用 Python 按 UTF-8 读**。

### 1.4 用户可能在 **git worktree** 里干活（2026-12-13 起仅主树）

- 本机 `git worktree list` 目前只有 `D:/AI_Project`（main）。历史上用过独立 worktree 跑审计分支，
  2026-12-13 已删（`agents/project-analysis-and-improvement` / `backup/audit-local` 均已清理）。
- ⚠️ **用户说「我改了 X」而主树 `git status` 干净时，先去 `git worktree list` 找**，
  不要急着下结论「仓库里找不到」。（曾据此误判过一次。）
- 类名 → 路径的易错点：旧 `ui/home/CameraPanel.kt` 已在 v0.9.7 被 `ui/camera/` 全屏取景页替换；
  `EditorToolbar` / `ParamPanel` / `ExportSheet` 在 `ui/editor/`。
- **合并回 `main` 的流程**：分支内 commit → 回 main `git merge --no-ff <branch>` →
  push 跑绿（§5.4）→ 需要发版才抬版本号打 tag。⚠️ 合并前必跑 §1.6 静态闸门，
  尤其注意跨分支引入的局部变量前向引用（v0.4.6 首轮红的真因）。

### 1.5 工具与文件操作的坑

- 用户会**并发提交** ⇒ 需要一组结论时，**在同一批命令里一次取完**（避免两次读取之间仓库变化）。
  多行 git 输出用 `git grep`（`git show … | Select-String` 会假阴性）。
- ⚠️ **同一条消息里对同一文件发两条 `Edit` 会互相覆盖**（两条都报 success）。
  **同一文件一次只发一条**；改完立刻回读；多处改动优先整文件 `Write`。
- ⚠️ shell 输出重定向：PowerShell 的 `>` 写出来是 **UTF-16LE** ⇒ 一律
  `| Out-File -Encoding utf8 <tmp>` 再读；Bash 里 `Out-File` / `Get-Content` 这类
  PowerShell cmdlet **不存在**，不要混用。
- ⚠️ 用 `git -C <绝对路径>` 指定仓库，别依赖当前目录。
- ⚠️ `.workbuddy/` 与 `docs/archive/` **都在 `.gitignore` 里** ⇒ 它们的内容**不进仓库**。
  任何「后人需要看到」的结论都必须落在 `docs/` 的入库文档里。

### 1.6 推送前静态闸门清单（五条；脚本放会话目录，**别放仓库根**）

本地无编译器，推前用脚本挡掉大部分编译错 —— 这是 §1.3 两道闸门的具体化：

1. **具名参数合法性**：收集全部 `class X(...)` 的主构造字段名，遍历所有 `X(...)` 调用点，
   查 `name =` 是否落在字段表内。⚠️ **必须先剥离注释与字符串**
   （KDoc 里的示例会假阳性 —— 本仓曾因扫描器把注释当代码，一次误报 **40 处**）。
2. **元组 / API 实参个数**：`Pair(` 必 2 参、`Triple(` 必 3 参；
   白名单校验 `path.*()`（`cubicTo` 是 6 参，**没有** `cubicBezier`）。
3. **惯用类缺 import**：`Modifier` / `Column` / `Path` / `Size` / `dp` / `size` 等
   出现在正文却不在 import 表 ⇒ 报警。
4. **前向引用**：顶层 / 局部变量引用了**晚于自己声明**的变量（见 §5.7，v0.4.6 首轮红就栽在这）。
5. 括号配平扫描器**必须剥离注释与字符串**（否则 KDoc 里的括号造成假阳性）。

---

## §2 Compose 布局硬约束

### 2.1 `Crossfade` / `AnimatedContent` 的内容必须是「**一个**」布局节点

- 两者都用 **`Box`** 承载内容（已核实 `compose-animation:1.9.5` 源码，**没有**提前返回分支），
  而 `Box` 会把多个子节点**叠在同一个位置**。
- ⇒ **只要输出是一串兄弟节点，就必须自己包一层 `Column`。**
- 真机症状：「所有菜单和进度条全部挤在一行上，相互覆盖」（`ParamPanel` 曾因此错了 4 个版本）。
- ⚠️ **排查姿态**：这类「内容塌成一堆」在真机上会先被读成「参数太挤」，
  从而把排查引向**高度 / 间距 / 字号** —— **先怀疑容器，再怀疑尺寸**。

### 2.2 `selectable` / `clickable` / `toggleable` 必须走带 `indication` 的重载并显式传 `null`

- 只写 `selectable(selected, onClick)` **既不报错也不警告** —— 它会**静默**落到
  「取 `LocalIndication`」的那个重载（`foundation:1.9.5` `Selectable.kt:140`，
  它**没有** `indication` 参数、实现体写死 `useLocalIndication = true`）。
- 症状（**一条根因、三个现象**）：按下出现灰色**矩形** ——
  ① 与 `Radius.pill` 冲突 ⇒ 两端读成**直角**；② 相邻两格矩形**共用一条边** ⇒ 读成「中间一条分割线」；
  ③ 灰色其实是**涟漪的颜色**，不是选中态。
- **判据：按下时只要出现灰色矩形，就是漏传了 `indication`。**
- 配套：**不做按下缩放的可点区域，`interactionSource` 一并传 `null`**
  （`Clickable.kt:697` 快路径 ⇒ 不建指示节点 ⇒ `interactionSource!!` 不可达，还省一次分配）。
- 分段项**刻意不加 `pressScale`**：可见内容只有一行文字，缩放它读起来是「文字抖了一下」。
- ⚠️ **同形两份实现**：`GlassSegmentedBar`（编辑器一级工具条）与 `AppShell.GlassTabBar`（底部 TabBar）
  是**两份代码** —— **改一处必须同步查另一处**。

### 2.3 `weight` 只分配高度

- 唯一带 `weight(1f)` 的子项要自己 `fillMaxWidth()`，否则宽度不会被分配。
- `weight` 的分母是「**剩余**」高度 ⇒ **子内容不随权重缩放时，多分的只是空气**。
  判据：改权重后**内容尺寸有没有变**；没变就是白分。
- ⇒ 预览区与参数区这类「一对权重」，先想清楚哪一边是**内容驱动**（该 `wrapContentHeight` 语义）。
- **高频交互期间布局必须静止**：拖动滑块时不要改任何参与布局的属性（含顶栏高度），
  只改 `alpha`。

### 2.4 「隐藏一块 UI」是**三条独立**的事

| 手段 | 管什么 | 不管什么 |
|---|---|---|
| `alpha` | **绘制** | 不影响命中测试（全透明的「重置」照样点得中） |
| `AnimatedVisibility` | **存在**（会改布局尺寸） | — |
| `weight` | **尺寸** | — |

- ⇒ 「视觉上不见了」≠「布局上不占了」≠「点不到了」，**必须各自落实**。
- 本项目的做法：`Modifier.inertUnless(enabled)`（`EditorScreen`），在
  `PointerEventPass.Initial` 消费事件 ⇒ 整棵子树变哑。
  ⚠️ `inertUnless` **必须排在 `padding` 之前**，否则只盖住内边距以内的部分。

### 2.5 `LocalContentColor` 只有 `Surface` 会 provide

- `material3` 中 `LocalContentColor` 的默认值就是 `Color.Black`（`ContentColor.kt:33`），
  只有 `Surface.kt` 才 `provide` 它；而 `MaterialTheme(colorScheme, …)` **一个 `LocalContentColor` 都不碰**。
- ⇒ **任何「自己换 `colorScheme` 的自定义主题」都必须同时
  `LocalContentColor provides 该色板的 onSurface`**；
  否则该子树里所有**没写 `color` 的 `Text`** 都会继承**外层**主题的值 ——
  **内外深浅相反时 = 文字消失**（编辑页栽在这里：`Ink #1B1B1F` 压在 `#1B1B22` 上）。
- **排查姿态**：「某个控件没文字」**先怀疑颜色，别先怀疑布局**。
- ⚠️ 但同一份「没写 `color` 的 `Text`」清单**不能直接当结论用**：
  M3 的 chip 内部自带 `Surface` + `labelColor`，**从来不受影响**。
  **先按「在不在 `Surface` 里」分类，再定性。**
- 配套教训：**「记下了一个根因」不等于「把它的所有面都修了」**。
  一个「外层 X 在主题之外」的事实，至少顺着 `background` / `contentColor` / `LocalDarkTheme` /
  系统栏图标**四条**各查一遍。

### 2.6 其它 Token 级约束

- **圆角梯级 = 内容小、容器大**：内容（照片 / 缩略图）用 `Radius.chip`，
  卡片 `Radius.card`，面板 / 整表 `Radius.shell`。
  给内容套容器半径 = 用装饰吃掉信息。
  ⚠️ **2026-10-25（UI 3.0）订正**：这一条原来写死了数值（chip 14dp / card 22dp / shell 40dp），
  而 UI 3.0 的圆角标尺是 **chip 12 / deck 20 / sheet 28 / pill 99**
  （`UI3.0.html`，v0.9.8 起归档：`git show v0.9.7:docs/UI3.0.html`），代码已按新标尺改过 —— 所以这里**不再写死数值**，
  一律以 `ui/theme/Radius.kt` 的实际定义为准（`docs/UI3.1.html` 是设计参考；v0.9.7 UI 优化之后界面以代码为准）。
- **顶栏 / 工具条高度绑 `Spacing.controlHeight`（当前 48dp）**，不要写死 `44.dp` / `56.dp`。
  ⚠️ UI 3.0 的编辑器 Rail 例外：它是**悬浮胶囊**，高度是规范标注的 58dp（`RAIL_HEIGHT`），
  不绑 `controlHeight`；但仍要满足「内容高度 ≤ 容器高度」与大字号不裁切（见 §9.2 / §9.4）。
- **主题色走 `LocalDarkTheme.current`，不准 `isSystemInDarkTheme()`**；系统栏图标同判据
  （`WindowCompat.getInsetsController`）。编辑器**不套 AppShell**，edge-to-edge 的 Insets 由页面自己加。
- **Compose 没有 backdrop blur**；`RenderEffect` 的实时模糊对本项目收益为零
  ⇒ 玻璃用「半透明 + 1px 高光描边 + 导入时一次性生成的静态模糊底图」。
- **M3 默认值必须显式覆盖**：`TextButton` 有 58dp 下限、`Button` 圆角是 4dp。
- `asImageBitmap()` **必须 `remember`**。
- `snapshotFlow { }` 里必须**直接读** Compose 状态 —— 先取到局部 `val` 再读 = **静默失效**。

---

## §3 渲染与并发纪律

### 3.1 正在被显示的位图是**只读**的

- 分带渲染每 `BAND_ROWS = 32` 行 `setPixels()` 一次，每次推进 `generationId`
  ⇒ 合成器据此**重新上传纹理** ⇒ 往「屏幕上正在显示的那一张」写像素，
  用户看到的一定是一张**只写了一半**的图（撕裂横线），且每帧位置不同 ⇒ 看着像扫描条纹。
- ⇒ **逐帧重渲必须至少两块缓冲**：写一块、显一块（`rendered` ↔ `renderSpare`），算完一次性交换。
  稳态零额外分配，所以「为省 11MB/批 GC 而复用同一块」这个理由早已不成立。

### 3.2 ⚠️ **协作取消的返回值必须被消费**

- `EditEngine.renderIntoLinear` 的协作取消是「在下一个分带边界 **正常 `return false`**」（**不抛异常**），
  语义 = **「这张位图只写到了第 k 带」**。
- 忘了接它 ⇒ **语法、类型、Lint 三层都看不出来** ⇒ 半成品被 `rendered = target` 换到前台。
- ⇒ **任何「分带 / 分块写进一块会被别人读的缓冲」的算子，都必须把「写完了没有」显式带出来**
  （本项目的落点：`RenderBatch.completed`），**不能让调用方用「有没有被取消」去反推**。

### 3.3 ⚠️ 「图片代次」与「这一批画完了没有」是**正交**的两个量

- `imageEpoch`（`AtomicInteger`）只跟踪「**换图 / 退出编辑器**」；拖参数时它**一次都不会变**。
- ⇒ 单独拿它当丢弃判据 = 默认「没人换图 ⇒ 这一批一定画完了」，而这个假设在拖动期间**每帧都假**。
- 正确判据：`if (!batch.completed || batch.epoch != imageEpoch.get()) { 丢弃 }`。
- `imageEpoch` 的正确用法：
  - 导入路径在 `incrementAndGet()` **之后**取；
  - 渲染协程用启动时快照 `epochAtStart`；
  - `onBack`（退出编辑器）时递增。

### 3.4 ⚠️ 昂贵且有可见副作用的渲染**不能配 `collectLatest`**

- 拖滑块时 UI 以 60~120Hz 连发快照，`collectLatest` 对**每一次**都取消在跑的那一帧
  ⇒ 一帧 100~300ms 的重渲几乎永远跑不到一半，「启动 → 被砍」的循环吃掉全部 CPU。
  **「卡」不是渲染慢，是没有任何一个渲染被允许跑完。**
- ⇒ 用 `.conflate().collect { }`：只保留**最新**一次快照（不排队、不积压），
  而**已经在跑的那一帧一定跑完**。
- ⚠️ 改 `collect` 时**不能只删 import**：`collect { }` 的 lambda 重载定义在
  `kotlinx.coroutines.flow` 包里 ⇒ `import kotlinx.coroutines.flow.collectLatest`
  必须**换成** `import kotlinx.coroutines.flow.collect` —— **删掉就是编译错**
  （那不是「未用 import」）。
- 只有「换图 / 退出编辑器」还允许取消（`renderJob` = 本协程 job）。

### 3.5 ⚠️ ML 缓存键**绝不能用 `Bitmap` 的实例身份**

本项目的缓存键是 `mlCacheKey(uri, w, h, epoch)`，其中 `epoch = imageEpoch`。

**为什么不能用 `identityHashCode` / `generationId`**：

1. `System.identityHashCode` 由**地址**派生、不是唯一 ID。而本项目位图的典型生命周期正是
   「导入 → 退出编辑器 → 交 GC（`src.bitmap` 明确不手动回收）→ 再导入」
   ⇒ 新 `Bitmap` **极可能落在同一地址** ⇒ 哈希相同 ⇒ 若 `uri` + 尺寸也相同
   （同一张照片重开 / 连拍同尺寸），键就**完全相等** ⇒ **误命中旧人脸 / 旧分割结果**
   —— 这正是「键」要防的那个症状。
2. `generationId` 的语义是「**像素内容被改过**」（`setPixels` 推进它，而渲染每 32 行推进一次），
   与「这是哪张图」**无关**。
3. 最现实的反面作用：同 `uri` + 同尺寸时，每次 `decodeToProxy` 都返回**新实例**
   ⇒ 键必不相同 ⇒ **预览传 `src.bitmap`、导出传 `img.bitmap`（两个不同实例）**
   ⇒ 各自推理一次，**缓存复用全部失效**，每次导出白跑一遍推理。

**为什么 `imageEpoch`（会话代次）恰好是对的量**：它在**一次编辑会话内恒定**
⇒ 会话内三个调用点同键（复用生效）、换图后必变（不会误命中）。

⚠️ **尺寸一律用 `src.bitmap` 的，不要用渲染协程的 `w`/`h`** ——
RAW 路径下那是**线性代理尺寸**（`src.linear.*`），会把同一张图拆成两个键。

### 3.6 `@Synchronized` 的 `invalidate()` 要放后台

- 推理可能持锁数百 ms ~ 数秒 ⇒ 若在主线程调用就是 **ANR**。调用点必须搬到
  `Dispatchers.Default` 之类的后台。
- `reset()` 内部调 `invalidate()` **不会死锁** —— `synchronized` 是**可重入**对象锁。
- ⚠️ `rememberCoroutineScope()` 随 composable 取消 ⇒ **退出路径的 `invalidate()` 可能不执行**。
  **有了 `epoch` 进键之后正确性不再依赖它**（只是峰值内存略高）—— 这是 `epoch` 方案的附带好处。
- 「感觉慢」和「算力被浪费」是两件事：**先核对产出/消耗比，再谈优化算法**。

### 3.7 位图回收三原则

1. **像素写入与 `recycle()` 必须进同一把 `Mutex`**（否则 native 层 use-after-free，
   Java 兜不住）；最典型的触发路径是「拖完滑块立刻点返回」。
2. **丢弃批次时只有「本批新建的」才回收**；借来的位图**绝不**回收。
3. **读者不唯一**的位图**不手动回收**（`src.bitmap` 被预览 / 缩略图 / 导出 / ML 推理共用 ⇒ 交 GC）。
- `onBack` 要退役 `rendered` / `compareBase` / `renderSpare` **三块**：先摘引用，后延后回收。

### 3.8 其它渲染口径

- **源图 ≠ 渲染分辨率**（预览内嵌 JPEG 3504×2336 / 线性代理 2048×1366 / 导出 7008×4672）
  ⇒ **跨阶段坐标一律归一化**；手势基准是 `fitContentRect` 的内容矩形。
- 裁剪 / 缩放必须 `Canvas` 画进**全新位图**（`createBitmap` 在尺寸相等时会返回**同一个实例**
  ⇒ 会改掉用户照片）。⚠️ 这条与 3.5 是同一个陷阱的两面。
- 33MP 每份全幅 `IntArray` ≈ **131MB**；液化**不要分带**（后向映射跨带会读到已写值），
  走包围盒 / 源行条带。
- `RetouchMask` 的 `null` = 「**不执行**」；要全局生效就显式传 `FullMask`（见
  `PHASE_DESIGN_HISTORY.md` P1b §4）。
- 高光压肩在线性域乘三通道**公共**软压肩系数（`ColorMath.shoulderScale`），
  **绝不退回逐通道 clamp**（`shoulderPreservesHighlightRatio` 是护栏）。
- **协作取消 ≠ 副作用停止**（取消只在挂起点生效）⇒ 跨线程写回用**代次**作废；
  一次性副作用不要切线程。
- 要在回调外被读到的标志必须**同步置位**（如 `exporting`）；提前置位就要补全所有提前返回路径的复位。
- **对比基准必须同管线同口径**（零编辑渲染图 ↔ 当前渲染图）；
  **状态回写要落在「用户实际看的东西」上**（导出成功必须换按钮形态，状态行文字是弱信号）。

---
### 3.9 USB 传输层：两条纪律

1. **`close()` 必须与在途 I/O 串行化。** 取消协程**不会**中断阻塞中的 `bulkTransfer`，
   而 `onDispose` 在另一个线程直接 `connection.close()` ? 内核传输继续用已释放的 fd
   （下一台设备很可能拿到同一个 fd 号）? native 崩溃或把数据传到别的设备。
   `PtpTransport` 用一把**同步**锁（`onDispose` 里不能用协程 `Mutex`）包住传输与关闭。
2. **数据阶段中途失败 = 会话失步，必须作废会话。** IN 端点上还留着未读的负载字节，
   继续发下一条事务会把残留当容器头解析 ? 可能把上一张的残片写进下一张并**报告成功**。
   PTP 没有恢复机制，所以有 `isDesynced`，`CameraSession` 与 `CameraBatch` 都必须检查。
3. **读 Bulk IN 必须整包对齐**（v0.9.7）：一次读比设备发来的 USB 包短，余下字节会被丢弃。
   读请求恒为端点最大包长的整数倍，多读的留在缓冲里给下一个容器（见 §31.2）。


## §4 设置、模型与依赖

### 4.1 用户设置

- 全部走 `ui/settings/AppSettings.kt`（SharedPreferences + `mutableStateOf`，**写属性即持久化**），
  由 `MainActivity.setContent` 在 `PixelCakeTheme` **之外**创建。
- ⚠️ **改键语义必须写迁移**：`CURRENT_SETTINGS_VERSION` + `migrateSettings()`，
  逐段跑、用 `commit()` 一次落盘、`init` 块排在本类**第一行**
  （属性初始化器按声明顺序执行，迁移排在后面等于白跑）。

### 4.2 端侧推理栈

- **LiteRT**：`com.google.ai.edge.litert:litert`（**仅在 Google Maven**）。
  ⚠️ 别再写「TFLite + NNAPI」—— **NNAPI 自 Android 15 起被官方废弃**，
  TFLite 本体进入维护模式。见 `PHASE_DESIGN_HISTORY.md` P1+ §2。
- 模型都是**随包入库**（`app/src/main/assets/models/`），走 `noCompress` 以便 mmap。
  三个模型（分割 / 人脸框 / 478 点关键点）的体积 / SHA-256 / 许可见 root `NOTICE`；关键点模型的张量契约与落地见 §31.16。
- **APK 体积约束**：Release 已启用 R8 / 资源收缩、限 `arm64-v8a`、过滤语言资源。
  继续缩包需要量化 / 蒸馏分割模型 —— **在没有真机画质基准前，不应以牺牲蒙版质量换体积**。

### 4.3 平台与版本

- `minSdk = 36`、`compileSdk / targetSdk = 36`（CI runner 尚未发布 `platforms;android-37`）。
- `composeBom = 2025.11.01`；Kotlin 2.2.21 / AGP 8.13.2 / JDK 17。
- NDK **必须 pin**（`ndkVersion = "30.0.16248370"`），CI 装同一版本 —— 别动态取最新。
- 签名：**debug keystore 入库**（PKCS12 / 口令 `android`）；**release 走 GitHub Secrets**（仓库内零 `.env`）。

---

## §5 构建、CI 与发版

### 5.1 CI 闸门（`.github/workflows/android.yml`）

顺序：`unit tests`（`testDebugUnitTest`）→ `lintDebug`（拦门，无 `continue-on-error`）
→ `assembleRelease`（Secrets 签名）→ `apksigner verify --print-certs` 断言证书非 Android Debug
（2026-12-25 起；缺 apksigner / APK 同样失败，不跳过）→ artifact（保留 90 天）→ `$GITHUB_STEP_SUMMARY`；
tag 触发时额外 `Publish GitHub Release`。
ktlint / detekt **未引入**（无本地构建环境时盲开容易让 CI 误红，待本地验证后再说）。

- **五个 job**：`build`（静态闸门 + `assembleDebug` + `testDebugUnitTest`）/ `lint`（与 build 并行，均 `contents: read`）
  / `check-signing` / `release`（需 Secrets，且**自 v0.11.0 R2 起只在 tag 或 `workflow_dispatch` 时运行**；普通 main push 跳过以省墙钟）
  / `publish`（仅 tag，`contents: write`）。普通 main push 墙钟由此从约 7.5 分钟降至约 3 分钟（Build/Lint 并行）。
- **push 触发细节**：`push.branches` 配了 `paths-ignore: ['docs/**', 'README.md']`（纯文档 push 不触发编译），
  `tags: ['v*']` 不受 `paths-ignore` 影响；concurrency 对 tag 设 `cancel-in-progress: false`（发版中途不被重推顶掉）。
- **失败日志不再回推 main**：原 `ci-log-bot` 在失败时 `git add -f *.log; git push origin main` 的机制已于 R2 **废除**
  （它会污染历史、多 job 并发推互相 non-fast-forward，还会把旧日志留在 git 树里误导排障）。现改为：
  失败时把 `grep -E "^e: |FAILURE|AssertionError..."` 关键行写进 `$GITHUB_STEP_SUMMARY`，并上传完整 `.log` artifact。
  `lint-debug.log` / `unit-tests.log` 已从 git 索引移除（仍在 `.gitignore` 中）。
- **缓存与安装**：缓存清理只删 Gradle IC 状态（`caches/8.13*`、`journal-1`、`app/build/kotlin`），保留 `transforms-4` 与构建缓存，
  不再传 `--no-build-cache`；`setup-android-toolchain` 改幂等安装（目录已存在则跳过 `sdkmanager`），去掉每次全量 `sdkmanager --update`。
- **签名**：`signingConfigs.debug` 绑定**入库**的 `app/debug.keystore`（PKCS12，公开口令
  `android` / `androiddebugkey`，`.gitignore` 用 `!debug.keystore` 反忽略）——
  这是为了让每台 runner 用**同一个** debug 密钥，避免覆盖安装时
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（ColorOS 证书冲突）。`release` 用 `storeType="PKCS12"`
  （Secrets 里存的是 openssl `.p12`，**不是** JKS）。
  ⚠️ **release keystore 只在 Secrets，绝不入库**；一旦误提交真实密钥，
  必须 `git filter-repo` / BFG **清历史 + 轮换密钥**，仅删文件不够。
- **proguard / R8**：LiteRT `-keep class com.google.ai.edge.litert.**` + `-dontwarn`
  （R8 对 JNI / 反射类；不 keep 会 release 运行期崩、debug 不复现）。
- ⚠️ **`setup-android`**：三处 `android-actions/setup-android@v3` 必须显式
  `with: packages: 'platform-tools'` —— 它默认含已被 Google 下架的 legacy `tools` 包 ⇒
  `Failed to find package 'tools'`，Build / Lint 在**预编译步**就红。真实 SDK / NDK / CMake
  由本地 composite action `./.github/actions/setup-android-toolchain` 负责。
- 子模块（LibRaw）经 `actions/checkout` 递归拉取；本地需
  `git submodule update --init --recursive`（走 SSH 可避开代理证书问题）。
- 本地工作树如果出现两个 LibRaw 子模块显示为 ` D`（deleted），
  用上面那条命令补回；**别 `git commit -a`**，否则会把子模块从仓库删掉。

### 5.2 发版一致性（**四者必须同时改**）

`app/build.gradle.kts` 的 `versionCode` / `versionName` → git tag → `AboutSheet` 显示
（`v${versionName} (${versionCode})`）→ `Github_CI.md` 记录。四者不一致就是发版事故。

### 5.3 本地 → GitHub：推送机制与 shell 纪律

> 🔴 **2026-10-07 更新：SSH 通道在本机已完全不可用，push/fetch 一律走 HTTPS。**
> 详见下面的「通道实测」。**不要再按老办法试 SSH**，那会白等 3~4 次超时。

#### 通道实测（2026-10-07）

| 通道 | 结果 |
|---|---|
| `ssh.github.com:443`（§1.3 老办法） | ❌ `Connection reset` / `Connection timed out`（TCP 能建，SSH 层被阻断） |
| `github.com:22` | ❌ `Connection refused` |
| `ssh.github.com` DNS | 只解析到 `20.205.243.160`（单IP，无备选） |
| `https://github.com` | ✅ **200，且无 MITM 证书问题** |
| 系统 credential manager | ✅ 已有 github.com 凭据（`credential.helper = manager`） |

⇒ **可用路径 = HTTPS**（凭据走系统管理器，仓库内仍零 `.env`、零 token）：

```bash
# 推送（不改仓库 remote 配置，只在这条命令上用 URL）
git push https://github.com/hifn123p/pixel-cake-app.git main
# 刷新远端跟踪引用并核对 sha
git fetch https://github.com/hifn123p/pixel-cake-app.git main:refs/remotes/origin/main
git rev-parse HEAD origin/main          # 两个 sha 必须一致
```

#### 🔴 `github.com` 的 connect 会被**抽样阻断** ⇒ push 必须带重试

2026-10-25 实测（发 v0.5.0 时）：

| 现象 | 说明 |
|---|---|
| `https://api.github.com` | ✅ 稳定 200 |
| `https://github.com`（git 端点） | ❌ `Failed to connect ... after 21s`（**connect 超时**，不是 TLS 或 HTTP 错误） |
| 同一 IP（`20.205.243.166`）用 python 直连 | ✅ 握手成功并返回 200 |
| 换 IP（`140.82.112.3` / `20.27.177.116` / `140.82.121.3`） | ✅ TLSv1.3 握手成功 |

⇒ 结论：**同一时刻不同 IP 的可达性不同，且同一 IP 的可达性随时间变化** ——
是链路层抽样阻断，不是配置错误、不是证书问题、也不是 hosts 黑洞。

⇒ **push 的正确姿势（两条一起用）**：

```bash
# 1) 轮换 IP（curloptResolve 只作用于本条命令，不改仓库/全局配置；git 2.53 支持）
git -c http.curloptResolve=github.com:443:140.82.112.3 \
    push https://github.com/hifn123p/pixel-cake-app.git main
# 2) 失败就重试（push 幂等，重试无害）
```

实测：直连 `github.com` 连推 12 次全失败，改用 `curloptResolve` 固定到
`140.82.112.3` 后**一次成功**。选 IP 的办法是先用 TLS 握手探一遍
（`socket.create_connection` + `ssl.wrap_socket(server_hostname='github.com')`），
握手成功的 IP 再交给 git。

⚠️ **别把「连不上」误判成「仓库/凭据/权限问题」** —— 先看错误类型：
`Failed to connect after Ns` = 链路层；`401/403` = 凭据；`SSL` = 证书/代理。

⚠️ 查 GitHub API（CI 状态 / job 日志）也走 HTTPS：`api.github.com` 同样是 200，
token 从 `git credential fill` 取，**只在进程内存里**，不落盘、不打印。
⚠️ job 日志端点会 **302 到 blob 签名 URL** —— 第二个请求**绝不能**再带
`Authorization` 头（会 401），所以要手动处理重定向。

<details><summary>老办法（SSH，当前已知不可用，留作网络恢复后的备选）</summary>

**⚠️ push 走 `ssh.github.com:443`**：本机 `hosts` 把 `github.com` 黑洞到 `127.0.0.1`，直连 22 端口 = refused。
**只在单条命令上临时覆盖，不改仓库 / 全局配置**：

```bash
GIT_SSH_COMMAND="ssh -o StrictHostKeyChecking=no -o ConnectTimeout=20 -p 443 -o HostName=ssh.github.com" \
  git push origin main
```

</details>

#### 其余推送纪律（仍然有效）

- **全量推送**：`git add -A` 提交**全部**改动，不挑拣、不逐项询问；
  **fast-forward，绝不 force push / 改历史**。
- ⚠️ **`git add -A` 之后必须确认子模块没被误删**（`git diff --cached --name-status | findstr LibRaw`
  应无输出）。两个子模块在 index 里是 `mode 160000` 的 gitlink，未初始化时目录为空 ——
  历史上在这里丢过子模块。**不要用 `git commit -a`**。
- **commit / tag 的消息一律走实体文件**：`git commit -F <msgfile>`（`tag` 同理）。
  - ⚠️ `-m` 里的**反引号会被 bash 当命令替换执行** ⇒ 消息里被反引号包住的标识符
    **静默消失**（还吐 `xxx: command not found`）；
  - ⚠️ `-F /dev/stdin` 在本机 shell **读不到**（`/proc/self/fd/0` 不存在）⇒ 必须写**真实文件**。
  - ⚠️ **必须写绝对路径**：`git commit -F .git/XXX.txt` 在本机解析异常（报「系统找不到指定的路径」），
    而 `git commit -F "D:/AI_Project/.git/XXX.txt"` 正常。
- ⚠️ **本机 shell 会重复执行同一条命令** ⇒ `git commit` 回显 `nothing to commit, working tree clean`
  是**假警报**（其实第一次已提交成功）；`git tag -a X` 报 `already exists` 是**已建好**。
  应对：commit / tag **拆成单独命令**，用 `git log` / `git rev-parse HEAD` /
  `git ls-remote --tags` 复核；push 重复无害。
- 汇报前用 `git rev-parse HEAD origin/main` 确认两个 sha 相同（工作树与远程对齐）。
- CI 轮询须**前台 + 长超时**（单次上限 1200s，超时按 `run_id` 续轮）。
- ⚠️ **PowerShell 传参的坑**（本机 shell 在 cmd / PowerShell 间会变）：
  - `| head -20`、`| grep` 这类 Unix 管道**不存在**，用 `| Out-String`；
  - `python -c "..."` 里的 **反引号会被 PowerShell 当转义符**、`$` 会被展开** ⇒ 代码里两者都不能出现**；
  - `git credential fill` 的多行输入经PowerShell 管道会丢字段（报 `missing protocol field`）⇒ 改用
    `python` 的 `subprocess.run(input=...)`，或把脚本写成文件。

### 5.4 发版两步走 + run 数规律

**两步走（切勿把代码与 tag 一起推）**：

1. 抬 `versionName` / `versionCode` → `commit` → `git push origin main` → **等 main run 全绿**；
2. 在**已验证的那个 commit** 上 `git tag -a vX.Y.Z -m "..."` → `git push origin vX.Y.Z`
   （触发 `Publish GitHub Release`）。自 R2 起 `publish` job 会先比对 tag 去 `v` 与 `versionName`，
   不一致直接失败，防手滑打错提交/打错号。
   打 tag 前先执行 `git fetch origin --tags && git rev-parse HEAD origin/main` 核对一致 ——
   2026-12-31 曾发生本地落后远端 3 个提交导致 `v0.10.0` 误打在旧提交上的事故（`docs/Github_CI.md` 已记例外）。

- ⚠️ **已推送的 tag 不可删 / 不可移**（`push --force --tags` 属历史改写）；
  发错版本就发**下一个**版本号。
- **发版 run 数规律**：顺利 = **2 个 run**（修复 + 抬版本一起 push → main 绿 → tag 绿）；
  **main 首轮红则 +1**（红 → 修复后绿 → tag 绿）；
  **引入从未编译过的新文件则更坏**（v0.4.5 = 4 个 run，错误逐层暴露；v0.4.6 = 3 个）。
- **每轮 CI 结果覆盖重写 `docs/Github_CI.md`**（job 表 + 报错 / 根因 / 修复 + 历史回归表），
  随全量推送一起提交。

### 5.5 已发布的 tag

tag 数量随发版增长，**不要背固定个数**（截至 2027-01-01 最新 tag 为 `v0.10.0` @ `8fe1522`）。
**判据一律现查**：`git tag --sort=-v:refname | head` 与 `git describe --tags`。

- ⚠️ **任何用作判据的记忆值，用前先 `git grep` / `git tag` 复核一次**。
  （曾两次因为「记着的版本号 / 尺寸」而误判，两次都是记忆过期，不是代码有问题。）
- 各版本的「这一版改了什么」以 `README.md` 版本历史表为准；本文件只记纪律，不记战报。

### 5.6 待真机验收清单

**唯一权威清单是 `docs/DEV_PLAN.md` §10**，本文件不另维护一份（两处各维护一份必然漂移）。

### 5.7 CI 红了怎么读（判据 + 常见误判）

- **拿日志首选 GitHub REST API（`curl --resolve`）**：查 run 列表 / `actions/runs/<id>/jobs` 看 job 结论，
  失败时下载 `actions/artifacts` 中 `assemble-debug-log-*` / `unit-tests-log-*` 的 zip（或直接看网页 Step Summary 的失败摘录）。
  注意 Git Bash 的 `/tmp` 与 Windows 原生 Python 的路径不互通，curl 的 `-o` 输出文件用 Windows 绝对路径传给 Python。
- **判「真编译错」vs「infra 抖动」**：`Build` 与 `Lint` **同时**报同一个 `e: ...kt:行:列`
  ⇒ 真编译错（改代码）；只有 Lint 挂、日志里**没有** `e:`（只有 `hs_err_pid*.log` 或 Maven 429）
  ⇒ infra 抖动，可重跑失败 job。
- **「本地静态闸门 total=0」≠ 能编译**：闸门查不出未 import 的 `rememberUpdatedState`、成员变量名拼写、
  尾随 lambda 绑错参数位置（加新参数在尾随 lambda 形参之前导致 `{ ... }` 被当成新参数传入）。
  改带尾随 lambda 的函数签名时：**新参数一律放在尾随 lambda 形参之前（或全部用 `isCancelled =` / `notesOut =` 具名传递）**，并把 `override` 函数实现里的默认参数值去掉（Kotlin 禁止 override 重声明默认值）。
- ⚠️ **`Unresolved reference 'X'` 与 `Argument type mismatch` 报在同一个「行:列」
  ⇒ 先怀疑 X 缺符号，别去追类型。** 实测：`imageEpoch` 因**局部变量前向引用**不可见，
  编译器把该标识符解析成同名候选（`MatchGroup?`），**连带**报出完全误导的类型不匹配。
  **修复 = 把声明搬到首次引用之前**（本例把「KDoc + 声明」整块上移）。**这条判据能省一整轮 CI。**
- **前向引用有两种，报错不同**：顶层 `val` 引用后声明的顶层 `val` =
  `Variable 'X' must be initialized`；**局部**变量按声明顺序可见，引用后声明者 =
  `Unresolved reference`（见 §1.6 第 4 条）。
- **`compileDebugKotlin` 挂 ⇒ `compileDebugUnitTestKotlin` 根本没跑**：修 main 编译错时
  **顺手把测试侧静态核一遍**，能省一整轮。
- **引入「从未编译过的新文件」后，第一轮大概率红**：只要文件在 `app/src` 下（哪怕 dead code、
  无调用点）就必须能编译 —— 要么先本地静态核，要么**预期 3~4 个 run**。

---

## §6 排障姿态（三句话）

1. **「只在拖动时出现、手指一停就消失」的画面缺陷** → 先怀疑「**半成品被提交**」，不要先怀疑算法。
   判据：缺陷是**一条位置每帧变化的直线 / 接缝**（不是重影、色偏、糊）。
   要洗清「带内并行」的嫌疑只需一处证据：**写回前有没有等齐所有分片**。
2. **「某个控件没文字」** → 先怀疑**颜色**（§2.5），别先怀疑布局。
3. **「内容挤成一堆」** → 先怀疑**容器**（§2.1），别先怀疑尺寸。

---

## §7 历史审查与批次台账（已归档）

> 2026-10-07 ~ 2026-11-29 的逐批审查战报（§7~§30：全量审查、UI 3.0 审计、v0.6.x~v0.9.x 各批次）
> 已从本文件移出，**不再作为现行依据**。仍生效的纪律已提炼到 §2 / §3 / §5 与各 `*_DESIGN.md`。
> 需要追溯某一批的判据或证据链时，在本机归档里查（不入库）：
> 历史全文按版本用 `git show <tag>:docs/ENGINEERING_NOTES.md`（如 `git show v0.9.7:docs/ENGINEERING_NOTES.md`）取回。

---

## §31 相机直连：全屏取景页 + Sony 远程扩展（v0.9.7，2026-12-12）

针对「真机一直连不上」与「连上之后看不到任何照片」两个问题，相机直连从底部 Sheet
重做成**全屏取景页**，并在标准 PTP 之上接入 Sony 的远程扩展（取景画面 / 遥控快门）。
代码已合入 main（`be17bdc` 合并、`3db4407` 补齐走查修复；原分支已删）；
走查证据在第 15 轮 run `49077247916`（2026-12-13，零失败断言；当时为 v0.9.6 界面）。脚本已按 v0.9.7 UI 改版 + PR #3 五类菜单适配，2026-12-27 第 24 轮 `52090516782` 全绿（62 PASS / 0 FAIL / 0 NOTE，强度环实测拖动与恢复默认 15 项逐项断言均通过）；走查分支已删，证据以 CI 工件保存。
⚠ **真机 USB 链路未验证** —— CI 与模拟器上不存在 USB 相机，下面标「真机」的几条只有实现、没有实证。

### 31.1 分层

| 层 | 文件 | 职责 |
|---|---|---|
| 传输 | `camera/PtpTransport.kt` | 命令 →（数据）→ 响应封装成一次事务；USB Bulk 读写、事件线程 |
| 协议逻辑 | `camera/SonyRemote.kt`（**纯 Kotlin**） | 属性码、`0x9209` 属性块解析、`GetExtDeviceInfo` 解析、JPEG 切帧 |
| 会话 | `camera/CameraSession.kt` | 握手 / 列图 / 拉图 / 取景帧 / 遥控快门；I/O 串行化 |
| 网关 | `camera/gateway/CameraGateway.kt` + `Real` / `Sim` | 界面唯一入口；`SimCameraGateway` 供演示模式与走查 |
| 状态 | `ui/camera/CameraController.kt` | 三个循环（见 31.3）；所有状态写入都在主线程 |
| 界面 | `ui/camera/CameraScreen.kt` + `CameraConnectPane` / `CameraSessionPane` | 连接页 / 会话页 |

旧实现（v0.9.5 的 `CameraPanel`，列表式底部 Sheet）已被替换。

### 31.2 传输层加固（针对「连不上」）

三处都对照两份 Sony 机型的 Android 实测实现与 libgphoto2 逐字核对过：

1. **整包对齐缓冲读**。Android 上一次 Bulk IN 读如果比设备发来的 USB 包短，余下的字节会被丢弃，
   PTP 流从此失步。旧实现「先读 12 字节包头、再读包体」正好撞上相机发来的 512 字节整包。
   现在读请求恒为端点最大包长的整数倍，多读的字节留在缓冲里给下一个容器。
2. **读到 Response 为止**。旧实现靠 `PtpProtocol.hasDataPhase` 查表决定读不读数据容器；
   Sony 扩展指令的数据阶段并无定表，猜错就是把 Response 当 Data 读、然后卡死。
3. **事务号**：`OpenSession` 用 0，其后从 1 递增（ISO 15740）。旧实现第一条事务从 1 起。

另：中断 IN 端点起守护线程持续排空（长期不排空可能让机身停摆）；
每条失败都带原因写入 `CAMERA` 日志。

### 31.3 取景与遥控快门

- **握手**：只在机身 `DeviceInfo` 声明了 `GetExtDeviceInfo`（0x9201）时才发 SDIO 两段握手
  （0x9201 / 0x9202）。没声明 = 机身不在 PC Remote 模式，不贸然发指令（会把本来能用的标准会话拖失步）。
- **属性块**（0x9209）：`u16 码 | u16 类型 | u8 get/set | u8 sony | 默认值 | 当前值 | u8 form | form 数据`；
  解析出电量 / 快门 / 光圈 / ISO / 曝光补偿。曝光补偿同时认标准码 `0x5010` 与 Sony 码 `0xD224`。
- **取景帧**：每帧 `GetObjectInfo(0xFFFFC002)` + `GetObject`，按建议偏移切出 JPEG。
  「这一帧没拿到」是常态（机身还没出下一帧），直接进下一轮；只有 `isBroken` 才算会话坏了。
- **遥控快门**：`ControlDevice`（0x9207）半按 → 全按 → 等合焦 ≤1s → 松开；
  扩展不可用时退回标准 `InitiateCapture`（0x100E）。
- **只读**：不写 `0x9205`（SetExtDevicePropValue）—— 有机型上会把机身的 Bulk OUT 管道卡死在 USB 层。
- **三个循环**（`CameraController`）：取景（随机身出帧，≈10fps）/ 状态（400ms）/ 自动出片（事件唤醒或 2.5s）。
  三者共用一条 USB 会话，节拍刻意错开；离开相机页即 `shutdown()` 释放会话。
- **会话页界面（main 现状）**：取景画面沉浸式占满上部，角上只留连接状态（LIVE）/ 当前出片预设（右上）/ 曝光（左下）；
  遥控快门是取景区**右下角的悬浮按钮**（`FloatingShutter`，68dp，读屏名「遥控快门」），只在能力表声明遥控开关量
  （`gateway.shutterCapable`）且连接未断时出现，与「取景是否可用」分开门控；电量 / 卡内张数 HUD 不再叠在手机上（机身上看）。
  v0.9.7 发版提交（`ba9e2b4`）曾整键去掉手机端快门，其后在 main 上以上述悬浮钮补回（未真机验证）。

### 31.4 走查截图暴露的三处版式问题（均已修）

| 现象 | 根因 | 修复 |
|---|---|---|
| 首页底部 Tab 条压在相机页上 | 相机页挂在 `HomeScreen` 里，而首页画在外壳的留白内容区里 | 提升为路由 `AppScreen.Camera`，由 `AppRoot` 画在外壳**之上**；首页在下面保持组合 |
| 拍完的新片落在缩略图栏视口外 | `LazyRow` 按 key 锚定「原来排第一的那张」 | 最新句柄一变就 `animateScrollToItem(0)` |
| 吸底操作条的按钮下透出下面的内容 | 整条铺的是透明渐变，操作条很矮，透明段正好压在按钮下 | 按钮区改实心底，渐变只保留上方 16dp |

「首页在下面保持组合」是刻意的：若相机页替换首页，返回时首页重建，它的「接入后自动打开」
到场探测发现相机还插着，会把刚关掉的相机页立刻又推回来。

### 31.5 连接行为

- **开页即连**：打开相机页 / 点「重新检测」时，场上有**已授权**的 Sony 机身就直接连。
  未授权仍留给用户点 —— 授权框必须由显式动作触发。
- **拔线即关会话**并回到连接页：不关的后果是「拔了重插连不上」（重插时看到还有会话就跳过连接）。
  批量出片进行中不打断，收场后再关。
- **插拔广播按设备比对**（`EXTRA_DEVICE`）：动的是别的 USB 设备（U 盘 / 扩展坞）只刷新列表，
  不关相机会话、也不替用户发起连接。
- 动线 `Workspace → Camera → Editor`：修完返回仍回到相机页。

### 31.6 验证到了什么、没验证什么

| 项 | 状态 |
|---|---|
| 编译 / Lint / 404 单测（其中相机相关 60 个）/ 模拟器走查 | ✅ 两轮全绿（run `48927135536`、`48947096076`） |
| 走查相机段 10 条断言 | ✅ 连接页与取景页不再露出 Tab 条；新片在缩略图栏最左；批量完成提示可见；断开后回到连接页 |
| 真机：USB 握手、取景帧、遥控快门、拔线重连 | ❌ **未验证**（模拟器走的是演示模式，画面由程序生成） |
| 调试包 | run `48947096076` 起产出 `pixelcake-debug-<sha>` 工件（33.6 MB） |

演示模式只在 debug 构建露出入口；界面、三个循环与出片走的是与真机相同的一条链路。

### 31.7 走查脚本的两处修正

- **尾段的多余返回**：模型中心是一个 `ModalBottomSheet`，一下返回即关；脚本却连按两下
  （v0.7.2 时写的），第二下落在工作台根上，App 直接退到桌面 —— 截图 `66` 里一直是系统桌面，
  「恢复默认 → 回调色台 → 导入 tiny.jpg」整段从没被走查过。改成一下返回，另加掉出 App 时的自愈。
- **「相机页开了」的判据**：首页上也有「相机直连」胶囊，只按文案判会把没打开的首页当成相机页，
  收尾那一下返回就会退出 App。改看首页 Tab 条是否还在。

### 31.8 遗留

- **真机验证**（机身 USB 设为 PC Remote、手机打开 OTG）：握手停在哪一步、取景帧率、遥控快门回执。
- `PtpProtocol.hasDataPhase` 已不再参与传输路径，仅为诊断与单测保留。
- 走查编辑器段原有 7 条恒为 False 的断言 + 3 条 NOT FOUND，逐条核实后**全部是脚本断言旧版界面**，
  App 行为正常（见 §31.9）。其中「强度环」一条降级为记录（环确实存在，只是滚不进视口）；
  2026-12-27 第 24 轮 `52090516782` 起脚本滚过整张预设网格（53 张卡之后）实测拖动 100% → 50%，已转关键断言并全绿。
- 「青橙对比」等 cube LUT 是低幅度分级：在走查用的合成测试图上，各色块偏移只有 0.02~0.045/通道，
  肉眼几乎看不出 —— 截图里「选了滤镜画面没变」属正常，不代表 LUT 未生效。

### 31.9 走查断言核实（2026-12-12 ~ 13，13 轮 CI）

走查断言绑定界面文案与控件位置，界面一改就静默失效；而工作流原先不因 `False` 变红，
「一直 False」会被当成背景噪声。这一轮把编辑器段的每条失败断言逐个对照 dump / 截图 / 源码核实。

| 断言 | 核实结论 | 结果 |
|---|---|---|
| `RECEIPT SHOWN` | 判据要「已导出」+「分享」；UI 3.1 的导出面板成功后是「已导出（全分辨率）」+「再导一次」 | ✅ 改判据后转绿 |
| `SESSION PILL` | 预期停在首页胶囊；实际冷启动有存档就**直接恢复进编辑器** | ✅ 改判据后转绿 |
| 预设应用 | 「点第一张 ImageView」点中的是排在最前的「原图」卡，预设从未套上 | ✅ 按名字点后转绿 |
| `LUT INTENSITY SLIDER` | 滑块在 14 个滤镜 chip 之后，内容区约 300px，不滚动就在视口外 | ✅ 上滑后转绿 |
| `DECK COLLAPSED` | 「拖手柄收起」是 v0.7.4 交互；现在收起只由双指捏合触发，脚本模拟不了 | ✅ 改断言「点手柄切高度」后转绿 |
| `STEPPER` | 步进钮只属于 `ParamSlider`，而这一步停在曲线页（无滑块） | ✅ 切到明暗页后转绿 |
| 设置页 `MODEL STATS ROW` | 「推理次数」在模型中心 Sheet 里，不在首屏 | ✅ 删除该条，换相机组文案断言 |
| `31_rotate` | v0.7.4 起「旋转」已迁入**历史面板头部**，顶栏没有它 | ✅ 先开历史再点 |
| `36/38_pick_*` | 低端模拟器（`tier=low`）加载不了 ML 对象识别模型，参数页明写「对象识别不可用，仅支持整图」，点选按钮**根本不渲染** | ✅ 按能力跳过并注明原因 |
| `DIAL`（强度环） | 预设**确实套上了**（截图有高亮 + 勾选）；环按 `activePresetId != "none"` 渲染，但它在整张预设网格（53 张卡 ≈ 18 行）之后、内容区仅约 300px，旧脚本 5 次上滑滚不到 | ✅ 第 24 轮 `52090516782` 全绿：语义文本指纹连续两次不变判到底（最多 30 步），`if dial is not None:` 判空，按角度映射拖到 50% 并核对读数（100% → 50%） |

### 31.10 走查的「假绿」：导入失败时整轮仍报成功

第 11、12 两轮整轮崩在 SAF 导入（`Pictures` / `相册` 三路全空、`EDITOR OPEN: False`），
后面 100+ 步全是 NOT FOUND，但工作流报 **success** —— 脚本用 `|| true` 吞掉退出码，
一份「全红但结论为空」的证据被当成绿色结果。**假绿比红更难发现。**

已修：

1. 脚本在编辑器没打开时打印已有结论、写 `audit-art/abort-import-failed.flag` 并提前结束（不再空跑 100+ 步）。
2. 工作流新增 `Fail if walkthrough aborted at import`，看到标记 `exit 1`；放在**证据上传之后**，失败证据仍会回传。
3. 三次导入失败后先轮询 MediaStore 直到被测图出现（最多 60s），再补两次 —— 第 13 轮据此从「整轮报废」恢复为完整走查。

> 根因是被测图库尚未扫进 MediaStore（第 10 轮同代码能过、11/12 连败），属环境滞后而非代码问题。

### 31.11 收敛结果（2026-12-13，第 15 轮 run 49077247916）

导入 → 编辑 → 导出 → 相机 → 设置的完整走查 **零失败项**（137 行日志中无 `False` / `NOT FOUND`）：

- 相机段 10 条断言全绿；编辑器段的过期断言全部按当前界面改写后转绿；
- 仅剩两条**记录项**（非失败）：强度环滚不进 300px 视口（第 24 轮起已滚到底实测并转关键断言，见 §31.9）、模拟器不支持对象识别而跳过点选验证。

> 从第 6 轮首次跑通编辑器段，到第 15 轮零失败，共 10 轮 CI。其中 3 轮因环境滞后或假绿而报废 ——
> 「假绿」已在本轮加上防护（§31.10）。
### 31.12 阶段0批次A：五项 P0 修复与真机诊断日志（2026-12-25）

依据 2026-12-25 两份审计（01 相机链路 P0×4、02 编辑/ML/工程 P0×1）。本批只做
P0 止血 + 诊断日志，落笔时**不改自动流水线本身**（`CameraBatch` 传 `mask = null`，只套预设调色+追色）；
**批次B 已随同一合并（PR #1，`e1b220e`）接入自动精修**，见 §31.13 —— `CameraBatch` 不再传 `mask = null`。
取消仍只在文件边界判断。

| # | 来源 | 行为变化（修复后） |
|---|---|---|
| 1 | 01 P0-1 | 握手后**不再自动写 0x9205 主机优先**。开关在设置页「连接时写主机优先（0x9205）」（`AppSettings` 持久化），**默认关**；首次真机先走只读链路（握手→属性块→取景→快门），确认只读链路通了再单独打开开关验证写优先，且写前先打 step 日志，卡死能定位到这一步。 |
| 2 | 01 P0-2 | 自动出片**基线失败与空卡可区分**：基线句柄查询失败（无存储/异常/DeviceBusy 等）时**不进入轮询、不导出**，界面明确报错并可重试播种；只有基线查询成功（哪怕结果为空）才进入自动出片。杜绝「基线那轮失败、下一轮恢复 → 全卡旧片当新片批量导出」。 |
| 3 | 01 P0-3 | **能力表门控接线**：Ready 不再等于可取景——按能力表声明拆分状态/取景/快门可用性，各入口先判能力再发指令；D221 取景就绪等待超时不再是终局 Unavailable，降级为试拉帧/慢速重试，取景不可用时退为只传图并说明原因。 |
| 4 | 01 P0-4 | **SessionAlreadyOpen 有恢复路径**：OpenSession 撞 `0x201E` 时先尝试 CloseSession 再重试 OpenSession 一次；仍失败给出「请拔插 USB / 重启机身」的明确文案。目标是 App 被强杀后不拔线可重连。 |
| 5 | 02 P0-1 | **release 签名闸门恢复**：`app/build.gradle.kts` 中 `assembleRelease`/`bundleRelease` 的 `doFirst` 在无 release 签名配置时明确失败（此前条件被写成恒假、闸门实际失效，无签名会静默用仓库公开的 debug 密钥签 release）。逃生舱为显式 `-PallowDebugSignedRelease=true`，**默认关**，仅本地实验、绝不分发。CI release job 另加一步 `apksigner verify --print-certs` 断言证书非 Android Debug（缺 apksigner/APK 同样失败，不跳过），指纹打进 job summary。 |

真机验收看哪些日志（`DebugLog` 的 `CAMERA` 标签，调试日志文件内 grep）：

- 连接段：搜 `握手成功`（含指令/事件/属性计数与取景能力声明）、`主机优先`
  （默认关时不应出现已设置；单独开开关时看写前/写后两行）、
  `SessionAlreadyOpen`（撞码后应能看到 CloseSession+重试或明确指引）。
- 自动出片段：搜基线相关行——基线失败时应看到明确失败/不进轮询的记录，
  且**零导出**；基线成功后才出现新片处理行。
- 批量段（`CameraBatch`，本批新增）：`batch start`（总数/预设/长边）→
  每张 `batch item start`（序号/文件名/句柄/RAW 或 JPEG/预设）→
  `batch download ok`（字节/拉取耗时/速率）→ `batch render ok`
  （尺寸/解码与渲染耗时）→ `batch export ok`（导出耗时）→
  `batch item done`（单张总耗时与阶段拆分）→ `batch summary`
  （成功/失败/取消/总耗时/平均单张）。失败统一为 `batch item failed`，
  带 `stage=`（准备/拉取/渲染/导出/处理）+ 原因 + `hint=` 下一步提示，
  按 stage 分流排查；取消为 `batch cancelled at file boundary`。

⚠️ **未真机验证声明**：本批全部为静态修复 + CI 编译/单测口径，Sony 机身
USB 真机链路（握手、取景、快门、基线、批量出片）仍未验证（同 §31.6）；
上表「行为变化」是代码层面的预期行为，真机结论以首次验收日志为准，
验收后回填本节。

### 31.13 批次B：自动 AI 修图流水线 MVP（2026-12-25 落地，已随 PR #1 合并 main、CI 编译通过；未真机验证）

依据 2026-12-25 审计 01 P1-1/P1-2/P1-4、02 P1-1/P1-2/P1-3/P1-7（最小防护）。
用户决定：暂时没有真机、先完成开发、预留关键日志、后续真机测试；强度默认保守。
本批在批次A 分支上续做，落笔时未推送、未改版本号、本地无 Android 环境未编译；
现已随 PR #1（`e1b220e`）合并 main，由 CI 编译并通过单测（run `51772879467`，430 项）。
以下行为均为代码层预期，真机结论以验收日志为准。

数据流：下载落盘 → `AutoRetouchAnalyzer` 代理分析（JPEG 缩全幅、RAW 取内嵌
预览并按 EXIF 方向烘焙，代理 ≤1024 长边）→ `MlFaceProvider` 人脸 +
`MlMaskProvider` 皮肤分割 → `AutoRetouchPolicy` 决策（已精修/仅调色+原因）→
`AutoParams` 皮肤加权小幅修正（仅已精修时）→ 既有渲染入口
（RAW `renderLinearFile` 分带 / JPEG `renderIntoSrgb`）→ 导出相册。
蒙版是 256² 低分网格按归一化坐标采样，不物化全幅蒙版。

| 项 | 口径 |
|---|---|
| 磨皮强度 | 预设值封顶 0.35；预设为 0 时默认 0.25；半径归一化封顶 0.02 |
| 多人保护（02 P1-7 最小） | ≥2 张脸：磨皮 ×0.6 且封顶 0.20，日志标注「多人：磨皮降档、液化禁用」；不做实例分离 |
| 液化 | 自动流水线**恒关**（无人盯锚点，错位是不可逆形变；手动编辑器不受影响） |
| 追色 | 只沿用预设参考，强度封顶 0.6；仅调色时也执行（不依赖蒙版） |
| 自动参数 v2（02 P1-3；v1 口径已由 `fb527a9` 取代，缘由见 §31.14） | 预设基底 + 原图皮肤统计（经 sRGB→线性换算，与渲染的线性光曝光同口径）：肤色亮度落在带 [0.045, 0.62] 内**不动**，出带才向带边拉一半，死区 0.08 EV、封顶 ±0.35 EV；白平衡只修 R/B 出 [1.15, 1.85] 的明显偏色，封顶 ±0.06。不接 `AutoEnhance`（看已编辑图、连点自撤销） |
| 降级矩阵 | 自动精修关闭 / 代理方向不一致 / 人脸检测不可用 / 未检测到人脸 / 人脸置信 <0.70 / 皮肤蒙版不可用 / 覆盖 <0.5% 或 >75% / RAW 预览不可用 / 分析异常 → 仅调色 + 原因进状态行与日志，不静默降级、不拿全幅蒙版冒充 |
| 分割 letterbox（02 P1-2） | 输入与人脸检测同口径 letterbox（黑边），概率网格有效内容居中；`MlSkinMask`/`ObjectMask` 采样、`ObjectMasks.scopeAt`/`coveredScopes` 全部经 `LetterboxTransform.gridX/gridY` 换算，边缘钳到内容像素中心不混补边 |
| 附带修复 | `MlFaceProvider` 的 `getPixels` 参数序错误：letterbox 偏移曾被传进源图 x/y（offset 是数组偏移），非方形图越界抛异常被吞成「检测不可用」——人脸检测此前在横/竖幅图上实际跑不通。本批两处 Provider 一并改正确写法 |
| 可靠性（01 P1-2） | `releaseForRetry` 接线：系留拉取/导出失败交还句柄下轮重试（上限 3、坏对象记账不回退），解码/渲染确定性失败不重试；成功 `markDone` 清失败计数。只下载模式拉取失败同样交还 |
| 互斥（01 P1-4） | 手动批量 / 系留自动出片 / 单张拉取共用 `outputMutex` 串行（等待方排队、界面明示）；临时文件带句柄+唯一后缀，同名不互踩；结果按句柄对齐已导出记账 |
| 设置 | 新增「自动出片 AI 精修」开关（`cameraAutoRetouch`，默认开、保守），进 `reset()`（PR #3 后 15 项，含详细调试日志 / 白平衡氛围档 / 预设强度自适应）；新增键无需迁移 |
| 状态可见 | 每张状态（已精修/仅调色+原因）进 `ItemResult.status`、批量摘要、系留诊断行与 lastShot |

真机验收 grep（`CAMERA`/`ML` 标签）：

- `auto retouch analyze`：每张一行——`faces/topScore/coveragePct/status/reason/
  smoothing/liquify=off/colorRef/expDeltaEv/tempDelta/analyzeMs`，与画面核对
  （有人脸应已精修、无人脸应仅调色且原因对得上）；
- `auto retouch raw proxy`：竖拍 RAW 的 `orientation/proxy` 应为竖幅，
  若 `status=仅调色（代理图方向与原图不一致）` 说明内嵌预览方向口径与
  LibRaw flip 不一致，先看这行再改；
- `segment letterbox`（ML）：`src/scaled/offset` 与宽高比对得上；
- `face detect ready`（ML）：横/竖幅图应能出脸（getPixels 修复的验收点）；
- 失败重试：`tether batch failed` 带 `retryable/failCount`，诊断行有
  「将在下轮重试」；互斥：手动批量与自动出片同时触发时后者排队、
  临时文件不互踩、同一张不重复导出。

⚠️ 未验证边界：未真机（Sony USB 链路、模型在
A7C II 实拍图上的检出率/覆盖率、竖拍 RAW 方向、33MP 内存峰值均待验收）；
保守强度数值是先验值，真机看图后可能要调。FTP 通道、组一致性同步、
Face Landmarker、生成式模型不在本批。

### 31.14 批次C：自动修图口径 + 相机自动化补强（2026-12-26，已推 main，CI 编译与单测通过；未真机验证）

依据 2026-12-26 相机自动化走查（用户要求「继续优化，重点围绕自动修图和相机自动化能力」）。
落笔时本地无 Android 环境未编译；推送后首轮 run `51920462375` 在 `HandleQueryMerge.kt:24`
挂编译错（`List<List<Int>?>` 直接 `flatten()`，标准库无此重载），改 `mapNotNull` 后
run `51921748809`（`c65133e`）**全绿**：Build（assembleDebug + 单测）/ Lint / Check signing /
Signed Release。以下为代码层口径；行为结论以真机验收日志为准。

**自动修图**（`fb527a9`，纯 Kotlin + JVM 单测）

| 项 | 口径 |
|---|---|
| 自动参数 v2 | v1 拿 sRGB **编码值**与单一目标 0.46 比较算 EV、却按**线性光**施加（实际修正量不到名义值一半），且目标值比正常肤色暗得多：曝光正常的浅肤色被压暗到封顶、深肤色被当成欠曝提亮。v2 把皮肤均值经 `srgbToLinear` 换算成线性亮度，与渲染同口径；正常肤色落在带 [0.045, 0.62] 内**不动**，出带才向带边拉一半（死区 0.08 EV、封顶 ±0.35 EV）—— 只救明显错的曝光 |
| 置信门槛 | `AutoRetouchPolicy.topScore` 取全部人脸的**最高分**：`MlFaceProvider.facesFor` 按面积降序，`first()` 是最大的脸而不是最可信的（前景虚化 / 大侧脸分数偏低时会把好照片误判成「人脸置信低」）。`face detect ready` 日志带 `maxScore` |
| 方向核对两道闸 | 渲染前 `aspectMatches(allowRotated = true)`：允许 90° 差异（竖拍 RAW 的代理是竖幅、相机在 ObjectInfo 里上报的可能是未旋转的传感器尺寸，严格比较会把每张竖拍都降级），只拦真正的画幅不一致（16:9 裁切的预览 vs 3:2）。渲染后**严格**核对（`allowRotated = false`）：成片与代理图真的不同向就重新渲染一次只调色，状态「仅调色（成片方向与代理图不一致）」—— 蒙版贴错位置比不磨更糟 |

**相机自动化**

| 项 | 口径 |
|---|---|
| `TetherProcessor` v2 | **处理完才记账**：交付 = 在途，成功 `markDone` / 确定性失败 `markFailed` / 重试到头才终结；循环重启 `releaseInFlight()` 把在途的放回候选。读不到 ObjectInfo 先按瞬时失败重试（事件刚到时机身常忙），连续 2 次才当坏对象。RAW+JPEG 同主干配对（`PairPreference`，默认 `PREFER_RAW`）：同轮到齐直接配对；先到的已出片、后到的另一格式跳过；观察到双格式之后非优选成员单独到达暂缓一轮等搭档；优选成员最终失败时搭档放回当备胎 |
| 控制器接线 | 记账按网关保存（`CameraController.tetherProcessor`，`adopt()` 换机身时作废），基线每会话只播一次 —— 拨一下「拍完自动出片」开关、离开相机页不再丢单，开关关着时拍的重新打开后照常出片。单张处理抛异常 `releaseForRetry`（有上界）并照常进列表；单轮异常不退出循环（下轮继续，首条与每 10 条记一行）；非重试失败走 `markFailed`；`adopt()` 清 `thumbFailed`、复位两个 ML Provider 的单槽缓存（顺带复位「本次会话禁用」）；默认预设不存在时留一行诊断 |
| 全卡轮询 | `RealCameraGateway.objectHandles()` 遍历 `storageIds` 逐卡查询后 `HandleQueryMerge` 合并，任一卡失败整体算失败（不进轮询）：双卡机身写到第二张卡的新片此前永远不会自动出片 |
| 导出 EXIF | `CameraBatch.export` 把原片 `Uri` 作为 `exifFrom` 传给 `Exporter`：联机出片同样回写机身 / 拍摄参数 / 时间（EXIF 失败只打 WARN，不让导出失败） |
| 取景日志 | `PtpTransport.logTransaction` 不再逐条 DEBUG（取景每帧一次事务，2 MB 日志环十几分钟写满）：每种操作前 3 条逐条，之后只记失败与慢事务（≥3 s，GetObject 下载除外），每 600 条一行 `ptp txn summary`（各操作条数 / 失败数 / 最慢） |
| 挑片 | 胶片条「全选」下方新增「选星标 · N」「选未出片 · N」芯片（`PhotoSelection`：目标已正好选中时再点是取消）；自动出片救不回来的，两下就能选中补出 |

真机验收 grep（`CAMERA` 标签）：

- `tether loop resumed`（`resumed=N`）/ 诊断行「自动出片已恢复：上次没处理完的 N 张重新出片」：
  出片中途拨一下开关再打开，这张应补出且只出一次；
- `双格式配对：#…出片，#…跳过` / `暂缓一轮` / `改用它的另一格式`：
  RAW+JPEG 机身一次快门只出一张，优选那张失败时有备胎；
- `object handles query rejected`（`storages=N`）：双卡机身一张卡查询被拒；
- `raw render orientation differs from proxy -> toning only`：出现即说明 LibRaw flip
  与 EXIF 口径不一致，看同一行的 `proxy/render` 尺寸；
- `tether round failed, continuing` / `tether process crashed`：异常后自动出片仍在继续；
- 长时间取景后 `CAMERA` 日志里 `ptp txn` 只有个别几行、`ptp txn summary` 每分钟左右一行；
- 联机导出的 JPEG 属性里有相机型号与拍摄参数。

⚠️ 未验证边界：`aspectMatches` 的 90° 假设、双格式机身的两个事件到达顺序均待确认
（挑片芯片已由 2026-12-27 第 24 轮走查 `CAMERA PICK CHIPS` 验证）；真机 USB 链路、模型检出率仍待验收。
间隔拍摄（intervalometer）未做：遥控快门路径尚未在真机上验证，不叠加未经验证的自动连拍。

### 31.15 批次D / v0.9.8：详细调试日志 + 仓库清理与归档（2026-12-26，未真机验证）

用户准备真机测试，要求「日志输出调试内容可以增加一些」，同时「清理干净文件、归档历史、发布 0.9.8」。

**详细调试日志**（`DebugLog.v`，设置页「详细调试日志」开关，默认开；关掉后只剩常规 INFO/WARN/ERROR）

| 位置 | 新增的详细行（DEBUG 级） |
|---|---|
| `CameraController.runStatusLoop` | `sony state tick`：每约 4 秒（10 次轮询）一行完整状态快照 —— 电量 / 曝光 / D221 / 对焦 / 对象计数 / 记录条数 |
| `CameraController.runTetherLoop` | `tether round`：每轮（事件或 2.5s 节拍）一行 —— 触发源 / 卡上对象数 / 本轮新片数 / 已终结数 |
| `CameraController.ensureThumb` | `thumb failed`：缩略图读不出（占位圈转不停）的句柄 |
| `CameraSession` | `thumb unavailable` / `object info unavailable`：缩略图与对象信息读不到时的响应名与字节数 |
| `PtpTransport.logTransaction` | 详细模式下每种操作前 3 条之后的常规事务也逐条 `ptp txn`（取景帧 `GetObject` 除外，仍只靠汇总）；失败 / 慢事务照常 WARN |
| `AutoRetouchAnalyzer` | `auto retouch skin stats`：皮肤 sRGB 均值 / 编码亮度 / 线性亮度 / 覆盖率 / 是否可信 / 最终 EV 与温度修正；无统计时 `stats=unavailable` |
| `MlFaceProvider` | `face boxes`：每张脸的框与分数（`x0,y0-x1,y1@score`） |
| `MlMaskProvider` | `skin mask detail`：源图尺寸 / 网格边长 / 是否 letterbox |
| `CameraBatch` | `batch render params`：每张成片进渲染时的实际参数（状态 / 原因 / 磨皮强度 / 半径 / 是否有蒙版 / 曝光 / 对比 / 温度 / 色调 / 鲜艳 / 饱和 / 追色参考与强度） |

- 开关下发：`MainActivity` 在 `setContent` 里 `LaunchedEffect(settings.verboseLog) { DebugLog.setVerbose(...) }`；
  `AppSettings.verboseLog` 默认 `true`，进 `reset()`（12 → 13 项，设置页恢复默认弹窗文案同步；PR #3 批次 G 再加白平衡氛围档 / 预设强度自适应 → 15 项，弹窗与走查断言同步）。
- 导出：`DebugLog.export` 有轮转后的上一份（`log_<session>.old.txt`）时改用 `ACTION_SEND_MULTIPLE`
  一并分享（`ArrayList<Uri>` 走 API 33+ 的带类型 `putParcelableArrayListExtra` 重载）。

**清理与归档**

- `audit-art/`（2026-11-21 的走查证据，138 个文件 / 17MB，自 2026-12-13 起已被 `.gitignore` 屏蔽但仍在索引里）
  `git rm --cached` 移出仓库；历史提交里仍可 `git show 9623bb6:audit-art/<path>` 取回。
- `docs/UI3.0.html`（被 UI3.1 取代的上一版设计稿）已移出仓库索引，`git show v0.9.7:docs/UI3.0.html` 可取回；
  README / DEV_PLAN / UI_DESIGN / ENGINEERING_NOTES §2.6 / UI3.1.html 页脚的引用同步改为「已归档 + 取回方式」。
- `scripts/nuke_gradle_caches.ps1` 无任何引用（工作流里是内联命令）→ 删除。
- 本地 `.workbuddy/_d.txt` / `_g.txt` / `tmp/` / `tools/__pycache__` 清理（不入库）。

**真机测试注意**

- 设置页「详细调试日志」默认开；日志 2MB 滚动，满后 `导出调试日志` 会同时分享当前与上一份。
- 详细日志里的 `auto retouch skin stats` 与 `batch render params` 是核对「已精修/仅调色」与成片是否相符的第一手证据。

### 31.16 批次 E–H 合并：差距全量修复 D–H（PR #3，2026-12-26 合并 main；未真机验证）

来源：PR #3（`dev/gap-fix` → main，merge commit `5157da2`，CI run `51962509237` 验证合并后 main）。
施工依据为 PR #3 当时的临时审计文档（不入库，阶段性审计稿按约定完成后移除）；**长期口径已迁入本节与
`UI_DESIGN.md` / `ONDEVICE_MODEL_PLAN.md`**。

| 批次 | 内容 | 关键文件 / 口径 |
|---|---|---|
| D 菜单精简 | 编辑器一级 6 → **5 类**：`AI精修`（默认落点）/ `滤镜` / `调色` / `细节` / `工具`；81 项参数引擎不删，收进二级/高级折叠 | `EditorToolbar.EditorCategory` / `Rail` / `ParamPanel` / `EditorScreen`；作用域映射：调色/工具 `Layerable`、细节 `WholeImageOnly`、AI/滤镜 `NotApplicable` |
| E 美颜先行 | 美白提亮（`SkinEnhance`）+ 自动祛痘（`SkinEnhance` 高频残差异常）+ 人物属性分档（`PersonProfile`：自动/女/男/儿童/长辈） | 皮肤蒙版内生效，`mask=null` 不执行；旧 JSON 新字段带默认值；自动流水线保守档 |
| F 478 点关键点 | `face_landmarks_detector.tflite`（2,553,590 B，Apache-2.0，从官方 `face_landmarker.task` 原样提取，见 root `NOTICE` 第 5 条） | `FaceLandmarks` 纯几何 + `MlLandmarkProvider` / `LiteRtFaceLandmarkModel` + `FaceDetail`（眼下/虹膜/牙齿）+ `LandmarkLiquify`（瘦鼻/颧骨/下颌线）+ `Beauty` 逐脸锚点；模型缺失/未检出 ⇒ 三项归零 + `landmarkNote` 标注；五官修形自动恒关（同液化口径） |
| G 适配与一致性 | 场景五类启发式（`SceneClassifier`）、预设强度自适应（`PresetAdapt`）、追色肤色保护（`ColorTransfer.applyWithStats`）、组级肤色统一（`GroupConsistency` + `GroupBaseline`）、白平衡标准/氛围双模式 | 锚 = 首张成功精修或用户选定基准张（不回溯），断开/换机身/换预设重置自动锚；相机页「组级一致性」行与编辑器 AI 页共用同一锚；CAMERA 日志 kv 增 `scene/sceneConf/presetUsed/adaptFactor/wbMode/anchor/driftEv/driftTemp` |
| H 评估与轻量项 | 瘦腰/瘦臂/拉腿（`BodyShaping`）、唇色/腮红轻妆（`LightMakeup`）、姿态模型评估（**结论：本批不引入**） | 瘦身/拉腿/轻妆在自动流水线**恒关**（日志 `bodyShaping=off/makeup=off`）；拉腿背景保护超门槛降级；姿态模型后续引入计划已改口径并迁移至 `ONDEVICE_MODEL_PLAN.md` M8 |

自动流水线保守接入与降级标注：新增 `brighten/blemish/landmarks/underEye/eyeSparkle/teeth/
landmarkNote/shaping/bodyShaping/makeup/personAttr/liquifyMult` 等日志 kv；任何模型不可用/未检出
均标注原因，不静默降级。单测 463 → **547**（GroupConsistency / PersonProfile / SceneClassifier /
BodyShaping / FaceDetail / LightMakeup / SkinEnhance / FaceLandmarks 等）。

⚠️ 未验证边界：模型落点、美颜观感、组级漂移均待真机验收；菜单改版与走查脚本断言已由
2026-12-27 模拟器走查第 24 轮全绿覆盖（脚本已按 5 类菜单 / 新设置页适配，见 `Github_CI.md` §1.1）。

### 31.17 下一步工作建议（2027-01-01 更新：发 v0.11.0 与真机验收优先）

本轮 2027-01-01 审计整改（R1~R5）已把确定性 UI/状态问题、走查护栏、许可与 CI 问题收口，并落地联机修后代理图预览。
接下来的推荐顺序：

1. **发布 v0.11.0 并做真机验收**（按 `DEV_PLAN.md` §10 清单：编辑器新交互 + Sony A7C II USB 握手/取景/快门/自动修图/修后预览对比/长批量内存）。
2. **按路线门槛推进后续能力**：优先评估 F2（几何矫正/局部控制点与画笔，纯算法无需新模型）与 F1（频率分离磨皮），再按实拍痛点决定 F4（BlazePose 身材）/ F5（背景非生成式）/ F3（修复画笔）。F6（高位深导出）留作架构中期项。
3. **联机工程底座补账**：真机确认 USB 下载耗时后再优化取景互卡；长批量场景加 WorkManager/前台服务保活与跨会话「已出片」持久化。

### 31.18 联机预览的纪律与未验证边界（2027-01-01 更新：修后预览已落地，USB 与后台仍挂账）

> 目录锚点兼容说明：标题正文已更新，目录链接文字保留原锚点描述不影响阅读（本目录不依赖自动中文锚点）。

来源：用户要求「联机主要是预览参数和效果」并拍板保留「代理图 + 参数记录」。代码已随 v0.11.0 R3 落地（`CameraPreviewStore`、`CameraBatch`、`CameraController`、`CameraSessionPane`）。

#### 31.18.1 落地后的实现口径

1. **修后代理图存 `filesDir/camera_previews`，不放 `cacheDir/camera`**：后者有 1 小时自动清理（`pruneOldFiles`），代理图是给用户回看的结果记录，不能被定时清理误删。每条上限 300 条，超出按时间淘汰最旧并删文件。
2. **缓存 key 与文件句柄**：索引以 `handle: Int` 为主键，落盘 `index.json` 记录 `proxyFileName`/`originalFileName`/`presetName`/`status`/`paramSummary`/`updatedAtMs`；位图只从文件解码加载，**绝不按 Bitmap 实例身份做缓存键**（沿用 §3.5）。重连 `adopt()` 时清空内存 `retouchedThumbs` 并从 `index.json` 恢复（不同机身 handle 可能重用，所以重连加载的是本机历史预览索引——后续如需严格按机身 SN 隔离目录，在 `CameraPreviewStore.dir` 加 sessionTag 即可）。
3. **演示网关跑真管线但不写相册**：`SimCameraGateway.batch` 用 `SimScene.draw` 生成原图 → `EditEngine.renderIntoSrgb` 跑预设调色与精修 → `CameraPreviewStore.save` 落盘，`ItemResult.outUri = null`、`message = "演示模式：已生成修后预览（未写入相册）"`，状态如实标注「（演示管线）」。演示网关没有走 RAW LibRaw 路径，所以 RAW 特定问题（方向重渲、LibRaw 解码异常）模拟器走查覆盖不到。
4. **参数快照记录口径**：`paramSummary` 从渲染实际使用的 `outcome.params`（自动修正/预设自适应之后的参数）与 `outcome.retouch` 生成，记录的是「真正喂给渲染器的量」，不是用户预设表里的原始数值。

#### 31.18.2 USB 锁与后台生命周期的硬约束（仍未改）

- **单 `io` Mutex 下载阻塞**：`CameraSession.download()` 用 `io.withLock` 包住整段 RAW 下载（`CameraSession.kt:527`），期间取景、缩略图、状态查询全部在会话层排队；`CameraController.outputMutex` 又让手动批量与自动出片互相排队。**不要在单条 PTP Bulk 传输中途解锁让取景事务插队**（会导致数据包交错、`desynced` 失步）；正确方向是下载期明确进度提示 + 下载与渲染流水线解耦，并靠真机实测单次 ARW 下载耗时。
- **批量不可后台存活**：编辑器导出与联机批量都在页面级协程运行，无前台服务 / WorkManager；`CameraController.onBack` 在 `batchRunning` 时拦截返回键，但锁屏切后台或进程被杀仍会中断长批量。`starredHandles`/`exportedHandles` 仍是内存态（`adopt` 清空），重连后「选未出片」会重新包含已导出过的片（修后代理图缩略图因落盘索引而保留，注意区分「有修后图」与「已写相册」）。

#### 31.18.3 CI 能验证什么、不能验证什么

| 层面 | 能验证（CI / 模拟器） | 不能验证（必须真机） |
|---|---|---|
| 出片链路 | 演示网关真 sRGB 渲染 → 代理图落盘 → `LastShotCard` 修后图与「精修预览」角标存在、参数快照文本生成、快捷开关写入设置 | Sony USB 枚举/权限、PC Remote 0x9202 握手、60MB ARW 拉取速度、丢包/超时/拔线恢复 |
| 效果一致性 | 预览/批量与编辑器共用 `EditEngine`（`renderIntoSrgb`）与 `RetouchLayer`；批处理蒙版方向检查有源码逻辑 | RAW AHD 全幅导出与代理预览在真片上的纹理/噪点差异；33MP 导出峰值内存（是否有 OOM 只能靠真机 `DebugLog`） |
| 会话状态 | 进程冷启动恢复编辑器会话（走查 `SESSION RESTORED`） | 长时间联机（1 小时以上）的内存累积与 ML OOM 触发情况 |

---

## §32 修图算子重建的纪律（2026-12-29 新增）

来源：用户 2026-12-29 要求「修图模型再分析再加强，特别是中性灰磨皮、身材、背景」。
后续路线见 `DEV_PLAN.md` §11.5（F1 中性灰磨皮 / F4 身材姿态 / F5 背景 / F2 局部调整）。
本节是**动这些算子前必读的纪律**，与 §3（渲染与并发纪律）并列。

### 32.1 现状盘点：四个必须先认清的事实

| 事实 | 位置 |
|---|---|
| 「中性灰磨皮」是**单频段边缘保护模糊**（box blur + 阈值边缘保护），**没有高低频分离、没有观察层 dodge&burn**；强度越高毛孔丢得越多 | `core/edit/retouch/NeutralGray.kt:79-103` |
| 身材腰线**写死 bbox 52–54%**，手臂与躯干**不分**，拉腿整段下半身一起拉 | `core/edit/retouch/BodyShaping.kt:46,16-17` |
| 背景能力**完全不存在**；`ObjectScope.Background` 只是调色作用域 | `core/edit/ObjectLayers.kt:92` |
| 邻域算子**结构上进不了作用域层**（`withoutWholeImageStages` 剥掉效果与细节） | `core/edit/ObjectLayers.kt:296-304` |

### 32.2 换内核必须保住的护栏

分带算子换内核（尤其批次 K 只换 `NeutralGray.applyFull`）时，**逐位等价护栏必须保绿**：

| 护栏 | 断言 |
|---|---|
| `NeutralGrayTest.bandedMatchesFullFrame` | 分带实现 vs 朴素整幅参照**逐位一致**（用独立 `naiveBoxBlur`） |
| `RetouchLayerTest`（`:110-224`） | 朴素整幅参照 vs 分带编排器，全算子 / 仅磨皮 / 液化+祛瑕 / `mask=null` / 脸锚点在蒙版上沿 五种情形**逐位一致** |
| `BeautyTest.bboxBufferMatchesFullFrame` | 包围盒缓冲 vs 整幅 |
| `DetailPassTest.everySizeMatchesNaiveReference` | 各尺寸 vs 朴素参照（**注意：它刻意不断言跨分辨率逐位相等**，只断言半径比例） |

⚠️ 换内核会改像素，但**分带与整幅必须仍然逐位一致** —— 这条护栏保护的是「预览与导出同一算子同一参数」，
不是保护旧观感。

### 32.3 新算子的口径（每一条都是硬约束）

1. **`mask == null` = 不执行**（全仓约定，不是「全局生效」）。要全局必须显式传 `FullMask`。
   相机批量链路正是靠这条避免误磨背景。
2. **强度 0 = 逐像素不变**。
3. **无蒙版 / 无关键点 / 无姿态 = 不执行并标注原因**，不静默降级、不拿全幅蒙版冒充。

   ✅ **口径已统一（2027-01-01 R2，用户拍板）**：编辑器 `RetouchScale.skinMask` / `editorSkinMask` 在无自动蒙版且无画笔描迹时返回 `null`（不再回退 `FullMask` 误磨全图），面板文案明示「未涂抹时不执行磨皮/美白/祛痘」；只有显式指定全幅的场景（预设缩略图生成）才显式传 `FullMask`。
4. **预览与导出同一算子同一参数口径**；跨分辨率坐标一律走归一化（`u = (x+0.5)/L`，`L = max(w,h)`）。
5. **自动流水线只做保守档**，且**降级必须标注**（日志 kv + 状态文案）。
   液化 / 五官修形 / 瘦身拉腿 / 轻妆 / 背景类算子**在自动流水线恒关**
   （`AutoRetouchPolicy.kt:197-214` 的 `toRetouchState` 已硬置零）。
6. **每个新字段带默认值** —— 旧 JSON / 预设 / 会话读不到新键自然回落，不崩。
7. **强度环回退只覆盖已接线字段**（`EditLerp.kt`）—— 加字段必须同步 `EditLerp`，
   否则强度环回退时该字段留在 100%（「整套调法回退」变成「部分回退」）。

### 32.4 内存与分带纪律

- **几何形变不分带**（后向映射跨多带会读到已写值）→ 用包围盒或源行条带。
- **给条带算子新增锚点 / 先验时，源行上下界必须把新锚点算进去** ——
  曾因此悄悄掉画质（P1p-2c 的眼心在脸框中心上方，旧下界裁掉了那几行）。
- **邻域算子必须走「分带 + halo」**：halo ≥ 算子半径；复用 `DetailPass` 的 `Plane` 接口与分带纪律。
- 33MP（7008×4672）每份全幅 `IntArray` ≈131MB；`radiusNorm=0.01` × 短边 4672 ⇒ `radiusPx≈46`。
- 判空必须**先于** `resampleTo`（`RasterMask.resampleTo` 会真的分配 `FloatArray(w*h)`）。
- 盒式模糊热循环用 `acc * invWin` 而不是 `acc / win`（避免 64 位整数除法）。

### 32.5 邻域型图层（批次 M 的架构改动）

`ObjectLayers.kt:296-304` 的 `withoutWholeImageStages` 剥掉效果与细节，理由写在其 KDoc 里：
暗角是画面几何、颗粒是整幅确定性噪声、细节是邻域算子（进不了逐像素 `PixelProgram`）。

批次 M 要做背景虚化，必须新增**邻域型图层**类型（与逐像素 `AppliedLayer` 并列），并守住边界：

- **邻域型图层只允许「模糊」这一类算子**（作用域语义明确：背景糊、人清楚）；
- 锐化 / 降噪 / 清晰 / 纹理 / 暗角 / 颗粒**仍整幅专属** —— 它们的作用域语义本就讲不通；
- 必须复用 `DetailPass` 的分带 + halo 纪律（`DetailPass.kt:145-157` 的 `Plane` 接口、
  `:186` banded 编排、`:319` 的 4 趟可分离盒式），并保住逐位等价护栏。

### 32.6 新增模型的引入纪律（照批次 F / M2 的口径）

引入姿态模型（批次 L）或任何新模型时，**不凭记忆入包**：

1. 从**官方源**下载，记录 URL 与体积；
2. 算 **SHA-256** 并钉在代码里校验（`MlMaskProvider.kt:144-149` 有先例）；
3. **本地实测张量契约**（输入形状 / 归一化 / 输出形状 / 语义），不靠文档记忆；
4. 逐文件核对许可，登记根 `NOTICE`（现有 5 条：LibRaw / LGPL / LiteRT+分割 / BlazeFace / FaceMesh）；
5. 接入架构照抄 `MlMaskProvider` / `MlLandmarkProvider` 的既有模式：
   `createOrNull() → null` 收口 + GPU→CPU 级联 + 单槽缓存 + OOM 计数 + 会话禁用 + `diagnostics()`；
6. **失效须整套降级**，不半残（姿态失效 ⇒ 回轮廓法并标注原因）；
7. 体积与延迟进模型中心预算（第 4 个模型叠加）。

### 32.7 删死字段前的兼容检查

`RetouchSwitches`（7 开关零读取）与 `BodyPartBeautyParams`（13 字段仅 `eyeEnlarge` 生效）
计划在批次 I 清理，但**删字段前必须确认**：

- `EditSnapshotJson` 用 `ignoreUnknownKeys` + `encodeDefaults`（`EditSnapshotJson.kt:35,52`）
  ⇒ 旧会话 / 旧预设读入缺键回落默认值，**删字段本身安全**；
- 但 `Presets.kt:179-443` **仍在写这些字段** ⇒ 必须同批清理预设，否则留下「写了一个不存在的字段」的编译错；
- `PresetsTest` 断言恰为 54 套预设，改预设必须同步测试。
