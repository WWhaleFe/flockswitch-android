package io.github.wwhalefe.flockswitch

import io.github.wwhalefe.flockswitch.net.ClipboardFiles
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ClipboardFilesTest {
    @Test fun providerNamesStayInsideDestination() {
        assertEquals("file", ClipboardFiles.displayName(null))
        assertEquals("file", ClipboardFiles.displayName(" .. "))
        assertEquals("_a_b_c_", ClipboardFiles.displayName("/a\\b\nc\u0000"))
        assertEquals("한글.txt", ClipboardFiles.displayName(" 한글.txt "))
        assertEquals(180, ClipboardFiles.displayName("a".repeat(300)).length)
    }

    @Test fun duplicatesKeepExtensionAndNeverOverwriteExistingFiles() {
        val dir = Files.createTempDirectory("clipboard-names").toFile()
        try {
            dir.resolve("report.txt").writeText("original")
            dir.resolve("report (1).txt").writeText("second")
            assertEquals("report (2).txt", ClipboardFiles.uniqueFile(dir, "report.txt").name)
            assertEquals("original", dir.resolve("report.txt").readText())
            dir.resolve("file").writeText("")
            assertEquals("file (1)", ClipboardFiles.uniqueFile(dir, "file").name)
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownStreamSizeCannotExceedRemainingBudget() {
        val output = ByteArrayOutputStream()
        assertEquals(3L, ClipboardFiles.copy(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
        val excess = ByteArrayOutputStream()
        assertThrows(ClipboardFiles.LimitReached::class.java) {
            ClipboardFiles.copy(ByteArrayInputStream(ByteArray(20_000)), excess, 9000)
        }
        assertTrue(excess.size() <= 9000)
        assertEquals(0L, ClipboardFiles.copy(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), 0))
        assertThrows(ClipboardFiles.LimitReached::class.java) {
            ClipboardFiles.copy(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 0)
        }
    }
}
