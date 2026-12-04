package io.github.wwhalefe.flockswitch.net

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import io.github.wwhalefe.flockswitch.Log
import io.github.wwhalefe.flockswitch.R
import io.github.wwhalefe.flockswitch.shared
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Preparation and native calls share the serial native worker, including outgoing cleanup. */
object ClipboardOffer {
    private var pending: String? = null
    private val main = Handler(Looper.getMainLooper())

    fun send(context: Context, text: String? = null, uris: List<Uri> = emptyList(), auto: Boolean = false, done: () -> Unit = {}) {
        val app = context.applicationContext
        NetBridge.post {
            try {
                if (!NetBridge.available || !app.shared.config.value.network.share_clipboard) return@post
                if (uris.isEmpty() && text.isNullOrEmpty()) return@post
                val policy = SharingPermission.effective(app, app.shared.config.value.network.policy)
                val allowedUris = uris.filter { uri ->
                    if (app.contentResolver.getType(uri)?.startsWith("image/") == true) policy.images else policy.files
                }
                val imageOffer = allowedUris.size == 1 &&
                    app.contentResolver.getType(allowedUris.single())?.startsWith("image/") == true
                // A single image uses the image channel; a selection uses the file channel.
                val permitted = if (!imageOffer && !policy.files) emptyList() else allowedUris
                if (permitted.size != uris.size && !auto) toast(app, R.string.net_sharing_denied)
                if (permitted.isEmpty() && text.isNullOrEmpty()) return@post
                val dir = File(app.cacheDir, "outgoing")
                pending = null
                dir.deleteRecursively()
                val json = if (permitted.isNotEmpty()) {
                    check(dir.mkdirs() || dir.isDirectory)
                    val files = mutableListOf<String>()
                    var total = 0L
                    var limited = permitted.size > ClipboardFiles.MAX_FILES
                    for (uri in permitted.take(ClipboardFiles.MAX_FILES)) {
                        if (total >= ClipboardFiles.MAX_BYTES) { limited = true; break }
                        var target: File? = null
                        try {
                            val name = runCatching {
                                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                    val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                    if (column >= 0 && it.moveToFirst()) it.getString(column) else null
                                }
                            }.getOrNull()
                            val file = ClipboardFiles.uniqueFile(dir, ClipboardFiles.displayName(name))
                            target = file
                            val count = app.contentResolver.openInputStream(uri)?.use { input ->
                                file.outputStream().use { output -> ClipboardFiles.copy(input, output, if (imageOffer) ClipboardImage.MAX_BYTES else ClipboardFiles.MAX_BYTES - total) }
                            } ?: throw java.io.IOException("Cannot open shared file")
                            total += count
                            files.add(file.absolutePath)
                        } catch (_: ClipboardFiles.LimitReached) {
                            target?.delete(); limited = true; break
                        } catch (e: Exception) {
                            target?.delete()
                            Log.w("clipboard offer file: ${e.message}")
                        }
                    }
                    if (limited && !auto) toast(app, R.string.net_send_limit)
                    if (files.isEmpty()) {
                        if (!auto) toast(app, R.string.net_send_failed)
                        return@post
                    }
                    if (imageOffer) {
                        val source = File(files.single())
                        check(ClipboardImage.fits(source.length()))
                        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeFile(source.absolutePath, bounds)
                        check(bounds.outWidth > 0 && bounds.outHeight > 0 &&
                            bounds.outWidth.toLong() * bounds.outHeight <= ClipboardImage.MAX_BYTES / 4)
                        val bitmap = android.graphics.BitmapFactory.decodeFile(source.absolutePath)
                            ?: throw java.io.IOException("Cannot decode shared image")
                        try {
                            val png = ClipboardFiles.uniqueFile(dir, "shared-image.png")
                            png.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
                            check(ClipboardImage.fits(png.length()))
                            JSONObject().put("image", png.absolutePath)
                        } finally { bitmap.recycle() }
                    } else JSONObject().put("files", JSONArray(files))
                } else JSONObject().put("text", text)
                val latest = app.shared.config.value.network
                val effective = SharingPermission.effective(app, latest.policy)
                if (!latest.share_clipboard || (json.has("image") && !effective.images) ||
                    (json.has("files") && !effective.files)) {
                    if (!auto) toast(app, R.string.net_sharing_denied)
                    return@post
                }
                val value = json.toString()
                pending = value
                NetBridge.offerClipboard(value)
                val connected = NetStatus.parse(NetBridge.status()).let { it.running && it.following != null && it.peers.any { peer -> peer.connected } }
                if (connected) pending = null
                if (!auto) toast(app, if (connected) R.string.net_send_done else R.string.net_send_pending)
            } catch (e: Exception) {
                Log.w("clipboard offer: ${e.message}")
                if (!auto) toast(app, R.string.net_send_failed)
            } finally { main.post { done() } }
        }
    }

    /** Retry an offer retained while the master was disconnected or the service stopped. */
    fun connected(context: Context) = NetBridge.post {
        if (pending == null || !context.shared.config.value.network.share_clipboard) return@post
        val status = NetStatus.parse(NetBridge.status())
        if (!status.running || status.following == null || status.peers.none { it.connected }) return@post
        pending?.let {
            val policy = SharingPermission.effective(context, context.shared.config.value.network.policy)
            val offer = JSONObject(it)
            if ((offer.has("files") && !policy.files) || (offer.has("image") && !policy.images)) {
                pending = null
                return@post
            }
            NetBridge.offerClipboard(it)
            pending = null
        }
    }

    private fun toast(context: Context, message: Int) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
