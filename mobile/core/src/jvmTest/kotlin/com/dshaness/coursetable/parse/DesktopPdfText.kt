package com.dshaness.coursetable.parse

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition

/**
 * 测试专用的取词实现，逻辑与 [PdfBoxTextReader] 一一对应。
 *
 * 为什么不能直接调用生产代码：生产用的是 pdfbox-android（`com.tom_roush.pdfbox`），
 * 它的 `LegacyPDFStreamEngine` 静态初始化会去读 Android 的 assets，JVM 单元测试里必然失败。
 * 上游的 `org.apache.pdfbox` 是同一份源码，取词行为一致，只是包名不同，
 * 所以这里只重复这一小段「取坐标」，`toLines` / 表头判断等纯逻辑直接复用 [PdfTextLayout]。
 */
internal object DesktopPdfText {

    fun extractItems(document: PDDocument, pageIndex: Int): List<TextItem> {
        val stripper = object : PDFTextStripper() {
            val collected = mutableListOf<TextItem>()

            override fun writeString(text: String, textPositions: List<TextPosition>) {
                if (text.isBlank() || textPositions.isEmpty()) return
                val first = textPositions.first()
                val last = textPositions.last()
                val left = first.xDirAdj
                val right = last.xDirAdj + last.widthDirAdj
                collected += TextItem(
                    text = text,
                    x = left,
                    y = first.yDirAdj - first.heightDir,
                    width = (right - left).coerceAtLeast(1f),
                    height = first.heightDir.takeIf { it > 0f } ?: 10f,
                )
            }
        }
        stripper.sortByPosition = true
        stripper.setStartPage(pageIndex + 1)
        stripper.setEndPage(pageIndex + 1)
        stripper.getText(document)
        return stripper.collected
    }
}
