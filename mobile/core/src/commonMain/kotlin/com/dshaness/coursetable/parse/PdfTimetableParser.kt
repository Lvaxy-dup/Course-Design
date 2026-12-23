package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course

/**
 * 把「每页的文字片段」还原成课程。
 *
 * 这里不碰 PdfBox，只吃 [TextItem]，所以生产代码（用 pdfbox-android 取词）
 * 和单元测试（用上游 pdfbox 取词）跑的是同一套解析逻辑。
 */
object PdfTimetableParser {

    fun parsePages(pages: List<List<TextItem>>): PdfParseResult {
        val courses = mutableListOf<Course>()
        val warnings = mutableListOf<String>()
        var sawTable = false
        var carriedColumns: List<TableColumn>? = null

        for ((pageIndex, items) in pages.withIndex()) {
            val detected = CourseParser.detectWeekdayColumns(items)
            // 教务系统导出的多页课表里，表头通常只印在第一页，
            // 后面几页接着往下排节次，列的位置和第一页是对齐的，直接沿用。
            val columns = detected ?: carriedColumns
            if (columns == null) {
                warnings += "第 ${pageIndex + 1} 页没找到「星期一…星期日」表头，已跳过"
                continue
            }
            if (detected != null) {
                sawTable = true
                carriedColumns = detected
            }

            val body = items.filterNot { PdfTextLayout.isWeekdayHeader(it) }
            val columnItems = columns.associateWith { column -> body.filter { column.contains(it) } }

            // 一份导出件要么整页都是「课程名 + (x-y节)字段串」，要么整页都是网格单元格。
            // 必须先判断整页用哪种格式，再逐列解析——否则没排课的列会把页眉、
            // 图例这些表格外的文字当成课抓进来。
            val detailByColumn = columnItems.mapValues { (column, items) ->
                if (items.isEmpty()) {
                    emptyList()
                } else {
                    CourseParser.parseDetailBlocks(PdfTextLayout.toLines(items), column.weekday)
                }
            }

            if (detailByColumn.values.any { it.isNotEmpty() }) {
                detailByColumn.values.forEach { courses += it }
                continue
            }

            // 整页都不是明细块格式，按网格单元格处理
            val rowAnchors = CourseParser.detectRowAnchors(items, columns.first().left)
            if (rowAnchors.isEmpty()) continue
            for (column in columns) {
                val items = columnItems.getValue(column)
                if (items.isEmpty()) continue
                courses += CourseParser.parseGridColumn(items, column.weekday, rowAnchors)
            }
        }

        if (!sawTable) warnings += "整份 PDF 都没识别出课表结构，可以换成「粘贴文本」手动导入"
        val deduped = courses.distinctBy { it.weekday to it.startPeriod to it.name to it.weeks.toSet() }
        return PdfParseResult(deduped, warnings, pages.size)
    }
}
