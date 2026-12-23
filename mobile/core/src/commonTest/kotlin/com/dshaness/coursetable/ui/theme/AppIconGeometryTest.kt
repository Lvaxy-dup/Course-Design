package com.dshaness.coursetable.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「导入」下载图标几何的回归：两端（安卓 ImageVector / iOS Path）都读这串数据，
 * 所以这里坏了两端一起坏。只做形状无关的结构断言，不写死具体坐标。
 */
class AppIconGeometryTest {

    @Test
    fun downloadPathOnlyUsesAbsoluteMoveAndLineCommands() {
        // 两端的解析器都刻意只实现 M / L 两个绝对命令（见 AppIconGeometry 的注释）。
        val tokens = AppIconGeometry.DOWNLOAD_PATH
            .split(" ", ",", "\n")
            .filter { it.isNotBlank() }
        val commands = tokens.filter { it.first().isLetter() }
        assertTrue(commands.isNotEmpty(), "图标路径不能为空")
        assertTrue(commands.all { it == "M" || it == "L" }, "只允许 M/L 绝对命令，实际：" + commands)
        assertEquals("M", commands.first(), "路径必须以 M 开头")
        // 每个命令后面都要有成对的坐标，别写出「M12」这种半截路径。
        var index = 0
        while (index < tokens.size) {
            val command = tokens[index]
            assertTrue(command == "M" || command == "L", "位置 " + index + " 不是命令：" + command)
            assertTrue(index + 2 < tokens.size, command + " 缺少成对的坐标")
            for (offset in 1..2) {
                val value = tokens[index + offset]
                assertTrue(value.toFloatOrNull() != null, "坐标不是数字：" + value)
            }
            index += 3
        }
    }

    @Test
    fun viewportAndStrokeAreSane() {
        assertEquals(24f, AppIconGeometry.VIEWPORT, "图标按 24dp 网格设计")
        assertTrue(AppIconGeometry.DOWNLOAD_STROKE in 1f..3f, "描边要落在能看清又不过粗的范围")
    }
}
