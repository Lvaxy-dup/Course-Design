package com.dshaness.coursetable.parse

/**
 * 从 PDF 里抠出来的一段文字及其版面位置。
 *
 * 坐标系已归一化成「左上角为原点，y 向下增长」——这样按 y 升序读就是从上往下，
 * 跟人的阅读顺序一致，不用到处记 PDF 的坐标原点在左下角。
 */
data class TextItem(
    val text: String,
    /** 左边界 */
    val x: Float,
    /** 上边界 */
    val y: Float,
    val width: Float,
    val height: Float,
) {
    val centerX: Float get() = x + width / 2f
    val centerY: Float get() = y + height / 2f
    val right: Float get() = x + width
    val bottom: Float get() = y + height

    fun overlapsHorizontally(other: TextItem): Boolean = x < other.right && other.x < right
}

/** 一列（星期几）在页面上的水平范围。 */
data class TableColumn(
    /** 1 = 周一 … 7 = 周日 */
    val weekday: Int,
    val left: Float,
    val right: Float,
) {
    val centerX: Float get() = (left + right) / 2f

    fun contains(item: TextItem): Boolean = item.centerX in left..right
}
