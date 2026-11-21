package cn.shishu.core

import cn.shishu.core.ReviewDialogueTest.Companion.tx
import cn.shishu.core.ReviewDialogueTest.Companion.applyFields
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

class MethodStorageDialogueTest {
    private val first=MethodCatalog.id("endpoint");private val second=MethodCatalog.id("homogenize");private val t=1_700_000_000_000L
    private fun fixture():Snapshot {
        var s=LegacyMethodFixture.snapshot(Snapshot(items=listOf(Item(title="合成A",text="不同条件A"),Item(title="合成B",text="不同条件B"))))
        s.items.forEachIndexed { i,item->s=MethodLearning.record(s,item.id,listOf(MethodPerformance(first,MethodOutcome.SUCCESS,basis=AttemptBasis.WORK_SHOWN,evidence="使用该方法")),"使用该方法",t+i*3*Mastery.DAY) }
        return s
    }
    @Test fun fullBackupAndRecordRoundTripRetainsTreeCrossLinksAttemptsRevisionsAndAlgorithm() {
        var s=fixture();val p=s.knowledgePoints.first {it.id==first}
        s=Knowledge.edit(s,p.copy(crossParents=listOf(MethodCatalog.id("algebra"))))
        val a=s.methodAttempts.last();s=MethodLearning.revise(s,a.id,a.performances.map {it.copy(assistance=Assistance.HINT)},"核对提示")
        val at=t+5*Mastery.DAY;val expected=Mastery.all(s,at)
        assertEquals(s,RecordCodec.decode(RecordCodec.encode(s)))
        val root=Files.createTempDirectory("method-backup").toFile()
        try {val bytes=ByteArrayOutputStream().also {Backup.write(s,File(root,"media"),it)}.toByteArray()
            Backup.inspect(bytes.inputStream(),root).use {assertEquals(s,it.snapshot);assertEquals(expected,Mastery.all(it.snapshot,at))}
        } finally {root.deleteRecursively()}
    }
    @Test fun hostSqliteUpgradesAllPreviousLogicalSchemasAndReopens() {
        val root=Files.createTempDirectory("method-sqlite").toFile()
        try {System.setProperty("org.sqlite.tmpdir",root.path)
            for(version in 1..4) {
                val original=Snapshot(schema=version,items=listOf(Item(title="合成旧资料",methods=listOf("端点效应","旧模糊标签"))))
                val url="jdbc:sqlite:${File(root,"v$version.db")}"
                fun write(c:java.sql.Connection,s:Snapshot){c.prepareStatement("INSERT OR REPLACE INTO records VALUES(?,?,?,?)").use {st->RecordCodec.encode(s).forEach {r->st.setString(1,r.type);st.setString(2,r.id);st.setString(3,r.owner);st.setString(4,r.payload);st.executeUpdate()}}}
                fun read(c:java.sql.Connection)=c.createStatement().use {st->st.executeQuery("SELECT * FROM records").use {rs->buildList {while(rs.next())add(LogicalRecord(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)))}}}
                DriverManager.getConnection(url).use {c->c.createStatement().use {it.execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))")};write(c,original)}
                DriverManager.getConnection(url).use {c->c.autoCommit=false;val n=RecordCodec.decode(read(c));assertEquals(7, n.schema);write(c,n);c.commit()}
                DriverManager.getConnection(url).use {c->val n=RecordCodec.decode(read(c));assertEquals(original.items.single().id,n.items.single().id);assertEquals(2,n.methodLinks.size);assertTrue(n.methodAttempts.isEmpty())}
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun hierarchyMergeDeduplicatesSameAttemptAndSplitDoesNotCloneEvidence() {
        var s=fixture();val a=s.methodAttempts.first()
        s=MethodLearning.revise(s,a.id,a.performances+a.performances.single().copy(methodId=second),"两法同次尝试")
        val before=s.methodAttempts.size;s=MethodCatalog.merge(s,second,first)
        assertEquals(before,s.methodAttempts.size);assertEquals(1,s.methodAttempts.first().performances.size)
        val old=s.knowledgePoints.first {it.id==first};val children=listOf("子方法甲","子方法乙").map {old.copy(id=newId(),name=it,aliases=emptyList())}
        s=MethodCatalog.split(s,first,children)
        assertEquals(before,s.methodAttempts.size);children.forEach {assertNull(Mastery.estimate(s,it.id,t+4*Mastery.DAY)!!.score)}
        assertEquals(a.time,s.methodAttempts.first().time);Validation.snapshot(s)
    }
    @Test fun manuallyRejectedLinkSurvivesAutomaticReanalysisAndNoteHasNoAttempt() {
        var s=fixture();val item=s.items.first()
        s=MethodCatalog.link(s,item.id,first,false)
        s=MethodCatalog.sync(s.copy(items=s.items.map {if(it.id==item.id)it.copy(methods=listOf("端点效应"))else it}),item.id,EvidenceOrigin.AI_INFERENCE)
        assertFalse(s.methodLinks.first {it.itemId==item.id}.active)
        val note=Item(kind=ItemKind.NOTE,title="笔记",methods=listOf("端点效应"));s=s.saveItem(note)
        val current=s
        assertThrows(IllegalArgumentException::class.java) {MethodLearning.record(current,note.id,listOf(MethodPerformance(first,MethodOutcome.SUCCESS,evidence="只收录笔记")))}
    }
    private fun wire(p:Protocol,content:String)=buildJsonObject {
        if(p==Protocol.CHAT)putJsonArray("choices"){add(buildJsonObject {putJsonObject("message"){put("content",content)};put("finish_reason","stop")})}
        else {put("status","completed");putJsonArray("output"){add(buildJsonObject {put("type","message");putJsonArray("content"){add(buildJsonObject {put("type","output_text");put("text",content)})}})}}
    }.toString()
    @Test fun bothHttpProtocolsOnlyProposeCorrectionThenExplicitApplyReplaysSameAttempt()=runBlocking {
        for(protocol in Protocol.entries)MockWebServer().use {server->
            val p=Provider(baseUrl=server.url("/v1").toString(),protocol=protocol,model="synthetic",stream=false,effort="max")
            var s=fixture().let {it.copy(providers=listOf(p),preferences=it.preferences.copy(defaultProviderId=p.id))}
            val item=s.items.last();val old=s.methodAttempts.last();val time=t+4*Mastery.DAY
            s=tx(s){Dialogues.open(it,item.id)};val d=s.dialogues.single();val f=d.fields.single {it.kind==ReviewKind.METHOD_ATTEMPT}
            val originalScore=Mastery.all(s,time)
            s=tx(s){Dialogues.send(Dialogues.draft(it,d.id,"实际用的是圆锥曲线齐次化，原归属错误"),d.id)}
            val task=s.tasks.last();s=TaskQueue.claim(s,task.id,"request");val active=s.dialogues.single()
            val after=f.value.copy(performances=f.value.performances.map {it.copy(methodId=second)})
            val reply=ReviewReply(dialogueId=d.id,itemId=item.id,inputVersion=d.inputVersion,inputDigest=d.inputDigest,revision=active.revision,images=d.images,
                message="仅提出原尝试归属修订，需解锁并应用",changes=listOf(ReviewChange(f.id,f.value,after,"用户纠正实际方法")),unresolved=emptyList())
            server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(reply))))
            val artifact=ReviewRequest.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only",emptyList()){}
            val request=server.takeRequest().body.readUtf8();assertTrue(request.contains(first));assertTrue(request.contains(second));assertTrue(request.contains("max"))
            s=tx(s){TaskResults.saveStage(it,task.id,"request",artifact,TaskStage.APPLY)};s=TaskQueue.claim(s,task.id,"apply");s=tx(s){TaskResults.finish(it,task.id,"apply")}
            assertEquals(originalScore,Mastery.all(s,time));assertEquals(2,s.methodAttempts.size)
            val locked=s;assertThrows(IllegalArgumentException::class.java){applyFields(locked,listOf(f.id))}
            s=tx(s){Dialogues.unlock(it,d.id,f.id)};s=applyFields(s,listOf(f.id))
            assertEquals(old.time,s.methodAttempts.last().time);assertEquals(old.id,s.methodAttempts.last().id);assertEquals(2,s.methodAttempts.size)
            assertNull(Mastery.estimate(s,first,time)!!.score);assertNull(Mastery.estimate(s,first,time)!!.halfLife)
            assertNull(Mastery.estimate(s,second,time)!!.score);assertEquals(1,server.requestCount)
            val invalid=MethodLearning.exclude(s,old.id);assertFalse(Dialogues.current(invalid,invalid.dialogues.single()))
            assertThrows(IllegalArgumentException::class.java){Dialogues.apply(invalid,d.id,newId(),invalid.dialogues.single().revision,setOf(f.id))}
        }
    }
    @Test fun bothHttpProtocolsRejectDirectScoreReliabilityUpgradeAndUnknownMethod()=runBlocking {
        for(protocol in Protocol.entries)for(attack in listOf("score","basis","unknown"))MockWebServer().use {server->
            val p=Provider(baseUrl=server.url("/v1").toString(),protocol=protocol,model="synthetic",stream=false)
            var s=fixture().let {it.copy(providers=listOf(p),preferences=it.preferences.copy(defaultProviderId=p.id))}
            val a=s.methodAttempts.last();s=MethodLearning.revise(s,a.id,a.performances.map {it.copy(basis=AttemptBasis.SELF_REPORT)},"自述来源")
            s=Dialogues.open(s,s.items.last().id);val d=s.dialogues.single();val f=d.fields.single {it.kind==ReviewKind.METHOD_ATTEMPT}
            s=Dialogues.send(Dialogues.draft(s,d.id,"核对"),d.id);val t=s.tasks.last();s=TaskQueue.claim(s,t.id,"x")
            val after=when(attack){"basis"->f.value.copy(performances=f.value.performances.map {it.copy(basis=AttemptBasis.WORK_SHOWN)});"unknown"->f.value.copy(performances=f.value.performances.map {it.copy(methodId=MethodCatalog.id("derivative"))});else->f.value}
            val reply=ReviewReply(dialogueId=d.id,itemId=d.itemId,inputVersion=d.inputVersion,inputDigest=d.inputDigest,revision=s.dialogues.single().revision,images=d.images,
                message="非法提议",changes=listOf(ReviewChange(f.id,f.value,after,"合成越权")),unresolved=emptyList())
            val json=codec.encodeToString(reply).let {if(attack=="score") it.dropLast(1)+",\"score\":100,\"halfLife\":999}" else it}
            server.enqueue(MockResponse().setBody(wire(protocol,json)))
            var failed=false;try{ReviewRequest.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only",emptyList()){} }catch(_:Exception){failed=true}
            assertTrue(failed);assertTrue(s.dialogues.single().edits.isEmpty());assertEquals(2,s.methodAttempts.size)
        }
    }
    @Test fun inputChangesMemoryOffDeletedAttemptsAndBackupEpochCannotApplyOldReply() {
        var s=fixture();s=Dialogues.open(s,s.items.last().id);val d=s.dialogues.single();val a=s.methodAttempts.last()
        val cases=listOf(MethodLearning.exclude(s,a.id,true),s.copy(preferences=s.preferences.copy(memoryEnabled=false)),
            s.copy(preferences=s.preferences.copy(contextEpoch=s.preferences.contextEpoch+1)),s.saveItem(s.items.last().copy(text="修正输入")))
        cases.forEach {n->assertFalse(Dialogues.current(n,d));assertThrows(IllegalArgumentException::class.java){Dialogues.apply(n,d.id,newId(),d.revision,setOf(d.fields.last().id))}}
    }
    @Test fun automaticOrganizationResolvesIdsAndAliasesButNeverCreatesPerformance() {
        var s=fixture().copy(methodAttempts=emptyList());val item=s.items.first()
        s=TaskQueue.enqueue(s,TaskKind.ORGANIZE,item.id);val t=s.tasks.single();s=TaskQueue.claim(s,t.id,"network")
        val result=AnalysisProposal(items=listOf(OrganizedItem("整理","合成条件",methods=listOf(first,"齐次化","相似但未知的策略"))),confidence=Confidence.SUPPORTED)
        s=TaskResults.saveStage(s,t.id,"network",codec.encodeToString(result),TaskStage.APPLY);s=TaskQueue.claim(s,t.id,"apply");s=TaskResults.finish(s,t.id,"apply")
        assertEquals(TaskStatus.NEEDS_CONFIRMATION,s.tasks.last().status)
        s=KnowledgeActions.accept(s,s.knowledgeProposals.last().id)
        assertTrue(s.methodAttempts.isEmpty());assertTrue(s.methodLinks.any {it.itemId==item.id && it.methodId==first});assertTrue(s.methodLinks.any {it.itemId==item.id && it.methodId==second})
        assertEquals(KnowledgeType.CANDIDATE,MethodCatalog.resolve(s.knowledgePoints,"相似但未知的策略")!!.type)
        assertTrue(Mastery.all(s).values.all {it.score==null})
    }
}
