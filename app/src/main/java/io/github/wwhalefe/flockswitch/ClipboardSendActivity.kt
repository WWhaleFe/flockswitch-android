package io.github.wwhalefe.flockswitch

import android.app.Activity
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.wwhalefe.flockswitch.net.ClipboardOffer

/** Android permits reading the clipboard only after this window gains focus. */
class ClipboardSendActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finish() }
    private var consumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handler.postDelayed(timeout, 500)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || consumed || isFinishing) return
        consumed = true
        handler.removeCallbacks(timeout)
        try {
            val auto = intent.getBooleanExtra("auto", false)
            val manager = getSystemService(ClipboardManager::class.java)
            // Reading the clip makes Android 12+ show "pasted from your clipboard": when sent
            // automatically, only read a clip that is new since the last one sent.
            val stamp = manager.primaryClipDescription?.timestamp
            if (stamp == null || (auto && stamp == lastSent)) { finish(); return }
            val clip = manager.primaryClip
            if (clip == null) { finish(); return }
            lastSent = stamp
            val items = (0 until clip.itemCount).map { clip.getItemAt(it) }
            val uris = items.mapNotNull { it.uri }
            val text = items.firstOrNull { !it.text.isNullOrEmpty() }?.text?.toString()
            // The clip's URI grants outlive this screen: close it now so it never sits over
            // the phone while files are copied.
            ClipboardOffer.send(this, text, uris, auto)
        } catch (e: Exception) {
            Log.w("clipboard read: ${e.message}")
        }
        finish()
    }

    private companion object {
        /** Timestamp of the clip last read and sent in this process. */
        var lastSent: Long? = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        super.onDestroy()
    }
}
