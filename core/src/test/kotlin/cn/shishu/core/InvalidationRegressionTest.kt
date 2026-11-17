package cn.shishu.core

import org.junit.Assert.*
import kotlinx.serialization.encodeToString
import org.junit.Test

class InvalidationRegressionTest {
    private fun evidence(): Snapshot {
        var s = Snapshot().saveItem(Item(title = "合成题", text = "x² 求导", knowledge = listOf("导数"), collection = ItemCollection.WRONG))
        val item = s.items.single(); val topic = s.knowledgePoints.single()
        s = Learning.append(s, LearningEvent(itemId = item.id, kind = EvidenceKind.STUCK, detail = "有依据卡点", topicIds = listOf(topic.id), inputVersion = item.inputVersion))
        return TaskQueue.reconcile(s, s)
    }
    @Test fun correctedInputInvalidatesOldTopicAndItemReviewEvidenceTogether() {
        val s = evidence(); val edited = TaskQueue.reconcile(s, s.saveItem(s.items.single().copy(work = "用户修订过程")))
        assertEquals(LearningState.UNASSESSED, edited.learningState(edited.items.single().id))
        assertEquals(TopicState.INSUFFICIENT, Assessments.topic(edited, edited.knowledgePoints.single().id).state)
        assertTrue(ReviewPlanner.evidenceSummary(edited, 0).isEmpty())
        assertTrue(Learning.relevant(edited, edited.items.single().id, "导数").isEmpty())
        assertFalse(edited.knowledgeLinks.any { it.role == LinkRole.EVALUATED })
    }
    @Test fun removingEvidenceClearsEvaluatedRoleButKeepsInvolvedKnowledge() {
        val s = evidence(); assertTrue(s.knowledgeLinks.any { it.role == LinkRole.EVALUATED })
        val excluded = TaskQueue.reconcile(s, Learning.excludeEvent(s, s.events.single().id))
        assertFalse(excluded.knowledgeLinks.any { it.role == LinkRole.EVALUATED })
        assertTrue(excluded.knowledgeLinks.any { it.role == LinkRole.INVOLVED })
    }
    @Test fun duplicateQuestionUploadsDoNotCreateIndependentSamples() {
        var s = evidence(); val original = s.items.single(); val topic = s.knowledgePoints.single()
        val duplicate = Item(title = "再次上传同题", text = original.text, knowledge = listOf(topic.name)); s = s.saveItem(duplicate)
        s = Learning.append(s, LearningEvent(itemId = duplicate.id, kind = EvidenceKind.STUCK, detail = "同题重复", topicIds = listOf(topic.id)))
        assertEquals(1, Assessments.topic(s, topic.id).sampleCount)
    }
    @Test fun sameDaySuccessIsInsufficientForRepeatedIndependentVerification() {
        var s = evidence(); val topic = s.knowledgePoints.single()
        repeat(2) { n ->
            val item = Item(title = "新题$n", text = "不同题$n", knowledge = listOf(topic.name)); s = s.saveItem(item)
            s = Learning.append(s, LearningEvent(itemId = item.id, kind = EvidenceKind.INDEPENDENT_CORRECT, detail = "独立", topicIds = listOf(topic.id), time = now() + n))
        }
        assertEquals(TopicState.IMPROVING, Assessments.topic(s, topic.id).state)
    }
    @Test fun anEditedSourceInvalidatesQueuedGlobalSummary() {
        var s = evidence(); s = TaskQueue.enqueue(s, TaskKind.SUMMARY, request = "0,24,9999999999999")
        val id = s.tasks.single().id; s = TaskQueue.claim(s, id, "lease")
        val next = TaskQueue.reconcile(s, s.saveItem(s.items.single().copy(work = "新的输入")))
        assertEquals(TaskStatus.STALE, next.tasks.single().status)
        assertFalse(TaskQueue.owns(next, id, "lease"))
    }
    @Test fun disablingAutoDoesNotCancelExplicitTutoring() {
        val s = evidence().let { it.copy(preferences = it.preferences.copy(autoAnalysis = true, autoConsent = true)) }
        val queued = TaskQueue.enqueue(s, TaskKind.HINT, s.items.single().id, "提示")
        val next = TaskQueue.reconcile(queued, queued.copy(preferences = queued.preferences.copy(autoAnalysis = false)))
        assertEquals(TaskStatus.QUEUED, next.tasks.single().status)
    }
    @Test fun completedSummaryIsMarkedInvalidWhenItsEvidenceInputChanges() {
        var s = evidence(); s = TaskQueue.enqueue(s, TaskKind.SUMMARY, request = "0,24,9999999999999")
        val t = s.tasks.single(); s = TaskQueue.claim(s, t.id, "request")
        s = TaskResults.saveStage(s, t.id, "request", codec.encodeToString(SavedAnswer("曾有卡点", listOf(s.items.single().id))), TaskStage.APPLY)
        s = TaskResults.finish(TaskQueue.claim(s, t.id, "apply"), t.id, "apply")
        assertEquals("完成", s.messages.last().status)
        val next = TaskQueue.reconcile(s, s.saveItem(s.items.single().copy(work = "更正过程")))
        assertTrue(next.messages.last().status.contains("失效"))
    }

    @Test fun repeatedOriginalImageWithDifferentOcrStillCountsOnce() {
        var s = evidence(); val topic = s.knowledgePoints.single(); val original = s.items.single()
        val other = Item(title = "同图再次识别", text = "略有不同的OCR文字", knowledge = listOf(topic.name))
        s = s.saveItem(other)
        val media = (1..2).map { Media(file = "${newId()}.jpg", sha256 = "a".repeat(64), size = 3, mime = "image/jpeg") }
        s = s.copy(media = media, links = listOf(ItemMedia(original.id, media[0].id), ItemMedia(other.id, media[1].id)))
        s = Learning.append(s, LearningEvent(itemId = other.id, kind = EvidenceKind.STUCK, detail = "同图重复", topicIds = listOf(topic.id)))
        assertEquals(1, Assessments.topic(s, topic.id).sampleCount)
    }

}
