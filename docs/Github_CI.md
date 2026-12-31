# GitHub Actions CI 结果报告

> **用途**：只记「最近一次发版闭环」与「CI 怎么读」。逐轮 run 明细不再长期保留 ——
> 每轮的数字在 GitHub Actions 页面永久可查，本文件记的是**结论与判据**。
> 历史全文（v0.9.6 发版快照、更早回归表）在本机归档（不入库）：
> `docs/archive/Github_CI_v0.9.6.md`。

---

## 1. 当前状态

| 项 | 值 |
|---|---|
| 已发布版本 | **`v0.10.0`**（`versionCode 37`，tag @ `8fe1522`，Release 页已挂 `pixelcake-v0.10.0-release.apk`，36,119,810 字节；上一已发布 `v0.9.8`，`versionCode 36`，tag @ `35b89b4`） |
| 发版 run | v0.9.6：main `47626866890`、tag `47627586520`、docs `47629127235` —— 三轮全绿，零红轮；v0.9.7：main `51904993041`（`ba9e2b4`）全绿，tag `51909090911` 五个 job 全绿（含 Publish GitHub Release）；v0.10.0：main `52886030571`（`8fe1522`）全绿，tag `52891567272` 五个 job 全绿（含 Publish GitHub Release） |
| 单测 | 383 个 `@Test`（v0.9.6 时点）→ 463（v0.9.8）→ 547（PR #3 合并后：新增 84 个，覆盖 GroupConsistency / PersonProfile / SceneClassifier / BodyShaping / FaceDetail / LightMakeup / SkinEnhance / FaceLandmarks 等）→ **576**（v0.10.0：批次 I + PR #5 移植后） |
| main 现状 | v0.9.7 发版提交 `ba9e2b4`：相机全屏取景 + P0止血 + 自动AI修图MVP + 全量UI优化，**CI 全绿**；其后 main 上另有收口清理、悬浮遥控快门恢复与走查脚本 / 工作流适配（`c6c22b6` ~ `43fc7ae`），`43fc7ae` 轮 `51910527729` **全绿**；再后是批次C 自动修图口径 + 相机自动化补强（`fb527a9` ~ `c65133e`），`c65133e` 轮 `51921748809` **全绿**；v0.9.8：批次D 详细调试日志 + 仓库清理 / 归档（`audit-art/` 移出索引、`UI3.0.html` 归档）；v0.9.8 之后已合并 PR #3 差距全量修复 D–H（merge `5157da2`，547 单测）并整合文档（`4c69be3`）；2026-12-27 模拟器走查适配 PR #3 五类菜单 / AI 精修 / 组级一致性 / 三模型 / 设置（`54e9499` ~ `4d2d4ad`），第 24 轮 `52090516782` **走查全绿**（62 PASS / 0 FAIL / 0 NOTE，含强度环实测拖动与恢复默认 15 项逐条断言）；其后批次 I 菜单重梳（`58a1b36`，AI 精修二级页 / 滤镜去三重名 / 预设分组；CI run `52557700467` lint 编译错由 `bd777ef` 补 `onEraseRadiusChange` 形参修复）+ PR #5 移植 PR #4 独有项（`ca3d99e`，merge `0bc3185`：一键含六项保守修形 / 降级标注 / 相机出片 / 主题 token / 强度环 / 风格页，576 单测）；v0.10.0 发版提交 `8fe1522`（versionCode 37）：main 轮 `52886030571` 与 tag `v0.10.0` 轮 `52891567272` **五个 job 全绿**（含 Publish GitHub Release），**未真机验证**

**发版判据**：`build` / `lint` / `release` 三 job 全绿才算过；tag 上额外要求 `Publish GitHub Release` 成功。

### 1.1 最近一次验证

| 轮次 | run | 结论 |
|---|---|---|
| PR #1 合并（`e1b220e`） | `51772879467` | **全绿**：阶段0 P0 止血 + 诊断日志 + 自动 AI 修图流水线 MVP |
| PR #2 头提交（`45c710c`，pull_request） | `51900844178` | **全绿**：全量 UI 优化 |
| PR #2 合并提交（`3e64e54`） | `51904837463` | **cancelled**：被下一次推送顶掉（concurrency 取消，不是失败） |
| v0.9.7 发版提交（`ba9e2b4`） | `51904993041` | **全绿**：Build / Lint / Check signing / Signed Release |
| v0.9.7 tag | `51909090911` | **全绿**：Build / Lint / Check signing / Signed Release / Publish GitHub Release —— 发版闭环，Release 页已挂签名 APK |
| v0.9.7 之后的 main 提交（`c6c22b6` ~ `43fc7ae`：收口清理 / 悬浮遥控快门 / 走查脚本与工作流适配） | `51910527729`（`43fc7ae`） | **全绿**：Build（含单测）/ Lint / Check signing / Signed Release。中间两次推送的轮次（`51909148207`、`51909773293`）在 Build / Lint 通过后被下一次推送按 concurrency 取消，不是失败 |
| 批次C 首推（`fb527a9` ~ `7a31abb`：自动修图口径 + 相机自动化补强） | `51920462375`（`7a31abb`） | **失败**：`HandleQueryMerge.kt:24` 编译错（`List<List<Int>?>` 直接 `flatten()`）；Lint 与 Build 同挂这一处，单测未跑到。CI 机器人往 main 落了 `lint-debug.log`（`d229027`），已随修复删除 |
| 批次C 修复（`c65133e`：`HandleQueryMerge` 改 `mapNotNull`） | `51921748809`（`c65133e`） | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release；Publish GitHub Release 按设计跳过（非 tag） |
| 批次C 文档回填（`b1d1176`） | `51922625479`（`b1d1176`） | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release |
| v0.9.8 发版提交（`35b89b4`：详细调试日志 + 仓库清理与归档） | `51937850949`（`35b89b4`） | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release |
| v0.9.8 tag | `51938847941`（`35b89b4`） | **全绿**：Build / Lint / Check signing / Signed Release / Publish GitHub Release —— 发版闭环，Release 页已挂签名 APK（33,467,748 字节） |
| 手动上传关键点模型（`859ead5`） | `51946113958` | **全绿**：Build / Lint / Check signing / Signed Release |
| PR #3 头提交（`699d469`，dev/gap-fix） | `51950003235` | **全绿**：Build / Lint / Check signing / Signed Release（547 单测全过） |
| PR #3 合并（`5157da2`） | `51962509237` | **cancelled**：被紧随其后的文档整合提交按 concurrency 取消，不是失败；合并后代码由 `4c69be3` 的 CI 轮验证 |
| PR #3 文档整合（`4c69be3`：归档临时审计文档、对齐 5 类菜单 / 三模型 / 547 单测） | `51962958390` | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release |
| 模拟器走查（第 15 轮，2026-12-13） | `49077247916`（`4e21363`，走查分支） | **零失败断言**（137 行日志无 `False` / `NOT FOUND`）；相机段 10 条 + 编辑器段全部转绿。当时为 v0.9.6 界面，早于 v0.9.7 UI 改版；2026-12-27 起已按 PR #3 新版界面重跑（见第 20 轮） |
| 模拟器走查（第 17 轮，2026-12-27） | `52056369678`（`615602a`） | **失败（导入阶段）**：`sys.boot_completed=1` 时 MediaProvider / FUSE 尚未就绪，`adb push` 三张测试图全部 EPERM，SAF 抽屉也未导航到设备根。修复：工作流等 `/sdcard/Pictures` 可写 + `adb push` / 扫描进 MediaStore 重试；脚本走 SAF 抽屉设备根，并移除无效 `logcat -s DEBUG:C` 过滤 |
| 模拟器走查（第 18 轮，2026-12-27） | `52059442283`（`615602a`） | 导入成功；**7 条关键断言失败**（AI BODY & MAKEUP / AI TRACE & WB / AI BASELINE SYNC / CURVE IN ADVANCED / LUT CHIPS / LUT INTENSITY SLIDER / TOOLS PAGE）—— 均为脚本滚动/定位问题，非 App 缺陷。修复 `39f87e5`（AI 长页滚动到底、曲线页签定位、LUT 子页签误点 rail、工具页滚动累积）；该修复的 Android CI `52062305385` 全绿 |
| 模拟器走查（第 19 轮，2026-12-27） | `52062351662`（`39f87e5`） | **失败 1 条**：CURVE IN ADVANCED —— 曲线 tab 已打开，但屏幕中线竖滑被 `CurveEditor` 拖动手势吃掉，面板不滚且误拖曲线锚点。修复 `4d2d4ad`：`scroll_panel` 增加 `x_frac`，改在左侧内边距竖滑 |
| 模拟器走查（第 20 轮，2026-12-27） | `52064774226`（`4d2d4ad`） | **全绿**：`=== SUMMARY: 0 critical assertion(s) failed ===`，61 PASS / 1 NOTE（DIAL DRAG 强度环未滚进视口，非缺陷）/ 0 FAIL / 0 NOT FOUND；53 张截图 + 174 份 XML，`logcat-crash.txt` 0 字节。同 commit Android CI `52064759367` 全绿 |
| 模拟器走查（第 21 轮，2026-12-27） | `52077015844`（`ba0d4af`） | **构建失败（infra）**：Maven Central 对 `kotlin-stdlib:2.0.21` 等返回 429 Too Many Requests；同 commit Android CI `52076845214` 全绿。重触发 `52082024737` 进走查，**仅 DIAL DRAG 失败**：环已在 `26b_dial13.xml` 完整露出，但旧到底判据用含 `bounds` 的原始 XML 指纹，滚动时 y 坐标平移导致第 14 步提前退出。修复 `65089c1`（语义文本指纹到底判据）与 `bcec6ce`（连续两次不变才停 + seek 日志） |
| 模拟器走查（第 22–23 轮，2026-12-27） | `52084551467`（`65089c1`）/ `52087941316`（`bcec6ce`） | 均**仅 DIAL DRAG 失败**：第 23 轮 seek 日志实证 `DIAL FOUND at step 13: [414,1807][666,2059]` 却报「未滚到」，根因是 ElementTree 无子元素节点 `bool(elem)=False` 使 `if dial:` 走进 else 分支。修复 `47271f3`：改 `if dial is not None:`。期间 `SETTINGS RESET 15 ITEMS` 稳定全绿 |
| 模拟器走查（第 24 轮，2026-12-27） | `52090516782`（`47271f3`） | **全绿**：`=== SUMMARY: 0 critical assertion(s) failed ===`，**62 PASS** / 0 FAIL / 0 NOTE（清零历史记录项）；`DIAL DRAG` 实测 100% → 50%，`SETTINGS RESET 15 ITEMS` 逐项核对 15 项无缺漏；54 张截图 + 183 份 XML，`logcat-crash.txt` 0 字节。同 commit Android CI `52090507168` 全绿 |
| 批次 I 修复（`bd777ef`：补 `EditorScreen` 的 `onEraseRadiusChange` 形参，修 `52557700467` 编译错） | `52558964176`（`bd777ef`） | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release |
| v0.10.0 发版提交（`8fe1522`：versionCode 37，差距 D–H + 批次 I + PR #5 移植，576 单测，未真机验证） | `52886030571`（`8fe1522`，main） | **全绿**：Build（assembleDebug + 单测）/ Lint / Check signing / Signed Release；Publish GitHub Release 按设计跳过（非 tag） |
| v0.10.0 tag | `52891567272`（`8fe1522`，tag） | **全绿**：Build / Lint / Check signing / Signed Release / Publish GitHub Release —— 发版闭环，Release 页已挂 `pixelcake-v0.10.0-release.apk`（36,119,810 字节）。此前误把 tag 打在 `bd777ef` 的轮次 `52889988157` 已取消（Signed Release / Publish 未执行，未发出 Release），tag 已删后在 `8fe1522` 重打 |

---

## 2. 两条工作流

| 工作流 | 触发 | 做什么 |
|---|---|---|
| `android.yml` | push `main` / `v*` tag / 指向 main 的 PR / 手动 | 5 job：`build`（assembleDebug + 单测）→ `lint` → `check-signing` → `release`（签名包 + `apksigner verify` 断言证书非 Android Debug）→ `publish`（仅 tag，发 GitHub Release） |
| `emulator-audit.yml` | 手动 `workflow_dispatch`（或 push 一个 `emulator-audit` 分支；该分支当前不存在，远端只剩 `main`） | 构建 → 启 API 36 模拟器 → `scripts/emulator_audit_drive.py` 全链路走查 → 截图 / dump / logcat 上传为 artifact（仅 `emulator-audit` 分支触发时另提交回该分支），并上传 `pixelcake-debug-<sha>` 工件（真机验证用） |

**走查分支的纪律**：仓库只保留 `main`，`emulator-audit` 分支**当前不存在**，日常只靠手动 `workflow_dispatch`。
手动跑（默认 ref = main）**不落 git** —— 证据与失败日志只进 artifact（`emulator-audit` / `build-and-test-log`），不会再把该分支推出来；
只有 push `emulator-audit` 分支触发时，证据才由 CI 机器人以
`ci-shots: emulator walkthrough evidence (run <id>)` 提交回该分支（只存放「代码 + 走查证据」、**不发布**，用完可删）。
走查脚本绑定界面文案（v0.9.7 UI 改版 + PR #3 五类菜单）：已按 5 类菜单、AI 精修、组级一致性、三模型与设置页适配，并新增关键断言失败闸门（`abort-walkthrough-assertions.flag`）。2026-12-27 第 17–24 轮收敛后**第 24 轮（`52090516782`）全绿**（62 PASS / 0 FAIL / 0 NOTE）。维护要点：uiautomator dump 只含屏幕内节点，长面板 / 设置 / 模型中心须滚动累积；子页签与底部 rail 重名（如「滤镜」）时按 y 升序取顶部节点；曲线页竖滑走左侧内边距避开 `CurveEditor` 手势；到底判据用 `text + content-desc` 语义指纹（连续两次不变）而非含 `bounds` 的原始 XML；判空用 `is not None`（ElementTree 空节点 falsy）。

> ⚠️ 拿真机调试包建议用 `emulator-audit.yml` 的 debug 工件。`android.yml` 的失败日志提交自 2026-12-25 起**只在 ref 为 main 时**执行
> （`if: failure() && github.ref == 'refs/heads/main'`），在非 main 分支 / PR / tag 上触发失败只会把日志作为 artifact 上传，不会再推上 main；main 上失败仍会由 ci-log-bot 提交日志。

---

## 3. 推送前静态闸门（本地无编译器）

本机不装 Android 环境，CI 是唯一编译器。推送前跑本地闸门只为**减少红轮**，不能替代 CI：

| 闸门 | 作用 | 判绿条件 |
|---|---|---|
| `.workbuddy/tools/kotlin_gates.py` | 括号配平 / import / 调用点元数 / CE 静态扫描 | `selftest PASS` 且 `unbalanced` `import_issues` `arity_issues` `ce_issues` 全 0 |
| tree-sitter 语法解析 | 全量 `.kt` 语法树是否闭合 | `files_with_syntax_errors=0` |
| 跨包引用核对 | 用到项目类却没 import | `missing=0` |
| 库符号 import 反查 | 用了 Compose 扩展 / 顶层函数却没 import | 候选数人工判断 |

运行细节与脚本位置见 `ENGINEERING_NOTES.md` §1.3 / §1.6。

---

## 4. 发版一致性（四者必须同时改）

`app/build.gradle.kts`（`versionCode` / `versionName`）→ git tag → `AboutSheet` 显示 → 本文件「当前状态」表。
发版两步走与 run 数规律见 `ENGINEERING_NOTES.md` §5.4。

> ⚠️ **已推送的 tag 不可删除、不可移动。** 发错版本只能发下一个号。
> 例外记录（2026-12-31）：`v0.10.0` 首次误打在 `bd777ef`（0.9.8 代码）上，取消其 tag run `52889988157`（未发 Release）并经用户确认后删除远端 tag、在 `8fe1522` 重打重推。此后仍按「不可删除、不可移动」执行。

---

## 5. 网络与工具链记录

`api.github.com` 出现过**按域名**的抽样阻断：直连代理稳定 502，同一域名 `--resolve` 钉到具体 IP 后正常。

- CI 查询走 `curl -k --resolve api.github.com:443:<ip>`，在
  `140.82.112.6` / `140.82.121.6` / `20.205.243.168` / `140.82.114.6` / `20.27.177.118` 间轮换。
- PAT 只写进 curl 的 header 临时文件（`-H @file`），**不进命令行参数、不入库**。
- `git push` 走 HTTPS；`ssh.github.com:443` 与 `github.com:22` 在本机不可用。

---

## 6. 连着红怎么读

判据见 `ENGINEERING_NOTES.md` §5.7（「真编译错 vs infra 抖动」、`Unresolved reference` 的连带误导、
前向引用的两种报错、新文件首轮必红的规律）。这里只留一句：

**只信 job 级结论 + 新鲜日志。** 根目录的 `assemble-debug.log` / `lint-debug.log` / `unit-tests.log` 等是
CI 失败时用 `git add -f` 提交的**历史证据**（已在 `.gitignore`，2026-12-13 从树里清掉），后续 run 不会更新它们 —— 拿旧日志对行号必然得出与当代码不符的结论。

---

## 7. 遗留（需真机 / 视觉 / 立项）

- **相机直连真机验证**：USB 握手、取景帧率、遥控快门、拔线重连（`ENGINEERING_NOTES.md` §31.6）。
- **v0.9.7 自动修图与悬浮遥控快门真机验收**：阶段0 批次A/B 的 CAMERA/ML 日志判据见 `ENGINEERING_NOTES.md` §31.12–31.13；悬浮遥控快门只做过 CI 编译验证。
- **v0.9.7 UI 优化 + PR #3 五类菜单真机视觉验收**：首页 / 滑杆 / 相机页 / 设置及 PR #3 的 5 类菜单、AI 精修、组级一致性、三模型、详细调试日志已由模拟器走查第 24 轮（`52090516782`）验证 UI 存在与交互可达；**真机视觉 / 手感验收仍待人工**。
- ~~已知文案偏差（待修）~~ **已修**：设置「恢复全部默认设置？」确认弹窗原写「以下 13 项…」漏「白平衡氛围档（保留暖光）」「预设强度自适应」；已改为逐条列出 `AppSettings.reset()` 实际重置的 15 项（副标题同步改为「只重置设置项，不动照片」），走查断言 `SETTINGS RESET 15 ITEMS` 逐项核对（第 24 轮全绿）。
- **UI 3.1 逐屏真机视觉验收**：CI 只保证编译 / Lint / 单测 / 走查断言，不等于视觉验收。
- 其余待验收项见 `DEV_PLAN.md` §10（唯一权威清单）。
- **M-2/T5** release 变体真机性能基线；TalkBack 走查。

---

## 8. 走查脚本同步清单（2026-12-29 登记；批次 I **已同步**，批次 J 待做）

> `scripts/emulator_audit_drive.py` 的断言**绑定界面文案与控件位置**，界面一改就静默失效
> （`ENGINEERING_NOTES.md` §31.9 / §31.10 记录过多轮「一直 False 被当成背景噪声」与「假绿」）。
> 本节登记 `DEV_PLAN.md` §11 各批次落地时**必须同步改**的断言位。

### 8.1 批次 I（菜单重梳）—— ✅ 脚本已同步（2026-12-29），**未在模拟器上跑过**

| 断言 | 改动 |
|---|---|
| `RAILS = [...]` 逐个 tap | Rail 仍是 5 类，**不变** |
| ~~`AI RETOUCH DECK` 靠滚 30 次累积文本~~ | **已改为逐二级 chip 断言**：`AI SUBTABS`（5 项钉在滚动外）+ `ONE CLICK PINNED`（一键精修跨页常驻）+ `AI TAB SKIN/FACE/BODY/MAKEUP/TRACE` 五条；30 次滚动逻辑已删 |
| `AI PERSON ATTRIBUTE` / `AI TRACE & WB` / `AI BASELINE SYNC` | 归到 `追色与一致性` 页（用该页累积文本 `trace_all` 判断） |
| 滤镜二级 tab 文案 | `风格` / `滤镜` / `我的` → **`风格预设` / `LUT 滤镜` / `我的预设`**（`FILTER TABS` / `F2_filter_tab` / `F2_my_tab` 三处） |
| **新增** `PRESET GROUPS` | 断言 5 个无歧义组标题（人像/风景/食物/黑白/电影）—— **刻意不含「风格」**，它是一级 tab「风格预设」的子串，命中它无法证明组标题存在 |
| 风格预设滚动收集 | 4 次 → **滚到底**（分组后本页从 18 行变 25 行） |
| 预设卡片「青橙对比」定位 | 4 次定位 → **竖向滚到底逐屏找**：分组后它从第 1 行挪到**最后**（电影类在 `PresetCategory` 末位） |
| 强度环定位 | 保持「滚到底找环」逻辑，注释里的行数从 18 行改为 25 行 |
| `DETAIL COMMON 4` / `TONE COMMON 8` / `TONE ADVANCED OPEN` / `CURVE IN ADVANCED` | 8+4 平铺不变；同参双滑杆清零后高级层少了 4 只滑杆（`清晰度` / 三处 `强度`）⇒ 断言不含这些标签，**无需改** |
| **新增**（待补） | Deck 收起态下作用域 chip 仍可见 —— 批次 I 的必修缺陷已修，但**走查脚本尚未加这条断言**（收起态需先放大预览 >1.5× 或进裁剪模式才触发）。下轮补。 |

⚠️ **本节改动全部未在模拟器上验证** —— 走查工作流是手动触发（`workflow_dispatch`）或推 `emulator-audit` 分支。
改完断言必须跑一轮确认「关键断言全绿」而不是「全红但结论为空」（§31.10 的假绿教训）。

### 8.2 批次 J（联机预览）

| 现状 | 改动后 |
|---|---|
| 相机段断言只覆盖连接页 / 取景页 / 缩略图栏 / 批量 / 断开（`emulator_audit_drive.py:1023-1180`） | **新增**：出片参数区（预设 + 强度 + 自动精修开关 + 白平衡档 + 预设自适应）、效果预览（修后代理图 + 前后对比）、进度条四阶段、胶片条修后图与角标 |
| `SimCameraGateway.batch` 返回假 `ItemResult`，走查只能断言文案 | **扩展演示网关跑真管线后**，可断言「修后图 ≠ 原图」与「参数记录含降级原因」—— 这是批次 J 的**前置条件**（见 `ENGINEERING_NOTES.md` §31.18.4） |

### 8.3 通用提醒

- **界面文案一改，断言必须同批改** —— 否则重演 §31.9 的「7 条恒为 False 的断言」。
- 脚本对工作流用了 `|| true`，靠标记文件 `audit-art/abort-*.flag` 让闸门变红 ——
  新增断言时确认它真的会让 CI 变红，而不是只记 NOTE。
- 走查是**黑盒**（uiautomator dump 的 text / content-desc 定位）：新增控件须有读屏名，
  否则脚本找不到（`ParamSlider` 已并 `contentDescription=label`，图标按钮都有 content-desc —— 新控件照此办理）。
- **断言子串要防误命中**：本次 `PRESET GROUPS` 刻意排除了「风格」，因为它是一级 tab
  「风格预设」的子串 —— 断言里出现这种「必然为真」的子串，等于没断言。
