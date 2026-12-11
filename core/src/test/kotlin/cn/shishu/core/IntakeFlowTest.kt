package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class IntakeFlowTest {
    private fun base(server: MockWebServer): Snapshot {
        val provider = Provider(model = "synthetic", baseUrl = server.url("/v1").toString(), protocol = Protocol.CHAT, stream = false)
        return Snapshot(providers = listOf(provider), preferences = Preferences(defaultProviderId = provider.id, autoAnalysis = true, autoConsent = true))
    }
    private suspend fun receive(start: Snapshot, server: MockWebServer, raw: String): Snapshot {
        val task = start.tasks.last(); var processing = TaskQueue.claim(start, task.id, "wire")
        server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { add(buildJsonObject {
            putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop")
        }) } }.toString()))
        val artifact = AnalysisPipeline.request(processing,task,ProviderApi(true),"synthetic-only",emptyList(),{}) {
            processing = TaskQueue.markDispatch(processing,task.id,"wire")
        }
        val saved = TaskResults.saveStage(processing,task.id,"wire",artifact,TaskStage.APPLY)
        val reloaded = RecordCodec.decode(RecordCodec.encode(TaskQueue.recover(saved)))
        val claimed = TaskQueue.claim(reloaded,task.id,"local")
        return TaskQueue.reconcile(claimed,TaskResults.finish(claimed,task.id,"local")).also(Validation::snapshot)
    }
    @Test fun twoIntakesGrowAndReuseSameNodeWithExactlyTwoRequests() = runBlocking {
        MockWebServer().use { server ->
            val first = Item(title = "合成页"); val source = listOf(first.id)
            val changes = listOf(KnowledgeChange(KnowledgeOperation.ADD,"来源",source,localId="@root",node=NodeDraft("函数",KnowledgeType.DOMAIN)),
                KnowledgeChange(KnowledgeOperation.ADD,"来源",source,localId="@child",node=NodeDraft("单调性",KnowledgeType.CONCEPT,"@root")))
            val proposal = AnalysisProposal(listOf(OrganizedItem("", "比较函数值", knowledge = listOf("@child"))), confidence=Confidence.SUPPORTED,
                knowledgeChanges=KnowledgeReply(changes,confidence=Confidence.SUPPORTED))
            var saved = receive(completeIntake(base(server),first),server,codec.encodeToString(proposal)); val node = saved.knowledgePoints.single { it.name == "单调性" }
            assertNotNull(node.parentId); assertEquals("比较函数值",saved.item(first.id).text); assertTrue(saved.item(first.id).aiFilledText)
            val note = Item(kind=ItemKind.NOTE,collection=ItemCollection.NOTE,text="我手写的概括")
            saved = receive(completeIntake(saved,note),server,codec.encodeToString(proposal.copy(items=listOf(OrganizedItem("", "不覆盖手写",knowledge=listOf(node.id))),knowledgeChanges=null)))
            val projection = LibraryProjector().update(saved); assertEquals(setOf(first.id,note.id),projection.index.related.getValue(node.id).map { it.item.id }.toSet())
            assertEquals(node.id,projection.index.rows.getValue(note.id).points.single().id); assertEquals(note.text,saved.item(note.id).text)
            assertEquals(2,saved.knowledgePoints.size); assertTrue(saved.evidenceEvents().isEmpty() && saved.methodAttempts.isEmpty()); assertEquals(2,server.requestCount)
        }
    }

    @Test fun threeBodiesAndMixedDangerousBatchCanBeDecidedInEitherOrder() = runBlocking {
        for (order in listOf("目录优先","正文优先","拒绝","冲突")) MockWebServer().use { server ->
            val item = Item(title="合成原页"); val node = KnowledgePoint(name="手建目录",userEdited=true); val src=listOf(item.id)
            val reply = KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"新建",src,localId="@new",node=NodeDraft("专题",KnowledgeType.TOPIC)),
                KnowledgeChange(KnowledgeOperation.UPDATE,"移动",src,ref=node.id,expectedRevision=node.revision,node=NodeDraft(node.name,node.type,"@new")),
                KnowledgeChange(KnowledgeOperation.LINK,"第六题明确涉及",src,ref=node.id,itemId=item.id)),confidence=Confidence.SUPPORTED)
            val parts=(5..7).map { OrganizedItem("", "条件$it", printedNumber=it.toString(),knowledge=if(it==6)listOf(node.id)else emptyList(),boundaryClear=order!="目录优先" || it==5) }
            val start = completeIntake(base(server).copy(knowledgePoints=listOf(node)),item)
            var saved = receive(start,server,codec.encodeToString(AnalysisProposal(parts,knowledgeChanges=reply)))
            val receipt=saved.receipts.single(); val proposal=saved.knowledgeProposals.single().id; val ids=receipt.targets.map { it.itemId }
            assertEquals(listOf(node),saved.knowledgePoints); assertEquals(if(order=="目录优先") 2 else 4,saved.items.size)
            if (order == "目录优先") { saved=KnowledgeActions.accept(saved,proposal); assertNotNull(saved.knowledgeProposals.single().agreedImpact); assertEquals(2,saved.items.size)
                saved=IntakeBodies.saveBodies(saved,receipt.id,saved.dialogues.single().revision,setOf(ids[1]),newId()).snapshot }
            if (order == "拒绝") saved=KnowledgeActions.reject(saved,proposal)
            if (order == "冲突") saved=TaskQueue.reconcile(saved,Knowledge.edit(saved,node.copy(concept="新的人工内容")))
            saved=IntakeDirectory.continueLocal(saved,receipt.id)
            if (order == "正文优先") saved=KnowledgeActions.accept(saved,proposal)
            if (order == "冲突") assertThrows(IllegalArgumentException::class.java) { KnowledgeActions.accept(saved,proposal) }
            assertEquals(if(order in setOf("拒绝","冲突"))1 else 2,saved.knowledgePoints.size)
            if(order !in setOf("拒绝","冲突")) assertEquals(listOf(ids[1]),Knowledge.linked(saved,node.id).map { it.id })
            assertEquals("条件6",saved.item(ids[1]).text); assertEquals(if(order=="目录优先") "已收 2 道，原页有 1 处未辨明" else "已收 3 道",IntakeProjector.all(saved).getValue(item.id).summary)
            val last=if(order=="目录优先") IntakeBodies.skip(saved,receipt.id,saved.dialogues.single().revision,ids.last()) else RecordCodec.decode(RecordCodec.encode(saved));Validation.snapshot(last)
            assertTrue(last.methodAttempts.isEmpty() && last.events.isEmpty());assertEquals(TaskStatus.COMPLETED,last.tasks.single().status);assertEquals(1,server.requestCount)
        }
    }

    @Test fun invalidDirectoryDoesNotLoseValidBodyButTruncatedEnvelopeCannotApply() = runBlocking {
        MockWebServer().use { server ->
            val raw="""{"items":[{"title":"","text":"合成条件"}],"confidence":"SUPPORTED","knowledgeChanges":{"sql":"禁止"}}"""
            val result=receive(completeIntake(base(server),Item(title="合成原页")),server,raw)
            assertEquals("合成条件",result.items.single().text); assertTrue(result.receipts.single().directoryNote.isNotBlank()); assertTrue(result.knowledgePoints.isEmpty())
            assertThrows(IllegalArgumentException::class.java){IntakeAnalysis.decode(raw.dropLast(1))};assertEquals(1,server.requestCount)
        }
    }

    @Test fun localOfflineAndDispatchFailureNeverAutoResend() = runBlocking {
        MockWebServer().use { server ->
            val enabled=base(server); val local=completeIntake(enabled.copy(preferences=Preferences()),Item(text="旧笔记",kind=ItemKind.NOTE));assertTrue(local.tasks.isEmpty())
            val turnedOn=TaskQueue.reconcile(local,local.copy(preferences=enabled.preferences));assertTrue(turnedOn.tasks.isEmpty())
            val offline=completeIntake(turnedOn,Item(title="新题"),false,false);val task=offline.tasks.single();assertEquals(offline,TaskQueue.claim(offline,task.id,"denied"))
            val noNet=TaskQueue.reconcile(offline,offline,{true},false);assertEquals(noNet,TaskQueue.claim(noNet,task.id,"denied"))
            assertEquals(0,server.requestCount);val ready=TaskQueue.reconcile(noNet,noNet);val dispatched=TaskQueue.markDispatch(TaskQueue.claim(ready,task.id,"wire"),task.id,"wire")
            val interrupted=TaskQueue.recover(dispatched);assertEquals(TaskStatus.FAILED,interrupted.tasks.single().status)
            val edit=TaskQueue.reconcile(interrupted,Captures.begin(interrupted,interrupted.item(task.itemId!!)));val closed=TaskQueue.reconcile(edit,Captures.finish(edit,requireNotNull(task.itemId)))
            assertEquals(interrupted.tasks.single().error,closed.tasks.single().error);assertEquals(closed,TaskResults.saveStage(closed,task.id,"wire","{}",TaskStage.APPLY))
            val retried=TaskQueue.retry(closed,task.id); val result=receive(retried,server,"""{"items":[{"title":"","text":"条件"}],"confidence":"SUPPORTED"}""")
            assertEquals(1,server.requestCount); assertTrue(result.item(local.items.single().id).currentIntakeId!=null);assertEquals(1,result.tasks.size)
        }
    }

    @Test fun onlyAnAuthorizedNeverSentReceiptStartsWhenConfigAndNetworkReturn() = runBlocking {
        MockWebServer().use { server ->
            val enabled=base(server); val local=completeIntake(enabled.copy(preferences=Preferences()),Item(text="只在本机的笔记",kind=ItemKind.NOTE))
            val waiting=completeIntake(local.copy(preferences=enabled.preferences),Item(text="已授权的笔记",kind=ItemKind.NOTE,collection=ItemCollection.NOTE),false,false)
            val task=waiting.tasks.single();assertEquals(TaskStatus.WAITING_CONFIG,task.status);assertEquals(0,server.requestCount)
            val offline=TaskQueue.reconcile(waiting,waiting,{true},false);assertEquals(TaskStatus.WAITING_NETWORK,offline.tasks.single().status)
            assertTrue(IntakeProjector.all(offline).getValue(requireNotNull(task.itemId)).summary.contains("尚未发送"));assertEquals(0,server.requestCount)
            val result=receive(TaskQueue.reconcile(offline,offline),server,"""{"items":[{"title":"","text":"笔记"}],"confidence":"SUPPORTED"}""")
            assertEquals(1,server.requestCount);assertNull(result.receipts.first().taskId);assertEquals("只在本机的笔记",result.item(local.items.single().id).text)
            assertTrue(result.events.isEmpty() && result.methodAttempts.isEmpty());assertEquals(1,result.tasks.size)
        }
    }

    @Test fun uncertainPerformanceDoesNotBlockClearBodyOrTurnIntoEvidence() = runBlocking {
        MockWebServer().use { server ->
            val raw="""{"items":[{"title":"","text":"求函数值","bodyConfidence":"SUPPORTED"}],"confidence":"PENDING","errors":[{"knowledge":"函数","category":"READING","quote":"看不清","explanation":"作答归属未知"}]}"""
            val saved=receive(completeIntake(base(server),Item(title="合成课堂页")),server,raw)
            assertEquals(BodyState.SAVED,saved.receipts.single().targets.single().body);assertEquals("求函数值",saved.items.single().text)
            assertTrue(saved.events.isEmpty() && saved.methodAttempts.isEmpty())
            assertThrows(IllegalArgumentException::class.java){IntakeAnalysis.decode(raw.replace("SUPPORTED","CONFIRMED"))}
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun safeLegacyLinkWaitsForItsOwnBodyWithoutAskingForApproval() = runBlocking {
        MockWebServer().use { server ->
            val source=Item(title="合成原页");val point=KnowledgePoint(name="一次函数");val src=listOf(source.id)
            val parts=listOf(OrganizedItem("","合成条件甲",knowledge=listOf(point.id),boundaryClear=false),OrganizedItem("","合成条件乙"))
            val reply=KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.LINK,"第一处题干",src,ref=point.id,itemId=source.id)),confidence=Confidence.SUPPORTED)
            val waiting=receive(completeIntake(base(server).copy(knowledgePoints=listOf(point)),source),server,codec.encodeToString(AnalysisProposal(parts,knowledgeChanges=reply)))
            val proposal=waiting.knowledgeProposals.single();val receipt=waiting.receipts.single();val first=receipt.targets.first()
            assertTrue(proposal.awaitsBodyOnly);assertFalse(proposal.needsDecision);assertTrue(waiting.knowledgeLinks.isEmpty())
            val saved=IntakeBodies.saveBodies(waiting,receipt.id,waiting.dialogues.single().revision,setOf(first.itemId),newId()).snapshot
            assertThrows(IllegalArgumentException::class.java){KnowledgeActions.accept(saved,proposal.id,"stale-impact")}
            val settled=IntakeDirectory.continueLocal(saved,receipt.id);Validation.snapshot(settled)
            assertEquals(ProposalState.APPLIED,settled.knowledgeProposals.single().state);assertEquals(listOf(first.itemId),Knowledge.linked(settled,point.id).map { it.id });assertEquals(1,server.requestCount)
        }
    }
}
