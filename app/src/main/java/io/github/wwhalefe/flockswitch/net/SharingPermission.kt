package io.github.wwhalefe.flockswitch.net

import android.content.Context
import android.content.RestrictionsManager

/** Organisation restrictions can only narrow the owner's choice. */
object SharingPermission {
    fun restrictions(context: Context): SharePolicy {
        val values = context.getSystemService(RestrictionsManager::class.java)?.applicationRestrictions
        return SharePolicy(
            text = values?.getBoolean("allow_text", true) ?: true,
            files = values?.getBoolean("allow_files", true) ?: true,
            images = values?.getBoolean("allow_images", true) ?: true,
        )
    }

    fun effective(context: Context, owner: SharePolicy): SharePolicy {
        val allowed = restrictions(context)
        return SharePolicy(text = owner.text && allowed.text, files = owner.files && allowed.files, images = owner.images && allowed.images)
    }
}
