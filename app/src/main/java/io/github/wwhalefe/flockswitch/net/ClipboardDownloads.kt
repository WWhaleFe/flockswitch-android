package io.github.wwhalefe.flockswitch.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import io.github.wwhalefe.flockswitch.AppPreferences
import io.github.wwhalefe.flockswitch.Log
import io.github.wwhalefe.flockswitch.R
import androidx.core.content.FileProvider
import java.io.File

internal object ClipboardDownloads {
    /** Resolve once per batch. A revoked grant falls back once and clears the choice. */
    fun destination(context: Context): Uri? {
        val prefs = AppPreferences.get(context)
        val saved = prefs.getString(AppPreferences.RECEIVED_TREE, null) ?: return null
        val tree = Uri.parse(saved)
        val resolver = context.contentResolver
        val valid = runCatching {
            check(resolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission && it.isReadPermission })
            val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
                it.moveToFirst() && it.getLong(0) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE.toLong() != 0L
            } == true
        }.getOrDefault(false)
        if (valid) return tree
        useDefault(context)
        return null
    }

    fun useDefault(context: Context) {
        val prefs = AppPreferences.get(context)
        if (!prefs.contains(AppPreferences.RECEIVED_TREE)) return
        prefs.edit().remove(AppPreferences.RECEIVED_TREE).apply()
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, R.string.net_received_fallback, Toast.LENGTH_LONG).show()
        }
    }

    /** Save before deleting; a failed manifest write never deletes a receipt. */
    @Synchronized
    fun record(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val file = AtomicFile(File(context.filesDir, "received-files.json"))
        val old = ReceivedManifest.decode(runCatching { file.openRead().bufferedReader().use { it.readText() } }.getOrNull())
        val change = old.append(uris.map(Uri::toString))
        var output: java.io.FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(change.manifest.encode().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            Log.w("received manifest: ${e.message}")
            return
        }
        change.delete.forEach { value ->
            runCatching {
                val uri = Uri.parse(value)
                if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(context.contentResolver, uri)
                else context.contentResolver.delete(uri, null, null)
            }.onFailure { Log.w("received cleanup: ${it.message}") }
        }
    }

    /** Called on the clipboard worker. Failed inserts and staged originals are always removed. */
    fun store(context: Context, staged: File, tree: Uri? = null): Uri? {
        var inserted: Uri? = null
        var target: File? = null
        try {
            if (!staged.isFile) return null
            val name = ClipboardFiles.displayName(staged.name)
            val selectedTree = tree?.takeIf { AppPreferences.get(context).getString(AppPreferences.RECEIVED_TREE, null) == it.toString() }
            if (selectedTree != null) {
                try {
                    val resolver = context.contentResolver
                    val parent = DocumentsContract.buildDocumentUriUsingTree(selectedTree, DocumentsContract.getTreeDocumentId(selectedTree))
                    val uri = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name)
                        ?: throw java.io.IOException("Cannot create received document")
                    inserted = uri
                    val output = resolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot open received document")
                    output.use { out -> staged.inputStream().use { it.copyTo(out) } }
                    inserted = null
                    return uri
                } catch (_: SecurityException) {
                    inserted?.let { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it) } }
                    inserted = null
                    useDefault(context)
                }
            }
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
            inserted?.let { runCatching {
                if (DocumentsContract.isDocumentUri(context, it)) DocumentsContract.deleteDocument(context.contentResolver, it)
                else context.contentResolver.delete(it, null, null)
            } }
            target?.delete()
            staged.delete()
        }
    }
}
