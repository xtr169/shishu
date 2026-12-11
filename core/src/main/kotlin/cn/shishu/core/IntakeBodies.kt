package cn.shishu.core

data class SavedBodies(val snapshot: Snapshot, val ids: List<String>)

object IntakeBodies {
    fun bind(s: Snapshot, receipt: IntakeReceipt, proposal: AnalysisProposal): Snapshot {
        val task = s.tasks.single { it.id == receipt.taskId }
        val waiting = TaskQueue.update(s, task.copy(status = TaskStatus.NEEDS_CONFIRMATION, stage = TaskStage.APPLY, lease = ""))
        val opened = Dialogues.open(waiting, receipt.sourceId, task.id)
        val original = opened.dialogues.single { it.sourceTaskId == task.id && it.itemId == receipt.sourceId }
        val dialogue = original.copy(fields = original.fields.map { if (it.kind == ReviewKind.WORK) it.copy(evidenceAllowed = MethodObservationInput.allowed(s, task) && task.methodScope.isNotEmpty()) else it })
        val keys = if (receipt.methodSitting == null) emptyList() else AutomaticMethods.questionKeys(s, receipt, proposal.items)
        val bound = receipt.copy(responseDigest = transcriptDigest(task.artifact), targets = dialogue.targets.map { target ->
            val part = proposal.items[target.problem]
            val uncertainty = part.uncertainty.ifBlank { if (receipt.defaultAdoption && part.boundaryClear && (part.bodyConfidence ?: proposal.confidence) == Confidence.PENDING) "AI 转录存疑" else "" }
            IntakeTarget(target.itemId, target.problem, part.printedNumber, uncertainty = uncertainty,
                methodQuestionKey = keys.getOrNull(target.problem), methodBodyKey = if (keys.isEmpty()) "" else AutomaticMethods.bodyKey(part))
        })
        val next = Intakes.put(Dialogues.put(opened, dialogue), bound)
        val preview = TranscriptBatch.verified(next, bound, dialogue)?.preview(dialogue) ?: return next
        return Dialogues.put(next, preview)
    }

    fun text(dialogue: ReviewDialogue, position: Int) = dialogue.fields.single { it.kind == ReviewKind.TEXT && it.problem == position }
    fun shown(dialogue: ReviewDialogue, field: ReviewField) = dialogue.edits.singleOrNull { it.change.fieldId == field.id }?.change?.after ?: field.value
    fun eligible(dialogue: ReviewDialogue, field: ReviewField): Boolean = field.kind == ReviewKind.TEXT && !field.locked &&
        field.state !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) && field.applied !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) &&
        shown(dialogue, field).text.isNotBlank()

    internal fun childImages(snapshot: Snapshot, receipt: IntakeReceipt, fields: List<ReviewField>, target: IntakeTarget, item: Item): List<ItemMedia> {
        val pieces = transcriptKinds.mapNotNull(item::sourceOf).filter { it.receiptId == receipt.id }.flatMap { it.pieces }.associateBy { it.fieldId }
        return snapshot.links.filter { it.itemId == receipt.sourceId }.mapNotNull { link ->
            val body = fields.filter { it.kind == ReviewKind.SEGMENT && it.state !in transcriptDenials && it.applied !in transcriptDenials }
                .filter { field -> field.id in pieces || field.value.segment?.let { it.usableBody(link, target.position, field.applied == ReviewState.CORRECT) && it.text in item.text } == true }
                .mapNotNull { it.value.segment }.filter { it.mediaId == link.mediaId && it.cropVersion == link.cropVersion && it.problemIndex == target.position }
            if (body.isEmpty() && link.role in setOf(MediaRole.WORK, MediaRole.ANNOTATION)) null
            else link.copy(itemId = target.itemId, role = body.map { it.role }.distinct().singleOrNull() ?: MediaRole.UNKNOWN,
                userRole = false, segments = body.map { it.copy(problemIndex = 0) })
        }
    }

    private fun source(s: Snapshot, receipt: IntakeReceipt, revision: Long): ReviewDialogue {
        val item = s.item(receipt.sourceId)
        val dialogue = s.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == item.id }
        require(item.currentIntakeId == receipt.id && !item.archived && !Captures.blocked(s, item.id) &&
            (!receipt.defaultAdoption || receipt.transcriptionAllowed && s.preferences.autoConsent && s.preferences.autoAnalysis) &&
            (receipt.responseDigest.isEmpty() || s.tasks.singleOrNull { it.id == receipt.taskId }?.let { transcriptDigest(it.artifact) } == receipt.responseDigest) &&
            dialogue.invalidReason.isBlank() && dialogue.images == receipt.images && dialogue.images == Dialogues.images(s, item.id) &&
            item.inputVersion == dialogue.inputVersion && TaskQueue.digest(s, item.id) == dialogue.inputDigest) { "原页已编辑、重裁或移除子题；旧候选没有覆盖资料" }
        require(dialogue.revision == revision) { "预览内容已变化，请按当前正文重新选择" }
        return dialogue
    }

    fun saveBodies(s: Snapshot, receiptId: String, expectedRevision: Long, selectedTargetIds: Set<String>, operationId: String): SavedBodies =
        write(s, receiptId, expectedRevision, selectedTargetIds, operationId, automatic = false)

    internal fun adopt(s: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue, proposal: AnalysisProposal): Snapshot {
        val batch = requireNotNull(TranscriptBatch.verified(s, receipt, dialogue, textOnly = true)) { "收录与本次发送的来源不一致" }
        val held = mutableSetOf<String>()
        val ids = receipt.targets.filter { target ->
            val field = text(dialogue, target.position)
            val prior = s.items.find { it.id == target.itemId }
            val originalText = prior != null && !prior.aiFilledText && prior.text.isNotBlank() && field.value.text == prior.text && field.origin == ReviewOrigin.USER_PROVIDED
            val part = proposal.items[target.position]
            if (!originalText && priorDecision(s, receipt, target, part.text)) held += target.itemId
            batch.current(target) && target.itemId !in held && part.boundaryClear && (originalText || eligible(dialogue, field)) &&
                dialogue.edits.none { it.change.fieldId == field.id } && field.id !in dialogue.unresolved &&
                (prior == null || prior.id == receipt.sourceId) && (prior == null || originalText || prior.aiFilledText || prior.text.isBlank())
        }.mapTo(mutableSetOf()) { it.itemId }
        val marked = if (held.isEmpty()) receipt else receipt.copy(targets = receipt.targets.map { if (it.itemId in held) it.copy(uncertainty = "此处已有人工决定，原资料未改动") else it })
        val start = if (held.isEmpty()) s else {
            val heldFields = receipt.targets.filter { it.itemId in held }.map { text(dialogue, it.position).id }.toSet()
            Intakes.put(Dialogues.put(s, dialogue.copy(fields = dialogue.fields.map { if (it.id in heldFields) it.copy(locked = true, origin = ReviewOrigin.EXISTING) else it })), marked)
        }
        val saved = if (ids.isEmpty()) settle(start, marked) else write(start, receipt.id, dialogue.revision, ids, Dialogues.stable("transcription:${receipt.id}"), automatic = true).snapshot
        return localize(saved, receipt.id)
    }

    private fun priorDecision(snapshot: Snapshot, receipt: IntakeReceipt, target: IntakeTarget, candidate: String): Boolean {
        val media = receipt.images.map { it.mediaId }.toSet()
        for (prior in snapshot.receipts) {
            if (prior.id == receipt.id || prior.sourceId != receipt.sourceId || prior.targets.isEmpty() ||
                prior.images.none { it.mediaId in media } && (media.isNotEmpty() || prior.images.isNotEmpty())) continue
            val dialogue = snapshot.dialogues.singleOrNull { it.sourceTaskId == prior.taskId && it.itemId == prior.sourceId } ?: continue
            val undone = prior.revisions.mapNotNull { it.inverseOf }.toSet()
            for (old in prior.targets) {
                val field = text(dialogue, old.position)
                val sameNumber = old.printedNumber != null && old.printedNumber == target.printedNumber && prior.targets.count { it.printedNumber == old.printedNumber } == 1 && receipt.targets.count { it.printedNumber == target.printedNumber } == 1
                if (old.itemId != target.itemId && !sameNumber && field.value.text != candidate && dialogue.applications.none { app -> app.changes.any { it.fieldId == field.id && it.before.text == candidate } }) continue
                if (old.body == BodyState.SKIPPED || field.applied in transcriptDenials || field.state in transcriptDenials || old.mergedInto != null ||
                    prior.revisions.any { row -> row.id !in undone && old.itemId in row.affected && row.kind in setOf(IntakeEditKind.SPLIT, IntakeEditKind.MERGE, IntakeEditKind.NUMBER) } ||
                    field.locked && (field.value.text != candidate || field.origin == ReviewOrigin.USER_PROVIDED) ||
                    snapshot.items.find { it.id == old.itemId }?.let { it.text.isNotBlank() && !it.aiFilledText && it.text != candidate } == true) return true
            }
        }
        return false
    }

    internal fun localize(snapshot: Snapshot, receiptId: String): Snapshot {
        val receipt = snapshot.receipts.single { it.id == receiptId }
        if (!receipt.defaultAdoption) return snapshot
        val dialogue = snapshot.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
        val material = receipt.targets.filter { it.body == BodyState.SAVED && it.mergedInto == null }.mapNotNull { target -> snapshot.items.find { it.id == target.itemId } }
        val saved = material.associateBy { it.id }; val images = snapshot.links.filter { it.itemId == receipt.sourceId }.associateBy { it.mediaId }
        val used = material.flatMap { item -> transcriptKinds.flatMap { item.sourceOf(it)?.pieces.orEmpty() } }.map { it.fieldId }.toSet()
        val local = dialogue.fields.filter { field -> field.value.segment?.let { segment ->
            val target = segment.problemIndex?.let(receipt.targets::getOrNull); val item = saved[target?.itemId]; val link = images[segment.mediaId]
            field.kind == ReviewKind.SEGMENT && field.id !in used && field.applied !in transcriptDenials &&
                !(target != null && item != null && link != null && segment.usableBody(link, target.position, field.applied == ReviewState.CORRECT) && segment.text in item.text)
        } == true }.mapTo(mutableSetOf()) { it.id }
        return if (local == receipt.localSegments) snapshot else Intakes.put(snapshot, receipt.copy(localSegments = local))
    }

    fun reuseSaved(snapshot: Snapshot, itemId: String, expectedReceiptId: String? = null): Snapshot {
        val item = snapshot.items.find { it.id == itemId } ?: return snapshot
        val receiptId = item.currentIntakeId ?: item.sourceIds.singleOrNull()?.let { source -> snapshot.items.find { it.id == source }?.currentIntakeId } ?: return snapshot
        if (expectedReceiptId != null && receiptId != expectedReceiptId) return snapshot
        val receipt = snapshot.receipts.singleOrNull { it.id == receiptId } ?: return snapshot
        val target = receipt.targets.singleOrNull { it.itemId == itemId && it.body == BodyState.SAVED } ?: return snapshot
        if (target.transcriptChecked) return AutomaticMethods.reconcile(snapshot, receipt.id)
        val dialogue = snapshot.dialogues.singleOrNull { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId } ?: return snapshot
        val batch = TranscriptBatch.verified(snapshot, receipt, dialogue) ?: return AutomaticMethods.reconcile(snapshot, receipt.id)
        if (!batch.current(target)) return snapshot
        val body = text(dialogue, target.position)
        if (body.value.text != item.text || body.applied in transcriptDenials || body.state in transcriptDenials ||
            (receipt.targets.size > 1 && dialogue.applications.none { it.decisions[body.id] == ReviewState.CORRECT })) return snapshot
        val projected = batch.project(item, target)
        val preview = batch.preview(dialogue, itemId)
        if (projected == item && preview == dialogue) return AutomaticMethods.reconcile(snapshot, receipt.id)
        val next = if (projected == item) snapshot else snapshot.copy(items = snapshot.items.map { if (it != item) it else projected.copy(inputVersion = item.inputVersion + 1, updatedAt = now()) })
        return finishWrite(snapshot, next, receipt, preview, setOf(itemId))
    }

    internal fun preview(snapshot: Snapshot, dialogue: ReviewDialogue): ReviewDialogue {
        val receipt = snapshot.receipts.singleOrNull { it.taskId == dialogue.sourceTaskId && it.sourceId == dialogue.itemId } ?: return dialogue
        return TranscriptBatch.verified(snapshot, receipt, dialogue)?.preview(dialogue) ?: dialogue
    }

    fun refreshPreview(snapshot: Snapshot, dialogueId: String): Snapshot {
        val dialogue = Dialogues.get(snapshot, dialogueId)
        val refreshed = preview(snapshot, dialogue)
        return if (refreshed == dialogue) snapshot else Dialogues.put(snapshot, refreshed.copy(revision = dialogue.revision + 1))
    }

    private fun write(s: Snapshot, receiptId: String, revision: Long, ids: Set<String>, operation: String, automatic: Boolean): SavedBodies {
        val receipt = s.receipts.single { it.id == receiptId }; val selected = receipt.targets.filter { it.itemId in ids }
        require(ids.isNotEmpty() && selected.size == ids.size && operation.matches(Regex("[a-f0-9-]{36}"))) { "请选择这次收录中的题" }
        val existing = s.dialogues.single { it.itemId == receipt.sourceId && it.sourceTaskId == receipt.taskId }
        require(s.receipts.none { it.revisions.any { row -> row.id == operation } } && s.dialogues.none { it.id != existing.id && it.applications.any { row -> row.id == operation } }) { "保存标识已用于其他修订或会话" }
        existing.applications.find { it.id == operation }?.let { prior ->
            require(prior.intent.isEmpty() && prior.revision == revision && prior.requestedIds == selected.map { text(existing,it.position).id }.toSet()) { "这次保存标识已用于其他确认、版本或范围" }
        }
        if (selected.all { it.body == BodyState.SAVED }) return SavedBodies(s, selected.map { s.item(it.itemId).id })
        require(selected.none { it.body == BodyState.SAVED }) { "请选择尚未保存的正文；已存题不必重复加入" }
        val dialogue = source(s, receipt, revision); val original = s.item(receipt.sourceId)
        require(!automatic || receipt.defaultAdoption && receipt.transcriptionAllowed && s.preferences.autoAnalysis && s.preferences.autoConsent)
        val batch = TranscriptBatch.verified(s, receipt, dialogue)
        val changes = mutableListOf<ReviewChange>(); val changedFields = mutableMapOf<String, ReviewField>()
        var next = s
        for (target in selected.filterNot { it.body == BodyState.SAVED }) {
            val field = text(dialogue, target.position); val value = shown(dialogue, field); val binding = dialogue.targets[target.position]
            val prior = s.items.find { it.id == target.itemId }; val userText = prior != null && !prior.aiFilledText && prior.text.isNotBlank()
            require(target.body == BodyState.PENDING && (eligible(dialogue, field) || automatic && userText && field.locked && value.text == prior?.text) &&
                (!userText || prior?.text == value.text) && binding.itemId == target.itemId && binding.version == prior?.inputVersion &&
                (prior == null || !prior.archived && !Captures.blocked(s, prior.id) && binding.digest == TaskQueue.digest(s, prior.id))) { "${target.label}的正文已锁定、被否定或已有修改；本批未保存，可只选其他题" }
            Dialogues.validateValue(dialogue, field, value)
            val base = prior ?: Item(id = target.itemId, sourceIds = listOf(original.id), sourceProblemIndex = target.position, collection = original.collection,
                kind = original.kind, source = original.source, reason = original.reason)
            val title = if (automatic && (base.title.isBlank() || base.aiFilledTitle || base.title == "待整理资料")) dialogue.fields.single { it.kind == ReviewKind.TITLE && it.problem == target.position }.value.text else base.title
            val projected = batch?.project(base, target) ?: base
            val item = projected.copy(text = value.text, title = title, aiFilledTitle = title != base.title || base.aiFilledTitle, aiFilledText = automatic && !userText,
                inputVersion = base.inputVersion + if (prior != null && (value.text != prior.text || title != prior.title || projected != base)) 1 else 0,
                updatedAt = now(), needsCheck = false, uncertainty = if (automatic) target.uncertainty else "")
            val links = if (prior != null) next.links else next.links + childImages(s, receipt, dialogue.fields, target, item)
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
        val preview = batch?.preview(dialogue) ?: dialogue
        val updated = preview.copy(fields = preview.fields.map { changedFields[it.id] ?: it }, applications = history, edits = dialogue.edits.filterNot { it.change.fieldId in changedFields })
        return SavedBodies(finishWrite(s, next, receipt, updated, ids), selected.map { it.itemId })
    }

    private fun finishWrite(snapshot: Snapshot, saved: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue, ids: Set<String>): Snapshot {
        val updated = dialogue.withSavedTranscripts(saved, ids).copy(inputVersion = saved.item(receipt.sourceId).inputVersion, inputDigest = TaskQueue.digest(saved, receipt.sourceId), revision = dialogue.revision + 1,
            targets = dialogue.targets.map { if (it.itemId !in ids) it else it.copy(version = saved.item(it.itemId).inputVersion, digest = TaskQueue.digest(saved, it.itemId)) })
        var next = Dialogues.put(saved, updated)
        val result = receipt.copy(revision = receipt.revision + 1, targets = receipt.targets.map { if (it.itemId in ids) it.copy(body = BodyState.SAVED, transcriptChecked = true) else it })
        next = settle(Intakes.put(next, result), result)
        next = next.copy(knowledgeProposals = next.knowledgeProposals.map { proposal ->
            if (proposal.taskId != receipt.taskId || proposal.state != ProposalState.PENDING || !KnowledgeChanges.current(snapshot, proposal)) proposal
            else proposal.copy(sources = proposal.sources.map { if (it.itemId == receipt.sourceId) it.copy(inputVersion = updated.inputVersion, digest = updated.inputDigest) else it })
        })
        return AutomaticMethods.reconcile(next, receipt.id)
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
        val pending = !receipt.defaultAdoption && receipt.targets.any { it.body == BodyState.PENDING }
        return TaskQueue.update(s, task.copy(inputVersion = s.item(receipt.sourceId).inputVersion, inputDigest = TaskQueue.digest(s, receipt.sourceId),
            status = if (pending) TaskStatus.NEEDS_CONFIRMATION else TaskStatus.COMPLETED, stage = if (pending) TaskStage.APPLY else TaskStage.DONE, error = "", lease = ""))
    }
}
