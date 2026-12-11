package cn.shishu.core

/** One generation of adjacency indexes; callers construct and query it on a background dispatcher. */
data class KnowledgePage(val nodes:List<KnowledgePoint> = emptyList(),val total:Int = 0)
class KnowledgeTreeIndex(val points:List<KnowledgePoint>) {
    val byId=points.associateBy {it.id}
    private val order=compareBy<KnowledgePoint> {it.type.ordinal}.thenBy {it.name}.thenBy {it.id}
    private val active=points.filter {it.active}.sortedWith(order)
    private val archived=points.filterNot {it.active}.sortedWith(order)
    private val children=active.flatMap {p->(listOf(p.parentId)+p.crossParents).map {it to p}}.groupBy({it.first},{it.second})
    fun page(parent:String?=null,query:String="",history:Boolean=false,offset:Int=0,limit:Int=100):KnowledgePage {
        require(offset>=0 && limit in 1..100)
        val source=if(history)archived else if(query.isBlank())children[parent].orEmpty()else active
        val q=normalize(query)
        val matched=if(q.isBlank())source else source.filter {q in normalize(it.name+it.aliases.joinToString()+it.chapter)}
        return KnowledgePage(matched.drop(offset).take(limit),matched.size)
    }
}
class KnowledgeTreeProjector {
    private var previous:List<KnowledgePoint>?=null;private var index:KnowledgeTreeIndex?=null
    var builds=0;private set
    fun update(s:Snapshot):KnowledgeTreeIndex {
        if(previous!=s.knowledgePoints){previous=s.knowledgePoints;index=KnowledgeTreeIndex(s.knowledgePoints);builds++}
        return requireNotNull(index)
    }
}

/** Explicit backup restore cannot quietly resurrect an identity previously archived on this installation. */
object KnowledgeRestoration {
    fun prepare(incoming:Snapshot,current:Snapshot,time:Long=now()):Snapshot {
        val byId=incoming.knowledgePoints.associateBy {it.id}.toMutableMap()
        val currentById=current.knowledgePoints.associateBy {it.id}
        val tombstones=current.knowledgePoints.filterNot {it.active}
        val pending=java.util.ArrayDeque<String>()
        tombstones.forEach {p->byId[p.id]=p;pending.add(p.id)}
        val visited=mutableSetOf<String>()
        while(pending.isNotEmpty()) {
            val id=pending.removeFirst();if(!visited.add(id))continue
            val node=byId.getValue(id)
            (listOfNotNull(node.parentId)+node.crossParents+node.supersededBy).forEach {ref->
                val isParent=ref==node.parentId || ref in node.crossParents
                if(ref !in byId || isParent && byId[ref]?.type !in setOf(KnowledgeType.DOMAIN,KnowledgeType.TOPIC,KnowledgeType.CONCEPT,KnowledgeType.METHOD_GROUP)){val retained=requireNotNull(currentById[ref]) {"归档历史缺少依赖，无法安全恢复"};byId[ref]=retained.copy(archived=true);pending.add(ref)}
            }
        }
        // A restored child cannot acquire an active entrance beneath an archived parent.
        var changed=true
        while(changed){changed=false;byId.values.toList().filter {it.active}.forEach {p->
            if((listOfNotNull(p.parentId)+p.crossParents).any {byId[it]?.active==false}){byId[p.id]=p.copy(archived=true,revision=p.revision+1);changed=true}
        }}
        val ids=tombstones.map {it.id}.toSet()
        val history=current.knowledgeHistory.filter {h->h.after.any {it.id in ids}}
        val proposals=current.knowledgeProposals.filter {p->p.state==ProposalState.APPLIED && history.any {it.proposalId==p.id}}
        val itemIds=incoming.items.map { it.id }.toSet()
        val removedKnowledge=current.knowledgeLinks.filter { it.itemId in itemIds && it.knowledgeId in byId && it.userEdited && !it.active }
        val removedMethods=current.methodLinks.filter { it.itemId in itemIds && it.methodId in byId && it.userEdited && !it.active }
        val suppressed=incoming.preferences.suppressedEventIds + current.preferences.suppressedEventIds
        val localReceipts = current.receipts.associateBy { it.id }
        for (local in current.receipts.filter { it.revisions.isNotEmpty() && it.sourceId in itemIds }) {
            val saved = incoming.receipts.singleOrNull { it.id == local.id }
            require(saved?.revisions?.take(local.revisions.size) == local.revisions) { "备份缺少本机已保存的收录修订；未替换现有资料" }
            val edits = local.revisions.mapTo(mutableSetOf()) { it.id }
            val original = current.dialogues.single { it.sourceTaskId == local.taskId && it.itemId == local.sourceId }
            val history = incoming.dialogues.singleOrNull { it.id == original.id }?.applications.orEmpty()
            require(history.filter { it.id in edits } == original.applications.filter { it.id in edits }) { "备份中的修订原值或出处发生改变；未替换现有资料" }
        }
        for (prior in current.dialogues.filter { it.itemId in itemIds }) {
            val protected = prior.applications.filter { app -> app.results.values.any { it.disposition == ReviewDisposition.BLOCKED } && app.decisions.isNotEmpty() }
            if (protected.isNotEmpty()) require(incoming.dialogues.find { it.id == prior.id }?.applications?.containsAll(protected) == true) { "备份缺少本机逐项反馈的部分写入回执，未替换资料" }
        }
        val rejected = current.knowledgeProposals.filter { it.state == ProposalState.REJECTED }.associateBy { it.id }
        val s=incoming.copy(items=TranscriptFeedback.restore(incoming,current), knowledgePoints=byId.values.toList(),receipts=incoming.receipts.map { receipt ->
            val local = localReceipts[receipt.id]?.takeIf { it.sourceId == receipt.sourceId && it.taskId == receipt.taskId }
            receipt.copy(directoryAllowed=false, transcriptionAllowed=false, targets = receipt.targets.map { target ->
                val holds = local?.targets?.find { it.itemId == target.itemId }?.deniedLinks.orEmpty()
                target.copy(deniedLinks = (holds.keys + target.deniedLinks.keys).associateWith { holds[it].orEmpty() + target.deniedLinks[it].orEmpty() })
            }) },
            knowledgeLinks=(removedKnowledge+incoming.knowledgeLinks).distinctBy { Triple(it.itemId,it.knowledgeId,it.role) },
            methodLinks=(removedMethods+incoming.methodLinks).distinctBy { it.itemId to it.methodId },
            events=incoming.events.map { if(it.id in suppressed) it.copy(excluded=true) else it },
            memories=incoming.memories.filterNot { it.eventIds.any(suppressed::contains) },
            knowledgeHistory=(incoming.knowledgeHistory+history).distinctBy {it.id},
            knowledgeProposals=(incoming.knowledgeProposals+proposals).distinctBy {it.id}.map { proposal -> rejected[proposal.id]?.let { proposal.copy(state=ProposalState.REJECTED,result=it.result,decidedAt=it.decidedAt) }
                ?: if(proposal.state==ProposalState.PENDING)proposal.copy(state=ProposalState.STALE,result="从备份恢复；请重新提出要求，未自动联网")else proposal},
            preferences=incoming.preferences.copy(suppressedEventIds=suppressed,contextEpoch=maxOf(time,current.preferences.contextEpoch+1,incoming.preferences.contextEpoch+1),autoAnalysis=false,autoConsent=false),
            tasks=incoming.tasks.map {if(it.status !in TaskQueue.terminal)it.copy(status=TaskStatus.PAUSED,lease="",error="从备份恢复；需明确重新发起，不自动联网")else it})
        return CatalogState.changed(incoming,ErrorEvidence.withdrawInvalid(ErrorFeedback.restore(AutomaticMethods.restore(s,current),current))).also(Validation::snapshot)
    }
}
