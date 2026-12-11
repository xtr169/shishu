package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

/** These call the same request and finish functions used by StudyWorker, then the Repository transaction boundary. */
class KnowledgeHttpTest {
    private fun wire(protocol:Protocol,text:String)=buildJsonObject {
        if(protocol==Protocol.CHAT)putJsonArray("choices"){add(buildJsonObject{putJsonObject("message"){put("content",text)};put("finish_reason","stop")})}
        else {put("status","completed");putJsonArray("output"){add(buildJsonObject{put("type","message");putJsonArray("content"){add(buildJsonObject{put("type","output_text");put("text",text)})}})}}
    }.toString()
    private fun provider(server:MockWebServer,protocol:Protocol)=Provider(baseUrl=server.url("/v1").toString(),protocol=protocol,model="synthetic-only",stream=false,effort="max",outputTokens=524288,timeoutSeconds=6000)
    private fun tx(s:Snapshot,block:(Snapshot)->Snapshot)=TaskQueue.reconcile(s,block(s)).also(Validation::snapshot)
    private fun structure(item:String?=null):KnowledgeReply {
        val src=listOfNotNull(item)
        val changes=listOf(
            KnowledgeChange(KnowledgeOperation.ADD,"本次资料的自定义组织",src,localId="@root",node=NodeDraft("我的有限比较",KnowledgeType.DOMAIN)),
            KnowledgeChange(KnowledgeOperation.ADD,"本题出现的关系",src,localId="@topic",node=NodeDraft("分支验证",KnowledgeType.TOPIC,parent="@root")),
            KnowledgeChange(KnowledgeOperation.ADD,"具体可执行步骤",src,localId="@method",node=NodeDraft("逐项比较并验端点",KnowledgeType.METHOD,parent="@topic",conditions="有限区间且各点在定义域内",steps="逐点计算差值、核对符号及等号条件"))) +
            if(item==null)emptyList()else listOf(KnowledgeChange(KnowledgeOperation.LINK,"此题涉及",src,ref="@method",itemId=item))
        return KnowledgeReply(changes,"仅涉及本次明确要求",Confidence.SUPPORTED)
    }
    @Test fun bothProtocolsEmptyLibraryRequestPersistentProposalThenHumanApplyAndCorrection()=runBlocking {
        for(protocol in Protocol.entries)MockWebServer().use {server->
            val provider=provider(server,protocol)
            var s=Snapshot(providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id))
            s=tx(s){KnowledgeRequests.enqueue(it,"建立一个用于有限比较的专题和具体步骤")}
            var task=s.tasks.last();s=tx(s){TaskQueue.claim(it,task.id,"http")}
            server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(structure()))))
            val artifact=KnowledgeRequests.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only"){}
            val request=server.takeRequest();assertEquals(if(protocol==Protocol.CHAT)"/v1/chat/completions" else "/v1/responses",request.path)
            val body=request.body.readUtf8();assertTrue(body.contains("524288"));assertTrue(body.contains("max"));assertTrue(body.contains("nodes\\\":[]"));assertFalse(body.contains("端点效应"));assertFalse(body.contains("shishu:method-catalog"))
            s=tx(s){TaskResults.saveStage(it,task.id,"http",artifact,TaskStage.APPLY)};s=RecordCodec.decode(RecordCodec.encode(s))
            s=tx(s){TaskQueue.claim(it,task.id,"finish")};s=tx(s){TaskResults.finish(it,task.id,"finish")}
            assertTrue(s.knowledgePoints.isEmpty());assertEquals(TaskStatus.NEEDS_CONFIRMATION,s.tasks.last().status)
            val first=s.knowledgeProposals.last();s=tx(s){KnowledgeActions.accept(it,first.id)}
            assertEquals(3,s.knowledgePoints.size);assertTrue(s.methodAttempts.isEmpty());assertEquals(ProposalState.APPLIED,s.knowledgeProposals.last().state)
            assertEquals(s,tx(s){KnowledgeActions.accept(it,first.id)})
            val method=s.knowledgePoints.single {it.type==KnowledgeType.METHOD}
            s=tx(s){KnowledgeRequests.enqueue(it,"刚才的名字太笼统，请改为逐点严格比较",previousId=first.id)}
            task=s.tasks.last();s=tx(s){TaskQueue.claim(it,task.id,"second")}
            val revised=KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"用户指出名称不清",ref=method.id,expectedRevision=method.revision,
                node=NodeDraft("逐点严格比较",method.type,method.parentId,conditions=method.conditions,steps=method.methods))),confidence=Confidence.SUPPORTED)
            server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(revised))))
            val second=KnowledgeRequests.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only"){}
            val secondBody=server.takeRequest().body.readUtf8();assertTrue(secondBody.contains("previousProposal"));assertTrue(secondBody.contains("APPLIED"));assertTrue(secondBody.contains(method.id))
            s=tx(s){TaskResults.saveStage(it,task.id,"second",second,TaskStage.APPLY)};s=tx(s){TaskQueue.claim(it,task.id,"save")};s=tx(s){TaskResults.finish(it,task.id,"save")}
            assertEquals(method,s.knowledgePoints.first {it.id==method.id})
            s=tx(s){KnowledgeActions.accept(it,it.knowledgeProposals.last().id)}
            assertEquals("逐点严格比较",s.knowledgePoints.first {it.id==method.id}.name);assertEquals(2,s.knowledgeHistory.size);assertEquals(2,server.requestCount)
        }
    }
    @Test fun bothProtocolsAuthorizedAutomaticAnalysisGrowsRelevantHierarchyAndLinksAtomically()=runBlocking {
        for(protocol in Protocol.entries)MockWebServer().use {server->
            val provider=provider(server,protocol);val item=Item(title="本次真实输入的合成替身",text="在闭区间逐点比较表达式",collection=ItemCollection.SAVED)
            val empty=Snapshot(providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id,autoAnalysis=true,autoConsent=true))
            var s=completeIntake(empty,item);val task=s.tasks.single();s=tx(s){TaskQueue.claim(it,task.id,"http")}
            val reply=AnalysisProposal(listOf(OrganizedItem("比较资料",item.text)),confidence=Confidence.SUPPORTED,knowledgeChanges=structure(item.id))
            server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(reply))))
            val artifact=AnalysisPipeline.request(s,s.tasks.last(),ProviderApi(true),"synthetic-only",emptyList(),{}) { s=TaskQueue.markDispatch(s,task.id,"http") }
            val body=server.takeRequest().body.readUtf8();assertTrue(body.contains(item.id));assertTrue(body.contains("knowledgeChanges"));assertTrue(body.contains("max"));assertTrue(body.contains("524288"))
            s=tx(s){TaskResults.saveStage(it,task.id,"http",artifact,TaskStage.APPLY)};s=RecordCodec.decode(RecordCodec.encode(s))
            s=tx(s){TaskQueue.claim(it,task.id,"finish")};s=tx(s){TaskResults.finish(it,task.id,"finish")}
            assertEquals(TaskStatus.COMPLETED,s.tasks.single().status);assertEquals(3,s.knowledgePoints.size);assertEquals(1,s.methodLinks.size)
            val method=s.knowledgePoints.single {it.type==KnowledgeType.METHOD};assertEquals(method.id,s.methodLinks.single().methodId)
            assertEquals(listOf(method.name),s.items.single().methods);assertTrue(s.events.isEmpty());assertTrue(s.methodAttempts.isEmpty());assertTrue(s.items.single().answer.isBlank())
            assertFalse(s.knowledgeHistory.single().userConfirmed);assertEquals(ProposalState.APPLIED,s.knowledgeProposals.single().state)
            assertEquals(1,server.requestCount);assertEquals(s,TaskResults.finish(s,task.id,"finish"))
        }
    }
    @Test fun automaticDangerousOrUncertainStructureWaitsAndDoesNotConfirmErrors()=runBlocking {
        for(protocol in Protocol.entries)MockWebServer().use {server->
            val provider=provider(server,protocol);val item=Item(title="合成题",text="条件",work="原作答",collection=ItemCollection.WRONG)
            val node=KnowledgePoint(name="用户概念",userEdited=true,confidence=Confidence.CONFIRMED)
            val empty=Snapshot(knowledgePoints=listOf(node),providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id,autoAnalysis=true,autoConsent=true))
            var s=completeIntake(empty,item);val task=s.tasks.single();s=tx(s){TaskQueue.claim(it,task.id,"http")}
            val structure=KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"补充明确条件",listOf(item.id),ref=node.id,expectedRevision=node.revision,node=NodeDraft(node.name,node.type,conditions="待核对的新条件")),
                KnowledgeChange(KnowledgeOperation.LINK,"本题涉及该概念",listOf(item.id),ref=node.id,itemId=item.id)),confidence=Confidence.SUPPORTED)
            val reply=AnalysisProposal(listOf(OrganizedItem("合成题",item.text,knowledge=listOf(node.name))),confidence=Confidence.SUPPORTED,knowledgeChanges=structure,
                errors=listOf(ErrorCandidate(node.name,ErrorCategory.REASONING,"原作答","可能需要核对",confidence=Confidence.SUPPORTED)))
            server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(reply))))
            val artifact=AnalysisPipeline.request(s,s.tasks.last(),ProviderApi(true),"synthetic-only",emptyList(),{}) { s=TaskQueue.markDispatch(s,task.id,"http") }
            s=tx(s){TaskResults.saveStage(it,task.id,"http",artifact,TaskStage.APPLY)};s=tx(s){TaskQueue.claim(it,task.id,"save")};s=tx(s){TaskResults.finish(it,task.id,"save")}
            assertEquals(node,s.knowledgePoints.single());assertEquals(ProposalState.PENDING,s.knowledgeProposals.single().state);assertEquals(TaskStatus.COMPLETED,s.tasks.single().status);assertTrue(s.events.isEmpty())
            s=tx(s){KnowledgeActions.accept(it,it.knowledgeProposals.single().id)}
            assertEquals("待核对的新条件",s.knowledgePoints.single().conditions);assertTrue(s.events.isEmpty());assertTrue(s.methodAttempts.isEmpty())
            assertEquals(1,s.dialogues.single().fields.count { it.kind == ReviewKind.ERROR && it.applied == ReviewState.PENDING });assertTrue(s.evidenceEvents().isEmpty())
        }
    }
    @Test fun bothProtocolsRejectDangerousFieldsAndFalseSourceIdsWithNoMutation()=runBlocking {
        for(protocol in Protocol.entries)MockWebServer().use {server->
            val provider=provider(server,protocol);val s=KnowledgeRequests.enqueue(Snapshot(providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id)),"仅依据本次指令添加一个概念")
            val base=codec.encodeToString(s)
            val attacks=listOf(codec.encodeToString(structure()).dropLast(1)+",\"userConfirmed\":true}",
                codec.encodeToString(structure().copy(changes=structure().changes.map {it.copy(sourceIds=listOf(newId()))})))
            for(attack in attacks){server.enqueue(MockResponse().setBody(wire(protocol,attack)));var rejected=false
                try{KnowledgeRequests.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only"){}}catch(_:IllegalArgumentException){rejected=true}
                assertTrue(rejected);assertEquals(base,codec.encodeToString(s))}
        }
    }
    @Test fun sourceEditAfterHttpMakesSavedReplyStaleAndNoPartialGraph()=runBlocking {
        MockWebServer().use {server->val provider=provider(server,Protocol.CHAT);val item=Item(title="选定资料",text="旧输入")
            var s=KnowledgeRequests.enqueue(Snapshot(items=listOf(item),providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id)),"依据选定资料整理",listOf(item.id))
            val task=s.tasks.last();s=TaskQueue.claim(s,task.id,"http")
            server.enqueue(MockResponse().setBody(wire(Protocol.CHAT,codec.encodeToString(structure(item.id)))))
            val artifact=KnowledgeRequests.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only"){}
            val edited=tx(s){it.saveItem(item.copy(text="刚修改的新条件"))}
            assertEquals(TaskStatus.STALE,edited.tasks.last().status)
            assertEquals(edited,TaskResults.saveStage(edited,task.id,"http",artifact,TaskStage.APPLY));assertTrue(edited.knowledgePoints.isEmpty())
        }
    }
    @Test fun noConsentAndMissingConfigurationNeverAuthorizeAutomaticHttp() {
        val item=Item(title="离线收录",text="只保存")
        val offline=TaskQueue.reconcile(Snapshot(),Snapshot().saveItem(item),{false},false);assertTrue(offline.tasks.isEmpty())
        val configured=Snapshot(preferences=Preferences(autoAnalysis=true,autoConsent=true))
        val pending=completeIntake(configured,item,false,true)
        assertEquals(TaskStatus.WAITING_CONFIG,pending.tasks.single().status)
        assertEquals(pending,TaskQueue.claim(pending,pending.tasks.single().id,"denied"));assertTrue(pending.knowledgePoints.isEmpty())
    }
}
