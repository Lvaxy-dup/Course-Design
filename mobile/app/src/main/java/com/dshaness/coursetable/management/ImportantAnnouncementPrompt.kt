package com.dshaness.coursetable.management

/** 按优先级挑选未读弹窗，同级保持接口顺序。 */
internal object ImportantAnnouncementPrompt {
    fun pick(items: List<AppAnnouncement>, readIds: Set<Int>): AppAnnouncement? =
        items.filter { it.priority > 0 && it.id !in readIds }.maxByOrNull { it.priority }
}
