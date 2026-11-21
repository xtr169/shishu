package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class AnalysisAssessmentTest {
    private fun initial(collection: ItemCollection = ItemCollection.WRONG, work: String = ""): Snapshot = Snapshot(knowledgePoints=listOf(KnowledgePoint(name="函数零点",aliases=listOf("零点")))).saveItem(
        Item(title = "合成测试题", text = "求导", work = work, collection = collection, knowledge = listOf("导数", "函数零点")))
    private fun proposal(errors: List<ErrorCandidate> = emptyList(), extracted: String = "", confidence: Confidence = Confidence.SUPPORTED) = AnalysisProposal(
        listOf(OrganizedItem("识别标题", "模型识别题干", knowledge = listOf("导数"))), extractedWork = extracted, errors = errors, confidence = confidence)
    private fun apply(s: Snapshot, p: AnalysisProposal, confirm: Boolean = false): Snapshot {
        val queued = TaskQueue.enqueue(s, TaskKind.ORGANIZE, s.items.first().id)
        val task = queued.tasks.last(); val lease = newId()
        val claimed = TaskQueue.claim(queued, task.id, lease)
        val staged = TaskQueue.checkpoint(claimed, task.id, lease, codec.encodeToString(p), TaskStage.APPLY)
        val result = AnalysisPipeline.apply(staged, task.id, lease, confirmed=confirm)
        return if (confirm && result.tasks.last().status == TaskStatus.NEEDS_CONFIRMATION) AnalysisPipeline.confirm(result, task.id) else result
    }
    private fun error(source: QuoteSource = QuoteSource.STUDENT_WORK, quote: String = "x² 的导数是 x") = ErrorCandidate(
        "导数", ErrorCategory.CALCULATION, quote, "幂函数求导系数遗漏，AI推断计算步骤有误", source, Confidence.SUPPORTED)
    @Test fun pureProblemCannotBecomeSpecificWeaknessEvenIfModelInventsAnError() {
        val s = apply(initial(), proposal(listOf(error())))
        assertEquals(2, s.knowledgePoints.size); assertTrue(s.events.isEmpty()); assertTrue(s.analyses.single().errors.isEmpty())
        assertTrue(s.analyses.single().pendingReason.contains("待补充"))
        assertTrue(Assessments.all(s).all { it.state == TopicState.INSUFFICIENT })
        assertEquals("求导", s.items.single().text)
    }
    @Test fun validStudentQuoteAffectsOnlyTheNamedKnowledge() {
        val s = apply(initial(work = "我写：x² 的导数是 x"), proposal(listOf(error())), confirm=true)
        assertEquals(1, s.events.size); assertEquals(EvidenceOrigin.AI_INFERENCE, s.events.single().origin)
        val topic = Knowledge.resolve(s.knowledgePoints, "导数")!!
        assertEquals(TopicState.CONSOLIDATE, Assessments.topic(s, topic.id).state)
        assertEquals(TopicState.INSUFFICIENT, Assessments.topic(s, Knowledge.resolve(s.knowledgePoints, "零点")!!.id).state)
        Validation.snapshot(s)
    }
    @Test fun classroomNeverAddsNegativeEvidenceEvenWithStudentWork() {
        val base = initial(ItemCollection.NOTE, "x² 的导数是 x")
        val note = base.items.single().copy(source = "课堂", reason = "课堂重点")
        val s = apply(base.saveItem(note), proposal(listOf(error())), confirm = true)
        assertTrue(s.events.isEmpty()); assertTrue(s.analyses.single().errors.isEmpty())
        assertEquals(ItemCollection.NOTE, s.item(note.id).collection)
        assertTrue(s.methodAttempts.isEmpty()); assertEquals(LearningState.UNASSESSED, s.learningState(note.id))
    }
    @Test fun noteExamplesStayNotesAndInventedPageErrorsAreNotOfferedForReview() {
        val note = Captures.newItem(Preferences(importCollection = ItemCollection.NOTE)).copy(title = "课堂例题", reason = "课堂重点")
        val pending = apply(Snapshot().saveItem(note), proposal(listOf(error())).copy(items = listOf(
            OrganizedItem("例一", "比较大小"), OrganizedItem("例二", "化简式子"))))
        val task = pending.tasks.single()
        assertEquals(TaskStatus.NEEDS_CONFIRMATION, task.status); assertEquals(listOf(note.id), pending.items.map { it.id })
        val dialogue = Dialogues.open(pending, note.id, taskId = task.id).dialogues.single()
        assertEquals(2, dialogue.targets.size); assertFalse(dialogue.fields.any { it.kind == ReviewKind.ERROR })
        val confirmed = AnalysisPipeline.confirm(pending, task.id)
        assertTrue(confirmed.item(note.id).archived)
        val children = confirmed.search(SearchFilter(collection = ItemCollection.NOTE))
        assertEquals(2, children.size); assertTrue(children.all { it.kind == ItemKind.NOTE && it.reason == "课堂重点" && it.sourceIds == listOf(note.id) })
        assertTrue(confirmed.analyses.all { it.errors.isEmpty() }); assertTrue(confirmed.events.isEmpty()); assertTrue(confirmed.methodAttempts.isEmpty())
    }
    @Test fun teacherCorrectionCannotBeStudentOriginalError() {
        var s = initial().let { it.copy(items = it.items.map { i -> i.copy(annotation = "x² 的导数是 x") }) }
        s = apply(s, proposal(listOf(error(QuoteSource.TEACHER_ANNOTATION))))
        assertTrue(s.events.isEmpty())
    }
    @Test fun imageExtractedEvidenceNeedsExplicitConfirmation() {
        val original = Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 1, mime = "image/png")
        val base = initial().let { it.copy(media = listOf(original), links = listOf(ItemMedia(it.items.single().id, original.id,
            effectiveMediaId = original.id, choice = ImageChoice.WHOLE))) }
        val p = proposal(listOf(error(QuoteSource.EXTRACTED_WORK)), "x² 的导数是 x").copy(segments = listOf(
            ImageSegment(mediaId = original.id, role = MediaRole.WORK, author = ImageAuthor.STUDENT, text = "x² 的导数是 x",
                problemIndex = 0, attribution = "明确标注学生原始作答", confidence = Confidence.SUPPORTED)))
        val pending = apply(base, p)
        assertEquals(TaskStatus.NEEDS_CONFIRMATION, pending.tasks.single().status); assertTrue(pending.events.isEmpty())
        val confirmed = AnalysisPipeline.confirm(pending, pending.tasks.single().id)
        assertEquals(1, confirmed.events.size); assertEquals(Confidence.CONFIRMED, confirmed.analyses.single().confidence)
    }
    @Test fun lowConfidenceAndMultipleProblemsStayPreviewOnly() {
        val s = apply(initial(), proposal(confidence = Confidence.PENDING).copy(items = listOf(OrganizedItem("甲", "第一题"), OrganizedItem("乙", "第二题"))))
        assertEquals(1, s.items.size); assertEquals(TaskStatus.NEEDS_CONFIRMATION, s.tasks.single().status)
        val confirmed = AnalysisPipeline.confirm(s, s.tasks.single().id)
        assertEquals(3, confirmed.items.size); assertTrue(confirmed.items.first().archived); assertTrue(confirmed.events.isEmpty())
    }
    @Test fun staleDeletedOrCancelledTaskCannotCommitAnalysis() {
        val base = initial(work = "x² 的导数是 x")
        var s = TaskQueue.enqueue(base, TaskKind.ORGANIZE, base.items.single().id)
        val t = s.tasks.single(); s = TaskQueue.claim(s, t.id, "lease")
        s = TaskQueue.checkpoint(s, t.id, "lease", codec.encodeToString(proposal(listOf(error()))), TaskStage.APPLY)
        val edited = s.saveItem(s.items.single().copy(work = "修正后的过程"))
        assertEquals(edited, AnalysisPipeline.apply(edited, t.id, "lease"))
        val deleted = s.deleteItem(t.itemId!!); assertEquals(deleted, AnalysisPipeline.apply(deleted, t.id, "lease"))
        val cancelled = TaskQueue.stop(s, t.id); assertEquals(cancelled, AnalysisPipeline.apply(cancelled, t.id, "lease"))
    }
    @Test fun retriesDoNotDuplicateEvidenceAndDismissalCannotRegrowIt() {
        val s = apply(initial(work = "x² 的导数是 x"), proposal(listOf(error())))
        val id = s.tasks.single().id
        assertEquals(s, AnalysisPipeline.apply(s, id, "old-lease"))
        val dismissed = AnalysisPipeline.dismiss(s, s.analyses.single().id, "用户核对：归因错误")
        assertTrue(Assessments.all(dismissed).all { it.state == TopicState.INSUFFICIENT })
        assertTrue(dismissed.analyses.single().userEdited)
        assertEquals(dismissed, AnalysisPipeline.apply(dismissed, id, "old-lease"))
    }
    @Test fun repeatedSameItemHasOneIndependentSampleAndUnderstoodDoesNotMaster() {
        var s = initial(); val i = s.items.single(); val topic = Knowledge.resolve(s.knowledgePoints, "导数")!!
        repeat(4) { n -> s = Learning.append(s, LearningEvent(itemId = i.id, kind = EvidenceKind.STUCK, detail = "卡点", topicIds = listOf(topic.id), time = n.toLong())) }
        s = Learning.append(s, LearningEvent(itemId = i.id, kind = EvidenceKind.SELF_UNDERSTOOD, detail = "看懂了", topicIds = listOf(topic.id), time = 10))
        val assessment = Assessments.topic(s, topic.id)
        assertEquals(1, assessment.sampleCount); assertEquals(TopicState.CONSOLIDATE, assessment.state); assertEquals(0, assessment.independentCount)
    }
    @Test fun independentWorkAcrossItemsAndDatesImprovesOldJudgmentWithProvenance() {
        var s = initial(); val topic = Knowledge.resolve(s.knowledgePoints, "导数")!!; val i = s.items.single()
        s = Learning.append(s, LearningEvent(itemId = i.id, kind = EvidenceKind.STUCK, detail = "卡点", topicIds = listOf(topic.id), time = 1))
        repeat(2) { n ->
            val other = Item(title = "不同题$n", knowledge = listOf("导数")); s = s.saveItem(other)
            s = Learning.append(s, LearningEvent(itemId = other.id, kind = EvidenceKind.INDEPENDENT_CORRECT, detail = "自述独立", topicIds = listOf(topic.id), time = (n + 1) * 86_400_000L))
            if (n == 0) assertEquals(TopicState.IMPROVING, Assessments.topic(s, topic.id).state)
        }
        val a = Assessments.topic(s, topic.id)
        assertEquals(TopicState.REPEATEDLY_VERIFIED, a.state); assertEquals(3, a.sampleCount); assertTrue(a.reason.contains("未经模型阅卷"))
        assertTrue(a.recentChange.contains("降低"))
    }
    @Test fun hintsCannotCountAsIndependentSuccess() {
        var s = initial(); val topic = s.knowledgePoints.first(); val item = s.items.single()
        s = Learning.append(s, LearningEvent(itemId = item.id, kind = EvidenceKind.INDEPENDENT_CORRECT, detail = "看提示后做对", hintLevel = 1, topicIds = listOf(topic.id)))
        assertEquals(TopicState.INSUFFICIENT, Assessments.topic(s, topic.id).state)
    }
    @Test fun exclusionsDeletionsDisablingAndCorrectionChangeAssessmentAndReview() {
        var s = initial(work = "x² 的导数是 x"); val second = Item(title = "另一道导数", knowledge = listOf("导数"), createdAt = now())
        s = s.saveItem(second)
        s = apply(s, proposal(listOf(error())), confirm=true)
        val topic = Knowledge.resolve(s.knowledgePoints, "导数")!!; val event = s.events.single()
        assertTrue(ReviewPlanner.choose(s, 180).any { it.item.id == second.id && it.reason.contains("关联知识") })
        val excluded = Learning.excludeEvent(s, event.id)
        assertEquals(TopicState.INSUFFICIENT, Assessments.topic(excluded, topic.id).state)
        assertFalse(ReviewPlanner.choose(excluded, 180).any { it.reason.contains("关联知识") })
        val deleted = Assessments.removeEvent(s, event.id); assertTrue(deleted.events.isEmpty()); assertEquals(TopicState.INSUFFICIENT, Assessments.topic(deleted, topic.id).state)
        val disabled = s.copy(preferences = s.preferences.copy(memoryEnabled = false))
        assertTrue(Assessments.all(disabled).isEmpty()); assertFalse(ReviewPlanner.choose(disabled, 180).any { it.reason.contains("关联知识") })
        val corrected = Assessments.reviseEvent(s, event.id, listOf(topic.id), EvidenceKind.INDEPENDENT_CORRECT, "用户已独立重做")
        assertEquals(TopicState.IMPROVING, Assessments.topic(corrected, topic.id).state)
        val removed = s.deleteItem(event.itemId); assertEquals(TopicState.INSUFFICIENT, Assessments.topic(removed, topic.id).state)
    }
}
