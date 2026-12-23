package com.dshaness.coursetable.assistant

import android.util.AtomicFile
import com.dshaness.coursetable.data.TextFileStore
import java.io.File

/** 会话 Cookie 是身份凭证，文件由调用方放在 noBackupFilesDir。 */
class HandbookSessionFile(file: File) : TextFileStore {
    private val atomic = AtomicFile(file)
    override val exists: Boolean get() = atomic.baseFile.exists()
    override fun readText(): String = atomic.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
    override fun writeText(text: String) {
        val output = atomic.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
    }
}
