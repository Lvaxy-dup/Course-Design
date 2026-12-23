package com.dshaness.coursetable.ui.theme

import com.dshaness.coursetable.data.JwMenuGlyph
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 两端都只解析绝对 M / L / C / Z，数字是普通小数——这里守住这个约定，
 * 否则 iOS 那边的极简解析器会静默画错（它认不出的命令直接跳过）。
 */
class ProfileIconGeometryTest {

    private val arity = mapOf("M" to 2, "L" to 2, "C" to 6, "Z" to 0)

    private fun tokens(path: String) = path.split(' ')

    private fun assertWellFormed(path: String) {
        val list = tokens(path)
        var i = 0
        while (i < list.size) {
            val command = list[i]
            val n = arity[command] ?: error("出现了约定外的命令：$command")
            repeat(n) { k ->
                val number = list.getOrNull(i + 1 + k) ?: error("$command 参数不够")
                assertTrue(Regex("-?\\d+(\\.\\d+)?").matches(number), "数字格式不对：$number")
            }
            i += 1 + n
        }
    }

    @Test
    fun `所有图标都只用约定的命令`() {
        val all = JwMenuGlyph.entries.map { ProfileIconGeometry.pathFor(it) } + listOf(
            ProfileIconGeometry.QR_CODE, ProfileIconGeometry.OFFICE, ProfileIconGeometry.SETTINGS,
            ProfileIconGeometry.REFRESH, ProfileIconGeometry.TRASH, ProfileIconGeometry.LOGOUT,
            ProfileIconGeometry.EXTERNAL, ProfileIconGeometry.CHARGE, ProfileIconGeometry.MIC,
            ProfileIconGeometry.CHAT, ProfileIconGeometry.LOCK, ProfileIconGeometry.PULL_DOWN,
        )
        all.forEach { path ->
            assertTrue(path.startsWith("M "), "要以 M 开头：${path.take(20)}")
            assertWellFormed(path)
        }
    }

    @Test
    fun `圆拆成贝塞尔后仍在圆上并回到起点`() {
        // SEARCH 的第一笔是圆心 (10.5,10.5)、半径 6.5 的圆
        val list = tokens(ProfileIconGeometry.SEARCH)
        assertEquals(listOf("M", "17", "10.5"), list.take(3))
        val firstClose = list.indexOf("Z")
        val ends = (3 until firstClose).filter { list[it] == "C" }.map { list[it + 5].toDouble() to list[it + 6].toDouble() }
        assertEquals(4, ends.size, "整圆应拆成 4 段")
        ends.forEach { (x, y) -> assertEquals(6.5, hypot(x - 10.5, y - 10.5), 0.01) }
        val (lx, ly) = ends.last()
        assertTrue(abs(lx - 17) < 0.01 && abs(ly - 10.5) < 0.01, "整圆要回到起点")
    }

    @Test
    fun `每个条目图标都有色调`() {
        JwMenuGlyph.entries.forEach { ProfileIconGeometry.toneFor(it) }
        assertEquals(IconTone.Clay, ProfileIconGeometry.toneFor(JwMenuGlyph.Exam))
        assertEquals(IconTone.Neutral, ProfileIconGeometry.toneFor(JwMenuGlyph.Document))
    }
}
