package com.dshaness.coursetable.jw


/** 教学班的一段上课时间：星期几、第几节到第几节、哪些周（空 = 学校没写周次，按每周算）。 */
data class JwSelectionSlot(val weekday: Int, val start: Int, val end: Int, val weeks: List<Int>, val weeksText: String) {
    val label: String
        get() = buildString {
            append(WEEKDAYS[weekday - 1]).append(' ')
            append(if (start == end) "$start" else "$start–$end").append("节")
            if (weeksText.isNotBlank()) append(" · ").append(weeksText)
        }

    fun clashes(other: JwSelectionSlot): Boolean =
        weekday == other.weekday && start <= other.end && other.start <= end &&
            (weeks.isEmpty() || other.weeks.isEmpty() || weeks.any { it in other.weeks })

    private companion object {
        val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    }
}

/** 和别的课撞上的一处：对方课名 + 撞在哪一段。 */
data class JwSelectionClash(val name: String, val slot: JwSelectionSlot) {
    val message: String get() = "和《$name》${slot.label.substringBefore(" · ")}冲突"
}

/**
 * 正方「上课时间」文字（sksj）的解析：`星期三第9-10节{1-8周}`，多段用 `;`、`<br/>` 或直接相连。
 * 只要有一段认不出就整体返回 null —— 宁可显示学校原文、不判断冲突，也不报「不冲突」。
 */
object JwSelectionSchedule {
    private val SEGMENT = Regex("""星期([一二三四五六日天])\s*第\s*(\d{1,2})\s*(?:[-–~至]\s*(\d{1,2}))?\s*节\s*(?:\{([^}]*)\})?""")
    private val SEPARATORS = Regex("""[\s;；,，、]|<br\s*/?>""")
    private const val DAYS = "一二三四五六日"

    fun parse(raw: String): List<JwSelectionSlot>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val slots = mutableListOf<JwSelectionSlot>()
        for (m in SEGMENT.findAll(text)) {
            val day = DAYS.indexOf(m.groupValues[1].replace("天", "日")) + 1
            val a = m.groupValues[2].toInt()
            val b = m.groupValues[3].toIntOrNull() ?: a
            val (weeks, label) = weekSpec(m.groupValues[4]) ?: return null
            slots += JwSelectionSlot(day, minOf(a, b), maxOf(a, b), weeks, label)
        }
        if (slots.isEmpty()) return null
        // 匹配之外只能剩分隔符，否则说明格式没认全（例如「第1-2节」前面多了校区说明）
        if (SEGMENT.replace(text, "").replace(SEPARATORS, "").isNotEmpty()) return null
        return slots
    }

    /** 人能读的时间：`周三 9–10节 · 1–8周`；认不出就原样返回学校的文字。 */
    fun label(raw: String): String = parse(raw)?.joinToString("；") { it.label } ?: raw.trim()

    fun clashes(target: List<JwSelectionSlot>?, others: List<Pair<String, List<JwSelectionSlot>?>>): List<JwSelectionClash> {
        if (target == null) return emptyList()
        return others.mapNotNull { (name, slots) ->
            slots ?: return@mapNotNull null
            target.firstNotNullOfOrNull { mine -> slots.firstOrNull { mine.clashes(it) }?.let { JwSelectionClash(name, mine) } }
        }
    }

    /**
     * 花括号里的周次。学校有的写「周」有的不写：`1-16周` `1-8` `1-15周(单)` `2-16(双)` `1-4周,6-9周` `1-16(1-16)`。
     * 返回（周次集合, 统一写法的标签）；空 = 学校没写周次、按每周算；有片段认不出返回 null（整段不判断冲突）。
     */
    private fun weekSpec(raw: String): Pair<List<Int>, String>? {
        val text = raw.replace(Regex("""\s+"""), "").replace('（', '(').replace('）', ')').replace('–', '-').replace('~', '-')
        if (text.isEmpty()) return emptyList<Int>() to ""
        val weeks = mutableSetOf<Int>()
        val labels = mutableListOf<String>()
        for (token in text.split(',', '，')) {
            if (token.isEmpty()) continue
            val m = WEEK_TOKEN.matchEntire(token) ?: return null
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toIntOrNull() ?: a
            val range = minOf(a, b)..maxOf(a, b)
            val tag = m.groupValues[3]
            val span = if (a == b) "$a" else "${range.first}–${range.last}"
            when {
                tag == "单" -> { range.filterTo(weeks) { it % 2 == 1 }; labels += "${span}周（单）" }
                tag == "双" -> { range.filterTo(weeks) { it % 2 == 0 }; labels += "${span}周（双）" }
                tag.isNotEmpty() -> {
                    // 「1-16(1-16)」：括号里是实际上课周
                    val (x, y) = tag.split('-').map(String::toInt)
                    weeks.addAll(minOf(x, y)..maxOf(x, y)); labels += "${span}周"
                }
                else -> { weeks.addAll(range); labels += "${span}周" }
            }
        }
        return weeks.sorted() to labels.joinToString("，")
    }

    private val WEEK_TOKEN = Regex("""第?(\d{1,2})(?:-(\d{1,2}))?周?(?:\((单|双|\d{1,2}-\d{1,2})\))?周?""")
}
