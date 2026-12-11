package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable sealed interface IntakeChange {
    @Serializable data class Field(val fieldId: String, val value: ReviewValue, val replaceLocked: Boolean = false) : IntakeChange
    @Serializable data class Number(val number: String?) : IntakeChange
    @Serializable data class Split(val offset: Int, val number: String?) : IntakeChange
    @Serializable data class Merge(val destination: String) : IntakeChange
    @Serializable data class Undo(val operation: String) : IntakeChange
}

@Serializable enum class IntakeEditKind(val label: String) { FIELD("修正内容或归属"), NUMBER("改题号"), SPLIT("拆题"), MERGE("合题"), UNDO("还原修订") }
@Serializable data class IntakeFieldDecision(val applied: ReviewState, val origin: ReviewOrigin, val locked: Boolean,
    val aiFilled: Boolean? = null, val uncertainty: String? = null, val transcript: TranscriptSource? = null)
@Serializable data class IntakeEditRecord(val id: String, val revision: Long, val kind: IntakeEditKind, val payloadDigest: String,
    val anchor: String, val affected: List<String>, val other: String? = null, val previousNumber: String? = null,
    val number: String? = null, val inverseOf: String? = null, val time: Long = now(), val before: Map<String, IntakeFieldDecision> = emptyMap())

@Serializable data class IntakeCorrection(val receiptId: String, val revision: Long, val anchor: String, val change: IntakeChange, val operationId: String = newId()) {
    suspend fun submit(read: () -> Snapshot, commit: suspend (Snapshot) -> Unit): IntakeEditRecord {
        val before = read(); val after = IntakeRevisions.apply(before, this)
        if (after !== before) commit(after)
        return read().receipts.single { it.id == receiptId }.revisions.single { it.id == operationId }
    }
}

object IntakeRevisions {
    private val numberPattern = Regex("[0-9]{1,4}")
    private fun number(value: String?) = value.also { require(it == null || numberPattern.matches(it)) { "题号只能填 1–4 位数字，未识别可留空" } }

    fun forItem(snapshot: Snapshot, itemId: String): IntakeReceipt? {
        val item = snapshot.items.find { it.id == itemId } ?: return null
        val receiptId = item.currentIntakeId ?: item.sourceIds.singleOrNull()?.let { source -> snapshot.items.find { it.id == source }?.currentIntakeId }
        return snapshot.receipts.find { it.id == receiptId && it.targets.isNotEmpty() && (itemId == it.sourceId || it.targets.any { target -> target.itemId == itemId }) }
    }

    fun writable(snapshot: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue): Boolean {
        val task = snapshot.tasks.singleOrNull { it.id == receipt.taskId } ?: return false
        return receipt.transcriptionAllowed && task.possiblySent && task.intakeDispatchStamp == receipt.dispatchStamp() &&
            receipt.responseDigest == transcriptDigest(task.artifact) && TranscriptBatch.verified(snapshot, receipt, dialogue, textOnly = true) != null
    }

    internal fun validate(snapshot: Snapshot, receipt: IntakeReceipt) {
        val history = receipt.revisions
        if (history.isEmpty()) { require(receipt.targets.none { it.splitFrom != null || it.mergedInto != null }); return }
        val dialogue = snapshot.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
        val targets = receipt.targets.associateBy { it.itemId }; val seen = mutableSetOf<String>()
        val merged = mutableMapOf<String, String>()
        require(history.size <= 300 && history.zipWithNext().all { (first, second) -> first.revision < second.revision })
        for (entry in history) {
            require(reviewOperationId.matches(entry.id) && seen.add(entry.id) && entry.payloadDigest.matches(Regex("[a-f0-9]{64}")) && entry.revision in 1 until dialogue.revision &&
                (entry.anchor == receipt.sourceId || entry.anchor in targets) && entry.affected.isNotEmpty() && entry.affected.size <= 12 && entry.affected.distinct() == entry.affected &&
                entry.affected.all { it in targets } && (entry.other == null || entry.other in entry.affected) && entry.time >= 0)
            number(entry.previousNumber); number(entry.number)
            val application = dialogue.applications.find { it.id == entry.id }
            require(entry.before.all { (id, prior) ->
                val field = dialogue.fields.singleOrNull { it.id == id }; val change = application?.changes?.singleOrNull { it.fieldId == id }
                prior.applied !in transcriptDenials && change != null && field != null && (prior.aiFilled == null || field.kind in setOf(ReviewKind.TEXT, ReviewKind.TITLE)) &&
                    (prior.uncertainty == null || field.kind == ReviewKind.TEXT && prior.uncertainty.length <= 3000) &&
                    (prior.transcript == null || field.kind in transcriptKinds && (prior.transcript.origin != TranscriptOrigin.AUTOMATIC || prior.transcript.digest == transcriptDigest(change.before.text)))
            })
            if (entry.kind == IntakeEditKind.UNDO) require(entry.inverseOf != entry.id && entry.inverseOf in seen) else require(entry.inverseOf == null)
            if (entry.kind in setOf(IntakeEditKind.FIELD, IntakeEditKind.SPLIT, IntakeEditKind.MERGE)) require(dialogue.applications.any { it.id == entry.id && it.revision == entry.revision && it.changes.isNotEmpty() })
            when (entry.kind) {
                IntakeEditKind.SPLIT -> require(targets[entry.other]?.splitFrom == entry.anchor)
                IntakeEditKind.MERGE -> { require(entry.anchor !in merged && entry.other !in merged); merged[entry.anchor] = requireNotNull(entry.other) }
                IntakeEditKind.UNDO -> history.single { it.id == entry.inverseOf }.let { prior ->
                    if (prior.kind == IntakeEditKind.MERGE) require(merged.remove(prior.anchor) == prior.other)
                    if (prior.kind == IntakeEditKind.SPLIT) merged[requireNotNull(prior.other)] = prior.anchor
                }
                else -> Unit
            }
        }
        for (target in receipt.targets) {
            require(target.mergedInto == merged[target.itemId]) { "合题去向与修订历史不一致" }
            target.splitFrom?.let { source -> require(targets.getValue(source).position < target.position && history.any { it.kind == IntakeEditKind.SPLIT && it.anchor == source && it.other == target.itemId }) }
            target.mergedInto?.let { destination -> require(target.itemId != receipt.sourceId && destination != target.itemId && destination in targets &&
                targets.getValue(destination).mergedInto == null && snapshot.items.find { it.id == target.itemId }?.archived != false &&
                history.any { target.itemId in it.affected && destination in it.affected }) }
        }
    }

    fun apply(snapshot: Snapshot, request: IntakeCorrection): Snapshot {
        val receipt = snapshot.receipts.single { it.id == request.receiptId }; val digest = transcriptDigest(codec.encodeToString(request))
        receipt.revisions.singleOrNull { it.id == request.operationId }?.let { require(it.payloadDigest == digest) { "这次修订标识已用于不同内容" }; return snapshot }
        require(reviewOperationId.matches(request.operationId) && snapshot.receipts.none { it.revisions.any { row -> row.id == request.operationId } } &&
            snapshot.dialogues.none { it.applications.any { row -> row.id == request.operationId } } && receipt.revisions.size < 300) { "操作标识冲突或历史已满" }
        val dialogue = snapshot.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
        require(dialogue.revision == request.revision && writable(snapshot, receipt, dialogue)) { "原页、修订、裁剪或授权已变化；没有写入" }
        return Writer(snapshot, receipt, dialogue, request).run(digest)
    }

    private class Writer(var snapshot: Snapshot, var receipt: IntakeReceipt, var dialogue: ReviewDialogue, val request: IntakeCorrection) {
        val affected = linkedSetOf<String>()
        val values = linkedMapOf<String, ReviewValue>()
        var other: String? = null
        var numberBefore: String? = null
        var numberAfter: String? = null
        var archive: Pair<String, String>? = null
        var inverse: IntakeEditRecord? = null

        fun target(id: String) = receipt.targets.single { it.itemId == id }
        fun body(id: String) = IntakeBodies.text(dialogue, target(id).position)
        fun update(target: IntakeTarget) { receipt = receipt.copy(targets = receipt.targets.map { if (it.itemId == target.itemId) target else it }) }
        fun checkTarget(id: String, saved: Boolean = true) {
            val target = target(id); val binding = dialogue.targets[target.position]; val item = snapshot.items.find { it.id == id }
            require(target.mergedInto == null && (target.body == BodyState.SAVED || !saved && target.body == BodyState.PENDING) &&
                binding.itemId == id && binding.version == item?.inputVersion && (item == null || !item.archived && !Captures.blocked(snapshot, id) &&
                    binding.digest == TaskQueue.digest(snapshot, id) && (id == receipt.sourceId || item.currentIntakeId == null && item.sourceIds == listOf(receipt.sourceId)))) { "这道题已移除、被保护或有更新；没有改动" }
            affected += id
        }
        fun set(field: ReviewField, value: ReviewValue, replaceLock: Boolean = false) {
            require((!field.locked || replaceLock) && field.state == field.applied && field.applied !in transcriptDenials && field.id !in dialogue.unresolved && dialogue.edits.none { it.change.fieldId == field.id }) { "此行已有手动锁、否定或未完成的修订" }
            Dialogues.validateValue(dialogue, field, value)
            if (field.value != value) values[field.id] = value
        }
        fun setBody(id: String, text: String, replaceLock: Boolean = false) {
            require(text.isNotBlank()) { "不能清空整道题，请用合题保留去向" }; set(body(id), ReviewValue(text = text), replaceLock)
        }
        fun protectLane(position: Int?, segment: ImageSegment) {
            val kind = transcriptKinds.singleOrNull { segment.belongsTo(it) } ?: return
            val target = position?.let(receipt.targets::get) ?: return
            val lane = dialogue.fields.single { it.kind == kind && it.problem == position }
            val item = snapshot.items.find { it.id == target.itemId }
            require(!lane.locked && lane.applied == ReviewState.PENDING && lane.state == lane.applied && lane.id !in dialogue.unresolved &&
                dialogue.edits.none { it.change.fieldId == lane.id } && (item == null || item.autoOwns(kind) || item.sourceOf(kind) == null && item.transcript(kind).isEmpty())) { "作答或批注已有人工保护，不能借片段修订覆盖" }
        }
        fun replaceBodyPiece(id: String, old: String, replacement: String) {
            val text = snapshot.item(id).text
            val offset = text.indexOf(old)
            require(old.isNotBlank() && offset >= 0 && offset == text.lastIndexOf(old)) { "这段与当前正文不能唯一对应，请直接修订题干" }
            setBody(id, text.replaceRange(offset, offset + old.length, replacement).trim())
        }
        fun edit(change: IntakeChange.Field) {
            val field = dialogue.fields.single { it.id == change.fieldId }
            require(field.kind in transcriptKinds + listOf(ReviewKind.TEXT, ReviewKind.TITLE, ReviewKind.SEGMENT))
            val old = field.problemIndex()?.let { receipt.targets[it].itemId }
            require(request.anchor == receipt.sourceId || request.anchor == old) { "此行不属于当前资料" }
            old?.let { checkTarget(it, field.kind != ReviewKind.TEXT && field.kind != ReviewKind.SEGMENT) }
            val segment = field.value.segment
            if (segment != null) {
                val after = requireNotNull(change.value.segment); val dest = after.problemIndex?.let { receipt.targets.getOrNull(it) }
                require(dest != null && (after.role in setOf(MediaRole.QUESTION, MediaRole.NOTE) || transcriptKinds.any { after.belongsTo(it) }) && after.hasTranscriptBasis() && after.text.isNotBlank()) { "请指定题目、原文和作者或正文角色" }
                checkTarget(dest.itemId); protectLane(segment.problemIndex, segment); protectLane(dest.position, after)
                val fromBody = old != null && segment.role in setOf(MediaRole.QUESTION, MediaRole.NOTE) && snapshot.items.any { it.id == old && segment.text in it.text }
                val toBody = after.role in setOf(MediaRole.QUESTION, MediaRole.NOTE)
                if (fromBody) replaceBodyPiece(requireNotNull(old), segment.text, if (toBody && old == dest.itemId) after.text else "")
                if (toBody && !(fromBody && old == dest.itemId)) setBody(dest.itemId, listOf(snapshot.item(dest.itemId).text, after.text).joinToString("\n"))
            }
            set(field, change.value, change.replaceLocked)
        }
        fun split(change: IntakeChange.Split) {
            val source = request.anchor; checkTarget(source); val text = snapshot.item(source).text
            require(receipt.targets.size < 12 && change.offset in 1 until text.length) { "请选择正文中两道题的分界，每页最多 12 题" }
            val left = text.take(change.offset).trimEnd(); val right = text.drop(change.offset).trimStart()
            require(right.isNotBlank()); setBody(source, left)
            val position = receipt.targets.size; val id = Dialogues.stable("review-child:${receipt.taskId}:${receipt.sourceId}:$position")
            require(snapshot.items.none { it.id == id }); other = id; numberAfter = number(change.number)
            val added = IntakeTarget(id, position, numberAfter, splitFrom = source)
            receipt = receipt.copy(targets = receipt.targets + added)
            val fields = listOf(ReviewKind.TEXT, ReviewKind.TITLE, ReviewKind.WORK, ReviewKind.ANNOTATION, ReviewKind.KNOWLEDGE, ReviewKind.METHODS).map { kind ->
                ReviewField(Dialogues.stable("split-field:$id:$kind"), kind, position, ReviewValue())
            }
            dialogue = dialogue.copy(fields = dialogue.fields + fields, targets = dialogue.targets + ReviewTarget(position, id, Dialogues.stable("analysis:${receipt.taskId}:$id")))
            checkTarget(id, false); setBody(id, right)
            for (field in movable(source)) {
                val segment = field.value.segment!!
                if (segment.role in setOf(MediaRole.QUESTION, MediaRole.NOTE) && segment.text in right && segment.text !in left)
                    set(field, ReviewValue(segment = segment.copy(problemIndex = position)))
            }
        }
        fun movable(id: String): List<ReviewField> {
            val item = snapshot.item(id); val pieces = transcriptKinds.flatMap { item.sourceOf(it)?.pieces.orEmpty() }.map { it.fieldId }.toSet()
            return dialogue.fields.filter { field -> field.value.segment?.let { segment -> segment.problemIndex == target(id).position &&
                (field.id in pieces || segment.role in setOf(MediaRole.QUESTION, MediaRole.NOTE) && segment.text.isNotBlank() && segment.text in item.text) } == true }
        }
        fun merge(destination: String) {
            val source = request.anchor; require(source != receipt.sourceId && source != destination && receipt.targets.none { it.mergedInto == source }) { "请保留原页或已有合题去向，选择另一道作为并入方" }
            checkTarget(source); checkTarget(destination); other = destination
            val item = snapshot.item(source)
            require(transcriptKinds.all { item.autoOwns(it) || item.sourceOf(it) == null && item.transcript(it).isEmpty() }) { "原题有手工作答或批注，不自动合并" }
            setBody(destination, snapshot.item(destination).text + "\n" + item.text)
            for (field in movable(source)) {
                val segment = field.value.segment!!; protectLane(segment.problemIndex, segment); protectLane(target(destination).position, segment)
                set(field, ReviewValue(segment = segment.copy(problemIndex = target(destination).position)))
            }
            archive = source to destination
        }
        fun renumber(id: String, value: String?) {
            checkTarget(id); val target = target(id); numberBefore = target.printedNumber; numberAfter = number(value)
            require(value != numberBefore) { "题号没有变化" }; update(target.copy(printedNumber = value))
        }
        fun undo(operation: String) {
            val original = receipt.revisions.single { it.id == operation }; inverse = original
            require(original.kind != IntakeEditKind.UNDO && request.anchor in original.affected + original.anchor && receipt.revisions.none { row -> row.revision > original.revision && row.affected.any { it in original.affected } }) { "这处已有后续修订，不能覆盖" }
            val entry = dialogue.applications.find { it.id == original.id }
            require(dialogue.applications.none { app -> app.revision > original.revision && app.requestedIds.any { id -> dialogue.fields.single { it.id == id }.let { field ->
                field.problemIndex()?.let { receipt.targets[it].itemId in original.affected } == true || entry?.decisions?.containsKey(id) == true } } }) { "已有更新的人工回执，不能越过它还原" }
            if (original.kind == IntakeEditKind.MERGE) {
                val target = target(original.anchor); val item = snapshot.item(target.itemId); val binding = dialogue.targets[target.position]
                require(target.mergedInto == original.other && item.archived && item.inputVersion == binding.version && TaskQueue.digest(snapshot, item.id) == binding.digest)
                snapshot = snapshot.copy(items = snapshot.items.map { if (it == item) it.copy(archived = false) else it }); update(target.copy(mergedInto = null))
            }
            original.affected.forEach { checkTarget(it, false) }
            if (original.kind == IntakeEditKind.NUMBER) renumber(original.anchor, original.previousNumber)
            for (change in entry?.changes.orEmpty()) {
                val field = dialogue.fields.single { it.id == change.fieldId }; require(field.value == change.after && field.applied == ReviewState.CORRECT) { "被修订的值已变化" }
                if (original.kind == IntakeEditKind.SPLIT && field.id == body(requireNotNull(original.other)).id) continue
                change.after.segment?.let { protectLane(it.problemIndex, it) }; change.before.segment?.let { protectLane(it.problemIndex, it) }
                set(field, change.before, true)
            }
            if (original.kind == IntakeEditKind.SPLIT) archive = requireNotNull(original.other) to original.anchor
        }
        fun run(digest: String): Snapshot {
            val kind = when (val change = request.change) {
                is IntakeChange.Field -> { edit(change); IntakeEditKind.FIELD }
                is IntakeChange.Number -> { renumber(request.anchor, change.number); IntakeEditKind.NUMBER }
                is IntakeChange.Split -> { split(change); IntakeEditKind.SPLIT }
                is IntakeChange.Merge -> { merge(change.destination); IntakeEditKind.MERGE }
                is IntakeChange.Undo -> { undo(change.operation); IntakeEditKind.UNDO }
            }
            val staged = Intakes.put(Dialogues.put(snapshot, dialogue), receipt)
            val prior = dialogue.fields.filter { it.id in values }.associate { field ->
                val item = field.problem?.let { position -> snapshot.items.find { it.id == receipt.targets[position].itemId } }
                field.id to IntakeFieldDecision(field.applied, field.origin, field.locked,
                    when (field.kind) { ReviewKind.TEXT -> item?.aiFilledText; ReviewKind.TITLE -> item?.aiFilledTitle; else -> null },
                    item?.uncertainty?.takeIf { field.kind == ReviewKind.TEXT }, if (field.kind in transcriptKinds) item?.sourceOf(field.kind) else null)
            }
            val result = if (values.isEmpty()) {
                require(kind == IntakeEditKind.NUMBER || inverse?.kind == IntakeEditKind.NUMBER) { "内容没有变化" }
                Dialogues.put(staged, dialogue.copy(revision = dialogue.revision + 1))
            } else {
                val prepared = dialogue.copy(fields = dialogue.fields.map { if (it.id in values) it.copy(locked = false, state = ReviewState.CORRECT) else it },
                    edits = dialogue.edits + values.map { (id, value) -> ReviewEdit(ReviewChange(id, dialogue.fields.single { it.id == id }.value, value, kind.label), userProvided = true) })
                Dialogues.applyDecisions(staged, prepared, request.operationId, request.revision, values.keys, restoring = inverse?.before.orEmpty().filterKeys { it in values })
            }
            var next = result; var stored = result.receipts.single { it.id == receipt.id }
            archive?.let { (source, destination) ->
                next = next.copy(items = next.items.map { if (it.id == source) it.copy(archived = true) else it })
                stored = stored.copy(targets = stored.targets.map { if (it.itemId == source) it.copy(mergedInto = destination) else it })
            }
            val row = IntakeEditRecord(request.operationId, request.revision, kind, digest, request.anchor, affected.toList(), other, numberBefore, numberAfter, inverse?.id, before = prior)
            val localized = IntakeBodies.localize(Intakes.put(next, stored.copy(revision = stored.revision + 1, revisions = stored.revisions + row)), stored.id)
            return AutomaticMethods.reconcile(localized, stored.id, onlyExistingFor = affected, revisedSegments = dialogue.fields.filter { it.kind == ReviewKind.SEGMENT && it.id in prior }.mapTo(mutableSetOf()) { it.id })
        }
    }
}
