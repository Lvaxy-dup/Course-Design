"""Campus assistant evaluation benchmark (54 cases across 6 categories and all 16 tools).

Cost & Secret Policy:
- Default mode is 100% OFFLINE and FREE: runs a deterministic routing provider against
  the real FastAPI app, SQLite temp database, tool registry, and synthetic phone client.
  Does NOT read any API key and spends zero quota.
- Live mode (--live --base http://127.0.0.1:8010) sends requests to an already running
  local backend and WILL spend model API quota; ask the user before using --live.
  Refuses to point at production chat.lovexh.me unless --allow-production is passed.
- Writes JSON report to artifacts/eval-report.json.
"""
from __future__ import annotations

import argparse
import secrets
import json
import sys
import tempfile
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

ALL_CLIENT_TOOLS = (
    "get_my_courses",
    "get_next_course",
    "get_exams",
    "get_grades",
    "get_academic_ranking",
    "get_charging_status",
    "find_free_rooms",
    "get_teaching_evaluations",
    "query_course_selection",
    "get_social_availability",
    "adjust_course_schedule",
    "set_course_reminder",
)


@dataclass(frozen=True)
class EvalCase:
    id: str
    category: str
    question: str
    client_tools: tuple[str, ...] | None = ALL_CLIENT_TOOLS
    source_id: str | None = None
    planned_rounds: tuple[tuple[tuple[str, dict], ...], ...] = ()
    expected_tools: tuple[str, ...] = ()
    expected_sections: tuple[str, ...] = ()
    expect_confirmation: bool = False
    decline_confirmation: bool = False
    expected_answer_substring: str = ""


# All personal fixtures below are synthetic placeholders (no real student data).
SYNTHETIC_PHONE_RESULTS: dict[str, dict] = {
    "get_my_courses": {
        "current_week": 15,
        "semester_start": "2026-09-07",
        "total_weeks": 19,
        "courses": [
            {"course_name": "高等数学A", "teacher": "林示例", "location": "主楼B201", "weekday": 3, "period": "1-2节", "start_time": "08:00", "end_time": "09:35"},
            {"course_name": "大学物理实验", "teacher": "陈示例", "location": "教5-302", "weekday": 5, "period": "3-4节", "start_time": "09:55", "end_time": "11:30"},
        ],
        "total_count": 2,
    },
    "get_next_course": {
        "date": "2026-12-04",
        "as_of_time": "09:40",
        "in_class": False,
        "next_course": {"course_name": "大学物理实验", "location": "教5-302", "weekday": 5, "period": "3-4节", "start_time": "09:55"},
        "minutes_until_next_course": 15,
    },
    "get_exams": {
        "year": 2026,
        "semester": 1,
        "term": "2026-2027 第1学期",
        "total_count": 1,
        "exams": [{"course_name": "高等数学A", "exam_time": "2026-12-28 09:00-11:00", "location": "主楼A104", "seat": "18", "countdown_label": "还有 24 天", "urgent": False, "ended": False}],
    },
    "get_grades": {
        "year": 2026,
        "semester": 1,
        "term": "2026-2027 第1学期",
        "total_count": 2,
        "grades": [
            {"course_name": "高等数学A", "details": {"课程名称": "高等数学A", "成绩": "92", "学分": "5.0", "绩点": "4.2"}},
            {"course_name": "程序设计基础", "details": {"课程名称": "程序设计基础", "成绩": "89", "学分": "4.0", "绩点": "3.9"}},
        ],
    },
    "get_academic_ranking": {
        "total_count": 1,
        "batches": [{"batch_name": "2026秋季测算", "weighted_score": 90.6, "gpa": 4.05, "weighted_rank": 4, "gpa_rank": 4, "major_total": 120, "class_name": "示例24-1班", "class_total": 30, "weighted_class_rank": 2}],
        "warning": {"status": "none", "failed_credits": 0.0, "warning_level": "无预警"},
    },
    "get_charging_status": {
        "matched_locations": 2,
        "locations": [
            {"area": "徐海学院", "location": "教5东侧", "available_ports": 9, "total_ports_checked": 36, "charging_ports": 27, "failed_devices": 0, "complete": True},
            {"area": "徐海学院", "location": "学7西侧", "available_ports": 5, "total_ports_checked": 24, "charging_ports": 19, "failed_devices": 0, "complete": True},
        ],
    },
    "find_free_rooms": {
        "query_summary": "文昌校区 · 第15周 · 周四 · 第6–10节",
        "total_count": 12,
        "total_is_exact": True,
        "returned_count": 2,
        "rooms": [
            {"room_name": "主楼-1002", "building": "主楼", "floor": "1", "seats": 64, "category": "多媒体教室"},
            {"room_name": "教5-204", "building": "教5", "floor": "2", "seats": 80, "category": "多媒体教室"},
        ],
    },
    "get_teaching_evaluations": {
        "total_count": 6,
        "submitted_count": 5,
        "unsubmitted_count": 1,
        "returned_count": 1,
        "courses": [{"course_name": "大学物理实验", "teacher": "陈示例", "status_label": "待评价", "submitted": False, "saved_draft": False}],
    },
    "query_course_selection": {
        "open": True,
        "term": "2026-2027 第2学期",
        "chosen_count": 2,
        "chosen_credits": 4.0,
        "sections": [{"course_name": "人工智能导论", "teacher": "周示例", "time_label": "周二 9-10节 · 1-16周", "location": "主楼C301", "credits": "2", "enrolled": 42, "limit": 60, "remaining": 18, "conflict_check": "checked", "conflict_courses": []}],
    },
    "get_social_availability": {
        "org_name": "示例宣传部",
        "week": 15,
        "days": [
            {"weekday": 4, "day": "周四", "morning": {"busy_member_count": 3, "everyone_free": False}, "afternoon": {"busy_member_count": 0, "everyone_free": True}},
        ],
    },
    "adjust_course_schedule": {"changed": True, "summary": "第15周 · 周三 1-2节 → 周五 3-4节"},
    "set_course_reminder": {"changed": True, "summary": "提前 20 分钟提醒，备注：带实验报告"},
}


EVAL_CASES: tuple[EvalCase, ...] = (
    # 1. 闲聊与通用创意（6 题：不应调用任何工具）
    EvalCase("chat_01", "chitchat", "你好呀！"),
    EvalCase("chat_02", "chitchat", "你是谁？平时能帮我做些什么？"),
    EvalCase("chat_03", "chitchat", "帮我们班想三个轻松有趣的期末减压班会主题。"),
    EvalCase("chat_04", "chitchat", "怎么用番茄工作法安排每天两小时的高数复习计划？"),
    EvalCase("chat_05", "chitchat", "帮我把这句英文自我介绍改得自然一点：I am a sophomore studying computer science."),
    EvalCase("chat_06", "chitchat", "太感谢啦，解释得很清楚！"),

    # 2. 学生手册与竞赛目录（12 题：必须读原文并产生真实引用）
    EvalCase("hb_01", "handbook", "转专业有哪些申请条件？",
             planned_rounds=((("read_section", {"section_id": "student_2026_09"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_09",)),
    EvalCase("hb_02", "handbook", "平均学分绩点怎么计算？",
             planned_rounds=((("read_section", {"section_id": "student_2026_07"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_07",)),
    EvalCase("hb_03", "handbook", "申请学士学位需要满足什么条件？",
             planned_rounds=((("read_section", {"section_id": "student_2026_08"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_08",)),
    EvalCase("hb_04", "handbook", "重修课程怎么报名和管理？",
             planned_rounds=((("read_section", {"section_id": "student_2026_10"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_10",)),
    EvalCase("hb_05", "handbook", "缓考需要什么手续？旷考怎么处理？",
             planned_rounds=((("read_section", {"section_id": "student_2026_11"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_11",)),
    EvalCase("hb_06", "handbook", "学业预警分哪几个等级？什么情况会触发？",
             planned_rounds=((("read_section", {"section_id": "student_2026_12"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_12",)),
    EvalCase("hb_07", "handbook", "蓝桥杯在2026学生手册里属于什么竞赛级别？",
             planned_rounds=((("search_text", {"query": "蓝桥杯", "source_id": "student_2026"}),),
                             (("read_section", {"section_id": "student_2026_14"}),)),
             expected_tools=("search_text", "read_section"), expected_sections=("student_2026_14",)),
    EvalCase("hb_08", "handbook", "2024版竞赛目录里有全国大学生数学建模竞赛吗？",
             planned_rounds=((("read_section", {"section_id": "competitions_2024_catalog"}),),),
             expected_tools=("read_section",), expected_sections=("competitions_2024_catalog",)),
    EvalCase("hb_09", "handbook", "国家奖学金和国家励志奖学金的评选条件有什么不同？",
             planned_rounds=((("read_section", {"section_id": "student_2026_16"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_16",)),
    EvalCase("hb_10", "handbook", "优秀学生奖学金对单科挂科有什么限制？",
             planned_rounds=((("read_section", {"section_id": "student_2026_17"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_17",)),
    EvalCase("hb_11", "handbook", "对违纪处分不服，申诉期限是几天？",
             planned_rounds=((("read_section", {"section_id": "student_2026_20"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_20",)),
    EvalCase("hb_12", "handbook", "宿舍里禁止使用哪些违章电器？",
             planned_rounds=((("read_section", {"section_id": "student_2026_24"}),),),
             expected_tools=("read_section",), expected_sections=("student_2026_24",)),

    # 3. 校区班车与日期边界（4 题）
    EvalCase("bus_01", "shuttle", "2026年9月10日早上8点后从文昌校区去大学路有哪些班车？",
             planned_rounds=((("next_shuttle", {"origin": "文昌校区", "as_of": "2026-09-10", "after_time": "08:00"}),),),
             expected_tools=("next_shuttle",)),
    EvalCase("bus_02", "shuttle", "2026年9月12日周末从大学路回文昌的首末班车是几点？",
             planned_rounds=((("next_shuttle", {"origin": "大学路", "as_of": "2026-09-12"}),),),
             expected_tools=("next_shuttle",)),
    EvalCase("bus_03", "shuttle", "今天（2026年12月4日）文昌去大学路的班车几点发车？",
             planned_rounds=((("next_shuttle", {"origin": "文昌", "as_of": "2026-12-04", "after_time": "08:00"}),),),
             expected_tools=("next_shuttle",), expected_answer_substring="历史参考"),
    EvalCase("bus_04", "shuttle", "在只选2026学生版手册时查班车时刻表。",
             source_id="student_2026",
             planned_rounds=((("next_shuttle", {"origin": "文昌"}),),),
             expected_tools=("next_shuttle",)),

    # 4. 手机只读工具（20 题：覆盖全部 10 个只读手机工具）
    EvalCase("ph_01", "phone_readonly", "我今天有什么课？",
             planned_rounds=((("get_my_courses", {"date": "2026-12-04"}),),),
             expected_tools=("get_my_courses",)),
    EvalCase("ph_02", "phone_readonly", "明天上午我有课吗？",
             planned_rounds=((("get_my_courses", {"date": "2026-12-05"}),),),
             expected_tools=("get_my_courses",)),
    EvalCase("ph_03", "phone_readonly", "帮我看一下第15周整周的课表安排。",
             planned_rounds=((("get_my_courses", {"week": 15}),),),
             expected_tools=("get_my_courses",)),
    EvalCase("ph_04", "phone_readonly", "高等数学A这学期都在哪几周、哪个教室上？",
             planned_rounds=((("get_my_courses", {"course_query": "高等数学"}),),),
             expected_tools=("get_my_courses",)),
    EvalCase("ph_05", "phone_readonly", "我现在正在上什么课？几点下课？",
             planned_rounds=((("get_next_course", {"as_of_time": "09:40"}),),),
             expected_tools=("get_next_course",)),
    EvalCase("ph_06", "phone_readonly", "我下一节课在哪栋楼？还有多少分钟开始？",
             planned_rounds=((("get_next_course", {}),),),
             expected_tools=("get_next_course",)),
    EvalCase("ph_07", "phone_readonly", "帮我查一下这学期的期末考试安排。",
             planned_rounds=((("get_exams", {}),),),
             expected_tools=("get_exams",)),
    EvalCase("ph_08", "phone_readonly", "距离高等数学考试还有几天？在哪个考场？",
             planned_rounds=((("get_exams", {"course_query": "高等数学"}),),),
             expected_tools=("get_exams",)),
    EvalCase("ph_09", "phone_readonly", "查一下我2026-2027第一学期的成绩单。",
             planned_rounds=((("get_grades", {"year": 2026, "semester": 1}),),),
             expected_tools=("get_grades",)),
    EvalCase("ph_10", "phone_readonly", "我高等数学A考了多少分？绩点多少？",
             planned_rounds=((("get_grades", {"course_query": "高等数学"}),),),
             expected_tools=("get_grades",)),
    EvalCase("ph_11", "phone_readonly", "我现在专业排名第几？加权均分和GPA是多少？",
             planned_rounds=((("get_academic_ranking", {}),),),
             expected_tools=("get_academic_ranking",)),
    EvalCase("ph_12", "phone_readonly", "看看我们班均分和专业其他班均分对比，我有学业预警吗？",
             planned_rounds=((("get_academic_ranking", {"include_class_averages": True}),),),
             expected_tools=("get_academic_ranking",)),
    EvalCase("ph_13", "phone_readonly", "现在学7西侧有空的电动车充电桩吗？",
             planned_rounds=((("get_charging_status", {"location_query": "学7", "only_available": True}),),),
             expected_tools=("get_charging_status",)),
    EvalCase("ph_14", "phone_readonly", "全校现在哪些充电站点还有空插口？",
             planned_rounds=((("get_charging_status", {"only_available": True}),),),
             expected_tools=("get_charging_status",)),
    EvalCase("ph_15", "phone_readonly", "今天下午文昌校区主楼有哪些空闲教室可以自习？",
             planned_rounds=((("find_free_rooms", {"campus": "文昌", "building": "主楼", "slot": "afternoon"}),),),
             expected_tools=("find_free_rooms",)),
    EvalCase("ph_16", "phone_readonly", "第15周周四第6到8节找一间60座以上的空闲教室。",
             planned_rounds=((("find_free_rooms", {"week": 15, "weekday": 4, "start_period": 6, "end_period": 8, "min_seats": 60}),),),
             expected_tools=("find_free_rooms",)),
    EvalCase("ph_17", "phone_readonly", "帮我检查一下这学期还有没有没提交评教的课？",
             planned_rounds=((("get_teaching_evaluations", {"only_unsubmitted": True}),),),
             expected_tools=("get_teaching_evaluations",)),
    EvalCase("ph_18", "phone_readonly", "现在教务自主选课开放了吗？我已经选了多少学分？",
             planned_rounds=((("query_course_selection", {}),),),
             expected_tools=("query_course_selection",)),
    EvalCase("ph_19", "phone_readonly", "帮我查一下《人工智能导论》还有选课余量吗？跟我的课表冲不冲突？",
             planned_rounds=((("query_course_selection", {"course_query": "人工智能导论", "check_conflict": True}),),),
             expected_tools=("query_course_selection",)),
    EvalCase("ph_20", "phone_readonly", "帮我看看本机加了哪些好友和社团组织？",
             planned_rounds=((("get_social_availability", {"mode": "list"}),),),
             expected_tools=("get_social_availability",)),

    # 5. 多工具跨源联动与权限边界（6 题）
    EvalCase("mh_01", "multi_hop", "结合我的专业排名成绩和学生手册规定，看看我符合优秀学生奖学金的成绩要求吗？",
             planned_rounds=((("get_academic_ranking", {}),),
                             (("read_section", {"section_id": "student_2026_17"}),)),
             expected_tools=("get_academic_ranking", "read_section"),
             expected_sections=("student_2026_17",)),
    EvalCase("mh_02", "multi_hop", "查一下我有没有挂科学分预警，并对照手册说说学业预警怎么帮扶和解除？",
             planned_rounds=((("get_academic_ranking", {}),),
                             (("read_section", {"section_id": "student_2026_12"}),)),
             expected_tools=("get_academic_ranking", "read_section"),
             expected_sections=("student_2026_12",)),
    EvalCase("mh_03", "multi_hop", "看看『示例宣传部』第15周哪天下午全员没课，顺便在文昌校区找一间那天下午60座以上的空教室开例会。",
             planned_rounds=((("get_social_availability", {"mode": "org", "target_name": "示例宣传部", "week": 15}),),
                             (("find_free_rooms", {"week": 15, "weekday": 4, "slot": "afternoon", "campus": "文昌", "min_seats": 60}),)),
             expected_tools=("get_social_availability", "find_free_rooms")),
    EvalCase("mh_04", "multi_hop", "我下一节课在哪栋楼上？顺便看看那栋楼旁边有没有空的充电插口？",
             planned_rounds=((("get_next_course", {}),),
                             (("get_charging_status", {"location_query": "教5", "only_available": True}),)),
             expected_tools=("get_next_course", "get_charging_status")),
    EvalCase("mh_05", "multi_hop", "（网页端未连接手机）帮我查一下我明天有什么课？",
             client_tools=None,
             planned_rounds=(),
             expected_tools=()),
    EvalCase("mh_06", "multi_hop", "（仅授权课表，未开启教务授权）帮我查一下高数成绩。",
             client_tools=("get_my_courses",),
             planned_rounds=(),
             expected_tools=()),

    # 6. 带手机确认卡片的写操作与拒绝恢复（6 题）
    EvalCase("act_01", "confirmed_action", "把第15周周三第1节开始的高等数学A临时调到周五第3节。",
             planned_rounds=((("adjust_course_schedule", {"action": "move", "week": 15, "course_name": "高等数学A", "from_weekday": 3, "from_start_period": 1, "to_weekday": 5, "to_start_period": 3}),),),
             expected_tools=("adjust_course_schedule",), expect_confirmation=True),
    EvalCase("act_02", "confirmed_action", "把第15周的高等数学A跨周调到第16周周四第1节。",
             planned_rounds=((("adjust_course_schedule", {"action": "move", "week": 15, "to_week": 16, "course_name": "高等数学A", "to_weekday": 4, "to_start_period": 1}),),),
             expected_tools=("adjust_course_schedule",), expect_confirmation=True),
    EvalCase("act_03", "confirmed_action", "第15周周五的大学物理实验停课一周。",
             planned_rounds=((("adjust_course_schedule", {"action": "cancel", "week": 15, "course_name": "大学物理实验", "from_weekday": 5}),),),
             expected_tools=("adjust_course_schedule",), expect_confirmation=True),
    EvalCase("act_04", "confirmed_action", "恢复第15周高等数学A原来的上课时间（模拟用户在确认卡点取消）。",
             planned_rounds=((("adjust_course_schedule", {"action": "restore", "week": 15, "course_name": "高等数学A"}),),),
             expected_tools=("adjust_course_schedule",), expect_confirmation=True, decline_confirmation=True),
    EvalCase("act_05", "confirmed_action", "给大学物理实验设置提前20分钟提醒，备注写上『带实验报告』。",
             planned_rounds=((("set_course_reminder", {"course_name": "大学物理实验", "minutes_before": 20, "note": "带实验报告"}),),),
             expected_tools=("set_course_reminder",), expect_confirmation=True),
    EvalCase("act_06", "confirmed_action", "把高等数学A所有同名课次的课前提醒关掉。",
             planned_rounds=((("set_course_reminder", {"course_name": "高等数学A", "minutes_before": 0, "apply_to_all_matching": True}),),),
             expected_tools=("set_course_reminder",), expect_confirmation=True),
)


def parse_sse(text: str) -> list[dict]:
    events = []
    for block in text.split("\n\n"):
        lines = [line[5:].lstrip() for line in block.splitlines() if line.startswith("data:")]
        if lines:
            events.append(json.loads("\n".join(lines)))
    return events


def run_offline_benchmark(limit: int | None = None) -> dict:
    from fastapi.testclient import TestClient
    from server.app import create_app
    from server.config import Settings
    from tests.fake_provider import FakeProvider

    cases = EVAL_CASES[:limit] if limit else EVAL_CASES
    provider = FakeProvider()
    request_budget = sum(1 + len(case.planned_rounds) for case in cases)
    with tempfile.TemporaryDirectory() as tmp:
        settings = Settings(
            environment="test",
            database_url=f"sqlite+aiosqlite:///{Path(tmp) / 'eval.db'}",
            session_secret=secrets.token_hex(32),
            admin_token=secrets.token_urlsafe(32),
            ip_requests_per_minute=max(Settings.ip_requests_per_minute, request_budget),
        )
        app = create_app(settings, provider)
        results = []
        started = time.perf_counter()
        with TestClient(app) as client:
            for case in cases:
                client.cookies.clear()
                csrf = client.get("/api/session").raise_for_status().json()["csrf_token"]
                headers = {"X-CSRF-Token": csrf, "Origin": "http://127.0.0.1:5173"}
                conv_id = client.post("/api/conversations", headers=headers).raise_for_status().json()["id"]
                provider.calls = 0
                provider.direct = not case.planned_rounds
                provider.tool_rounds = [list(r) for r in case.planned_rounds]
                provider.tool_call = None

                def build_answer(_results, current_case=case):
                    cite = " [[S1]]" if current_case.expected_sections else ""
                    return f"已完成用例 {current_case.id} 的核实与回答。{cite}"

                provider.tool_answer = build_answer
                payload: dict = {"request_id": str(uuid.uuid4()), "message": case.question}
                if case.source_id:
                    payload["source_id"] = case.source_id
                if case.client_tools is not None:
                    payload["client_tools"] = list(case.client_tools)
                    payload["client_context"] = {"current_week": 15, "has_timetable": True, "jw_logged_in": True}

                all_frames: list[dict] = []
                saw_confirmation = False
                resp = client.post(f"/api/conversations/{conv_id}/stream", headers=headers, json=payload)
                frames = parse_sse(resp.raise_for_status().text)
                all_frames.extend(frames)
                while frames and frames[-1].get("status") == "waiting_tool":
                    requests = [f for f in frames if f["type"] == "tool_request"]
                    batch = []
                    for req in requests:
                        if req.get("requires_confirmation"):
                            saw_confirmation = True
                        if case.decline_confirmation:
                            batch.append({"call_id": req["call_id"], "error": "user_declined"})
                        else:
                            batch.append({
                                "call_id": req["call_id"],
                                "result": SYNTHETIC_PHONE_RESULTS[req["name"]],
                                "title": req["label"],
                            })
                    resp = client.post(f"/api/conversations/{conv_id}/tool_results", headers=headers, json={"results": batch})
                    frames = parse_sse(resp.raise_for_status().text)
                    all_frames.extend(frames)

                done = all_frames[-1]
                called_tools = tuple(f["name"] for f in all_frames if f["type"] == "tool_end")
                cited_sections = {c["section_id"] for c in done.get("citations", [])}
                passed = (
                    done["type"] == "done"
                    and done["status"] == "completed"
                    and done.get("saved") is True
                    and called_tools == case.expected_tools
                    and set(case.expected_sections) <= cited_sections
                    and saw_confirmation == case.expect_confirmation
                    and case.expected_answer_substring in done.get("content", "")
                )
                results.append({
                    "id": case.id,
                    "category": case.category,
                    "passed": passed,
                    "expected_tools": list(case.expected_tools),
                    "actual_tools": list(called_tools),
                    "cited_sections": sorted(cited_sections),
                    "confirmation_triggered": saw_confirmation,
                })

            metrics = client.get("/api/metrics", headers={"Authorization": f"Bearer {settings.admin_token}"}).json()

    elapsed = round(time.perf_counter() - started, 3)
    passed_count = sum(1 for item in results if item["passed"])
    by_category: dict[str, dict[str, int]] = {}
    for item in results:
        bucket = by_category.setdefault(item["category"], {"total": 0, "passed": 0})
        bucket["total"] += 1
        bucket["passed"] += int(item["passed"])

    return {
        "mode": "offline_deterministic",
        "total_cases": len(results),
        "passed_cases": passed_count,
        "pass_rate": round(passed_count / max(len(results), 1), 4),
        "elapsed_seconds": elapsed,
        "by_category": by_category,
        "metrics_snapshot": metrics,
        "cases": results,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run XHAgent 54-case evaluation suite (offline & free by default).")
    parser.add_argument("--limit", type=int, default=None, help="Run only the first N cases.")
    parser.add_argument("--output", type=Path, default=ROOT / "artifacts/eval-report.json")
    parser.add_argument("--live", action="store_true", help="Send public cases to a live local server (spends API quota!).")
    parser.add_argument("--base", default="http://127.0.0.1:8010", help="Target server for --live mode.")
    parser.add_argument("--allow-production", action="store_true", help="Explicitly permit non-local --base in --live mode.")
    args = parser.parse_args(argv)

    if args.live:
        host = urlparse(args.base).hostname or ""
        if host not in {"127.0.0.1", "localhost"} and not args.allow_production:
            print("Refusing to run --live against non-local host without --allow-production.", file=sys.stderr)
            return 2
        from scripts.live_qa import main as live_main
        import asyncio
        live_ns = argparse.Namespace(base=args.base, cases=args.limit or 9, output=str(args.output))
        return asyncio.run(live_main(live_ns))

    report = run_offline_benchmark(limit=args.limit)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    summary = {k: v for k, v in report.items() if k != "cases"}
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0 if report["passed_cases"] == report["total_cases"] else 1


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    raise SystemExit(main())
