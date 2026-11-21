package cn.shishu.core

data class SavedBodies(val snapshot: Snapshot, val ids: List<String>)

object IntakeBodies {
    fun bind(s: Snapshot, receipt: IntakeReceipt, proposal: AnalysisProposal): Snapshot {
        val task = s.tasks.single { it.id == receipt.taskId }
        val waiting = TaskQueue.update(s, task.copy(status = TaskStatus.NEEDS_CONFIRMATION, stage = TaskStage.APPLY, lease = ""))
        val opened = Dialogues.open(waiting, receipt.sourceId, task.id)
        val dialogue = opened.dialogues.single { it.sourceTaskId == task.id && it.itemId == receipt.sourceId }
        return Intakes.put(opened, receipt.copy(targets = dialogue.targets.map { target ->
            val part = proposal.items[target.problem]
            IntakeTarget(target.itemId, target.problem, part.printedNumber, uncertainty = part.uncertainty)
        }))
    }

    fun text(dialogue: ReviewDialogue, position: Int) = dialogue.fields.single { it.kind == ReviewKind.TEXT && it.problem == position }
    fun shown(dialogue: ReviewDialogue, field: ReviewField) = dialogue.edits.singleOrNull { it.change.fieldId == field.id }?.change?.after ?: field.value
    fun eligible(dialogue: ReviewDialogue, field: ReviewField): Boolean = field.kind == ReviewKind.TEXT && !field.locked &&
        field.state !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) && field.applied !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) &&
        shown(dialogue, field).text.isNotBlank()

    private fun source(s: Snapshot, receipt: IntakeReceipt, revision: Long): ReviewDialogue {
        val item = s.item(receipt.sourceId)
        val dialogue = s.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == item.id }
        require(item.currentIntakeId == receipt.id && !item.archived && !Captures.blocked(s, item.id) &&
            dialogue.invalidReason.isBlank() && dialogue.images == receipt.images && dialogue.images == Dialogues.images(s, item.id) &&
            item.inputVersion == dialogue.inputVersion && TaskQueue.digest(s, item.id) == dialogue.inputDigest) { "原页已编辑、重裁或移除子题；旧候选没有覆盖资料" }
        require(dialogue.revision == revision) { "预览内容已变化，请按当前正文重新选择" }
        return dialogue
    }

    fun saveBodies(s: Snapshot, receiptId: String, expectedRevision: Long, selectedTargetIds: Set<String>, operationId: String): SavedBodies =
        write(s, receiptId, expectedRevision, selectedTargetIds, operationId, automatic = false)

    internal fun transcribe(s: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue): Snapshot =
        write(s, receipt.id, dialogue.revision, setOf(receipt.sourceId), Dialogues.stable("transcription:${receipt.id}"), automatic = true).snapshot

    private fun write(s: Snapshot, receiptId: String, revision: Long, ids: Set<String>, operation: String, automatic: Boolean): SavedBodies {
        val receipt = s.receipts.single { it.id == receiptId }; val selected = receipt.targets.filter { it.itemId in ids }
        require(ids.isNotEmpty() && selected.size == ids.size && operation.matches(Regex("[a-f0-9-]{36}"))) { "请选择这次收录中的题" }
        val existing = s.dialogues.single { it.itemId == receipt.sourceId && it.sourceTaskId == receipt.taskId }
        existing.applications.find { it.id == operation }?.let { prior ->
            require(prior.changes.map { it.fieldId }.toSet() == selected.map { text(existing,it.position).id }.toSet()) { "这次保存标识已用于其他范围" }
        }
        if (selected.all { it.body == BodyState.SAVED }) return SavedBodies(s, selected.map { s.item(it.itemId).id })
        val dialogue = source(s, receipt, revision); val original = s.item(receipt.sourceId)
        require(!automatic || s.preferences.autoAnalysis && s.preferences.autoConsent && receipt.targets.size == 1)
        val changes = mutableListOf<ReviewChange>(); val changedFields = mutableMapOf<String, ReviewField>()
        var next = s
        for (target in selected.filterNot { it.body == BodyState.SAVED }) {
            val field = text(dialogue, target.position); val value = shown(dialogue, field); val binding = dialogue.targets[target.position]
            val prior = s.items.find { it.id == target.itemId }; val userText = prior != null && !prior.aiFilledText && prior.text.isNotBlank()
            require(target.body == BodyState.PENDING && (eligible(dialogue, field) || automatic && userText && field.locked && value.text == prior?.text) &&
                (!userText || prior?.text == value.text) && binding.version == prior?.inputVersion && (prior == null || !Captures.blocked(s, prior.id) && binding.digest == TaskQueue.digest(s, prior.id))) { "${target.label}的正文已锁定、被否定或已有修改；本批未保存，可只选其他题" }
            Dialogues.validateValue(dialogue, field, value)
            val base = prior ?: Item(id = target.itemId, sourceIds = listOf(original.id), sourceProblemIndex = target.position, collection = original.collection,
                kind = original.kind, source = original.source, reason = original.reason)
            val title = if (automatic && (base.title.isBlank() || base.aiFilledTitle)) dialogue.fields.single { it.kind == ReviewKind.TITLE }.value.text else base.title
            val item = base.copy(text = value.text, title = title, aiFilledTitle = title != base.title || base.aiFilledTitle, aiFilledText = automatic && !userText,
                inputVersion = base.inputVersion + if (prior != null && (value.text != prior.text || title != prior.title)) 1 else 0,
                updatedAt = now(), needsCheck = false, uncertainty = "")
            val links = if (prior != null) next.links else next.links + s.links.filter { it.itemId == original.id }.mapNotNull { link ->
                val pieces=dialogue.fields.mapNotNull { it.value.segment }.filter { it.mediaId==link.mediaId && it.problemIndex==target.position && it.attribution.isNotBlank() && it.role in setOf(MediaRole.QUESTION,MediaRole.NOTE) }
                if(pieces.isEmpty() && link.role in setOf(MediaRole.WORK,MediaRole.ANNOTATION)) null else link.copy(itemId=target.itemId,
                    role=pieces.map { it.role }.distinct().singleOrNull() ?: MediaRole.UNKNOWN,userRole=false,segments=pieces.map { it.copy(problemIndex=0) })
            }
            next = next.copy(items = next.items.filterNot { it.id == item.id } + item, links = links)
            if (!automatic) {
                val edit = dialogue.edits.singleOrNull { it.change.fieldId == field.id }
                changes += ReviewChange(field.id, field.value, value, "只保存展示的正文及来源")
                changedFields[field.id] = field.copy(value = value, state = ReviewState.CORRECT, applied = ReviewState.CORRECT, locked = true,
                    origin = if (edit?.userProvided == true) ReviewOrigin.USER_PROVIDED else ReviewOrigin.USER_REVIEWED_AI)
            }
        }
        val history = if (changes.isEmpty()) dialogue.applications else dialogue.applications + ReviewApplication(operation, revision = revision, changes = changes,
            decisions = changedFields.mapValues { it.value.applied }, origins = changedFields.mapValues { it.value.origin })
        val updated = dialogue.copy(inputVersion = next.item(original.id).inputVersion, inputDigest = TaskQueue.digest(next, original.id), revision = revision + 1,
            fields = dialogue.fields.map { changedFields[it.id] ?: it }, applications = history, edits = dialogue.edits.filterNot { it.change.fieldId in changedFields },
            targets = dialogue.targets.map { if (it.itemId !in ids) it else it.copy(version = next.item(it.itemId).inputVersion, digest = TaskQueue.digest(next, it.itemId)) })
        next = Dialogues.put(next, updated)
        val result = receipt.copy(revision = receipt.revision + 1, targets = receipt.targets.map { if (it.itemId in ids) it.copy(body = BodyState.SAVED) else it })
        next = settle(Intakes.put(next, result), result)
        next = next.copy(knowledgeProposals = next.knowledgeProposals.map { proposal ->
            if (proposal.taskId != receipt.taskId || proposal.state != ProposalState.PENDING || !KnowledgeChanges.current(s, proposal)) proposal
            else proposal.copy(sources = proposal.sources.map { if (it.itemId == original.id) it.copy(inputVersion = updated.inputVersion, digest = updated.inputDigest) else it })
        })
        return SavedBodies(next, selected.map { it.itemId })
    }

    fun skip(s: Snapshot, receiptId: String, expectedRevision: Long, targetId: String): Snapshot {
        val receipt = s.receipts.single { it.id == receiptId }; val target = receipt.targets.single { it.itemId == targetId }
        if (target.body == BodyState.SKIPPED) return s
        require(target.body == BodyState.PENDING) { "已经保存的题目不能改为跳过" }
        val dialogue = source(s, receipt, expectedRevision)
        val result = receipt.copy(revision = receipt.revision + 1, targets = receipt.targets.map { if (it == target) target.copy(body = BodyState.SKIPPED) else it })
        return settle(Intakes.put(Dialogues.put(s, dialogue.copy(revision = dialogue.revision + 1)), result), result)
    }

    internal fun settle(s: Snapshot, receipt: IntakeReceipt): Snapshot {
        val task = s.tasks.singleOrNull { it.id == receipt.taskId } ?: return s
        val pending = receipt.targets.any { it.body == BodyState.PENDING }
        return TaskQueue.update(s, task.copy(inputVersion = s.item(receipt.sourceId).inputVersion, inputDigest = TaskQueue.digest(s, receipt.sourceId),
            status = if (pending) TaskStatus.NEEDS_CONFIRMATION else TaskStatus.COMPLETED, stage = if (pending) TaskStage.APPLY else TaskStage.DONE, error = "", lease = ""))
    }
}
