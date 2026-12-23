package com.dshaness.coursetable.parse

/**
 * 极简 HTML 解析器（只为读正方教务系统返回的服务端 HTML）。
 *
 * 为什么不引第三方解析库：`:core` 是 KMP，还被 `CorePurityTest` 守着（不允许 `java.*` /
 * `android.*`），而 jsoup 只有 JVM；引一个 KMP 的 HTML 库要动构建配置、多一份依赖。
 * 正方这些页结构不复杂，一个「标签 + 属性 + 文本」的树就够，而且**纯 Kotlin**——
 * 两端都能跑、能直接单测。
 *
 * 已知取舍（故意的，不追求完整 HTML5 规范）：
 * - 遇到不匹配的闭合标签就往回找同名祖先，找不到就忽略（不抛异常）；
 * - `<script>` / `<style>` 当原始文本，不解析里面的 `<`；
 * - 实体只解常见几个 + 十进制/十六进制数字实体；
 * - 不建 text node：文本直接挂在最近的元素上（本项目只读表格/标签，够用）。
 */
class HtmlNode(
    val tag: String,
    val attrs: Map<String, String> = emptyMap(),
) {
    private val own = StringBuilder()
    private val kids = mutableListOf<HtmlNode>()

    var parent: HtmlNode? = null
        private set

    val children: List<HtmlNode> get() = kids

    val id: String get() = attrs["id"].orEmpty()

    val classes: List<String>
        get() = attrs["class"]?.split(' ')?.filter { it.isNotBlank() } ?: emptyList()

    fun hasClass(fragment: String): Boolean = classes.any { it.contains(fragment, ignoreCase = true) }

    internal fun appendOwn(value: String) {
        own.append(value)
    }

    internal fun add(child: HtmlNode) {
        child.parent = this
        kids += child
    }

    /** 这个节点自己（不含子节点）的文本，已去首尾空白。 */
    val directText: String get() = own.toString().trim()

    /** 整棵子树的文本：子节点之间补空格再压空白，避免「学号2023…」粘在一起。 */
    val text: String
        get() {
            val sb = StringBuilder()
            flatten(sb)
            return sb.toString().replace(WHITESPACE, " ").trim()
        }

    private fun flatten(sb: StringBuilder) {
        if (own.isNotEmpty()) sb.append(own)
        for (child in kids) {
            child.flatten(sb)
            sb.append(' ')
        }
    }

    /** 前序遍历的所有后代（不含自己）。 */
    fun descendants(): Sequence<HtmlNode> = sequence {
        for (child in kids) {
            yield(child)
            yieldAll(child.descendants())
        }
    }

    fun descendantsWithTag(tag: String): Sequence<HtmlNode> = descendants().filter { it.tag == tag }

    /** 从自己往上找第一个满足条件的祖先（不含自己）。 */
    fun ancestor(predicate: (HtmlNode) -> Boolean): HtmlNode? {
        var node = parent
        while (node != null) {
            if (predicate(node)) return node
            node = node.parent
        }
        return null
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}

object HtmlParser {

    private val VOID = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr",
    )

    /** script/style 里可能出现 `a < b` 这种文本，不能当标签解析。 */
    private val RAW_TEXT = setOf("script", "style")

    /** 解析出一棵以 `#root` 为根的树。任何情况下都不抛异常（解析失败给半棵树）。 */
    fun parse(html: String): HtmlNode {
        val root = HtmlNode("#root")
        var current = root
        var i = 0
        val n = html.length

        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                current.appendOwn(decode(html.substring(i)))
                break
            }
            if (lt > i) current.appendOwn(decode(html.substring(i, lt)))

            if (html.startsWith("<!--", lt)) {
                val end = html.indexOf("-->", lt + 4)
                i = if (end < 0) n else end + 3
                continue
            }
            if (html.startsWith("<!", lt) || html.startsWith("<?", lt)) {
                val gt = html.indexOf('>', lt)
                i = if (gt < 0) n else gt + 1
                continue
            }

            val gt = html.indexOf('>', lt)
            if (gt < 0) {
                current.appendOwn(decode(html.substring(lt)))
                break
            }
            val rawTag = html.substring(lt + 1, gt)

            if (rawTag.startsWith("/")) {
                val name = rawTag.substring(1).trim().lowercase()
                var node: HtmlNode? = current
                while (node != null && node !== root && node.tag != name) node = node.parent
                if (node != null && node !== root) current = node.parent ?: root
                i = gt + 1
                continue
            }

            val selfClosing = rawTag.endsWith("/")
            val inner = if (selfClosing) rawTag.dropLast(1) else rawTag
            val spaceAt = inner.indexOfFirst { it.isWhitespace() }
            val name = (if (spaceAt < 0) inner else inner.substring(0, spaceAt)).trim().lowercase()
            if (name.isEmpty()) {
                i = gt + 1
                continue
            }
            val attrs = if (spaceAt < 0) emptyMap() else parseAttrs(inner.substring(spaceAt))
            val node = HtmlNode(name, attrs)
            current.add(node)
            i = gt + 1

            if (name in RAW_TEXT) {
                val close = html.indexOf("</" + name, i, ignoreCase = true)
                if (close < 0) {
                    node.appendOwn(html.substring(i))
                    i = n
                } else {
                    node.appendOwn(html.substring(i, close))
                    val closeGt = html.indexOf('>', close)
                    i = if (closeGt < 0) n else closeGt + 1
                }
                continue
            }
            if (selfClosing || name in VOID) continue
            current = node
        }
        return root
    }

    private fun parseAttrs(source: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var i = 0
        while (i < source.length) {
            while (i < source.length && source[i].isWhitespace()) i++
            if (i >= source.length) break
            val keyStart = i
            while (i < source.length && !source[i].isWhitespace() && source[i] != '=') i++
            val key = source.substring(keyStart, i).lowercase()
            while (i < source.length && source[i].isWhitespace()) i++
            if (i < source.length && source[i] == '=') {
                i++
                while (i < source.length && source[i].isWhitespace()) i++
                if (i < source.length && (source[i] == '"' || source[i] == '\'')) {
                    val quote = source[i]
                    i++
                    val valueStart = i
                    while (i < source.length && source[i] != quote) i++
                    out[key] = decode(source.substring(valueStart, i))
                    if (i < source.length) i++
                } else {
                    val valueStart = i
                    while (i < source.length && !source[i].isWhitespace()) i++
                    out[key] = decode(source.substring(valueStart, i))
                }
            } else if (key.isNotEmpty()) {
                out[key] = ""
            }
        }
        return out
    }

    private fun decode(source: String): String {
        if ('&' !in source) return source
        val sb = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val c = source[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semi = source.indexOf(';', i + 1)
            if (semi < 0 || semi - i > 12) {
                sb.append(c)
                i++
                continue
            }
            val entity = source.substring(i + 1, semi)
            val decoded: String? = when {
                entity == "nbsp" -> "\u00A0"
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.drop(2).toIntOrNull(16)?.let { Char(it).toString() }
                entity.startsWith("#") -> entity.drop(1).toIntOrNull()?.let { Char(it).toString() }
                else -> null
            }
            if (decoded != null) {
                sb.append(decoded)
                i = semi + 1
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
