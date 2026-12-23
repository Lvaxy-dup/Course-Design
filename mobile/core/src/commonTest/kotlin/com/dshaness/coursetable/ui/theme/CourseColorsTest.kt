package com.dshaness.coursetable.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 课程配色：手动选的序号要生效，没选（-1）要按课程名稳定分配。
 *
 * 「稳定」是关键：导入两次课表、或者来回切页，同一个课名必须还是同一个颜色，
 * 否则用户会觉得课表在乱跳。放 commonTest，JVM 和 iOS 都跑。
 */
class CourseColorsTest {

    @Test
    fun `手选的序号和课名无关，而且各序号互不相同`() {
        // 同一个序号，不管课名叫什么都是同一支颜色
        assertEquals(courseColorsFor("高等数学", 3), courseColorsFor("大学英语", 3))
        // 编辑页给用户挑的就是前 6 支，必须互不相同
        val six = (0 until 6).map { courseColorsFor("高等数学", it).container }
        assertEquals(6, six.distinct().size, "前六支颜色应当互不相同")
    }

    @Test
    fun `同一个课名每次都拿到同一支颜色`() {
        val first = courseColorsFor("高等数学", -1)
        repeat(5) {
            assertEquals(first, courseColorsFor("高等数学", -1))
        }
    }

    @Test
    fun `自动分配的下标一定落在配色表里`() {
        val names = listOf("高等数学", "大学英语", "数据结构", "大学物理", "操作系统", "", "体育", "a")
        for (name in names) {
            val index = autoPaletteIndex(name)
            assertTrue(index in 0 until paletteCount, "「$name」算出的下标 $index 越界")
        }
        // 同一个名字算两次必须一样（导入两次课表颜色不能跳）
        assertEquals(autoPaletteIndex("高等数学"), autoPaletteIndex("高等数学"))
    }

    // 注：**故意不测**「不同课名一定不同色」。12 支颜色 + 哈希分配，撞色是正常的
    // （8 个课名撞到只剩 3-4 支很常见），安卓也是这个行为。
    // 改分配算法会让老用户的课表颜色整体变一遍，所以这里只要求「稳定 + 不越界」。

    @Test
    fun `序号越界时退回自动分配，而不是崩掉`() {
        val auto = courseColorsFor("数据结构", -1)
        assertEquals(auto, courseColorsFor("数据结构", 999))
        assertEquals(auto, courseColorsFor("数据结构", -5))
    }

    @Test
    fun `空课名也有颜色`() {
        val colors = courseColorsFor("", -1)
        assertTrue(colors.container != 0L)
        assertTrue(colors.content != 0L)
    }

    @Test
    fun `深浅色是两套不同的底色`() {
        val light = courseColorsFor("高等数学", 0, dark = false)
        val dark = courseColorsFor("高等数学", 0, dark = true)
        assertNotEquals(light.container, dark.container)
        assertTrue(luminance(dark.container) < luminance(light.container), "深色底色应该更暗")
    }

    @Test
    fun `每支配色的底色和文字色都有足够反差`() {
        for (index in 0 until paletteCount) {
            val colors = courseColorsFor("课", index)
            val gap = kotlin.math.abs(luminance(colors.container) - luminance(colors.content))
            assertTrue(gap > 90, "第 $index 支配色底色/文字对比不足（$gap）")
        }
    }

    @Test
    fun `饱和度 0 就是设计稿原色`() {
        val c = courseColorsFor("高等数学", 0, saturationBoost = 0)
        assertEquals(0xFFDDE5ED, c.container)
        assertEquals(0xFF3F5568, c.content)
    }

    @Test
    fun `饱和度调大后同一支颜色彩度更高，明度基本不变`() {
        val plain = courseColorsFor("高等数学", 0, saturationBoost = 0)
        val boosted = courseColorsFor("高等数学", 0, saturationBoost = 30)
        assertNotEquals(plain.container, boosted.container)
        assertTrue(
            chromaOf(labOf(boosted.container.toInt())) > chromaOf(labOf(plain.container.toInt())),
            "调大饱和度后彩度应当更高",
        )
        val dl = kotlin.math.abs(labOf(plain.container.toInt())[0] - labOf(boosted.container.toInt())[0])
        assertTrue(dl < 6.0, "只应改饱和度，L* 不该大动（变了 $dl）")
    }

    @Test
    fun `饱和度给到极端值也不崩，且仍在合法色域`() {
        val hi = courseColorsFor("高等数学", 0, saturationBoost = 999)
        val lo = courseColorsFor("高等数学", 0, saturationBoost = -999)
        assertTrue(hi.container != 0L && hi.content != 0L)
        assertTrue(lo.container != 0L && lo.content != 0L)
    }

    private fun luminance(argb: Long): Int {
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
