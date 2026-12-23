package com.dshaness.coursetable.parse

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSMakeRange
import platform.Foundation.create
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFPage
import platform.PDFKit.PDFSelection
import platform.PDFKit.kPDFDisplayBoxCropBox

/**
 * iOS implementation of [PdfTextReader], backed by PDFKit.
 *
 * The counterpart of the Android `PdfBoxTextReader`: open the document and read one positioned
 * text run per run on the page. The parsing rules are deliberately not here -- they live in :core
 * and are covered by the JVM tests.
 *
 * 三件事是踩过坑才定下来的，改之前先看 `docs/HANDOFF.md` 第 14 节：
 *
 * **1. 取词走 `selectionsByLine()`，不是逐字符。**
 * 整页 selection（`selectionForRange` 覆盖全部字符）再用 `selectionsByLine()` 切开。
 * 名字叫 by line，但实测它的粒度常常就是**单元格**：单页样本上切出 51 段，与 PDFBox 的
 * `PDFTextStripper.writeString` 一一对应，x/宽度也对得上（PDFBox 192.4 / PDFKit 192.3）。
 *
 * ⚠️ 试过但**不能**用的方案：拿 `page.string` 的第 i 个字符去配
 * `page.characterBoundsAtIndex(i)`。两者索引空间并不一致（`string` 里有 PDFKit 自己插入的
 * 换行，字形框按字形索引），错位之后文字和坐标整体对不上；而且它对部分字形返回退化的框
 * （高度 0）。
 *
 * **2. 有些 PDF 会把整行表头并成一段，得自己再切。**
 * 多页宽表样本上 `selectionsByLine()` 给的是「星期一 星期二 星期三 星期四 星期五」一整段，
 * 而 `CourseParser.detectWeekdayColumns` 要求七个星期几是七段独立文字（只认得出一个锚点就
 * 直接放弃整页）。所以每段再用**逐字符 selection** 走一遍，按水平间隙切开。
 * 字和框都取自同一个 `selectionForRange`，天然配对，不会踩上面那个索引不一致的坑。
 *
 * **3. 表格比纸张宽时，PDFKit 会把框外的文字整个丢掉。**
 * 这是 PDFKit 的硬限制（实测：加宽 MediaBox 后再读没用，因为加载时就剪掉了）。
 * 对策是在**交给 PDFKit 之前**改字节，把 MediaBox/CropBox 的宽度等长加大
 * （`595.2756` → `995.2756`）——等长是关键：长度不变，PDF 内部的 xref 字节偏移全部有效。
 * 实测多页样本因此从 172 字涨到 242 字，周六周日的课都回来了。
 * 只改首位数字（1~8 → 9），所以宽度本来就以 9 开头的文件加不动，跳过。
 *
 * ### 坐标翻转
 *
 * PDFKit 的页面坐标系原点在**左下**、y 向上；PDFBox 的 `yDirAdj`（也就是 [TextItem.y]）
 * 是从裁剪框顶部往下的距离。所以每个矩形都翻一次：`top = 页高 - (y + 高)`。
 *
 * 未处理带 /Rotate 的页面（正方 / 强智的导出件都没有）。
 */
@OptIn(ExperimentalForeignApi::class)
class PdfKitTextReader : PdfTextReader {

    override fun readPages(bytes: ByteArray): List<List<TextItem>> {
        if (bytes.isEmpty()) return emptyList()
        // PDFDocument(data:) 在 Kotlin 侧是非空类型，但 ObjC 的 initWithData: 在「这不是 PDF」
        // 时会返回 nil —— 拿到的就是一个包着 nil 的对象，**连构造这一下都会直接 NPE**。
        // 导入流程本来也得能应付「用户选了个坏文件」，所以这里必须兜住。
        val document = runCatching { PDFDocument(data = widenPageBoxes(bytes).toNSData()) }
            .getOrNull()
            ?: return emptyList()
        val pageCount = runCatching { document.pageCount.toInt() }.getOrDefault(0)
        if (pageCount <= 0) return emptyList()
        return (0 until pageCount).map { index ->
            runCatching { document.pageAtIndex(index.toULong())?.let(::extractItems) }
                .getOrNull()
                ?: emptyList()
        }
    }

    private fun extractItems(page: PDFPage): List<TextItem> {
        val pageBox = page.boundsForBox(kPDFDisplayBoxCropBox)
        val pageHeight = pageBox.useContents { size.height.toFloat() }
        if (pageHeight <= 0f) return emptyList()

        // 按「全部文字的范围」取整页，不用 selectionForRect(裁剪框)：
        // 后者会把排到纸张外面的那几列漏掉。
        val whole = page.selectionForRange(NSMakeRange(0uL, page.numberOfCharacters))
            ?: return emptyList()
        val lines = whole.selectionsByLine() ?: return emptyList()

        val items = mutableListOf<TextItem>()
        for (raw in lines) {
            val line = raw as? PDFSelection ?: continue
            items += splitIntoRuns(page, line, pageHeight)
        }
        return items
    }

    /**
     * 把一段按水平间隙切成若干「文字段」。绝大多数段本来就只含一段文字，
     * 这时结果就是它自己；表头那种「一行七个格子」才会被切成七段。
     */
    private fun splitIntoRuns(page: PDFPage, line: PDFSelection, pageHeight: Float): List<TextItem> {
        val wholeText = line.string?.replace('\n', ' ')?.trim().orEmpty()
        if (wholeText.isEmpty()) return emptyList()

        val range = line.rangeAtIndex(0uL, onPage = page)
        val location = range.useContents { this.location }
        val length = range.useContents { this.length }
        if (length == 0uL) return listOf(lineToItem(line, page, pageHeight, wholeText))

        // 段的 range 长度比实际字数多一个（末尾那个换行也算在内），而按那个下标取回来的
        // 是**前一个字**——不设上限的话每段末尾都会多一个重复字（「高等数学」变「高等数学学」）。
        // 所以以这一段的文字本身为准：收够这么多「字」就停。
        val expected = wholeText.count { !it.isWhitespace() }
        if (expected == 0) return listOf(lineToItem(line, page, pageHeight, wholeText))

        val runs = mutableListOf<TextItem>()
        val text = StringBuilder()
        var collected = 0

        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        var started = false
        /** 上一个**实字**的右边界；空格不推进它，否则间隙会被空格的字形框填平。 */
        var lastRight = 0f

        fun flush() {
            val value = text.toString().trim()
            if (started && value.isNotEmpty()) {
                runs += TextItem(
                    text = value,
                    x = left,
                    y = top,
                    width = (right - left).coerceAtLeast(1f),
                    height = (bottom - top).coerceAtLeast(1f),
                )
            }
            text.clear()
            started = false
        }

        loop@ for (offset in 0uL until length) {
            val single = page.selectionForRange(NSMakeRange(location + offset, 1uL)) ?: continue
            val char = single.string ?: continue
            if (char.isEmpty()) continue

            for (piece in char) {
                if (piece == '\n' || piece == '\r') {
                    flush()
                    lastRight = 0f
                    continue
                }
                if (piece.isWhitespace()) {
                    // 空格只进文本，不参与定位：PDFKit 给空格的字形框经常横跨整个间隙。
                    text.append(' ')
                    continue
                }
                // 该段的字已经收够了：后面取到的都是越界的重复/换行
                if (collected >= expected) break@loop

                val box = single.boundsForPage(page)
                val x = box.useContents { origin.x.toFloat() }
                val y = box.useContents { origin.y.toFloat() }
                val width = box.useContents { size.width.toFloat() }
                val height = box.useContents { size.height.toFloat() }
                if (width <= 0f || height <= 0f) {
                    text.append(piece)
                    continue
                }

                val glyphTop = pageHeight - (y + height)
                val glyphBottom = glyphTop + height
                val glyphRight = x + width

                if (started && (x - lastRight) > height * GAP_RATIO) flush()

                if (started) {
                    if (x < left) left = x
                    if (glyphTop < top) top = glyphTop
                    if (glyphRight > right) right = glyphRight
                    if (glyphBottom > bottom) bottom = glyphBottom
                } else {
                    left = x
                    top = glyphTop
                    right = glyphRight
                    bottom = glyphBottom
                    started = true
                }

                text.append(piece)
                collected++
                lastRight = glyphRight
            }
        }
        flush()

        // 逐字符走这一趟什么都没拿到（字体没有可用的字形框），退回「整段当一个」，
        // 至少文字不丢——下游靠 y 聚行，粒度粗一点也还能解析。
        return runs.ifEmpty { listOf(lineToItem(line, page, pageHeight, wholeText)) }
    }

    private fun lineToItem(
        line: PDFSelection,
        page: PDFPage,
        pageHeight: Float,
        text: String,
    ): TextItem {
        val rect = line.boundsForPage(page)
        return rect.useContents {
            TextItem(
                text = text,
                x = origin.x.toFloat(),
                y = pageHeight - (origin.y + size.height).toFloat(),
                width = size.width.toFloat().coerceAtLeast(1f),
                height = size.height.toFloat().coerceAtLeast(1f),
            )
        }
    }

    private companion object {
        /**
         * 断开一段文字的间距阈值，以字高为单位。
         *
         * 同一个格子里的字是紧挨着的（间距接近 0），相邻格子之间至少空出一个字宽
         * （多页样本里 5 个格子摊在 443pt 上，格与格之间约 77pt，字高不到 10pt）。
         * 半字高小到不会切断「教三-201」这种连排，又大到能切开单元格。
         */
        const val GAP_RATIO = 0.5f

        /** 等长加宽页框：只把宽度的首位数字换成 9，字节数不变，xref 偏移因此全部有效。 */
        fun widenPageBoxes(source: ByteArray): ByteArray {
            val patched = source.copyOf()
            for (key in PAGE_BOX_KEYS) widenBox(patched, key)
            return patched
        }

        val PAGE_BOX_KEYS = listOf("/MediaBox", "/CropBox")

        fun widenBox(bytes: ByteArray, key: String) {
            val needle = key.encodeToByteArray()
            var index = 0
            while (index <= bytes.size - needle.size) {
                if (matchesAt(bytes, needle, index)) {
                    widenBoxAt(bytes, index + needle.size)
                    index += needle.size
                } else {
                    index++
                }
            }
        }

        fun matchesAt(bytes: ByteArray, needle: ByteArray, at: Int): Boolean {
            for (offset in needle.indices) {
                if (bytes[at + offset] != needle[offset]) return false
            }
            return true
        }

        fun widenBoxAt(bytes: ByteArray, afterKey: Int) {
            var cursor = afterKey
            // 键和 '[' 之间只允许空白（这样能挡掉「二进制流里恰好出现 /MediaBox 字样」的误伤）
            while (cursor < bytes.size && isSpace(bytes[cursor])) cursor++
            if (cursor >= bytes.size || bytes[cursor] != BRACKET_OPEN) return

            cursor++
            var token = 0
            while (cursor < bytes.size && bytes[cursor] != BRACKET_CLOSE) {
                if (isSpace(bytes[cursor])) {
                    cursor++
                    continue
                }
                val tokenStart = cursor
                while (cursor < bytes.size && !isSpace(bytes[cursor]) && bytes[cursor] != BRACKET_CLOSE) {
                    cursor++
                }
                // 方括号里第 3 个数是宽度：x y width height
                if (token == WIDTH_TOKEN) {
                    val first = bytes[tokenStart]
                    if (first >= DIGIT_ONE && first < DIGIT_NINE) bytes[tokenStart] = DIGIT_NINE
                    return
                }
                token++
            }
        }

        fun isSpace(byte: Byte): Boolean {
            val value = byte.toInt()
            return value == 0x20 || value == 0x0A || value == 0x0D || value == 0x09
        }

        const val BRACKET_OPEN = '['.code.toByte()
        const val BRACKET_CLOSE = ']'.code.toByte()
        const val DIGIT_ONE = '1'.code.toByte()
        const val DIGIT_NINE = '9'.code.toByte()
        const val WIDTH_TOKEN = 2
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
}
