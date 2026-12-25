# GitHub Actions CI 结果报告

> **用途**：只记「最近一次发版闭环」与「CI 怎么读」。逐轮 run 明细不再长期保留 ——
> 每轮的数字在 GitHub Actions 页面永久可查，本文件记的是**结论与判据**。
> 历史全文（v0.9.6 发版快照、更早回归表）在本机归档（不入库）：
> `docs/archive/Github_CI_v0.9.6.md`。

---

## 1. 当前状态

| 项 | 值 |
|---|---|
| 已发布版本 | **`v0.9.6`**（`versionCode 34`，tag @ `ba7f901`） |
| 发版 run | main `47626866890`、tag `47627586520`、docs `47629127235` —— 三轮全绿，零红轮 |
| 单测 | 383 个 `@Test`（v0.9.6 时点）；当前工作树 404 个（含相机 60 个） |
| main 现状 | 已合入相机全屏取景页 + 文档优化 + 走查断言修复（`be17bdc` / `3db4407`），**CI 全绿**；未发版（`build.gradle.kts` 仍 0.9.6） |

**发版判据**：`build` / `lint` / `release` 三 job 全绿才算过；tag 上额外要求 `Publish GitHub Release` 成功。

### 1.1 最近一次验证

| 轮次 | run | 结论 |
|---|---|---|
| main 合并后 CI | `49084168607`（`3db4407`） | **全绿**：Lint / Build（`assembleDebug` + `testDebugUnitTest`）通过，release/publish 按设计跳过 |
| 模拟器走查收敛 | `49077247916`（`4e21363`，走查分支） | **零失败断言**（137 行日志无 `False` / `NOT FOUND`）；相机段 10 条 + 编辑器段全部转绿 |

---

## 2. 两条工作流

| 工作流 | 触发 | 做什么 |
|---|---|---|
| `android.yml` | push `main` / `v*` tag / 指向 main 的 PR / 手动 | 5 job：`build`（assembleDebug + 单测）→ `lint` → `check-signing` → `release`（签名包）→ `publish`（仅 tag，发 GitHub Release） |
| `emulator-audit.yml` | 手动 `workflow_dispatch`（或 push 一个 `emulator-audit` 分支） | 构建 → 启 API 36 模拟器 → `scripts/emulator_audit_drive.py` 全链路走查 → 截图 / dump / logcat 提交回分支，并上传 `pixelcake-debug-<sha>` 工件（真机验证用） |

**走查分支的纪律**：走查跑在 `emulator-audit` 分支上（用完可删），只存放「代码 + 走查证据」、**不发布**。证据由 CI 机器人以
`ci-shots: emulator walkthrough evidence (run <id>)` 提交回该分支。

> ?? 拿真机调试包**不要**手动触发 `android.yml`：它的失败分支写死 `git push origin HEAD:main`，
> 在非 main 分支上触发、一旦失败会把日志提交推上 main。要真机调试包就用 `emulator-audit.yml` 的 debug 工件。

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

> ?? **已推送的 tag 不可删除、不可移动。** 发错版本只能发下一个号。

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
- **UI 3.1 逐屏真机视觉验收**：CI 只保证编译 / Lint / 单测 / 走查断言，不等于视觉验收。
- 其余待验收项见 `DEV_PLAN.md` §10（唯一权威清单）。
- **M-2/T5** release 变体真机性能基线；TalkBack 走查。
