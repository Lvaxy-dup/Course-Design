package com.dshaness.coursetable.parse

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayInputStream

/**
 * Android implementation of [PdfTextReader], backed by PDFBox.
 *
 * This is the whole platform-specific half of PDF import: PDFBox initialisation, opening the
 * document, and reading positioned text runs. The parsing rules are deliberately not here --
 * they live in :core so they can be regression-tested on a plain JVM.
 */
class PdfBoxTextReader(private val context: Context) : PdfTextReader {

    override fun readPages(bytes: ByteArray): List<List<TextItem>> {
        ensureInitialized()
        return ByteArrayInputStream(bytes).use { input ->
            PDDocument.load(input).use { document ->
                (0 until document.numberOfPages).map { index -> extractItems(document, index) }
            }
        }
    }

    private fun extractItems(document: PDDocument, pageIndex: Int): List<TextItem> {
        val stripper = object : PDFTextStripper() {
            val collected = mutableListOf<TextItem>()

            override fun writeString(text: String, textPositions: List<TextPosition>) {
                if (text.isBlank() || textPositions.isEmpty()) return
                val first = textPositions.first()
                val last = textPositions.last()
                val left = first.xDirAdj
                val right = last.xDirAdj + last.widthDirAdj
                // yDirAdj 是「距页面顶部的距离」，方向天然就是从上往下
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

    private fun ensureInitialized() {
        if (!initialized) {
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }

    private companion object {
        var initialized = false
    }
}
