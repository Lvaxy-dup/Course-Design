package com.dshaness.coursetable.data

internal actual class TimetableWriteLock {
    private val monitor = Any()
    actual fun <T> locked(action: () -> T): T = synchronized(monitor, action)
}
