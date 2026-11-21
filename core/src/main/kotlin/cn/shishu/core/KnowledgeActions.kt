package cn.shishu.core

/** Human UI actions share the exact planner with AI proposals; these methods never make network calls. */
object KnowledgeActions {
    fun propose(s: Snapshot, request: String, changes: List<KnowledgeChange>, allowed: List<String>): Snapshot {
        val p = KnowledgeProposal(request=request,revision=s.catalogRevision,contextEpoch=s.preferences.contextEpoch,sources=emptyList(),allowedNodeIds=allowed,
            reply=KnowledgeReply(changes,confidence=Confidence.SUPPORTED))
        require(allowed.size <= KnowledgeChanges.MAX_NODES)
        KnowledgeChanges.preview(s,p)
        return s.copy(knowledgeProposals=s.knowledgeProposals+p)
    }
    fun accept(s: Snapshot, id: String, expectedImpact: String? = null): Snapshot {
        val p=s.knowledgeProposals.first {it.id==id}
        if(p.state==ProposalState.APPLIED) return s
        if(expectedImpact!=null) require(KnowledgeChanges.preview(s,p).signature()==expectedImpact) { "受影响的资料或节点已有变化，请重新查看后决定" }
        val task=s.tasks.find {it.id==p.taskId}
        val next=IntakeDirectory.apply(s,p,true)
        if(task?.kind==TaskKind.ORGANIZE) s.receipts.singleOrNull { it.taskId == task.id }?.let { return IntakeDirectory.continueLocal(next,it.id) }
        if(task?.kind!=TaskKind.KNOWLEDGE)return next
        return TaskQueue.update(next,task.copy(status=TaskStatus.COMPLETED,stage=TaskStage.DONE,lease="",error="用户确认后已应用结构提案",catalogRevision=next.catalogRevision))
    }
    fun reject(s: Snapshot, id: String): Snapshot {
        val p=s.knowledgeProposals.first {it.id==id}
        val next=KnowledgeChanges.reject(s,id)
        return p.taskId?.takeIf { id -> s.tasks.any { it.id == id && it.kind == TaskKind.KNOWLEDGE } }?.let { TaskQueue.stop(next,it) } ?: next
    }
    fun child(s: Snapshot, parent: KnowledgePoint, name: String, conditions: String, steps: String): Snapshot {
        require(parent.active && parent.type in setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP))
        val changes=buildList {
            if(parent.type==KnowledgeType.METHOD) add(KnowledgeChange(KnowledgeOperation.UPDATE,"保留原方法身份和旧尝试，改为不评分的方法组",ref=parent.id,expectedRevision=parent.revision,
                node=NodeDraft(parent.name,KnowledgeType.METHOD_GROUP,parent.parentId,parent.crossParents,parent.aliases,parent.concept,parent.conditions,parent.methods,parent.pitfalls)))
            add(KnowledgeChange(KnowledgeOperation.ADD,"用户明确添加真正子方法；不继承旧尝试",localId="@child",node=NodeDraft(name,KnowledgeType.METHOD,parent.id,conditions=conditions,steps=steps)))
        }
        return propose(s,"在「${parent.name}」下添加子方法",changes,(listOf(parent.id)+listOfNotNull(parent.parentId)+parent.crossParents).distinct())
    }
    fun archive(s: Snapshot, point: KnowledgePoint, subtree: Boolean): Snapshot = propose(s,"从活动树移除「${point.name}」，保留历史",
        listOf(KnowledgeChange(KnowledgeOperation.ARCHIVE,"用户要求归档；后代处理见整批预览",ref=point.id,expectedRevision=point.revision,subtree=subtree)),listOf(point.id))
    fun restore(s: Snapshot, point: KnowledgePoint): Snapshot = propose(s,"恢复「${point.name}」的原身份与关联",
        listOf(KnowledgeChange(KnowledgeOperation.RESTORE,"用户明确恢复归档节点",ref=point.id,expectedRevision=point.revision)),listOf(point.id))
}
