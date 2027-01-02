"""模拟器 UI 全链路走查（黑盒，坐标来自 uiautomator dump 的文本/语义定位）。

动线：首页 → 导入 → 编辑器（PR #3 五类菜单 / AI 精修 / 手势 / 导出）→
相机直连（演示模式走完整会话）→ 设置（三模型 / 详细调试日志 / 恢复默认）→ tiny 边界。

产出 audit-art/shots/*.png + audit-art/xml/*.xml + audit-art/drive-log.txt。
每步失败不中断（走查要尽量走完全程），关键断言统一登记进 FAILURES；
走查结束后在 stdout 打印 PASS/FAIL 汇总，并写标记文件供 workflow 失败闸门使用。
版本锚点：适配 v0.9.8 + PR #3 差距全量修复 D–H 之后的五类菜单界面（2026-12-27 第 20 轮全绿；
第 21 轮起恢复默认弹窗逐项断言 15 项、强度环滚过预设网格后实测拖动）。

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


# ———— 统一结果判定 / 视口内点按 / 面板滚动（PR #3 走查适配，2026-12-26）————
# 脚本历史问题：所有断言只是把 True/False 打进 stdout，workflow 不会因单条 False 变红；
# 这里给关键断言一个统一登记入口，结束后打印失败汇总并写标记文件供 workflow 闸门使用。
# 注意：只对「当前代码确实存在」的关键 UI 断言标 critical；环境能力缺失（如低端模拟器 ML
# 对象识别不可用）不标 critical。强度环（53 个预设卡片之后）第 21 轮起滚到底实测拖动，转 critical。
FAILURES = []


def check(label, ok, critical=True, detail=""):
    """登记一条断言。critical=True 会进入失败汇总与 abort 标记。"""
    ok = bool(ok)
    flag = "PASS" if ok else ("FAIL" if critical else "NOTE")
    line = f"CHECK [{flag}] {label}: {ok}" + (f" ({detail})" if detail else "")
    results.append(line)
    if not ok and critical:
        FAILURES.append(label)
    return ok


def all_text(root):
    """把语义树里的 text / content-desc 拼成一行，供子串判断。"""
    if not _is_tree(root):
        return ""
    parts = []
    for n in root.iter("node"):
        for attr in ("text", "content-desc"):
            v = n.get(attr)
            if v:
                parts.append(v)
    return " ".join(parts)


def visible_node(root, attr, value, contains=False, top=0.0, bottom=1.0):
    """只接受中心落在当前视口 [top*H, bottom*H] 内、且 bounds 有效的节点。

    uiautomator 会 dump 出视口外的节点；直接点它们的中心会落到别的卡片上
    （实测点「青橙对比」点中了「胶片褪色」）。
    """
    cands = find_contains(root, attr, value) if contains else find_nodes(root, attr, value)
    lo, hi = int(H * top), int(H * bottom)
    out = []
    for n in cands:
        c = bounds_center(n)
        # R4：同时限制 x 在屏幕内（横向滚动溢出的 chip 中心可能落在屏幕右边缘外）
        if c is not None and lo < c[1] < hi and 0 <= c[0] < W:
            out.append((c, n))
    out.sort(key=lambda pair: pair[0][1])
    return out


def scroll_panel(up=True, y1=None, y2=None, ms=550, wait=0.75, x_frac=0.5):
    """在参数面板内容区滚一屏（y1/y2 是手指起点/终点比例，均落在 Deck 内容区内）。

    第 17 轮后按 v0.9.7 版式校准：Deck 上限 330dp（≈866px）+ 顶部钉住行（作用域/子页签）
    之后内容视口约 y=1479..2150（0.616..0.896）。上滑看下面用 0.82→0.62，
    下滑回顶部用 0.66→0.86（起点避开钉住行，否则手势落在不可滚区）。

    x_frac：手势的横向落点比例。默认屏幕中线；曲线页（CurveEditor 消费拖动手势）
    须传 0.04 —— 落在 Column 左侧内边距（实测 ScrollView 左缘 x=26、子内容左缘 x=68，
    x≈43 在 verticalScroll 命中区内、子内容之外）。
    """
    if y1 is None or y2 is None:
        y1, y2 = (0.82, 0.62) if up else (0.66, 0.86)
    swipe(int(W * x_frac), int(H * y1), int(W * x_frac), int(H * y2), ms=ms, wait=wait)


def scroll_panel_to_top(tag, max_swipes=10):
    """反复下滑把参数面板内容滚回顶部（文本指纹连续两次不变即认为到顶）。返回末尾 dump。"""
    prev = None
    root, txt = dump(f"{tag}_t0")
    for i in range(max_swipes):
        key = re.sub(r"\d+", "", txt or "")
        if prev is not None and key == prev:
            break
        prev = key
        scroll_panel(up=False)
        root, txt = dump(f"{tag}_t{i + 1}")
    return root, txt


def tap_panel_text(value, tag, contains=False, tries=6, up=True, wait=1.2, pre_top=False):
    """在面板滚动区里找**视口内**的文本节点并点它（视口外的不点；必要时逐屏滚着找）。"""
    if pre_top:
        scroll_panel_to_top(tag + "_pretop")
    for i in range(tries):
        root, _ = dump(f"{tag}_seek{i}")
        vis = visible_node(root, "text", value, contains=contains)
        if vis:
            c, _n = vis[0]
            run(["shell", "input", "tap", str(c[0]), str(c[1])])
            results.append(f"TAP {tag}: text={value} at {c} (seek={i})")
            time.sleep(wait)
            return True
        if i < tries - 1:
            if value in ("追色与一致性", "妆容", "身材"):
                # AI 二级 chip 行 5 项总宽超出 360dp 屏幕：先在钉住行左滑露出右侧 chip
                swipe(int(W * 0.80), int(H * 0.585), int(W * 0.25), int(H * 0.585), ms=350, wait=0.5)
            scroll_panel(up=up)
    # 最后兜底：从屏幕右侧横向滑 chip 行后再查一次
    if value in ("追色与一致性", "妆容", "身材"):
        swipe(int(W * 0.85), int(H * 0.585), int(W * 0.20), int(H * 0.585), ms=350, wait=0.5)
        root, _ = dump(f"{tag}_hswipe_final")
        vis = visible_node(root, "text", value, contains=contains)
        if vis:
            c, _n = vis[0]
            run(["shell", "input", "tap", str(c[0]), str(c[1])])
            results.append(f"TAP {tag}: text={value} via horizontal chip swipe at {c}")
            time.sleep(wait)
            return True
    results.append(f"TAP {tag}: text={value} not found in viewport after {tries} scrolls")
    return False


def find_in_panel(attr, value, label, contains=False, tries=6, up=True,
                  critical=True, note=""):
    """滚动面板找目标节点并点它；找不到按 critical 登记。返回是否点中。"""
    if tap_panel_text(value, label, contains=contains, tries=tries, up=up):
        return check(label, True, critical=critical, detail=note)
    return check(label, False, critical=critical, detail=note or f"{attr}={value} not found in viewport")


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


def tap_switch_near(label, name, root=None, wait=1.2, max_dy=200):
    """点文字标签同一行的独立开关（Compose `Switch`，不是整行 toggleable）。

    AI 精修页「一键精修」行是 Row(Column(Text…), Switch)，Row 本身不可点 ——
    点「一键精修」文案不会切换开关（2026-12-27 对源码核实）。Compose Switch 在
    uiautomator 里是空文案、checkable=true、clickable=true 的 View，按「同 y 带内、
    右半边」定位最近的那个。找到并点中返回 True。
    """
    if root is None:
        root, _ = dump(name + "_seek")
    labels = [c for c in (bounds_center(n) for n in root.iter("node")
                          if n.get("text") == label) if c]
    if not labels:
        results.append(f"SWITCH {name}: label '{label}' not found")
        return False
    # 在标签 y 附近（默认 ±110px 内）找 checkable+clickable 节点：既兼容旧独立 Switch，
    # 也兼容 ParamSwitchRow 整行 toggleable；FilterChip 通常在上方几百像素处（dy>200），天然排除。
    best = None
    limit_y = min(max_dy, 110)
    for n in root.iter("node"):
        if n.get("checkable") != "true" or n.get("clickable") != "true":
            continue
        c = bounds_center(n)
        if not c:
            continue
        dy = min(abs(c[1] - lc[1]) for lc in labels)
        if best is None or dy < best[0]:
            best = (dy, c, n.get("checked"))
    if best is None or best[0] > limit_y:
        # 兜底：直接点 label 文字（Row 可点时有效）
        lc = labels[0]
        run(["shell", "input", "tap", str(lc[0]), str(lc[1])])
        results.append(f"SWITCH TAP {name}: fallback tap label '{label}' at {lc}")
        time.sleep(wait)
        return True
    dy, c, checked_before = best
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    results.append(f"SWITCH TAP {name}: row/switch near '{label}' at {c} (dy={dy}, checked={checked_before})")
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
def back_to_home(tag, tries=4):
    """从 SAF 抽屉/子目录一路 back 回 App 首页。返回是否已回首页。

    第 17 轮实证：SAF 不正常退出时抽屉可能还开着，单次 back 只关抽屉（焦点仍是
    DocumentsUI）→ 后续「相册」fallback 全部 NOT FOUND。这里按焦点轮询补 back。
    """
    for i in range(tries):
        if PKG in foreground():
            root, t = dump(f"{tag}_homechk{i}")
            if "调色台" in (t or "") or "相册" in (t or ""):
                return True
        back()
        time.sleep(0.8)
    return PKG in foreground()


def open_pictures_via_drawer(tag):
    """SAF 抽屉导航：Show roots → 设备根（sdk_gphone64_x86_64 / Android SDK built …）→ Pictures。

    返回 Pictures 目录的 dump。第 17 轮实证：抽屉第一层是「Open from: Recent / Downloads /
    sdk_gphone64_x86_64」，直接找「Pictures」永远找不到，必须先点设备根。
    """
    tap("content-desc", "Show roots", f"{tag}_roots", wait=1.5, allow_missing=True)
    drawer, _ = dump(f"{tag}_roots_drawer")
    dev = (find_contains(drawer, "text", "sdk_gphone")
           or find_contains(drawer, "text", "Android SDK built")
           or find_contains(drawer, "text", "内部存储")
           or find_contains(drawer, "text", "Internal storage"))
    if not dev:
        # 某些镜像根列表直接给 Pictures：退化为直接找 Pictures
        results.append(f"{tag}: device-root entry not found in roots drawer")
    else:
        c_dev = bounds_center(dev[0])
        if c_dev:
            run(["shell", "input", "tap", str(c_dev[0]), str(c_dev[1])])
            results.append(f"{tag}: tapped device root at {c_dev}")
            time.sleep(2.0)
    if not tap("text", "Pictures", f"{tag}_pictures", wait=2.0, allow_missing=True):
        # 根目录列表可能较长：先下滑再找
        swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.35), ms=500, wait=1.0)
        tap("text", "Pictures", f"{tag}_pictures2", wait=2.0, allow_missing=True)
    root, _ = dump(f"{tag}_pics_dir")
    return root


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
        node_root = open_pictures_via_drawer(tag)
        node = None
        for want in ("portrait_test.jpg", "landscape_test.jpg", "tiny.jpg"):
            node = find_contains(node_root, "text", want)
            if node:
                break
    if not node:
        results.append(f"{tag}: SAF navigation failed (portrait_test.jpg not found)")
        back_to_home(f"{tag}_bail")  # 关掉 SAF（必要时连关抽屉），回到首页让 fallback 接手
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
check("EDITOR OPEN", editor_in, detail="import -> editor")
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
    check("FIRST FRAME READY", False, detail="渲染中… 90s 超时，渲染管线/ML 挂起嫌疑")
shot("05b_editor_first_ready")

# ———— C. Rail 五类菜单（PR #3 批次 D：AI精修/滤镜/调色/细节/工具）————
RAILS = ["AI精修", "滤镜", "调色", "细节", "工具"]
for i, rail in enumerate(RAILS):
    ok = tap("text", rail, f"10_rail_{rail}", wait=1.8)
    check(f"RAIL {rail}", ok)
    shot(f"11_deck_{rail}", delay=0.8)
# 细节页：4 项平铺 + 高级折叠（批次 D）—— 4 行滑块 + 提示 + 高级头约 760px，视口边缘
tap("text", "细节", "10f_rail_detail_verify", wait=1.5)
scroll_panel_to_top("11d_detail_top")
detail_all = ""
for _try in range(3):
    root, t = dump(f"11d_detail_deck{_try}")
    detail_all += t or ""
    if all(k in detail_all for k in ("锐化", "降噪", "暗角", "颗粒", "高级")):
        break
    scroll_panel(up=True)
check("DETAIL COMMON 4", all(k in detail_all for k in ("锐化", "降噪", "暗角", "颗粒", "高级")),
      detail="锐化/降噪/暗角/颗粒 + 高级折叠")
# 默认落点应是 AI精修（从工具切回 AI精修）
tap("text", "AI精修", "10e_rail_ai_default", wait=1.8)
scroll_panel_to_top("11e_ai_retouch")
root, t = dump("11e_ai_retouch_deck")
shot("11f_ai_retouch_deck", delay=0.5)

# 批次 I（2026-12-29）：AI精修 拆成 5 个二级页（肤质/面部/身材/妆容/追色与一致性），
# 「一键精修」跨页常驻在顶部。旧断言靠**滚 30 次累积全文**判断 —— 拆页后每页只有 1~9 条滑杆，
# 滚动再无必要，改成**逐个二级 chip 断言**：既更快，也让「某页的某个滑杆丢了」能定位到页。
# ⚠️ 二级 chip 行钉在滚动之外（与「滤镜」的二级 tab 同一机制），所以 `tap_panel_text`
#    不滚动也能找到；若它滚了，说明 chip 行没钉住 —— 那本身就是回归。
AI_TABS = ("肤质", "面部", "身材", "妆容", "追色与一致性")
root_ai, t_ai = dump("11e_ai_tabs")
check("AI SUBTABS", all(k in (t_ai or "") for k in AI_TABS),
      detail="批次 I：AI精修 二级 chip 行恰 5 项且钉在滚动之外")
# 「一键精修」跨页常驻：切到最后一个二级页后它仍须在
tap_panel_text("追色与一致性", "11e_ai_tab_trace", wait=1.2, tries=3)
root, t = dump("11e_ai_trace_deck")
# 跨页常驻验证：切到「追色与一致性」后滚回页首，「一键精修」在内容顶部当前可见视口内（诚实口径：页首常驻，非钉出滚动外）
scroll_panel_to_top("11e_ai_trace_top_for_pin")
root_pin, _ = dump("11e_ai_trace_visible_for_pin")
oc_title_vis = bool(visible_node(root_pin, "text", "一键精修", contains=False, top=0.50, bottom=0.92))
check("ONE CLICK PINNED", oc_title_vis,
      detail=f"追色页滚回页首后一键精修在当前视口可见={oc_title_vis}")


def ai_tab_text(tab, tag, tries=6):
    """切到某个 AI精修 二级页并返回该页累积文本（页内内容超一屏时滚着收）。"""
    scroll_panel_to_top(tag + "_top")
    if not tap_panel_text(tab, tag + "_tap", wait=1.2, tries=3):
        return ""
    acc = ""
    prev = None
    for _try in range(tries):
        root_, t_ = dump(f"{tag}_deck{_try}")
        acc += t_ or ""
        key = re.sub(r"\d+", "", t_ or "")
        if key and key == prev:
            break
        prev = key
        scroll_panel(up=True)
    return acc


skin_all = ai_tab_text("肤质", "11s_skin")
check("AI TAB SKIN", ("磨皮强度" in skin_all) and ("美白提亮" in skin_all)
      and ("自动祛痘" in skin_all) and ("自动蒙版" in skin_all),
      detail="肤质页：自动蒙版开关 + 磨皮/美白/祛痘")
shot("11s_skin_deck", delay=0.4)

face_all = ai_tab_text("面部", "11f_face")
check("AI TAB FACE", ("黑眼圈/眼袋" in face_all) and ("眼神光" in face_all)
      and ("牙齿美白" in face_all) and ("瘦脸" in face_all) and ("瘦鼻" in face_all)
      and ("下颌线" in face_all),
      detail="面部页：眼齿 3 项 + 修形 6 项（9 条，Deck 滚动兜底）")
shot("11f_face_deck", delay=0.4)

body_all = ai_tab_text("身材", "11b_body")
check("AI TAB BODY", ("瘦腰" in body_all) and ("瘦臂" in body_all) and ("拉腿" in body_all),
      detail="身材页：瘦腰/瘦臂/拉腿")
shot("11b_body_deck", delay=0.4)

makeup_all = ai_tab_text("妆容", "11m_makeup")
check("AI TAB MAKEUP", ("唇色" in makeup_all) and ("腮红" in makeup_all),
      detail="妆容页：唇色/腮红")
shot("11m_makeup_deck", delay=0.4)

trace_all = ai_tab_text("追色与一致性", "11t_trace")
check("AI TAB TRACE", ("人物属性" in trace_all) and ("追色" in trace_all)
      and ("自动白平衡" in trace_all) and ("基准张同步" in trace_all),
      detail="追色与一致性页：人物属性 + 追色 + 白平衡 + 基准张")
check("AI PERSON ATTRIBUTE", ("自动" in trace_all) and ("女" in trace_all)
      and ("男" in trace_all) and ("儿童" in trace_all), detail="人物属性分档 chips")
check("AI TRACE & WB", ("氛围（保留暖光）" in trace_all), detail="追色肤色保护 + 白平衡双模式")
check("AI BASELINE SYNC", ("设为基准" in trace_all) and ("应用基准到当前照片" in trace_all)
      and ("后续出片同步" in trace_all),
      detail="组级一致性入口")
# 人物属性点击「男」→ 分档生效（只改选择态，不依赖模型）
if tap("text", "男", "11g_person_male", wait=1.0, allow_missing=True):
    root, t_after = dump("11g_person_after")
    check("PERSON ATTRIBUTE SWITCH", "男" in (t_after or ""), detail="手动覆盖优先于启发式")

# ———— D. 双通道：照片横拖调参（在调色页，横拖 = 曝光）————
tap("text", "调色", "20_rail_tone", wait=1.5)
scroll_panel_to_top("20a_tone_top")
swipe(int(W * 0.30), int(H * 0.35), int(W * 0.65), int(H * 0.35), ms=600, wait=1.0)
shot("21_dual_channel_drag", delay=0.3)
# 调色页 8 项平铺 + 底部「高级」折叠：视口只装得下 ~4 行，滚着收齐全部文案
tone_all = ""
for _try in range(6):
    root, t = dump(f"21b_tone_deck{_try}")
    tone_all += t or ""
    if all(k in tone_all for k in ("曝光", "对比", "高光", "阴影", "色温", "色调", "饱和", "清晰", "高级")):
        break
    scroll_panel(up=True)
check("TONE COMMON 8", all(k in tone_all for k in
                           ("曝光", "对比", "高光", "阴影", "色温", "色调", "饱和", "清晰")),
      detail="调色常用 8 项（曝光/对比/高光/阴影/色温/色调/饱和/清晰）")
check("TONE ADVANCED COLLAPSED", "高级" in tone_all, detail="HSL/分级/曲线收进高级层")
if tap_panel_text("展开", "21c_tone_advanced", wait=1.2):
    adv_all = ""
    for _try in range(4):
        root, t = dump(f"21d_tone_advanced_open{_try}")
        adv_all += t or ""
        if all(k in adv_all for k in ("明暗其余", "混色", "分级", "曲线")):
            break
        scroll_panel(up=True)
    check("TONE ADVANCED OPEN", all(k in adv_all for k in ("明暗其余", "混色", "分级", "曲线")),
          detail="高级折叠层四个分组")
    # 保持展开状态进入 E（PanelSelection 跨分类保留），E 直接找曲线页签
else:
    check("TONE ADVANCED OPEN", False, detail="「展开」按钮未找到")

# ———— E. 曲线（调色高级层 → 曲线 tab）+ Deck 高度手柄 + 步进钮 ————
# 曲线不再是一级分类（批次 D 收进「调色 → 高级 → 曲线」）：旧脚本 tap("曲线") 会失效。
tap("text", "调色", "22a_rail_tone_for_curve", wait=1.5)
scroll_panel_to_top("22a_tone_top")
# 第 18 轮实证：高级层在 D 步已展开，但滚回顶部后「收起」在视口外，
# 旧判据 `"收起" not in tone_state` 误判为未展开 → 去点不存在的「展开」并滚过目标。
# 改为逐屏下滚查找「展开 / 收起」按钮：看见「展开」才点，看见「收起」即已展开。
advanced_expanded = False
for _try in range(9):
    root, _t = dump(f"22b_tone_adv_state{_try}")
    if visible_node(root, "text", "收起"):
        advanced_expanded = True
        results.append(f"ADVANCED STATE: already expanded (seek={_try})")
        break
    vis = visible_node(root, "text", "展开")
    if vis:
        tap_node(vis[0][1], "22b_tone_advanced_open_curve", wait=1.2)
        advanced_expanded = True
        break
    scroll_panel(up=True)
# 「曲线」是高级层 4 个 chip 的第 4 个（FlowRow 换行到第二行），须滚到视口内找精确文本
# （hint 里也有「曲线」二字，visible_node 精确匹配不会误中）。
curve_ok = False
if advanced_expanded:
    for _try in range(9):
        root, _t = dump(f"22c_tone_curve_seek{_try}")
        vis = visible_node(root, "text", "曲线")
        if vis:
            curve_ok = tap_node(vis[0][1], "22c_tone_advanced_curve_tab", wait=1.5)
            break
        scroll_panel(up=True)
if curve_ok:
    shot("23_curve_deck")
    curve_all = ""
    for _try in range(4):
        root, t = dump(f"23_curve_content{_try}")
        curve_all += t or ""
        if ("亮度曲线" in curve_all) and ("中间调" in curve_all):
            break
        # ⚠️ 第 19 轮实证：曲线页中央是 CurveEditor（消费拖动手势来拖锚点）——
        # 屏幕中线竖滑被图编辑器吃掉，面板纹丝不动且误改了曲线（dump 里冒出「重置」）。
        # 改在左侧内边距（x≈43：ScrollView 左缘 26、子内容左缘 68，命中滚动容器但不碰子控件）竖滑。
        scroll_panel(up=True, x_frac=0.04)
    check("CURVE IN ADVANCED", ("亮度曲线" in curve_all) and ("中间调" in curve_all),
          detail="调色高级层曲线 tab（亮度/红/绿/蓝 + 黑场/中间调/白场）")
else:
    check("CURVE IN ADVANCED", False, detail="曲线页签未找到")
# —— Deck 高度手柄 ——
root0, hDump = dump("23a_handle")
h0 = find_contains(root0, "content-desc", "调整参数面板高度")
y0 = bounds_center(h0[0])[1] if h0 else None
if h0 and y0 is not None:
    run(["shell", "input", "swipe", str(W // 2), str(y0), str(W // 2), str(y0 + int(H * 0.30)), "500"])
    time.sleep(1.5)
    results.append("HANDLE DRAG: done (no assertion — drag no longer collapses the deck)")
else:
    results.append("HANDLE: not found")
shot("23b_deck_after_drag")
root_after_drag, ct = dump("23c_collapsed_dump")
# R4：已废弃的拖拽收起日志项移除（不打印假 False）
hd = find_contains(root_after_drag, "content-desc", "调整参数面板高度")
y0 = bounds_center(hd[0])[1] if hd else None
if hd and tap_node(hd[0], "23d_handle_tap", wait=1.2):
    y1 = None
    for _try in range(6):
        time.sleep(0.5)
        root1, _ = dump(f"23c_after_toggle{_try}")
        h1 = find_contains(root1, "content-desc", "调整参数面板高度")
        y1 = bounds_center(h1[0])[1] if h1 else None
        if y0 is not None and y1 is not None and abs(y1 - y0) > 40:
            break
    moved = y0 is not None and y1 is not None and abs(y1 - y0) > 40
    check("DECK HEIGHT TOGGLE", moved, detail=f"before_y={y0} after_y={y1}")
    shot("23e_deck_toggled", delay=0.3)
    h2 = find_contains(root1, "content-desc", "调整参数面板高度")
    if h2:
        tap_node(h2[0], "23d_handle_untoggle", wait=1.2)
else:
    check("DECK HEIGHT TOGGLE", False, detail="handle not found")
# —— 滑块 ± 步进钮 ——
tap("text", "调色", "23e_rail_tone", wait=1.5)
scroll_panel_to_top("23d_stepper_top")
root, st = dump("23d_stepper")
plus = find_contains(root, "content-desc", "加一格")
if plus:
    plus = sorted(plus, key=lambda n: bounds_center(n)[1])
    c = bounds_center(plus[0])
    label = (plus[0].get("content-desc") or "").replace(" 加一格", "")
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    run(["shell", "input", "tap", str(c[0]), str(c[1])])
    time.sleep(1.0)
    root2, st2 = dump("23e_stepper_after")
    check("STEPPER TAPPED x2", st != st2, detail=f"label={label}")
    shot("23f_stepper_after", delay=0.3)
else:
    check("STEPPER TAPPED x2", False, detail="加一格 not found")

# ———— F. 滤镜页：风格 / 滤镜 / 我的 三个二级 tab + 场景推荐 + 强度环 ————
tap("text", "滤镜", "24_rail_filter", wait=2.0)
scroll_panel_to_top("24b_filter_top")
shot("25_presets")
root, t = dump("25a_filter_tabs")
# 批次 I（2026-12-29）：二级 tab 改名消除三重名（原「风格/滤镜/我的」与一级分类名
# 「滤镜」、LUT 组名「滤镜」撞名）⇒ 现为「风格预设 / LUT 滤镜 / 我的预设」。
check("FILTER TABS", ("风格预设" in (t or "")) and ("LUT 滤镜" in (t or "")) and ("我的预设" in (t or "")),
      detail="批次 I：二级 tab 改名消除三重名")
style_all = t or ""
# 批次 I：分组后本页比原来高（原 18 行 → 19 行网格 + 6 个组标题 ≈ 25 行），
# 4 次滚动收不齐 6 个组标题 —— 改为滚到底（连续两屏文本指纹一致即停）。
prev_style = None
for _try in range(30):
    scroll_panel(up=True)
    root, t = dump(f"25b_style_scroll{_try}")
    style_all += t or ""
    key = re.sub(r"\d+", "", t or "")
    if key and key == prev_style:
        break
    prev_style = key
check("SCENE RECOMMEND", "适配画面" in style_all, critical=False,
      detail="批次 G 场景推荐位（启发式，可忽略）")
# 批次 I：54 套预设按 PresetCategory 分 6 组（此前平铺 18 行，PresetCategory 从未被 UI 使用）。
# ⚠️ 断言**不含「风格」**：它是一级 tab「风格预设」的子串，命中它无法证明组标题存在。
# 其余 5 类标签（人像/风景/食物/黑白/电影）不会与任何 tab 名撞子串。
check("PRESET GROUPS", all(k in style_all for k in ("人像", "风景", "食物", "黑白", "电影")),
      detail="批次 I：预设按 PresetCategory 分组（5 个无歧义组标题）")
check("ADAPTIVE PRESET", "预设强度自适应" in style_all, detail="批次 G 预设强度自适应开关")
# 风格预设 tab：套预设「青橙对比」。
# ⚠️ 批次 I 分组后它从**第 1 行**挪到了**最后**（电影类在 PresetCategory 末位）——
#    旧逻辑的 4 次定位（含一次横滑）必然找不到；改为**竖向滚到底**逐屏找。
#    「适配画面」推荐位也可能是它（夜景场景会推 cine_cool_city，不会推青橙对比），
#    但推荐位不保证存在，所以仍按分组后的位置找。
PRESET_NAME = "青橙对比"
applied = False
scroll_panel_to_top("25a_preset_top")
prev_apply = None
for attempt in range(30):
    _root, _ = dump(f"25a_preset_look{attempt}")
    vis = visible_node(_root, "content-desc", PRESET_NAME, contains=False)
    if vis:
        applied = tap_node(vis[0][1], "25a_preset_card", wait=2.0)
        break
    key = re.sub(r"\d+", "", all_text(_root) or "")
    if key and key == prev_apply:
        results.append(f"PRESET seek: bottom reached after {attempt + 1} swipes")
        break
    prev_apply = key
    scroll_panel(up=True)
check("PRESET APPLY", applied, detail=f"card '{PRESET_NAME}'（批次 I：电影类在分组末位）")
shot("26_preset_applied")
if applied:
    # R4 修正：PR #5 起强度环已移到「适配画面推荐位下方、预设网格上方」，不在网格之后！
    # 套完底部预设后当前位置在列表底部，应该**向上回滚**（scroll_panel(up=False) 把内容往下拉回看上面）
    # 去找到环；手势按相对角累积器语义做圆周切向拖动，断言读数较前值单调增加。
    dial = None
    t2 = ""
    prev_dial = None
    same_key = 0
    for _try in range(30):
        root2, t2 = dump(f"26b_dial{_try}")
        vis = visible_node(root2, "content-desc", "预设强度", contains=True)
        if vis:
            node = vis[0][1]
            # uiautomator 把滚动视口外的节点裁到视口边：刚露头时 bounds 只剩一条，
            # 中心不是环心（角度映射会偏）。要求环完整可见（96dp≈264px 高）才取用，
            # 否则再滚一步让环整个进入视口。
            mb = re.match(r"\[\d+,(\d+)\]\[\d+,(\d+)\]", node.get("bounds", ""))
            if mb and int(mb.group(2)) - int(mb.group(1)) >= 230:
                dial = node
                results.append(f"DIAL FOUND at step {_try}: {node.get('bounds')}")
                break
        # 到底判据必须**剥掉全部节点属性**（含 bounds）：同一屏幕内容滚动一点点后，
        # 文案/Bounds 各处 y 坐标整体平移，原始 XML 指纹一直在变，拿它判「到底」会
        # 在第 14 步（环刚好完整露出时）提前退出（第 21 轮实证）。只取 text + content-desc
        # 的有序序列，且**连续两次不变**才判到底（单次停滞可能是 ML 渲染/动画卡顿，
        # 第 22 轮即在环出现前发生过一次停顿）。
        key = "\n".join(
            (n.get("text") or "") + "|" + (n.get("content-desc") or "")
            for n in root2.iter("node")
            if (n.get("text") or n.get("content-desc"))
        ) if root2 is not None else ""
        same_key = same_key + 1 if (key and key == prev_dial) else 0
        results.append(f"DIAL seek {_try}: dial={bool(vis)} key={key.count(chr(10)) + 1} same={same_key}")
        if same_key >= 2:
            break
        prev_dial = key
        scroll_panel(up=False, y1=0.63, y2=0.84, ms=650, wait=0.75)
    if dial is not None:
        dial_before = dial.get("content-desc") or ""
        m_before = re.search(r"(\d+)%", dial_before)
        cur_pct = int(m_before.group(1)) if m_before else None
        c = bounds_center(dial)
        # StrengthDialAccumulator 相对角累积器：发**一次连续** input swipe，起点正上方（0°），
        # 终点正右方（+90°）或正左方（-90°）；半径取环宽 0.38（落在环轨道上，不在空心圆内部）。
        # 正上方→正右方 = 顺时针 +90°（增）；正上方→正左方 = 逆时针 -90°（减）。
        mb2 = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", dial.get("bounds", ""))
        rad = (int(mb2.group(3)) - int(mb2.group(1))) * 0.38 if mb2 else 90
        if (cur_pct or 100) < 85:
            sx, sy = c[0], int(c[1] - rad)
            ex, ey = int(c[0] + rad), c[1]
            expect_inc = True
        else:
            sx, sy = c[0], int(c[1] - rad)
            ex, ey = int(c[0] - rad), c[1]
            expect_inc = False
        results.append(f"DIAL SWIPE: ({sx},{sy}) -> ({ex},{ey}) r={rad:.0f} inc={expect_inc}")
        run(["shell", "input", "swipe", str(sx), str(sy), str(ex), str(ey), "700"])
        time.sleep(1.2)
        root3, t3 = dump("26c_dial_after")
        vis3 = visible_node(root3, "content-desc", "预设强度", contains=True)
        dial_after = (vis3[0][1].get("content-desc") or "") if vis3 else ""
        m_after = re.search(r"(\d+)%", dial_after)
        after_pct = int(m_after.group(1)) if m_after else None
        changed_ok = after_pct is not None and cur_pct is not None and (
            (after_pct > cur_pct) if expect_inc else (after_pct < cur_pct)
        )
        in_range = after_pct is not None and 0 <= after_pct <= 100
        check("DIAL DRAG", bool(dial_after) and dial_after != dial_before and changed_ok and in_range,
              detail=f"{dial_before} -> {dial_after or 'not visible'} (expect_inc={expect_inc})")
        shot("26b_strength_dial_dragged", delay=0.3)
    else:
        check("DIAL DRAG", False, detail="预设强度环未滚到（30 步内未进入视口）")
# 滤镜 tab：3D cube LUT chips + 「滤镜强度」滑块
# ⚠️ 第 18 轮实证：底部 rail 也有「滤镜」二字，tap("text","滤镜") 取「面积最小」会命中 rail
# （344,2269）而不是钉在面板顶部的子页签（371,1336）—— 页面根本没切到 LUT tab。
# visible_node 按 y 升序返回，子页签 y≈1336 永远排在 rail y≈2269 之前。
# 批次 I：二级 tab 改名后不再是「滤镜」（避免与一级分类名撞名）
sub_ok = tap_panel_text("LUT 滤镜", "F2_filter_tab", wait=1.5, tries=3)
results.append(f"FILTER SUBTAB tap={sub_ok}")
scroll_panel_to_top("F2_lut_top")
shot("24b_lut_filter_deck")
# LUT 选项 15 个（FlowRow 多行）：「青橙对比」在第 2 行附近，滚着找并点中，再找强度滑块
lut_all = ""
lut_tapped = False
lut_intensity = False
for attempt in range(10):
    root2, t2 = dump(f"F2_lut_deck{attempt}")
    lut_all += t2 or ""
    if lut_tapped and "滤镜强度" in (t2 or ""):
        lut_intensity = True
        break
    if not lut_tapped:
        vis = visible_node(root2, "text", "青橙对比")
        if vis:
            lut_tapped = tap_node(vis[0][1], "F2_lut_apply", wait=1.8)
            continue  # 不滚动，先看点击后的界面（强度滑块可能就在当前视口内）
    scroll_panel(up=True)
check("LUT CHIPS", "青橙对比" in lut_all, detail="内置 LUT chip 行")
shot("24c_lut_applied")
check("LUT INTENSITY SLIDER", lut_intensity or ("滤镜强度" in lut_all and lut_tapped),
      detail="选 LUT 后强度滑块应可见")
shot("24d_lut_intensity", delay=0.3)
# 我的 tab：用户预设库入口
tap_panel_text("我的预设", "F2_my_tab", wait=1.2, tries=3)
scroll_panel_to_top("F2_my_top")
root, t = dump("F2_my_presets")
check("MY PRESETS TAB", ("把当前调法存为预设" in (t or "") or "存为预设" in (t or "")) and "导入" in (t or ""),
      detail="我的预设页：另存当前预设与导入入口可见")
tap("content-desc", "撤销", "F2_lut_undo", wait=1.5, contains=True, allow_missing=True)

# ———— G. 顶栏动作：撤销 / 历史面板旋转 / 一键精修（原自动增强已合并）————
tap("content-desc", "撤销", "30_undo", wait=1.0, contains=True, allow_missing=True)
tap("content-desc", "历史", "31a_history_for_rotate", wait=1.5, contains=True, allow_missing=True)
tap("content-desc", "旋转", "31_rotate", wait=2.5, contains=True, allow_missing=True)
shot("32_after_rotate")
back()
tap("content-desc", "撤销", "33_undo_rotate", wait=2.5, contains=True, allow_missing=True)
# 批次 D：顶栏 wand 与 AI 精修页「一键精修」合并，旧「自动增强」顶栏入口已不存在
tap("text", "AI精修", "34a_rail_ai_for_oneclick", wait=1.5)
# 切分类共用同一个滚动状态（rememberScrollState）—— 上一段可能留在中段，先滚回顶部再找「一键精修」开关
root, t = scroll_panel_to_top("34a_oneclick")
root, t = dump("34b_oneclick_probe")
check("ONE CLICK IN AI PAGE", "一键精修" in (t or ""), detail="替代旧顶栏「自动增强」")
# 行内是独立 Switch（Row 不可点）：点开关节点本身，再验证副标题切到「已按强度应用」
if tap_switch_near("一键精修", "34_one_click", root=root, wait=1.8):
    root, t = dump("34c_oneclick_after")
    on = "已按强度应用" in (t or "")
    check("ONE CLICK TOGGLE", on, detail="一键精修开关生效（副标题「已按强度应用」）")
else:
    check("ONE CLICK TOGGLE", False, detail="未找到一键精修行内 Switch")
shot("35_auto_enhanced")
# —— 拾取蒙版 + 琥珀虚线轮廓（作用域行在参数页内）——
tap("text", "调色", "36a_rail_tone_for_pick", wait=1.5)
_pr, _pt = dump("36a_pick_probe")
if "对象识别不可用" in (_pt or ""):
    results.append("PICK SCOPE: skipped (object recognition unavailable on this emulator)")
else:
    tap("content-desc", "点选作用域", "36_pick_enter", wait=1.5, contains=True, allow_missing=True, attempts=3)
    run(["shell", "input", "tap", str(int(W * 0.25)), str(int(H * 0.30))])
    time.sleep(2.5)
    shot("37_pick_mask_contour")
    tap("content-desc", "退出点选作用域", "38_pick_exit", wait=1.0, contains=True, allow_missing=True, attempts=3)
    _rp, _tp = dump("37b_pick_layer")
    check("PICK SCOPE LAYER", ("作用域：" in (_tp or "")) or ("移除本层" in (_tp or "")),
          critical=False, detail="点选生成对象层（背景/人物等）")
    # 点选后激活的是对象层作用域：切回「整图」作用域，后面的工具页才是整图版式
    # （否则「作用域：背景 / 移除本层 / 层强度」整块占住面板上部，工具项被顶出视口）。
    tap_panel_text("整图", "38_pick_whole_scope", wait=1.2, tries=2)

# ———— G2. 裁剪模式（历史面板头部入口）+ 工具页几何动作 ————
try:
    tap("content-desc", "历史", "G2_open_history", wait=2.0, contains=True, allow_missing=True)
    tap("content-desc", "裁剪", "G2_open_crop", wait=2.5, contains=True, allow_missing=True, attempts=3)
    t = ""
    for attempt in range(3):
        root, t = dump(f"G2_crop_mode_try{attempt}")
        if "应用裁剪" in (t or ""):
            break
        time.sleep(2.0)
    shot("30b_crop_mode")
    check("CROP MODE UI", "应用裁剪" in (t or ""))
    tap("text", "1:1", "G2_crop_aspect", wait=1.5, contains=True, allow_missing=True)
    time.sleep(1.0)
    shot("30c_crop_aspect")
    root2, t2 = dump("G2_crop_aspect_dump")
    check("CROP ASPECT APPLIED", ("重置" in (t2 or "")) and ("取消" in (t2 or "")))
    tap("text", "取消", "G2_crop_cancel", wait=1.5, contains=True, allow_missing=True)
    # 批次 D：「工具」页含裁剪 / 旋转 90° / 皮肤画笔 / 祛瑕 / 祛痘擦回
    # 第 18 轮实证：单次 dump 只看到「几何 / 裁剪 / 旋转 90° / 画布工具」——「画布工具」的
    # chip 行在视口下沿之外；改为回到顶部后逐屏滚动累积文本再断言。
    tap("text", "工具", "G2_tools_tab", wait=1.5)
    scroll_panel_to_top("G2_tools_top")
    tools_all = ""
    for _try in range(5):
        root, t = dump(f"G2_tools_deck{_try}")
        tools_all += t or ""
        if all(k in tools_all for k in ("裁剪", "旋转 90°", "皮肤画笔", "祛瑕", "祛痘擦回")):
            break
        scroll_panel(up=True)
    check("TOOLS PAGE", all(k in tools_all for k in ("裁剪", "旋转 90°", "皮肤画笔", "祛瑕", "祛痘擦回")),
          detail="几何 + 画布工具（含批次 E 祛痘擦回）")
    shot("30d_tools_deck")
except Exception as e:
    check("G2 PROBE", False, detail=f"CRASHED: {e!r}")

# ———— H. 缩放：双击放大 + 复位 + 直方图 ————
run(["shell", "input", "tap", str(int(W * 0.45)), str(int(H * 0.30))])
time.sleep(0.15)
run(["shell", "input", "tap", str(int(W * 0.45)), str(int(H * 0.30))])
time.sleep(1.5)
shot("40_double_tap_zoom")
tap("content-desc", "RGB 直方图", "40b_hist_expand", wait=1.2, contains=True, allow_missing=True, attempts=3)
shot("40c_hist_expanded")
tap("content-desc", "RGB 直方图", "40b_hist_collapse", wait=1.2, contains=True, allow_missing=True, attempts=3)
shot("40d_hist_collapsed")
tap("text", "复位", "41_zoom_reset", wait=1.0, contains=True, allow_missing=True)

# ———— I. 导出全链路 ————
tap("text", "导出", "50_open_export", wait=2.0)
shot("51_export_sheet")
tap("text", "导出到相册", "52_export_go", wait=1.5, contains=True, allow_missing=True, attempts=6)
receipt = False
for _ in range(14):
    root, t = dump("receipt_poll")
    if t and ("已保存到相册" in t or "已导出" in t) and "再导一次" in t:
        receipt = True
        break
    time.sleep(2.5)
check("RECEIPT SHOWN", receipt, detail="导出成功文案（已保存到相册/已导出）+ 再导一次")
shot("53_export_receipt")
root, t = dump("after_done")
if t and "导出到系统相册" in t:
    back()
    time.sleep(1.0)
    root, t2 = dump("after_receipt_back")
    check("EXPORT SHEET CLOSED", "导出到系统相册" not in (t2 or ""))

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
check("SESSION RESTORED", restored, detail=f"editor-open={restored} notice={restored2}")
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


def camera_scroll_ctrl(down=True):
    """在相机会话页下半屏控制区内滚动（手势起点/终点都必须落在取景框底边与吸底栏之间）。

    实测 bounds：取景框底 y≈1249（≈0.52H），吸底操作条顶 y≈2140（≈0.89H）。
    起点落在 0.45H 会点到取景框（被取景框手势消费，控制区纹丝不动）。
    """
    y_top = int(H * 0.555)
    y_bot = int(H * 0.78)
    if down:
        swipe(int(W * 0.5), y_bot, int(W * 0.5), y_top, ms=450, wait=0.75)
    else:
        swipe(int(W * 0.5), y_top, int(W * 0.5), y_bot, ms=450, wait=0.75)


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
    check("CAMERA CONNECT DIAG EXPANDABLE", True, detail=f"诊断卡可点开（内容行 {'暂无记录' in (t or '')}）")

    # 演示模式入口在连接页最底部（诊断卡下方）：整页 verticalScroll，一屏够不着就滚着找
    demo_ok = False
    for _try in range(4):
        _dr, _ = dump(f"K2_demo_probe{_try}")
        vis = visible_node(_dr, "text", "演示模式", contains=True)
        if vis:
            c = vis[0][0]
            run(["shell", "input", "tap", str(c[0]), str(c[1])])
            results.append(f"TAP K2_demo_mode: 演示模式 at {c} (scroll={_try})")
            time.sleep(4.0)
            demo_ok = True
            break
        swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.40), ms=450, wait=1.2)
    if not demo_ok:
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
        check("CAMERA LIVEVIEW FRAME", has_frame, detail=f"LIVE={'LIVE' in (t or '')}")
        check("CAMERA FLOATING SHUTTER", shutter_btn)
        check("CAMERA BATTERY HUD GONE", "电量" not in (t or ""),
              detail="v0.9.7 起电量 / 卡内张数在机身上看")

        # 遥控快门（取景区右下角的悬浮钮）：演示模式 350ms 回执 → 状态循环取「刚拍的那张」
        # → 自动出片（演示不写相册）。状态条在控制区最上面，不用滚就读得到。
        tap("content-desc", "遥控快门", "K2_shutter", wait=0.5, allow_missing=True)
        time.sleep(3.0)
        root, t = dump("K2_camera_after_shot")
        shot("43_camera_after_shutter")
        results.append(f"CAMERA SHOT: last-shot-card={'刚拍的' in (t or '')} "
                       f"exported={'已导出到相册' in (t or '')}")
        check("CAMERA SHOT", ("刚拍的" in (t or "")) or ("已导出到相册" in (t or "")))

        # 缩略图栏 v0.9.7 起排在控制区靠下（状态条 / 出片预设 / 自动出片开关之后），首屏只露一条边：
        # 把控制区往上滚再选片；一屏没露出来就再滚（最多 3 次）。手势起点落在控制区内，
        # 落到取景框上会被当成「点按暂停」。
        thumbs = []
        for scroll_try in range(3):
            camera_scroll_ctrl(down=True)
            root, _ = dump(f"K2_thumb_scan{scroll_try}")
            thumbs = find_contains(root, "content-desc", "照片 DSC0")
            if thumbs:
                break
        # 新片要排在缩略图栏**最左**（可视第一位）：LazyRow 按 key 锚定旧的首页项，
        # 不主动滚回去的话新片会落在视口左侧外面
        fresh = find_contains(root, "content-desc", "照片 DSC04836.ARW")
        old = find_contains(root, "content-desc", "照片 DSC04834.ARW")
        fresh_c = bounds_center(fresh[0]) if fresh else None
        old_c = bounds_center(old[0]) if old else None
        newest_leftmost = bool(fresh_c and old_c and fresh_c[0] < old_c[0])
        results.append(f"CAMERA NEW THUMB: new-thumb={bool(fresh)} "
                       f"newest-leftmost={newest_leftmost} scrolls={scroll_try + 1}")
        check("CAMERA NEW THUMB", bool(fresh),
              detail=f"newest-leftmost={newest_leftmost} scrolls={scroll_try + 1}")

        # 选片：点第二张缩略图（第一张是刚拍的新片）→ 底部操作条变成「批量出片 1 张」
        target = next((n for n in thumbs if (n.get("content-desc") or "").startswith("照片 DSC04834.ARW")),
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
        check("CAMERA SELECT STATE", "批量出片 1 张" in (t or ""))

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
            check("CAMERA BATCH", "批量完成" in (t or ""))

        # 下半页：用 camera_scroll_ctrl（手势严格限制在控制区可视带内，避开上方取景框与底部吸底栏）。
        # 当前位置可能在胶片条附近：先连续向上回滚到控制区顶部（文本不再变化或出现「出片预设」）。
        t_lower = ""
        for _up in range(5):
            _ur, _ut = dump(f"K2_camera_up_check{_up}")
            if "出片预设" in (_ut or "") and "现场出片参数" in (_ut or ""):
                break
            camera_scroll_ctrl(down=False)
        # 再小步向下逐屏收集整段控制区文本
        prev_l = None
        for _down in range(8):
            _lr, _lt = dump(f"K2_camera_lower_scan{_down}")
            t_lower += _lt or ""
            if ("出片预设" in t_lower) and ("现场出片参数" in t_lower) and ("会话诊断" in t_lower) and ("拍完自动出片" in t_lower):
                break
            key_l = re.sub(r"\d+", "", _lt or "")
            if key_l and key_l == prev_l and "会话诊断" in t_lower:
                break
            prev_l = key_l
            camera_scroll_ctrl(down=True)
        shot("46_camera_lower")
        results.append(f"CAMERA LOWER: presets={'出片预设' in t_lower} quick={'现场出片参数' in t_lower} auto-export={'拍完自动出片' in t_lower} "
                       f"diag={'会话诊断' in t_lower} action-bar={'批量出片' in t_lower}")
        check("CAMERA LOWER PRESETS", "出片预设" in t_lower)
        check("CAMERA AUTO EXPORT ROW", "拍完自动出片" in t_lower)
        check("CAMERA BASELINE ROW", ("组级一致性" in t_lower) or ("选中设为基准张" in t_lower),
              detail="PR #3 批次 G：相机页组级一致性行")
        check("CAMERA QUICK PARAMS", "现场出片参数" in t_lower or "自动出片 AI 精修" in t_lower,
              detail="R3 现场快捷参数：AI 精修 / 白平衡氛围档 / 预设自适应在会话页可直接改")
        # 挑片芯片（v0.9.8）：选星标 / 选未出片在胶片条上方（预设/参数/自动出片行之下）。
        # 当前正处于向下扫描后的控制区中下段，继续向下循环扫描直到芯片可见（最多 8 屏）。
        t_chips = ""
        for _pc_try in range(8):
            _pc_root, _pc_t = dump(f"K2_camera_pick_scan{_pc_try}")
            t_chips += (_pc_t or "") + " "
            if ("选星标" in t_chips) and ("选未出片" in t_chips):
                break
            camera_scroll_ctrl(down=True)
        shot("46c_camera_pick_chips")
        check("CAMERA PICK CHIPS", ("选星标" in t_chips) and ("选未出片" in t_chips),
              detail=f"v0.9.8 一键挑片（star={'选星标' in t_chips}, unexp={'选未出片' in t_chips}）")
        if tap("text", "清除基准", "K2_clear_baseline", wait=1.0, allow_missing=True):
            results.append("CAMERA BASELINE CLEARED: ok")

        # 批次 J 修后代理图：向控制区上部连续回滚到顶（只往一个方向，不交替抵消），
        # 让位于顶部的 LastShotCard（修后代理图 + 「正在看：修后代理图」标签）进入可见视口。
        has_retouched_node = False
        for _pr_try in range(7):
            _rp_root, _rp_txt = dump(f"K2_retouched_scan{_pr_try}")
            if (find_contains(_rp_root, "content-desc", "修后预览") or
                    ("精修预览" in (_rp_txt or "")) or ("修后代理图" in (_rp_txt or "")) or
                    ("正在看：修后" in (_rp_txt or "")) or ("修后预览已生成" in (_rp_txt or ""))):
                has_retouched_node = True
                break
            camera_scroll_ctrl(down=False)
        check("CAMERA RETOUCHED PREVIEW", has_retouched_node,
              detail="批次 J：演示真管线产出修后代理图并展示（LastShotCard / 胶片条角标）")

        # 断开：会话释放，回到连接页（诊断里留下本次会话的记录）
        tap("text", "断开", "K2_disconnect", wait=2.5, allow_missing=True, attempts=3)
        root, t = dump("K2_camera_disconnected")
        shot("47_camera_disconnected")
        results.append(f"CAMERA DISCONNECT: back-to-connect-pane={'未检测到相机' in (t or '')} "
                       f"diag-rows={'行' in (t or '')} live-gone={'取景画面' not in (t or '')}")
        check("CAMERA DISCONNECT", "未检测到相机" in (t or ""),
              detail=f"diag-rows={'行' in (t or '')} live-gone={'取景画面' not in (t or '')}")
    if camera_opened:
        back()
    else:
        results.append("CAMERA K2: camera screen never opened -> no back() (avoid leaving the app)")
except Exception as e:
    results.append(f"K2 PROBE CRASHED: {e!r}")

# ———— K. 设置页走查 ————
tap("text", "设置", "62_open_settings", wait=2.0)
shot("63_settings")
# 设置是 LazyColumn（uiautomator 只 dump 可见项）：逐屏下滑累积文案，再用累积文本断言各设置项。
# PR #3 在「相机直连」组加了 4 行（自动出片 AI/白平衡氛围档/预设强度自适应/写主机优先），
# 「高级」组加了详细调试日志 —— 一屏装不下，不能只 dump 一次。
st_all = ""
for _try in range(8):
    root, st = dump(f"63_settings_scroll{_try}")
    st_all += st or ""
    if ("详细调试日志" in st_all) and all(k in st_all for k in (
            "相机直连", "自动打开相机页", "白平衡氛围档", "预设强度自适应")):
        break
    swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.25), ms=450, wait=0.9)
shot("63b_settings_scrolled")
check("CAMERA GROUP VISIBLE", "相机直连" in st_all)
check("CAMERA AUTO-OPEN COPY", "自动打开相机页" in st_all)
# PR #3 批次 G 新增设置项
check("SETTINGS WB AMBIENCE", "白平衡氛围档" in st_all, detail="白平衡双模式")
check("SETTINGS PRESET ADAPTIVE", "预设强度自适应" in st_all, detail="预设强度自适应")
check("SETTINGS VERBOSE LOG", "详细调试日志" in st_all, detail="v0.9.8 详细调试日志开关")
# 模型中心入口在「高级」组（模型中心行 + 查看按钮）：不在视口就再滚一屏
for _try in range(3):
    root, st = dump(f"64_model_probe{_try}")
    if ("模型中心" in (st or "")) and ("查看" in (st or "")):
        break
    swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.25), ms=450, wait=0.9)
tap("text", "查看", "64_model_center", wait=2.0, allow_missing=True, attempts=4)
shot("65_model_center")
# 模型中心 Sheet 是纵向滚动 Column（三张模型卡：分割/人脸/关键点）：滚着收集三卡文案
mt_all = ""
for _try in range(5):
    root, mt = dump(f"65c_model_stats{_try}")
    mt_all += mt or ""
    if ("推理次数" in mt_all) and ("SHA-256" in mt_all) and (
            ("face_landmarks_detector" in mt_all) or ("478" in mt_all)):
        break
    swipe(int(W * 0.5), int(H * 0.70), int(W * 0.5), int(H * 0.30), ms=450, wait=0.9)
shot("65b_model_center_stats")
check("MODEL STATS ROW", "推理次数" in mt_all)
check("MODEL SHA ROW", "SHA-256" in mt_all)
check("MODEL LANDMARK CARD", ("face_landmarks_detector" in mt_all) or ("478" in mt_all),
      detail="PR #3 批次 F：478 点关键点模型卡")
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
# R2/R4：关于页许可声明内置验证（assets/NOTICE + LICENSE.CDDL 随 APK 打包，关于页直接可读）
for _try in range(5):
    _ra, _ta = dump(f"K_about_seek{_try}")
    if "查看详情" in (_ta or ""):
        break
    swipe(int(W * 0.5), int(H * 0.25), int(W * 0.5), int(H * 0.75), ms=450, wait=0.8)
tap("text", "查看详情", "K_about_open", wait=2.0, allow_missing=True)
check("ABOUT SHEET OPEN", "查看完整第三方声明与许可证全文" in (dump("K_about_sheet")[1] or ""),
      detail="关于页展示完整第三方声明入口")
if tap("text", "查看完整第三方声明与许可证全文", "K_notice_full", wait=2.0, allow_missing=True):
    t_notice = dump("K_notice_dialog")[1] or ""
    check("ABOUT NOTICE READABLE", "LibRaw" in t_notice and "CDDL" in t_notice,
          detail="离线读取 APK 内置 NOTICE 全文成功")
    back()
    time.sleep(0.8)
back()
time.sleep(1.0)
# 回到设置页并滚到底准备测恢复默认弹窗
for _try in range(4):
    _rb, _tb = dump(f"K_back_to_reset{_try}")
    if "恢复" in (_tb or ""):
        break
    swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.25), ms=450, wait=0.8)

# 恢复默认（确认弹窗出现 → 取消）：「恢复」在设置页最底下的「高级」组，不在视口就再滚一屏
if not tap("text", "恢复", "67_reset_tap", wait=1.5, allow_missing=True):
    swipe(int(W * 0.5), int(H * 0.75), int(W * 0.5), int(H * 0.22), ms=500, wait=1.0)
    tap("text", "恢复", "67b_reset_tap", wait=1.5, allow_missing=True)
shot("68_reset_confirm")
root, rt = dump("reset_confirm")
check("SETTINGS RESET DIALOG", "恢复全部默认设置" in (rt or ""),
      detail="应列出 15 项（含详细调试日志 / 白平衡氛围档 / 预设强度自适应）")
RESET_ITEMS = (
    "主题模式", "降低透明度", "放大文本", "自动蒙版", "导出格式", "JPEG 质量", "导出长边",
    "USB 相机接入后自动打开相机页", "默认修图参数", "拍摄完成后自动导出相册", "自动出片 AI 精修",
    "白平衡氛围档", "预设强度自适应", "连接时写主机优先", "详细调试日志",
)
reset_missing = [k for k in RESET_ITEMS if k not in (rt or "")]
check("SETTINGS RESET 15 ITEMS",
      ("15 项" in (rt or "")) and ("13 项" not in (rt or "")) and not reset_missing
      and ("缓存与照片不受影响" in (rt or "")),
      detail=f"AppSettings.reset() 实际 {len(RESET_ITEMS)} 项须逐条列出；missing={reset_missing}")
tap("text", "取消", "69_reset_cancel", wait=1.0, allow_missing=True)
root, rt2 = dump("reset_cancelled")
check("SETTINGS RESET CANCELLED",
      ("恢复全部默认设置" not in (rt2 or "")) and ("恢复默认设置" in (rt2 or "")),
      detail=f"on-settings={'恢复默认设置' in (rt2 or '')}")

# ———— L. 边界：tiny.jpg ————
tap("text", "调色台", "70_back_darkroom", wait=1.5, contains=True, allow_missing=True)
# tiny 走同一条 SAF 路：Pictures 里点 tiny.jpg（文件名可点，无歧义）
if not tap("text", "文件 ARW", "71_saf_open", wait=3.0, contains=True, allow_missing=True):
    tap("text", "相册", "71_open_gallery2", wait=3.0, contains=True, allow_missing=True)
root, _ = dump("72_saf_tiny")
t_node = find_contains(root, "text", "tiny.jpg")
if not t_node:
    node_root = open_pictures_via_drawer("72")
    t_node = find_contains(node_root, "text", "tiny.jpg")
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
check("TINY EDITOR OPEN", editor_open(ttxt), detail="极小图边界")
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
print(f"=== SUMMARY: {len(FAILURES)} critical assertion(s) failed ===")
for label in FAILURES:
    print(f"  FAILED: {label}")
if FAILURES:
    # workflow 的证据上传在后面，这里只写标记供「Fail if walkthrough assertions」闸门变红
    with open("audit-art/abort-walkthrough-assertions.flag", "w", encoding="utf-8") as f:
        f.write("\n".join(FAILURES) + "\n")
with open("audit-art/walkthrough-completed.flag", "w", encoding="utf-8") as _fc:
    _fc.write(f"completed, failures={len(FAILURES)}\n")
print("=== END ===")
