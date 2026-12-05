package cn.shishu.core

internal object MethodSourceValidation {
    private val digest = Regex("[a-f0-9]{64}")
    fun check(s: Snapshot) {
        val receipts = s.receipts.associateBy { it.id }; val dialogues = s.dialogues.associateBy { it.sourceTaskId to it.itemId }
        val methods = s.knowledgePoints.filter { it.type == KnowledgeType.METHOD || it.type == KnowledgeType.METHOD_GROUP }.mapTo(mutableSetOf()) { it.id }
        for (receipt in s.receipts) {
            val sitting = receipt.methodSitting
            require(sitting == null || MethodObservationInput.uuid.matches(sitting.id) && sitting.time >= 0 && digest.matches(sitting.sampleKey)) { "作答身份不合法" }
            require(receipt.targets.all { (it.methodQuestionKey.isNullOrEmpty() || digest.matches(it.methodQuestionKey)) &&
                (it.methodBodyKey.isEmpty() && it.methodQuestionKey == null || digest.matches(it.methodBodyKey)) } &&
                receipt.targets.mapNotNull { it.methodQuestionKey }.let { it.distinct().size == it.size }) { "原题身份冲突" }
        }
        if (s.events.any { it.methodSittingId != null }) {
            val bindings = s.receipts.flatMap { receipt -> receipt.targets.mapNotNull { target -> receipt.sittingFor(target)?.let { target.itemId to it.id } } +
                listOfNotNull(receipt.methodSitting?.let { receipt.sourceId to it.id }) }.toSet()
            require(s.events.all { it.methodSittingId == null || (it.itemId to it.methodSittingId) in bindings && it.analysisId == null &&
                it.origin in setOf(EvidenceOrigin.SELF_REPORT, EvidenceOrigin.USER_CORRECTION) }) { "提示记录与作答不符" }
        }
        val checked = mutableSetOf<Pair<String, MethodWorkRef>>()
        for (attempt in s.methodAttempts) {
            for (row in (attempt.performances.asSequence() + attempt.history.asSequence().flatMap { it.before.asSequence() })) {
                val ref = row.source ?: continue
                require(!row.confirmed || attempt.manualOverride) { "AI 不能确认方法表现" }
                if (!checked.add(attempt.id to ref)) continue
                val receipt = requireNotNull(receipts[ref.receiptId]) { "缺少方法来源回执" }
                val target = receipt.targets.singleOrNull { it.itemId == ref.targetId }
                val sitting = target?.let(receipt::sittingFor)
                val dialogue = requireNotNull(dialogues[receipt.taskId to receipt.sourceId])
                require(target != null && target.body == BodyState.SAVED && sitting?.id == attempt.id && sitting.time == attempt.time && sitting.sampleKey == attempt.sampleKey &&
                    ref.analysisId == dialogue.targets[target.position].analysisId && ref.methodId in methods && ref.sourceVersion in receipt.version..dialogue.inputVersion &&
                    ref.targetVersion in 1..(dialogue.targets[target.position].version ?: 0) &&
                    listOf(ref.sourceDigest, ref.targetDigest, ref.textDigest).all(digest::matches) && ref.offset in 0..60_000 && ref.quote.length in 2..2000 &&
                    ref.reason.length in 4..1000 && ref.assistanceQuote.length <= 160 && (ref.hintEventId == null || MethodObservationInput.uuid.matches(ref.hintEventId)) &&
                    row.basis == AttemptBasis.WORK_SHOWN) { "方法引文来源、位置或版本不合法" }
                val field = requireNotNull(dialogue.fields.singleOrNull { it.id == ref.fieldId }) { "缺少方法来源字段" }
                fun agrees(value: ReviewValue): Boolean {
                    val text = if (ref.image == null) {
                        if (ref.segmentId != MethodObservationInput.TYPED || field.kind != ReviewKind.WORK || field.problem != target.position) return false
                        value.text
                    } else {
                        val part = value.segment ?: return false
                        if (field.kind != ReviewKind.SEGMENT || ref.image !in receipt.images || part.id != ref.segmentId || !part.belongsTo(ReviewKind.WORK) ||
                            part.problemIndex != target.position || part.mediaId != ref.image.mediaId || part.cropVersion != ref.image.cropVersion) return false
                        part.text
                    }
                    return text.startsWith(ref.quote, ref.offset) && transcriptDigest(text) == ref.textDigest
                }
                require(agrees(field.value) || dialogue.applications.any { app -> app.changes.any { it.fieldId == field.id && (agrees(it.before) || agrees(it.after)) } }) { "方法引文不能定位到保存的原文" }
            }
        }
    }
}
