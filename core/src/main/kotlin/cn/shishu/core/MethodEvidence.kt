package cn.shishu.core

import kotlinx.serialization.Serializable

@Serializable data class MethodSitting(val id: String, val time: Long, val sampleKey: String)
@Serializable data class MethodWorkRef(val receiptId: String, val targetId: String, val analysisId: String, val fieldId: String,
    val methodId: String, val segmentId: String, val image: ImageSource?, val sourceVersion: Long, val sourceDigest: String,
    val targetVersion: Long, val targetDigest: String, val textDigest: String, val offset: Int, val quote: String, val reason: String,
    val assistanceQuote: String = "", val hintEventId: String? = null)

internal fun IntakeReceipt.sittingFor(target: IntakeTarget): MethodSitting? {
    val sitting = methodSitting ?: return null
    val scope = target.methodQuestionKey ?: return null
    if (scope.isEmpty()) return sitting
    return MethodSitting(Dialogues.stable("method:${sitting.id}:$scope"), sitting.time, transcriptDigest("${sitting.sampleKey}:$scope"))
}

internal fun methodSitting(s: Snapshot, item: Item): MethodSitting? {
    val receipt = s.receipts.find { it.id == item.currentIntakeId } ?: item.sourceIds.singleOrNull()?.let { source ->
        s.receipts.singleOrNull { it.id == s.items.find { it.id == source }?.currentIntakeId && it.targets.any { target -> target.itemId == item.id } } } ?: return null
    return if (receipt.sourceId == item.id && receipt.targets.isEmpty()) receipt.methodSitting
    else receipt.targets.singleOrNull { it.itemId == item.id }?.let(receipt::sittingFor)
}

internal object MethodEvidence {
    private data class Piece(val fieldId: String, val segmentId: String?, val image: ImageSource?, val text: String, val eligible: Boolean, val relocated: Boolean = false)
    private val thirdParty = Regex("教师|老师(的)?(批注|订正|解答|示范)|批注[：:]|参考(答案|解答)|答案解析|作者不明|他人作答|例题[：:]")
    private val example = Regex("^\\s*[【\\[]?\\s*(?:课堂|教材|典型)?(?:例题|示例|例\\s*[0-9一二三四五六七八九十])")
    private val attributionNumber = Regex("第\\s*([0-9]{1,4})\\s*题")
    private val hypothetical = Regex("也可|可用|可选|都可以|可以(用|采用)|备选|另一种解法|打算|准备采用|计划用|尝试过吗|没(有)?(用|采用)|未(实际)?(使)?用|未采用|不用|并非用|如果用|建议用")
    private val operation = Regex("[=<>≤≥Δ△]|分[为段别]|比较|递[增减]|单调|代入|消去|移项|配[成方]|作差|设|令|解得|转化|构造|画出|联立|平方|取值|同乘|同除|因式|分类|求出|得到|判定|得出|证明|列出|分解")
    private val arithmetic = Regex("算错|加错|减错|乘错|除错|抄错|计算(出错|错误|失误)|加法(有误|错误)|乘法(有误|错误)")
    private val obstacle = Regex("卡在|不会|无法|不知|不能确定|不能判断|漏(掉|分|了)|遗漏|不成立|误用|忽略|用反|错把|混淆|没有检查|未(分|检查|考虑)|不满足")
    private val independent = Regex("(?:^|[，,。；;：:]\\s*)(?:我(?:这次|本次|全程)?(?:是)?|这次我|本次我)?(?:独立(?:完成(?:的|了)?|作答|做出(?:的)?|做的)|全程无提示)(?=\\s*(?:[，,。；;！!]|$))")
    private val hinted = Regex("(我)?(用(了|过)提示|看(了|过)提示|按(照)?提示|在提示下)")
    private val solution = Regex("(我)?(看(了|过)|参考了|照着)(完整)?(解答|答案|解析)")
    private val generic = setOf("方法", "函数", "题目", "条件", "步骤", "判断", "得到", "可以", "计算", "比较", "两个", "使用")
    private val bareResult = Regex("(?:答案|最终|所以|故|答)?[：:]?\\s*(?:[a-zA-Z]\\s*=\\s*)?[+-]?[0-9]+(?:[./][0-9]+)?[。.]?")
    private val resultLead = Regex("^(?:[，,：:\\s]|我|本题|使用|采用|通过|用|解得|得到|得出|得|答案是|结果是|所以|故)+")
    private val countOnly = Regex("(?:有|共有)?[零一二两三四五六七八九十0-9]+个?(?:不同的?)?(?:实根|根|零点)[。.]?")

    private fun help(text: String, cited: String): Pair<Assistance, String> {
        val lines = text.lines().filterNot { thirdParty.containsMatchIn(it) || hypothetical.containsMatchIn(it) }
        fun matched(phrase: Regex) = lines.firstNotNullOfOrNull { line -> phrase.findAll(line).firstOrNull { match ->
            !Regex("没(有)?|不是|未|如果|假如|不算|不能").containsMatchIn(line.take(match.range.first).takeLast(5)) }?.value?.trim()?.trimStart('，', ',', '。', '；', ';', '：', ':')?.trimStart() }
        matched(solution)?.let { return Assistance.SOLUTION to it }
        matched(hinted)?.let { return Assistance.HINT to it }
        if (cited.isEmpty() || text.indexOf(cited) >= 0 && text.indexOf(cited) == text.lastIndexOf(cited)) matched(independent)?.let { return Assistance.INDEPENDENT to it }
        return Assistance.UNKNOWN to ""
    }

    private fun used(point: KnowledgePoint, line: String, row: MethodObservation, vocabulary: Map<String, String>): Boolean {
        if (thirdParty.containsMatchIn(line) || hypothetical.containsMatchIn(line) || row.reason == row.quote || !operation.containsMatchIn(row.quote) || bareResult.matches(row.quote.trim())) return false
        val labels = (point.aliases + point.name).filter { it.length >= 2 }
        var action = row.quote
        labels.forEach { action = action.replace(it, "") }
        val remaining = action.trim().replaceFirst(resultLead, "")
        if (bareResult.matches(remaining) || countOnly.matches(remaining)) return false
        if (!operation.containsMatchIn(action) && !obstacle.containsMatchIn(action)) return false
        if (labels.any { it in row.quote }) return true
        val profile = vocabulary.getValue(point.id)
        return Regex("[\\p{IsHan}]{2,}|[A-Za-zΔ△0-9²^+*/=−-]{3,}").findAll(row.quote).any { term ->
            val word = term.value
            val spans = if (word.first().code in 0x3400..0x9fff) word.windowedSequence(3) + word.windowedSequence(2).filter { pair -> labels.any { pair in it } }
                else sequenceOf(word)
            spans.any { token -> token !in generic && token in profile && token in row.reason && vocabulary.none { (id, text) -> id != point.id && token in text } }
        }
    }

    private fun clean(dialogue: ReviewDialogue, field: ReviewField) = field.state !in transcriptDenials && field.applied !in transcriptDenials &&
        field.id !in dialogue.unresolved && dialogue.edits.none { it.change.fieldId == field.id }

    private fun pieces(s: Snapshot, receipt: IntakeReceipt, task: StudyTask, dialogue: ReviewDialogue, batch: TranscriptBatch,
        target: IntakeTarget, item: Item, lane: ReviewField): List<Piece> {
        val source = item.workSource ?: return emptyList()
        if (lane.value.text != item.work || item.work.isBlank()) return emptyList()
        if (item.isStudentInput()) {
            if (receipt.targets.size != 1 || item.id != receipt.sourceId || task.dispatchedWorkDigest != receipt.workStamp(item.work) ||
                dialogue.applications.any { lane.id in it.decisions } || thirdParty.containsMatchIn(item.work)) return emptyList()
            return listOf(Piece(lane.id, MethodObservationInput.TYPED, null, item.work, true))
        }
        if (source.receiptId != receipt.id) return emptyList()
        val images = runCatching { ImageInputs.sources(s, item.id) }.getOrNull() ?: return emptyList()
        val fields = dialogue.fields.associateBy { it.id }
        val refs = if (item.autoOwns(ReviewKind.WORK)) source.pieces else {
            if (source.origin != TranscriptOrigin.REVIEWED || dialogue.applications.none { application -> application.changes.any {
                it.fieldId == lane.id && it.before == it.after && it.after.text == item.work } }) return emptyList()
            receipt.images.flatMap { image -> dialogue.fields.filter { field -> field.kind == ReviewKind.SEGMENT && field.value.segment?.let {
                it.mediaId == image.mediaId && it.problemIndex == target.position && it.belongsTo(ReviewKind.WORK) } == true }.map { TranscriptPiece(it.id, image) } }
        }
        val parts = refs.map { ref ->
            val field = fields[ref.fieldId] ?: return emptyList(); val segment = field.value.segment ?: return emptyList()
            val numbers = attributionNumber.findAll(segment.attribution).map { it.groupValues[1] }.toSet()
            val relocated = batch.relocatedStudentPiece(field, target.position, ref.image)
            Piece(field.id, batch.originalSegmentId(field), ref.image, segment.text, ref.image in images && (batch.originalStudentPiece(field, target.position, ref.image) || relocated) &&
                (numbers.isEmpty() || numbers == setOf(target.printedNumber)) && !Regex("可能|疑似|无法确认|归属不明").containsMatchIn(segment.attribution) && !thirdParty.containsMatchIn(segment.text), relocated)
        }
        return parts.takeIf { it.joinToString("\n") { part -> part.text } == item.work }.orEmpty()
    }

    fun rows(s: Snapshot, receipt: IntakeReceipt): Map<String, List<MethodPerformance>> {
        val task = s.tasks.singleOrNull { it.id == receipt.taskId } ?: return emptyMap()
        if (!MethodObservationInput.allowed(s, task) || task.methodScope.isEmpty() || receipt.methodSitting == null) return emptyMap()
        if (receipt.methodSitting.id in s.preferences.suppressedEventIds || receipt.targets.size > 1 && s.methodAttempts.any {
            it.id == receipt.methodSitting.id && it.origin != EvidenceOrigin.AI_INFERENCE }) return emptyMap()
        val dialogue = s.dialogues.singleOrNull { it.sourceTaskId == task.id && it.itemId == receipt.sourceId } ?: return emptyMap()
        val batch = TranscriptBatch.verified(s, receipt, dialogue, forErrors = true) ?: return emptyMap()
        if (batch.raw.methodObservations.isEmpty()) return emptyMap()
        val keys = AutomaticMethods.questionKeys(s, receipt, batch.raw.items)
        val points = s.knowledgePoints.filter { it.scorable && task.methodScope[it.id] == it.revision }.associateBy { it.id }
        val vocabulary = points.mapValues { (_, point) -> (point.aliases + point.name + point.methods).joinToString(" ") }
        val observations = batch.raw.methodObservations.groupBy { it.problemIndex }
        val hints = s.events.filter { it.methodSittingId != null && it.hintLevel > 0 && it.origin in setOf(EvidenceOrigin.SELF_REPORT, EvidenceOrigin.USER_CORRECTION) &&
            it.analysisId == null && !it.excluded && it.id !in s.preferences.suppressedEventIds }.associateBy { it.itemId to it.methodSittingId }
        return buildMap {
            for (target in receipt.targets) {
                if (target.body != BodyState.SAVED || target.uncertainty.isNotBlank() || receipt.sittingFor(target) == null || !batch.current(target)) continue
                val item = s.items.singleOrNull { it.id == target.itemId && it.kind == ItemKind.QUESTION && it.collection != ItemCollection.NOTE } ?: continue
                if (item.id != receipt.sourceId && item.sourceProblemIndex != target.position) continue
                val part = batch.raw.items.getOrNull(target.position) ?: continue; val bound = dialogue.targets[target.position]
                val body = IntakeBodies.text(dialogue, target.position); val lane = dialogue.fields.single { it.problem == target.position && it.kind == ReviewKind.WORK }
                if (target.methodQuestionKey != keys[target.position] || target.methodBodyKey != AutomaticMethods.bodyKey(part) ||
                    listOf(part.title, part.text, item.title).any(example::containsMatchIn) || item.reason in setOf("笔记", "例题", "课堂重点") ||
                    part.kind != ItemKind.QUESTION || part.printedNumber != target.printedNumber || part.uncertainty.isNotBlank() ||
                    (part.bodyConfidence ?: batch.raw.confidence) == Confidence.PENDING && body.applied != ReviewState.CORRECT ||
                    part.text != item.text || body.value.text != item.text || !clean(dialogue, body) || !clean(dialogue, lane) || !lane.evidenceAllowed ||
                    dialogue.applications.any { app -> app.changes.any { it.fieldId == body.id && it.before != it.after } } ||
                    s.analyses.any { it.id == bound.analysisId && (it.inputVersion != item.inputVersion || !it.sourceCurrent(s) || it.confidence == Confidence.PENDING) }) continue
                val pieces = pieces(s, receipt, task, dialogue, batch, target, item, lane)
                val visibleNumber = Regex("^\\s*(?:第\\s*)?([0-9]{1,4})\\s*(?:题|[.．、)）])").find(item.text)?.groupValues?.get(1)
                if (target.printedNumber != null && (visibleNumber != null || receipt.images.isEmpty()) && visibleNumber != target.printedNumber) continue
                val qualified = observations[target.position].orEmpty().mapNotNull { row ->
                    val point = points[row.methodId] ?: return@mapNotNull null
                    if (row.printedNumber != target.printedNumber) return@mapNotNull null
                    val piece = pieces.singleOrNull { row.quote in it.text } ?: return@mapNotNull null
                    val offset = piece.text.indexOf(row.quote)
                    if (!piece.eligible || piece.segmentId != row.segmentId || offset != piece.text.lastIndexOf(row.quote)) return@mapNotNull null
                    if (piece.relocated && (row.printedNumber == null || item.text.lineSequence().map { it.trim() }.none { it.length >= 3 && operation.containsMatchIn(it) && it in row.reason })) return@mapNotNull null
                    val excerpt = piece.text.substring(piece.text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { it + 1 },
                        piece.text.indexOf('\n', offset + row.quote.length).let { if (it < 0) piece.text.length else it })
                    if (!used(point, excerpt, row, vocabulary)) return@mapNotNull null
                    val outcome = when {
                        arithmetic.containsMatchIn(row.reason) && !obstacle.containsMatchIn(row.quote) -> MethodOutcome.CALCULATION_SLIP
                        row.outcome == MethodOutcome.BLOCKED && (!obstacle.containsMatchIn(row.quote) || !obstacle.containsMatchIn(row.reason)) -> MethodOutcome.UNASSESSED
                        row.outcome == MethodOutcome.SUCCESS && obstacle.containsMatchIn(row.quote) -> MethodOutcome.UNASSESSED
                        else -> row.outcome
                    }
                    val (assistance, statement) = help(pieces.filter { it.eligible && (!it.relocated || it == piece) }.joinToString("\n") { it.text }, row.assistanceQuote)
                    val hint = hints[item.id to receipt.sittingFor(target)?.id]?.takeIf { assistance != Assistance.SOLUTION && assistance != Assistance.HINT }
                    val ref = MethodWorkRef(receipt.id, item.id, bound.analysisId, piece.fieldId, row.methodId, row.segmentId, piece.image,
                        dialogue.inputVersion, dialogue.inputDigest, item.inputVersion, bound.digest, transcriptDigest(piece.text), offset, row.quote, row.reason,
                        if (hint != null) "" else statement, hint?.id)
                    MethodPerformance(row.methodId, outcome, if (hint != null) Assistance.HINT else assistance,
                        AttemptBasis.WORK_SHOWN, row.quote, confirmed = false, source = ref)
                }.groupBy { it.methodId }.values.mapNotNull { it.distinct().singleOrNull() }
                if (qualified.isNotEmpty()) put(item.id, qualified)
            }
        }
    }
}
