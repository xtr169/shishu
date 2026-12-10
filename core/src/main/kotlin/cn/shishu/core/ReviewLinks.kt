package cn.shishu.core

internal val ReviewKind.isLink get() = this == ReviewKind.KNOWLEDGE || this == ReviewKind.METHODS
internal val KnowledgePoint.reviewKind get() = when (type) {
    KnowledgeType.METHOD, KnowledgeType.METHOD_GROUP, KnowledgeType.CANDIDATE -> ReviewKind.METHODS
    else -> ReviewKind.KNOWLEDGE
}

private fun Snapshot.activeIds(item: String, kind: ReviewKind): Set<String> {
    val ids = if (kind == ReviewKind.METHODS) methodLinks.filter { it.itemId == item && it.active }.map { it.methodId }
        else knowledgeLinks.filter { it.itemId == item && it.role == LinkRole.INVOLVED && it.active }.map { it.knowledgeId }
    return knowledgePoints.filter { it.id in ids && it.active && it.reviewKind == kind }.mapTo(mutableSetOf()) { it.id }
}

internal fun IntakeTarget.denies(point: KnowledgePoint) = deniedLinks[point.reviewKind].orEmpty().any { Knowledge.matches(point, it) }

internal object ReviewLinks {
    private data class Lane(val field: ReviewField, val item: String, val desired: Set<String>, val missing: Set<String>, val batch: KnowledgeProposal?)
    private fun blocked(reason: String) = ReviewResult(ReviewDisposition.BLOCKED, reason)

    fun rebase(before: Snapshot, saved: Snapshot, dialogue: ReviewDialogue): Snapshot {
        val scope = dialogue.targets.map { it.itemId }.toSet() + dialogue.itemId
        val current = before.knowledgeProposals.filter { it.taskId == dialogue.sourceTaskId && it.state == ProposalState.PENDING && KnowledgeChanges.current(before, it) }.map { it.id }.toSet()
        return saved.copy(knowledgeProposals = saved.knowledgeProposals.map { proposal ->
            if (proposal.id !in current || proposal.state != ProposalState.PENDING || proposal.sources.any { it.itemId !in scope }) proposal
            else proposal.copy(contextEpoch = saved.preferences.contextEpoch, sources = proposal.sources.map { source ->
                KnowledgeSource(source.itemId, saved.item(source.itemId).inputVersion, TaskQueue.digest(saved, source.itemId))
            })
        })
    }

    fun settle(before: Snapshot, staged: Snapshot, dialogue: ReviewDialogue, receipt: IntakeReceipt?, fields: List<ReviewField>,
        operation: String, results: MutableMap<String, ReviewResult>): Snapshot {
        var next = staged
        val primary = staged.knowledgeProposals.find { it.id == Dialogues.stable("knowledge-proposal:${dialogue.sourceTaskId}") }
        val task = before.tasks.find { it.id == dialogue.sourceTaskId }
        val scope = receipt?.directoryScope ?: primary?.allowedNodeIds?.associateWith { before.knowledgePoints.find { point -> point.id == it }?.revision } ?:
            if (task != null && task.catalogRevision == before.catalogRevision) runCatching { KnowledgeRequests.nodes(before, task).associate { it.id to it.revision } }.getOrDefault(emptyMap()) else emptyMap()
        val targets = receipt?.targets.orEmpty().associateBy { it.itemId }.toMutableMap()
        val lanes = mutableListOf<Lane>()
        for (field in fields) {
            val itemId = dialogue.targets[requireNotNull(field.problem)].itemId
            val target = targets[itemId]
            val active = next.activeIds(itemId, field.kind)
            val derived = receipt?.let { intake -> next.knowledgeProposals.find { it.id == Dialogues.stable("intake-link:${intake.id}:$itemId") } }
            val proposals = listOfNotNull(primary, derived)
            val allowed = scope.keys + target?.nodeIds.orEmpty() + active
            val points = next.knowledgePoints.filter { it.id in allowed && it.reviewKind == field.kind }
            fun resolve(label: String): KnowledgePoint? {
                val bound = target?.linkBindings?.get(field.kind)?.get(label) ?: if (label.startsWith('@') && primary != null)
                    Dialogues.stable("${primary.id}:$label").takeIf { it in target?.nodeIds.orEmpty() } else null
                if (bound != null || label.matches(Regex("[a-f0-9-]{36}"))) return points.singleOrNull { it.id == (bound ?: label) && it.active }
                return points.singleOrNull { it.active && Knowledge.matches(it, label) }
            }
            if (field.state in transcriptDenials) {
                if (target != null && field.state == ReviewState.REJECTED) {
                    val labels = field.value.labels + dialogue.edits.find { it.change.fieldId == field.id }?.change?.after?.labels.orEmpty()
                    val denied = target.deniedLinks[field.kind].orEmpty() + labels + labels.mapNotNull { resolve(it)?.id ?: target.linkBindings[field.kind]?.get(it) }
                    targets[itemId] = target.copy(deniedLinks = target.deniedLinks + (field.kind to denied))
                }
                results[field.id] = ReviewResult(ReviewDisposition.RECORDED, if (field.state == ReviewState.REJECTED) "已记录有误，不新增或移除现有关联" else "已记录存疑，不更改关联")
                continue
            }
            val nodes = field.value.labels.map(::resolve)
            val desired = nodes.filterNotNull().mapTo(mutableSetOf()) { it.id }
            val missing = desired - active
            val removed = if (field.kind == ReviewKind.METHODS) next.methodLinks.any { it.itemId == itemId && it.methodId in missing && !it.active && it.userEdited }
                else next.knowledgeLinks.any { it.itemId == itemId && it.knowledgeId in missing && it.role == LinkRole.INVOLVED && !it.active && it.userEdited }
            val reason = when {
                target != null && target.body != BodyState.SAVED || next.items.none { it.id == itemId && !it.archived } -> "目标题尚未保存，未建立关联"
                nodes.any { it == null } -> "名称、别名或来源 ID 没有唯一的活动节点，或角色不符"
                nodes.filterNotNull().any { target?.denies(it) == true } -> "本次来源的关联已明确否定"
                !desired.containsAll(active) -> "将移除现有活动关联，需单独决定"
                removed -> "该关联已由人工移除，不自动恢复"
                missing.isEmpty() -> null
                receipt?.directoryAllowed == false -> "本次收录没有目录写入授权"
                receipt != null && receipt.directoryScope == null && primary == null && receipt.directoryNote.isNotBlank() -> "原目录建议未通过范围校验，不另建关联"
                proposals.any { it.state in setOf(ProposalState.REJECTED, ProposalState.STALE) } -> "原目录提案已拒绝或过期，不另建关联"
                nodes.filterNotNull().any { it.id in missing && (target?.nodeVersions?.get(it.id) ?: scope[it.id]) != it.revision } -> "节点版本或授权范围已改变"
                else -> null
            }
            if (reason != null) results[field.id] = blocked(reason)
            else if (missing.isEmpty()) results[field.id] = ReviewResult(ReviewDisposition.UNCHANGED, "活动关联的身份集合已一致，未改写标签或来源")
            else lanes += Lane(field, itemId, desired, missing, proposals.firstOrNull { it.state == ProposalState.PENDING })
        }
        if (receipt != null && receipt.targets.any { targets[it.itemId] != it }) {
            val updated = receipt.copy(targets = receipt.targets.map { targets.getValue(it.itemId) }, revision = receipt.revision + 1)
            next = Intakes.put(next, updated)
            next.knowledgeProposals.filter { it.taskId == receipt.taskId && it.state == ProposalState.PENDING && denied(next, updated, it) }
                .forEach { next = KnowledgeChanges.reject(next, it.id) }
        }
        fun execute(group: List<Lane>, original: KnowledgeProposal?) {
            val pairs = group.flatMap { lane -> lane.missing.map { lane.item to it } }.toSet()
            val proposal = original?.let { batch -> next.knowledgeProposals.single { it.id == batch.id } } ?: run {
                val lane = group.single(); val item = next.item(lane.item)
                KnowledgeProposal(id = Dialogues.stable("review-link:$operation:${lane.field.id}"), request = "逐项核对：仅增加这道题的涉及关联",
                    revision = next.catalogRevision, contextEpoch = next.preferences.contextEpoch,
                    sources = listOf(KnowledgeSource(item.id, item.inputVersion, TaskQueue.digest(next, item.id))), allowedNodeIds = lane.missing.toList(),
                    reply = KnowledgeReply(lane.missing.map { KnowledgeChange(KnowledgeOperation.LINK, "选中题目的现存节点", listOf(item.id), ref = it, itemId = item.id) }, confidence = Confidence.SUPPORTED))
            }
            try {
                require(proposal.state == ProposalState.PENDING && proposal.reply.changes.all { it.operation == KnowledgeOperation.LINK }) { "原批含目录结构变更，不拆分执行" }
                val operations = proposal.reply.changes.map { it.itemId to it.ref }.toSet()
                val allowed = fields.filter { results[it.id]?.disposition == ReviewDisposition.UNCHANGED }.flatMap { field ->
                    val item = dialogue.targets[requireNotNull(field.problem)].itemId
                    next.activeIds(item, field.kind).map { item to it }
                } + group.flatMap { lane -> lane.desired.map { lane.item to it } }
                require(operations.containsAll(pairs) && allowed.containsAll(operations)) { "原批关联与本次选区不一致，未拆批或扩大范围" }
                val impact = KnowledgeChanges.preview(next, proposal)
                require(impact.safe && (proposal.agreedImpact == null || proposal.agreedImpact == impact.signature())) { "原批影响有冲突或已改变，需要单独决定" }
                val candidate = if (original == null) next.copy(knowledgeProposals = next.knowledgeProposals + proposal) else next
                val saved = KnowledgeChanges.apply(candidate, proposal.id, userConfirmed = true)
                require(group.all { saved.activeIds(it.item, it.field.kind) == it.desired }) { "目标题的活动关联未全部落库" }
                next = saved
                group.forEach { results[it.field.id] = ReviewResult(ReviewDisposition.WRITTEN, "已新增 ${it.missing.size} 条涉及关联，不是学习证据") }
            } catch (failure: IllegalArgumentException) {
                group.forEach { results[it.field.id] = blocked(failure.message?.take(450)?.takeIf(String::isNotBlank) ?: "目录校验不通过，未执行") }
            }
        }
        lanes.filter { it.batch != null }.groupBy { it.batch }.forEach { (proposal, group) -> execute(group, proposal) }
        lanes.filter { it.batch == null }.forEach { execute(listOf(it), null) }
        return next
    }

    fun denied(snapshot: Snapshot, receipt: IntakeReceipt, proposal: KnowledgeProposal): Boolean = proposal.reply.changes.any { change ->
        val target = receipt.targets.find { it.itemId == change.itemId } ?: return@any false
        if (change.operation != KnowledgeOperation.LINK) return@any false
        val id = if (change.ref?.startsWith('@') == true) Dialogues.stable("${proposal.id}:${change.ref}") else change.ref
        snapshot.knowledgePoints.find { it.id == id }?.let(target::denies) == true || target.deniedLinks.values.any { id in it || change.ref in it }
    }

    fun managed(dialogue: ReviewDialogue, position: Int, kind: ReviewKind): Boolean {
        val ids = dialogue.fields.filter { it.problem == position && it.kind in setOf(kind, ReviewKind.TEXT) }.map { it.id }
        return dialogue.applications.any { app -> ids.any { it in app.intent } }
    }
}
