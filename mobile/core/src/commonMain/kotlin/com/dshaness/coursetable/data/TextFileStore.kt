package com.dshaness.coursetable.data

/**
 * The only thing :core needs from a file system: one small UTF-8 text file it can read and
 * replace wholesale.
 *
 * Keeping the surface this narrow is what lets the JSON persistence live in shared code --
 * Android backs it with java.io.File, a future iOS build with NSFileManager.
 */
interface TextFileStore {

    val exists: Boolean

    fun readText(): String

    /** Replaces the contents atomically: a half-written file must never be observable. */
    fun writeText(text: String)
}
