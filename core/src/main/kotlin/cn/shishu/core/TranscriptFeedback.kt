package cn.shishu.core

internal object TranscriptFeedback {
    fun blockedImages(snapshot: Snapshot, receipt: IntakeReceipt): Set<Pair<String, ReviewKind>> = buildSet {
        val source = snapshot.item(receipt.sourceId)
        val pages = source.sourceIds.toSet() + source.id
        snapshot.items.filter { it.id in pages }.flatMap { it.transcriptHolds }.filter { it.allowedReceipt != receipt.id }.forEach { add(it.mediaId to it.kind) }
        val images = receipt.images.map { it.mediaId }.toSet()
        val earlier = snapshot.receipts.filter { it.sourceId in pages && it.id != receipt.id && it.images.any { image -> image.mediaId in images } }
            .associateBy { it.taskId to it.sourceId }
        if (earlier.isEmpty()) return@buildSet
        for (dialogue in snapshot.dialogues) {
            if (dialogue.sourceTaskId to dialogue.itemId !in earlier) continue
            val denied = dialogue.fields.filter { it.applied in transcriptDenials || it.state in transcriptDenials }
            for (lane in denied.filter { it.kind in transcriptKinds }) dialogue.images.forEach { add(it.mediaId to lane.kind) }
            val withdrawn = denied.mapNotNull { it.value.segment } + dialogue.applications.flatMap { it.changes }
                .filter { it.before != it.after }.mapNotNull { it.before.segment }
            for (segment in withdrawn) for (kind in transcriptKinds) add(segment.mediaId to kind)
        }
    }

    fun retract(base: Item, receipt: IntakeReceipt, dialogue: ReviewDialogue, changes: List<ReviewChange>, fields: List<ReviewField>): Item {
        val removed = changes.filter { it.before.segment != null && (it.before != it.after || fields.single { field -> field.id == it.fieldId }.applied in transcriptDenials) }
            .map { it.fieldId }.toSet()
        if (removed.isEmpty()) return base
        var item = base
        for (kind in transcriptKinds) {
            val source = item.sourceOf(kind) ?: continue
            if (source.receiptId != receipt.id || !item.autoOwns(kind) || source.pieces.none { it.fieldId in removed }) continue
            val texts = dialogue.fields.associate { it.id to it.value.segment?.text }
            val prior = source.pieces.mapNotNull { texts[it.fieldId] }
            if (prior.size != source.pieces.size || prior.joinToString("\n") != item.transcript(kind)) continue
            val retained = source.pieces.filterNot { it.fieldId in removed }
            val value = retained.joinToString("\n") { texts.getValue(it.fieldId)!! }
            item = item.withTranscript(kind, value, source.copy(pieces = retained, digest = transcriptDigest(value), restricted = true))
        }
        return item
    }

    fun bindingForEdit(snapshot: Snapshot, item: Item, kind: ReviewKind): IntakeReceipt? {
        val known = item.sourceOf(kind)?.receiptId ?: item.currentIntakeId
        return snapshot.receipts.find { it.id == known && it.targets.any { target -> target.itemId == item.id } } ?: snapshot.receipts.singleOrNull {
            it.sourceId in item.sourceIds && it.targets.any { target -> target.itemId == item.id }
        }
    }

    fun holdLane(snapshot: Snapshot, receipt: IntakeReceipt, kind: ReviewKind) = addHolds(snapshot, receipt, receipt.images.map { it.mediaId to kind })

    fun validate(snapshot: Snapshot) {
        val receipts = snapshot.receipts.associateBy { it.id }
        val dialogues = snapshot.dialogues.associateBy { it.sourceTaskId to it.itemId }
        val fieldsByReceipt = mutableMapOf<String, Map<String, ReviewField>>()
        val uuid = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
        val digest = Regex("[a-f0-9]{64}")
        require(snapshot.tasks.all { (it.intakeDispatchStamp.isEmpty() || digest.matches(it.intakeDispatchStamp)) &&
            (it.dispatchedWorkDigest.isEmpty() || digest.matches(it.dispatchedWorkDigest) && it.intakeDispatchStamp.isNotEmpty()) }) { "发送范围标识无效" }
        for (item in snapshot.items) {
            require(item.transcriptHolds.size <= 40_000 && item.transcriptHolds.distinctBy { it.mediaId to it.kind }.size == item.transcriptHolds.size &&
                item.transcriptHolds.all { it.kind in transcriptKinds && uuid.matches(it.mediaId) && (it.allowedReceipt == null || uuid.matches(it.allowedReceipt)) }) { "转录保护范围无效" }
            for (kind in transcriptKinds) {
                val source = item.sourceOf(kind) ?: continue
                val receipt = receipts[source.receiptId]
                require(source.receiptId == null || receipt?.targets?.any { it.itemId == item.id } == true) { "转录来源与题目不匹配" }
                if (source.origin != TranscriptOrigin.AUTOMATIC) {
                    require(source.pieces.isEmpty() && source.digest.isEmpty() && !source.restricted); continue
                }
                require(receipt != null && receipt.targets.any { it.itemId == item.id && it.body == BodyState.SAVED } && digest.matches(source.digest) &&
                    source.pieces.size <= 100 && source.pieces.distinctBy { it.fieldId }.size == source.pieces.size) { "自动转录缺少已存正文或摘要" }
                val dialogue = requireNotNull(dialogues[receipt.taskId to receipt.sourceId])
                val fields = fieldsByReceipt.getOrPut(receipt.id) { dialogue.fields.associateBy { it.id } }
                val position = receipt.targets.single { it.itemId == item.id }.position
                require(source.pieces.all { ref ->
                    val field = fields[ref.fieldId]
                    fun matches(value: ReviewValue) = value.segment?.let { it.mediaId == ref.image.mediaId && it.cropVersion == ref.image.cropVersion &&
                        it.problemIndex == position && it.belongsTo(kind) } == true
                    ref.image in receipt.images && field?.kind == ReviewKind.SEGMENT && (matches(field.value) || dialogue.applications.any { application ->
                        application.changes.any { it.fieldId == ref.fieldId && (matches(it.before) || matches(it.after)) }
                    })
                }) { "转录片段与本次原页、作者或题目不匹配" }
            }
        }
    }

    fun remember(snapshot: Snapshot, receipt: IntakeReceipt, changes: List<ReviewChange>, fields: List<ReviewField>): Snapshot {
        val added = mutableSetOf<Pair<String, ReviewKind>>()
        for (change in changes) {
            val field = fields.single { it.id == change.fieldId }
            if (field.kind in transcriptKinds) receipt.images.forEach { added += it.mediaId to field.kind }
            if (field.kind != ReviewKind.SEGMENT || field.applied == ReviewState.CORRECT && change.before == change.after) continue
            val old = change.before.segment ?: continue
            transcriptKinds.forEach { added += old.mediaId to it }
        }
        return addHolds(snapshot, receipt, added)
    }

    private fun addHolds(snapshot: Snapshot, receipt: IntakeReceipt, added: Collection<Pair<String, ReviewKind>>): Snapshot {
        if (added.isEmpty()) return snapshot
        val source = snapshot.item(receipt.sourceId)
        val holds = source.transcriptHolds.associateBy { it.mediaId to it.kind }.toMutableMap()
        for (key in added) {
            val allowed = if (key in holds && holds[key]?.allowedReceipt != receipt.id) null else receipt.id
            holds[key] = TranscriptHold(key.first, key.second, allowed)
        }
        val updated = holds.values.toList()
        return if (updated == source.transcriptHolds) snapshot else snapshot.copy(items = snapshot.items.map { if (it == source) it.copy(transcriptHolds = updated) else it })
    }

    fun restore(incoming: Snapshot, current: Snapshot): List<Item> {
        val local = current.items.associateBy { it.id }
        val receipts = incoming.receipts.map { it.id }.toSet()
        return incoming.items.map { saved ->
            val prior = local[saved.id] ?: return@map saved
            var item = saved
            for (kind in transcriptKinds) {
                val source = prior.sourceOf(kind)
                if (source == null && prior.transcript(kind).isEmpty() || prior.autoOwns(kind) && source?.restricted != true) continue
                if (source == saved.sourceOf(kind) && prior.transcript(kind) == saved.transcript(kind)) continue
                val retained = when {
                    source?.origin == TranscriptOrigin.AUTOMATIC -> TranscriptSource(TranscriptOrigin.PRESERVED)
                    source?.receiptId !in receipts -> source?.copy(receiptId = null)
                    else -> source
                }
                item = item.withTranscript(kind, prior.transcript(kind), retained)
            }
            val holds = (prior.transcriptHolds + saved.transcriptHolds).distinctBy { it.mediaId to it.kind }.map { it.copy(allowedReceipt = null) }
            if (item != saved) item = item.copy(inputVersion = maxOf(saved.inputVersion, prior.inputVersion) + 1)
            item.copy(transcriptHolds = holds)
        }
    }
}
