package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString

/** All fixtures are synthetic. tx mirrors Repository's atomic reconcile/validate boundary. */
class ReviewDialogueTest {
    companion object {
        fun tx(s: Snapshot, change: (Snapshot) -> Snapshot): Snapshot = TaskQueue.reconcile(s, change(s)).also(Validation::snapshot)
        fun fixture(low: Boolean = true, image: Boolean = false, multi: Boolean = false): Snapshot {
            val item = Item(title = "合成核对", text = "x²+1", work = if (image) "" else "x²+1=0", collection = ItemCollection.WRONG)
            val media = Media(file = "${newId()}.png", sha256 = "a".repeat(64), size = 3, mime = "image/png")
            val segment = ImageSegment(mediaId = media.id, text = "x²+1=0", role = MediaRole.WORK, author = ImageAuthor.STUDENT,
                problemIndex = 0, attribution = "用户指出这是自己的过程", confidence = if (low) Confidence.PENDING else Confidence.SUPPORTED)
            val p = AnalysisProposal(items = List(if (multi) 2 else 1) { OrganizedItem("第${it+1}题", "x²+1", knowledge = listOf("函数零点")) },
                confidence = if (low) Confidence.PENDING else Confidence.SUPPORTED,
                segments = if (image) listOf(segment) else emptyList(), errors = List(2) { ErrorCandidate("函数零点", ErrorCategory.REASONING,
                    "x²+1=0", "合成错因$it", source = if (image) QuoteSource.EXTRACTED_WORK else QuoteSource.STUDENT_WORK,
                    confidence = if (low) Confidence.PENDING else Confidence.SUPPORTED, segmentIds = if (image) listOf(segment.id) else emptyList(), problemIndex = 0) })
            var s = Snapshot(items = listOf(item), media = if (image) listOf(media) else emptyList(),
                links = if (image) listOf(ItemMedia(item.id, media.id, effectiveMediaId = media.id, choice = ImageChoice.WHOLE)) else emptyList())
            if (image) s = Knowledge.sync(s.copy(items = listOf(item.copy(knowledge = listOf("函数零点"), aiKnowledge = listOf("函数零点")))), item.id)
            s = TaskQueue.enqueue(s, TaskKind.ORGANIZE, item.id)
            val id = s.tasks.single().id
            s = TaskQueue.claim(s, id, "source-lease")
            s = TaskResults.saveStage(s, id, "source-lease", codec.encodeToString(p), TaskStage.APPLY)
            s = TaskQueue.claim(s, id, "apply-lease")
            // Existing evidence scenarios explicitly confirm the synthetic analysis; new low-confidence flows stay pending.
            s = if(!low && !image && !multi) AnalysisPipeline.apply(s,id,"apply-lease",confirmed=true) else TaskResults.finish(s, id, "apply-lease")
            if (image) s.knowledgeProposals.singleOrNull { it.state == ProposalState.PENDING }?.let { s = KnowledgeActions.accept(s, it.id) }
            return if (s.analyses.isEmpty()) tx(s) { Dialogues.open(it, item.id, taskId = id) }
                else tx(s) { Dialogues.open(it, item.id, analysisId = s.analyses.single().id) }
        }
        fun applyFields(s: Snapshot, ids: List<String>, state: ReviewState = ReviewState.CORRECT): Snapshot {
            val id = s.dialogues.last().id
            var next = s
            ids.forEach { fid -> next = tx(next) { Dialogues.decide(it, id, fid, state) } }
            return tx(next) { Dialogues.apply(it, id, newId(), Dialogues.get(it, id).revision, ids.toSet()) }
        }
        fun field(s: Snapshot, kind: ReviewKind) = s.dialogues.last().fields.first { it.kind == kind }
        fun propose(s: Snapshot, f: ReviewField, after: ReviewValue): Snapshot {
            val d = s.dialogues.last()
            var next = Dialogues.draft(s, d.id, "只修改这一项")
            next = tx(next) { Dialogues.send(it, d.id) }
            val t = next.tasks.last(); next = TaskQueue.claim(next, t.id, "request")
            val current = next.dialogues.last()
            val reply = ReviewReply(dialogueId = d.id, itemId = d.itemId, inputVersion = current.inputVersion, inputDigest = current.inputDigest,
                revision = current.revision, images = current.images, message = "此项已提出修订，仍需你确认", changes = listOf(ReviewChange(f.id, f.value, after, "用户指出局部识别不符")), unresolved = emptyList())
            next = TaskResults.saveStage(next, t.id, "request", codec.encodeToString(reply), TaskStage.APPLY)
            next = TaskQueue.claim(next, t.id, "save")
            return tx(next) { TaskResults.finish(it, t.id, "save") }
        }
    }
    @Test fun localDraftAndProposalNeverAlterEvidenceOrOriginal() {
        val s = fixture(); val f = field(s, ReviewKind.TEXT)
        val next = propose(s, f, ReviewValue(text = "x²−1"))
        assertEquals(s.items, next.items); assertEquals(s.events, next.events); assertEquals(s.analyses, next.analyses)
        assertEquals(1, next.dialogues.single().edits.size); assertEquals(2, next.reviewTurns.size)
    }
    @Test fun partialTextCorrectionRebasesVersionAndDoesNotQueueAutomaticReanalysis() {
        var s = fixture().let { it.copy(preferences = it.preferences.copy(autoConsent = true, autoAnalysis = true)) }
        val f = field(s, ReviewKind.TEXT); val d = s.dialogues.single()
        s = tx(s) { Dialogues.unlock(it, d.id, f.id) }
        s = tx(s) { Dialogues.edit(it, d.id, f.id, ReviewValue(text = "x²−1")) }
        val before = s; s = applyFields(s, listOf(f.id))
        assertEquals("x²−1", s.items.single().text); assertEquals("x²+1=0", s.items.single().work)
        assertEquals(before.items.single().inputVersion + 1, s.items.single().inputVersion)
        assertEquals(s.items.single().inputVersion, s.analyses.single().inputVersion)
        assertTrue(Dialogues.current(s, s.dialogues.single())); assertEquals(1, s.tasks.size)
        assertTrue(s.events.isEmpty()); assertTrue(s.dialogues.single().fields.any { it.applied == ReviewState.PENDING })
    }
    @Test fun oneRejectedErrorDoesNotRemoveOtherEvidenceOrManualHistory() {
        var s = fixture(false); val errors = s.dialogues.single().fields.filter { it.kind == ReviewKind.ERROR }
        val manual = LearningEvent(itemId = s.items.single().id, kind = EvidenceKind.INDEPENDENT_CORRECT, detail = "合成人工历史")
        s = s.copy(events = s.events + manual)
        val other = s.events.first { it.id == errors[1].eventId }
        s = applyFields(s, listOf(errors[0].id), ReviewState.REJECTED)
        assertEquals(listOf(other.id, manual.id).toSet(), s.evidenceEvents().map { it.id }.toSet())
        assertEquals(other, s.events.first { it.id == other.id })
        assertEquals(manual, s.events.first { it.id == manual.id }); assertEquals(1, s.analyses.single().errors.size)
        assertEquals(ReviewState.PENDING, s.dialogues.single().fields.first { it.id == errors[1].id }.applied)
    }
    @Test fun teacherCorrectionWithdrawsOldInferenceAndReviewPriority() {
        var s = fixture(image = true)
        s = applyFields(s, s.dialogues.single().fields.filter { it.kind in setOf(ReviewKind.KNOWLEDGE, ReviewKind.SEGMENT, ReviewKind.ERROR) }.map { it.id })
        assertEquals(2, s.evidenceEvents().size)
        val prior = ReviewPlanner.choose(s, 5).single().priority
        val seg = field(s, ReviewKind.SEGMENT); val d = s.dialogues.single()
        s = tx(s) { Dialogues.unlock(it, d.id, seg.id) }
        s = tx(s) { Dialogues.edit(it, d.id, seg.id, seg.value.copy(segment = seg.value.segment!!.copy(author = ImageAuthor.TEACHER, role = MediaRole.ANNOTATION))) }
        s = applyFields(s, listOf(seg.id))
        assertTrue(s.evidenceEvents().isEmpty()); assertTrue(ReviewPlanner.choose(s, 5).single().priority < prior)
        assertEquals(ImageAuthor.TEACHER, s.links.single().segments.single().author)
        assertTrue(s.analyses.single().extractedWork.isEmpty()); assertTrue(s.analyses.single().extractedAnnotation.isNotEmpty())
        assertEquals(TopicState.INSUFFICIENT, Assessments.all(s).single().state)
    }
    @Test fun confirmedFieldConflictRequiresExplicitUnlock() {
        var s = fixture(); val f = field(s, ReviewKind.TEXT)
        s = propose(s, f, ReviewValue(text = "被模型改回的值"))
        val d = s.dialogues.single()
        assertThrows(IllegalArgumentException::class.java) { Dialogues.apply(s, d.id, newId(), d.revision, setOf(f.id)) }
        s = tx(s) { Dialogues.unlock(it, d.id, f.id) }
        s = applyFields(s, listOf(f.id))
        assertEquals("被模型改回的值", s.items.single().text)
        assertTrue(s.dialogues.single().fields.first { it.id == f.id }.locked)
    }
    @Test fun identicalApplyIsIdempotentAndHistoryTracksBeforeAfter() {
        var s = fixture(); val d = s.dialogues.single(); val f = field(s, ReviewKind.KNOWLEDGE)
        s = tx(s) { Dialogues.decide(it, d.id, f.id, ReviewState.CORRECT) }
        val revision = s.dialogues.single().revision; val operation = newId()
        val next = tx(s) { Dialogues.apply(it, d.id, operation, revision, setOf(f.id)) }
        assertEquals(next, Dialogues.apply(next, d.id, operation, revision, setOf(f.id)))
        assertEquals(1, next.dialogues.single().applications.size); assertTrue(next.events.isEmpty())
    }
    @Test fun partialDialogueCannotBeBypassedByOldWholeConfirmation() {
        val s = fixture(); assertThrows(IllegalArgumentException::class.java) { AnalysisPipeline.confirm(s, s.tasks.single().id) }
    }
    @Test fun repeatedDialoguesDoNotCreateAnotherFailureSampleOrChangeTime() {
        var s = fixture(false); val old = s.events.map { it.id to it.time }.toMap()
        repeat(3) {
            val error = field(s, ReviewKind.ERROR); val d = s.dialogues.single()
            s = tx(s) { Dialogues.unlock(it, d.id, error.id) }
            s = tx(s) { Dialogues.edit(it, d.id, error.id, error.value.copy(error = error.value.error!!.copy(explanation = "第${it.dialogues.single().revision}轮澄清"))) }
            s = applyFields(s, listOf(error.id))
        }
        assertEquals(old, s.events.associate { it.id to it.time }); assertEquals(1, Assessments.all(s).single().sampleCount)
        assertEquals(0, Assessments.all(s).single().independentCount)
    }
    @Test fun memoryOffDoesNotCreateNewEvidenceAndOldProposalCannotApply() {
        val original = fixture(); val d = original.dialogues.single()
        var s = tx(original) { it.copy(preferences = it.preferences.copy(memoryEnabled = false)) }
        assertFalse(Dialogues.current(s, d)); assertThrows(IllegalArgumentException::class.java) { Dialogues.decide(s, d.id, field(s, ReviewKind.ERROR).id, ReviewState.CORRECT) }
        s = tx(s) { Dialogues.renew(it, d.id) }
        s = applyFields(s, s.dialogues.single().fields.filter { it.kind in setOf(ReviewKind.KNOWLEDGE, ReviewKind.ERROR) }.map { it.id })
        assertTrue(s.events.isEmpty()); assertTrue(Assessments.all(s).isEmpty())
    }
    @Test fun suppressedDeletedOrManuallyRevisedEventsNeverRegenerate() {
        for (action in 0..2) {
            var s = fixture(false); val f = field(s, ReviewKind.ERROR); val d = s.dialogues.single(); val eid = f.eventId!!
            s = tx(s) { when(action) { 0 -> Learning.excludeEvent(it, eid); 1 -> Assessments.removeEvent(it, eid)
                else -> Assessments.reviseEvent(it, eid, emptyList(), EvidenceKind.ATTEMPT, "人工记录保留") } }
            s = tx(s) { Dialogues.renew(it, d.id) }
            s = applyFields(s, listOf(f.id))
            assertFalse(s.evidenceEvents().any { it.id == eid && it.origin == EvidenceOrigin.AI_INFERENCE })
            if (action == 2) assertEquals("人工记录保留", s.events.first { it.id == eid }.detail)
        }
    }
    @Test fun multiProblemOnlyMaterializesSelectedChildAndNeverCopiesPageEvidence() {
        var s = fixture(multi = true, image = true); val d = s.dialogues.single()
        s = applyFields(s, d.fields.filter { it.problem == 0 && it.kind != ReviewKind.WORK }.map { it.id })
        assertEquals(2, s.items.size); assertFalse(s.item(d.itemId).archived)
        assertTrue(s.items.any { it.id == d.targets[0].itemId }); assertFalse(s.items.any { it.id == d.targets[1].itemId })
        assertTrue(s.events.all { it.itemId == d.targets[0].itemId }); assertTrue(Dialogues.current(s, s.dialogues.single()))
        val secondText = s.dialogues.single().fields.first { it.problem == 1 && it.kind == ReviewKind.TEXT }
        s = applyFields(s, listOf(secondText.id))
        assertEquals(3, s.items.size); assertTrue(s.events.none { it.itemId == d.targets[1].itemId })
    }
    @Test fun multipleSegmentReferencesAcrossProblemsCannotProduceEvidence() {
        var s = fixture(multi = true, image = true); val d = s.dialogues.single(); val seg = field(s, ReviewKind.SEGMENT)
        s = tx(s) { Dialogues.edit(it, d.id, seg.id, seg.value.copy(segment = seg.value.segment!!.copy(problemIndex = 1))) }
        s = applyFields(s, d.fields.filter { it.kind in setOf(ReviewKind.TEXT, ReviewKind.SEGMENT, ReviewKind.KNOWLEDGE, ReviewKind.ERROR) }.map { it.id })
        assertTrue(s.evidenceEvents().isEmpty())
    }
    @Test fun trueNewInputMakesLateResponseAndOldPatchInapplicable() {
        var s = fixture(); val d = s.dialogues.single()
        s = tx(s) { Dialogues.send(Dialogues.draft(it, d.id, "合成反馈"), d.id) }
        val t = s.tasks.last(); s = TaskQueue.claim(s, t.id, "late")
        val original = s
        s = tx(s) { it.saveItem(it.items.single().copy(work = "真正新增的作答")) }
        assertFalse(TaskQueue.owns(s, t.id, "late")); assertFalse(Dialogues.current(s, d))
        assertEquals(s, TaskResults.saveStage(s, t.id, "late", "{}", TaskStage.APPLY))
        assertNotEquals(original.items, s.items)
    }
    @Test fun captureEvenWithoutModificationBlocksApplyUntilFinished() {
        var s = fixture(); val d = s.dialogues.single(); val f = field(s, ReviewKind.KNOWLEDGE)
        s = tx(s) { Captures.begin(it, it.items.single()) }
        assertThrows(IllegalArgumentException::class.java) { Dialogues.decide(s, d.id, f.id, ReviewState.CORRECT) }
        s = tx(s) { Captures.finish(it, d.itemId) }; assertTrue(Dialogues.current(s, d))
    }
    @Test fun deleteSourceRemovesSessionTurnsAndTasks() {
        var s = fixture(); val d = s.dialogues.single()
        s = tx(s) { Dialogues.send(Dialogues.draft(it, d.id, "合成反馈"), d.id) }
        s = tx(s) { it.deleteItem(d.itemId) }
        assertTrue(s.dialogues.isEmpty()); assertTrue(s.reviewTurns.isEmpty()); assertTrue(s.tasks.isEmpty())
    }
    @Test fun newSessionAfterPartialRejectionKeepsStableRemainingEventIdentity() {
        var s = fixture(false); val errors = s.dialogues.single().fields.filter { it.kind == ReviewKind.ERROR }
        s = applyFields(s, listOf(errors[0].id), ReviewState.REJECTED)
        // Simulate a closed historical session; current analysis retains stable IDs independently.
        s = s.copy(dialogues = emptyList())
        s = Dialogues.open(s, s.items.single().id, analysisId = s.analyses.single().id)
        assertEquals(errors[1].eventId, field(s, ReviewKind.ERROR).eventId)
        s = applyFields(s, listOf(field(s, ReviewKind.ERROR).id)); assertEquals(1, s.evidenceEvents().size)
    }
    @Test fun reattributionTransfersOneStableEventToCorrectChildWithoutExtraSample() {
        var s = fixture(multi = true, image = true)
        s = applyFields(s, s.dialogues.single().fields.filter { it.kind in setOf(ReviewKind.TEXT, ReviewKind.SEGMENT, ReviewKind.KNOWLEDGE, ReviewKind.ERROR) }.map { it.id })
        val d = s.dialogues.single(); val old = s.events.associate { it.id to it.time }
        val moved = d.fields.filter { it.kind == ReviewKind.SEGMENT || it.kind == ReviewKind.ERROR }
        moved.forEach { f ->
            s = tx(s) { Dialogues.unlock(it, d.id, f.id) }
            val value = if (f.kind == ReviewKind.SEGMENT) f.value.copy(segment = f.value.segment!!.copy(problemIndex = 1))
                else f.value.copy(error = f.value.error!!.copy(problemIndex = 1))
            s = tx(s) { Dialogues.edit(it, d.id, f.id, value) }
        }
        s = applyFields(s, moved.map { it.id })
        assertEquals(old, s.events.associate { it.id to it.time })
        assertTrue(s.evidenceEvents().all { it.itemId == d.targets[1].itemId })
        assertEquals(2, s.evidenceEvents().size); assertEquals(1, Assessments.all(s).single().sampleCount)
    }
    @Test fun sourcePageChangesInvalidateChildEvidenceAndProjectedReview() {
        var s = fixture(multi = true, image = true)
        s = applyFields(s, s.dialogues.single().fields.filter { it.kind in setOf(ReviewKind.TEXT, ReviewKind.SEGMENT, ReviewKind.KNOWLEDGE, ReviewKind.ERROR) }.map { it.id })
        assertTrue(s.evidenceEvents().isNotEmpty()); val d = s.dialogues.single()
        s = tx(s) { it.saveItem(it.item(d.itemId).copy(text = "真的新增条件")) }
        assertTrue(s.evidenceEvents().isEmpty()); assertTrue(LibraryIndex(LibraryInputs(s)).evidence.isEmpty())
        assertEquals(TopicState.INSUFFICIENT, Assessments.all(s).single().state)
    }
    @Test fun wholeDismissalCannotBeRevivedThroughAnOldUnappliedDialogue() {
        var s = fixture(image = true); val errors = s.dialogues.single().fields.filter { it.kind == ReviewKind.ERROR }
        s = applyFields(s, listOf(field(s, ReviewKind.SEGMENT).id)); assertTrue(s.events.isEmpty())
        val d = s.dialogues.single()
        s = tx(s) { AnalysisPipeline.dismiss(it, it.analyses.single().id, "整次归因不成立") }
        s = tx(s) { Dialogues.renew(it, d.id) }
        s = applyFields(s, errors.map { it.id })
        assertTrue(s.evidenceEvents().isEmpty()); assertTrue(s.preferences.suppressedEventIds.containsAll(errors.map { it.eventId }))
    }
    @Test fun draftAndStreamingDeltasDoNotRebuildLibraryIndex() {
        var s = fixture(); val d = s.dialogues.single(); val projector = LibraryProjector(); projector.update(s)
        repeat(30) { s = Dialogues.draft(s, d.id, "反馈$it"); projector.update(s) }
        s = tx(s) { Dialogues.send(it, d.id) }; val t = s.tasks.last(); s = TaskQueue.claim(s, t.id, "stream")
        repeat(30) { s = TaskQueue.partial(s, t.id, "stream", "片段$it"); projector.update(s) }
        assertEquals(1, projector.builds)
    }

    @Test fun deletedChildInvalidatesWholePageSessionAndCannotBeRecreatedByOldPatch() {
        var s = fixture(multi = true, image = true)
        s = applyFields(s, s.dialogues.single().fields.filter { it.kind in setOf(ReviewKind.TEXT, ReviewKind.KNOWLEDGE) }.map { it.id })
        val d = s.dialogues.single(); val deleted = d.targets.first().itemId
        s = tx(s) { it.deleteItem(deleted) }
        assertTrue(s.items.none { it.id == deleted }); assertFalse(Dialogues.current(s, s.dialogues.single()))
        assertThrows(IllegalArgumentException::class.java) { Dialogues.renew(s, d.id) }
        assertThrows(IllegalArgumentException::class.java) { AnalysisPipeline.confirm(s, d.sourceTaskId) }
        assertEquals(1, s.dialogues.size)
    }

}
