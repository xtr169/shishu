package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class TaskResultsTest {
    private fun running(kind: TaskKind = TaskKind.HINT): Snapshot {
        val s = Snapshot().saveItem(Item(title = "合成题", text = "合成题干"))
        val queued = TaskQueue.enqueue(s, kind, s.items.single().id, "提示")
        return TaskQueue.claim(queued, queued.tasks.single().id, "worker")
    }
    @Test fun completedNetworkPhaseCanFinishOfflineAfterProcessRecoveryWithoutAnotherAttempt() {
        val s = running(); val id = s.tasks.single().id
        val saved = TaskResults.saveStage(s, id, "worker", codec.encodeToString(SavedAnswer("小提示", listOf(s.items.single().id))), TaskStage.APPLY)
        val recovered = TaskQueue.reconcile(saved, TaskQueue.recover(saved), { false }, false)
        assertEquals(TaskStatus.QUEUED, recovered.tasks.single().status)
        val claimed = TaskQueue.claim(recovered, id, "new-worker")
        assertEquals(0, claimed.tasks.single().attempts)
        val done = TaskResults.finish(claimed, id, "new-worker")
        assertEquals("完成", done.messages.last().status); assertEquals("小提示", done.messages.last().text)
        assertEquals(TaskStatus.COMPLETED, done.tasks.single().status)
        assertEquals(done, TaskResults.finish(done, id, "new-worker"))
    }
    @Test fun variantGenerationIsReusedWhenCheckProviderIsNotConfigured() {
        val s = running(TaskKind.VARIANT); val id = s.tasks.single().id
        val artifact = codec.encodeToString(Variant("变式", "合成题", "目标", "答案"))
        val saved = TaskResults.saveStage(s, id, "worker", artifact, TaskStage.CHECK)
        val waiting = TaskQueue.reconcile(saved, saved, { it != TaskKind.CHECK })
        assertEquals(TaskStatus.WAITING_CONFIG, waiting.tasks.single().status); assertEquals(artifact, waiting.tasks.single().artifact)
        val ready = TaskQueue.reconcile(waiting, waiting)
        val check = TaskQueue.claim(ready, id, "check")
        val checked = TaskResults.saveStage(check, id, "check", "仍需人工核验", TaskStage.APPLY, true)
        val done = TaskResults.finish(TaskQueue.claim(checked, id, "apply"), id, "apply")
        assertEquals(artifact, done.tasks.single().artifact); assertEquals("仍需人工核验", done.tasks.single().checkArtifact)
    }
    @Test fun cancelAndEditAfterNetworkCompletionPreventCommitOfSavedAnswer() {
        val s = running(); val id = s.tasks.single().id
        val saved = TaskResults.saveStage(s, id, "worker", codec.encodeToString(SavedAnswer("旧回复")), TaskStage.APPLY)
        val claimed = TaskQueue.claim(saved, id, "apply")
        val cancelled = TaskQueue.stop(claimed, id)
        assertEquals(cancelled, TaskResults.finish(cancelled, id, "apply"))
        val edited = claimed.saveItem(claimed.items.single().copy(text = "新题干"))
        assertEquals(edited, TaskResults.finish(edited, id, "apply"))
        assertFalse(edited.messages.any { it.status == "完成" && it.text == "旧回复" })
    }
    @Test fun staleMemoryEpochPreventsSummaryResurrectionEvenIfResponseWasSaved() {
        val s = running(TaskKind.SUMMARY); val id = s.tasks.single().id
        val saved = TaskResults.saveStage(s, id, "worker", codec.encodeToString(SavedAnswer("旧画像总结")), TaskStage.APPLY)
        val claimed = TaskQueue.claim(saved, id, "apply")
        val invalidated = claimed.copy(preferences = claimed.preferences.copy(contextEpoch = now()))
        assertEquals(invalidated, TaskResults.finish(invalidated, id, "apply"))
        assertTrue(invalidated.messages.last().status.contains("不完整"))
    }
    private fun finishedVariant(): Snapshot {
        val s = running(TaskKind.VARIANT); val id = s.tasks.single().id
        val artifact = codec.encodeToString(Variant("变式", "合成练习", "训练目标", "参考答案"))
        val generated = TaskResults.saveStage(s, id, "worker", artifact, TaskStage.CHECK)
        val check = TaskQueue.claim(generated, id, "check")
        val checked = TaskResults.saveStage(check, id, "check", "仍需人工核验", TaskStage.APPLY, true)
        return TaskResults.finish(TaskQueue.claim(checked, id, "apply"), id, "apply")
    }
    @Test fun recoveredVariantIsSavedOnceAndRetainsSourceAndReview() {
        val recovered = RecordCodec.decode(RecordCodec.encode(finishedVariant()))
        val id = recovered.tasks.single().id
        val saved = TaskResults.saveVariant(recovered, id)
        assertEquals(saved, TaskResults.saveVariant(saved, id))
        val generated = saved.item(TaskResults.variantItemId(id))
        assertEquals("参考答案", generated.answer); assertEquals("仍需人工核验", generated.checkReport)
        assertEquals(listOf(recovered.items.single().id), generated.sourceIds)
        assertTrue(generated.generated); assertTrue(saved.tasks.single().artifact.isEmpty())
        Validation.snapshot(saved)
    }
    @Test fun completedVariantFromOldInputCannotBecomeANewCurrentExercise() {
        val done = finishedVariant(); val id = done.tasks.single().id
        val edited = done.saveItem(done.items.single().copy(text = "用户更正题干"))
        assertThrows(IllegalArgumentException::class.java) { TaskResults.saveVariant(edited, id) }
    }

}
