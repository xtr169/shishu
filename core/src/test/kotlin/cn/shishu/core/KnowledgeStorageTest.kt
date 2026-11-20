package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

class KnowledgeStorageTest {
    private fun sample():Snapshot {
        val p=KnowledgePoint(name="原具体方法",type=KnowledgeType.METHOD,conditions="有限合法区间",methods="逐点核算")
        val item=Item(title="合成资料",text="有限比较")
        var s=MethodLearning.record(Snapshot(items=listOf(item),knowledgePoints=listOf(p)),item.id,listOf(MethodPerformance(p.id,MethodOutcome.BLOCKED,evidence="自述卡点")),time=1_700_000_000_000)
        s=KnowledgeActions.child(s,p,"细化方法","参数分支明确","分支逐项代入验算")
        s=KnowledgeActions.accept(s,s.knowledgeProposals.last().id)
        val child=s.knowledgePoints.single {it.parentId==p.id}
        s=MethodLearning.revise(s,s.methodAttempts.single().id,listOf(s.methodAttempts.single().performances.single().copy(methodId=child.id)),"逐条明确归属")
        s=KnowledgeActions.archive(s,child,true);s=KnowledgeActions.accept(s,s.knowledgeProposals.last().id)
        s=KnowledgeRequests.enqueue(s,"继续核对此处",listOf(item.id),listOf(p.id))
        return s.also(Validation::snapshot)
    }
    @Test fun fullRecordAndBackupRoundTripRetainsProposalHistoryTombstonesAndEvidenceTimes() {
        val s=sample();val root=Files.createTempDirectory("structure-backup").toFile()
        try {
            assertEquals(s,RecordCodec.decode(RecordCodec.encode(s)))
            val bytes=ByteArrayOutputStream().also {Backup.write(s,root,it)}.toByteArray()
            Backup.inspect(bytes.inputStream(),root).use {staged->
                assertEquals(s,staged.snapshot);assertEquals(1_700_000_000_000,s.methodAttempts.single().time)
                val restored=KnowledgeRestoration.prepare(staged.snapshot,Snapshot(),time=2_000_000_000_000)
                assertEquals(s.methodAttempts,restored.methodAttempts);assertEquals(s.knowledgePoints,restored.knowledgePoints)
                assertEquals(TaskStatus.PAUSED,restored.tasks.last().status);assertFalse(restored.preferences.autoConsent);assertFalse(restored.preferences.autoAnalysis)
                assertEquals(s.knowledgeHistory,restored.knowledgeHistory)
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun pendingProposalAndLeasesNeverRestoreAsExecutableAuthorization() {
        var s=KnowledgeRequests.enqueue(Snapshot(),"明确建立一个概念")
        s=TaskQueue.claim(s,s.tasks.last().id,"old-lease")
        s=KnowledgeChanges.receive(s,s.tasks.last(),KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"明确要求",localId="@one",node=NodeDraft("概念",KnowledgeType.CONCEPT))),confidence=Confidence.SUPPORTED))
        val restored=KnowledgeRestoration.prepare(s,Snapshot(),time=100)
        assertEquals(ProposalState.STALE,restored.knowledgeProposals.single().state);assertEquals(TaskStatus.PAUSED,restored.tasks.single().status);assertEquals("",restored.tasks.single().lease)
        assertFalse(TaskQueue.owns(restored,s.tasks.single().id,"old-lease"))
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.accept(restored,s.knowledgeProposals.single().id)}
    }
    @Test fun oldBackupCannotReviveLocallyArchivedIdentityOrPreset() {
        val old=LegacyMethodFixture.snapshot();var clean=LegacyPresets.proposeCleanup(old);clean=KnowledgeActions.accept(clean,clean.knowledgeProposals.last().id)
        val restored=KnowledgeRestoration.prepare(old,clean,time=100)
        assertTrue(restored.knowledgePoints.all {!it.active});assertEquals(clean.knowledgePoints.map {it.id}.toSet(),restored.knowledgePoints.map {it.id}.toSet())
        assertTrue(restored.knowledgeHistory.isNotEmpty());assertEquals(restored,RecordCodec.decode(RecordCodec.encode(restored)))
        val sync=restored.saveItem(Item(title="恢复后出现旧标签",methods=listOf("端点效应")))
        assertEquals(restored.knowledgePoints,sync.knowledgePoints);assertTrue(sync.methodLinks.isEmpty())
    }
    @Test fun allFiveLegacySchemasPreserveUsedStableIdsAliasesAttemptsAndHistory() {
        for(version in 1..5){val current=sample();val old=current.copy(schema=version)
            val next=Migrations.upgrade(old);assertEquals(6,next.schema)
            assertEquals(current.methodAttempts,next.methodAttempts);assertEquals(current.knowledgePoints,next.knowledgePoints)
            assertEquals(current.knowledgeHistory,next.knowledgeHistory);assertEquals(current.knowledgeProposals,next.knowledgeProposals)
            assertEquals(next,Migrations.upgrade(next));Validation.snapshot(next)
        }
    }
    @Test fun hostSqliteCommitsReopensAndRollsBackFailedBatch() {
        val root=Files.createTempDirectory("hierarchy-sqlite").toFile()
        try {System.setProperty("org.sqlite.tmpdir",root.path);val url="jdbc:sqlite:${File(root,"synthetic.db")}";val s=sample()
            fun write(c:java.sql.Connection,state:Snapshot){c.prepareStatement("INSERT OR REPLACE INTO records VALUES(?,?,?,?)").use {st->RecordCodec.encode(state).forEach {r->st.setString(1,r.type);st.setString(2,r.id);st.setString(3,r.owner);st.setString(4,r.payload);st.executeUpdate()}}}
            fun read(c:java.sql.Connection)=c.createStatement().use {st->st.executeQuery("SELECT * FROM records").use {rs->buildList {while(rs.next())add(LogicalRecord(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)))}}}
            DriverManager.getConnection(url).use {c->c.createStatement().use {it.execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))");it.execute("PRAGMA user_version=6")};c.autoCommit=false;write(c,s);c.commit()}
            DriverManager.getConnection(url).use {c->assertEquals(s,RecordCodec.decode(read(c)));c.autoCommit=false
                try {write(c,s.copy(knowledgePoints=s.knowledgePoints+KnowledgePoint(name="应当回滚")));error("模拟事务失败")}catch(_:IllegalStateException){c.rollback()}}
            DriverManager.getConnection(url).use {c->assertEquals(s,RecordCodec.decode(read(c)))}
        }finally{root.deleteRecursively()}
    }
    @Test fun oversizedContextAndFutureLogicalSchemaAreExplicitlyRejected() {
        val nodes=(0..30).map {KnowledgePoint(name="大文本$it",concept="条件".repeat(6000))}
        assertThrows(IllegalArgumentException::class.java){KnowledgeRequests.enqueue(Snapshot(knowledgePoints=nodes),"整理这些内容")}
        assertThrows(IllegalArgumentException::class.java){RecordCodec.decode(RecordCodec.encode(Snapshot(schema=7)))}
        val node=KnowledgePoint(name="活动")
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.parse(codec.encodeToString(KnowledgeReply(List(41){KnowledgeChange(KnowledgeOperation.ADD,"依据",localId="@n$it",node=NodeDraft(node.name+it,KnowledgeType.CONCEPT))}))) }
    }
    @Test fun hierarchyProjectionHasBoundedPagesAndMessageDeltasDoNotRebuildIndex() {
        val start=System.nanoTime();val root=KnowledgePoint(name="合成自定义根",type=KnowledgeType.DOMAIN)
        val nodes=listOf(root)+(0 until 5000).map {KnowledgePoint(name="合成节点$it",parentId=root.id)}
        val s=Snapshot(knowledgePoints=nodes);val p=KnowledgeTreeProjector();val index=p.update(s)
        val built=(System.nanoTime()-start)/1_000_000;val changes=System.nanoTime()
        repeat(100){assertSame(index,p.update(s.copy(messages=listOf(Message(role="assistant",text="$it")))))}
        val delta=(System.nanoTime()-changes)/1_000_000;assertEquals(1,p.builds)
        val queryStart=System.nanoTime();val page=index.page(root.id);assertEquals(100,page.nodes.size);assertEquals(5000,page.total)
        assertEquals(100,index.page(root.id,offset=100).nodes.size);assertTrue(index.page(root.id,query="4999").nodes.single().name.endsWith("4999"))
        val query=(System.nanoTime()-queryStart)/1_000_000
        println("SYNTHETIC hierarchy: 5001 nodes; build=${built}ms; 100 message deltas=${delta}ms/0 rebuild; bounded page/search=${query}ms; not Android frames")
        assertTrue(built+delta+query<15000)
    }
    @Test fun projectionSeparatesArchivedChildrenAndCrossEntrancesWithoutCopies() {
        val a=KnowledgePoint(name="甲",type=KnowledgeType.DOMAIN);val b=KnowledgePoint(name="乙",type=KnowledgeType.DOMAIN)
        val child=KnowledgePoint(name="子节点",parentId=a.id,crossParents=listOf(b.id));val archived=KnowledgePoint(name="归档",parentId=a.id,archived=true)
        val index=KnowledgeTreeIndex(listOf(a,b,child,archived))
        assertEquals(child.id,index.page(a.id).nodes.single().id);assertEquals(child.id,index.page(b.id).nodes.single().id)
        assertEquals(listOf(archived),index.page(history=true).nodes);assertEquals(2,index.page().total)
    }
}
