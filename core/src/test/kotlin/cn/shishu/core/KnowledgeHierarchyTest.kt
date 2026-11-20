package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class KnowledgeHierarchyTest {
    private fun proposed(s: Snapshot, changes: List<KnowledgeChange>, confidence: Confidence = Confidence.SUPPORTED): Pair<Snapshot,KnowledgeProposal> {
        val queued = KnowledgeRequests.enqueue(s,"按我明确给出的要求整理结构")
        val next = KnowledgeChanges.receive(queued,queued.tasks.last(),KnowledgeReply(changes,confidence=confidence))
        return next to next.knowledgeProposals.last()
    }
    private fun add(local: String,name: String,type: KnowledgeType=KnowledgeType.CONCEPT,parent:String?=null) = KnowledgeChange(KnowledgeOperation.ADD,"本次明确要求",localId=local,
        node=NodeDraft(name,type,parent,conditions=if(type==KnowledgeType.METHOD) "变量满足题中有限定义域" else "",steps=if(type==KnowledgeType.METHOD) "先验证条件，再逐项比较并验算边界" else ""))
    @Test fun emptyRemainsEmptyAcrossAllSchemasReopensCodecAndBackup() {
        for(version in 1..6) {
            var s = Migrations.upgrade(Snapshot(schema=version))
            repeat(2) { s=RecordCodec.decode(RecordCodec.encode(TaskQueue.recover(s))); assertTrue(s.knowledgePoints.isEmpty()) }
            assertEquals(s,codec.decodeFromString<Snapshot>(codec.encodeToString(s)))
            val dir=Files.createTempDirectory("empty-knowledge").toFile()
            try { val out=ByteArrayOutputStream();Backup.write(s,dir,out);Backup.inspect(out.toByteArray().inputStream(),dir).use { assertTrue(it.snapshot.knowledgePoints.isEmpty()) } }
            finally {dir.deleteRecursively()}
        }
    }
    @Test fun actualLegacyNamesNeverExpandPresetPaths() {
        val s=Snapshot().saveItem(Item(title="合成收录",knowledge=listOf("导数"),methods=listOf("端点效应")))
        assertEquals(setOf("导数","端点效应"),s.knowledgePoints.map {it.name}.toSet())
        assertTrue(s.knowledgePoints.all {it.parentId==null})
        assertEquals(KnowledgeType.CANDIDATE,s.knowledgePoints.single {it.name=="端点效应"}.type)
        assertNull(Knowledge.resolve(s.knowledgePoints,"导函数"))
    }
    @Test fun rootTopicMethodGroupAndRealChildHaveStableIdsAndNoEvidence() {
        val (s,p)=proposed(Snapshot(),listOf(add("@root","我的资料",KnowledgeType.DOMAIN),add("@topic","有限比较",KnowledgeType.TOPIC,"@root"),
            add("@group","分支核查",KnowledgeType.METHOD_GROUP,"@topic"),add("@child","按符号逐支验算",KnowledgeType.METHOD,"@group")))
        val n=KnowledgeChanges.apply(s,p.id,true);Validation.snapshot(n)
        val group=n.knowledgePoints.first {it.type==KnowledgeType.METHOD_GROUP};val child=n.knowledgePoints.first {it.type==KnowledgeType.METHOD}
        assertEquals(group.id,child.parentId);assertNull(Mastery.all(n)[group.id]);assertNull(Mastery.all(n)[child.id]!!.score)
        assertTrue(n.methodAttempts.isEmpty());assertEquals(n,KnowledgeChanges.apply(n,p.id,true))
        assertEquals(n,RecordCodec.decode(RecordCodec.encode(n)))
    }
    @Test fun forwardParentsCrossEntriesAndCyclesUseTheSameGraph() {
        val changes=listOf(add("@child","具体比较",KnowledgeType.METHOD,"@group"),add("@group","组",KnowledgeType.METHOD_GROUP),add("@root","交叉入口",KnowledgeType.DOMAIN))
        val (s,p)=proposed(Snapshot(),changes.map {if(it.localId=="@child")it.copy(node=it.node!!.copy(crossParents=listOf("@root")))else it})
        val next=KnowledgeChanges.apply(s,p.id,true);assertEquals(1,next.knowledgePoints.first {it.type==KnowledgeType.METHOD}.crossParents.size)
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),listOf(add("@a","A",parent="@b"),add("@b","B",parent="@a")))}
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),listOf(add("@a","A",parent=newId())))}
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),(0..32).map {add("@n$it","第${it}层",parent=if(it==0)null else "@n${it-1}")})}
    }
    @Test fun modelCannotConfirmForgeIdentityOrWritePerformance() {
        val reply=KnowledgeReply(listOf(add("@one","一个概念")),confidence=Confidence.SUPPORTED)
        for(extra in listOf("score","H","attempts","userConfirmed","sql","shell")) assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.parse(codec.encodeToString(reply).dropLast(1)+",\"$extra\":1}")}
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.parse(codec.encodeToString(reply.copy(confidence=Confidence.CONFIRMED)))}
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),listOf(add(newId(),"伪造UUID")))}
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),listOf(add("@x","模糊方法",KnowledgeType.METHOD).copy(node=NodeDraft("方法",KnowledgeType.METHOD))))}
        assertThrows(IllegalArgumentException::class.java){proposed(Snapshot(),(0..40).map{add("@n$it","n$it")})}
    }
    @Test fun lateAndDuplicateApplicationsNeverOverwriteCurrentCatalog() {
        val (s,p)=proposed(Snapshot(),listOf(add("@one","同一概念")))
        val newer=Knowledge.edit(s,KnowledgePoint(name="用户后来建立"))
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.apply(newer,p.id,true)}
        val concurrent=KnowledgeRequests.enqueue(s,"另一个明确要求")
        val two=KnowledgeChanges.receive(concurrent,concurrent.tasks.last(),p.reply)
        val applied=KnowledgeChanges.apply(two,p.id,true)
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.apply(applied,two.knowledgeProposals.last().id,true)}
        assertEquals(1,applied.knowledgePoints.size)
        assertEquals(ProposalState.STALE,CatalogState.reconcile(two,applied).knowledgeProposals.last().state)
    }
    @Test fun archiveDoesNotReseedAndRequiresExplicitChildHandling() {
        val (s,p)=proposed(Snapshot(),listOf(add("@a","上层"),add("@b","下层",parent="@a")))
        val n=KnowledgeChanges.apply(s,p.id,true);val parent=n.knowledgePoints.first {it.name=="上层"}
        val archive=KnowledgeChange(KnowledgeOperation.ARCHIVE,"移出活动树",ref=parent.id,expectedRevision=parent.revision)
        assertThrows(IllegalArgumentException::class.java){proposed(n,listOf(archive))}
        val (q,ap)=proposed(n,listOf(archive.copy(subtree=true)));val removed=KnowledgeChanges.apply(q,ap.id,true)
        val sync=removed.saveItem(Item(title="有历史标签",knowledge=listOf("上层","下层")))
        assertEquals(2,sync.knowledgePoints.size);assertTrue(sync.knowledgePoints.all {it.archived})
        assertTrue(Knowledge.resolve(sync.knowledgePoints,"上层")==null)
    }
    @Test fun fingerprintFixtureExportUsesOnlySyntheticOldNodes() {
        val nodes=LegacyMethodFixture.seeds + LegacyConceptFixture.seeds + LegacyConceptFixture.seeds.map {it.copy(parentId=MethodCatalog.id("unclassified"))}
        val lines=nodes.map {p -> val hash=java.security.MessageDigest.getInstance("SHA-256").digest(codec.encodeToString(p).toByteArray()).joinToString(""){"%02x".format(it)}; "${p.id} $hash" }
        java.io.File("build/legacy-preset-fingerprints.txt").writeText(lines.joinToString("\n"))
        assertEquals(55,lines.size)
    }
}
