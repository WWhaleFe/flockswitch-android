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
                val dir = File(app.cacheDir, "outgoing")
                pending = null
                dir.deleteRecursively()
                val json = if (uris.isNotEmpty()) {
                    check(dir.mkdirs() || dir.isDirectory)
                    val files = mutableListOf<String>()
                    var total = 0L
                    var limited = uris.size > ClipboardFiles.MAX_FILES
                    for (uri in uris.take(ClipboardFiles.MAX_FILES)) {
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
                                file.outputStream().use { output -> ClipboardFiles.copy(input, output, ClipboardFiles.MAX_BYTES - total) }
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
                    JSONObject().put("files", JSONArray(files))
                } else JSONObject().put("text", text)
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
            NetBridge.offerClipboard(it)
            pending = null
        }
    }

    private fun toast(context: Context, message: Int) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
