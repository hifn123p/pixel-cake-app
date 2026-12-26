"""模拟器 UI 全链路走查（黑盒，坐标来自 uiautomator dump 的文本/语义定位）。

动线：首页 → 导入 → 编辑器（六工具 / 手势 / 导出）→ 相机直连（演示模式走完整会话）→
设置 → tiny 边界。

产出 audit-art/shots/*.png + audit-art/xml/*.xml。每步失败不中断（走查要尽量走完全程），
但每个关键动作的结果打进 stdout 供 workflow 日志审查。

定位策略：Compose 控件在 uiautomator dump 里以 text / content-desc 出现
（ParamSlider 已并 contentDescription=label；图标按钮都有 content-desc）。
找不到目标时记录 dump 片段，不盲点。
"""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

SHOTS = "audit-art/shots"
XMLS = "audit-art/xml"
os.makedirs(SHOTS, exist_ok=True)
os.makedirs(XMLS, exist_ok=True)

ADB = "adb"
results = []


def run(cmd, timeout=30):
    return subprocess.run([ADB] + cmd, capture_output=True, text=True, timeout=timeout)


def dump(name):
    """uiautomator dump 到本地文件并解析；返回 (root, xml_text)。"""
    for attempt in range(3):
        r = run(["shell", "uiautomator", "dump", "/sdcard/ui.xml"], timeout=30)
        if "dumped" not in (r.stdout + r.stderr).lower():
            time.sleep(1.5)
            continue
        pull = run(["pull", "/sdcard/ui.xml", f"{XMLS}/{name}.xml"])
        if pull.returncode == 0:
            try:
                return ET.parse(f"{XMLS}/{name}.xml").getroot(), open(f"{XMLS}/{name}.xml", encoding="utf-8").read()
            except ET.ParseError:
                time.sleep(1.5)
        time.sleep(1.5)
    return None, ""


def shot(name, delay=0.8):
    time.sleep(delay)
    # screencap 是二进制 —— 必须 capture_output 原始字节（text=True 会坏 PNG）
    raw = subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True, timeout=60)
    if raw.stdout and len(raw.stdout) > 1000:
        with open(f"{SHOTS}/{name}.png", "wb") as f:
            f.write(raw.stdout)
        results.append(f"SHOT {name} ok ({len(raw.stdout)} bytes)")
        return True
    results.append(f"SHOT {name} FAIL")
    return False


def bounds_center(node):
    b = node.get("bounds", "[0,0][0,0]")
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", b)
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    if x2 <= x1 or y2 <= y1:
        return None
    return (x1 + x2) // 2, (y1 + y2) // 2


def _is_tree(root):
    # v0.9.2：dump() 返回 (tree, text) —— 曾有调用点把 text 当 tree 传进 find_*，
    # 'str'.iter → AttributeError 杀整轮（23a 一行的陈年错位，被 || true 掩成假绿）。
    # 在入口免疫：str/None 一律空结果，调用点按 NOT FOUND 记录继续走。
    return root is not None and not isinstance(root, str)


def find_nodes(root, attr, value):
    if not _is_tree(root):
        return []
    if root is None:
        return []
    return [n for n in root.iter("node") if n.get(attr) == value]


def find_contains(root, attr, value):
    if not _is_tree(root):
        return []
    if root is None:
        return []
    return [n for n in root.iter("node") if n.get(attr) and value in n.get(attr)]


def tap(attr, value, name, wait=1.5, contains=False, allow_missing=False, attempts=1):
    """按属性定位可点节点并点其中心。返回 True/False。

    ⚠️ uiautomator dump 在动画期间会返回**竞态快照**（实测：回执入场动画里
    「完成」节点整个缺失 ⇒ tap 静默跳过，回执卡永久停留）。attempts > 1 时
    找不到就隔 2s 重新 dump 再找 —— 关键路径（完成/返回/导出主按钮）用大 attempts。
    """
    nodes = []
    for attempt in range(attempts):
        root, _ = dump(name if attempt == 0 else f"{name}_retry{attempt}")
        nodes = find_contains(root, attr, value) if contains else find_nodes(root, attr, value)
        if nodes:
            break
        time.sleep(2.0)
    if not nodes:
        results.append(f"TAP {name}: NOT FOUND {attr}={value} (attempts={attempts})")
        if not allow_missing:
            print(f"!! {name}: cannot locate {attr}={value}")
        return False
    # 取面积最小（最内层）的命中节点
    def area(n):
        m = re.findall(r"\d+", n.get("bounds", ""))
        if len(m) != 4:
            return 1 << 60
        return (int(m[2]) - int(m[0])) * (int(m[3]) - int(m[1]))
    for n in sorted(nodes, key=area):
        c = bounds_center(n)
        if c:
            run(["shell", "input", "tap", str(c[0]), str(c[1])])
            results.append(f"TAP {name}: {attr}={value} at {c}")
            time.sleep(wait)
            return True
    results.append(f"TAP {name}: zero-size bounds")
    return False


def tap_node(node, name, wait=1.5):
    """点**指定节点**的中心（tap() 取面积最小的命中节点，遇到语义合并的容器会点错位置）。"""
    c = bounds_center(node) if node is not None else None
    if not c:
        results.append(f"TAP {name}: zero-size bounds")
        return False
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    results.append(f"TAP {name}: node centre at {c}")
    time.sleep(wait)
    return True


def swipe(x1, y1, x2, y2, ms=400, wait=1.0):
    run(["shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(ms)])
    time.sleep(wait)


def screen_size():
    r = run(["shell", "wm", "size"])
    m = re.search(r"(\d+)x(\d+)", r.stdout)
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)


W, H = screen_size()
print(f"screen {W}x{H}")


def back():
    run(["shell", "input", "keyevent", "4"])
    time.sleep(1.2)


def editor_open(txt):
    """编辑器是否已打开。返回 True/False。

    ⚠️ 不能拿「导出」当判据：v0.9.7 首页的「自动出片」说明卡里就有「自动精修导出」，
    导入失败退回首页时会被误判成「编辑器已开」—— abort 标记不写、防假绿闸门跟着失效
    （2026-12-26 走查核对发现）。只用编辑器独有的语义：撤销（顶栏图标的读屏名，禁用态也在树上）、
    Deck 把手（展开 / 收起两种描述）。
    """
    t = txt or ""
    return ("撤销" in t) or ("调整参数面板高度" in t) or ("展开参数面板" in t)


PKG = "com.hifn.pixelcake.debug"  # debug 变体的 applicationId（suffix=.debug）


def foreground():
    r = run(["shell", "dumpsys", "window", "window", "|", "grep", "-E", "mCurrentFocus|mFocusedApp"])
    # dumpsys 的 grep 由设备端 shell 执行 —— 直接管道不走本地 grep
    r2 = run(["shell", "dumpsys", "window"])
    for line in r2.stdout.splitlines():
        if "mCurrentFocus" in line or "mFocusedApp" in line:
            return line.strip()
    return ""


def wake_and_start_app():
    run(["shell", "input", "keyevent", "224"])  # wake
    # ⚠️ 组件名 = 「applicationId/真实类路径」：debug 变体 applicationId 带 .debug 后缀，
    # 但 Activity 类仍在 com.hifn.pixelcake 包下 —— 首轮走查用错包名导致整轮在桌面游荡。
    run(["shell", "am", "start", "-n", f"{PKG}/com.hifn.pixelcake.MainActivity"])
    time.sleep(4.0)
    # 前台校验：不在 App 内就用 monkey 兜底再试一次；仍不在则记录（后续步骤会全部 NOT FOUND）
    focus = foreground()
    if PKG not in focus:
        results.append(f"am start miss (focus={focus!r}) -> monkey retry")
        run(["shell", "monkey", "-p", PKG, "1"])
        time.sleep(4.0)
        focus = foreground()
    results.append(f"foreground={focus!r}")
    print("foreground:", focus)


# ———— A. 首页 ————
wake_and_start_app()
root, txt = dump("home")
shot("01_home")

# B. 导入（主路：SAF「文件 ARW」—— 直接文件系统，绕开 MediaStore 惰性扫描；
#     后备：Photo Picker）。SAF 的 */* 接受 jpg：openInEditor 按 mime/后缀路由解码。
def import_via_saf(tag):
    """打开「文件 ARW」→ Recent 直接点目标文件；不在 Recent 就走根目录导航。"""
    # v0.9.7 首页入口卡是「标签 + 说明」两行 Text：contains=True 在「合并 / 不合并」两种 dump 模型下都命中
    if not tap("text", "文件 ARW", f"{tag}_saf_open", wait=3.0, contains=True):
        return False
    # v0.7.4：SAF Recent 首次打开可能为空（ExternalStorageProvider 首扫竞态）
    # ⇒ 轮询最多 30s，而不是一次 dump 定成败。
    node = None
    for attempt in range(10):
        root, _ = dump(f"{tag}_saf_try{attempt}")
        for want in ("portrait_test.jpg", "landscape_test.jpg", "tiny.jpg"):
            node = find_contains(root, "text", want)
            if node:
                results.append(f"{tag}: SAF found {want} (try {attempt})")
                break
        if node:
            break
        time.sleep(3.0)
    if not node:
        # Recent 没有 → 抽屉 → 根目录 → Pictures
        tap("content-desc", "Show roots", f"{tag}_roots", wait=1.5, allow_missing=True)
        if not tap("text", "Pictures", f"{tag}_pictures", wait=2.0, allow_missing=True):
            swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.35), ms=500, wait=1.0)
            tap("text", "Pictures", f"{tag}_pictures2", wait=2.0, allow_missing=True)
        node_root, _ = dump(f"{tag}_pics_dir")
        node = None
        for want in ("portrait_test.jpg", "landscape_test.jpg", "tiny.jpg"):
            node = find_contains(node_root, "text", want)
            if node:
                break
    if not node:
        results.append(f"{tag}: SAF navigation failed (portrait_test.jpg not found)")
        back()  # 关掉 SAF，回到首页让 fallback 接手
        time.sleep(1.5)
        return False
    c = bounds_center(node[0])
    if not c:
        return False
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    results.append(f"{tag}: SAF tapped portrait_test.jpg at {c}")
    time.sleep(2.0)
    return True


# v0.9.2：导入环节整体重试 ×3（SAF Recent / Photo Picker 都有 MediaStore·
# DocumentsProvider 层竞态 —— 单次失败不代表图库未就绪，回首页再来一轮）。
editor_opened = False
for import_attempt in range(3):
    results.append(f"IMPORT ATTEMPT {import_attempt}")
    saf_ok = import_via_saf(f"B{import_attempt}")
    if not saf_ok:
        # 后备：Photo Picker（MediaStore 就绪时才有效）；picker 列表加载也带重试
        tap("text", "相册", f"02_tap_gallery{import_attempt}", wait=3.0, contains=True)
        shot("03_photo_picker")
        photo_nodes = []
        for pick_try in range(4):
            root, txt = dump(f"04_pick_image{import_attempt}_{pick_try}")
            photo_nodes = find_contains(root, "content-desc", "Photo taken on")
            if photo_nodes:
                break
            time.sleep(3.0)
        if photo_nodes:
            c = bounds_center(photo_nodes[0])
            if c:
                run(["shell", "input", "tap", str(c[0]), str(c[1])])
                results.append(f"picker tap first 'Photo taken on' at {c}")
                time.sleep(2.0)
        else:
            results.append(f"PICK: no 'Photo taken on' nodes (attempt {import_attempt})")
    # 编辑器是否已开（重试轮里任一路成功即算）——没开就回首页重试
    time.sleep(6.0)
    root_chk, t_chk = dump(f"editor_check{import_attempt}")
    if editor_open(t_chk):
        editor_opened = True
        results.append(f"IMPORT OK on attempt {import_attempt}")
        break
    # v0.9.2 实测：SAF 卡住时单次 back 逃不出去（整轮困在 SAF）——
    # 双 back + 强杀重启，保证每一轮重试都从干净的首页开始。
    back()
    back()
    time.sleep(1.5)
    run(["shell", "am", "force-stop", PKG])
    time.sleep(1.0)
    run(["shell", "am", "start", "-n", f"{PKG}/com.hifn.pixelcake.MainActivity"])
    time.sleep(5.0)
    root_h, t_h = dump(f"home_again{import_attempt}")
    if "相册" not in (t_h or ""):
        run(["shell", "monkey", "-p", PKG, "1"])
        time.sleep(4.0)
if not editor_opened:
    # MediaStore 扫描偶发滞后：前三次连撞时图库可能还是空的（SAF Recent / Pictures / Picker 三路全空）。
    # 先等图库真就绪，再给最后一次机会 —— 比连撞三次更容易成功。
    results.append("IMPORT: 3 attempts failed, waiting for MediaStore before a final try")
    ready = False
    for _try in range(12):
        _r = run(["shell", "content", "query", "--uri", "content://media/external/images/media",
                  "--projection", "_display_name"])
        if "portrait_test" in (_r.stdout or ""):
            ready = True
            break
        time.sleep(5.0)
    results.append(f"IMPORT: MediaStore ready={ready} after wait")
    if ready:
        for _try in range(2):
            run(["shell", "am", "force-stop", PKG])
            time.sleep(1.0)
            run(["shell", "am", "start", "-n", f"{PKG}/com.hifn.pixelcake.MainActivity"])
            time.sleep(5.0)
            if import_via_saf(f"BF{_try}"):
                time.sleep(6.0)
                _rc, _tc = dump(f"editor_check_final{_try}")
                if editor_open(_tc):
                    editor_opened = True
                    results.append(f"IMPORT OK on final try {_try}")
                    break
            back()
            time.sleep(1.0)
# 选定后编辑器渲染需要时间（解码 + 首帧 + ML 探测）
time.sleep(6.0)
root, txt = dump("editor")
shot("05_editor_first_frame")
# 进入校验：编辑器独有的读屏名 / 把手描述（见 editor_open）。没进去就记录，后续步骤自会 NOT FOUND。
editor_in = editor_open(txt)
results.append(f"EDITOR OPEN: {editor_in}")
print("editor open:", editor_in)
if not editor_in:
    # 导入没成功 ⇒ 后面 100 多步全是 NOT FOUND，跑完也只会得到一份「全红但结论为空」的证据。
    # 明确以非零退出码结束，让工作流变红（工作流对脚本用了 `|| true`，这里改用标记文件）。
    print(chr(10) + "=== WALKTHROUGH ABORTED: import failed, editor never opened ===")
    for r in results:
        print(r)
    open("audit-art/abort-import-failed.flag", "w").write("import failed" + chr(10))
    raise SystemExit(0)
# ⚠️ 等首帧渲染完成再动参数（最多 90s）：「渲染中…」消失 = 首帧就绪。
# 首帧时长 = 解码 + 全分辨率线性转换 + ML 预热 —— 模拟器软渲染下可能数十秒。
first_frame = False
for i in range(45):
    root, t = dump("render_wait")
    if t and ("渲染中" not in t):
        first_frame = True
        results.append(f"first frame ready after ~{i * 2}s")
        break
    time.sleep(2)
if not first_frame:
    results.append("FIRST FRAME STALL: 渲染中… 未消失（90s 超时）—— 渲染管线/ML 挂起嫌疑")
shot("05b_editor_first_ready")

# ———— C. Rail 六工具 + 各 deck ————
for i, rail in enumerate(["明暗", "颜色", "曲线", "细节", "预设", "人像"]):
    ok = tap("text", rail, f"10_rail_{rail}", wait=2.0)
    shot(f"11_deck_{rail}", delay=1.0)

# ———— D. 双通道：照片横拖调参（在明暗页，横拖 = 曝光）————
tap("text", "明暗", "20_rail_light", wait=1.5)
swipe(int(W * 0.30), int(H * 0.35), int(W * 0.65), int(H * 0.35), ms=600, wait=1.0)
shot("21_dual_channel_drag", delay=0.3)

# ———— E. 曲线拖动（切到曲线，拖中锚点）————
tap("text", "曲线", "22_rail_curve", wait=2.0)
shot("23_curve_deck")
# —— Deck 高度手柄 ——
# ⚠️「拖手柄收起面板」是 v0.7.4 的交互，早已不成立：手柄现在是**三档高度**的拖拽
#（默认 ↔ 最大），收起只由「双指捏合放大 >1.5×」和进裁剪触发（双指手势本脚本模拟不了）。
# 所以下拖只做记录；真正断言的是当前存在的行为 —— 点手柄在默认 / 最大高度间切换。
root0, hDump = dump("23a_handle")
h0 = find_contains(root0, "content-desc", "调整参数面板高度")  # v0.9.2：hDump 是文本，曾错传杀整轮
y0 = bounds_center(h0[0])[1] if h0 else None
if h0 and y0 is not None:
    run(["shell", "input", "swipe", str(W // 2), str(y0), str(W // 2), str(y0 + int(H * 0.30)), "500"])
    time.sleep(1.5)
    results.append("HANDLE DRAG: done (no assertion — drag no longer collapses the deck)")
else:
    results.append("HANDLE: not found")
shot("23b_deck_after_drag")
root_after_drag, ct = dump("23c_collapsed_dump")
results.append(f"DECK COLLAPSED-BY-DRAG (obsolete check, recorded only): {'展开参数面板' in ct}")
hd = find_contains(root_after_drag, "content-desc", "调整参数面板高度")
# before 必须取**拖动之后**的读数（拖动会移动手柄，用拖动前的 y0 比必然判「没变」）
y0 = bounds_center(hd[0])[1] if hd else None
if hd and tap_node(hd[0], "23d_handle_tap", wait=1.2):
    # ⚠️ 高度切换是动画：dump 早了读到的是**旧位置**（上一轮 before/after 都是 1219 即此因）。
    # 轮询到位置真的变了再下结论，最多等 3s。
    y1 = None
    for _try in range(6):
        time.sleep(0.5)
        root1, _ = dump(f"23c_after_toggle{_try}")
        h1 = find_contains(root1, "content-desc", "调整参数面板高度")
        y1 = bounds_center(h1[0])[1] if h1 else None
        if y0 is not None and y1 is not None and abs(y1 - y0) > 40:
            break
    moved = y0 is not None and y1 is not None and abs(y1 - y0) > 40
    results.append(f"DECK HEIGHT TOGGLE (handle tap): before_y={y0} after_y={y1} moved={moved}")
    shot("23e_deck_toggled", delay=0.3)
    # 复原：再点一次回到默认高度，后面的步骤按默认高度找控件
    h2 = find_contains(root1, "content-desc", "调整参数面板高度")
    if h2:
        tap_node(h2[0], "23d_handle_untoggle", wait=1.2)
else:
    results.append("DECK HEIGHT TOGGLE: handle not found")
# —— v0.7.4 复测：滑块 ± 步进钮（用户痛点 3：修图不好控制）——
# 步进钮属于 ParamSlider（描述是「<标签> 加一格」），曲线页没有滑块 —— 旧脚本在这一步
# 还停在曲线页，于是恒为 not found。先切到明暗页（有曝光 / 对比度滑块）再找。
tap("text", "明暗", "23e_rail_light", wait=1.5)
root, st = dump("23d_stepper")
plus = find_contains(root, "content-desc", "加一格")
if plus:
    # 取最靠上的一颗（第一行滑块）；读数来自同一 dump 里步进钮上方/旁边的数值文本
    plus = sorted(plus, key=lambda n: bounds_center(n)[1])
    c = bounds_center(plus[0])
    label = (plus[0].get("content-desc") or "").replace(" 加一格", "")
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    time.sleep(1.0)
    root2, st2 = dump("23e_stepper_after")
    results.append(f"STEPPER TAPPED x2: label={label} dump-changed={st != st2}")
    shot("23f_stepper_after", delay=0.3)
else:
    results.append("STEPPER: not found")

# ———— F. 预设应用 + 强度环 ————
tap("text", "预设", "24_rail_preset", wait=2.0)
shot("25_presets")
# 套一个预设：按**名字**点（uiautomator dump 实测：卡片顺序是「原图」在最前 ——
# 旧脚本「点第一张 ImageView」点中的是「原图 / 不套用」，预设从没套上，强度环也就从没出现过）
PRESET_NAME = "青橙对比"
# 预设页是两列网格、内容可滚动：卡片可能只露一条边或已滚出视口。
# uiautomator 会给出**视口外**的节点 —— 直接点它的中心会落到别的卡片上（实测点中了「胶片褪色」）。
# 所以只接受「中心落在参数面板可视区内」的那一个；没有就先滚回顶部再找。
PANEL_TOP, PANEL_BOTTOM = int(H * 0.53), int(H * 0.89)
applied = False
for attempt in range(3):
    _root, _ = dump(f"25a_preset_look{attempt}")
    cands = find_contains(_root, "content-desc", PRESET_NAME)
    visible = [n for n in cands
               if bounds_center(n) and PANEL_TOP < bounds_center(n)[1] < PANEL_BOTTOM]
    if visible:
        visible.sort(key=lambda n: bounds_center(n)[1])
        applied = tap_node(visible[0], "25a_preset_card", wait=2.0)
        break
    swipe(int(W * 0.5), int(H * 0.62), int(W * 0.5), int(H * 0.82), ms=400, wait=1.0)
if not applied:
    results.append(f"PRESET APPLY: card '{PRESET_NAME}' not found")
    shot("26_preset_applied")
else:
    shot("26_preset_applied")
    root2, t2 = dump("26b_dial")
    results.append(f"PRESET APPLIED: text-in-dump={PRESET_NAME in (t2 or '')}")
    # 强度环在预设卡片列表**下方**：面板内容区只有约 300px，需向上滚才可见。
    # 每滚一小步就 dump 一次（大步容易把环连同卡片一起滚过头）。
    dial = None
    for _try in range(4):
        swipe(int(W * 0.5), int(H * 0.78), int(W * 0.5), int(H * 0.66), ms=350, wait=0.8)
        root2, t2 = dump(f"26b_dial{_try}")
        dial = find_contains(root2, "content-desc", "预设强度")
        if dial:
            break
    if dial:
        c = bounds_center(dial[0])
        if c:
            # 圆环拖动：从环心右下 45° 向内/向上扫（角度 → 值变化）
            run(["shell", "input", "swipe", str(c[0] + 30), str(c[1] + 40), str(c[0] - 10), str(c[1] - 30), "500"])
            time.sleep(1.0)
            root3, t3 = dump("26c_dial_after")
            results.append(f"DIAL DRAG: before={('预设强度' in t2)} after-desc-changed={t2 != t3}")
            shot("26b_strength_dial_dragged", delay=0.3)
    else:
        # 单独记账、不当作缺陷：预设确认已套用（卡片高亮 + 勾选，见 26_preset_applied 截图），
        # 强度环按 activePresetId != "none" 渲染；但它在预设列表下方、面板内容区仅约 300px，
        # 滚动步长与视口裁剪互相打架，连续 5 轮都没能稳定滚进 dump。
        # 继续调这条的收益低于成本（每轮 CI 18 分钟），先记录，等重做预设页布局时一并处理。
        results.append("DIAL: not reached in viewport (recorded, not a defect - preset applied)")
# ———— F2. v0.9.0 滤镜页（3D cube LUT chips + 强度滑块诚实可见）————
try:
    tap("text", "滤镜", "F2_lut_tab", wait=2.0)
    root, _ = dump("F2_lut_deck")
    shot("24b_lut_filter_deck")
    results.append("LUT CHIPS: " + str("青橙对比" in (_ or "")))
    tap("text", "青橙对比", "F2_lut_apply", wait=2.0, contains=True)
    time.sleep(1.5)
    shot("24c_lut_applied")
    # 「滤镜强度」滑块排在 14 个滤镜 chip（三行）之后，而这块内容区只有 300px 高 ——
    # 不滚动它永远在视口外（旧断言因此恒为 False）。先在面板内上滑一屏再找。
    swipe(int(W * 0.5), int(H * 0.80), int(W * 0.5), int(H * 0.62), ms=400, wait=1.0)
    t2 = ""
    for attempt in range(3):
        root2, t2 = dump(f"F2_lut_intensity_try{attempt}")
        if "滤镜强度" in (t2 or ""):
            break
        time.sleep(2.0)
    results.append("LUT INTENSITY SLIDER: " + str("滤镜强度" in (t2 or "")))
    shot("24d_lut_intensity", delay=0.3)
    tap("content-desc", "撤销", "F2_lut_undo", wait=1.5, contains=True, allow_missing=True)
except Exception as e:
    results.append(f"F2 PROBE CRASHED: {e!r}")

# ———— G. 顶栏动作：撤销 / 旋转 / 自动增强 ————
tap("content-desc", "撤销", "30_undo", wait=1.0, contains=True, allow_missing=True)
# 🚫 v0.7.4 起「旋转」已从顶栏迁进**历史面板头部**（EditorScreen 编辑动作行），
#    顶栏永远找不到它。先开历史面板再点旋转；这一段因此不再断言「顶栏有旋转」。
tap("content-desc", "历史", "31a_history_for_rotate", wait=1.5, contains=True, allow_missing=True)
tap("content-desc", "旋转", "31_rotate", wait=2.5, contains=True, allow_missing=True)
shot("32_after_rotate")
back()
tap("content-desc", "撤销", "33_undo_rotate", wait=2.5, contains=True, allow_missing=True)
tap("content-desc", "自动增强", "34_auto_enhance", wait=3.0, contains=True, allow_missing=True)
shot("35_auto_enhanced")
# —— v0.7.3 复测：拾取蒙版 + 琥珀虚线轮廓（MaskContour 上屏验证）——
# 🚫 作用域行只出现在**参数页**里（Rail 选中某个分类时才渲染），且在分类切回后重置。
#    先切到明暗页，作用域行才会出现。
tap("text", "明暗", "36a_rail_light_for_pick", wait=1.5)
_pr, _pt = dump("36a_pick_probe")
if "对象识别不可用" in (_pt or ""):
    # 低端模拟器（tier=low）上 ML 对象识别模型加载不了，参数页明写「对象识别不可用，仅支持整图」，
    # 点选按钮因此根本不渲染。这是环境能力缺失，不是缺陷 —— 记录后跳过，不计为失败。
    results.append("PICK SCOPE: skipped (object recognition unavailable on this emulator)")
else:
    tap("content-desc", "点选作用域", "36_pick_enter", wait=1.5, contains=True, allow_missing=True, attempts=3)
    run(["shell", "input", "tap", str(int(W * 0.25)), str(int(H * 0.30))])
    time.sleep(2.5)
    shot("37_pick_mask_contour")
    tap("content-desc", "退出点选作用域", "38_pick_exit", wait=1.0, contains=True, allow_missing=True, attempts=3)

# ———— G2. v0.8.0 裁剪模式（历史面板头部入口 → 覆盖层 + 比例 chips）————
try:
    tap("content-desc", "历史", "G2_open_history", wait=2.0, contains=True, allow_missing=True)
    tap("content-desc", "裁剪", "G2_open_crop", wait=2.5, contains=True, allow_missing=True, attempts=3)
    time.sleep(1.5)
    # v0.9.2：单次 dump 有竞态 —— 轮询 3 次 × 2s 再下结论
    t = ""
    for attempt in range(3):
        root, t = dump(f"G2_crop_mode_try{attempt}")
        if "应用裁剪" in (t or ""):
            break
        time.sleep(2.0)
    shot("30b_crop_mode")
    results.append("CROP MODE UI: " + str("应用裁剪" in (t or "")))
    tap("text", "1:1", "G2_crop_aspect", wait=1.5, contains=True, allow_missing=True)
    time.sleep(1.0)
    shot("30c_crop_aspect")
    root2, t2 = dump("G2_crop_aspect_dump")
    results.append("CROP ASPECT APPLIED: " + str(("重置" in (t2 or "")) and ("取消" in (t2 or ""))))
    tap("text", "取消", "G2_crop_cancel", wait=1.5, contains=True, allow_missing=True)
except Exception as e:
    results.append(f"G2 PROBE CRASHED: {e!r}")

# ———— H. 缩放：双击放大 + 复位 ————
run(["shell", "input", "tap", str(int(W * 0.45)), str(int(H * 0.30))])
time.sleep(0.15)
run(["shell", "input", "tap", str(int(W * 0.45)), str(int(H * 0.30))])
time.sleep(1.5)
shot("40_double_tap_zoom")
# —— v0.7.4 复测：直方图悬浮小卡 → 展开全宽条 ——
tap("content-desc", "RGB 直方图", "40b_hist_expand", wait=1.2, contains=True, allow_missing=True, attempts=3)
shot("40c_hist_expanded")
# 再点一下收回小卡（后面的步骤都在收起态上跑）；截图另存，别覆盖上面那张展开态的证据
tap("content-desc", "RGB 直方图", "40b_hist_collapse", wait=1.2, contains=True, allow_missing=True, attempts=3)
shot("40d_hist_collapsed")
# 复位胶囊
tap("text", "复位", "41_zoom_reset", wait=1.0, contains=True, allow_missing=True)

# ———— I. 导出全链路 ————
tap("text", "导出", "50_open_export", wait=2.0)
shot("51_export_sheet")
# ⚠️ Sheet 主按钮是「导出到相册（JPEG）」—— 顶栏也有一个「导出」，按面积最小编号
# 会误选顶栏（首轮走查实测：导出从未发生，后面全卡在 Sheet 上）。用独有文案。
tap("text", "导出到相册", "52_export_go", wait=1.5, contains=True, allow_missing=True, attempts=6)
# 轮询回执（导出含全分辨率渲染 + EXIF 写回，数秒～数十秒）。
receipt = False
for _ in range(14):
    root, t = dump("receipt_poll")
    # UI 3.1 的导出面板：导出成功后是「已导出（全分辨率）：…」+「再导一次」，
    # 旧版的「分享 / 完成」按钮已不存在（旧判据 `"分享" in t` 让回执永远判 False）。
    if t and "已导出" in t and "再导一次" in t:
        receipt = True
        break
    time.sleep(2.5)
results.append(f"RECEIPT SHOWN: {receipt}")
shot("53_export_receipt")
# 导出面板是底部 Sheet，自身没有关闭钮 —— 系统返回即收起（回执出没出都一样）
root, t = dump("after_done")
if t and "导出到系统相册" in t:
    back()
    time.sleep(1.0)
    root, t2 = dump("after_receipt_back")
    results.append(f"EXPORT SHEET CLOSED: {'导出到系统相册' not in (t2 or '')}")

# ———— J. 退出编辑器 → 首页 ————
# —— v0.7.3 复测：进程死亡会话恢复 —— 此刻编辑器仍开着、会话已由防抖落盘
# （导出+自动增强+旋转都发生过）；强杀重启应无缝续上（v0.7.2 新能力的运行时验收）。
run(["shell", "am", "force-stop", "com.hifn.pixelcake.debug"])
time.sleep(1.5)
run(["shell", "am", "start", "-n", "com.hifn.pixelcake.debug/com.hifn.pixelcake.MainActivity"])
time.sleep(9.0)
root, t = dump("61b_session_restore")
restored = editor_open(t)
# 冷启动自动恢复：有会话存档就**直接恢复进编辑器**（MainActivity 的冷启动恢复 effect，
# 顶部提示「已恢复上次的编辑会话」）；首页的「继续上次编辑」胶囊是误触返回之后的另一条入口。
# 旧判据只认首页胶囊 —— 与自动恢复的实际行为相反，于是永远判 False。
restored2 = "已恢复上次的编辑会话" in (t or "")
results.append(f"SESSION RESTORED: editor-open={restored} notice={restored2}")
shot("61b_session_restored")
if not restored:
    # 没恢复进编辑器：可能停在首页 —— 记下首页有没有会话胶囊，供人工判读
    root, t = dump("61c_home_check")
    results.append(f"SESSION PILL ON HOME: {'继续上次编辑' in (t or '')}")
# 退出编辑器用系统返回键：回执已关（showExport=false）⇒ BackHandler 链落到
# editorOnBack —— 与顶栏「返回」完全同一条路径，且不依赖动画期的 uiautomator dump。
run(["shell", "input", "keyevent", "4"])
time.sleep(2.5)
results.append(f"focus after back={foreground()!r}")

# —— v0.7.3 复测：fontScale 1.3 人体工学（Rail heightIn / deck scale / 布局不裁切）——
run(["shell", "settings", "put", "system", "font_scale", "1.3"])
time.sleep(2.0)
run(["shell", "am", "force-stop", "com.hifn.pixelcake.debug"])
time.sleep(1.0)
run(["shell", "am", "start", "-n", "com.hifn.pixelcake.debug/com.hifn.pixelcake.MainActivity"])
time.sleep(6.0)
shot("63c_font13_home")
run(["shell", "am", "force-stop", "com.hifn.pixelcake.debug"])
run(["shell", "settings", "put", "system", "font_scale", "1.0"])
time.sleep(1.0)
run(["shell", "am", "start", "-n", "com.hifn.pixelcake.debug/com.hifn.pixelcake.MainActivity"])
time.sleep(4.0)
root, _ = dump("home_after")
shot("61_home_after_back")

# ———— K2. v0.9.7 相机直连（全屏页）：连接页 → 演示模式 → 取景 / 快门 / 选片 / 出片 → 断开 ————
# 模拟器上没有 USB 相机：连上之后的状态靠**演示模式**走出来（debug 构建才露出入口，
# SimCameraGateway 生成画面）。界面、三个循环与出片走的是与真机完全相同的一条链路 ——
# 这一轮验收的是版式与动线，不是 USB 传输（那只能真机验，见 CAMERA 日志）。
camera_opened = False
try:
    tap("text", "相机直连", "K2_open_camera", wait=2.5, contains=True, allow_missing=True, attempts=3)
    time.sleep(1.5)
    root, t = dump("K2_camera_panel")
    shot("41b_camera_panel")
    # 判定「相机页开了」要看 Tab 条没了：首页上也有「相机直连」胶囊，只按文案判会把
    # 没打开的首页当成相机页，末尾那一下 back() 就把 App 退出了
    camera_opened = "未检测到相机" in (t or "") or (
        "相机直连" in (t or "") and "调色台" not in (t or ""))
    # 相机页是盖在外壳之上的全屏路由：首页的底部 Tab 条不该再露出来（上一轮截图里它压在相机页上）
    results.append(f"CAMERA CONNECT PANE: open={camera_opened} no-device={'未检测到相机' in (t or '')} "
                   f"demo-entry={'演示模式' in (t or '')} rescan={'重新检测' in (t or '')} "
                   f"pc-remote-hint={'PC Remote' in (t or '')} home-tabbar-gone={'调色台' not in (t or '')}")
    # 诊断卡默认折叠：展开后应显示「暂无记录」（还没连过）
    tap("text", "连接诊断", "K2_diag_expand", wait=1.2, allow_missing=True)
    root, t = dump("K2_camera_diag")
    shot("41c_camera_diag")
    results.append(f"CAMERA DIAG EXPANDED: {'暂无记录' in (t or '')}")

    if not tap("text", "演示模式（不接相机，预览界面）", "K2_demo_mode", wait=4.0,
               allow_missing=True, attempts=2):
        results.append("CAMERA DEMO: entry not found -> skip session walkthrough")
    else:
        # 取景循环要跑过第一个 fps 统计窗口（1s）读数才稳定；缩略图逐张让出 USB 节拍后到位
        time.sleep(3.0)
        root, t = dump("K2_camera_live")
        shot("42_camera_liveview")
        has_frame = bool(find_nodes(root, "content-desc", "取景画面"))
        # 电量胶囊 v0.9.7 起不再上手机（在机身上看）：反向断言它没出现，免得永远记一笔 False。
        # 悬浮遥控快门只在机身声明遥控能力时出现（演示相机声明了）：这里一并记录它在不在。
        shutter_btn = bool(find_nodes(root, "content-desc", "遥控快门"))
        results.append(f"CAMERA LIVEVIEW: frame-desc={has_frame} live-badge={'LIVE' in (t or '')} "
                       f"exposure={'1/125s' in (t or '')} shutter-btn={shutter_btn} "
                       f"battery-hud-gone={'电量' not in (t or '')} "
                       f"demo-label={'演示相机' in (t or '')} disconnect-btn={'断开' in (t or '')} "
                       f"home-tabbar-gone={'调色台' not in (t or '')}")

        # 遥控快门（取景区右下角的悬浮钮）：演示模式 350ms 回执 → 状态循环取「刚拍的那张」
        # → 自动出片（演示不写相册）。状态条在控制区最上面，不用滚就读得到。
        tap("content-desc", "遥控快门", "K2_shutter", wait=0.5, allow_missing=True)
        time.sleep(3.0)
        root, t = dump("K2_camera_after_shot")
        shot("43_camera_after_shutter")
        results.append(f"CAMERA SHOT: last-shot-card={'刚拍的' in (t or '')} "
                       f"exported={'已导出到相册' in (t or '')}")

        # 缩略图栏 v0.9.7 起排在控制区靠下（状态条 / 出片预设 / 自动出片开关之后），首屏只露一条边：
        # 把控制区往上滚再选片；一屏没露出来就再滚（最多 3 次）。手势起点落在控制区内，
        # 落到取景框上会被当成「点按暂停」。
        thumbs = []
        for scroll_try in range(3):
            swipe(int(W * 0.5), int(H * 0.72), int(W * 0.5), int(H * 0.40), ms=500, wait=1.4)
            root, _ = dump(f"K2_thumb_scan{scroll_try}")
            thumbs = find_contains(root, "content-desc", "照片 DSC0")
            if thumbs:
                break
        # 新片要排在缩略图栏**最左**（可视第一位）：LazyRow 按 key 锚定旧的首页项，
        # 不主动滚回去的话新片会落在视口左侧外面
        fresh = find_nodes(root, "content-desc", "照片 DSC04836.ARW")
        old = find_nodes(root, "content-desc", "照片 DSC04834.ARW")
        fresh_c = bounds_center(fresh[0]) if fresh else None
        old_c = bounds_center(old[0]) if old else None
        newest_leftmost = bool(fresh_c and old_c and fresh_c[0] < old_c[0])
        results.append(f"CAMERA NEW THUMB: new-thumb={bool(fresh)} "
                       f"newest-leftmost={newest_leftmost} scrolls={scroll_try + 1}")

        # 选片：点第二张缩略图（第一张是刚拍的新片）→ 底部操作条变成「批量出片 1 张」
        target = next((n for n in thumbs if n.get("content-desc") == "照片 DSC04834.ARW"),
                      thumbs[1] if len(thumbs) > 1 else None)
        c = bounds_center(target) if target is not None else None
        if c:
            run(["shell", "input", "tap", str(c[0]), str(c[1])])
            results.append(f"CAMERA SELECT: tapped {target.get('content-desc')} at {c} "
                           f"(visible thumbs={len(thumbs)})")
            time.sleep(1.2)
        else:
            # 零尺寸 bounds（被裁到只剩一条边）以前会在这里抛 TypeError ⇒ 整段 K2 被 except 吞掉、
            # 末尾的 back() 不执行，相机页一直开着连带设置页走查全灭。
            results.append(f"CAMERA SELECT: no tappable thumbnail (thumbs={len(thumbs)})")
        root, t = dump("K2_camera_selected")
        shot("44_camera_selected")
        results.append(f"CAMERA SELECT STATE: batch-1={'批量出片 1 张' in (t or '')} "
                       f"import-single={'导入精修' in (t or '')}")

        # 批量出片（演示模式走同一条出片链路，只是不写相册）：进度 → 完成提示
        if tap("text", "批量出片 1 张", "K2_batch", wait=0.6, allow_missing=True):
            shot("45_camera_batch_done", delay=0.2)
            # 提示条是淡入的浮层（停留 2.8s）：语义树可能晚半拍才带上它，多 dump 几次
            t = ""
            for notice_try in range(4):
                root, t = dump(f"K2_camera_batch{notice_try}")
                if "批量完成" in (t or ""):
                    break
                time.sleep(0.4)
            results.append(f"CAMERA BATCH: notice={'批量完成' in (t or '')}")

        # 下半页：预设 / 自动出片开关 / 会话诊断。v0.9.7 起控制区自己滚、取景框恒在上半屏；
        # 选片时已经滚到底，「出片预设」若被顶出视口就往回滚一点再读一次（两处读到的合并判断）。
        swipe(int(W * 0.5), int(H * 0.72), int(W * 0.5), int(H * 0.40), ms=500, wait=1.4)
        root, t = dump("K2_camera_lower")
        shot("46_camera_lower")
        t_lower = t or ""
        if "出片预设" not in t_lower:
            swipe(int(W * 0.5), int(H * 0.55), int(W * 0.5), int(H * 0.80), ms=400, wait=1.2)
            root, t2 = dump("K2_camera_lower_top")
            shot("46b_camera_lower_top")
            t_lower += t2 or ""
        results.append(f"CAMERA LOWER: presets={'出片预设' in t_lower} auto-export={'拍完自动出片' in t_lower} "
                       f"diag={'会话诊断' in t_lower} action-bar={'批量出片' in t_lower}")

        # 断开：会话释放，回到连接页（诊断里留下本次会话的记录）
        tap("text", "断开", "K2_disconnect", wait=2.5, allow_missing=True, attempts=3)
        root, t = dump("K2_camera_disconnected")
        shot("47_camera_disconnected")
        results.append(f"CAMERA DISCONNECT: back-to-connect-pane={'未检测到相机' in (t or '')} "
                       f"diag-rows={'行' in (t or '')} live-gone={'取景画面' not in (t or '')}")
    if camera_opened:
        back()
    else:
        results.append("CAMERA K2: camera screen never opened -> no back() (avoid leaving the app)")
except Exception as e:
    results.append(f"K2 PROBE CRASHED: {e!r}")

# ———— K. 设置页走查 ————
tap("text", "设置", "62_open_settings", wait=2.0)
shot("63_settings")
# 滚动到设置页下半部（相机直连组 / 模型统计行在 LazyColumn 更下方）
swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.22), ms=500, wait=1.0)
swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.22), ms=500, wait=1.0)
shot("63b_settings_scrolled")
root, st = dump("settings_scrolled")
results.append(f"CAMERA GROUP VISIBLE: {'相机直连' in st}")
# 「推理次数 / SHA-256」在「模型中心」Sheet 里（下面打开后断言），不在设置页首屏。
# 旧脚本在这里也查一次 —— 必然 False，纯噪声。
# 设置页相机组文案（v0.9.7 相机改全屏页后与旧「打开面板」口径对齐）
results.append(f"CAMERA AUTO-OPEN COPY: {'自动打开相机页' in st}")
tap("text", "查看", "64_model_center", wait=2.0, allow_missing=True, attempts=4)
shot("65_model_center")
# 滚动 Sheet 到统计/SHA 行
swipe(int(W * 0.5), int(H * 0.70), int(W * 0.5), int(H * 0.30), ms=500, wait=1.0)
shot("65b_model_center_stats")
root, mt = dump("65c_model_stats")
results.append(f"MODEL STATS ROW: {'推理次数' in mt} SHA ROW: {'SHA-256' in mt}")
# 模型中心是一个 ModalBottomSheet：一下返回即关。**不能连按两下** —— 第二下落在工作台
# 根上，App 直接退到桌面，后面「恢复默认 → 回调色台 → tiny.jpg」整段全部 NOT FOUND
# （两连 back 是 v0.7.2 时写的；截图 66 里一直是系统桌面，这段动线等于从没被走查过）。
back()
shot("66_settings_back")
if PKG not in foreground():
    # 自愈：Sheet 的返回行为再变（又退出了 App）也别让尾段空转 —— 拉回来重开设置页并滚到底
    results.append("SETTINGS: app left foreground after model center -> relaunch + reopen")
    wake_and_start_app()
    tap("text", "设置", "66b_reopen_settings", wait=2.0)
    for _ in range(2):
        swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.22), ms=500, wait=1.0)
# 恢复默认（确认弹窗出现 → 取消）：「恢复」在设置页最底下的「高级」组，不在视口就再滚一屏
if not tap("text", "恢复", "67_reset_tap", wait=1.5, allow_missing=True):
    swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.22), ms=500, wait=1.0)
    tap("text", "恢复", "67b_reset_tap", wait=1.5, allow_missing=True)
shot("68_reset_confirm")
root, rt = dump("reset_confirm")
results.append(f"SETTINGS RESET DIALOG: {'恢复全部默认设置' in (rt or '')}")
tap("text", "取消", "69_reset_cancel", wait=1.0, allow_missing=True)
root, rt2 = dump("reset_cancelled")
results.append(f"SETTINGS RESET CANCELLED: {'恢复全部默认设置' not in (rt2 or '')} "
               f"on-settings={'相机直连' in (rt2 or '')}")

# ———— L. 边界：tiny.jpg ————
tap("text", "调色台", "70_back_darkroom", wait=1.5, contains=True, allow_missing=True)
# tiny 走同一条 SAF 路：Pictures 里点 tiny.jpg（文件名可点，无歧义）
if not tap("text", "文件 ARW", "71_saf_open", wait=3.0, contains=True, allow_missing=True):
    tap("text", "相册", "71_open_gallery2", wait=3.0, contains=True, allow_missing=True)
root, _ = dump("72_saf_tiny")
t_node = find_contains(root, "text", "tiny.jpg")
if not t_node:
    tap("content-desc", "Show roots", "72_roots", wait=1.5, allow_missing=True)
    tap("text", "Pictures", "72_pictures", wait=2.0, allow_missing=True)
    root, _ = dump("72_pics_dir")
    t_node = find_contains(root, "text", "tiny.jpg")
if t_node:
    c = bounds_center(t_node[0])
    if c:
        run(["shell", "input", "tap", str(c[0]), str(c[1])])
        results.append(f"tiny SAF tap at {c}")
    else:
        results.append("tiny: zero-size bounds (race snapshot) -> skipped")
else:
    results.append("TINY: saf navigation failed")
time.sleep(6.0)
root, ttxt = dump("tiny_editor")
shot("73_tiny_editor")
results.append(f"TINY EDITOR OPEN: {editor_open(ttxt)}")
# —— 平色疑点复现探针（§19.5）：首帧渲染期间就横拖参数 ——
# tier=low 模拟器首帧可达十几秒；此窗口内拖曝光曾在旧轮次复现「渲染完成后短暂平色」。
# 若 shot 75（渲染沉降后）出现均匀平色 + 直方图三尖峰，疑点坐实（app-debuglog 同步取证）；
# 否则继续记账为未复现。
swipe(int(W * 0.30), int(H * 0.40), int(W * 0.70), int(H * 0.40), ms=500, wait=0.5)
shot("74_drag_during_first_render", delay=0.3)
time.sleep(12)
shot("75_after_render_settle")
tap("content-desc", "返回", "74_back2", wait=2.0, contains=True, allow_missing=True)

print("\n=== WALKTHROUGH RESULT ===")
for r in results:
    print(r)
print("=== END ===")
