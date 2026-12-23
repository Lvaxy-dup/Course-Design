package com.dshaness.coursetable.ui.assistant

import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 最近解析过的回答。消息滑出屏幕再滑回来会重建，有缓存就能第一帧拿到正确高度。 */
private val parsedAnswers = LruCache<String, List<AnswerBlock>>(64)

/** [final] 为 false 表示正在流式生成：中间片段不进缓存，免得一条长回答把缓存里的旧回答全挤掉。 */
@Composable
internal fun AnswerMarkdown(text: String, final: Boolean = true, onCitation: (String) -> Unit = {}) {
    // 首次组合当场解析（或取缓存）：从空白开始会先量出一个矮高度，解析完再长高，
    // 列表按矮高度对齐底部后，最新消息会被顶到输入框后面（键盘收起、往回翻旧消息时都会跳）。
    // 之后的变化（流式片段）仍在后台解析，新片段到来时取消旧结果的发布，期间保留上一版内容。
    val blocks by produceState(remember { parsedAnswers[text] ?: AnswerDocument.parse(text).also { if (final) parsedAnswers.put(text, it) } }, text, final) {
        value = parsedAnswers[text] ?: withContext(Dispatchers.Default) { AnswerDocument.parse(text) }.also { if (final) parsedAnswers.put(text, it) }
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            blocks.forEach { AnswerBlockView(it, onCitation) }
        }
    }
}

@Composable
private fun AnswerBlockView(block: AnswerBlock, onCitation: (String) -> Unit) {
    val c = LocalAssistantColors.current
    when (block) {
        is AnswerBlock.Paragraph -> RichAnswerText(block.runs, onCitation = onCitation)
        is AnswerBlock.Heading -> RichAnswerText(block.runs,
            fontSize = when (block.level) { 1 -> 24; 2 -> 21; else -> 18 }, bold = true, onCitation = onCitation)
        is AnswerBlock.Item -> Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(block.marker, color = c.secondary, fontSize = 16.sp, lineHeight = 27.sp, modifier = Modifier.widthIn(min = 16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { block.children.forEach { AnswerBlockView(it, onCitation) } }
        }
        // 引用块按 OpenUI Callout：左侧 2dp 色条，不铺底色。色条画在背景上，不用 IntrinsicSize：
        // 引用里可能有表格（BoxWithConstraints），向它要固有尺寸会直接崩溃。
        is AnswerBlock.Quote -> Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).drawBehind {
            drawRoundRect(c.accent.copy(alpha = .7f), size = Size(2.dp.toPx(), size.height), cornerRadius = CornerRadius(1.dp.toPx()))
        }.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { block.children.forEach { AnswerBlockView(it, onCitation) } }
        is AnswerBlock.Code -> Surface(shape = RoundedCornerShape(12.dp), color = c.fill, border = BorderStroke(1.dp, c.border)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (block.language.isNotBlank()) Text(block.language, color = c.muted, fontSize = 11.sp)
                Text(block.text, color = c.ink, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 21.sp,
                    modifier = Modifier.horizontalScroll(rememberScrollState()))
            }
        }
        // 列宽先按屏宽平分，太窄（< 112dp）才横向滚动；表头用 4% 墨色底。
        is AnswerBlock.Table -> BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = block.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
            val cell = maxOf(112.dp, (maxWidth - 2.dp) / columns)
            Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, c.border), color = c.surface) {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    block.rows.forEachIndexed { index, row ->
                        if (index > 0) HorizontalDivider(color = c.border)
                        Row(Modifier.background(if (index == 0) c.fill else c.surface)) {
                            row.forEach { text -> Box(Modifier.width(cell).padding(horizontal = 12.dp, vertical = 10.dp)) {
                                RichAnswerText(text, fontSize = 14, bold = index == 0, onCitation = onCitation)
                            } }
                        }
                    }
                }
            }
        }
        AnswerBlock.Rule -> HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 6.dp))
    }
}

@Composable
private fun RichAnswerText(runs: List<AnswerRun>, fontSize: Int = 16, bold: Boolean = false, onCitation: (String) -> Unit) {
    val c = LocalAssistantColors.current
    val uri = LocalUriHandler.current
    val text = buildAnnotatedString {
        runs.forEach { run ->
            val style = SpanStyle(fontWeight = if (bold || run.bold) FontWeight.SemiBold else FontWeight.Normal,
                fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                fontFamily = if (run.code) FontFamily.Monospace else FontFamily.Default,
                background = if (run.code) c.fillStrong else androidx.compose.ui.graphics.Color.Unspecified)
            withStyle(style) {
                // 引用编号画成陶土色上标，普通链接才加下划线。
                val citation = run.link?.startsWith("handbook-citation:") == true
                if (run.link != null) withLink(LinkAnnotation.Clickable(run.link,
                    styles = TextLinkStyles(if (citation) SpanStyle(color = c.accent, fontWeight = FontWeight.SemiBold,
                        fontSize = (fontSize * .72f).sp, baselineShift = BaselineShift(.45f))
                    else SpanStyle(color = c.accent, textDecoration = TextDecoration.Underline))) {
                    if (run.link.startsWith("handbook-citation:")) onCitation(run.link.substringAfter(':'))
                    else if (AnswerDocument.safeLink(run.link)) runCatching { uri.openUri(run.link) }
                }) { append(run.text) } else append(run.text)
            }
        }
    }
    Text(text, color = c.ink, fontSize = fontSize.sp, lineHeight = (fontSize + 11).sp)
}
