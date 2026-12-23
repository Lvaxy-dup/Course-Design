package com.dshaness.coursetable.data

import platform.Foundation.NSRecursiveLock

internal actual class TimetableWriteLock {
    private val monitor = NSRecursiveLock()
    actual fun <T> locked(action: () -> T): T {
        monitor.lock()
        return try { action() } finally { monitor.unlock() }
    }
}
