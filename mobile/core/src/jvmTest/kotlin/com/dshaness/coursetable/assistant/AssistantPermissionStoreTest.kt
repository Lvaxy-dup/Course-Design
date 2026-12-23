package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.TextFileStore
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantPermissionStoreTest {
    @Test fun defaultsAndPersistedChoicesExposeOnlyImplementedTools() = runBlocking {
        val file = MemoryFile()
        val store = AssistantPermissionStore(file)
        // 新装默认四项全开：12 个手机工具都交给模型。
        assertEquals(listOf("get_my_courses", "get_next_course", "adjust_course_schedule", "set_course_reminder",
            "get_exams", "get_grades", "get_academic_ranking", "find_free_rooms", "get_teaching_evaluations",
            "query_course_selection", "get_charging_status", "get_social_availability"),
            store.state.value.enabledToolNames())
        assertFalse(file.exists) // 没动过开关就不落盘，以后改默认值仍能生效
        store.update { it.copy(timetableEnabled = false, academicEnabled = true, socialEnabled = true) }
        val loaded = AssistantPermissionStore(file)
        assertTrue(loaded.state.value.socialEnabled)
        assertEquals(listOf("get_exams", "get_grades", "get_academic_ranking", "find_free_rooms", "get_teaching_evaluations",
            "query_course_selection", "get_charging_status", "get_social_availability"),
            loaded.state.value.enabledToolNames())
        loaded.update { it.copy(academicEnabled = false, chargingEnabled = false, socialEnabled = false) }
        assertTrue(AssistantPermissionStore(file).state.value.enabledToolNames().isEmpty())
    }

    /** 旧版只保存和当时默认不同的项；缺的教务、社交必须按旧默认（关）理解，不能被新默认悄悄打开。 */
    @Test fun choicesSavedByOlderVersionsKeepTheirOldMeaning() {
        val chargingOff = AssistantPermissionStore(MemoryFile("""{"chargingEnabled":false}""")).state.value
        assertEquals(AssistantPermissions(timetableEnabled = true, academicEnabled = false, chargingEnabled = false, socialEnabled = false), chargingOff)
        val turnedBackOff = AssistantPermissionStore(MemoryFile("{}")).state.value
        assertFalse(turnedBackOff.academicEnabled)
        assertFalse(turnedBackOff.socialEnabled)
    }

    @Test fun savedChoicesAlwaysWriteAllFourSwitches() = runBlocking {
        val file = MemoryFile()
        AssistantPermissionStore(file).update { it.copy(socialEnabled = false) }
        val text = file.readText()
        for (key in listOf("timetableEnabled", "academicEnabled", "chargingEnabled", "socialEnabled")) assertTrue(key in text, text)
        assertEquals(AssistantPermissions(socialEnabled = false), AssistantPermissionStore(file).state.value)
    }

    @Test fun corruptAndFailedWritesDoNotEnableAcademicAccess() = runBlocking {
        val file = MemoryFile("{").apply { rejectWrite = true }
        val store = AssistantPermissionStore(file)
        assertFailsWith<IllegalStateException> { store.update { it.copy(academicEnabled = true) } }
        assertFalse(store.state.value.academicEnabled)
    }

    private class MemoryFile(private var value: String? = null) : TextFileStore {
        var rejectWrite = false
        override val exists get() = value != null
        override fun readText() = checkNotNull(value)
        override fun writeText(text: String) {
            check(!rejectWrite)
            value = text
        }
    }
}
