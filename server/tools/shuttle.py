"""Query the date-bounded campus shuttle table."""
from __future__ import annotations

import re
from datetime import date, datetime, timedelta, timezone

from server.tools.registry import ToolContext, ToolRequestError, ToolSpec

CST = timezone(timedelta(hours=8))
SHUTTLE_SOURCE = "shuttle_20260907"
DESTINATIONS = {"文昌": "大学路", "大学路": "文昌"}
DEPARTURE_FIELDS = ("departure_time", "origin", "destination", "vehicles")


def _target_date(as_of: str | None, today: date) -> date:
    if as_of is None:
        return today
    try:
        target = date.fromisoformat(as_of)
    except ValueError:
        target = None
    if target is None or target.isoformat() != as_of:
        raise ToolRequestError("查询日期必须是有效的 YYYY-MM-DD 日期。")
    return target


def next_shuttle(context: ToolContext, /, *, origin: str | None = None, day_type: str | None = None,
                 after_time: str | None = None, as_of: str | None = None, limit: int = 5) -> dict:
    store = context.store
    if SHUTTLE_SOURCE not in store.allowed or context.source_id not in (None, SHUTTLE_SOURCE):
        return {"error": "out_of_scope", "message": "当前选择的资料范围不包含班车运行表。"}
    if origin is not None:
        origin = origin.strip().removesuffix("校区")
        if origin not in DESTINATIONS:
            raise ToolRequestError("出发校区仅支持文昌与大学路。")

    now = datetime.now(CST)
    target = _target_date(as_of, now.date())
    automatic_day_type = day_type is None
    if automatic_day_type:
        day_type = "weekday" if target.weekday() < 5 else "weekend"
    if after_time is None:
        after_time = now.strftime("%H:%M") if target == now.date() else "00:00"
    elif re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", after_time) is None:
        raise ToolRequestError("发车起查时间必须是 24 小时制 HH:MM。")

    try:
        rows = [row for row in store.load_shuttle() if row["source_id"] == SHUTTLE_SOURCE]
    except OSError:
        return {"error": "knowledge_unavailable", "message": "班车运行表文件缺失或构建未完成。"}
    if not rows:
        return {"error": "knowledge_unavailable", "message": "班车运行表没有可用班次。"}
    start, end = rows[0]["effective_from"], rows[0]["effective_until"]
    target_date = target.isoformat()
    date_status = "in_range"
    warning = None
    if target_date > end:
        date_status = "expired"
        warning = f"班车表有效期为 {start} 至 {end}，在查询日期已过期。以下时刻仅作历史参考，实际发车请以学校最新通知为准。"
    elif target_date < start:
        date_status = "not_yet_effective"
        warning = f"班车表有效期为 {start} 至 {end}，查询日期早于生效日。以下时刻仅作历史参考，实际发车请以学校最新通知为准。"

    table_day_type = "weekend_or_holiday" if day_type == "weekend" else day_type
    day_rows = sorted(
        (row for row in rows if row["day_type"] == table_day_type and (origin is None or row["origin"] == origin)),
        key=lambda row: row["departure_time"],
    )
    upcoming = [row for row in day_rows if row["departure_time"] >= after_time]
    day_label = "工作日" if day_type == "weekday" else "周末"
    day_basis = "按查询日期推算" if automatic_day_type else "按指定班次类型"
    result = {
        "title": f"{origin} → {DESTINATIONS[origin]} 班车时刻" if origin else "校区班车时刻表",
        "as_of": target_date,
        "after_time": after_time,
        "day_type": day_type,
        "day_type_note": f"{day_basis}，使用{day_label}时刻。法定节假日及调休以学校通知为准。",
        "date_status": date_status,
        "effective_from": start,
        "effective_until": end,
        "departures": [{**{field: row[field] for field in DEPARTURE_FIELDS}, "day_type": day_type}
                       for row in upcoming[:limit]],
        "total_upcoming": len(upcoming),
        "first_departure": day_rows[0]["departure_time"] if day_rows else None,
        "last_departure": day_rows[-1]["departure_time"] if day_rows else None,
    }
    if warning:
        result["warning"] = warning
    return result


SHUTTLE_SPEC = ToolSpec(
    name="next_shuttle",
    description="查询文昌与大学路校区之间的班车发车时刻，用于校区班车时间和方向问题。"
                "不用于校外交通、乘车资格或临时调度。返回指定日期和方向的首末班、接下来班次及资料有效期，"
                "读到过期警告时只能把班次作为历史参考。",
    input_schema={"type": "object", "additionalProperties": False, "properties": {
        "origin": {"type": "string", "description": "文昌或大学路，可带校区后缀。不填查双向。"},
        "day_type": {"type": "string", "enum": ["weekday", "weekend"], "description": "工作日或周末。不填按查询日期推算。"},
        "after_time": {"type": "string", "description": "24 小时制 HH:MM，包含该时刻。查今天默认当前时间，其他日期默认 00:00。"},
        "as_of": {"type": "string", "description": "查询日期 YYYY-MM-DD，不填按中国标准时间今天。"},
        "limit": {"type": "integer", "minimum": 1, "maximum": 20, "description": "最多返回几班，默认 5 班。"},
    }},
    label="查询班车",
    handler=next_shuttle,
)
