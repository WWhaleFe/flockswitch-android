package io.github.wwhalefe.flockswitch

import io.github.wwhalefe.flockswitch.net.ReceivedManifest
import io.github.wwhalefe.flockswitch.net.NetworkConfig
import io.github.wwhalefe.flockswitch.net.SharePolicy
import org.junit.Assert.*
import org.junit.Test

class ReceivedManifestTest {
    private fun uri(i: Int) = "content://media/external/downloads/$i"

    @Test fun twentyBatchesAreKeptAndOnlyRecordedUrisExpire() {
        var manifest = ReceivedManifest(emptyList())
        for (i in 1..20) {
            val change = manifest.append(listOf(uri(i), uri(i + 100)))
            assertTrue(change.delete.isEmpty())
            manifest = ReceivedManifest.decode(change.manifest.encode())
        }
        val change = manifest.append(listOf("content://provider/tree/root/document/new"))
        assertEquals(listOf(uri(1), uri(101)), change.delete)
        assertEquals(20, change.manifest.receipts.size)
        assertEquals(listOf("content://provider/tree/root/document/new"), change.manifest.receipts.last())
        assertFalse(change.delete.contains(uri(999)))
    }

    @Test fun brokenManifestAuthorisesNoDeletion() {
        for (bad in listOf(null, "", "{", "{}", "{\"receipts\":[[]]}",
            "{\"receipts\":[[\"file:///tmp/other\"]]}",
            "{\"receipts\":[[\"content://media/\"]]}",
            "{\"receipts\":[[\"content://media/external/downloads/1\"]],\"unknown\":true}")) {
            val change = ReceivedManifest.decode(bad).append(listOf(uri(500)))
            assertTrue(change.delete.isEmpty())
            assertEquals(listOf(listOf(uri(500))), change.manifest.receipts)
        }
    }

    @Test fun retainedUriIncludingNewestIsNeverDeleted() {
        val old = ReceivedManifest(List(25) { listOf(uri(it)) })
        val change = old.append(listOf(uri(0), uri(0)))
        assertEquals(listOf(uri(0)), change.manifest.receipts.last())
        assertFalse(change.delete.contains(uri(0)))
        assertEquals((1..5).map(::uri), change.delete)
    }

    @Test fun textMigrationIsOnceAndNeedsPriorConsent() {
        val old = NetworkConfig(notice_accepted = true)
        val migrated = old.carryTextPermission()
        assertTrue(migrated.policy.text)
        assertTrue(migrated.text_permission_checked)
        val off = migrated.copy(policy = migrated.policy.copy(text = false))
        assertEquals(off, off.carryTextPermission())
        assertFalse(NetworkConfig().carryTextPermission().policy.text)
        assertFalse(old.copy(share_clipboard = false).carryTextPermission().policy.text)
        assertFalse(old.withoutTrust().carryTextPermission().policy.text)
    }

    @Test fun migratedPermissionIsSavedAndStaysOffAfterRestartAndReset() {
        val dir = java.nio.file.Files.createTempDirectory("flockswitch-text-migration").toFile()
        try {
            identityKeyFile(dir).apply { parentFile!!.mkdirs(); writeText("key") }
            java.io.File(dir, "config.json").writeText(Config(network = NetworkConfig(notice_accepted = true)).toJson())
            val shared = Shared(dir)
            assertTrue(shared.config.value.network.policy.text)
            assertTrue(Shared(dir).config.value.network.policy.text)
            assertTrue(shared.updateConfig { it.copy(network = it.network.copy(policy = it.network.policy.copy(text = false))) })
            assertFalse(Shared(dir).config.value.network.policy.text)
            assertTrue(shared.updateConfig { Config() })
            assertTrue(shared.updateConfig { it.copy(network = it.network.copy(notice_accepted = true)) })
            assertFalse(Shared(dir).config.value.network.policy.text)
        } finally { dir.deleteRecursively() }
    }

    @Test fun kindsRemainIndependentAndExportDropsTextConsent() {
        val n = NetworkConfig(policy = SharePolicy(text = false, files = true))
        assertTrue(n.sharesClipboard())
        assertFalse(n.policy.text)
        val imported = SettingsFile.read(SettingsFile.write(Config(network = n.copy(policy = SharePolicy(text = true))),
            ExportHeader(app = "flockswitch", os = "android"))) as ImportResult.Ok
        assertFalse(imported.config.network.policy.text)
        assertFalse(imported.config.network.carryTextPermission().policy.text)
    }
}
