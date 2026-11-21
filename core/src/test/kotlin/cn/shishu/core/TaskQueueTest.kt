package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class TaskQueueTest {
    private fun automatic() = Snapshot(preferences = Preferences(autoAnalysis = true, autoConsent = true))
    private fun queued(kind: TaskKind = TaskKind.ORGANIZE): Snapshot {
        val s = Snapshot().saveItem(Item(title = "本地原始题", text = "题干"))
        return TaskQueue.enqueue(s, kind, s.items.single().id, "提示请求")
    }
    @Test fun autoSaveCreatesExactlyOneJobAndDoesNotRequireConfigurationOrNetwork() {
        val before = automatic(); val s = completeIntake(before, Item(title = "本地题目"), false, false)
        assertEquals(1, s.tasks.size); assertEquals(TaskStatus.WAITING_CONFIG, s.tasks.single().status)
        assertEquals(1, s.items.size)
        val onlineConfig = TaskQueue.reconcile(s, s, { true }, false)
        assertEquals(TaskStatus.WAITING_NETWORK, onlineConfig.tasks.single().status)
        val ready = TaskQueue.reconcile(onlineConfig, onlineConfig, { true }, true)
        assertEquals(TaskStatus.QUEUED, ready.tasks.single().status)
        assertEquals(1, TaskQueue.enqueue(ready, TaskKind.ORGANIZE, ready.items.single().id).tasks.size)
    }
    @Test fun noConsentAndManualModeNeverAutoSend() {
        val s = automatic().copy(preferences = Preferences(autoAnalysis = true, autoConsent = false))
        assertTrue(TaskQueue.reconcile(s, s.saveItem(Item(title = "本地"))).tasks.isEmpty())
        assertTrue(TaskQueue.reconcile(Snapshot(), Snapshot().saveItem(Item(title = "手动"))).tasks.isEmpty())
    }
    @Test fun editingAndMediaRoleChangesInvalidateOldResultAndQueueNewVersion() {
        val empty = automatic(); val s = completeIntake(empty, Item(title = "本地题"))
        val claimed = TaskQueue.claim(s, s.tasks.single().id, "worker-a")
        val draft = TaskQueue.reconcile(claimed, Captures.begin(claimed, claimed.items.single()))
        val changed = TaskQueue.reconcile(draft, draft.saveItem(draft.items.single().copy(work = "补充作答")))
        assertEquals(1, changed.tasks.size)
        val next = TaskQueue.reconcile(changed, Captures.finish(changed, changed.items.single().id))
        assertEquals(2, next.tasks.size); assertEquals(TaskStatus.STALE, next.tasks.first().status)
        assertFalse(TaskQueue.owns(next, s.tasks.single().id, "worker-a"))
        val mediaChange = TaskQueue.reconcile(next, next.copy(links = listOf(ItemMedia(next.items.single().id, newId(), MediaRole.WORK))))
        assertEquals(3L, mediaChange.items.single().inputVersion)
    }
    @Test fun claimLeasePreventsConcurrentOrLateWriter() {
        val s = queued(); val id = s.tasks.single().id
        val claimed = TaskQueue.claim(s, id, "a")
        assertEquals(claimed, TaskQueue.claim(claimed, id, "b"))
        assertEquals(claimed, TaskQueue.checkpoint(claimed, id, "b", "wrong", TaskStage.APPLY))
        assertTrue(TaskQueue.owns(claimed, id, "a"))
    }
    @Test fun recoveryKeepsCheckpointAndStreamingIncompleteAndDoesNotReviveCancellation() {
        val s = queued(TaskKind.HINT); val id = s.tasks.single().id
        var running = TaskQueue.claim(s, id, "a")
        running = TaskQueue.partial(running, id, "a", "未完整的一段")
        val recovered = TaskQueue.recover(running)
        assertEquals(TaskStatus.INTERRUPTED, recovered.tasks.single().status)
        assertTrue(recovered.messages.last().status.contains("不完整")); assertEquals("未完整的一段", recovered.messages.last().text)
        val checkpoint = TaskQueue.checkpoint(running, id, "a", "完整阶段结果", TaskStage.RESULT_SAVED)
        assertEquals("完整阶段结果", TaskQueue.recover(checkpoint).tasks.single().artifact)
        val cancelled = TaskQueue.stop(running, id)
        assertEquals(TaskStatus.CANCELLED, TaskQueue.recover(cancelled).tasks.single().status)
        assertEquals(cancelled, TaskQueue.partial(cancelled, id, "a", "迟到文本"))
    }
    @Test fun retriesAreFiniteWithExponentialDelayAndExplicitReset() {
        var s = queued(); val id = s.tasks.single().id; var time = 1L
        repeat(3) { attempt ->
            s = TaskQueue.claim(s, id, "a", time)
            s = TaskQueue.fail(s, id, "a", "网络中断", true, time)
            assertEquals(attempt + 1, s.tasks.single().attempts)
            if (attempt < 2) {
                assertEquals(time + 30000L * (1L shl attempt), s.tasks.single().nextAttemptAt)
                assertEquals(s, TaskQueue.claim(s, id, "early", time))
                time = s.tasks.single().nextAttemptAt
            }
        }
        assertEquals(TaskStatus.FAILED, s.tasks.single().status)
        assertEquals(s, TaskQueue.claim(s, id, "again", Long.MAX_VALUE))
        val retry = TaskQueue.retry(s, id); assertEquals(0, retry.tasks.single().attempts); assertEquals(1, retry.tasks.single().generation)
    }
    @Test fun pauseIsExplicitAndShutdownOfUiIsNotATaskTransition() {
        val s = queued(); val id = s.tasks.single().id
        val paused = TaskQueue.stop(s, id, true)
        assertEquals(TaskStatus.PAUSED, TaskQueue.recover(paused).tasks.single().status)
        assertEquals(TaskStatus.QUEUED, TaskQueue.retry(paused, id).tasks.single().status)
        // Re-observing/reconciling state (the only UI attachment operation) cannot cancel a task.
        val running = TaskQueue.claim(s, id, "worker")
        assertEquals(TaskStatus.RUNNING, TaskQueue.reconcile(running, running).tasks.single().status)
    }
    @Test fun togglesAndEvidenceDeletionInvalidateInFlightContext() {
        val empty = automatic(); val s = completeIntake(empty, Item(title = "待分析"))
        val running = TaskQueue.claim(s, s.tasks.single().id, "a")
        val off = TaskQueue.reconcile(running, running.copy(preferences = running.preferences.copy(autoAnalysis = false)))
        assertEquals(TaskStatus.CANCELLED, off.tasks.single().status)
        val memoryOff = TaskQueue.reconcile(running, running.copy(preferences = running.preferences.copy(memoryEnabled = false)))
        assertFalse(TaskQueue.owns(memoryOff, s.tasks.single().id, "a"))
    }
}
