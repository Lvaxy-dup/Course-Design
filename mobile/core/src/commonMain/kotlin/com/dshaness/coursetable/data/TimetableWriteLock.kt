package com.dshaness.coursetable.data

/** Serializes the short, synchronous writes to the timetable file across platform threads. */
internal expect class TimetableWriteLock() {
    fun <T> locked(action: () -> T): T
}
