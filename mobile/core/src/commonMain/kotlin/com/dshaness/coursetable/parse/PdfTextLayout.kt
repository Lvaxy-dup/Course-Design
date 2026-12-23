package com.dshaness.coursetable.parse

import kotlin.math.abs

/**
 * Pure text-layout helpers: turn absolutely-positioned [TextItem]s into lines and
 * recognise weekday header rows.
 *
 * These used to live in PdfTextExtractor (the PDFBox-backed extractor). They were split
 * out because they are pure logic with no PDF dependency, so the Android build, the
 * test-only desktop extractor, and a future iOS extractor can all share them.
 */
object PdfTextLayout {

    /** 把一列文字按 y 聚成「行」，行内按 x 拼接。 */
    fun toLines(items: List<TextItem>): String {
        val sorted = items.sortedBy { it.y }
        val lines = mutableListOf<MutableList<TextItem>>()
        for (item in sorted) {
            val current = lines.lastOrNull()
            val sameLine = current != null &&
                abs(current.first().y - item.y) <= maxOf(current.first().height, item.height) * 0.7f
            if (sameLine) current!!.add(item) else lines += mutableListOf(item)
        }
        return lines.joinToString("\n") { line ->
            line.sortedBy { it.x }.joinToString("") { it.text.trim() }
        }
    }

    val WEEKDAY_TOKENS = listOf(
        "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日", "星期天",
    )

    fun isWeekdayHeader(item: TextItem): Boolean =
        WEEKDAY_TOKENS.any { item.text.replace(" ", "").contains(it) }
}
