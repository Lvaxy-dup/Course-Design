package com.dshaness.coursetable.data

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProfileHomeTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    private fun at(text: String): Long = LocalDateTime.parse(text).toInstant(zone).toEpochMilliseconds()

    @Test
    fun `同步时间按今天、昨天、今年、跨年写`() {
        val now = at("2026-10-31T09:00")
        assertEquals("今天 08:20", syncedAtLabel(at("2026-10-31T08:20"), now, zone))
        assertEquals("昨天 21:05", syncedAtLabel(at("2026-10-30T21:05"), now, zone))
        assertEquals("10月2日 07:16", syncedAtLabel(at("2026-10-02T07:16"), now, zone))
        assertEquals("2025-12-31 23:59", syncedAtLabel(at("2025-12-31T23:59"), now, zone))
        assertEquals("", syncedAtLabel(0L, now, zone))
    }

    @Test
    fun `考试和校历快捷入口指向学业里的同一项`() {
        assertEquals(JwNativeTarget.Exams, assertNotNull(ProfileShortcut.Exams.catalogItem).native)
        assertEquals("校历查询", assertNotNull(ProfileShortcut.Calendar.catalogItem).title)
        assertNull(ProfileShortcut.TimetableQr.catalogItem)
    }

    @Test
    fun `首页三组都有用户能看懂的副标题`() {
        JwMenuCatalog.sections.forEach { section ->
            assertEquals(false, section.profileSummary.endsWith(" 项"), section.id)
        }
    }
}
