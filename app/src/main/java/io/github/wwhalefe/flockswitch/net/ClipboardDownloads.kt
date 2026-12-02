package io.github.wwhalefe.flockswitch.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

internal object ClipboardDownloads {
    /** Called on the clipboard worker. Failed inserts and staged originals are always removed. */
    fun store(context: Context, staged: File): Uri? {
        var inserted: Uri? = null
        var target: File? = null
        try {
            if (!staged.isFile) return null
            val name = ClipboardFiles.displayName(staged.name)
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/flockswitch")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                inserted = uri
                val output = resolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot open download")
                output.use { out -> staged.inputStream().use { it.copyTo(out) } }
                check(resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) > 0)
                inserted = null
                return uri
            }
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
            val dir = File(base, "flockswitch")
            check(dir.mkdirs() || dir.isDirectory)
            val file = ClipboardFiles.uniqueFile(dir, name)
            target = file
            staged.copyTo(file)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".clipimages", file)
            target = null
            return uri
        } finally {
            inserted?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            target?.delete()
            staged.delete()
        }
    }
}
