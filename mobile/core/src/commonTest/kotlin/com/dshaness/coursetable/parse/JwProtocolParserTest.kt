package com.dshaness.coursetable.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertFails

class JwProtocolParserTest {
    @Test fun readsSelectedSemesterAndEscapedCsrf() {
        val html = """<input value="a&amp;b" id="csrftoken"><select id="xnm"><option value="2025">旧学年</option><option value="2026" selected>当前</option></select><input id="xqm" value="3">"""
        assertEquals("a&b", JwProtocolParser.field(html, "csrftoken"))
        assertEquals("2026", JwProtocolParser.field(html, "xnm"))
        assertEquals("3", JwProtocolParser.field(html, "xqm"))
        assertEquals("", JwProtocolParser.field(html, "missing"))
    }
    /** 登录页/成绩页/考试页的 CSRF 令牌：优先隐藏 input，兼容 meta 写法。 */
    @Test fun readsCsrfTokenFromHiddenInputAndMeta() {
        assertEquals(
            "a&b",
            JwProtocolParser.csrfToken("""<input type="hidden" id="csrftoken" name="csrftoken" value="a&amp;b">"""),
        )
        assertEquals(
            "meta-token",
            JwProtocolParser.csrfToken("""<meta name="csrf-token" content="meta-token">"""),
        )
        assertEquals("", JwProtocolParser.csrfToken("<html><body>没有令牌</body></html>"))
    }

    @Test fun distinguishesHiddenCaptchaFromRequiredCaptcha() {
        assertFalse(JwProtocolParser.needsCaptcha("""<div style="display: none"><input id="yzm"></div>"""))
        assertTrue(JwProtocolParser.needsCaptcha("""<input id="yzm" type="text">"""))
    }
    /**
     * 教务在会话失效时会回一张 HTML 错误页（标题「错误提示」）。
     * 以前这里直接把 kotlinx 的原始异常抛给界面（"Unexpected JSON token at offset 22 ... <!doctype html>"），
     * 用户既看不懂也做不了什么；现在必须变成一句能读懂、可自救的话。
     */
    @Test fun htmlErrorPageBecomesReadableMessage() {
        val html = "<!doctype html>\n<head>\n<title>错误提示</title>\n</head>"
        val message = assertFails { JwProtocolParser.page(html) }.message.orEmpty()
        assertTrue(message.contains("重新登录"), "应提示需要重新登录，实际：$message")
        assertFalse(message.contains("Unexpected JSON token"), "不该把 kotlinx 的原始异常抛出去")
        assertFalse(message.contains("doctype"), "不该把页面源码抛出去")
    }

    @Test fun keepsNumericScoresAndActualColumns() {
        val page = JwProtocolParser.page("""{"items":[{"kcmc":"示例课程","cj":92,"xf":"2","jd":null}],"totalPage":1}""")
        val table = JwProtocolParser.grades(JwProtocolParser.rows(page))
        assertEquals(listOf("示例课程", "92", "2", "", "", "", ""), table.rows.single())
        assertFails { JwProtocolParser.rows(JwProtocolParser.page("{}")) }
    }
}
