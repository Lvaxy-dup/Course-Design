#!/usr/bin/env python3
"""生成一份「教务系统风格」的课表 PDF，用来回归 CourseParser。

为什么要有这个脚本：真实的课表 PDF 里带着学生的姓名和学号，不适合提交到仓库；
但解析规则又特别需要一份稳定的样本反复回归。所以这里按正方 / 强智导出件的版式
（星期一…星期日 表头 + 每格「课程名 / (x-y节)字段串」）合成一份，内容全是编造的。

会生成两份样本：

1. 普通单页课表（`sample_timetable.pdf`）——还原「课程名 / (x-y节)字段串」版式，
   以及窄格子导致的折行。
2. 多页宽表（`sample_multipage.pdf`）——还原两件事：
   - 表头只印在第一页，后面几页接着排节次；
   - 表格比 PDF 声明的纸张还宽（真实导出件里 MediaBox 是 A4 的 595pt，内容排到 825pt）。

依赖 reportlab，只在本机跑：

    python3 -m venv .venv && .venv/bin/pip install reportlab
    .venv/bin/python tools/make_sample_timetable_pdf.py sample/timetable.pdf

使用 PDF 标准中文字体 STSong-Light，不打包系统字体。
"""

import sys

from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.cidfonts import UnicodeCIDFont
from reportlab.pdfgen import canvas as rl_canvas
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

FONT_NAME = "STSong-Light"

WEEKDAYS = ["星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"]

# 每行对应左侧节次标签；值是「星期几 → (课程名, 课程序号区间, 字段串)」
# 课程序号区间刻意和左侧行标签不完全一致（例如行标签 3-4节、课程是 3-5节），
# 因为真实导出里跨节的课就是这么写的。
ROWS = [
    ("1-2节", {
        "星期一": ("高等数学", "1-2", "1-16周/场地:教三-201/教师:张伟/学分:5.0"),
        "星期三": ("大学物理", "1-2", "1-8周/场地:理科楼-102/教师:李娜/学分:3.0"),
    }),
    ("3-4节", {
        "星期二": ("数据结构", "3-4", "1-16周/场地:信息楼-402/教师:李文/学分:4.0"),
        "星期三": ("操作系统★", "3-5", "7-9周/校区:文昌校区/场地:主楼-513/教师:教师22/"
                                      "教学班:操作系统-0003/考核方式:考试/学分:3.0"),
        "星期五": ("计算机网络", "3-4", "2-15周/场地:信息楼-501/教师:陈静/学分:3.0"),
    }),
    ("5-6节", {
        "星期一": ("大学英语", "5-6", "1-16周/场地:外语楼-305/教师:王芳/学分:2.0"),
        "星期四": ("线性代数", "5-6", "1-16周(双)/场地:教二-108/教师:赵强/学分:3.0"),
    }),
    ("7-8节", {
        "星期五": ("体育", "7-8", "1-16周/场地:体育馆/教师:刘伟/学分:1.0"),
    }),
    ("9-10节", {}),
    ("11-12节", {}),
]


def main(out_path: str) -> None:
    pdfmetrics.registerFont(UnicodeCIDFont(FONT_NAME))

    title_style = ParagraphStyle(
        "title", fontName=FONT_NAME, fontSize=15, leading=20, alignment=1,
    )
    head_style = ParagraphStyle(
        "head", fontName=FONT_NAME, fontSize=10, leading=13, alignment=1,
    )
    cell_style = ParagraphStyle(
        "cell", fontName=FONT_NAME, fontSize=7.5, leading=10,
    )

    doc = SimpleDocTemplate(
        out_path,
        pagesize=A4,
        leftMargin=15 * mm,
        rightMargin=15 * mm,
        topMargin=15 * mm,
        bottomMargin=15 * mm,
        title="2026-2027学年第1学期课表",
    )

    story = [
        Paragraph("2026-2027学年 第1学期 个人课表", title_style),
        Paragraph("姓名：张三　学号：2024000001　专业：计算机科学与技术", head_style),
        Spacer(1, 6 * mm),
    ]

    header = ["节次"] + WEEKDAYS
    table_data = [[Paragraph(text, head_style) for text in header]]

    for label, cells in ROWS:
        line = [Paragraph(label, head_style)]
        for day in WEEKDAYS:
            if day in cells:
                name, periods, detail = cells[day]
                # 真实导出的格子就是「课程名一行 + (x-y节)字段串一行」
                body = f"{name}<br/>({periods}节){detail}"
            else:
                body = ""
            line.append(Paragraph(body, cell_style))
        table_data.append(line)

    table = Table(
        table_data,
        colWidths=[16 * mm] + [23.5 * mm] * 7,
        rowHeights=[8 * mm] + [22 * mm] * len(ROWS),
        repeatRows=1,
    )
    table.setStyle(TableStyle([
        ("GRID", (0, 0), (-1, -1), 0.5, colors.HexColor("#888888")),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#E8EEF9")),
        ("LEFTPADDING", (0, 0), (-1, -1), 2),
        ("RIGHTPADDING", (0, 0), (-1, -1), 2),
        ("TOPPADDING", (0, 0), (-1, -1), 2),
        ("BOTTOMPADDING", (0, 0), (-1, -1), 2),
    ]))
    story.append(table)

    doc.build(story)
    print(f"已生成 {out_path}")


# --------------------------------------------------------------- 多页宽表样本

# 和真实导出件一样的列位置（左边界），最后一个周日列在 756，
# 已经超出 A4 的 595pt —— 这正是「按页面宽度裁剪就会丢列」的复现条件。
COLUMN_LEFT = [104 + i * 104 for i in range(7)]

PAGE1_CELLS = [
    (0, "3-5", "操作系统", "1-3周,6-9周", "主楼-513", "教师22"),
    (1, "3-5", "JavaEE基础", "1-3周,6-9周", "主楼-100", "教师22"),
    # 星期六：靠页面宽度裁剪的老代码会把这一列压成零宽，整条丢失
    (5, "3-5", "操作系统", "第2周", "主楼-513", "教师22"),
]

PAGE2_CELLS = [
    # 第二页没有表头，老代码整页跳过
    (0, "8-10", "软件工程", "7-14周", "主楼-513", "教师13"),
    (5, "6-7", "马克思主义基本原理", "第2周", "1南-101", "教师23"),
]


def _wrap(c, text, max_width):
    """按宽度折行，模仿真实导出件——每个格子只有 ~90pt 宽，字段串会被折断。"""
    lines, current = [], ""
    for ch in text:
        if current and c.stringWidth(current + ch, FONT_NAME, 8) > max_width:
            lines.append(current)
            current = ch
        else:
            current += ch
    if current:
        lines.append(current)
    return lines


def _draw_cell(c, weekday_index, periods, name, weeks, room, teacher, top):
    logical = [
        name,
        f"({periods}节){weeks}/校区:文昌校区",
        f"/场地:{room}/教师:{teacher}",
        "/教学班:测试-0001/学分:3.0",
    ]
    # 折行很重要：不折行的话相邻两列的文字会紧挨在一起，
    # PDFTextStripper 会把它们粘成同一个文字片段，那是我合成样本的失真，
    # 真实导出件的格子里是折行的。
    lines = [wrapped for line in logical for wrapped in _wrap(c, line, 92)]
    c.setFont(FONT_NAME, 8)
    for i, line in enumerate(lines):
        c.drawString(COLUMN_LEFT[weekday_index], top - i * 11, line)


def make_multipage(out_path: str) -> None:
    """画一份「表头只在第一页 + 表格比纸张宽」的两页课表。"""
    c = rl_canvas.Canvas(out_path, pagesize=A4)
    width, height = A4

    # ---- 第 1 页：标题 + 表头 + 前几节
    c.setFont(FONT_NAME, 13)
    c.drawString(361, height - 36, "测试同学课表")
    c.setFont(FONT_NAME, 9)
    for i, day in enumerate(WEEKDAYS):
        c.drawString(133 + i * 104, height - 75, day)
    for i, label in enumerate(["1", "2", "3"]):
        c.drawString(78, height - 90 - i * 15, label)
    for cell in PAGE1_CELLS:
        _draw_cell(c, *cell, top=height - 118)
    # 画一圈表格线，逼近真实版面（线本身不影响解析，但保持样本真实）
    c.setLineWidth(0.5)
    for i in range(8):
        x = 100 + i * 104
        c.line(x, 40, x, height - 80)

    # ---- 第 2 页：没有表头，接着排节次
    c.showPage()
    for i, label in enumerate(["8", "9", "10"]):
        c.drawString(78, height - 30 - i * 15, label)
    for cell in PAGE2_CELLS:
        _draw_cell(c, *cell, top=height - 30)
    for i in range(8):
        x = 100 + i * 104
        c.line(x, 40, x, height - 20)

    c.save()
    print(f"已生成 {out_path}（{width:.0f}x{height:.0f} 纸张，表格内容排到 {COLUMN_LEFT[-1]} 之外）")


if __name__ == "__main__":
    target = sys.argv[1] if len(sys.argv) > 1 else "sample/timetable.pdf"
    import os
    os.makedirs(os.path.dirname(os.path.abspath(target)), exist_ok=True)
    main(target)
    multipage = sys.argv[2] if len(sys.argv) > 2 else None
    if multipage:
        os.makedirs(os.path.dirname(os.path.abspath(multipage)), exist_ok=True)
        make_multipage(multipage)
