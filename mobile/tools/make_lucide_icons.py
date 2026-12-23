"""把 Lucide 线稿图标转成两端共用的路径数据（:core LucideIconGeometry.kt）。

Lucide（https://lucide.dev，ISC 许可）是 24×24、描边 2、圆头圆角的线稿图标。
这里从固定版本的 lucide-static 下载用到的那几个 SVG，把 circle / rect / line / polyline /
polygon / ellipse / path 统一换成只含绝对 M / L / C / Z 的路径（弧线和二次曲线都换成三次贝塞尔），
和 ProfileIconGeometry、AppIconGeometry 同一个约定：安卓 addPathNodes 直接解析，
iOS 的 AppIconShape 只认这四个命令。

用法（在仓库根目录）：
    python tools/make_lucide_icons.py            # 重新生成 LucideIconGeometry.kt 与许可证
    python tools/make_lucide_icons.py --check    # 只检查生成结果是否与仓库一致

加图标：在 ICONS 里加一行「Kotlin 常量名: Lucide 图标名」，再跑一遍。
"""
from __future__ import annotations

import math
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

VERSION = "1.87.0"
CDN = f"https://cdn.jsdelivr.net/npm/lucide-static@{VERSION}"
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "core/src/commonMain/kotlin/com/dshaness/coursetable/ui/theme/LucideIconGeometry.kt"
LICENSE_OUT = ROOT / "third_party/lucide/LICENSE"

# Kotlin 常量名 → Lucide 图标名。按用途分组，名字写用途而不是形状。
ICONS: dict[str, str] = {
    # 页头与通用操作
    "HISTORY": "history",
    "NEW_CHAT": "square-pen",
    "CAPABILITIES": "sliders-horizontal",
    "MORE": "ellipsis",
    "CLOSE": "x",
    "SEARCH": "search",
    "PLUS": "plus",
    "RENAME": "pencil",
    "DELETE": "trash-2",
    "REFRESH": "refresh-cw",
    "RETRY": "rotate-ccw",
    "CHEVRON_DOWN": "chevron-down",
    "CHEVRON_UP": "chevron-up",
    "CHEVRON_RIGHT": "chevron-right",
    "ARROW_UP_RIGHT": "arrow-up-right",
    "ARROW_DOWN": "arrow-down",
    # 输入框
    "SEND": "arrow-up",
    "STOP": "square",
    # 消息
    "SPARKLES": "sparkles",
    "COPY": "copy",
    "CHECK": "check",
    "THUMB_UP": "thumbs-up",
    "THUMB_DOWN": "thumbs-down",
    "STEP_DONE": "circle-check",
    "STEP_FAILED": "circle-x",
    "ALERT": "circle-alert",
    "SOURCE": "file-text",
    "SHIELD": "shield-check",
    "LOG_IN": "log-in",
    "WIFI_OFF": "wifi-off",
    # 工具与话题
    "HANDBOOK": "book-open",
    "CATALOG": "list-tree",
    "CALENDAR": "calendar-days",
    "NEXT_COURSE": "calendar-clock",
    "EXAM": "notebook-pen",
    "GRADES": "graduation-cap",
    "RANKING": "trophy",
    "FREE_ROOM": "door-open",
    "CHARGING": "zap",
    "EVALUATION": "clipboard-check",
    "SELECTION": "list-checks",
    "SOCIAL": "users",
    "SHUTTLE": "bus",
    "ADJUST": "calendar-sync",
    "REMINDER": "bell-ring",
    "LOCATION": "map-pin",
    "CLOCK": "clock",
    "TOOL": "wrench",
    "CONVERSATION": "message-square-text",
    "LOCK": "lock-keyhole",
}

NUM = re.compile(r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")


def fetch(url: str) -> str:
    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read().decode("utf-8")


def fmt(v: float) -> str:
    v = round(v, 3)
    if v == 0:
        v = 0.0
    text = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


class Builder:
    """把任意 SVG 路径命令换成绝对 M/L/C/Z。"""

    def __init__(self):
        self.out: list[str] = []
        self.x = self.y = 0.0
        self.sx = self.sy = 0.0
        self.last_c: tuple[float, float] | None = None  # 上一段三次曲线的第二控制点（S 用）
        self.last_q: tuple[float, float] | None = None  # 上一段二次曲线的控制点（T 用）

    def emit(self, cmd: str, *values: float):
        self.out.append(" ".join([cmd, *(fmt(v) for v in values)]))

    def move(self, x, y):
        self.emit("M", x, y)
        self.x, self.y, self.sx, self.sy = x, y, x, y
        self.last_c = self.last_q = None

    def line(self, x, y):
        self.emit("L", x, y)
        self.x, self.y = x, y
        self.last_c = self.last_q = None

    def cubic(self, x1, y1, x2, y2, x, y):
        self.emit("C", x1, y1, x2, y2, x, y)
        self.x, self.y = x, y
        self.last_c, self.last_q = (x2, y2), None

    def quad(self, qx, qy, x, y):
        x0, y0 = self.x, self.y
        self.cubic(x0 + 2 / 3 * (qx - x0), y0 + 2 / 3 * (qy - y0), x + 2 / 3 * (qx - x), y + 2 / 3 * (qy - y), x, y)
        # 规范里 S 只镜像紧挨着的 C/S 的控制点；二次曲线换算出来的三次曲线不算。
        self.last_c, self.last_q = None, (qx, qy)

    def close(self):
        self.out.append("Z")
        self.x, self.y = self.sx, self.sy
        self.last_c = self.last_q = None

    def arc(self, rx, ry, phi_deg, large, sweep, x, y):
        x0, y0 = self.x, self.y
        if (x0, y0) == (x, y):
            return
        rx, ry = abs(rx), abs(ry)
        if rx == 0 or ry == 0:
            self.line(x, y)
            return
        phi = math.radians(phi_deg)
        cos_p, sin_p = math.cos(phi), math.sin(phi)
        dx, dy = (x0 - x) / 2, (y0 - y) / 2
        x1p, y1p = cos_p * dx + sin_p * dy, -sin_p * dx + cos_p * dy
        lam = x1p ** 2 / rx ** 2 + y1p ** 2 / ry ** 2
        if lam > 1:
            rx, ry = rx * math.sqrt(lam), ry * math.sqrt(lam)
        num = rx ** 2 * ry ** 2 - rx ** 2 * y1p ** 2 - ry ** 2 * x1p ** 2
        den = rx ** 2 * y1p ** 2 + ry ** 2 * x1p ** 2
        coef = math.sqrt(max(0.0, num / den)) * (-1 if large == sweep else 1)
        cxp, cyp = coef * rx * y1p / ry, -coef * ry * x1p / rx
        cx = cos_p * cxp - sin_p * cyp + (x0 + x) / 2
        cy = sin_p * cxp + cos_p * cyp + (y0 + y) / 2

        def angle(ux, uy, vx, vy):
            a = math.atan2(ux * vy - uy * vx, ux * vx + uy * vy)
            return a

        t1 = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        dt = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if not sweep and dt > 0:
            dt -= 2 * math.pi
        elif sweep and dt < 0:
            dt += 2 * math.pi
        segments = max(1, math.ceil(abs(dt) / (math.pi / 2) - 1e-9))
        step = dt / segments
        k = 4 / 3 * math.tan(step / 4)

        def point(t):
            ex, ey = rx * math.cos(t), ry * math.sin(t)
            return cos_p * ex - sin_p * ey + cx, sin_p * ex + cos_p * ey + cy

        def deriv(t):
            ex, ey = -rx * math.sin(t), ry * math.cos(t)
            return cos_p * ex - sin_p * ey, sin_p * ex + cos_p * ey

        t = t1
        for i in range(segments):
            t2 = t + step
            p1, p2 = point(t), point(t2)
            d1, d2 = deriv(t), deriv(t2)
            end = (x, y) if i == segments - 1 else p2
            self.cubic(p1[0] + k * d1[0], p1[1] + k * d1[1], p2[0] - k * d2[0], p2[1] - k * d2[1], *end)
            t = t2
        self.last_c = None  # 弧线换算出来的三次曲线，后面的 S 不能拿来镜像


def path_commands(d: str, b: Builder):
    # 每个 SVG 元素都是独立的路径：开头的小写 m 按规范等同绝对坐标，不能接着上一个元素的终点算。
    b.x = b.y = 0.0
    b.last_c = b.last_q = None
    tokens = re.findall(r"[MmLlHhVvCcSsQqTtAaZz]|" + NUM.pattern, d)
    i, cmd = 0, None

    def take(n):
        nonlocal i
        values = [float(tokens[i + j]) for j in range(n)]
        i += n
        return values

    def flags():
        # 弧线的 large/sweep 标志可能和后面的数字连写（如 "011"）。
        nonlocal i
        token = tokens[i]
        if len(token) > 1 and token[0] in "01" and not token.startswith(("0.", "1.")):
            tokens[i:i + 1] = [token[0], token[1:]]
        i += 1
        return int(float(token[0]))

    while i < len(tokens):
        if re.fullmatch(r"[A-Za-z]", tokens[i]):
            cmd = tokens[i]
            i += 1
            if cmd in "Zz":
                b.close()
                continue
        rel = cmd.islower()
        ox, oy = (b.x, b.y) if rel else (0.0, 0.0)
        c = cmd.upper()
        if c == "M":
            x, y = take(2)
            b.move(ox + x, oy + y)
            cmd = "l" if rel else "L"  # 后续坐标对按 lineto 处理
        elif c == "L":
            x, y = take(2)
            b.line(ox + x, oy + y)
        elif c == "H":
            (x,) = take(1)
            b.line((b.x if rel else 0) + x, b.y)
        elif c == "V":
            (y,) = take(1)
            b.line(b.x, (b.y if rel else 0) + y)
        elif c == "C":
            x1, y1, x2, y2, x, y = take(6)
            b.cubic(ox + x1, oy + y1, ox + x2, oy + y2, ox + x, oy + y)
        elif c == "S":
            x2, y2, x, y = take(4)
            rx, ry = (2 * b.x - b.last_c[0], 2 * b.y - b.last_c[1]) if b.last_c else (b.x, b.y)
            b.cubic(rx, ry, ox + x2, oy + y2, ox + x, oy + y)
        elif c == "Q":
            qx, qy, x, y = take(4)
            b.quad(ox + qx, oy + qy, ox + x, oy + y)
        elif c == "T":
            x, y = take(2)
            qx, qy = (2 * b.x - b.last_q[0], 2 * b.y - b.last_q[1]) if b.last_q else (b.x, b.y)
            b.quad(qx, qy, ox + x, oy + y)
        elif c == "A":
            rx, ry, phi = take(3)
            large, sweep = flags(), flags()
            x, y = take(2)
            b.arc(rx, ry, phi, large, sweep, ox + x, oy + y)
        else:
            raise ValueError(f"不支持的路径命令 {cmd}")


def element_path(el) -> str:
    tag = el.tag.split("}")[-1]
    a = {k: float(v) for k, v in el.attrib.items() if NUM.fullmatch(v.strip() or "x")}
    if tag == "path":
        return el.attrib["d"]
    if tag == "line":
        return f"M{a['x1']} {a['y1']} L{a['x2']} {a['y2']}"
    if tag in ("polyline", "polygon"):
        pts = [float(v) for v in NUM.findall(el.attrib["points"])]
        d = "M" + " L".join(f"{pts[i]} {pts[i + 1]}" for i in range(0, len(pts), 2))
        return d + (" Z" if tag == "polygon" else "")
    if tag in ("circle", "ellipse"):
        cx, cy = a.get("cx", 0), a.get("cy", 0)
        rx = a.get("r", a.get("rx", 0))
        ry = a.get("r", a.get("ry", rx))
        return (f"M{cx - rx} {cy} A{rx} {ry} 0 0 1 {cx} {cy - ry} A{rx} {ry} 0 0 1 {cx + rx} {cy} "
                f"A{rx} {ry} 0 0 1 {cx} {cy + ry} A{rx} {ry} 0 0 1 {cx - rx} {cy} Z")
    if tag == "rect":
        x, y, w, h = a.get("x", 0), a.get("y", 0), a["width"], a["height"]
        rx = a.get("rx", a.get("ry", 0))
        ry = a.get("ry", rx)
        rx, ry = min(rx, w / 2), min(ry, h / 2)
        if rx == 0:
            return f"M{x} {y} L{x + w} {y} L{x + w} {y + h} L{x} {y + h} Z"
        return (f"M{x + rx} {y} L{x + w - rx} {y} A{rx} {ry} 0 0 1 {x + w} {y + ry} L{x + w} {y + h - ry} "
                f"A{rx} {ry} 0 0 1 {x + w - rx} {y + h} L{x + rx} {y + h} A{rx} {ry} 0 0 1 {x} {y + h - ry} "
                f"L{x} {y + ry} A{rx} {ry} 0 0 1 {x + rx} {y} Z")
    raise ValueError(f"不支持的 SVG 元素 {tag}")


def convert(svg: str) -> str:
    root = ET.fromstring(svg)
    b = Builder()
    for el in root.iter():
        if el is root or el.tag.split("}")[-1] in ("title", "desc", "g"):
            continue
        path_commands(element_path(el), b)
    return " ".join(b.out)


def render() -> tuple[str, str]:
    lines = [
        "package com.dshaness.coursetable.ui.theme",
        "",
        "// 由 tools/make_lucide_icons.py 生成，别手改；加图标改脚本里的 ICONS 再重新生成。",
        "",
        "/**",
        f" * Lucide {VERSION} 线稿图标（https://lucide.dev，ISC 许可，全文见 third_party/lucide/LICENSE）。",
        " *",
        " * 24×24 网格，原设计描边 2、圆头圆角、不填充。路径只用绝对 `M` / `L` / `C` / `Z`，",
        " * 和 [ProfileIconGeometry] 同一个约定：安卓 `addPathNodes` 直接解析，iOS `AppIconShape` 直接画。",
        " */",
        "object LucideIconGeometry {",
        "    const val STROKE = 2f",
        "",
    ]
    for const, name in ICONS.items():
        path = convert(fetch(f"{CDN}/icons/{name}.svg"))
        lines.append(f"    /** lucide:{name} */")
        lines.append(f'    const val {const}: String = "{path}"')
    lines.append("}")
    return "\n".join(lines) + "\n", fetch(f"{CDN}/LICENSE")


def main():
    code, license_text = render()
    if "--check" in sys.argv:
        same = OUT.read_text(encoding="utf-8") == code and LICENSE_OUT.read_text(encoding="utf-8") == license_text
        print("一致" if same else "不一致：请重新运行 tools/make_lucide_icons.py")
        sys.exit(0 if same else 1)
    OUT.write_text(code, encoding="utf-8", newline="\n")
    LICENSE_OUT.parent.mkdir(parents=True, exist_ok=True)
    LICENSE_OUT.write_text(license_text, encoding="utf-8", newline="\n")
    print(f"已生成 {len(ICONS)} 个图标 → {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
