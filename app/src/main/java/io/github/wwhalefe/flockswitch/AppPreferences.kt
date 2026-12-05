package io.github.wwhalefe.flockswitch

import android.content.Context

/** Device-local choices, excluded from settings exports and restored network trust. */
object AppPreferences {
    const val THEME = "theme"
    const val RECEIVED_TREE = "received_tree"
    fun get(context: Context) = context.getSharedPreferences("device", Context.MODE_PRIVATE)
}
