package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class CaptureTest {
    private fun auto() = Snapshot(preferences = Preferences(autoAnalysis = true, autoConsent = true))
    private fun step(s: Snapshot, change: (Snapshot) -> Snapshot) = TaskQueue.reconcile(s, change(s))
    private fun image(s: Snapshot, id: String): Snapshot {
        val reserved = step(s) { Captures.reserve(it, id, listOf("content://synthetic/image")) }
        val p = reserved.pendingImages.last()
        val original = Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 1, mime = "image/png")
        val copied = step(reserved) { Captures.copied(it, p.id, original) }
        val derived = original.copy(id = newId(), file = "${newId()}.png", sourceId = original.id, crop = CropSpec())
        return step(copied) { Captures.confirmImage(it, p.id, derived, CropSpec(), false) }
    }
    @Test fun threeImportsAndEditsStayOfflineUntilOneFinalBusinessExit() {
        val item = Item(title = "草稿")
        var s = step(auto()) { Captures.begin(it, item) }
        repeat(3) { n -> s = image(s, item.id); s = step(s) { it.saveItem(it.item(item.id).copy(work = "第${n}次补充")) }; assertTrue(s.tasks.isEmpty()) }
        val finalVersion = s.item(item.id).inputVersion
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(1, s.tasks.size); assertEquals(finalVersion, s.tasks.single().inputVersion)
        repeat(3) { s = step(s) { Captures.finish(it, item.id) } }
        assertEquals(1, s.tasks.size); assertEquals(3, ImageInputs.selected(s, item.id).size)
    }
    @Test fun lifecycleAndConfigurationEventsCannotFinishDraft() {
        val item = Item(title = "模拟生命周期")
        var s = step(auto()) { Captures.begin(it, item) }
        s = image(s, item.id)
        // Host domain simulation, not Android lifecycle instrumentation.
        listOf("相册", "相机", "锁屏", "旋转", "权限弹窗", "回桌面", "进程恢复").forEach {
            s = TaskQueue.recover(RecordCodec.decode(RecordCodec.encode(s)))
            s = TaskQueue.reconcile(s, s, { true }, true)
            assertTrue(Captures.blocked(s, item.id)); assertTrue(s.tasks.isEmpty()); assertEquals(1, s.links.size)
        }
    }
    @Test fun manualQueueClaimAndRetryShareTheDraftGate() {
        val item = Item(title = "旧题")
        var s = TaskQueue.enqueue(Snapshot().saveItem(item), TaskKind.HINT, item.id, "提示")
        val task = s.tasks.single()
        s = step(s) { Captures.begin(it, it.item(item.id)) }
        assertEquals(TaskStatus.WAITING_CAPTURE, s.tasks.single().status)
        assertThrows(IllegalArgumentException::class.java) { TaskQueue.enqueue(s, TaskKind.ORGANIZE, item.id) }
        assertEquals(s, TaskQueue.claim(s, task.id, "lease")); assertFalse(TaskQueue.owns(s, task.id, "lease"))
        val paused = TaskQueue.stop(s, task.id, true)
        assertThrows(IllegalArgumentException::class.java) { TaskQueue.retry(paused, task.id) }
    }
    @Test fun finishingWaitsForLastAsyncSaveAndCropConfirmation() {
        val item = Item(title = "最后一张")
        var s = step(auto()) { Captures.begin(it, item) }
        s = step(s) { Captures.reserve(it, item.id, listOf("content://last")) }
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(CaptureState.FINISHING, s.captures.single().state); assertTrue(s.tasks.isEmpty())
        val original = Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 1, mime = "image/png")
        s = step(s) { Captures.copied(it, it.pendingImages.single().id, original) }; assertTrue(s.tasks.isEmpty())
        s = step(s) { Captures.confirmImage(it, it.pendingImages.single().id, original.copy(id = newId(), file = "${newId()}.png", sourceId = original.id, crop = CropSpec()), CropSpec(), false) }
        assertEquals(CaptureState.CLOSED, s.captures.single().state); assertEquals(1, s.tasks.size); assertEquals(1, s.links.size)
    }
    @Test fun reopeningFinishingDraftRevokesExitIntent() {
        val item = Item(title = "回来继续")
        var s = step(auto()) { Captures.begin(it, item) }
        s = step(s) { Captures.reserve(it, item.id, listOf("content://pending")) }
        s = step(s) { Captures.finish(it, item.id) }
        s = step(s) { Captures.begin(it, it.item(item.id)) }
        s = step(s) { Captures.discardPending(it, it.pendingImages.single().id) }
        assertTrue(s.tasks.isEmpty()); assertEquals(CaptureState.OPEN, s.captures.single().state)
    }
    @Test fun noChangeDoesNotBumpVersionOrDuplicateCompletedAnalysis() {
        val base = auto().saveItem(Item(title = "已存在")); val id = base.items.single().id
        var s = TaskQueue.enqueue(base, TaskKind.ORGANIZE, id)
        s = TaskQueue.update(s, s.tasks.single().copy(status = TaskStatus.COMPLETED))
        s = step(s) { Captures.begin(it, it.item(id)) }; s = step(s) { it.saveItem(it.item(id)) }; s = step(s) { Captures.finish(it, id) }
        assertEquals(1L, s.item(id).inputVersion); assertEquals(1, s.tasks.size); assertEquals(TaskStatus.COMPLETED, s.tasks.single().status)
    }
    @Test fun editingWithoutChangeResumesPriorTaskRatherThanMarkingItStale() {
        val item = Item(title = "未改动")
        var s = TaskQueue.enqueue(Snapshot().saveItem(item), TaskKind.HINT, item.id, "提示")
        s = TaskQueue.claim(s, s.tasks.single().id, "old")
        s = step(s) { Captures.begin(it, it.item(item.id)) }
        assertFalse(TaskQueue.owns(s, s.tasks.single().id, "old"))
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(TaskStatus.INTERRUPTED, s.tasks.single().status); assertEquals(1, s.tasks.size)
        s = TaskQueue.claim(s, s.tasks.single().id, "new"); assertTrue(TaskQueue.owns(s, s.tasks.single().id, "new"))
    }
    @Test fun lateResponseAfterAppendCannotOverwriteNewVersion() {
        val item = Item(title = "追加前", text = "完整原题干")
        var s = TaskQueue.enqueue(auto().saveItem(item), TaskKind.ORGANIZE, item.id)
        s = TaskQueue.claim(s, s.tasks.single().id, "old")
        val old = s.tasks.single()
        s = step(s) { Captures.begin(it, it.item(item.id)) }; s = image(s, item.id)
        assertEquals(TaskStatus.STALE, s.tasks.first().status)
        assertEquals(s, TaskQueue.checkpoint(s, old.id, "old", "旧结果", TaskStage.APPLY))
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(2, s.tasks.size); assertTrue(ImageInputs.fullText(s, item.id).contains("完整原题干"))
    }
    @Test fun finishRespectsConsentConfigurationAndNetwork() {
        val item = Item(title = "离线草稿")
        var s = step(Snapshot()) { Captures.begin(it, item) }; s = step(s) { Captures.finish(it, item.id) }; assertTrue(s.tasks.isEmpty())
        s = step(auto()) { Captures.begin(it, item) }
        s = TaskQueue.reconcile(s, Captures.finish(s, item.id), { false }, false)
        assertEquals(TaskStatus.WAITING_CONFIG, s.tasks.single().status)
        s = TaskQueue.reconcile(s, s, { true }, false); assertEquals(TaskStatus.WAITING_NETWORK, s.tasks.single().status)
        s = TaskQueue.reconcile(s, s, { true }, true); assertEquals(1, s.tasks.size)
    }
    @Test fun replacingAutomaticEvidenceKeepsManualHistoryAndOnlyCurrentVersionCounts() {
        var s = Snapshot().saveItem(Item(title = "例题", text = "求导", work = "x平方导数为x", collection = ItemCollection.WRONG, knowledge = listOf("导数")))
        val id = s.items.single().id; val topic = s.knowledgePoints.single().id
        s = Learning.append(s, LearningEvent(itemId = id, kind = EvidenceKind.ATTEMPT, detail = "人工历史", topicIds = listOf(topic)))
        fun analyze(state: Snapshot): Snapshot {
            var next = TaskQueue.enqueue(state, TaskKind.ORGANIZE, id); val t = next.tasks.last()
            next = TaskQueue.claim(next, t.id, "lease")
            val p = AnalysisProposal(listOf(OrganizedItem("题", "求导", knowledge = listOf("导数"))), errors = listOf(ErrorCandidate("导数", ErrorCategory.CALCULATION, "x平方导数为x", "合成错误", confidence = Confidence.SUPPORTED)), confidence = Confidence.SUPPORTED)
            next = TaskQueue.checkpoint(next, t.id, "lease", codec.encodeToString(p), TaskStage.APPLY)
            return AnalysisPipeline.apply(next, t.id, "lease", confirmed=true) // Explicit confirmation is required for a concrete error attribution.
        }
        s = analyze(s); assertEquals(1, s.evidenceEvents().count { it.origin == EvidenceOrigin.AI_INFERENCE })
        s = step(s) { Captures.begin(it, it.item(id)) }; s = image(s, id)
        assertEquals(0, s.evidenceEvents().count { it.origin == EvidenceOrigin.AI_INFERENCE })
        s = step(s) { Captures.finish(it, id) }; s = analyze(s)
        assertEquals(1, s.evidenceEvents().count { it.origin == EvidenceOrigin.AI_INFERENCE }); assertEquals(1, s.events.count { it.detail == "人工历史" })
        assertEquals(2, s.analyses.size); assertEquals(1, Assessments.topic(s, topic).sampleCount)
    }
    @Test fun globalToolsDoNotExportUnfinishedDrafts() {
        val item = Item(title = "私有草稿关键字", text = "草稿正文")
        val s = Captures.begin(Snapshot(), item)
        val tools = ToolExecutor { s }
        assertEquals("[]", tools.execute(ToolCall("one", "search_items", "{\"query\":\"私有草稿\"}")))
        assertThrows(IllegalArgumentException::class.java) { tools.execute(ToolCall("two", "get_item", "{\"id\":\"${item.id}\"}")) }
    }
    @Test fun reverseCropConfirmationStillPreservesOriginalSelectionOrder() {
        val item = Item(title = "三张顺序")
        var s = step(auto()) { Captures.begin(it, item) }
        s = step(s) { Captures.reserve(it, item.id, listOf("content://one", "content://two", "content://three")) }
        val pending = s.pendingImages
        val ids = pending.map { p ->
            val original = Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 1, mime = "image/png")
            s = step(s) { Captures.copied(it, p.id, original) }; original.id
        }
        for (p in pending.reversed()) {
            val original = s.media.first { it.id == s.pendingImages.first { pending -> pending.id == p.id }.originalMediaId }
            s = step(s) { Captures.confirmImage(it, p.id, original.copy(id = newId(), file = "${newId()}.png", sourceId = original.id, crop = CropSpec()), CropSpec(), false) }
        }
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(ids, ImageInputs.sources(s, item.id).map { it.mediaId })
    }
    @Test fun identicalRecropDoesNotInventAnInputChangeOrDuplicateTask() {
        val item = Item(title = "相同选区")
        var s = step(auto()) { Captures.begin(it, item) }; s = image(s, item.id)
        s = step(s) { Captures.finish(it, item.id) }; val version = s.item(item.id).inputVersion
        s = step(s) { Captures.begin(it, it.item(item.id)) }; val link = s.links.single()
        s = step(s) { Captures.recrop(it, item.id, link.mediaId) }
        val current = s.media.first { it.id == link.effectiveMediaId }
        s = step(s) { Captures.confirmImage(it, it.pendingImages.single().id, current.copy(id = newId(), file = "${newId()}.png"), CropSpec(), false) }
        s = step(s) { Captures.finish(it, item.id) }
        assertEquals(version, s.item(item.id).inputVersion); assertEquals(1, s.tasks.size); assertEquals(link, s.links.single())
    }
}
