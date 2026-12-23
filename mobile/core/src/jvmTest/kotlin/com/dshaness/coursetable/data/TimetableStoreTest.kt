package com.dshaness.coursetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [TextFileStore] so persistence can be tested without touching a disk. */
private class MemoryStore(private var text: String? = null) : TextFileStore {
    var writes = 0
        private set

    override val exists: Boolean get() = text != null

    override fun readText(): String = text ?: error("nothing written yet")

    override fun writeText(text: String) {
        this.text = text
        writes++
    }
}

class TimetableStoreTest {

    private fun course(name: String = "Math") =
        Course(name = name, weekday = 1, startPeriod = 1, endPeriod = 2)

    @Test
    fun `empty when nothing stored yet`() {
        val store = TimetableStore(MemoryStore())
        assertTrue(store.current.courses.isEmpty())
        assertFalse(MemoryStore().exists)
    }

    @Test
    fun `course survives a round trip`() {
        val memory = MemoryStore()
        TimetableStore(memory).upsertCourse(course())

        val reopened = TimetableStore(memory)
        assertEquals(1, reopened.current.courses.size)
        assertEquals("Math", reopened.current.courses.first().name)
    }

    @Test
    fun `school calendar preserves legacy custom date and persisted manual choice of the default`() {
        val legacy = TimetableStore(MemoryStore("""{"semester":{"startDate":"2026-09-14"}}"""))
        legacy.importSchoolCourses(listOf(course()), true, null, "2026-09-21")
        assertEquals("2026-09-14", legacy.current.semester.startDate)

        val memory = MemoryStore("""{"semester":{"startDate":"2026-09-07"}}""")
        val store = TimetableStore(memory)
        store.importSchoolCourses(listOf(course()), true, null, "2026-09-21")
        assertEquals("2026-09-21", store.current.semester.startDate)
        val reopened = TimetableStore(memory)
        reopened.importSchoolCourses(listOf(course()), true, null, "2026-09-28")
        assertEquals("2026-09-28", reopened.current.semester.startDate)

        reopened.setSemesterStartDate("2026-09-07")
        val reopenedWithManualDate = TimetableStore(memory)
        reopenedWithManualDate.importSchoolCourses(listOf(course()), true, null, "2026-09-21")
        assertEquals("2026-09-07", reopenedWithManualDate.current.semester.startDate)
    }

    @Test
    fun `upsert with same id replaces instead of duplicating`() {
        val memory = MemoryStore()
        val store = TimetableStore(memory)
        val original = course()

        store.upsertCourse(original)
        store.upsertCourse(original.copy(name = "Physics"))

        assertEquals(1, store.current.courses.size)
        assertEquals("Physics", TimetableStore(memory).current.courses.first().name)
    }

    @Test
    fun `delete persists the removal`() {
        val memory = MemoryStore()
        val store = TimetableStore(memory)
        val original = course()

        store.upsertCourse(original)
        store.deleteCourse(original.id)

        assertTrue(TimetableStore(memory).current.courses.isEmpty())
    }

    @Test
    fun `corrupt file falls back to empty instead of crashing`() {
        val memory = MemoryStore()
        memory.writeText("{ not valid json")

        assertTrue(TimetableStore(memory).current.courses.isEmpty())
    }

    @Test
    fun `no-op update does not rewrite the file`() {
        val memory = MemoryStore()
        val store = TimetableStore(memory)
        val before = memory.writes

        store.update { it }

        assertEquals(before, memory.writes)
    }
}
