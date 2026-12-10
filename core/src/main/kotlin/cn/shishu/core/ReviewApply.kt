package cn.shishu.core

/** Applied once under the repository mutex and Room transaction; no IO/model call inside. */
fun Dialogues.apply(s: Snapshot, id: String, operationId: String, revision: Long, fieldIds: Set<String>): Snapshot {
    val existing = get(s, id)
    existing.applications.find { it.id == operationId }?.let { prior ->
        require(prior.revision == revision && prior.requestedIds == fieldIds) { "这次应用标识已用于其他版本或范围" }; return s
    }
    return applyDecisions(s, checked(s, id), operationId, revision, fieldIds)
}

internal fun Dialogues.applyDecisions(s: Snapshot, d: ReviewDialogue, operationId: String, revision: Long, fieldIds: Set<String>, local: ErrorAttribution? = null): Snapshot {
    require(revision == d.revision && operationId.matches(Regex("[a-f0-9-]{36}"))) { "确认页面已过期，请重新核对范围" }
    require(fieldIds.isNotEmpty() && fieldIds.size <= 100 && fieldIds.all { fid -> d.fields.any { it.id == fid } }) { "请选择1–100项明确应用" }
    require(d.applications.size < 1000) { "此会话应用历史已到上限，请保留历史并重新打开分析" }
    val edits = d.edits.associateBy { it.change.fieldId }
    val changes = mutableListOf<ReviewChange>()
    var fields = d.fields.map { f ->
        if (f.id !in fieldIds) f else {
            require(f.state != ReviewState.PENDING) { "请逐项选择正确、有误或不确定" }
            val edit = edits[f.id]
            val value = if (f.state == ReviewState.CORRECT) edit?.change?.after ?: f.value else f.value
            require(!f.locked || f.value == value && f.state == f.applied) { "已确认事实发生冲突；请明确解锁后重新确认" }
            validateValue(d, f, value)
            changes += ReviewChange(f.id, f.value, value, edit?.change?.reason ?: "用户逐项核对：${f.state}")
            val userProvided = if (f.kind in transcriptKinds) edit?.userProvided == true && value != f.value || f.origin == ReviewOrigin.USER_PROVIDED && edit?.taskId == null
                else edit?.userProvided == true || f.origin == ReviewOrigin.USER_PROVIDED
            f.copy(value = value, applied = f.state, locked = f.state == ReviewState.CORRECT,
                legacyActive = f.legacyActive && f.state == ReviewState.CORRECT,
                evidenceAllowed = f.state == ReviewState.CORRECT && when (f.kind) {
                    ReviewKind.ERROR -> if (local != null) f.evidenceAllowed else s.preferences.memoryEnabled
                    ReviewKind.WORK, ReviewKind.METHOD_ATTEMPT -> f.evidenceAllowed
                    else -> false
                },
                origin = if (userProvided) ReviewOrigin.USER_PROVIDED else ReviewOrigin.USER_REVIEWED_AI)
        }
    }
    val decisions = fields.filter { it.id in fieldIds }
    val application = ReviewApplication(operationId, revision = revision, changes = changes,
        decisions = decisions.associate { it.id to it.applied }, origins = decisions.associate { it.id to it.origin })
    if (local != null) return ErrorFeedback.finishLocal(s, d, decisions.single(), application, local)
    var next = s
    fields.filter { it.id in fieldIds && it.kind == ReviewKind.METHOD_ATTEMPT }.forEach { f ->
        val attempt = next.methodAttempts.first { it.id == f.attemptId }
        require(s.preferences.memoryEnabled && attempt.revision == f.attemptRevision && !attempt.excluded && attempt.id !in next.preferences.suppressedEventIds) { "历史尝试已修订或排除" }
        val cited = f.value.performances.mapNotNull { it.source }
        if (cited.isNotEmpty()) {
            val prior = d.fields.single { it.id == f.id }
            require(prior.evidenceAllowed && AutomaticMethods.visible(next, attempt.itemId).single { it.id == attempt.id }.performances == prior.value.performances) { "观察来源或授权已变化" }
            if (f.applied == ReviewState.CORRECT) {
                val replacements = prior.value.performances.zip(f.value.performances).toMap()
                next = MethodLearning.revise(next, attempt.id, attempt.performances.map { row -> replacements[row]?.copy(confirmed = true) ?: row }, "学生逐项核对同次方法表现")
            } else for (ref in cited) next = AutomaticMethods.reject(next, attempt.id, next.methodAttempts.single { it.id == attempt.id }.revision, ref.methodId)
        } else next = if(f.applied == ReviewState.CORRECT) MethodLearning.revise(next, attempt.id, f.value.performances, "核对对话修订同次方法表现")
            else MethodLearning.revise(next, attempt.id, attempt.performances.map { it.copy(outcome = MethodOutcome.UNASSESSED) }, "核对否定方法证据；原始记录保留")
        val revised = next.methodAttempts.first { it.id == attempt.id }
        fields = fields.map { if(it.id == f.id) it.copy(attemptRevision = revised.revision, value = ReviewValue(performances = revised.performances)) else it }
    }
    if (d.fields.all { it.kind == ReviewKind.METHOD_ATTEMPT }) return put(next, d.copy(fields = fields, revision = d.revision + 1,
        applications = d.applications + application, edits = d.edits.filterNot { it.change.fieldId in fieldIds }, unresolved = d.unresolved - fieldIds,
        contextEpoch = next.preferences.contextEpoch))
    val touchedEvents = mutableSetOf<String>()
    val targetIds = d.targets.map { it.itemId }.toSet()
    fun problem(f: ReviewField) = when(f.kind) {
        ReviewKind.ERROR -> f.value.error?.problemIndex
        ReviewKind.SEGMENT -> f.value.segment?.problemIndex
        else -> f.problem
    }
    val selected = fields.filter { it.id in fieldIds }
    val intake = s.receipts.singleOrNull { it.taskId==d.sourceTaskId && it.sourceId==d.itemId }
    require(intake == null || s.item(d.itemId).currentIntakeId == intake.id) { "旧收录仅供查看，不会覆盖当前资料" }
    val batch = intake?.let { TranscriptBatch.verified(s, it, d) }
    val pendingEdits = d.edits.filterNot { it.change.fieldId in fieldIds }
    val unresolvedFields = d.unresolved.filterNot(fieldIds::contains)
    val bodyTargets = selected.filter { it.kind == ReviewKind.TEXT && it.applied == ReviewState.CORRECT }.map { it.problem }.toSet()
    if(intake!=null) selected.filter { it.applied==ReviewState.CORRECT && it.kind in setOf(ReviewKind.KNOWLEDGE,ReviewKind.METHODS) }.forEach { field ->
        val item=s.items.find { it.id==d.targets[field.problem!!].itemId }
        require(field.value.labels == (if(field.kind==ReviewKind.METHODS) item?.methods else item?.knowledge).orEmpty()) { "关联变更请在目录建议或人工编辑中处理；不会通过正文反馈绕过目录决定" }
    }
    val touchedProblems = (selected.mapNotNull(::problem) + d.fields.filter { it.id in fieldIds }.mapNotNull(::problem)).toSet()
    require(selected.none { it.applied == ReviewState.CORRECT && it.kind in setOf(ReviewKind.ERROR, ReviewKind.SEGMENT) && problem(it) == null }) { "请先明确片段或错因属于第几题；不能把整页错误分配给所有题" }
    val targets = d.targets.map { target ->
        val prior = next.items.find { it.id == target.itemId }
        val intakeTarget = intake?.targets?.single { it.itemId == target.itemId }
        require(intakeTarget?.body != BodyState.SKIPPED || target.problem !in bodyTargets) { "本次已跳过这道题，不能通过反馈另行建题" }
        if (intakeTarget != null && intakeTarget.body != BodyState.SAVED && target.problem !in bodyTargets) {
            val decisions = selected.filter { problem(it) == target.problem }
            require(decisions.all { it.kind == ReviewKind.SEGMENT || it.kind in transcriptKinds && it.applied in transcriptDenials || it.kind == ReviewKind.TEXT && it.applied in transcriptDenials }) {
                "请先保存这道题的正文，再核对其他内容；本次未建题"
            }
            return@map target
        }
        if (prior == null && target.problem !in touchedProblems) return@map target
        require(prior != null || selected.any { it.kind == ReviewKind.TEXT && it.problem == target.problem && it.applied == ReviewState.CORRECT }) { "请先保存这道题的正文，再核对其作答或归属；本次未建题" }
        val original = s.item(d.itemId)
        if(prior!=null && target.problem !in touchedProblems && selected.none { it.kind in setOf(ReviewKind.ERROR,ReviewKind.SEGMENT) }) return@map target
        var item = prior ?: Item(id = target.itemId, collection = original.collection,
            kind = original.kind, source = original.source, reason = original.reason, sourceIds = listOf(original.id),
            sourceProblemIndex = target.problem, needsCheck = true)
        val own = fields.filter { problem(it) == target.problem }
        selected.filter { it.problem == target.problem && it.applied == ReviewState.CORRECT }.forEach { f ->
            item = when(f.kind) {
                ReviewKind.TITLE -> item.copy(title = f.value.text, aiFilledTitle = false)
                ReviewKind.TEXT -> item.copy(text = f.value.text, aiFilledText = false, originalText = item.originalText.ifBlank { item.text })
                ReviewKind.KNOWLEDGE -> item.copy(knowledge = f.value.labels, aiKnowledge = emptyList())
                ReviewKind.METHODS -> item.copy(methods = f.value.labels, aiMethods = emptyList())
                else -> item
            }
        }
        selected.filter { it.problem == target.problem && it.kind in transcriptKinds }.forEach { item = item.reviewedTranscript(it, intake?.id) }
        if (intake != null) item = TranscriptFeedback.retract(item, intake, d, changes, fields)
        if (batch != null && intakeTarget != null && (target.problem in bodyTargets || selected.any { it.kind == ReviewKind.SEGMENT }))
            item = batch.project(item, intakeTarget, fields, pendingEdits, unresolvedFields, fieldIds)
        val oldLinks = next.links.filter { it.itemId == target.itemId }
        val baseLinks = when {
            prior != null -> oldLinks
            intake != null && intakeTarget != null -> IntakeBodies.childImages(s, intake, fields, intakeTarget, item)
            else -> s.links.filter { it.itemId == d.itemId }.map { it.copy(itemId = target.itemId, segments = emptyList()) }
        }
        val segmentChanges = selected.filter { it.kind == ReviewKind.SEGMENT }
        val changedSegmentIds = segmentChanges.mapNotNull { it.value.segment?.id }.toSet()
        val links = baseLinks.map { link ->
            val accepted = segmentChanges.filter { it.applied == ReviewState.CORRECT && problem(it) == target.problem && it.value.segment?.mediaId == link.mediaId }
                .map { requireNotNull(it.value.segment).copy(problemIndex = 0, userEdited = true, confidence = Confidence.CONFIRMED) }
            link.copy(segments = link.segments.filterNot { it.id in changedSegmentIds } + accepted)
        }
        val changedInput = prior != null && (listOf(prior.title, prior.text, prior.work, prior.annotation, prior.knowledge, prior.methods) !=
            listOf(item.title, item.text, item.work, item.annotation, item.knowledge, item.methods) || oldLinks != links ||
            prior.workSource != item.workSource || prior.annotationSource != item.annotationSource)
        if (changedInput) item = item.copy(inputVersion = item.inputVersion + 1)
        val unresolved = own.any { it.applied in setOf(ReviewState.PENDING, ReviewState.UNSURE) }
        item = item.copy(updatedAt = now(), needsCheck = unresolved, uncertainty = if (unresolved) "核对中：仍有未解决分项" else "逐项核对完成；数学结论仍需检验")
        next = next.copy(items = next.items.filterNot { it.id == item.id } + item, links = next.links.filterNot { it.itemId == item.id } + links)
        if (intake==null) next = Knowledge.sync(next, item.id, EvidenceOrigin.USER_CORRECTION)
        val segmentFields = own.filter { it.kind == ReviewKind.SEGMENT }
        val segments = segmentFields.map { f -> requireNotNull(f.value.segment).copy(problemIndex = 0,
            userEdited = f.applied == ReviewState.CORRECT,
            confidence = if (f.applied == ReviewState.CORRECT) Confidence.CONFIRMED else if (f.applied in setOf(ReviewState.REJECTED, ReviewState.UNSURE)) Confidence.PENDING else requireNotNull(f.value.segment).confidence) }
        val errorFields = own.filter { it.kind == ReviewKind.ERROR }
        val analysis = ItemAnalysis(id = target.analysisId, itemId = item.id, inputVersion = item.inputVersion, taskId = d.sourceTaskId,
            knowledgeIds = Knowledge.forItem(next, item.id).map { it.id },
            extractedWork = if (intake != null) item.work.takeIf { item.autoOwns(ReviewKind.WORK) && item.workSource?.receiptId == intake.id }.orEmpty() else
                segments.filter { it.role == MediaRole.WORK && it.author == ImageAuthor.STUDENT && it.confidence != Confidence.PENDING }.joinToString("\n") { it.text }.also { require(it.length <= 60000) { "学生片段合计超过60000字，请拆分资料" } },
            extractedAnnotation = if (intake != null) item.annotation.takeIf { item.autoOwns(ReviewKind.ANNOTATION) && item.annotationSource?.receiptId == intake.id }.orEmpty() else
                segments.filter { it.role == MediaRole.ANNOTATION && it.author == ImageAuthor.TEACHER && it.confidence != Confidence.PENDING && it.attribution.isNotBlank() }.joinToString("\n") { it.text }.also { require(it.length <= 30000) { "批注合计超过30000字，请拆分资料" } },
            errorEventIds = errorFields.filter { it.applied != ReviewState.REJECTED }.map { requireNotNull(it.eventId) },
            errors = errorFields.filter { it.applied != ReviewState.REJECTED }.map { f -> requireNotNull(f.value.error).copy(problemIndex = 0,
                confidence = if (f.applied == ReviewState.CORRECT) Confidence.CONFIRMED else if (f.legacyActive) Confidence.SUPPORTED else Confidence.PENDING) },
            pendingReason = "已应用${own.count { it.applied != ReviewState.PENDING }}项；其余逐项继续核对。用户认可不是独立做对，规则检测不保证数学正确。",
            confidence = Confidence.SUPPORTED, segments = segments, imageSources = d.images, dialogueId = d.id,
            sourceItemId = if (item.id != d.itemId) d.itemId else null,
            sourceVersion = if (item.id != d.itemId) d.inputVersion else null)
        next = next.copy(analyses = next.analyses.filterNot { it.id == analysis.id } + analysis)
        if (changedInput) next = next.copy(events = next.events.map { e ->
            if (e.itemId == item.id && e.origin != EvidenceOrigin.AI_INFERENCE && e.inputVersion == prior?.inputVersion) e.copy(inputVersion = item.inputVersion) else e
        })
        if (intake != null) return@map target.copy(version = item.inputVersion, digest = TaskQueue.digest(next, item.id))
        val supportedErrors = mutableSetOf<String>()
        errorFields.forEach { f ->
            val e = requireNotNull(f.value.error); val eventId = requireNotNull(f.eventId)
            val old = next.events.find { it.id == eventId }
            // Manual event revisions and explicit exclusions are tombstones, never AI writable again.
            if (eventId in next.preferences.suppressedEventIds || old?.excluded == true || old != null && old.origin != EvidenceOrigin.AI_INFERENCE) return@forEach
            val supporting = segmentFields.filter { it.applied !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) }.map { sf ->
                requireNotNull(sf.value.segment).copy(confidence = if (sf.applied == ReviewState.CORRECT) Confidence.CONFIRMED else requireNotNull(sf.value.segment).confidence) }
            val validQuote = when(e.source) {
                QuoteSource.STUDENT_WORK, QuoteSource.STUDENT_REPORT -> item.hasWrittenWork() && e.quote in item.work
                QuoteSource.TEACHER_ANNOTATION -> false
                QuoteSource.EXTRACTED_WORK -> e.segmentIds.isNotEmpty() && e.segmentIds.all { sid -> supporting.any { seg ->
                    seg.id == sid && seg.role == MediaRole.WORK && seg.author == ImageAuthor.STUDENT && seg.attribution.isNotBlank() && seg.confidence != Confidence.PENDING } } &&
                    supporting.any { it.id in e.segmentIds && e.quote in it.text }
            }
            val topic = Knowledge.resolve(next.knowledgePoints, e.knowledge)
            val active = (f.evidenceAllowed || f.legacyActive) && f.applied !in setOf(ReviewState.REJECTED, ReviewState.UNSURE) && validQuote &&
                item.collection == ItemCollection.WRONG && topic?.id in analysis.knowledgeIds
            if (active) supportedErrors += f.id
            if (active && (s.preferences.memoryEnabled || old != null)) {
                val event = LearningEvent(id = eventId, itemId = item.id, kind = EvidenceKind.STUCK,
                    detail = if (old != null && f.id !in fieldIds) old.detail else "AI归因 · 用户逐项认可 · ${e.category}：${e.explanation}\n依据：${e.quote}", time = old?.time ?: d.createdAt,
                    topicIds = listOf(requireNotNull(topic).id), origin = EvidenceOrigin.AI_INFERENCE, analysisId = analysis.id, inputVersion = item.inputVersion)
                if (event != old) touchedEvents += eventId
                next = next.copy(events = next.events.filterNot { it.id == eventId } + event)
            } else if (old != null) { touchedEvents += eventId; next = Learning.excludeEvent(next, eventId) }
        }
        val visibleErrors = errorFields.filter { it.applied != ReviewState.REJECTED }
        next = next.copy(analyses = next.analyses.map { a -> if (a.id == analysis.id) a.copy(
            errors = a.errors.mapIndexed { index, error -> if (visibleErrors[index].id in supportedErrors) error else error.copy(confidence = Confidence.PENDING) },
            pendingReason = a.pendingReason + " 当前${visibleErrors.count { it.id !in supportedErrors }}条错因缺少有效来源或仍待核对，不作新的错误证据。") else a })
        // Attribution moved to another problem or was rejected: withdraw the old target's event as well.
        val stillOwned = fields.filter { it.kind == ReviewKind.ERROR && problem(it) != null }.mapNotNull { it.eventId }.toSet()
        next.events.filter { it.analysisId == analysis.id && it.origin == EvidenceOrigin.AI_INFERENCE && !it.excluded && it.id !in stillOwned }.forEach {
            touchedEvents += it.id; next = Learning.excludeEvent(next, it.id)
        }
        target.copy(version = item.inputVersion, digest = TaskQueue.digest(next, item.id))
    }
    // A rejected unassigned page-wide error cannot leave an older event alive.
    fields.filter { it.id in fieldIds && it.kind == ReviewKind.ERROR && it.applied in setOf(ReviewState.REJECTED, ReviewState.UNSURE) }.forEach { f ->
        f.eventId?.let { eid -> if (next.events.any { it.id == eid && it.origin == EvidenceOrigin.AI_INFERENCE }) { touchedEvents += eid; next = Learning.excludeEvent(next, eid) } }
    }
    next = next.copy(memories = next.memories.filterNot { it.eventIds.any(touchedEvents::contains) }, messages = Learning.invalidateSummaries(next),
        preferences = next.preferences.copy(contextEpoch = maxOf(now(), next.preferences.contextEpoch + 1)))
    if (intake != null) next = TranscriptFeedback.remember(next, intake, changes, fields)
    val source = next.item(d.itemId)
    val applied = d.copy(inputVersion = source.inputVersion, inputDigest = TaskQueue.digest(next, d.itemId), contextEpoch = next.preferences.contextEpoch,
        images = images(next, d.itemId), revision = d.revision + 1, targets = targets, fields = fields,
        edits = pendingEdits, unresolved = unresolvedFields,
        applications = d.applications + application)
    val updated = (batch?.preview(applied) ?: applied).let { preview ->
        if (intake == null) preview else preview.withSavedTranscripts(next, intake.targets.filter { it.body == BodyState.SAVED || it.position in bodyTargets }.map { it.itemId }.toSet())
    }
    val receipt = intake
    next.tasks.firstOrNull { it.id == d.sourceTaskId }?.let { task ->
        val pending = targets.any { target -> fields.none { it.kind == ReviewKind.TEXT && it.problem == target.problem && it.applied == ReviewState.CORRECT } }
        next = TaskQueue.update(next, task.copy(status = if (pending) TaskStatus.NEEDS_CONFIRMATION else TaskStatus.COMPLETED,
            stage = if (pending) TaskStage.APPLY else TaskStage.DONE, lease = "", inputVersion = source.inputVersion,
            inputDigest = updated.inputDigest, contextEpoch = next.preferences.contextEpoch, error = ""))
        if (receipt != null) {
            val result = receipt.copy(revision = receipt.revision + 1, targets = receipt.targets.map {
                if (it.position in bodyTargets) it.copy(body = BodyState.SAVED, transcriptChecked = true) else it
            })
            next = IntakeBodies.settle(Intakes.put(next, result), result)
        }
    }
    next = put(next, updated)
    // Source bindings use the rebased version, so a confirmed correction isn't immediately stale.
    next = next.copy(analyses = next.analyses.map { a -> if (a.dialogueId == d.id && a.sourceItemId == d.itemId) a.copy(sourceVersion = source.inputVersion) else a })
    require(next.items.filter { it.id in targetIds }.all { it.inputVersion >= 1 })
    if (intake != null) {
        val protect = changes.filter { change -> selected.any { it.id == change.fieldId && it.kind == ReviewKind.ERROR &&
            (it.applied in transcriptDenials || change.before != change.after) } }.map { it.fieldId }.toSet()
        if (protect.isNotEmpty()) next = ErrorFeedback.remember(next, d.targets.flatMap { ErrorAttributions.rows(s, it.itemId, committed = true, anchorsOnly = true) }
            .filter { it.fieldId in protect }, operationId)
        return AutomaticMethods.reconcile(ErrorEvidence.afterReview(next, updated, fieldIds, allowNew = true, targetIds = targetIds), intake.id)
    }
    return Knowledge.refreshEvaluated(next)
}
