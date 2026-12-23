"""Schemas for tools executed by 徐小助 on the user's phone."""
from server.tools.registry import ToolRegistry, ToolSpec


def _integer(minimum: int, maximum: int) -> dict:
    return {"type": "integer", "minimum": minimum, "maximum": maximum}


def _string(maximum: int) -> dict:
    return {"type": "string", "maxLength": maximum}


def _choice(*values: str) -> dict:
    return {"type": "string", "enum": list(values)}


def _client(name: str, label: str, description: str, properties: dict, *,
            required: tuple[str, ...] = (), confirmation: bool = False) -> ToolSpec:
    schema = {"type": "object", "additionalProperties": False, "properties": properties}
    if required:
        schema["required"] = list(required)
    return ToolSpec(name, description, schema, label, location="client",
                    requires_confirmation=confirmation, timeout=120.0 if confirmation else 10.0)


DATE = {"type": "string", "format": "date", "description": "日期，格式 YYYY-MM-DD。"}
TIME = {"type": "string", "pattern": r"^(?:[01][0-9]|2[0-3]):[0-5][0-9]$", "minLength": 5, "maxLength": 5,
        "description": "24 小时制 HH:MM。省略时由手机使用当前时刻。"}
WEEK = {**_integer(1, 30), "description": "校历周次，从第 1 周起。"}
WEEKDAY = {**_integer(1, 7), "description": "星期一到星期日依次为 1 到 7。"}
PERIOD = _integer(1, 15)
SEMESTER = {**_integer(1, 2), "description": "学期，1 为第一学期，2 为第二学期。"}
COURSE_QUERY = {**_string(60), "description": "课程名关键词。"}
COURSE_NAME = {**_string(80), "minLength": 1, "description": "要操作的课程名称。"}
BOOL = {"type": "boolean"}


CLIENT_SPECS = (
    _client("get_my_courses", "查询课表",
            "用户问本人某天、某周或某门课的课表时使用。返回已应用临时调课、停课的个人课表和当前校历周次。"
            "不用于考试安排、空闲教室或他人课表。",
            {"date": DATE, "week": WEEK, "weekday": WEEKDAY, "course_query": COURSE_QUERY}),
    _client("get_next_course", "查询下节课",
            "用户问现在是否正在上课、几点下课或今天下一节课时使用。返回上课状态、下节课时间和教室、剩余分钟数。"
            "不用于查整周课表或考试。",
            {"as_of_time": TIME}),
    _client("get_exams", "查询考试安排",
            "用户问本人教务考试安排或考试倒计时时使用。返回考试时间、地点、座位和倒计时。不用于查课程成绩或普通上课时间。",
            {"year": {"type": "integer", "description": "学年起始年份，例如 2026。"},
             "semester": SEMESTER, "course_query": COURSE_QUERY, "include_finished": {**BOOL, "default": False}}),
    _client("get_grades", "查询成绩绩点",
            "用户问本人各学期成绩、已修学分或课程绩点时使用。返回课程成绩、学分和绩点明细。专业排名用 get_academic_ranking。",
            {"year": _integer(1900, 2200), "semester": SEMESTER, "course_query": COURSE_QUERY}),
    _client("get_academic_ranking", "查询专业排名与预警",
            "用户问本人专业或班级排名、学业风险，或想对照评奖条件时使用。返回加权平均分、GPA、班级和专业排名、"
            "均分对比及挂科学分和预警等级。不用于查单门成绩或代替学校的奖学金认定。",
            {"include_class_averages": BOOL}),
    _client("get_charging_status", "查询充电桩空闲",
            "用户问徐海学院、矿大或文昌家属区哪里有空闲充电插口时使用。返回地点和实时空闲插口数量。"
            "不用于预约、启动充电或查询费用。",
            {"location_query": {**_string(40), "description": "地点关键词，例如学7、文昌篮球场、教5。"},
             "only_available": BOOL}),
    _client("find_free_rooms", "查询空闲教室",
            "用户想找指定日期或节次可用的校园教室时使用。返回符合时段、校区、教学楼和座位数等条件的教室。"
            "不用于查个人课程地点或预约教室。",
            {"date": DATE, "week": WEEK, "weekday": WEEKDAY,
             "slot": _choice("now", "morning", "afternoon", "evening", "full_day"),
             "start_period": PERIOD, "end_period": PERIOD,
             "campus": {**_string(20), "description": "校区，例如文昌。"}, "building": _string(30),
             "min_seats": _integer(0, 500), "limit": _integer(1, 30)}),
    _client("get_teaching_evaluations", "检查评教状态",
            "用户问本学期评教是否完成时使用。返回评价进度、待评课程和教师。只读查询，不代填或代交问卷。",
            {"only_unsubmitted": {**BOOL, "default": True}}),
    _client("query_course_selection", "查询选课与余量",
            "用户问自主选课是否开放、已选课程与学分，或某门课的余量时使用。返回选课状态、教学班余量及与个人课表的时间冲突。"
            "只读查询，不代提交选课。",
            {"course_query": COURSE_QUERY, "check_conflict": {**BOOL, "default": True}}),
    _client("get_social_availability", "查询好友与组织空闲",
            "用户问本机已添加好友是否有空，或指定社团、组织何时可开会时使用。返回好友空闲或指定周每天上午、下午的全员无课时段。"
            "不用于查询陌生人的课表，也不直接安排活动。",
            {"mode": {**_choice("list", "friend", "org"), "description": "列出可选对象、查好友或查组织。"},
             "target_name": {**_string(40), "description": "好友姓名或组织名称。"}, "date": DATE, "week": WEEK}),
    _client("adjust_course_schedule", "临时调课或停课",
            "用户明确请求在本机课表临时调课、单周停课或恢复原课程时使用。"
            "move 可单周或跨周，cancel 为单周停课，restore 恢复原位置。手机确认后才生效，返回执行结果或拒绝原因。"
            "不用于改动学校教务系统或永久课程安排。",
            {"action": _choice("move", "cancel", "restore"), "week": WEEK, "course_name": COURSE_NAME,
             "from_weekday": WEEKDAY, "from_start_period": PERIOD, "to_week": WEEK,
             "to_weekday": WEEKDAY, "to_start_period": PERIOD},
            required=("action", "week", "course_name"), confirmation=True),
    _client("set_course_reminder", "设置课程提醒",
            "用户明确请求设置某门课的提醒提前量或备注时使用。手机确认后才保存，返回更新结果或拒绝原因。"
            "不用于调课或为课程外的事项设置提醒。",
            {"course_name": COURSE_NAME, "weekday": WEEKDAY, "start_period": PERIOD,
             "minutes_before": {**_integer(0, 120), "description": "课前提前分钟数，0 表示关闭该课程提醒。"},
             "note": {**_string(80), "description": "自定义备注，例如带实验报告。"}, "apply_to_all_matching": BOOL},
            required=("course_name",), confirmation=True),
)


def register_client_tools(registry: ToolRegistry) -> None:
    for spec in CLIENT_SPECS:
        registry.register(spec)
