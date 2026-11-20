package cn.shishu.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KnowledgeMigrationTest {
    private fun legacy(): Snapshot = codec.decodeFromString(javaClass.getResource("/schema1.json")!!.readText())
    @Test fun schemaOnePreservesOriginalRecordsAndNeverGuessesTopicEvidence() {
        val old = legacy(); val next = Migrations.upgrade(old); Validation.snapshot(next)
        assertEquals(6, next.schema); assertEquals(old.media, next.media); assertEquals(old.links, next.links)
        assertEquals(old.providers, next.providers); assertEquals(old.preferences, next.preferences)
        assertEquals(old.memories, next.memories); assertEquals(old.messages, next.messages)
        assertEquals(old.jobs, next.jobs); assertEquals(old.reviews, next.reviews)
        assertEquals(old.items.map { it.sourceIds to it.relatedIds }, next.items.map { it.sourceIds to it.relatedIds })
        assertEquals(old.events.single().detail, next.events.single().detail)
        assertTrue(next.events.single().topicIds.isEmpty()); assertTrue(next.knowledgeLinks.all { it.role == LinkRole.INVOLVED })
        assertEquals(listOf(ItemCollection.WRONG, ItemCollection.NOTE, ItemCollection.CLASSROOM), next.items.map { it.collection })
        assertEquals(next, Migrations.upgrade(next))
    }
    @Test fun exactAliasesShareStableIdWithoutMergingSubtopics() {
        var s = Snapshot(knowledgePoints = listOf(KnowledgePoint(name="导数", aliases=listOf("导函数")))).saveItem(Item(title = "甲", knowledge = listOf("导数", "导数与极值")))
        s = s.saveItem(Item(title = "乙", knowledge = listOf("导函数", "未命名细分")))
        assertEquals(3, s.knowledgePoints.size)
        val derivative = Knowledge.resolve(s.knowledgePoints, "导数")!!
        assertEquals(2, Knowledge.linked(s, derivative.id).size)
        assertEquals(2, Knowledge.forItem(s, s.items.first().id).size)
        assertEquals("待归类", Knowledge.resolve(s.knowledgePoints, "未命名细分")!!.chapter)
        assertNotEquals(derivative.id, Knowledge.resolve(s.knowledgePoints, "导数与极值")!!.id)
    }
    @Test fun collectionsAreIndependentFromQuestionKind() {
        val s = Migrations.upgrade(legacy())
        assertEquals(1, s.search(SearchFilter(collection = ItemCollection.WRONG)).size)
        assertEquals(1, s.search(SearchFilter(collection = ItemCollection.CLASSROOM)).size)
        assertEquals(ItemKind.NOTE, s.search(SearchFilter(collection = ItemCollection.NOTE)).single().kind)
        assertEquals(ItemCollection.SAVED, Item(title = "普通题").collection)
    }
    @Test fun renameKeepsStableRelationshipsAndRejectsAliasCollision() {
        val s = Snapshot().saveItem(Item(title="旧资料", knowledge=listOf("导数"))); val p = s.knowledgePoints.single()
        val next = Knowledge.edit(s, p.copy(name = "导数概述", aliases = listOf("导数", "导函数"), concept = "用户校正内容"))
        assertEquals(p.id, next.knowledgePoints.single { it.id == p.id }.id); assertEquals(s.knowledgeLinks, next.knowledgeLinks)
        assertEquals("用户校正内容", next.knowledgePoints.single { it.id == p.id }.concept)
        assertThrows(IllegalArgumentException::class.java) { Knowledge.edit(next, KnowledgePoint(name = "导函数")) }
    }
    @Test fun editsIncrementInputVersionAndDeletingClearsOnlyOwnedRelations() {
        var s = Snapshot().saveItem(Item(title = "甲", knowledge = listOf("导数")))
        val i = s.items.single(); s = s.saveItem(i.copy(work = "学生过程"))
        assertEquals(2L, s.item(i.id).inputVersion)
        assertEquals(2L, s.saveItem(s.item(i.id)).item(i.id).inputVersion)
        val deleted = s.deleteItem(i.id)
        assertTrue(deleted.knowledgeLinks.isEmpty()); assertEquals(1, deleted.knowledgePoints.size)
        Validation.snapshot(deleted)
    }
    @Test fun recordCodecUpgradesLegacyRowsAndRejectsFutureVersion() {
        val oldRows = RecordCodec.encode(legacy()).filterNot { it.type == "schema" }
        val next = RecordCodec.decode(oldRows)
        assertEquals(Migrations.upgrade(legacy()), next)
        assertEquals(next, RecordCodec.decode(RecordCodec.encode(next)))
        assertThrows(IllegalArgumentException::class.java) { RecordCodec.decode(oldRows + LogicalRecord("schema", "version", null, "7")) }
    }
    @Test fun realSqliteRecordsSurviveUpgradeCommitAndReopen() {
        val root = Files.createTempDirectory("schema-reopen").toFile()
        try {
            System.setProperty("org.sqlite.tmpdir", root.path)
            val url = "jdbc:sqlite:${File(root, "synthetic.db").path}"
            fun write(c: java.sql.Connection, rows: List<LogicalRecord>) {
                c.prepareStatement("INSERT OR REPLACE INTO records(type,id,owner,payload) VALUES(?,?,?,?)").use { st -> rows.forEach {
                    st.setString(1, it.type); st.setString(2, it.id); st.setString(3, it.owner); st.setString(4, it.payload); st.executeUpdate()
                } }
            }
            fun read(c: java.sql.Connection) = c.createStatement().use { st -> st.executeQuery("SELECT * FROM records").use { r -> buildList {
                while (r.next()) add(LogicalRecord(r.getString("type"), r.getString("id"), r.getString("owner"), r.getString("payload")))
            } } }
            DriverManager.getConnection(url).use { c ->
                c.createStatement().use { it.execute("CREATE TABLE records(type TEXT NOT NULL,id TEXT NOT NULL,owner TEXT,payload TEXT NOT NULL, PRIMARY KEY(type,id))"); it.execute("PRAGMA user_version=1") }
                write(c, RecordCodec.encode(legacy()).filterNot { it.type == "schema" })
            }
            DriverManager.getConnection(url).use { c ->
                c.autoCommit = false
                val migrated = RecordCodec.decode(read(c)); write(c, RecordCodec.encode(migrated))
                c.createStatement().use { it.execute("PRAGMA user_version=2") }; c.commit()
            }
            DriverManager.getConnection(url).use { c -> assertEquals(Migrations.upgrade(legacy()), RecordCodec.decode(read(c))) }
        } finally { root.deleteRecursively() }
    }
    @Test fun schemaOneBackupWithImagesUpgradesAndFutureManifestFails() {
        val root = Files.createTempDirectory("schema-backup").toFile()
        try {
            val bytes = byteArrayOf(1, 2, 3)
            fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
            val old = legacy().let { it.copy(media = it.media.map { m -> m.copy(sha256 = hash(bytes)) }) }
            val data = codec.encodeToString(old).toByteArray(); val mediaPath = "media/${old.media.single().file}"
            fun archive(version: Int): ByteArray = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip ->
                val manifest = BackupManifest(schema = version, entries = mapOf("data.json" to BackupEntry(data.size.toLong(), hash(data)), mediaPath to BackupEntry(3, hash(bytes))))
                mapOf("manifest.json" to codec.encodeToString(manifest).toByteArray(), "data.json" to data, mediaPath to bytes).forEach { (k, v) ->
                    zip.putNextEntry(ZipEntry(k)); zip.write(v); zip.closeEntry()
                }
            } }.toByteArray()
            Backup.inspect(archive(1).inputStream(), root).use { staged ->
                assertEquals(Migrations.upgrade(old), staged.snapshot)
                assertArrayEquals(bytes, File(staged.directory, mediaPath).readBytes())
            }
            assertThrows(IllegalArgumentException::class.java) { Backup.inspect(archive(3).inputStream(), root) }
        } finally { root.deleteRecursively() }
    }
    @Test fun invalidKnowledgeGraphAndOrphanLinkAreRejected() {
        val a = KnowledgePoint(name = "A"); val b = KnowledgePoint(name = "B", parentId = a.id)
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(Snapshot(knowledgePoints = listOf(a.copy(parentId = b.id), b))) }
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(Snapshot(knowledgeLinks = listOf(ItemKnowledgeLink(newId(), a.id)))) }
    }
    @Test fun canonicalKnowledgeAndAliasesSearchAndReviewTheSameLinkedItems() {
        val s = Snapshot(knowledgePoints = listOf(KnowledgePoint(name="导数", aliases=listOf("导函数")))).saveItem(Item(title = "合成例题", knowledge = listOf("导数")))
        val topic = s.knowledgePoints.single()
        assertEquals(1, s.search(SearchFilter(query = "导函数")).size)
        assertEquals(1, s.search(SearchFilter(knowledge = topic.name)).size)
        assertEquals(1, ReviewPlanner.choose(s, 5, topic.name).size)
        assertEquals(1, ReviewPlanner.choose(s, 5, topic.id).size)
        assertEquals(1, ReviewPlanner.choose(s, 5, "导函数").size)
    }

}
