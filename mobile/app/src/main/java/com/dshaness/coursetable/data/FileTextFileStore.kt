package com.dshaness.coursetable.data

import java.io.File

/**
 * java.io.File implementation of [TextFileStore] -- the JVM/Android side of the seam.
 *
 * Writes to a temp file and renames it into place, so the process being killed mid-write can
 * never leave a half-written timetable.json behind.
 */
class FileTextFileStore(private val file: File) : TextFileStore {

    override val exists: Boolean get() = file.exists()

    override fun readText(): String = file.readText()

    override fun writeText(text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }
}
