package cn.shishu.core

/** Applied once under the repository mutex and Room transaction; no IO/model call inside. */
fun Dialogues.apply(s: Snapshot, id: String, operationId: String, revision: Long, fieldIds: Set<String>): Snapshot {
    val existing = get(s, id)
    require(s.receipts.none { it.revisions.any { row -> row.id == operationId } }) { "此标识已用于收录修订" }
    require(s.dialogues.none { other -> other.id != id && other.applications.any { it.id == operationId } }) { "这次应用标识已用于其他会话" }
    existing.applications.find { it.id == operationId }?.let { prior ->
        require(prior.revision == revision && prior.requestedIds == fieldIds) { "这次应用标识已用于其他版本或范围" }; return s
    }
    return applyDecisions(s, checked(s, id), operationId, revision, fieldIds)
}

internal fun Dialogues.applyDecisions(s: Snapshot, d: ReviewDialogue, operationId: String, revision: Long, requested: Set<String>, local: ErrorAttribution? = null,
    restoring: Map<String, IntakeFieldDecision> = emptyMap()): Snapshot {
    require(revision == d.revision && operationId.matches(reviewOperationId)) { "确认页面或操作标识无效，请重新核对范围" }
    require(requested.isNotEmpty() && requested.size <= 100 && requested.all { fid -> d.fields.any { it.id == fid } }) { "请选择1–100项明确应用" }
    require(d.applications.size < 1000) { "此会话应用历史已到上限，请保留历史并重新打开分析" }
    val edits = d.edits.associateBy { it.change.fieldId }
    val changes = mutableListOf<ReviewChange>()
    var fields = d.fields.map { f ->
        if (f.id !in requested) f else {
            require(f.state != ReviewState.PENDING) { "请逐项选择正确、有误或不确定" }
            val edit = edits[f.id]
            if (edit != null) {
                require(edit.change.before == f.value) { "修订依据的旧值已变化；本次未提交" }
                validateValue(d, f, edit.change.after)
            }
            val value = if (f.state == ReviewState.CORRECT) edit?.change?.after ?: f.value else f.value
            require(!f.locked || f.value == value && f.state == f.applied) { "已确认事实发生冲突；请明确解锁后重新确认" }
            validateValue(d, f, value)
            require(f.kind != ReviewKind.TEXT || f.state != ReviewState.CORRECT || value.text.isNotBlank()) { "认可的正文不能为空；本次未提交" }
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
    val intended = fields.filter { it.id in requested }
    val results = mutableMapOf<String, ReviewResult>()
    fun application(): ReviewApplication {
        val done = intended.filter { results.getValue(it.id).disposition != ReviewDisposition.BLOCKED }
        return ReviewApplication(operationId, revision = revision, changes = changes.filter { change -> done.any { it.id == change.fieldId } },
            decisions = done.associate { it.id to it.state }, origins = done.associate { it.id to it.origin },
            intent = intended.associate { it.id to it.state }, results = results.toMap())
    }
    if (local != null) {
        val field = intended.single()
        val persisted = s.analyses.any { it.itemId == local.itemId && local.eventId in it.errorEventIds }
        results[field.id] = if (persisted) ReviewResult(ReviewDisposition.WRITTEN, if (field.state == ReviewState.CORRECT) "已修订这条错因" else "已撤回这条错因")
            else ReviewResult(ReviewDisposition.RECORDED, "已记录这条错因的人工判断")
        return ErrorFeedback.finishLocal(s, d, field, application(), local)
    }
    val intake = s.receipts.singleOrNull { it.taskId == d.sourceTaskId && it.sourceId == d.itemId }
    val sourceTask = s.tasks.singleOrNull { it.id == d.sourceTaskId }
    if (intended.any { it.state == ReviewState.CORRECT } && sourceTask != null) require(sourceTask.status !in setOf(TaskStatus.CANCELLED, TaskStatus.PAUSED) &&
        (!sourceTask.automatic || s.preferences.autoAnalysis && s.preferences.autoConsent)) { "原任务或授权已停止；本次未提交" }
    val batch = intake?.let { receipt ->
        val task = s.tasks.single { it.id == receipt.taskId }
        require(s.item(d.itemId).currentIntakeId == receipt.id && receipt.images == d.images &&
            (receipt.responseDigest.isEmpty() || receipt.responseDigest == transcriptDigest(task.artifact))) { "收录、图片或响应来源已变，本次未提交" }
        val verified = TranscriptBatch.verified(s, receipt, d, textOnly = true)
        if (intended.any { it.state == ReviewState.CORRECT }) {
            require(task.possiblySent && verified != null) { "当次收录授权或已发送的输入已失效，本次未提交" }
            require(receipt.directoryAllowed || intended.none { it.kind.isLink && it.state == ReviewState.CORRECT }) { "本次目录权限已撤回，不能确认含关联的范围；未提交任何项目" }
            intended.filter { it.state == ReviewState.CORRECT }.forEach { field ->
                if (field.kind == ReviewKind.SEGMENT && restoring[field.id]?.applied == ReviewState.PENDING && field.problemIndex() == null) return@forEach
                val position = requireNotNull(field.problemIndex()) { "请先明确片段或错因属于第几题" }
                require(verified.current(receipt.targets[position])) { "目标题已跳过或来源已改变，本次未提交" }
                field.value.segment?.let { segment -> require(d.images.any { it.mediaId == segment.mediaId && it.cropVersion == segment.cropVersion } &&
                    (verified.originalSegmentId(field) != null || s.links.any { link -> link.itemId == d.itemId && link.segments.any { it.id == segment.id && it.userEdited && it.cropVersion == segment.cropVersion } })) { "片段与当次图片来源不符，本次未提交" } }
            }
        }
        verified
    }
    val originals = d.fields.associateBy { it.id }
    val fieldIds = intended.filterNot { it.kind.isLink }.filter { field ->
        val old = originals.getValue(field.id)
        val item = field.problem?.let { position -> s.items.find { it.id == d.targets[position].itemId } }
        val protectedValue = old.locked && when (field.kind) {
            ReviewKind.TITLE -> item?.title == field.value.text
            ReviewKind.TEXT -> item?.text == field.value.text
            ReviewKind.WORK, ReviewKind.ANNOTATION -> item != null && item.transcript(field.kind) == field.value.text && item.sourceOf(field.kind)?.origin in setOf(TranscriptOrigin.MANUAL, TranscriptOrigin.REVIEWED)
            ReviewKind.METHOD_ATTEMPT -> s.preferences.memoryEnabled && s.methodAttempts.any { it.id == field.attemptId && it.revision == field.attemptRevision && it.performances == field.value.performances && !it.excluded && it.id !in s.preferences.suppressedEventIds }
            else -> false
        }
        val settled = old.applied == field.state && old.value == field.value && old.origin == field.origin &&
            (d.applications.any { it.decisions[field.id] == field.state } || protectedValue) &&
            (field.kind != ReviewKind.TEXT || intake == null || intake.targets[field.problem!!].body == BodyState.SAVED)
        if (settled) results[field.id] = ReviewResult(ReviewDisposition.UNCHANGED, "与已核对的记录一致，未再次改写")
        !settled
    }.mapTo(mutableSetOf()) { it.id }
    fields = fields.map { field -> if (field.kind.isLink) originals.getValue(field.id) else restoring[field.id]?.let { prior ->
        field.copy(applied = prior.applied, state = prior.applied, origin = prior.origin, locked = prior.locked) } ?: field }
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
    intended.filter { it.kind == ReviewKind.METHOD_ATTEMPT && it.id in fieldIds }.forEach { field ->
        val changed = s.methodAttempts.single { it.id == field.attemptId } != next.methodAttempts.single { it.id == field.attemptId }
        results[field.id] = ReviewResult(if (changed) ReviewDisposition.WRITTEN else ReviewDisposition.UNCHANGED, "已核对同次尝试的记录") }
    if (d.fields.all { it.kind == ReviewKind.METHOD_ATTEMPT }) return put(next, d.copy(fields = fields, revision = d.revision + 1,
        applications = d.applications + application(), edits = d.edits.filterNot { it.change.fieldId in requested }, unresolved = d.unresolved - requested,
        contextEpoch = next.preferences.contextEpoch))
    val touchedEvents = mutableSetOf<String>()
    fun problem(f: ReviewField) = when(f.kind) {
        ReviewKind.ERROR -> f.value.error?.problemIndex
        ReviewKind.SEGMENT -> f.value.segment?.problemIndex
        else -> f.problem
    }
    val selected = fields.filter { it.id in fieldIds }
    val ordinaryIds = intended.filterNot { it.kind.isLink }.map { it.id }.toSet()
    val pendingEdits = d.edits.filterNot { it.change.fieldId in ordinaryIds }
    val unresolvedFields = d.unresolved - ordinaryIds
    val bodyTargets = selected.filter { it.kind == ReviewKind.TEXT && it.applied == ReviewState.CORRECT }.map { it.problem }.toSet()
    val segmentTargets = selected.filter { it.kind == ReviewKind.SEGMENT }.flatMap { listOfNotNull(problem(it), problem(originals.getValue(it.id))) }.toSet()
    val touchedProblems = (selected.mapNotNull(::problem) + d.fields.filter { it.id in fieldIds }.mapNotNull(::problem)).toSet()
    require(selected.none { it.applied == ReviewState.CORRECT && it.kind in setOf(ReviewKind.ERROR, ReviewKind.SEGMENT) && problem(it) == null }) { "请先明确片段或错因属于第几题；不能把整页错误分配给所有题" }
    val targetIds = d.targets.filter { it.problem in touchedProblems }.mapTo(mutableSetOf()) { it.itemId }
    var targets = d.targets.map { target ->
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
        if (target.problem !in touchedProblems) return@map target
        var item = prior ?: Item(id = target.itemId, collection = original.collection,
            kind = original.kind, source = original.source, reason = original.reason, sourceIds = listOf(original.id),
            sourceProblemIndex = target.problem, needsCheck = true)
        val own = fields.filter { problem(it) == target.problem }
        selected.filter { it.problem == target.problem && (it.applied == ReviewState.CORRECT || it.id in restoring) }.forEach { f ->
            item = when(f.kind) {
                ReviewKind.TITLE -> item.copy(title = f.value.text, aiFilledTitle = restoring[f.id]?.aiFilled == true)
                ReviewKind.TEXT -> item.copy(text = f.value.text, aiFilledText = restoring[f.id]?.aiFilled == true, originalText = item.originalText.ifBlank { item.text })
                else -> item
            }
        }
        selected.filter { it.problem == target.problem && it.kind in transcriptKinds }.forEach { field ->
            item = if (field.id in restoring) item.withTranscript(field.kind, field.value.text, restoring.getValue(field.id).transcript) else item.reviewedTranscript(field, intake?.id)
        }
        if (intake != null) item = TranscriptFeedback.retract(item, intake, d, changes, fields)
        if (batch != null && intakeTarget != null && (target.problem in bodyTargets || target.problem in segmentTargets))
            item = batch.project(item, intakeTarget, fields, pendingEdits, unresolvedFields, fieldIds)
        val oldLinks = next.links.filter { it.itemId == target.itemId }
        val incoming = selected.filter { it.kind == ReviewKind.SEGMENT && it.applied == ReviewState.CORRECT && problem(it) == target.problem }.mapNotNull { it.value.segment?.mediaId }.toSet()
        val baseLinks = when {
            intake?.defaultAdoption == true && intakeTarget != null && target.itemId != intake.sourceId &&
                (target.problem in segmentTargets || selected.any { it.kind == ReviewKind.TEXT && it.problem == target.problem }) -> IntakeBodies.childImages(s, intake, fields, intakeTarget, item)
            prior != null && intake != null && intakeTarget != null && target.itemId != intake.sourceId && incoming.isNotEmpty() ->
                oldLinks + IntakeBodies.childImages(s, intake, fields, intakeTarget, item).filter { link -> link.mediaId in incoming && oldLinks.none { it.mediaId == link.mediaId } }
            prior != null -> oldLinks
            intake != null && intakeTarget != null -> IntakeBodies.childImages(s, intake, fields, intakeTarget, item)
            else -> s.links.filter { it.itemId == d.itemId }.map { it.copy(itemId = target.itemId, segments = emptyList()) }
        }
        val segmentChanges = selected.filter { it.kind == ReviewKind.SEGMENT }
        val changedSegmentIds = segmentChanges.mapNotNull { it.value.segment?.id }.toSet()
        val links = baseLinks.map { link ->
            val accepted = segmentChanges.filter { it.applied == ReviewState.CORRECT && problem(it) == target.problem && it.value.segment?.mediaId == link.mediaId }
                .map { requireNotNull(it.value.segment).copy(problemIndex = 0, userEdited = true, confidence = Confidence.CONFIRMED) }
            val restored = segmentChanges.filter { it.id in restoring && it.applied == ReviewState.PENDING && problem(it) == target.problem && it.value.segment?.mediaId == link.mediaId &&
                (transcriptKinds.any { kind -> item.sourceOf(kind)?.pieces?.any { piece -> piece.fieldId == it.id } == true } || it.value.segment?.role in setOf(MediaRole.QUESTION, MediaRole.NOTE)) }.map { it.value.segment!!.copy(problemIndex = 0) }
            link.copy(segments = link.segments.filterNot { it.id in changedSegmentIds } + accepted + restored)
        }
        val changedInput = prior != null && (listOf(prior.title, prior.text, prior.work, prior.annotation, prior.knowledge, prior.methods) !=
            listOf(item.title, item.text, item.work, item.annotation, item.knowledge, item.methods) || oldLinks != links ||
            prior.workSource != item.workSource || prior.annotationSource != item.annotationSource)
        if (changedInput) item = item.copy(inputVersion = item.inputVersion + 1)
        val unresolved = own.any { !it.kind.isLink && it.applied in setOf(ReviewState.PENDING, ReviewState.UNSURE) }
        item = if (intake?.defaultAdoption == true) item.copy(updatedAt = now(), needsCheck = false,
            uncertainty = own.firstOrNull { it.kind == ReviewKind.TEXT }?.let { restoring[it.id]?.uncertainty } ?: if (target.problem in bodyTargets) "" else item.uncertainty) else item.copy(updatedAt = now(), needsCheck = unresolved,
            uncertainty = if (unresolved) "核对中：仍有未解决分项" else "逐项核对完成；数学结论仍需检验")
        next = next.copy(items = next.items.filterNot { it.id == item.id } + item, links = next.links.filterNot { it.itemId == item.id } + links)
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
            pendingReason = "实际写入与未执行原因见逐项核对回执。用户认可不是独立做对，规则检测不保证数学正确。",
            confidence = Confidence.SUPPORTED, segments = segments, imageSources = d.images, dialogueId = d.id,
            sourceItemId = if (item.id != d.itemId) d.itemId else null,
            sourceVersion = if (item.id != d.itemId) d.inputVersion else null)
        next = next.copy(analyses = next.analyses.filterNot { it.id == analysis.id } + analysis)
        if (changedInput) next = next.copy(events = next.events.map { e ->
            if (e.itemId == item.id && e.origin != EvidenceOrigin.AI_INFERENCE && e.inputVersion == prior?.inputVersion) e.copy(inputVersion = item.inputVersion) else e
        })
        target.copy(version = item.inputVersion, digest = TaskQueue.digest(next, item.id))
    }
    if (intake != null && bodyTargets.isNotEmpty()) {
        val saved = intake.copy(revision = intake.revision + 1, targets = intake.targets.map { if (it.position in bodyTargets) it.copy(body = BodyState.SAVED, transcriptChecked = true) else it })
        next = IntakeBodies.settle(Intakes.put(next, saved), saved)
    }
    val staged = d.copy(targets = targets, fields = fields, edits = pendingEdits, unresolved = unresolvedFields)
    next = ReviewLinks.rebase(s, put(next, staged), d)
    val links = intended.filter { it.kind.isLink }
    next = ReviewLinks.settle(s, next, d, intake?.let { receipt -> next.receipts.single { it.id == receipt.id } }, links, operationId, results)
    if (results.keys == requested && results.values.all { it.disposition == ReviewDisposition.BLOCKED })
        return put(s, d.copy(revision = d.revision + 1, applications = d.applications + application()))
    val linked = links.filter { results.getValue(it.id).disposition == ReviewDisposition.WRITTEN }.map { d.targets[it.problem!!].itemId }.toSet()
    val finishedLinks = links.filter { results.getValue(it.id).disposition != ReviewDisposition.BLOCKED }.associateBy { it.id }
    fields = fields.map { finishedLinks[it.id] ?: it }
    targets = targets.map { if (it.itemId in linked) it.copy(digest = TaskQueue.digest(next, it.itemId)) else it }
    next = next.copy(analyses = next.analyses.map { if (it.itemId in linked && targets.any { target -> target.analysisId == it.id })
        it.copy(knowledgeIds = Knowledge.forItem(next, it.itemId).map { node -> node.id }) else it })
    if (intake == null) for (target in targets.filter { it.itemId in targetIds }) {
        val item = next.items.find { it.id == target.itemId } ?: continue
        val analysis = next.analyses.find { it.id == target.analysisId } ?: continue
        val own = fields.filter { problem(it) == target.problem }
        val errorFields = own.filter { it.kind == ReviewKind.ERROR }
        val segmentFields = own.filter { it.kind == ReviewKind.SEGMENT }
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
            if (active && (old != null || s.preferences.memoryEnabled && f.id in fieldIds)) {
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
    }
    // A rejected unassigned page-wide error cannot leave an older event alive.
    fields.filter { it.id in fieldIds && it.kind == ReviewKind.ERROR && it.applied in setOf(ReviewState.REJECTED, ReviewState.UNSURE) }.forEach { f ->
        f.eventId?.let { eid -> if (next.events.any { it.id == eid && it.origin == EvidenceOrigin.AI_INFERENCE }) { touchedEvents += eid; next = Learning.excludeEvent(next, eid) } }
    }
    if (fieldIds.isNotEmpty()) next = next.copy(memories = next.memories.filterNot { it.eventIds.any(touchedEvents::contains) }, messages = Learning.invalidateSummaries(next),
        preferences = next.preferences.copy(contextEpoch = maxOf(now(), next.preferences.contextEpoch + 1)))
    if (intake != null && fieldIds.isNotEmpty()) next = TranscriptFeedback.remember(next, intake, changes.filter { it.fieldId in fieldIds }, fields)
    for (field in selected.filter { it.id !in results }) results[field.id] = ordinaryResult(s, next, d, field)
    val completed = ordinaryIds + finishedLinks.keys
    val source = next.item(d.itemId)
    val applied = d.copy(inputVersion = source.inputVersion, inputDigest = TaskQueue.digest(next, d.itemId), contextEpoch = next.preferences.contextEpoch,
        images = images(next, d.itemId), revision = d.revision + 1, targets = targets, fields = fields,
        edits = d.edits.filterNot { it.change.fieldId in completed }, unresolved = d.unresolved - completed,
        applications = d.applications + application())
    val updated = (batch?.takeIf { fieldIds.isNotEmpty() }?.preview(applied, affected = targetIds) ?: applied).let { preview ->
        if (intake == null || fieldIds.isEmpty()) preview else preview.withSavedTranscripts(next, intake.targets.filter { it.itemId in targetIds && (it.body == BodyState.SAVED || it.position in bodyTargets) }.map { it.itemId }.toSet())
    }
    if (fieldIds.isNotEmpty() || linked.isNotEmpty()) next.tasks.firstOrNull { it.id == d.sourceTaskId }?.let { task ->
        val catalog = if (intake == null && task.catalogRevision == s.catalogRevision && linked.isNotEmpty()) next.catalogRevision else task.catalogRevision
        if (intake != null || bodyTargets.isEmpty() || task.status == TaskStatus.COMPLETED) {
            next = TaskQueue.update(next, task.copy(inputVersion = source.inputVersion, inputDigest = updated.inputDigest, contextEpoch = next.preferences.contextEpoch, catalogRevision = catalog))
            return@let
        }
        val pending = targets.any { target -> fields.none { it.kind == ReviewKind.TEXT && it.problem == target.problem && it.applied == ReviewState.CORRECT } }
        next = TaskQueue.update(next, task.copy(status = if (pending) TaskStatus.NEEDS_CONFIRMATION else TaskStatus.COMPLETED,
            stage = if (pending) TaskStage.APPLY else TaskStage.DONE, lease = "", inputVersion = source.inputVersion,
            inputDigest = updated.inputDigest, contextEpoch = next.preferences.contextEpoch, catalogRevision = catalog, error = ""))
    }
    next = put(next, updated)
    // Source bindings use the rebased version, so a confirmed correction isn't immediately stale.
    next = next.copy(analyses = next.analyses.map { a -> if (a.itemId in targetIds && a.dialogueId == d.id && a.sourceItemId == d.itemId) a.copy(sourceVersion = source.inputVersion) else a })
    require(next.items.filter { it.id in targetIds }.all { it.inputVersion >= 1 })
    if (intake != null && fieldIds.isNotEmpty()) {
        val protect = changes.filter { change -> selected.any { it.id == change.fieldId && it.kind == ReviewKind.ERROR &&
            (it.applied in transcriptDenials || change.before != change.after) } }.map { it.fieldId }.toSet()
        if (protect.isNotEmpty()) next = ErrorFeedback.remember(next, d.targets.flatMap { ErrorAttributions.rows(s, it.itemId, committed = true, anchorsOnly = true) }
            .filter { it.fieldId in protect }, operationId)
        next = AutomaticMethods.reconcile(ErrorEvidence.afterReview(next, updated, fieldIds, allowNew = true, targetIds = targetIds), intake.id, onlyExistingFor = targetIds)
    }
    next = ReviewLinks.rebase(s, if (fieldIds.isEmpty()) next else Knowledge.refreshEvaluated(next), d)
    if (intake != null && fieldIds.isNotEmpty()) next = IntakeBodies.localize(next, intake.id)
    return if (intake == null || bodyTargets.isEmpty() && links.isEmpty()) next else ReviewLinks.requireDirectoryDecision(next, intake, updated)
}

private fun ordinaryResult(before: Snapshot, after: Snapshot, dialogue: ReviewDialogue, field: ReviewField): ReviewResult {
    val target = field.problemIndex()?.let { dialogue.targets[it] }
    fun material(snapshot: Snapshot): Any? {
        if (field.kind == ReviewKind.SEGMENT) return snapshot.links.filter { link -> dialogue.targets.any { it.itemId == link.itemId } }
            .flatMap { link -> link.segments.filter { it.id == field.value.segment?.id }.map { link.itemId to it } }.toMap().ifEmpty { null }
        if (target == null) return null
        val item = snapshot.items.find { it.id == target.itemId } ?: return null
        return when (field.kind) {
            ReviewKind.TITLE -> item.title to item.aiFilledTitle
            ReviewKind.TEXT -> Triple(item.text, item.aiFilledText, snapshot.receipts.find { it.taskId == dialogue.sourceTaskId }?.targets?.get(target.problem)?.body)
            ReviewKind.WORK, ReviewKind.ANNOTATION -> item.transcript(field.kind) to item.sourceOf(field.kind)
            ReviewKind.ERROR -> snapshot.analyses.find { it.id == target.analysisId }?.let { it.errors.getOrNull(it.errorEventIds.indexOf(field.eventId)) }
            else -> null
        }
    }
    val prior = material(before)
    val saved = material(after)
    return when {
        field.state in transcriptDenials && prior != saved -> ReviewResult(ReviewDisposition.WRITTEN, "已更新本题的不成立或存疑记录，未认可候选值")
        field.state in transcriptDenials -> ReviewResult(ReviewDisposition.RECORDED, "已记录有误或存疑，未认可候选值")
        prior != null && saved == null -> ReviewResult(ReviewDisposition.WRITTEN, "已撤回原归属，未另建题目")
        saved == null -> ReviewResult(ReviewDisposition.RECORDED, "已记录本项核对，未写入题目内容")
        prior == saved -> ReviewResult(ReviewDisposition.UNCHANGED, "已有内容一致，仅保留核对记录")
        else -> ReviewResult(ReviewDisposition.WRITTEN, "已写入本题及其核对来源")
    }
}
