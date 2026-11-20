package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlinx.serialization.encodeToString

class CaptureMigrationTest {
    @Test fun schemaTwoSQLiteRecordsUpgradeAndDraftReopensWithoutScheduling() {
        val root = Files.createTempDirectory("capture-sqlite").toFile()
        try {
            System.setProperty("org.sqlite.tmpdir", root.path)
            val url = "jdbc:sqlite:${File(root,"synthetic.db").path}"
            val id = newId(); val p = Provider(model="existing",effort="max",outputTokens=524288,timeoutSeconds=6000)
            fun write(c: java.sql.Connection, rows: List<LogicalRecord>) {
                c.createStatement().use { it.execute("DELETE FROM records") }
                c.prepareStatement("INSERT INTO records(type,id,owner,payload) VALUES(?,?,?,?)").use { st -> rows.forEach {
                    st.setString(1,it.type);st.setString(2,it.id);st.setString(3,it.owner);st.setString(4,it.payload);st.executeUpdate()
                } }
            }
            fun read(c: java.sql.Connection): List<LogicalRecord> = c.createStatement().use { st -> st.executeQuery("SELECT * FROM records").use { r -> buildList {
                while(r.next()) add(LogicalRecord(r.getString(1),r.getString(2),r.getString(3),r.getString(4)))
            } } }
            DriverManager.getConnection(url).use { c ->
                c.createStatement().use { it.execute("CREATE TABLE records(type TEXT NOT NULL,id TEXT NOT NULL,owner TEXT,payload TEXT NOT NULL,PRIMARY KEY(type,id))");it.execute("PRAGMA user_version=2") }
                write(c,listOf(LogicalRecord("schema","version",null,"2"),LogicalRecord("item",id,null,"""{"id":"$id","title":"旧资料","text":"旧题干"}"""),
                    LogicalRecord("provider",p.id,null,codec.encodeToString(p)),LogicalRecord("preferences","settings",null,codec.encodeToString(Preferences(defaultProviderId=p.id,autoAnalysis=true,autoConsent=true)))))
            }
            DriverManager.getConnection(url).use { c ->
                val migrated=RecordCodec.decode(read(c));assertEquals(6, migrated.schema);assertEquals(p,migrated.providers.single())
                var draft=TaskQueue.reconcile(migrated,Captures.begin(migrated,migrated.item(id)))
                draft=TaskQueue.reconcile(draft,draft.saveItem(draft.item(id).copy(work="追加过程")))
                draft=TaskQueue.reconcile(draft,Captures.reserve(draft,id,listOf("content://synthetic/pending")))
                c.autoCommit=false;write(c,RecordCodec.encode(draft));c.createStatement().use { it.execute("PRAGMA user_version=3") };c.commit()
            }
            DriverManager.getConnection(url).use { c ->
                val recovered=TaskQueue.recover(RecordCodec.decode(read(c)))
                assertEquals("旧题干",recovered.item(id).text);assertEquals("追加过程",recovered.item(id).work)
                assertEquals(PendingImageState.FAILED,recovered.pendingImages.single().state)
                assertTrue(Captures.blocked(recovered,id));assertTrue(TaskQueue.reconcile(recovered,recovered).tasks.isEmpty())
                assertEquals(p,recovered.providers.single())
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun legacyMultiRoleLinksBecomeTraceableMixedWithoutChoosingAnAuthor() {
        val item=Item(title="旧混合图");val media=Media(file="${newId()}.png",sha256="0".repeat(64),size=1,mime="image/png")
        val old=Snapshot(schema=2,items=listOf(item),media=listOf(media),links=listOf(ItemMedia(item.id,media.id,MediaRole.QUESTION),ItemMedia(item.id,media.id,MediaRole.WORK)))
        val upgraded=Migrations.upgrade(old);Validation.snapshot(upgraded)
        assertEquals(MediaRole.MIXED,upgraded.links.single().role)
        assertEquals(listOf(MediaRole.QUESTION,MediaRole.WORK),upgraded.links.single().legacyRoles)
        assertFalse(upgraded.links.single().userRole);assertEquals(ImageChoice.UNCONFIRMED,upgraded.links.single().choice)
    }
    @Test fun mergingConflictingCropsRefusesToSilentlyDiscardOneSelection() {
        val first=Item(title="甲");val second=Item(title="乙");val source=newId()
        val s=Snapshot(items=listOf(first,second),links=listOf(
            ItemMedia(first.id,source,effectiveMediaId=newId(),choice=ImageChoice.CROPPED,crop=CropSpec(CropRect(0f,0f,.5f,1f))),
            ItemMedia(second.id,source,effectiveMediaId=newId(),choice=ImageChoice.CROPPED,crop=CropSpec(CropRect(.5f,0f,1f,1f)))))
        assertThrows(IllegalArgumentException::class.java) { s.merge(listOf(first.id,second.id),"合并") }
        assertEquals(2,s.links.size);assertTrue(s.items.none { it.archived })
    }
    @Test fun manualRevisionOfOldAutomaticEvidenceSurvivesNewInputVersion() {
        val s=Snapshot().saveItem(Item(title="题",knowledge=listOf("导数")));val item=s.items.single();val topic=s.knowledgePoints.single().id
        val analysis=ItemAnalysis(itemId=item.id,inputVersion=1,taskId=newId(),confidence=Confidence.SUPPORTED)
        val e=LearningEvent(itemId=item.id,kind=EvidenceKind.STUCK,detail="旧AI证据",topicIds=listOf(topic),origin=EvidenceOrigin.AI_INFERENCE,analysisId=analysis.id,inputVersion=1)
        val revised=Assessments.reviseEvent(s.copy(analyses=listOf(analysis),events=listOf(e)),e.id,listOf(topic),EvidenceKind.INDEPENDENT_CORRECT,"我已独立重做")
        val changed=revised.saveItem(revised.item(item.id).copy(work="新的完整过程"))
        assertEquals(EvidenceOrigin.USER_CORRECTION,changed.evidenceEvents().single().origin)
        assertNull(changed.evidenceEvents().single().inputVersion);assertEquals(EvidenceKind.INDEPENDENT_CORRECT,changed.evidenceEvents().single().kind)
    }
    @Test fun legacyImageAnalysisDoesNotTurnAnUntrackedManualTitleIntoAiInput() {
        val item = Item(title="我为这题起的名字", text="旧模型识别题干", originalText="")
        val media = Media(file="${newId()}.png",sha256="0".repeat(64),size=1,mime="image/png")
        val analysis = ItemAnalysis(itemId=item.id,inputVersion=1,taskId=newId())
        val old = Snapshot(schema=2,items=listOf(item),media=listOf(media),analyses=listOf(analysis),links=listOf(ItemMedia(item.id,media.id)))
        val migrated = Migrations.upgrade(old)
        assertFalse(migrated.item(item.id).aiFilledTitle)
        val confirmed = migrated.copy(links=migrated.links.map { it.copy(choice=ImageChoice.WHOLE,effectiveMediaId=media.id) })
        val full = ImageInputs.fullText(confirmed,item.id)
        assertTrue(full.contains("我为这题起的名字"));assertFalse(full.contains("旧模型识别题干"))
    }
    @Test fun backupCannotAuthorizeReopeningAnExternalUriEvenWithALocalOriginalReference() {
        val item=Item(title="恢复草稿");val media=Media(file="${newId()}.png",sha256="0".repeat(64),size=1,mime="image/png")
        val open=Captures.begin(Snapshot(items=listOf(item),media=listOf(media)),item)
        val s=open.copy(pendingImages=listOf(
            PendingImage(itemId=item.id,sourceUri="content://untrusted/arbitrary",state=PendingImageState.COPYING),
            PendingImage(itemId=item.id,originalMediaId=media.id,sourceUri="file:///untrusted/arbitrary",state=PendingImageState.FAILED)))
        val restored=Captures.fromBackup(s);Validation.snapshot(restored)
        assertTrue(restored.pendingImages.all { it.sourceUri.isBlank() })
        assertEquals(PendingImageState.FAILED,restored.pendingImages[0].state)
        assertEquals(PendingImageState.CROP,restored.pendingImages[1].state)
        assertEquals(media.id,restored.pendingImages[1].originalMediaId)
        assertTrue(Captures.blocked(restored,item.id));assertTrue(TaskQueue.reconcile(restored,restored).tasks.isEmpty())
    }
}
