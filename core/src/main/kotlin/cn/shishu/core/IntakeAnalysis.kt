package cn.shishu.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

object IntakeAnalysis {
    fun decode(raw: String): Pair<AnalysisProposal, String> {
        require(raw.length <= 200_000)
        val document = codec.parseToJsonElement(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).jsonObject
        val payload = (document - "knowledgeChanges" - "errors" - "methodObservations").toMutableMap()
        (payload["segments"] as? JsonArray)?.let { segments ->
            val digest = transcriptDigest(segments.toString())
            payload["segments"] = JsonArray(segments.mapIndexed { index, value ->
                if (value is JsonObject && "id" !in value) JsonObject(value + ("id" to JsonPrimitive(Dialogues.stable("segment:$digest:$index")))) else value
            })
        }
        val parsed = AnalysisPipeline.parse(JsonObject(payload).toString(), intake = true)
        val errors = (document["errors"] as? JsonArray)?.takeIf { it.size <= 20 }.orEmpty().mapNotNull { entry ->
            runCatching { codec.decodeFromJsonElement<ErrorCandidate>(entry) }.getOrNull()?.takeIf {
                it.quote.isNotBlank() && it.quote.length <= 2000 && it.knowledge.isNotBlank() && it.knowledge.length <= 60 &&
                    it.explanation.isNotBlank() && it.explanation.length <= 2000 && it.conditionQuote.length <= 2000 &&
                    it.confidence != Confidence.CONFIRMED && (it.problemIndex == null || it.problemIndex in parsed.items.indices) &&
                    it.segmentIds.size <= 100 && it.segmentIds.distinct().size == it.segmentIds.size
            }
        }
        val body = parsed.copy(errors = errors, methodObservations = MethodObservationInput.read(document, parsed.items.size))
        val directory = document["knowledgeChanges"]?.takeUnless { it == JsonNull } ?: return body to ""
        return try { body.copy(knowledgeChanges = KnowledgeChanges.parse(directory.toString())) to "" }
        catch (_: IllegalArgumentException) { body to "目录建议格式或范围不合法，未写入知识库" }
    }

    fun apply(s: Snapshot, receipt: IntakeReceipt, task: StudyTask): Snapshot {
        if (s.tasks.singleOrNull { it.id == receipt.taskId } != task || s.receipts.singleOrNull { it.id == receipt.id } != receipt ||
            !task.automatic || task.kind != TaskKind.ORGANIZE || task.stage != TaskStage.APPLY || !TaskQueue.owns(s, task.id, task.lease)) return s
        fun stale() = TaskQueue.update(s, task.copy(status = TaskStatus.STALE, lease = "", error = "收录、发送凭据或有效裁剪已变化，未采用旧响应"))
        if (!receipt.transcriptionAllowed || !task.possiblySent || task.intakeDispatchStamp != receipt.dispatchStamp() ||
            task.itemId != receipt.sourceId || s.item(receipt.sourceId).currentIntakeId != receipt.id ||
            receipt.images != ImageInputs.sources(s, receipt.sourceId)) return stale()
        if (receipt.targets.isNotEmpty()) return if (receipt.responseDigest == transcriptDigest(task.artifact)) IntakeBodies.settle(s, receipt) else stale()
        if (task.inputVersion != receipt.version || task.inputDigest != receipt.digest) return stale()
        val (parsed, issue) = decode(task.artifact); val proposal = AnalysisPipeline.sourced(s, receipt.sourceId, parsed, intake = true)
        var next = IntakeBodies.bind(s, receipt.copy(defaultAdoption = true), proposal)
        val bound = next.receipts.single { it.id == receipt.id }
        next = IntakeBodies.adopt(next, bound, next.dialogues.single { it.sourceTaskId == task.id }, proposal)
        fun note(message: String) = Intakes.put(next, next.receipts.single { it.id == receipt.id }.copy(directoryNote = message))
        if (!receipt.directoryAllowed) return note("本次目录写入已停用，保留正文与原结果")
        if (issue.isNotEmpty()) return note(issue)
        if (task.catalogRevision != s.catalogRevision || task.contextEpoch != s.preferences.contextEpoch) return note("目录或授权上下文已改变，旧建议未写入")
        return try { IntakeDirectory.prepare(next, receipt.id, proposal) } catch (failure: IllegalArgumentException) {
            note("本次知识未关联：" + (failure.message?.takeIf { !it.contains("Exception") }?.take(240) ?: "范围或引用校验失败"))
        } catch (_: IllegalStateException) { note("本次知识未关联：目录变更与当前资料冲突") }
    }
}

object IntakeDirectory {
    private val methodTypes = setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP)
    private data class NodeRef(val id: String, val ref: String, val names: List<String>, val method: Boolean, val active: Boolean, val revision: Long)

    internal fun prepare(s: Snapshot, receiptId: String, analysis: AnalysisProposal): Snapshot {
        val receipt = s.receipts.single { it.id == receiptId }; val task = s.tasks.single { it.id == receipt.taskId }
        val primary = Dialogues.stable("knowledge-proposal:${task.id}"); val sources = listOf(receipt.sourceId)
        val declared = analysis.knowledgeChanges
        val changes = declared?.changes.orEmpty().toMutableList()
        val allowed = KnowledgeRequests.nodes(s, task)
        val nodes = allowed.map { NodeRef(it.id,it.id,it.aliases + it.name,it.type in methodTypes,it.active,it.revision) }.toMutableList()
        fun addition(change: KnowledgeChange) {
            val ref = requireNotNull(change.localId); val node = requireNotNull(change.node)
            nodes += NodeRef(Dialogues.stable("$primary:$ref"), ref, node.aliases + node.name, node.type in methodTypes, true, 1)
        }
        changes.filter { it.operation == KnowledgeOperation.ADD }.forEach(::addition)
        var unresolved = false
        val targets = receipt.targets.map { target ->
            val part = analysis.items[target.position]
            val bindings = mutableMapOf<ReviewKind, MutableMap<String,String>>()
            val refs = (part.knowledge.map { it to false } + part.methods.map { it to true }).mapNotNull { (label, method) ->
                fun matches(node: NodeRef) = node.id == label || node.ref == label || node.names.any { normalize(it) == normalize(label) }
                val matching = nodes.filter { it.id == label || it.ref == label }.ifEmpty { nodes.filter(::matches) }
                val hit = matching.singleOrNull { it.active && it.method == method }
                val resolved = if (hit != null) hit else if (declared == null && matching.isEmpty() && !label.startsWith('@') && !label.matches(Regex("[a-f0-9-]{36}"))) {
                    val add = KnowledgeChange(KnowledgeOperation.ADD, "资料正文中的明确标签", sources, localId = "@label${changes.size}", node = NodeDraft(label, if (method) KnowledgeType.CANDIDATE else KnowledgeType.CONCEPT))
                    changes += add; addition(add); nodes.last()
                } else { unresolved = true; null }
                resolved?.also { bindings.getOrPut(if (method) ReviewKind.METHODS else ReviewKind.KNOWLEDGE) { mutableMapOf() }[label] = it.id }
            }.distinctBy { it.id }
            target.copy(nodeIds = refs.map { it.id }, nodeVersions = refs.associate { it.id to it.revision }, linkBindings = bindings)
        }
        changes.indices.forEach { index ->
            val change = changes[index]
            if (change.operation == KnowledgeOperation.LINK) {
                require(change.itemId == receipt.sourceId) { "关联超出收录来源" }
                if (targets.size > 1) {
                    val node = nodes.singleOrNull { it.ref == change.ref } ?: error("未提供的节点")
                    val target = requireNotNull(targets.singleOrNull { node.id in it.nodeIds }) { "整页关联没有唯一子题归属，整批未写入" }
                    changes[index] = change.copy(itemId = target.itemId)
                }
            }
        }
        if (targets.size == 1 && (targets.single().body == BodyState.SAVED || s.knowledgeLinks.any { it.itemId==receipt.sourceId && !it.active && it.userEdited } || s.methodLinks.any { it.itemId==receipt.sourceId && !it.active && it.userEdited })) targets.single().nodeIds.forEach { id ->
            val ref = nodes.single { it.id == id }.ref
            if (receipt.defaultAdoption && declared?.changes?.any { it.operation !in setOf(KnowledgeOperation.ADD, KnowledgeOperation.LINK) } == true &&
                declared.changes.none { ref in listOf(it.ref, it.target, it.localId) }) return@forEach
            if (changes.none { it.operation == KnowledgeOperation.LINK && it.ref == ref && it.itemId == receipt.sourceId })
                changes += KnowledgeChange(KnowledgeOperation.LINK, "该题明确涉及", sources, ref = ref, itemId = receipt.sourceId)
        }
        var next = Intakes.put(s, receipt.copy(targets = targets, directoryScope = allowed.associate { it.id to it.revision }, directoryNote = if (unresolved) "部分关联缺少唯一节点依据，没有猜测" else ""))
        if (changes.isNotEmpty()) {
            val reply = declared?.copy(changes = changes) ?: KnowledgeReply(changes, confidence = analysis.confidence)
            next = KnowledgeChanges.receive(next, task, reply)
            val proposal = next.knowledgeProposals.single { it.id == primary }
            val impact = KnowledgeChanges.preview(next, proposal)
            if (impact.safe) {
                next = if (waiting(next, proposal)) next.copy(knowledgeProposals=next.knowledgeProposals.map { if(it.id==proposal.id) it.copy(awaitsBodyOnly=true,result="相应题保存后自动关联，不需批准") else it }) else apply(next, proposal, false)
            } else if (receipt.defaultAdoption && declared != null) next = independentLabels(next, proposal, impact)
        }
        return continueLocal(next, receipt.id)
    }

    private fun independentLabels(snapshot: Snapshot, proposal: KnowledgeProposal, impact: KnowledgeImpact): Snapshot {
        val reserved = (impact.before + impact.after).mapTo(mutableSetOf()) { it.id }
        for (change in proposal.reply.changes) reserved += listOfNotNull(change.ref, change.target, change.node?.parent) + change.node?.crossParents.orEmpty()
        val receipt = snapshot.receipts.single { it.taskId == proposal.taskId }
        val candidate = linkSaved(snapshot, receipt, independentOf = reserved)
        if (candidate === snapshot) return snapshot
        val rebound = proposal.copy(revision = candidate.catalogRevision, sources = proposal.sources.map { it.copy(digest = TaskQueue.digest(candidate, it.itemId)) })
        if (!KnowledgeChanges.current(candidate, rebound) || KnowledgeChanges.preview(candidate, rebound).signature() != impact.signature()) return snapshot
        return candidate.copy(knowledgeProposals = candidate.knowledgeProposals.map { if (it.id == proposal.id) rebound else it })
    }

    fun waiting(s: Snapshot, proposal: KnowledgeProposal): Boolean {
        val receipt = s.receipts.singleOrNull { proposal.taskId != null && it.taskId == proposal.taskId } ?: return false
        return proposal.reply.changes.filter { it.operation == KnowledgeOperation.LINK }.any { change ->
            receipt.targets.any { it.itemId == change.itemId && it.body != BodyState.SAVED }
        }
    }

    internal fun apply(s: Snapshot, proposal: KnowledgeProposal, confirmed: Boolean): Snapshot {
        val receipt = s.receipts.singleOrNull { proposal.taskId != null && it.taskId == proposal.taskId } ?: return KnowledgeChanges.apply(s, proposal.id, confirmed)
        require(proposal.state==ProposalState.PENDING && receipt.directoryAllowed) { "旧目录决定不可再应用" }
        require(!ReviewLinks.denied(s, receipt, proposal)) { "这道题已明确否定本次关联，整批未写入" }
        val impact = KnowledgeChanges.preview(s, proposal)
        if (waiting(s, proposal)) {
            require(confirmed)
            return s.copy(knowledgeProposals = s.knowledgeProposals.map { if (it.id == proposal.id) it.copy(agreedImpact = impact.signature(), reviewDeferred = false, awaitsBodyOnly = false, result = "已同意，待相应题保存；尚未更改目录") else it })
        }
        return rebind(s, KnowledgeChanges.apply(s, proposal.id, confirmed), receipt)
    }

    private fun rebind(before: Snapshot, after: Snapshot, receipt: IntakeReceipt): Snapshot {
        val dialogue = before.dialogues.singleOrNull { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId } ?: return after
        if (before.item(receipt.sourceId).currentIntakeId != receipt.id || TaskQueue.digest(before, receipt.sourceId) != dialogue.inputDigest) return after
        val targets = dialogue.targets.map { target -> if (target.version == null || before.items.none { it.id == target.itemId } || TaskQueue.digest(before, target.itemId) != target.digest) target
            else target.copy(digest = TaskQueue.digest(after, target.itemId)) }
        val task = after.tasks.single { it.id == receipt.taskId }; val digest = TaskQueue.digest(after, receipt.sourceId)
        return AutomaticMethods.reconcile(Dialogues.put(TaskQueue.update(after, task.copy(inputDigest = digest)), dialogue.copy(inputDigest = digest, targets = targets,
            contextEpoch = if (dialogue.contextEpoch == before.preferences.contextEpoch) after.preferences.contextEpoch else dialogue.contextEpoch)), receipt.id)
    }

    fun continueLocal(s: Snapshot, receiptId: String): Snapshot {
        val receipt = s.receipts.single { it.id == receiptId }; var next = s
        if (!receipt.directoryAllowed || !s.preferences.autoAnalysis || !s.preferences.autoConsent || s.item(receipt.sourceId).currentIntakeId != receipt.id) return s
        val dialogue = s.dialogues.singleOrNull { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId } ?: return s
        val primary = s.knowledgeProposals.find { it.id == Dialogues.stable("knowledge-proposal:${receipt.taskId}") }
        if (primary != null && primary.state != ProposalState.APPLIED) {
            if (primary.state != ProposalState.PENDING || !KnowledgeChanges.current(s, primary) || waiting(s, primary)) return s
            if (ReviewLinks.denied(s, receipt, primary)) return KnowledgeChanges.reject(s, primary.id)
            if (primary.reviewDeferred) return s
            if (primary.agreedImpact == null && ReviewLinks.managesProposal(s, receipt, dialogue, primary)) return ReviewLinks.requireDirectoryDecision(s, receipt, dialogue)
            val preview = KnowledgeChanges.preview(s, primary)
            if (primary.agreedImpact != null && primary.agreedImpact != preview.signature()) return s.copy(knowledgeProposals = s.knowledgeProposals.map {
                if (it == primary) it.copy(agreedImpact = null, result = "影响范围已变，请重新决定") else it })
            if (!preview.safe && primary.agreedImpact == null) return if(primary.awaitsBodyOnly) s.copy(knowledgeProposals=s.knowledgeProposals.map { if(it==primary) it.copy(awaitsBodyOnly=false,result="关联影响已变，请预览后决定") else it }) else s
            next = apply(s, primary, primary.agreedImpact != null)
        }
        return linkSaved(next, receipt)
    }

    private fun linkSaved(snapshot: Snapshot, receipt: IntakeReceipt, independentOf: Set<String>? = null): Snapshot {
        var next = snapshot
        val dialogue = snapshot.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
        val finished = mutableSetOf<String>()
        for (target in receipt.targets.filter { !it.linksSettled && it.body == BodyState.SAVED && it.nodeIds.isNotEmpty() }) {
            val item = next.items.find { it.id == target.itemId && !it.archived } ?: continue
            val id = Dialogues.stable("${if (independentOf == null) "intake-link" else "intake-independent"}:${receipt.id}:${item.id}")
            if (next.knowledgeProposals.any { it.id == id }) continue
            val bound = next.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }.targets[target.position]
            if (bound.version != item.inputVersion || bound.digest != TaskQueue.digest(next, item.id) || Captures.blocked(next, item.id)) continue
            val missing = target.nodeIds.filter { nodeId -> (independentOf == null || nodeId !in independentOf && receipt.directoryScope?.get(nodeId) == target.nodeVersions[nodeId]) && next.knowledgePoints.any { it.id == nodeId && it.active && it.revision == target.nodeVersions[nodeId] &&
                !target.denies(it) && !ReviewLinks.managed(dialogue, target.position, it.reviewKind) } &&
                next.knowledgeLinks.none { it.itemId == item.id && it.knowledgeId == nodeId && it.role == LinkRole.INVOLVED && it.active } && next.methodLinks.none { it.itemId == item.id && it.methodId == nodeId && it.active } }
            if (independentOf == null) finished += target.itemId
            if (missing.isEmpty()) continue
            val reply = KnowledgeReply(missing.map { KnowledgeChange(KnowledgeOperation.LINK,"这道已存题的明确归属",listOf(item.id),ref = it,itemId = item.id) }, confidence = Confidence.SUPPORTED)
            val proposal = KnowledgeProposal(id, receipt.taskId, "关联已保存的正文", next.catalogRevision, next.preferences.contextEpoch,
                listOf(KnowledgeSource(item.id, item.inputVersion, TaskQueue.digest(next, item.id))), missing, reply, automatic = true)
            val impact = KnowledgeChanges.preview(next, proposal)
            if (independentOf != null && !impact.safe) continue
            next = next.copy(knowledgeProposals = next.knowledgeProposals + proposal)
            if (impact.safe) next = apply(next, proposal, false)
        }
        return if(finished.isEmpty()) next else Intakes.put(next,receipt.copy(targets=receipt.targets.map { if(it.itemId in finished) it.copy(linksSettled=true) else it }))
    }
}
