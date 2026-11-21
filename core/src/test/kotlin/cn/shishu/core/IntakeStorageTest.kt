package cn.shishu.core

import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test

class IntakeStorageTest {
    private fun read(connection:Connection):Snapshot = connection.createStatement().use { statement ->
        statement.executeQuery("SELECT type,id,owner,payload FROM records").use { rows -> RecordCodec.decode(buildList {
            while(rows.next()) add(LogicalRecord(rows.getString(1),rows.getString(2),rows.getString(3),rows.getString(4)))
        }) }
    }
    private fun write(connection:Connection,state:Snapshot,fail:Boolean=false) {
        Validation.snapshot(state)
        connection.prepareStatement("INSERT OR REPLACE INTO records VALUES(?,?,?,?)").use { insert ->
            RecordCodec.encode(state).forEach { row ->
                insert.setString(1,row.type);insert.setString(2,row.id);insert.setString(3,row.owner);insert.setString(4,row.payload);insert.executeUpdate()
                if(fail && row.type=="item" && state.item(row.id).sourceIds.isNotEmpty()) error("合成注入：已写第一道子题，事务尚未提交")
            }
        }
    }
    @Test fun sqliteRollbackThenConcurrentCommandsAndDatabaseReopen() {
        val directory=Files.createTempDirectory("receipt-synthetic").toFile();val pool=Executors.newFixedThreadPool(2)
        try {
            val url="jdbc:sqlite:${directory.resolve("fixture.db")}";val initial=pageFixture();val receipt=initial.receipts.single();val selected=receipt.targets.take(2).map { it.itemId }.toSet()
            DriverManager.getConnection(url).use { connection ->
                connection.createStatement().use { it.execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))") }
                connection.autoCommit=false;write(connection,initial);connection.commit()
                assertThrows(IllegalStateException::class.java){write(connection,IntakeBodies.saveBodies(read(connection),receipt.id,1,selected,newId()).snapshot,true)}
                connection.rollback();assertEquals(initial,read(connection))
            }
            val gate=CountDownLatch(1); val mutex=Any();val operations=List(2){ pool.submit<List<String>> {
                gate.await();synchronized(mutex) { DriverManager.getConnection(url).use { connection -> connection.autoCommit=false
                    val before=read(connection);val saved=IntakeBodies.saveBodies(before,receipt.id,1,selected,newId())
                    write(connection,TaskQueue.reconcile(before,saved.snapshot));connection.commit();saved.ids
                } }
            } };gate.countDown();operations.forEach { assertEquals(selected,it.get().toSet()) }
            DriverManager.getConnection(url).use { connection -> val result=read(connection);assertEquals(3,result.items.size);assertEquals(1,result.dialogues.single().applications.size)
                assertEquals("合成条件 6",result.item(receipt.targets[1].itemId).text);assertEquals(1,result.tasks.size);assertEquals(receipt.targets[1].itemId,LibraryProjector().update(result).index.search(SearchFilter(query="第6题")).single().item.id)
            }
        } finally {pool.shutdownNow();directory.deleteRecursively()}
    }

    @Test fun recropStartsSeparateReceiptWithoutStealingPriorResultsOrMedia() {
        val start=pageFixture();val old=start.receipts.single();val first=old.targets.first()
        val saved=IntakeBodies.saveBodies(start,old.id,1,setOf(first.itemId),newId()).snapshot
        val active=TaskQueue.reconcile(saved,Captures.begin(saved,saved.item(old.sourceId)));val media=active.media.single()
        val recrop=Captures.recrop(active,old.sourceId,media.id);val spec=CropSpec(CropRect(.1f,.1f,.9f,.9f));val id=newId()
        val cropped=TaskQueue.reconcile(recrop,Captures.confirmImage(recrop,recrop.pendingImages.single().id,Media(id,"$id.png","f".repeat(64),1,"image/png",media.id,spec),spec,false))
        val result=TaskQueue.reconcile(cropped,Captures.finish(cropped,old.sourceId));Validation.snapshot(result)
        assertEquals(2,result.receipts.size);assertEquals(media.id,result.receipts.first().images.single().effectiveMediaId);assertEquals(id,result.receipts.last().images.single().effectiveMediaId)
        assertEquals("合成条件 5",result.item(first.itemId).text);assertTrue(result.receipts.last().targets.isEmpty());assertTrue(result.referencedMedia().containsAll(listOf(media.id,id)))
        assertThrows(IllegalArgumentException::class.java){IntakeBodies.saveBodies(result,old.id,2,setOf(old.targets.last().itemId),newId())}
    }

    @Test fun restoredReceiptDoesNotResurrectLinkEvidenceOrAuthorization() {
        val base=pageFixture();val receipt=base.receipts.single();val target=receipt.targets.first();val saved=IntakeBodies.saveBodies(base,receipt.id,1,setOf(target.itemId),newId()).snapshot
        val point=KnowledgePoint(name="合成概念");val link=ItemKnowledgeLink(target.itemId,point.id,LinkRole.INVOLVED);val event=LearningEvent(itemId=target.itemId,kind=EvidenceKind.STUCK,detail="合成自述")
        val backup=saved.copy(knowledgePoints=listOf(point),knowledgeLinks=listOf(link),events=listOf(event))
        val current=Learning.excludeEvent(backup,event.id).copy(knowledgeLinks=listOf(link.copy(userEdited=true,active=false)))
        val restored=KnowledgeRestoration.prepare(backup,current);val enabled=restored.copy(preferences=restored.preferences.copy(autoAnalysis=true,autoConsent=true))
        assertFalse(restored.receipts.single().directoryAllowed);assertTrue(restored.evidenceEvents().isEmpty());assertFalse(restored.knowledgeLinks.single().active)
        assertEquals(enabled,IntakeDirectory.continueLocal(enabled,receipt.id));assertEquals(TaskStatus.PAUSED,restored.tasks.single().status)
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(saved.copy(dialogues=emptyList())) }
        val legacy=Snapshot(schema=6,items=listOf(Item(title="旧页"))).let { TaskQueue.enqueue(it.copy(preferences=Preferences(autoAnalysis=true,autoConsent=true)),TaskKind.ORGANIZE,it.items.single().id,automatic=true) }
        val migrated=Migrations.upgrade(legacy);assertEquals(TaskStatus.PAUSED,migrated.tasks.single().status);assertTrue(migrated.receipts.isEmpty());assertEquals(migrated,TaskQueue.claim(migrated,migrated.tasks.single().id,"old"))
    }

    @Test fun zipRoundTripKeepsPartialReceiptAndValidatedImage() {
        val directory=Files.createTempDirectory("intake-zip-synthetic").toFile()
        try {
            val page=pageFixture();val media=page.media.single();val file=directory.resolve(media.file)
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(3,4,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",file)
            val receipt=page.receipts.single();val chosen=receipt.targets.take(2).map { it.itemId }.toSet()
            val state=IntakeBodies.saveBodies(page.copy(media=listOf(media.copy(size=file.length(),sha256=Backup.sha(file)))),receipt.id,1,chosen,newId()).snapshot
            val archive=java.io.ByteArrayOutputStream();Backup.write(state,directory,archive)
            Backup.inspect(archive.toByteArray().inputStream(),directory).use { staged ->
                assertEquals(state.receipts,staged.snapshot.receipts)
                assertEquals(chosen,IntakeProjector.all(staged.snapshot).getValue(receipt.sourceId).openIds.toSet())
                assertEquals(Backup.sha(file),Backup.sha(staged.directory.resolve("media/${media.file}")))
                val restored=KnowledgeRestoration.prepare(staged.snapshot,Snapshot());Validation.snapshot(restored)
                assertFalse(restored.preferences.autoConsent);assertEquals(BodyState.PENDING,restored.receipts.single().targets.last().body)
                assertEquals(receipt.sourceId,restored.item(receipt.targets[1].itemId).sourceIds.single())
            }
        } finally {directory.deleteRecursively()}
    }

    @Test fun manualArchiveIsNotBoundToAnUnrelatedRestoredLocalOnlyReceipt() {
        val point=KnowledgePoint(name="合成人工节点");val note=Item(text="仅本机")
        val local=completeIntake(Snapshot(knowledgePoints=listOf(point)),note)
        val restored=KnowledgeRestoration.prepare(local,Snapshot());val proposed=KnowledgeActions.archive(restored,point,false)
        val applied=KnowledgeActions.accept(proposed,proposed.knowledgeProposals.single().id)
        assertFalse(applied.knowledgePoints.single().active);assertEquals(restored.receipts,applied.receipts);assertTrue(applied.tasks.isEmpty())
    }
}
