package io.github.wwhalefe.flockswitch.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI

/** Oldest first. Entries contain only URIs created by this app, never folder contents. */
@Serializable
data class ReceivedManifest(val receipts: List<List<String>>) {
    data class Change(val manifest: ReceivedManifest, val delete: List<String>)

    fun append(uris: List<String>): Change {
        require(uris.isNotEmpty() && uris.all(::validUri))
        val all = receipts + listOf(uris.distinct())
        val kept = all.takeLast(KEEP)
        val protected = kept.flatten().toSet()
        return Change(ReceivedManifest(kept), all.dropLast(kept.size).flatten().distinct().filterNot { it in protected })
    }

    fun encode(): String = json.encodeToString(this)

    companion object {
        const val KEEP = 20
        private val json = Json { ignoreUnknownKeys = false }
        private fun validUri(value: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
                !uri.rawPath.isNullOrBlank() && uri.rawPath != "/" && uri.query == null &&
                uri.fragment == null && uri.userInfo == null
        }.getOrDefault(false)

        /** Reject the whole manifest on any bad entry. A broken file authorises no deletion. */
        fun decode(text: String?): ReceivedManifest = runCatching {
            require(text != null)
            json.decodeFromString<ReceivedManifest>(text).also { manifest ->
                require(manifest.receipts.all { it.isNotEmpty() && it.all(::validUri) })
            }
        }.getOrElse { ReceivedManifest(emptyList()) }
    }
}
