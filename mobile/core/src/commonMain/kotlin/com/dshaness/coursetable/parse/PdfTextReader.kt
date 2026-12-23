package com.dshaness.coursetable.parse

/**
 * The single platform-specific step of PDF import: turning PDF bytes into positioned text runs.
 *
 * Everything downstream -- column detection, week rules, detail blocks -- is pure and shared
 * (see PdfTextLayout and PdfTimetableParser). Android implements this with PDFBox; a future
 * iOS build would implement it with PDFKit.
 */
fun interface PdfTextReader {

    /** One entry per page, in page order, each holding the positioned text runs of that page. */
    fun readPages(bytes: ByteArray): List<List<TextItem>>
}
