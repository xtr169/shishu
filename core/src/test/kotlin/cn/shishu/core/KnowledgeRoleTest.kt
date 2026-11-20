package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class KnowledgeRoleTest {
    private fun retype(s:Snapshot,p:KnowledgePoint,type:KnowledgeType):Snapshot {
        val proposal=KnowledgeActions.propose(s,"用户明确调整角色",listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"核对实际含义后改角色",ref=p.id,expectedRevision=p.revision,
            node=NodeDraft(p.name,type,p.parentId,conditions="有限取点均合法",steps="逐点代入并比较符号"))),listOf(p.id))
        return KnowledgeActions.accept(proposal,proposal.knowledgeProposals.last().id)
    }
    @Test fun candidateToConceptKeepsStableLinkAndExplicitRemovalTombstone() {
        val a=Item(title="保留关联");val b=Item(title="已移除")
        val p=KnowledgePoint(name="原误分类标签",type=KnowledgeType.CANDIDATE)
        var s=Snapshot(items=listOf(a,b),knowledgePoints=listOf(p));s=MethodCatalog.link(s,a.id,p.id,true);s=MethodCatalog.link(s,b.id,p.id,false)
        val next=retype(s,p,KnowledgeType.CONCEPT)
        assertTrue(next.methodLinks.isEmpty());assertEquals(2,next.knowledgeLinks.size)
        assertTrue(next.knowledgeLinks.single {it.itemId==a.id}.active);assertFalse(next.knowledgeLinks.single {it.itemId==b.id}.active)
        assertEquals(p.id,Knowledge.forItem(next,a.id).single().id);assertTrue(Knowledge.forItem(next,b.id).isEmpty())
        val edited=Knowledge.sync(next.copy(items=next.items.map {if(it.id==b.id)it.copy(knowledge=listOf("另一份资料的标签"))else it}),b.id)
        assertFalse(edited.knowledgeLinks.single {it.itemId==b.id && it.knowledgeId==p.id}.active)
        assertFalse(Knowledge.forItem(Knowledge.sync(edited.copy(items=edited.items.map {if(it.id==b.id)it.copy(knowledge=listOf(p.name))else it}),b.id),b.id).any {it.id==p.id})
        Validation.snapshot(next)
    }
    @Test fun conceptToConcreteMethodDoesNotConvertCoarseEventsIntoAttempts() {
        val p=KnowledgePoint(name="逐点比较");val item=Item(title="题",knowledge=listOf(p.name))
        val s=Knowledge.sync(Snapshot(items=listOf(item),knowledgePoints=listOf(p),events=listOf(LearningEvent(itemId=item.id,kind=EvidenceKind.STUCK,detail="历史概念卡点",topicIds=listOf(p.id)))),item.id)
        val next=retype(s,p,KnowledgeType.METHOD)
        assertEquals(p.id,next.methodLinks.single().methodId);assertEquals(s.events,next.events);assertTrue(next.methodAttempts.isEmpty())
        assertNull(Mastery.all(next)[p.id]!!.score);assertEquals(listOf(p.name),next.item(item.id).methods);assertTrue(next.item(item.id).knowledge.isEmpty())
    }
    @Test fun scoredParentStopsScoringAndChildrenDoNotInheritScoreHOrCount() {
        val p=KnowledgePoint(name="具体比较",type=KnowledgeType.METHOD,conditions="定义域内",methods="逐点代入比较")
        val items=listOf(Item(title="题一",text="条件甲"),Item(title="题二",text="条件乙"));var s=Snapshot(items=items,knowledgePoints=listOf(p))
        items.forEachIndexed {i,item->s=MethodLearning.record(s,item.id,listOf(MethodPerformance(p.id,MethodOutcome.SUCCESS,basis=AttemptBasis.WORK_SHOWN,evidence="实际作答")),"实际作答",1_700_000_000_000+i*3*Mastery.DAY)}
        assertNotNull(Mastery.all(s,1_700_000_000_000+4*Mastery.DAY)[p.id]!!.score)
        val original=s.methodAttempts;s=KnowledgeActions.child(s,p,"一个具体子方法","正参数的合法有限点","逐点核对正性和等号")
        s=KnowledgeActions.accept(s,s.knowledgeProposals.last().id)
        assertEquals(original,s.methodAttempts);assertNull(Mastery.all(s)[p.id]);val child=s.knowledgePoints.single {it.parentId==p.id}
        val value=Mastery.all(s)[child.id]!!;assertNull(value.score);assertNull(value.halfLife);assertEquals(0,value.samples);assertTrue(value.steps.isEmpty())
    }
    @Test fun archivedMethodCannotReceiveANewAttributionFromOldDialogue() {
        val a=KnowledgePoint(name="甲",type=KnowledgeType.METHOD);val b=KnowledgePoint(name="乙",type=KnowledgeType.METHOD,archived=true);val item=Item(title="题")
        val s=MethodLearning.record(Snapshot(items=listOf(item),knowledgePoints=listOf(a,b)),item.id,listOf(MethodPerformance(a.id,MethodOutcome.BLOCKED,evidence="说明")))
        assertThrows(IllegalArgumentException::class.java){MethodLearning.revise(s,s.methodAttempts.single().id,s.methodAttempts.single().performances.map {it.copy(methodId=b.id)},"旧提议")}
    }
    @Test fun vagueMethodDefinitionsStayNonScorableAndDuplicateRenameIsRejected() {
        assertThrows(IllegalArgumentException::class.java){KnowledgeChanges.validateReply(KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD,"依据",localId="@m",node=NodeDraft("泛泛方法",KnowledgeType.METHOD,conditions="任何题目",steps="想办法"))),confidence=Confidence.SUPPORTED))}
        val a=KnowledgePoint(name="已有甲");val b=KnowledgePoint(name="已有乙")
        assertThrows(IllegalArgumentException::class.java){KnowledgeActions.propose(Snapshot(knowledgePoints=listOf(a,b)),"重命名",listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"重命名",ref=b.id,expectedRevision=b.revision,node=NodeDraft(a.name,b.type))),listOf(a.id,b.id))}
    }
    @Test fun deepLegacyRenameAndArchiveRemainPossibleButNewDepthIsBounded() {
        val nodes=mutableListOf<KnowledgePoint>();repeat(50){nodes+=KnowledgePoint(name="历史层$it",parentId=nodes.lastOrNull()?.id)}
        val original=Snapshot(knowledgePoints=nodes);val last=nodes.last()
        val proposed=KnowledgeActions.propose(original,"仅改深层旧名",listOf(KnowledgeChange(KnowledgeOperation.UPDATE,"名字修订",ref=last.id,expectedRevision=last.revision,node=NodeDraft("更清晰的名字",last.type,last.parentId))),listOfNotNull(last.id,last.parentId))
        var s=KnowledgeActions.accept(proposed,proposed.knowledgeProposals.last().id);assertEquals(50,s.knowledgePoints.size)
        s=KnowledgeActions.archive(s,s.knowledgePoints.first {it.id==last.id},true);s=KnowledgeActions.accept(s,s.knowledgeProposals.last().id)
        assertTrue(s.knowledgePoints.first {it.id==last.id}.archived)
    }
}
