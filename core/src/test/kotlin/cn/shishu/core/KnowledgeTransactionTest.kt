package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class KnowledgeTransactionTest {
    @Test fun explicitIdLinksSurviveAmbiguousNamesInActualAutomaticFinish() {
        for(method in listOf(false,true)) {
            val p=KnowledgePoint(name="共同显示名称",type=if(method)KnowledgeType.METHOD else KnowledgeType.CONCEPT,conditions="有限合法区间",methods="逐个比较并验算边界")
            val other=KnowledgePoint(name=p.name,type=if(method)KnowledgeType.CANDIDATE else KnowledgeType.TOPIC)
            val item=Item(title="实际输入的合成替身",text="有限条件")
            var s=TaskQueue.enqueue(Snapshot(items=listOf(item),knowledgePoints=listOf(p,other),preferences=Preferences(autoAnalysis=true,autoConsent=true)),TaskKind.ORGANIZE,item.id,automatic=true)
            val task=s.tasks.single();s=TaskQueue.claim(s,task.id,"lease")
            val reply=AnalysisProposal(listOf(OrganizedItem("题",item.text)),confidence=Confidence.SUPPORTED,knowledgeChanges=KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.LINK,"明确按提供的ID关联",listOf(item.id),ref=p.id,itemId=item.id)),confidence=Confidence.SUPPORTED))
            s=TaskQueue.checkpoint(s,task.id,"lease",codec.encodeToString(reply),TaskStage.APPLY)
            val result=TaskQueue.reconcile(s,TaskResults.finish(s,task.id,"lease"))
            assertEquals(TaskStatus.COMPLETED,result.tasks.single().status);assertEquals(2,result.knowledgePoints.size)
            if(method)assertEquals(p.id,result.methodLinks.single().methodId)else assertEquals(p.id,result.knowledgeLinks.single().knowledgeId)
            assertTrue(result.methodAttempts.isEmpty());assertTrue(result.events.isEmpty())
            assertEquals(result,RecordCodec.decode(RecordCodec.encode(result)))
        }
    }
    @Test fun newMethodSharingAnUncertainCandidateNameCannotAutoApproveItsIdentity() {
        val old=KnowledgePoint(name="同词技巧",type=KnowledgeType.CANDIDATE);val item=Item(title="题",text="合法条件")
        var s=TaskQueue.enqueue(Snapshot(items=listOf(item),knowledgePoints=listOf(old),preferences=Preferences(autoAnalysis=true,autoConsent=true)),TaskKind.ORGANIZE,item.id,automatic=true)
        s=KnowledgeChanges.receive(s,s.tasks.single(),KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"本题方法",listOf(item.id),localId="@m",node=NodeDraft(old.name,KnowledgeType.METHOD,conditions="有限合法区间",steps="逐点代入并比较符号"))),confidence=Confidence.SUPPORTED))
        assertFalse(KnowledgeChanges.preview(s,s.knowledgeProposals.single()).safe)
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.apply(s,s.knowledgeProposals.single().id)}
        assertEquals(listOf(old),s.knowledgePoints)
    }
    @Test fun cleanupProtectsNamesInsideFreeTextAndCustomNodeDefinitions() {
        val base=LegacyMethodFixture.snapshot();val id=MethodCatalog.id("endpoint")
        val point=base.knowledgePoints.first {it.id==id}
        val mention="课堂提到${point.name}，希望继续保存该方法"
        val variants=listOf(base.copy(items=listOf(Item(title="合成笔记",text=mention))),
            base.copy(knowledgePoints=base.knowledgePoints+KnowledgePoint(name="用户的补充说明",concept=mention)))
        variants.forEach {s->val unused=LegacyPresets.unused(s);assertFalse(unused.any {it.id==id});assertFalse(unused.any {it.id==point.parentId});assertTrue(unused.isNotEmpty())}
    }
    @Test fun cleanupRechecksNewReferencesEvenWhenCatalogRevisionDidNotChange() {
        val before=LegacyMethodFixture.snapshot()
        val proposed=LegacyPresets.proposeCleanup(before);val p=proposed.knowledgeProposals.last()
        assertTrue(p.cleanupIds.isNotEmpty())
        val linked=proposed.copy(messages=listOf(Message(role="user",text="需保留的历史身份 ${p.cleanupIds.last()}")))
        assertEquals(proposed.catalogRevision,linked.catalogRevision)
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.accept(linked,p.id)}
        assertEquals(before.knowledgePoints,linked.knowledgePoints)
        val clean=KnowledgeActions.accept(proposed,p.id)
        assertTrue(clean.knowledgePoints.all {!it.active})
        assertEquals(clean,RecordCodec.decode(RecordCodec.encode(clean)))
    }
    @Test fun revokingConsentAndCancellingInvalidatePendingProposalInSameTransaction() {
        val item=Item(title="题",text="有限条件")
        var s=Snapshot(items=listOf(item),preferences=Preferences(autoAnalysis=true,autoConsent=true))
        s=TaskQueue.enqueue(s,TaskKind.ORGANIZE,item.id,automatic=true)
        s=KnowledgeChanges.receive(s,s.tasks.single(),KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"本题依据",listOf(item.id),localId="@node",node=NodeDraft("待核对",KnowledgeType.CONCEPT))),confidence=Confidence.PENDING))
        val revoked=TaskQueue.reconcile(s,s.copy(preferences=s.preferences.copy(autoConsent=false)))
        assertEquals(TaskStatus.CANCELLED,revoked.tasks.single().status)
        assertEquals(ProposalState.STALE,revoked.knowledgeProposals.single().state)
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.accept(revoked,revoked.knowledgeProposals.single().id)}
        val cancelled=TaskQueue.reconcile(s,TaskQueue.stop(s,s.tasks.single().id))
        assertEquals(ProposalState.STALE,cancelled.knowledgeProposals.single().state)
        assertTrue(cancelled.knowledgePoints.isEmpty())
    }
    @Test fun newEvidenceLinksAreReconciledBeforeNewTaskRevisionIsCaptured() {
        val p=KnowledgePoint(name="一个真实概念")
        val old=Snapshot(knowledgePoints=listOf(p),preferences=Preferences(autoAnalysis=true,autoConsent=true))
        val item=Item(title="新资料",text="有限条件",knowledge=listOf(p.name))
        val draft=TaskQueue.reconcile(old,Captures.begin(old,item))
        val candidate=Captures.finish(draft,item.id).copy(events=listOf(LearningEvent(itemId=item.id,kind=EvidenceKind.STUCK,detail="用户报告",topicIds=listOf(p.id))))
        val next=TaskQueue.reconcile(draft,candidate)
        assertEquals(1,next.tasks.size);assertTrue(TaskQueue.validInput(next,next.tasks.single()))
        assertEquals(next.catalogRevision,next.tasks.single().catalogRevision)
        assertTrue(next.knowledgeLinks.any {it.role==LinkRole.EVALUATED})
    }
    @Test fun automaticLabelsCannotBypassTheProposedGraphOrCreateAnUnreviewedCandidate() {
        val item=Item(title="题",text="有限条件")
        var s=TaskQueue.enqueue(Snapshot(items=listOf(item),preferences=Preferences(autoAnalysis=true,autoConsent=true)),TaskKind.ORGANIZE,item.id,automatic=true)
        val task=s.tasks.single();s=TaskQueue.claim(s,task.id,"lease")
        val structure=KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"本题涉及",listOf(item.id),localId="@a",node=NodeDraft("明晰概念",KnowledgeType.CONCEPT))),confidence=Confidence.SUPPORTED)
        val reply=AnalysisProposal(listOf(OrganizedItem("题","有限条件",knowledge=listOf("明晰概念"),methods=listOf("未入提案的大类"))),confidence=Confidence.SUPPORTED,knowledgeChanges=structure)
        s=TaskQueue.checkpoint(s,task.id,"lease",codec.encodeToString(reply),TaskStage.APPLY)
        val serialized=codec.encodeToString(s)
        assertThrows(IllegalArgumentException::class.java){AnalysisPipeline.apply(s,task.id,"lease")}
        assertEquals(serialized,codec.encodeToString(s));assertTrue(s.knowledgePoints.isEmpty())
    }
    @Test fun movingShallowParentCannotHideAChildBeyondDepthLimit() {
        val chain=mutableListOf<KnowledgePoint>();repeat(31){chain+=KnowledgePoint(name="路径$it",parentId=chain.lastOrNull()?.id)}
        val root=KnowledgePoint(name="待移动父级");val child=KnowledgePoint(name="真正子级",parentId=root.id)
        val s=Snapshot(knowledgePoints=chain+root+child)
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.propose(s,"移动父级",listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"改变位置",ref=root.id,expectedRevision=root.revision,
            node=NodeDraft(root.name,root.type,chain.last().id))),listOf(root.id,chain.last().id))}
        assertNull(s.knowledgePoints.first {it.id==root.id}.parentId)
    }
    @Test fun conceptMergeRefusesConflictingExplicitRemovalInsteadOfLosingIt() {
        val a=KnowledgePoint(name="概念甲");val b=KnowledgePoint(name="概念乙");val item=Item(title="题")
        val s=Snapshot(items=listOf(item),knowledgePoints=listOf(a,b),knowledgeLinks=listOf(ItemKnowledgeLink(item.id,a.id,userEdited=true,active=false),ItemKnowledgeLink(item.id,b.id,userEdited=true)))
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.propose(s,"合并",listOf(KnowledgeChange(KnowledgeOperation.MERGE,"确为同一概念",ref=a.id,expectedRevision=a.revision,target=b.id)),listOf(a.id,b.id))}
        assertEquals(2,s.knowledgeLinks.size)
    }
}
