package com.dshaness.coursetable

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the one rule that keeps :core shareable with the iOS build: its common sources may
 * not use Android, androidx or even java.* APIs -- only kotlin.*, kotlinx.* and itself.
 *
 * This test is JVM-only (it walks the source tree with java.io), which is fine: it guards the
 * shared sources from the JVM side.
 *
 * Without this test the boundary erodes silently -- one `import android.net.Uri`
 * is enough to make the whole module un-portable.
 */
class CorePurityTest {

    private val banned = listOf("import android.", "import androidx.", "import java.")

    @Test
    fun `core does not depend on Android`() {
        // Gradle runs tests with the module directory as the working directory.
        val root = File("src/commonMain/kotlin")
        assertTrue(
            "Source directory not found, so the test would silently pass: " + root.absolutePath,
            root.isDirectory,
        )

        val offenders = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val trimmed = line.trimStart()
                    if (banned.any { trimmed.startsWith(it) }) {
                        offenders += file.path + ":" + (index + 1) + ": " + line.trim()
                    }
                }
            }

        assertTrue(
            "Platform dependencies are not allowed in :core:\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }
}
