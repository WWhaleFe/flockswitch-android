package io.github.wwhalefe.flockswitch.net

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Names from providers and remote computers must stay inside the destination folder. */
internal object ClipboardFiles {
    const val MAX_FILES = 100
    const val MAX_BYTES = 1024L * 1024 * 1024

    fun displayName(raw: String?): String = raw.orEmpty().map {
        if (it == '/' || it == '\\' || it.isISOControl()) '_' else it
    }.joinToString("").trim().take(180).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "file"

    fun uniqueFile(dir: File, name: String): File {
        val clean = displayName(name)
        val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
        var file = File(dir, clean)
        var n = 1
        while (file.exists()) file = File(dir, "${clean.take(dot)} (${n++})${clean.substring(dot)}")
        return file
    }

    /** Stops before writing a byte beyond the remaining budget. */
    fun copy(input: InputStream, output: OutputStream, budget: Long): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), budget - total + 1).toInt())
            if (n < 0) return total
            if (total + n > budget) throw LimitReached()
            output.write(buffer, 0, n)
            total += n
        }
    }

    class LimitReached : Exception()
}
