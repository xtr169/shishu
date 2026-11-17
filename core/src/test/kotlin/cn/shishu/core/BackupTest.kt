package cn.shishu.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.*

class BackupTest {
    private fun entries(bytes: ByteArray): LinkedHashMap<String, ByteArray> = linkedMapOf<String, ByteArray>().also { map ->
        ZipInputStream(bytes.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; map[e.name] = z.readBytes() } }
    }
    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z ->
        entries.forEach { (name, value) -> z.putNextEntry(ZipEntry(name)); z.write(value); z.closeEntry() }
    } }.toByteArray()
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun fixture(block: (File, Snapshot, ByteArray) -> Unit) {
        val root = Files.createTempDirectory("shishu-backup-test").toFile()
        try {
            val data = "test image bytes".toByteArray(); val id = newId(); val file = File(root, "$id.jpg").apply { writeBytes(data) }
            val media = Media(id = id, file = file.name, sha256 = Backup.sha(file), size = file.length(), mime = "image/jpeg")
            val item = Item(title = "原始资料", text = "定义域 x>0")
            val state = Snapshot(items = listOf(item), media = listOf(media), links = listOf(ItemMedia(item.id, media.id)))
            val output = ByteArrayOutputStream(); Backup.write(state, root, output)
            block(root, state, output.toByteArray())
        } finally { root.deleteRecursively() }
    }
    @Test fun logicalRoundTripIncludesMediaButNoCredentialStore() = fixture { root, state, bytes ->
        Backup.inspect(bytes.inputStream(), root).use { staged ->
            assertEquals(state, staged.snapshot)
            assertArrayEquals(File(root, state.media.single().file).readBytes(), File(staged.directory, "media/${state.media.single().file}").readBytes())
        }
        assertEquals(setOf("data.json", "manifest.json", "media/${state.media.single().file}"), entries(bytes).keys)
        val data = entries(bytes).getValue("data.json").toString(Charsets.UTF_8)
        assertFalse(data.contains("apiKey")); assertFalse(data.contains("encrypted_provider_keys"))
    }
    @Test fun corruptedAndMissingMediaFailWithoutTouchingExistingFiles() = fixture { root, _, bytes ->
        val sentinel = File(root, "existing-study.txt").apply { writeText("original") }
        val contents = entries(bytes); val media = contents.keys.first { it.startsWith("media/") }
        val corrupt = contents.toMutableMap().apply { this[media] = "corrupted".toByteArray() }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(zip(corrupt).inputStream(), root) }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(zip(contents - media).inputStream(), root) }
        assertEquals("original", sentinel.readText())
        assertTrue(root.listFiles()!!.none { it.name.startsWith("restore-") })
    }
    @Test fun traversalAbsoluteAndUnlistedEntriesAreRejected() = fixture { root, _, bytes ->
        for (name in listOf("../escape.jpg", "/absolute.jpg", "media/../../escape", "keys.json", "media\\escape.jpg")) {
            val altered = entries(bytes).apply { put(name, byteArrayOf(1)) }
            assertThrows(IllegalArgumentException::class.java) { Backup.inspect(zip(altered).inputStream(), root) }
        }
    }
    @Test fun invalidVersionAndDuplicateRecordIdsAreRejectedEvenWithValidDigest() = fixture { root, state, bytes ->
        val invalids = listOf(state.copy(schema = 2), state.copy(items = state.items + state.items.single()),
            state.copy(links = listOf(ItemMedia(newId(), state.media.single().id))))
        for (invalid in invalids) {
            val contents = entries(bytes); val data = codec.encodeToString(invalid).toByteArray()
            val manifest = codec.decodeFromString<BackupManifest>(contents.getValue("manifest.json").toString(Charsets.UTF_8))
            contents["data.json"] = data
            contents["manifest.json"] = codec.encodeToString(manifest.copy(entries = manifest.entries + ("data.json" to BackupEntry(data.size.toLong(), hash(data))))).toByteArray()
            assertThrows(IllegalArgumentException::class.java) { Backup.inspect(zip(contents).inputStream(), root) }
        }
    }
    @Test fun oversizedExpansionIsStoppedBeforeParsing() = fixture { root, _, bytes ->
        val altered = entries(bytes).apply { this["data.json"] = ByteArray(8 * 1024 * 1024 + 1) { 32 } }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(zip(altered).inputStream(), root) }
    }
    @Test fun sourceCyclesAreRejected() {
        val first = Item(title = "一"); val second = Item(title = "二", sourceIds = listOf(first.id))
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(Snapshot(items = listOf(first.copy(sourceIds = listOf(second.id)), second))) }
    }
    @Test fun duplicateZipNamesAreRejected() = fixture { root, _, bytes ->
        val altered = entries(bytes).apply { put("datu.json", "{}".toByteArray()) }
        val raw = zip(altered)
        val needle = "datu.json".toByteArray()
        for (index in 0..raw.size - needle.size) {
            if (needle.indices.all { raw[index + it] == needle[it] }) raw[index + 3] = 'a'.code.toByte()
        }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(raw.inputStream(), root) }
    }
}
