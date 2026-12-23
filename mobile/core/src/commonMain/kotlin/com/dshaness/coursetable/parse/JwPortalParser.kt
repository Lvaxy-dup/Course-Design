package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.JwField
import com.dshaness.coursetable.data.JwGroup
import com.dshaness.coursetable.data.JwMenuCatalog
import com.dshaness.coursetable.data.JwProfile
import com.dshaness.coursetable.data.JwTable

/**
 * 个人信息页 / 成绩、考试页 / 首页菜单栏的解析。
 *
 * **所有路径与字段名都来自 docs/JW-PORTAL-MAP.md**（2026-10-16 在真实正方 v9 上实测），
 * 没有一处是猜的：
 * - 10 个标签页标题、基本信息与学籍信息的字段清单 → 第 2 节；
 * - 照片接口与 encodeXhid / zplx 参数 → 第 3 节；
 * - 顶栏菜单是 onclick="clickMenu('<id>','<path>','<name>','null')" → 第 1 节。
 *
 * ⚠️ **待真机验证**：本轮接手时浏览器里的正方会话已经掉了（会话型 Cookie，浏览器重启即失效），
 * 拿不到真实页面的 DOM，所以解析器是**按标签文本定位**写的（不依赖任何猜测的 id / class）。
 * 等用户重新登录后要拿真实页面复核一次，见 HANDOFF。
 */

private val WHITESPACE = Regex("\\s+")

/** 清一个单元格/标签的文本：压空白、去掉首尾的星号与中英文冒号。 */
private fun cleanCell(raw: String): String =
    raw.replace(WHITESPACE, " ").trim().trim('*', ' ', ':', '：')

private val INLINE_TAGS = setOf("span", "em", "b", "strong", "i", "a", "font", "small")

private fun HtmlNode.isLabelish(): Boolean =
    tag == "label" || tag == "dt" ||
        hasClass("label") || hasClass("title") || hasClass("name") ||
        hasClass("key") || hasClass("left") ||
        (tag in INLINE_TAGS && text.length <= 24)

object JwProfileParser {

    /**
     * 个人信息页的 10 个标签页（JW-PORTAL-MAP 第 2 节，按页面上的顺序）。
     * 界面上的「个人信息」二级菜单就是照这个列表出的。
     */
    val TAB_TITLES: List<String> = listOf(
        "基本信息", "学籍信息", "其他信息", "联系方式", "家庭成员",
        "奖惩信息", "成绩信息", "选课信息", "培养方案", "学籍异动",
    )

    /** 解析 /jwglxt/xsxxxggl/xsgrxxwh_cxXsgrxx.html 的 HTML。任何情况下都不抛异常。 */
    fun parse(html: String): JwProfile {
        if (html.isBlank()) return JwProfile()
        val root = HtmlParser.parse(html)
        val anchors = tabAnchors(root)
        val fields = collectFields(root)
        val groups = group(fields, anchors)
        return JwProfile(
            name = pick(groups, "姓名"),
            studentId = pick(groups, "学号", "学号/考生号"),
            college = pick(groups, "学院名称", "院系名称", "系名称", "学院"),
            major = pick(groups, "专业名称", "专业"),
            className = pick(groups, "班级名称", "班级"),
            groups = groups,
            photoPath = extractPhotoPath(html),
        )
    }

    /**
     * 照片接口的相对路径（JW-PORTAL-MAP 第 3 节）。
     *
     * 先找页面里现成的照片地址（连 zplx 一起保留）；找不到就退化成用 encodeXhid 拼一条，
     * zplx 默认 rxhzp（入学后照片）。两者都没有就返回空串——**不编地址**。
     */
    fun extractPhotoPath(html: String): String {
        Regex("""(/jwglxt/photo/photo_cxEncodedXszp[0-9A-Za-z_]*\.html\?[^"'<>\s\\]+)""")
            .find(html)
            // 页面属性里的 & 通常是 &amp;；照原样拿去请求会多一个 amp;
            ?.let { return it.groupValues[1].replace("&amp;", "&") }
        val encoded = Regex("""encodeXhid['"]?\s*[:=]\s*['"]?([A-Za-z0-9_\-]+)""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        if (encoded.isNullOrBlank()) return ""
        val zplx = Regex("""zplx['"]?\s*[:=]\s*['"]?([A-Za-z0-9_]+)""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        return "/jwglxt/photo/photo_cxEncodedXszp.html?type=2&encodeXhid=" + encoded +
            "&zplx=" + (zplx?.takeIf { it.isNotBlank() } ?: "rxhzp")
    }

    // ------------------------------------------------------------------ 内部

    private data class RawField(val node: HtmlNode, val label: String, val value: String)

    /** tab 页签的锚点：#tab_1 这种。href 以 # 开头、文字正好是某个标签页标题。 */
    private fun tabAnchors(root: HtmlNode): Map<String, String> {
        val out = mutableMapOf<String, String>()
        root.descendants().forEach { node ->
            val href = node.attrs["href"].orEmpty()
            if (!href.startsWith("#") || href.length < 2) return@forEach
            val title = cleanCell(node.text)
            if (title in TAB_TITLES) out[href.substring(1)] = title
        }
        return out
    }

    private fun collectFields(root: HtmlNode): List<RawField> {
        val claimed = mutableSetOf<HtmlNode>()
        val out = mutableListOf<RawField>()
        for (node in root.descendants().toList()) {
            if (node.ancestor { it in claimed } != null) continue
            val pairs = when (node.tag) {
                "tr" -> tablePairs(node)
                "div", "li", "p", "dl", "dd", "section" -> boxPairs(node)
                else -> emptyList()
            }
            if (pairs.isEmpty()) continue
            claimed += node
            for ((label, value) in pairs) out += RawField(node, label, value)
        }
        return out
    }

    /** 一行表格：相邻两个单元格一对（4 列 / 6 列布局也能拆成多对）。 */
    private fun tablePairs(row: HtmlNode): List<Pair<String, String>> {
        val cells = row.children.filter { it.tag == "td" || it.tag == "th" }
        if (cells.size < 2) return emptyList()
        // 表头行（前两格都是 th）不是数据
        if (cells[0].tag == "th" && cells[1].tag == "th") return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        var i = 0
        while (i + 1 < cells.size) {
            val label = cleanCell(cells[i].text)
            val value = cleanCell(cells[i + 1].text)
            if (label.isNotEmpty() && value.isNotEmpty() && label != value && label.length <= 30) {
                out += label to value
            }
            i += 2
        }
        return out
    }

    /**
     * Bootstrap form-group 那种「一行两格」：第一个是标签、第二个是值。
     *
     * 只在标签**明显像标签**时才认（label 标签 / class 里有 label/title/name、或两个都是
     * 内联标签且第一个很短）。宁可漏，也不要把一整块布局当成一个字段。
     */
    private fun boxPairs(node: HtmlNode): List<Pair<String, String>> {
        val els = node.children
        if (els.size != 2) return emptyList()
        val first = els[0]
        val second = els[1]
        if (!first.isLabelish()) return emptyList()
        val label = cleanCell(first.text)
        val value = cleanCell(second.text)
        if (label.isEmpty() || value.isEmpty() || label == value) return emptyList()
        if (label.length > 30 || value.length > 500) return emptyList()
        return listOf(label to value)
    }

    private fun group(fields: List<RawField>, anchors: Map<String, String>): List<JwGroup> {
        if (fields.isEmpty()) return emptyList()
        val buckets = linkedMapOf<String, MutableList<JwField>>()
        for (field in fields) {
            val title = groupTitle(field.node, anchors)
            // 去掉重复字段（同一个 label 重复出现时保留第一个）
            val bucket = buckets.getOrPut(title) { mutableListOf() }
            if (bucket.none { it.label == field.label }) bucket += JwField(field.label, field.value)
        }
        // 按 TAB_TITLES 的顺序排，未知分组排后面
        val known = TAB_TITLES.filter { buckets.containsKey(it) }
        val unknown = buckets.keys.filterNot { it in TAB_TITLES }
        return (known + unknown).mapNotNull { title ->
            val list = buckets[title].orEmpty()
            if (list.isEmpty()) null else JwGroup(title, list)
        }
    }

    private fun groupTitle(node: HtmlNode, anchors: Map<String, String>): String {
        // 1) 数据区域有 id、tab 页签的 href 指向它（正方 Bootstrap 那套）
        if (anchors.isNotEmpty()) {
            node.ancestor { it.id.isNotEmpty() && anchors.containsKey(it.id) }
                ?.let { return anchors.getValue(it.id) }
        }
        // 2) 兜底：最近的、只包含一个标签页标题的祖先
        var current = node.parent
        while (current != null) {
            val cursor = current
            val hits = TAB_TITLES.filter { cursor.text.contains(it) }
            if (hits.size == 1) return hits[0]
            if (hits.size > 1) break
            current = cursor.parent
        }
        // 3) 都没有：归到第一个标签页，界面照旧能显示
        return TAB_TITLES.first()
    }

    private fun pick(groups: List<JwGroup>, vararg labels: String): String {
        val flat = groups.flatMap { it.fields }
        for (label in labels) {
            val hit = flat.firstOrNull { it.label == label }
            if (hit != null && hit.value.isNotBlank()) return hit.value
        }
        return ""
    }
}

/**
 * 成绩页 / 考试页这类**表格页**的通用解析。
 *
 * 不做「按列名取字段」——JW-PORTAL-MAP 没有记录这些列名，猜列名就是违规。
 * 这里只把表头和每一行原样搬出来，界面按表头渲染。
 */
object JwTableParser {

    fun parse(html: String): List<JwTable> {
        if (html.isBlank()) return emptyList()
        val root = HtmlParser.parse(html)
        val out = mutableListOf<JwTable>()
        for (table in root.descendantsWithTag("table").toList()) {
            val rows = table.descendantsWithTag("tr")
                .filter { it.ancestor { p -> p.tag == "table" } === table }
                .toList()
            if (rows.size < 2) continue
            val headerCells = rows.first().children.filter { it.tag == "td" || it.tag == "th" }
            if (headerCells.size < 2) continue
            val headers = headerCells.map { cleanCell(it.text) }
            if (headers.all { it.isBlank() }) continue
            val data = rows.drop(1).mapNotNull { row ->
                val cells = row.children
                    .filter { it.tag == "td" || it.tag == "th" }
                    .map { cleanCell(it.text) }
                if (cells.count { it.isNotBlank() } < 2) null else cells
            }
            if (data.isEmpty()) continue
            val caption = table.descendantsWithTag("caption").firstOrNull()?.text.orEmpty()
            out += JwTable(
                title = cleanCell(caption).take(60),
                headers = headers,
                rows = data.take(MAX_ROWS),
            )
        }
        // 同一页里重复出现的表（正方偶尔会有隐藏的模板表）只留一份
        return out.distinctBy { it.headers.joinToString("|") to it.rows.size }
    }

    private const val MAX_ROWS = 1000
}

/** 首页顶栏菜单：onclick 里的 clickMenu('<id>','<path>','<name>','null')（JW-PORTAL-MAP 第 1 节）。 */
object JwMenuParser {

    private val CLICK_MENU = Regex(
        """clickMenu\(\s*['"]([^'"]*)['"]\s*,\s*['"]([^'"]*)['"]\s*,\s*['"]([^'"]*)['"]""",
    )

    /** 返回 path（已归一化）-> 菜单名。页面里没有 clickMenu 时返回空表。 */
    fun parse(html: String): Map<String, String> {
        if (html.isBlank()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (match in CLICK_MENU.findAll(html)) {
            val path = JwMenuCatalog.normalizePath(match.groupValues[2])
            val name = match.groupValues[3].trim()
            if (path.isNotBlank() && name.isNotBlank()) out[path] = name
        }
        return out
    }
}
