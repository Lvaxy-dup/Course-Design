package com.dshaness.coursetable.jw

/**
 * 清单里的一门课：同一门课的 1–[JwSelectionPolicy.MAX_CHOICES] 个教学班，按志愿顺序。
 * 只活在内存里（教学班凭据不落盘），两端界面共用这份增删排序规则。
 */
data class JwSelectionPlan(val choices: List<JwSelectionOffer>) {
    init { require(choices.isNotEmpty()) }

    val first: JwSelectionOffer get() = choices.first()
    val courseId: String get() = first.courseId
    val name: String get() = first.name
    val credits: String get() = first.credits
    val key: String get() = first.course.category.key + ":" + courseId
    val full: Boolean get() = choices.size >= JwSelectionPolicy.MAX_CHOICES

    fun contains(offer: JwSelectionOffer): Boolean = choices.any { it.key == offer.key }

    /** 第几志愿（从 1 开始）；不在里面是 0。 */
    fun rank(offer: JwSelectionOffer): Int = choices.indexOfFirst { it.key == offer.key } + 1

    /** 加为下一个志愿；不是同一门课、已在里面或已满 3 个时返回 null。 */
    fun adding(offer: JwSelectionOffer): JwSelectionPlan? =
        if (offer.courseId != courseId || contains(offer) || full) null else JwSelectionPlan(choices + offer)

    /** 去掉一个志愿；去光了返回 null（整门课移出清单）。 */
    fun removing(offer: JwSelectionOffer): JwSelectionPlan? =
        choices.filterNot { it.key == offer.key }.takeIf { it.isNotEmpty() }?.let(::JwSelectionPlan)

    /** 往前挪一位（第 2 志愿变第 1）。 */
    fun promoting(offer: JwSelectionOffer): JwSelectionPlan {
        val i = choices.indexOfFirst { it.key == offer.key }
        if (i <= 0) return this
        val list = choices.toMutableList()
        list[i] = list[i - 1].also { list[i - 1] = list[i] }
        return JwSelectionPlan(list)
    }
}

/** 一周预览里的一块：已选（实心）或清单第一志愿（描边）；[clash] = 和别的块撞了。 */
data class JwSelectionBlock(val name: String, val slot: JwSelectionSlot, val queued: Boolean, val clash: Boolean)

object JwSelectionPlanner {
    /**
     * 一个教学班和「学校已选」+「清单里其他课的第一志愿」的冲突。
     * 备选志愿不参与比较（还不知道最后会选上哪个，全比会满屏误报）。
     */
    fun clashes(offer: JwSelectionOffer, chosen: List<JwSelectionChosen>, plans: List<JwSelectionPlan>): List<JwSelectionClash> =
        JwSelectionSchedule.clashes(
            offer.slots,
            chosen.filter { it.courseId != offer.courseId }.map { it.name to it.slots } +
                pending(chosen, plans).filter { it.courseId != offer.courseId }.map { it.name to it.first.slots },
        )

    /** 一周预览：已选课程 + 还没选上的清单课程（第一志愿）。时间认不出的不画，不同周次合在一起画。 */
    fun week(chosen: List<JwSelectionChosen>, plans: List<JwSelectionPlan>): List<JwSelectionBlock> {
        val raw = chosen.flatMap { c -> c.slots.orEmpty().map { Triple(c.name, it, false) } } +
            pending(chosen, plans).flatMap { p -> p.first.slots.orEmpty().map { Triple(p.name, it, true) } }
        return raw.mapIndexed { i, (name, slot, queued) ->
            val clash = raw.withIndex().any { (j, other) -> j != i && other.first != name && slot.clashes(other.second) }
            JwSelectionBlock(name, slot, queued, clash)
        }
    }

    /** 还没在学校选上的清单课程。 */
    fun pending(chosen: List<JwSelectionChosen>, plans: List<JwSelectionPlan>): List<JwSelectionPlan> =
        plans.filter { p -> chosen.none { it.courseId == p.courseId } }

    /** 时间解析不出来的已选 / 清单课程名（预览里单独列一行，不假装没有）。 */
    fun unplaced(chosen: List<JwSelectionChosen>, plans: List<JwSelectionPlan>): List<String> =
        chosen.filter { it.slots == null }.map { it.name } + pending(chosen, plans).filter { it.first.slots == null }.map { it.name }
}

/** 选课开始提醒的文案与时间（两端一份）。只发通知，不会自动开始选课。 */
object JwSelectionReminder {
    fun fireAt(startEpochMs: Long): Long = startEpochMs - JwSelectionPolicy.REMINDER_LEAD_MINUTES * 60_000L
    const val TITLE = "选课还有 5 分钟开始"
    const val BODY = "打开徐小助 → 小工具 → 选课助手，先读取选课安排、核对清单。到点后再手动提交或开启自动尝试。"
}
