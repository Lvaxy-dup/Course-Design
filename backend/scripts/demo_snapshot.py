"""Create a small, clearly-labelled classroom fixture without any institutional source files."""
from pathlib import Path
from tempfile import TemporaryDirectory
from handbook.build import digest, dumps
from handbook.store import KnowledgeStore

TOPICS = (
    "入学报到", "学期注册", "课程选择", "学习交流", "请假", "学籍变更", "平均学分绩点",
    "学士学位", "转专业", "重修报名", "缓考与旷考", "学业预警", "第二课堂", "蓝桥杯竞赛",
    "勤工助学", "国家奖学金", "优秀学生奖学金", "综合测评", "考试纪律", "申诉时限",
    "校园安全", "宿舍生活", "图书借阅", "毕业审核", "社团活动",
)
TITLES = {"student_2026": "2026学生版手册", "competitions_2024": "科技竞赛目录",
          "shuttle_20260907": "新学期班车运行表"}
NOTICE = "【虚构样例】仅供软件测试，不提供实际校务依据。"


def build(target: Path):
    if target.exists() or target.is_symlink():
        raise FileExistsError(f"Refusing to overwrite {target}")
    sections, sources, files = [], [], {}
    for source, title in TITLES.items():
        shuttle = source == "shuttle_20260907"
        sources.append(dict(id=source, title=title + "（虚构样例）", edition="演示版",
                            audience_hint="student", pdf=f"fixtures/demo-{source}.pdf", pdf_pages=0,
                            effective_from="2026-09-07" if shuttle else None,
                            effective_until="2026-10-07" if shuttle else None))
    topics = [(f"student_2026_{i:02}", title) for i, title in enumerate(TOPICS, 1)]
    topics += [("competitions_2024_catalog", "全国大学生数学建模竞赛"),
               ("shuttle_20260907_schedule", TITLES["shuttle_20260907"])]
    routes = []
    for index, (key, title) in enumerate(topics, 1):
        source = key.rsplit("_", 1)[0]
        body = NOTICE + f"本节演示如何查阅「{title}」。"
        if key == "student_2026_09":
            body += "示例学生在模拟教务平台填写转专业申请，保存草稿后核对目标专业，再提交给虚拟审核员。"
        elif key == "student_2026_14":
            body += "示例中对同名竞赛按赛区和年度分别建档。实际等级需查阅当年公告。"
        texts = [("paragraph", body)]
        if source == "shuttle_20260907":
            table = "<table><tr><th>演示日期类型</th><th>出发校区</th><th>到达校区</th><th>虚构时刻</th></tr>"
            for day, label in [("weekday", "工作日"), ("weekend_or_holiday", "周末")]:
                for origin, dest in (("文昌", "大学路"), ("大学路", "文昌")):
                    for when in ("08:10", "14:20", "21:00"):
                        routes.append(dict(source_id=source, origin=origin, destination=dest, vehicles=1,
                                           day_type=day, departure_time=when, effective_from="2026-09-07",
                                           effective_until="2026-10-07"))
                        table += f"<tr><td>{label}</td><td>{origin}</td><td>{dest}</td><td>{when}</td></tr>"
            texts.append(("table", table + "</table>"))
        section = dict(id=key, source_id=source, title=title + "（演示）", edition="演示版",
                       toc_number=index, description=NOTICE, description_is_navigation_only=True,
                       category="教学演示", keywords=[title], related_ids=[], audience_hint="student",
                       path=f"documents/{key}.json", markdown_path=f"documents/{key}.md",
                       characters=sum(len(t) for _, t in texts), block_count=len(texts), table_count=len(texts)-1)
        sections.append(section)
        blocks = [dict(id=f"{key}_{i}", index=i, text=text, kind=kind, generated_lines=[i+1, i+1],
                       location=dict(ocr_pdf_page=None, printed_page_label=None, pdf_pages_candidate=[],
                                     printed_pages_candidate=[], page_mapping_status="synthetic",
                                     source_markdown_lines=[i+1, i+1])) for i, (kind, text) in enumerate(texts)]
        root = dict(id=f"{key}_root", title=title, kind="section", start=0, end=len(blocks),
                    level=1, title_path=[title], parent_id=None)
        files[section["path"]] = dumps(dict(section, subsections=[root], blocks=blocks))
        files[section["markdown_path"]] = "\n".join(block["text"] for block in blocks)
    files["catalog.json"] = dumps(dict(schema_version=1, sources=sources, sections=sections))
    files["shuttle.json"] = dumps(routes)
    hashes = {k: digest(v.encode()) for k, v in sorted(files.items())}
    files["build_manifest.json"] = dumps(dict(synthetic=True, sources={}, artifacts=hashes,
                                              knowledge_revision=digest(dumps(hashes).encode())))
    with TemporaryDirectory(dir=target.parent) as root:
        staging = Path(root) / "snapshot"
        for relative, text in files.items():
            output = staging / relative
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_bytes(text.encode())
        KnowledgeStore(staging, list(TITLES), snapshot=True)
        staging.rename(target)


if __name__ == "__main__":
    build(Path(__file__).resolve().parents[1] / "knowledge")
    print("Created synthetic course materials in backend/knowledge. For local testing only.")
