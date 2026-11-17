package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class LearningTest {
    private val item = Item(title = "导数", knowledge = listOf("导数"), createdAt = 1)
    private fun initial() = Snapshot(items = listOf(item))
    @Test fun selfReportIsNotIndependentVerificationAndNewSuccessReducesPriority() {
        val stuck = Learning.append(initial(), LearningEvent(itemId = item.id, kind = EvidenceKind.STUCK, detail = "取点不会", time = 10))
        val understood = Learning.append(stuck, LearningEvent(itemId = item.id, kind = EvidenceKind.SELF_UNDERSTOOD, detail = "看懂了", time = 20))
        assertEquals(LearningState.UNDERSTOOD, understood.learningState(item.id))
        assertTrue(understood.memories.single().text.contains("尚不能"))
        val verified = Learning.append(understood, LearningEvent(itemId = item.id, kind = EvidenceKind.INDEPENDENT_CORRECT, detail = "独立重做并核对", time = 30))
        assertEquals(LearningState.VERIFIED, verified.learningState(item.id))
        assertTrue(ReviewPlanner.choose(verified, 5, time = 100).single().priority < ReviewPlanner.choose(stuck, 5, time = 100).single().priority)
    }
    @Test fun deletedMemoryCannotRegrowFromOldEvidence() {
        val s = Learning.append(initial(), LearningEvent(itemId = item.id, kind = EvidenceKind.STUCK, detail = "卡点", time = 10))
        val erased = Learning.removeMemory(s, s.memories.single().id)
        assertTrue(Learning.relevant(erased, item.id, "导数").isEmpty())
        val updated = Learning.append(erased, LearningEvent(itemId = item.id, kind = EvidenceKind.ATTEMPT, detail = "新的尝试", time = 20))
        assertEquals(1, updated.memories.single().eventIds.size)
        assertFalse(updated.memories.single().eventIds.contains(s.events.single().id))
        assertTrue(ReviewPlanner.evidenceSummary(erased, 0).isEmpty())
    }
    @Test fun exclusionInvalidatesDependentMemoryAndDisabledMemorySendsNoProfile() {
        val s = Learning.append(initial(), LearningEvent(itemId = item.id, kind = EvidenceKind.STUCK, detail = "本次错误"))
        val excluded = Learning.excludeEvent(s, s.events.single().id)
        assertTrue(excluded.memories.isEmpty()); assertTrue(Learning.relevant(excluded, item.id, "导数").isEmpty())
        assertEquals(LearningState.UNASSESSED, excluded.learningState(item.id))
        assertFalse(ReviewPlanner.choose(excluded, 5).single().reason.contains("卡点"))
        assertTrue(Learning.relevant(s.copy(preferences = s.preferences.copy(memoryEnabled = false)), item.id, "导数").isEmpty())
        assertEquals(1, excluded.items.size)
    }
    @Test fun invalidSourcesAndPersonalityJudgmentsAreRejected() {
        val s = Learning.append(initial(), LearningEvent(itemId = item.id, kind = EvidenceKind.ATTEMPT, detail = "尝试"))
        assertThrows(IllegalArgumentException::class.java) { Learning.validateCandidate(s, Memory(itemId = item.id, text = "一次卡点", eventIds = listOf(newId()))) }
        assertThrows(IllegalArgumentException::class.java) { Learning.validateCandidate(s, s.memories.single().copy(text = "掌握率 92%")) }
        assertThrows(IllegalArgumentException::class.java) { Learning.validateCandidate(s, s.memories.single().copy(text = "懒惰")) }
    }
    @Test fun timeBudgetsDeferralAndUnverifiedVariantsAreRespected() {
        val s = Snapshot(items = (0..9).map { Item(title = "题$it", knowledge = listOf("导数"), createdAt = 1) } +
            listOf(Item(title = "暂缓", deferredUntil = 10000), Item(title = "变式", generated = true)))
        assertEquals(1, ReviewPlanner.choose(s, 5, "导数", 500).size)
        assertEquals(3, ReviewPlanner.choose(s, 15, "导数", 500).size)
        assertFalse(ReviewPlanner.choose(s, 180, time = 500).any { it.item.title in setOf("暂缓", "变式") })
        assertTrue(ReviewPlanner.choose(s, 15, "圆锥曲线", 500).isEmpty())
    }
    @Test fun anAttemptDoesNotEraseAssessmentAndUserJudgmentTakesPriority() {
        val s = Learning.append(initial(), LearningEvent(itemId = item.id, kind = EvidenceKind.STUCK, detail = "卡点", time = 10))
        val edited = s.copy(memories = s.memories.map { it.copy(text = "用户修订：本次条件读错", userEdited = true) })
        val next = Learning.append(edited, LearningEvent(itemId = item.id, kind = EvidenceKind.ATTEMPT, detail = "继续尝试", time = 20))
        assertEquals(LearningState.STUCK, next.learningState(item.id))
        assertEquals(edited.memories, next.memories)
    }
}
