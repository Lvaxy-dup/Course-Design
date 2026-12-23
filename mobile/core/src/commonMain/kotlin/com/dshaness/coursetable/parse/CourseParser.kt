package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course

/**
 * 把版面化的文字还原成课程。
 *
 * 全是纯函数、不碰 Android API —— 解析规则是这个项目里最容易出错、
 * 又最需要反复回归的部分，必须能脱离设备直接跑单元测试。
 */
object CourseParser {

    private val WEEKDAY_NAMES = listOf(
        "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日",
    )

    /** 「(3-5节)」「（1节）」 */
    private val PERIOD_RANGE = Regex("""[（(]\s*(\d{1,2})\s*[-–~至]\s*(\d{1,2})\s*节\s*[)）]""")
    private val PERIOD_SINGLE = Regex("""[（(]\s*(\d{1,2})\s*节\s*[)）]""")

    /** 一次扫完 "1-16周" 和 "第13周"，避免 "1-16周" 里的 16 被当成单独一周。 */
    private val WEEK_SCAN = Regex(
        """(\d{1,2})\s*[-–~至]\s*(\d{1,2})\s*周|(?:第)?\s*(\d{1,2})\s*周""",
    )

    private val CATEGORY_MAP = mapOf(
        '★' to "讲课",
        '☆' to "讲课",
        '○' to "实验",
        '●' to "实践",
        '◇' to "上机",
        '◆' to "讨论",
    )

    // ---------------------------------------------------------------- 周次

    /**
     * 解析周次文本，支持：
     * `1-16周`、`第13周`、`1-3周,6-9周`、`1-16周(单)`、`1-16周（双）`、`1,3,5周`。
     * 解析不出任何周次时返回空列表（语义是「每周都上」）。
     */
    fun parseWeeks(text: String): List<Int> {
        val weeks = mutableSetOf<Int>()
        for (match in WEEK_SCAN.findAll(text)) {
            // 单双周标记跟在「周」后面，如 "1-16周(单)"
            val tail = text.substring(match.range.last + 1).take(4)
            val oddOnly = tail.contains('单')
            val evenOnly = tail.contains('双')

            val rangeStart = match.groupValues[1]
            val single = match.groupValues[3]
            if (rangeStart.isNotEmpty()) {
                val a = rangeStart.toInt()
                val b = match.groupValues[2].toInt()
                for (w in minOf(a, b)..maxOf(a, b)) {
                    if (oddOnly && w % 2 == 0) continue
                    if (evenOnly && w % 2 == 1) continue
                    weeks += w
                }
            } else if (single.isNotEmpty()) {
                weeks += single.toInt()
            }
        }
        return weeks.sorted()
    }

    // ------------------------------------------------------------ 表格结构

    /**
     * 用「星期一…星期日」表头文字定位 7 列。
     *
     * 表头是居中的，所以用中心点而不是左边界来算列的位置。
     * 中间几列用相邻表头中心的中线当边界；最左/最右一列向外各留半个列宽——
     * 不能直接顶到页面边缘，否则左侧那一栏「1-2节」的节次标签会被算进星期一里。
     *
     * 注意这里不按页面宽度裁剪：教务系统的导出件经常把表格排得比 PDF 声明的纸张还宽
     * （真实样本里 MediaBox 是 A4 的 595pt，内容却排到 825pt），
     * 一旦裁剪，最后两列会被压成零宽，周六周日的课就全丢了。
     */
    fun detectWeekdayColumns(items: List<TextItem>): List<TableColumn>? {
        val headers = mutableListOf<Pair<Int, TextItem>>()
        for (item in items) {
            val text = item.text.replace(" ", "")
            val weekday = WEEKDAY_NAMES.indexOfFirst { text.contains(it) }
            if (weekday >= 0) headers += (weekday + 1) to item
        }
        if (headers.size < 5) return null

        // 同一个星期几可能被 PDF 拆成多段文字，取最靠左的那段作为定位锚点
        val anchors = headers
            .groupBy { it.first }
            .mapValues { (_, v) -> v.minBy { it.second.x } }
            .toList()
            .sortedBy { it.first }
            .toMap()
        if (anchors.size < 5) return null

        val centers = anchors.map { (weekday, item) -> weekday to item.second.centerX }
        val gaps = centers.zipWithNext { a, b -> b.second - a.second }.filter { it > 0f }
        // 表头间距的平均值就是列宽；只有一个表头时退回一个经验值
        val halfWidth = (gaps.average().toFloat().takeIf { it > 0f } ?: 120f) / 2f

        return centers.mapIndexed { i, (weekday, center) ->
            val left = when {
                i > 0 -> (centers[i - 1].second + center) / 2f
                else -> center - halfWidth
            }
            val right = when {
                i < centers.size - 1 -> (centers[i + 1].second + center) / 2f
                else -> center + halfWidth
            }
            TableColumn(weekday = weekday, left = left, right = right)
        }
    }

    // ------------------------------------------------------ 模式 A：明细块

    /**
     * 解析「课程名 + (x-y节)字段串」这种明细块，是正方 / 强智导出件的常见格式：
     *
     * ```
     * 操作系统★
     * (3-5节)7-9周/校区:文昌校区/场地:主楼-513/教师:教师22/学分:3.0
     * ```
     *
     * 做法：用一个正则找出所有 `(x-y节)` 标记，每个标记到下一个标记之间的内容就是
     * 这个格子的字段串；标记之前最后一个非空行就是课程名。
     */
    fun parseDetailBlocks(text: String, weekday: Int): List<Course> {
        val matches = mutableListOf<Pair<IntRange, Triple<Int, Int, Boolean>>>()
        // 先收集「范围形态」，再补上「单节形态」里没被范围覆盖的部分
        for (m in PERIOD_RANGE.findAll(text)) {
            matches += m.range to Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), true)
        }
        for (m in PERIOD_SINGLE.findAll(text)) {
            if (matches.any { it.first.first <= m.range.first && m.range.last <= it.first.last }) continue
            val p = m.groupValues[1].toInt()
            matches += m.range to Triple(p, p, false)
        }
        if (matches.isEmpty()) return emptyList()
        matches.sortBy { it.first.first }

        val blocks = mutableListOf<Course>()
        var carriedName = ""
        for ((index, entry) in matches.withIndex()) {
            val (range, period) = entry
            val end = if (index == matches.size - 1) text.length else matches[index + 1].first.first
            val region = text.substring(range.last + 1, end)
            val isLast = index == matches.size - 1
            // 两条 (x-y节) 之间夹着：本块的字段串 + 下一块的课程名。
            // 不把后面那个名字切掉的话，它会漏进本块的备注里。
            val (body, nextName) = if (isLast) region.trim() to "" else splitFieldBlock(region)
            val rawName = if (index == 0) {
                // 第一个块：标记之前的最后一行就是课程名。
                // 页眉里的标题、姓名学号也可能落在这一列里，所以只取最后一行。
                lastLine(text.substring(0, range.first))
            } else {
                carriedName
            }
            carriedName = nextName
            blocks += buildCourse(
                name = stripCategorySymbols(tight(rawName)),
                category = extractCategory(rawName),
                body = body,
                weekday = weekday,
                startPeriod = period.first,
                endPeriod = period.second,
            )
        }
        return blocks.filter { it.name.isNotBlank() }
    }

    /** 标记之前最后一个非空行。 */
    private fun lastLine(before: String): String {
        val line = before.lines().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
        // 上一块的字段串可能和课程名挤在同一行，按最后一个 '/' 再切一刀
        return line.substringAfterLast('/').trim()
    }

    /**
     * 把「一块的字段串 + 下一块的课程名」拆开。
     *
     * 末尾那些不含冒号的行就是下一块的课程名（`教师:xxx` 这类字段都带冒号）；
     * 课程名换行时会被拆成好几行，这里拼回去。
     */
    private fun splitFieldBlock(region: String): Pair<String, String> {
        val lines = region.lines()
        val lastFieldLine = lines.indexOfLast { it.contains(':') || it.contains('：') }
        val nameStart = if (lastFieldLine >= 0) lastFieldLine + 1 else (lines.size - 1).coerceAtLeast(0)
        val body = lines.take(nameStart).joinToString("\n").trim()
        val name = tight(lines.drop(nameStart).joinToString(""))
        return body to name
    }

    /**
     * 去掉所有空白。
     *
     * PDF 里的文字是按行排的，窄格子会把「教师:张伟」折成「教师:张」+「伟」两行；
     * 提取出来就变成 "张\n伟"。中文的课程名、教室名里本来也不含空格，
     * 所以在这里统一收紧，下游拿到的就是干净的字符串。
     */
    private fun tight(value: String): String = value.filterNot { it.isWhitespace() }

    /** 末尾的 ★○●◇◆ 是课程类型，不属于课程名。 */
    private fun stripCategorySymbols(name: String): String =
        name.trimEnd { it in CATEGORY_MAP.keys }

    private fun buildCourse(
        name: String,
        category: String,
        body: String,
        weekday: Int,
        startPeriod: Int,
        endPeriod: Int,
    ): Course {
        var location = ""
        var campus = ""
        var teacher = ""
        val extras = mutableListOf<String>()

        for (field in body.split('/', '；', ';')) {
            // 先收紧再匹配：PDF 折行可能把「教师」拆成「教」+「师」，
            // 不收紧的话 token.startsWith("教师") 就匹配不上了。
            val token = tight(field).trimEnd('。')
            if (token.isEmpty()) continue
            when {
                token.startsWith("校区") -> campus = token.substringAfter(':').substringAfter('：')
                token.startsWith("场地") || token.startsWith("教室") ->
                    location = token.substringAfter(':').substringAfter('：')

                token.startsWith("教师") -> teacher = token.substringAfter(':').substringAfter('：')
                token.startsWith("学分") || token.startsWith("教学班") ||
                    token.startsWith("考核") || token.startsWith("备注") ->
                    extras += token
            }
        }

        val weeks = parseWeeks(body)
        return Course(
            name = name,
            teacher = teacher,
            location = listOf(campus, location).filter { it.isNotBlank() }.joinToString(" "),
            weekday = weekday,
            startPeriod = startPeriod.coerceAtLeast(1),
            endPeriod = endPeriod.coerceAtLeast(startPeriod),
            weeks = weeks,
            weeksText = extractWeeksText(body),
            note = (listOf(category) + extras).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }

    /** "7-9周"、"1-16周(单)" 原样取出来，用于详情页回显。 */
    private fun extractWeeksText(body: String): String =
        Regex("""\d{1,2}\s*[-–~至]\s*\d{1,2}\s*周\s*[（(]?[单双]?[)）]?|第?\s*\d{1,2}\s*周""")
            .findAll(body)
            .map { it.value.replace(Regex("""\s+"""), "") }
            .joinToString(",")

    private fun extractCategory(name: String): String =
        name.mapNotNull { CATEGORY_MAP[it] }.distinct().joinToString("/")

    // ------------------------------------------------------ 模式 B：网格表格

    /**
     * 格子里只有「课程名 / 教师 / 周次 / 教室」几行文字时，按列取文字，
     * 再按行锚点（左侧节次标签）切开。
     *
     * @param items 已经过筛的、属于同一列的文字
     * @param rowAnchors 行锚点：从上到下的 (y 中心, 起始节, 结束节)
     */
    fun parseGridColumn(items: List<TextItem>, weekday: Int, rowAnchors: List<RowAnchor>): List<Course> {
        if (rowAnchors.isEmpty()) return emptyList()
        val sorted = items.sortedBy { it.y }
        val buckets = rowAnchors.associateWith { mutableListOf<TextItem>() }
        for (item in sorted) {
            val anchor = rowAnchors.minByOrNull { kotlin.math.abs(it.y - item.centerY) } ?: continue
            buckets.getValue(anchor) += item
        }

        val courses = mutableListOf<Course>()
        for (anchor in rowAnchors) {
            val cellItems = buckets.getValue(anchor).sortedBy { it.y }
            if (cellItems.isEmpty()) continue
            val lines = cellItems.map { it.text.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
        val course = buildFromLines(lines, weekday, anchor) ?: continue
            courses += course
        }
        return courses
    }

    private fun buildFromLines(lines: List<String>, weekday: Int, anchor: RowAnchor): Course? {
        val rawName = tight(lines.first())
        // 首行往往是「1-2节」之类的节次标签本身，跳过
        if (Regex("""^第?\d{1,2}([-–~]\d{1,2})?节$""").matches(rawName)) return null
        // 课程名不会带冒号；带冒号的多半是页脚、图例这类表格外的文字
        if (rawName.contains(':') || rawName.contains('：')) return null

        val weeks = mutableListOf<Int>()
        val weeksText = StringBuilder()
        var teacher = ""
        var location = ""
        for (line in lines.drop(1)) {
            when {
                WEEK_SCAN.containsMatchIn(line) -> {
                    weeks += parseWeeks(line)
                    if (weeksText.isNotEmpty()) weeksText.append(',')
                    weeksText.append(extractWeeksText(line))
                }
                line.contains("教师") || line.contains("老师") ->
                    teacher = tight(line.substringAfter(':').substringAfter('：'))

                line.contains("教室") || line.contains("场地") || line.contains("楼") ->
                    location = tight(line.substringAfter(':').substringAfter('：'))

                teacher.isEmpty() && line.length <= 12 && !line.any { it.isDigit() } -> teacher = tight(line)
                location.isEmpty() -> location = tight(line)
            }
        }

        val category = extractCategory(rawName)
        return Course(
            name = stripCategorySymbols(rawName),
            teacher = teacher,
            location = location,
            weekday = weekday,
            startPeriod = anchor.startPeriod,
            endPeriod = anchor.endPeriod,
            weeks = weeks.distinct().sorted(),
            weeksText = weeksText.toString(),
            note = category,
        )
    }

    /**
     * 找左侧节次标签，作为每一行的锚点：`1`、`第1节`、`1-2节`。
     * 只在表格左边界之外找，避免把课程内容里的数字当成节次。
     */
    fun detectRowAnchors(items: List<TextItem>, tableLeft: Float): List<RowAnchor> {
        val labelRegex = Regex("""^第?\s*(\d{1,2})\s*(?:[-–~]\s*(\d{1,2}))?\s*节?$""")
        val anchors = mutableListOf<RowAnchor>()
        for (item in items) {
            if (item.centerX >= tableLeft) continue
            val m = labelRegex.matchEntire(item.text.trim()) ?: continue
            val start = m.groupValues[1].toIntOrNull() ?: continue
            val end = m.groupValues[2].toIntOrNull() ?: start
            anchors += RowAnchor(y = item.centerY, startPeriod = start, endPeriod = end)
        }
        return anchors.distinctBy { it.startPeriod to it.endPeriod }.sortedBy { it.y }
    }

    /** 左侧节次标签：y 位置对应第几节到第几节。 */
    data class RowAnchor(val y: Float, val startPeriod: Int, val endPeriod: Int)

    // ------------------------------------------------------ 模式 C：粘贴文本

    /** 「星期一 / 周一 / 礼拜一 / 星期天」都认。 */
    private val WEEKDAY_INLINE = Regex("""(?:星期|周|礼拜)([一二三四五六日天])""")

    /**
     * 解析用户从教务系统网页上复制的整段文字。
     *
     * 思路：先按「周一 / 星期二」这类词把整段文字切成 7 段，
     * 每一段就是那一列的内容，再套用明细块解析。
     * 如果一个星期几都没出现，就当成单列内容处理，星期由用户自己改。
     */
    fun parseFreeText(text: String): List<Course> {
        val markers = WEEKDAY_INLINE.findAll(text).toList()
        if (markers.isEmpty()) {
            return parseDetailBlocks(text, weekday = 1)
        }

        val courses = mutableListOf<Course>()
        for ((index, marker) in markers.withIndex()) {
            val weekday = dayCharToIndex(marker.groupValues[1]) ?: continue
            val start = marker.range.last + 1
            val end = if (index == markers.size - 1) text.length else markers[index + 1].range.first
            if (end <= start) continue
            courses += parseDetailBlocks(text.substring(start, end), weekday)
        }
        return courses
    }

    private fun dayCharToIndex(char: String): Int? = when (char) {
        "一" -> 1
        "二" -> 2
        "三" -> 3
        "四" -> 4
        "五" -> 5
        "六" -> 6
        "日", "天" -> 7
        else -> null
    }
}
