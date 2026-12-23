package com.dshaness.coursetable.parse

import android.content.Context
import android.net.Uri

/**
 * 从教务系统导出的课表 PDF 里还原课程。
 *
 * 这里只负责「取文字 + 取坐标」，所有解析规则都在 [CourseParser] 里，
 * 因为那部分需要反复回归，必须能脱离设备测试。
 */
class PdfTimetableReader(private val context: Context) {

    // Android side of the seam: PDFBox handles bytes -> positioned text runs.
    private val textReader: PdfTextReader = PdfBoxTextReader(context)

    fun read(uri: Uri): PdfParseResult {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return PdfParseResult(emptyList(), listOf("无法打开所选文件"))
        val bytes = stream.use { it.readBytes() }
        return runCatching { PdfTimetableParser.parsePages(textReader.readPages(bytes)) }
            .getOrElse { PdfParseResult(emptyList(), listOf("这个 PDF 打不开，可能设了密码或文件已损坏")) }
    }
}
