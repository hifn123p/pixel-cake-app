# GitHub Actions CI 结果报告

> **用途**：只记**当前状态、最近一次发版闭环与走查结论、判据与读法**。逐轮 run 数字在 GitHub Actions 页面永久可查；
> 本文件不再长期保留几十轮历史 run 战报（旧版 v0.9.6~v0.9.8 台账已归档，非现行判据）。
> **注意区分**：「Android CI 的 584 个 JVM 单测通过」**不等于**「模拟器走查通过」。模拟器走查由独立的 `emulator-audit.yml` 手动触发，结论单独记录在下表。

---

## 1. 当前状态

| 项 | 值 |
|---|---|
| 已发布版本 | **`v0.11.0`**（`versionCode 38`，tag @ `b329ff0`，Release 页已挂 `pixelcake-v0.11.0-release.apk`，36,211,022 字节）；上一已发布 `v0.10.0`（`versionCode 37`，`8fe1522`） |
| 最新 main 验证 | **v0.11.0 发版提交 `b329ff0`：main CI `53251080830` 全绿；tag `v0.11.0` CI `53251533753` 五个 job 全绿（含 Publish GitHub Release）**；R1~R4 分批次 CI 见 §1.1 |
| 模拟器走查（最新一轮） | **第 5 轮 `53244559666`（@ `5852f5e`）全绿（0 条关键断言失败）**；前 4 轮失败均为走查脚本定位/时序问题（非产品崩溃），收敛过程见 §1.1 |
| 单测 | v0.10.0 为 **576** 个 `@Test`；v0.11.0 净增 8 个（`ToolStrokeUndoTest` 6 例 + `CameraPreviewSummaryTest` 2 例）→ **584**（以 CI 运行通过为准） |
| 主工程形态 | 编辑器 5 类 Rail + AI 精修 5 二级页；联机支持修后代理图预览（按住看原图对比）、参数快照记录、会话页快捷出片参数；**USB 真机链路仍待验证**，导出为 8-bit sRGB（JPEG/PNG） |

**发版判据**：`build`（静态闸门 + assembleDebug + 单测）/ `lint` 全绿；tag 上额外要求 `check-signing` / `release` / `Publish GitHub Release` 全绿。

### 1.1 最近一次验证

| 轮次 | commit / ref | run | 结论 |
|---|---|---|---|
| v0.10.0 main 发版提交 | `8fe1522`（main） | `52886030571` | **全绿**：Build / Lint / Check signing / Signed Release |
| v0.10.0 tag | `v0.10.0`（tag） | `52891567272` | **全绿**：5 job 含 Publish GitHub Release，Release 页挂 `pixelcake-v0.10.0-release.apk`（36,119,810 字节） |
| R1 首轮与中间轮（编译/测试修复留痕） | `c4811ca` / `f4a5db2` / `61d502a` | `53154220177` / `53154418388` / `53154639640` | 失败：依次为 `notesOut` 形参位置吃掉尾随 lambda 参数、漏 import `mutableIntStateOf`/`rememberUpdatedState`、尾随 lambda 绑到 `notesOut`，以及新增测试自身断言值笔误（均已定位并修正；当时 CI 仍往 main 推了 `ci-log` 提交，R2 已废除该机制） |
| **R1 批次通过**（编辑器状态/手势/横拖/笔迹撤销/一键分档/降级透传） | `11342a1` | `53155089548` | **Build 与 Lint 全绿**（旧流程下普通 main 多跑的 Signed Release 在通过后不需要，已手动取消） |
| **R2 批次通过**（无蒙版不磨皮/JNI 异常保护/位图回收/OOM 复位/NOTICE 进包/CI 收敛） | `61f302a` | `53155588896` | **全绿**：静态闸门入 CI 通过、Build（单测）/ Lint 通过；`Signed Release` 按新规则在普通 main push **正确 skipped**，无 bot 推 main 提交 |
| **R3 批次通过**（联机修后代理图/参数快照/前后对比/现场快捷参数/Sim 真管线） | `8dfe591`（首跑 `4684016` 编译红已修） | `53156574059` | **全绿**：Build（含新增 `CameraPreviewSummaryTest` 单测）/ Lint 通过，`Signed Release` 跳过 |
| **R4 批次 Android CI**（走查脚本加固/开关与滑杆/设置页对齐） | `a2714ec` | `53157184646` | **全绿**：Build（单测）/ Lint 通过，`Signed Release` 跳过 |
| 模拟器走查 第 1 轮（手动触发，本轮实测） | `a2714ec`（main） | `53157703221` | **6 项关键断言失败**（其余全部通过，含 AI 5 二级页/预设分组/我的预设/一键常驻页首可见/裁剪/模型中心/重置弹窗/完成标记机制）。失败项与诊断：① `DIAL DRAG`（起点半径 r=60 落在空心环内且拆两次 swipe 重锚起点）② `ONE CLICK TOGGLE`（`tap_switch_near` 按 x>W*0.55 排除了整行 toggleable 中心 x=540，误点上方 y≈1337 的「妆容」chip）③ `RECEIPT SHOWN`（导出实际成功，回执为「已保存到相册」，脚本查旧文案「已导出」）④⑤⑥ 相机下半页 3 项（新加的现场出片参数 3 行把「出片预设」推高，脚本大步幅滚动跨过了目标区）。全部为脚本问题，已针对性修复 |
| 模拟器走查 第 2 轮（修脚本后复跑） | `f069459`（main） | `53163020219` | **4 项失败**（`CAMERA LOWER PRESETS` / `CAMERA AUTO EXPORT ROW` / `CAMERA QUICK PARAMS` / `CAMERA RETOUCHED PREVIEW`）：向上回滚手势起点 `0.45H` 落在上方取景框内被取景框手势吞掉、控制区纹丝不动 |
| 模拟器走查 第 3 轮 | `a9ce438`（main） | `53168259100` | **1 项失败**（`CAMERA RETOUCHED PREVIEW`）：修后代理图与 `LastShotCard` 在新片拍摄后已正常展示（`K2_camera_after_shot.xml` 有「修后预览（按住看原图）」「正在看：修后代理图」），失败因后续翻页后断言段用交替上下滚原地踏步没回到顶部 |
| 模拟器走查 第 4 轮 | `7b84dfe`（main） | `53171958527` | **1 项失败**（`CAMERA PICK CHIPS`）：单向回顶查修后预览通过，但挑片芯片位于胶片条上方、随后只向下滚一屏未到芯片区 |
| **模拟器走查 第 5 轮（全绿）** | `5852f5e`（main） | `53244559666` | **成功**（`Fail if walkthrough critical assertions failed` 通过，0 条关键断言失败）；同 commit Android CI `53244545053` 全绿 |
| **R5 发版提交**（升 versionCode 38 / 0.11.0 + 文档全量回填 / 清理） | `b329ff0`（main） | `53251080830` | **全绿**：Build（静态闸门 + 584 单测）/ Lint / Check signing；Signed Release 与 Publish 按非 tag 规则跳过 |
| **v0.11.0 tag 发版** | `v0.11.0`（tag，指向 `b329ff0`） | `53251533753` | **五 job 全绿**：Build Debug / Lint / Check signing / Signed Release / **Publish GitHub Release** —— Release 页已挂 `pixelcake-v0.11.0-release.apk`（36,211,022 字节） |

---

## 2. 两条工作流

| 工作流 | 触发 | 做什么 |
|---|---|---|
| `android.yml`（Android CI） | push `main`（忽略纯 `docs/**` 与 `README.md`）/ push `v*` tag（不受 `paths-ignore` 影响）/ 指向 main 的 PR / 手动 `workflow_dispatch` | 并行跑 `build`（静态闸门 + assembleDebug + 单测）与 `lint` → `check-signing` → `release`（**仅 tag 或手动触发**时执行，验签非 Debug 证书、上传签名 APK 与 R8 mapping）→ `publish`（仅 tag：先校验 tag 与 versionName 一致，再 `gh release create` 挂 `pixelcake-<tag>-release.apk`） |
| `emulator-audit.yml`（模拟器走查） | 仅手动 `workflow_dispatch`（或 push `emulator-audit` 分支） | 构建 debug 包 → 启 KVM API 36 模拟器（x86_64 经 ARM 转译运行 arm64-only 包）→ push 测试图 → 跑 `scripts/emulator_audit_drive.py` → 上传 `audit-art/`（截图、uiautomator XML、`drive-log.txt`、`logcat`） |

**并发与取消策略**：分支 main 普通 push 可取消同分支旧 run（`cancel-in-progress: true`）；**tag 发布不取消**（防止同 tag 重推顶掉正在发布的 job）。手动走查不往 main 提交证据；失败时 `android.yml` 也**不再**用 `git add -f` 把日志提交回 main（自 R2 起废除），改为写 `$GITHUB_STEP_SUMMARY` 失败摘录 + 上传 artifact。

---

## 3. 推送前静态闸门（本地无编译器）

本机不装 Android 环境，CI 是唯一编译器。本地静态闸门脚本已**入库**为 `scripts/kotlin_gates.py`（CI `build` job 也会执行 `--selftest` 与全量扫描）：

| 闸门 | 作用 | 判绿条件 | 查不出的东西 |
|---|---|---|---|
| `scripts/kotlin_gates.py --selftest` | 脚本自身坏例/好例反向自测 | `selftest PASS` | — |
| `scripts/kotlin_gates.py --root app/src` | 括号配平（模板/嵌套注释感知）、仓内 import 存在性、顶层函数实参个数、CE 重抛检查 | `unbalanced=0, import_issues=0, arity_issues=0, ce_issues=0, total=0`（`usage_report_only` 只报告不计分） | **未 import 的成员/扩展函数**（如 `rememberUpdatedState`）、**命名参数名拼错/漏声明**（如批次 I `onEraseRadiusChange`）、**尾随 lambda 绑错参数**、类型不匹配 |
| Python `ast.parse` | 走查脚本语法 | 无异常 | 运行期节点定位与坐标 |
| `git diff --check` | 空白符错误 | 无输出 | — |

运行细节与闸门教训见 `ENGINEERING_NOTES.md` §1.3 / §1.6 / §5.7。

---

## 4. 发版一致性（四者必须同时改 + CI 校验）

`app/build.gradle.kts`（`versionCode` / `versionName`）→ git tag（`v<versionName>`）→ `AboutSheet` 显示（`PackageManager` 读取）→ 本文件「当前状态」表。
自 R2 起 `publish` job 自动断言 `versionName == ${GITHUB_REF_NAME#v}`；`publish` 用 `gh release create --verify-tag`，只有 build/lint/release 全绿才执行。

> ⚠️ **已推送的 tag 不可删除、不可移动。** 打 tag 前先 `git fetch origin --tags` 并确认本地 `HEAD == origin/main` 且 `versionName` 与目标 tag 一致。
> 例外备案（2026-12-31）：`v0.10.0` 首次因本地落后远端 3 个提交而误打在 `bd777ef`（0.9.8 代码）上，当轮 CI `52889988157` 在 Signed Release 前被取消（**未发出错误 Release**），经用户确认后删除该 tag 并在 `8fe1522` 重打重推成功。此后仍严格执行「不可删除、不可移动」。

---

## 5. 网络与工具链记录

- 本机 `api.github.com` 直连偶发抽样超时/502：`curl` 用 `-k --resolve api.github.com:443:<ip>` 轮换
  `140.82.112.6 / 140.82.121.6 / 20.205.243.168 / 140.82.114.6 / 20.27.177.118` 可稳定访问（Python `http.client` 直连部分 IP 会超时，**优先调 Windows `curl` 二进制**）。
- **路径坑**：Git Bash 的 `/tmp` 对 Windows 原生 Python 不可见——`curl -o` 输出路径请直接给 Windows 绝对路径（如 `C:/Users/.../Temp/out.json`），Python 再读同一路径。
- PAT 只写进 curl 的 header 临时文件（`-H @file`）或环境内短期使用，**不进命令行参数、不入库**；用完删除临时文件。
- `git push` / `git fetch` 走凭据管理器可正常推拉（PAT 不手写进 remote URL）。

---

## 6. 连着红怎么读

- **看最新 run 别拿错列表**：push 后 GitHub 建新 run 有几秒索引延迟，立刻查 `runs?per_page=1` 可能拿到**上一轮已结束的 run**——先按 `head_sha` 过滤确认是本次提交再轮询。
- 真编译错特征：日志中出现 `e: file:///.../*.kt:行:列 ...`；若 Build 挂在 `Run unit tests` 而 Lint 已绿，说明 **Kotlin 编译已通过**，是单测断言失败（下载 `unit-tests-log-<run_id>` artifact 看 `FAILED` 行）。
- `ci-log-bot` 已废除：历史 main 上的 `ci-log: ...` 提交只代表当时轮次的失败快照；`.gitignore` 已忽略根目录 `*.log`，**不要再从仓库根的旧日志文件读历史报错**（R2 已把被误跟踪的 `lint-debug.log` / `unit-tests.log` 从索引清除）。

---

## 7. 遗留（需真机 / 视觉 / 立项）

- **相机 USB 真机链路**（最高优先）：插线授权、Sony A7C II PC Remote 握手、取景帧率与曝光显示、遥控快门、60MB ARW 下载速度、RAW 方向与自动修图降级、长时间出片稳定性与内存峰值。
- **v0.11.0 新界面与交互真机视觉验收**：AI 精修二级页与一键副标题、横拖目标提示、工具内撤销按钮、风格预设强度环位置、相机修后代理图前后对比手感、fontScale 1.3 下布局。
- **联机工程风险**：USB 下载期取景互卡、长批量无后台前台服务保活（挂账见 `ENGINEERING_NOTES.md` §31.18）。
- **后续能力路线**：F1~F6（频率分离磨皮、局部控制点/画笔与透视、修复画笔、BlazePose 身材、背景非生成式、高位深导出）未启动，见 `DEV_PLAN.md` §11.5。

---

## 8. 走查脚本现状与维护纪律（2027-01-01 R4 后）

### 8.1 本轮已同步与加固的断言

| 断言 / 机制 | 当前状态 |
|---|---|
| AI 精修二级 chip（`AI SUBTABS` / `ai_tab_text`） | 5 项 `肤质/面部/身材/妆容/追色与一致性`；新增 chip 行横向溢出左滑查找兜底；面板内断言按可见性滚动收集 |
| `AI BASELINE SYNC` | 改为断言 `设为基准` + `应用基准到当前照片` + `后续出片同步`（PR #5 后的真实文案） |
| `ONE CLICK PINNED` | 改为诚实口径「追色页滚回页首后一键精修在可见视口内」（不再拿滚出屏幕仍在 XML 的节点冒充钉住） |
| `PRESET GROUPS` / `ADAPTIVE PRESET` | 预设按 5 个无歧义组标题断言；预设强度自适应开关已改为常驻（未选预设也可开关），初始页即可断言通过 |
| `DIAL DRAG` | 改向上回滚查找（强度环在推荐位下、网格上方）+ 圆周切向两段手势，按 `StrengthDialAccumulator` 相对角语义断言读数相对前值增减且在 0..100 内 |
| `MY PRESETS TAB` | 改为精确断言 `存为预设` 与 `导入`（消除 `"预设"` 恒真假绿） |
| `TOOLS PAGE` / `DETAIL COMMON 4` / `TONE COMMON 8` | 与现有文案对齐；工具页含新增的「撤销上一笔 / 重做一笔」（脚本断言原有 5 个几何/画布工具项仍齐全） |
| 相机段（K2） | 保留取景/快门/选片/批量/断开断言；缩略图匹配兼容失败态后缀；新增 `CAMERA QUICK PARAMS`（现场出片参数区）与 `CAMERA RETOUCHED PREVIEW`（演示真管线修后代理图/角标展示） |
| 设置与关于（K 段） | 重置弹窗仍断言 15 项与「缓存与照片不受影响」；模型中心滚动断言含 478 点关键点模型；新增 `ABOUT SHEET OPEN` 与 `ABOUT NOTICE READABLE`（验证 APK 内置 `NOTICE` 与 LibRaw CDDL 声明离线可读） |
| 防假绿闸门 | 脚本正常结束写 `walkthrough-completed.flag`；`emulator-audit.yml` 缺该文件即 `exit 1`（连同原有的导入失败 flag 与关键断言失败 flag 双闸门） |
| 已清理项 | 删除原只写日志不调 `check()` 的 `DECK COLLAPSED-BY-DRAG` 过期日志项（原恒 False 误导阅读）；`visible_node` 同时过滤屏幕内 x 坐标；开关查找兼容 `ParamSwitchRow` 整行 `toggleable`（找不到右侧独立开关时点标签行） |

### 8.2 通用维护纪律

- **界面文案一改，断言必须同批改**（本轮 `AI BASELINE SYNC` 就是 PR #5 改文案未同步脚本的实例）。
- 断言子串要防误命中（如 `"风格"` 是一级 tab「风格预设」子串、`"预设"` 是 tab「我的预设」子串）；优先 `visible_node`（验证视口 bounds 与屏幕内坐标）而非全局 XML 字符串 `in`。
- **别把 JVM 单测绿当走查绿**：菜单/文案改动后，在 main 的 Android CI 绿之后手动触发 `emulator-audit.yml`，并在本节/§1.1 记录真实 run 结论。
