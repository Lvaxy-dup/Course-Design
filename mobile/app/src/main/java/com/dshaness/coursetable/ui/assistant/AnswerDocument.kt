package com.dshaness.coursetable.ui.assistant

import java.net.URI
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser

internal data class AnswerRun(val text: String, val bold: Boolean = false, val italic: Boolean = false,
    val code: Boolean = false, val link: String? = null)

internal sealed interface AnswerBlock {
    data class Paragraph(val runs: List<AnswerRun>) : AnswerBlock
    data class Heading(val level: Int, val runs: List<AnswerRun>) : AnswerBlock
    data class Item(val marker: String, val children: List<AnswerBlock>) : AnswerBlock
    data class Quote(val children: List<AnswerBlock>) : AnswerBlock
    data class Code(val language: String, val text: String) : AnswerBlock
    data class Table(val rows: List<List<List<AnswerRun>>>) : AnswerBlock
    data object Rule : AnswerBlock
}

/** CommonMark 语法树转为不可变显示数据；不执行 HTML、不下载回答中的图片。 */
internal object AnswerDocument {
    fun parse(raw: String): List<AnswerBlock> {
        val normalized = raw.replace(Regex("\\[\\[(S\\d+)]]")) { "[${it.groupValues[1].drop(1)}](handbook-citation:${it.groupValues[1]})" }
        val parser = Parser.builder().extensions(listOf(TablesExtension.create())).build()
        return blocks(parser.parse(normalized))
    }

    fun safeLink(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private fun children(node: Node): List<Node> = buildList {
        var child = node.firstChild
        while (child != null) { add(child); child = child.next }
    }

    private fun blocks(parent: Node): List<AnswerBlock> = children(parent).flatMap { node ->
        when (node) {
            is Paragraph -> listOf(AnswerBlock.Paragraph(inline(node)))
            is Heading -> listOf(AnswerBlock.Heading(node.level, inline(node)))
            is BulletList -> children(node).map { AnswerBlock.Item("•", blocks(it)) }
            is OrderedList -> children(node).mapIndexed { i, item -> AnswerBlock.Item("${node.markerStartNumber + i}.", blocks(item)) }
            is BlockQuote -> listOf(AnswerBlock.Quote(blocks(node)))
            is FencedCodeBlock -> listOf(AnswerBlock.Code(node.info.orEmpty().substringBefore(' '), node.literal.trimEnd()))
            is IndentedCodeBlock -> listOf(AnswerBlock.Code("", node.literal.trimEnd()))
            is ThematicBreak -> listOf(AnswerBlock.Rule)
            is TableBlock -> listOf(AnswerBlock.Table(children(node).flatMap { children(it) }.map { row -> children(row).map { inline(it) } }))
            is HtmlBlock -> listOf(AnswerBlock.Paragraph(listOf(AnswerRun(node.literal))))
            else -> blocks(node)
        }
    }

    private fun inline(parent: Node, bold: Boolean = false, italic: Boolean = false, link: String? = null): List<AnswerRun> =
        children(parent).flatMap { node -> when (node) {
            is Text -> listOf(AnswerRun(node.literal, bold, italic, link = link))
            is Code -> listOf(AnswerRun(node.literal, bold, italic, code = true, link = link))
            is StrongEmphasis -> inline(node, true, italic, link)
            is Emphasis -> inline(node, bold, true, link)
            is SoftLineBreak, is HardLineBreak -> listOf(AnswerRun("\n"))
            is Link -> inline(node, bold, italic, node.destination.takeIf { safeLink(it) || it.matches(Regex("handbook-citation:S\\d+")) })
            is HtmlInline -> listOf(AnswerRun(node.literal, bold, italic))
            else -> inline(node, bold, italic, link)
        } }
}
