package cn.shishu.core

object ErrorEvidence {
    internal fun afterReview(snapshot: Snapshot, dialogue: ReviewDialogue, selected: Set<String>, allowNew: Boolean, targetIds: Set<String>): Snapshot {
        var next = snapshot
        val fields = dialogue.fields.associateBy { it.id }
        val touched = mutableSetOf<String>(); val invalid = mutableSetOf<String>()
        for (target in dialogue.targets.filter { it.itemId in targetIds }) {
            val analysis = next.analyses.singleOrNull { it.id == target.analysisId } ?: continue
            val item = next.item(target.itemId)
            val valid = mutableSetOf<String>()
            for (row in ErrorAttributions.rows(next, item.id, committed = true)) {
                val field = fields.getValue(row.fieldId)
                if (!field.evidenceAllowed && !field.legacyActive) continue
                val topic = Knowledge.resolve(next.knowledgePoints, row.knowledge)?.takeIf { it.active && it.id in analysis.knowledgeIds } ?: continue
                valid += row.eventId
                val old = next.events.singleOrNull { it.id == row.eventId }
                if (old == null && (!allowNew || !next.preferences.memoryEnabled || field.id !in selected) ||
                    old != null && (old.excluded || old.origin != EvidenceOrigin.AI_INFERENCE || old.analysisId != analysis.id)) continue
                val provenance = when {
                    row.origin == ReviewOrigin.USER_PROVIDED -> "用户修订"
                    field.applied == ReviewState.CORRECT && dialogue.applications.any { it.decisions[field.id] == ReviewState.CORRECT } -> "逐项认可"
                    else -> "既有来源，未逐项核验"
                }
                val detail = if (!allowNew && old != null && field.id !in selected) old.detail else
                    "AI 归因 · $provenance：${row.explanation}\n依据：第 ${row.lineNumber} 行「${row.quote}」"
                val event = LearningEvent(id = row.eventId, itemId = item.id, kind = EvidenceKind.STUCK, detail = detail, time = old?.time ?: dialogue.createdAt,
                    topicIds = listOf(topic.id), origin = EvidenceOrigin.AI_INFERENCE, analysisId = analysis.id, inputVersion = item.inputVersion)
                if (event != old) {
                    touched += event.id
                    next = next.copy(events = if (old == null) next.events + event else next.events.map { if (it.id == event.id) event else it })
                }
            }
            next.events.filterToIds(invalid) { it.analysisId == analysis.id && it.id !in valid && !it.excluded && it.origin == EvidenceOrigin.AI_INFERENCE }
            next = next.copy(analyses = next.analyses.map { if (it != analysis) it else analysis.copy(errors = analysis.errors.mapIndexed { index, error ->
                if (analysis.errorEventIds.getOrNull(index) in valid) error else error.copy(confidence = Confidence.PENDING)
            }) })
        }
        next = Learning.excludeEvents(next, invalid)
        if (touched.isNotEmpty()) next = next.copy(memories = next.memories.filterNot { it.eventIds.any(touched::contains) }, messages = Learning.invalidateSummaries(next),
            preferences = next.preferences.copy(contextEpoch = maxOf(now(), next.preferences.contextEpoch + 1)))
        if (snapshot.preferences.contextEpoch == dialogue.contextEpoch && next.preferences.contextEpoch != dialogue.contextEpoch)
            next = Dialogues.put(next, dialogue.copy(contextEpoch = next.preferences.contextEpoch))
        return Knowledge.refreshEvaluated(next)
    }

    fun withdrawInvalid(snapshot: Snapshot): Snapshot {
        val active = snapshot.events.filter { !it.excluded && it.origin == EvidenceOrigin.AI_INFERENCE && it.analysisId != null }
        if (active.isEmpty() || snapshot.receipts.isEmpty()) return snapshot
        val receipts = snapshot.receipts.associateBy { it.taskId }; val analyses = snapshot.analyses.associateBy { it.id }
        val invalid = mutableSetOf<String>()
        for ((analysisId, events) in active.groupBy { it.analysisId }) {
            val analysis = analyses[analysisId] ?: continue; val receipt = receipts[analysis.taskId] ?: continue
            val dialogue = snapshot.dialogues.singleOrNull { it.itemId == receipt.sourceId && it.sourceTaskId == receipt.taskId }
            val target = dialogue?.targets?.singleOrNull { it.itemId == analysis.itemId }
            if (target != null && (Captures.blocked(snapshot, receipt.sourceId) || Captures.blocked(snapshot, target.itemId)) &&
                receipt.transcriptionAllowed && snapshot.preferences.autoConsent && snapshot.preferences.autoAnalysis &&
                snapshot.item(receipt.sourceId).currentIntakeId == receipt.id && dialogue.invalidReason.isEmpty() &&
                snapshot.item(receipt.sourceId).inputVersion == dialogue.inputVersion && TaskQueue.digest(snapshot, receipt.sourceId) == dialogue.inputDigest &&
                snapshot.item(target.itemId).inputVersion == target.version && TaskQueue.digest(snapshot, target.itemId) == target.digest) continue
            val permitted = dialogue?.fields.orEmpty().filter { it.evidenceAllowed || it.legacyActive }.mapNotNull { it.eventId }.toSet()
            val valid = ErrorAttributions.rows(snapshot, analysis.itemId, committed = true).map { it.eventId }.toSet().intersect(permitted)
            events.filterToIds(invalid) { it.id !in valid || it.inputVersion != target?.version }
        }
        return if (invalid.isEmpty()) snapshot else Knowledge.refreshEvaluated(Learning.excludeEvents(snapshot, invalid))
    }

    private inline fun List<LearningEvent>.filterToIds(ids: MutableSet<String>, predicate: (LearningEvent) -> Boolean) {
        for (event in this) if (predicate(event)) ids += event.id
    }
}
