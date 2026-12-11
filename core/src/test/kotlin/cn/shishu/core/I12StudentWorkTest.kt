package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class I12StudentWorkTest {
    private val wrong = "  x−2=−4\nx=2  "
    private val pixels = (1..3).map { color ->
        val bitmap = java.awt.image.BufferedImage(4, 3, java.awt.image.BufferedImage.TYPE_INT_RGB)
        bitmap.setRGB(0, 0, color * 80); ByteArrayOutputStream().use { stream -> javax.imageio.ImageIO.write(bitmap, "png", stream); stream.toByteArray() }
    }
    private fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun start(server: MockWebServer? = null, item: Item = Item(title = "合成作业页")): Snapshot {
        val provider = Provider(model = "synthetic", baseUrl = server?.url("/v1")?.toString() ?: "https://study.invalid/v1", protocol = Protocol.CHAT, stream = false, vision = true)
        val media = pixels.map { Media(file = "${newId()}.png", sha256 = sha(it), size = it.size.toLong(), mime = "image/png") }
        val crop = CropSpec(CropRect(.25f, 0f, 1f, 1f)); val cropped = media.last().copy(sourceId = media.first().id, crop = crop)
        return completeIntake(Snapshot(providers = listOf(provider), preferences = Preferences(defaultProviderId = provider.id, autoAnalysis = true, autoConsent = true),
            media = media.take(2) + cropped, links = listOf(ItemMedia(item.id, media[0].id, effectiveMediaId = cropped.id, choice = ImageChoice.CROPPED, crop = crop, cropVersion = 1),
                ItemMedia(item.id, media[1].id, effectiveMediaId = media[1].id, choice = ImageChoice.WHOLE, order = 1))), item)
    }

    private fun proposal(snapshot: Snapshot, multi: Boolean = false, boundaryClear: Boolean = true): AnalysisProposal {
        val media = snapshot.media
        fun part(image: Int, role: MediaRole, author: ImageAuthor, text: String, position: Int? = 0) = ImageSegment(mediaId = media[image].id,
            role = role, author = author, text = text, problemIndex = position, attribution = "该小题的署名作答框或批改框", confidence = Confidence.SUPPORTED)
        val parts = (if (multi) listOf("甲的题干", "乙的题干") else listOf("合成题干")).map { OrganizedItem("", it, printedNumber = "6", boundaryClear = boundaryClear) }
        val work = part(0, MediaRole.WORK, ImageAuthor.STUDENT, wrong)
        return AnalysisProposal(parts, extractedWork = "不能使用的合并概括", confidence = Confidence.SUPPORTED, segments = listOf(
            part(1, MediaRole.WORK, ImageAuthor.STUDENT, "又写一行"), work, work.copy(id = newId()),
            part(0, MediaRole.ANNOTATION, ImageAuthor.TEACHER, "x=−2"), part(0, MediaRole.WORK, ImageAuthor.UNKNOWN, "作者不清"),
            part(0, MediaRole.ANNOTATION, ImageAuthor.TEACHER, "不能只凭颜色").copy(attribution = "红色"),
            part(0, MediaRole.ANNOTATION, ImageAuthor.STUDENT, "不是老师"), work.copy(id = newId(), text = "题号不清", problemIndex = null),
            work.copy(id = newId(), text = "看不清", confidence = Confidence.PENDING), work.copy(id = newId(), text = "冒称人工", userEdited = true, confidence = Confidence.CONFIRMED)
        ) + if (multi) listOf(part(1, MediaRole.WORK, ImageAuthor.STUDENT, "乙题错行", 1), part(0, MediaRole.ANNOTATION, ImageAuthor.TEACHER, "乙题批注", 1)) else emptyList())
    }

    private fun cached(start: Snapshot, raw: String): Snapshot {
        val task = start.tasks.last(); val leased = TaskQueue.claim(start, task.id, "wire")
        return finish(TaskQueue.markDispatch(leased, task.id, "wire"), raw)
    }
    private fun finish(sent: Snapshot, raw: String): Snapshot {
        val task = sent.tasks.last()
        val checkpoint = TaskResults.saveStage(sent, task.id, "wire", raw, TaskStage.APPLY)
        val local = TaskQueue.claim(RecordCodec.decode(RecordCodec.encode(checkpoint)), task.id, "local")
        return TaskQueue.reconcile(local, TaskResults.finish(local, task.id, "local")).also(Validation::snapshot)
    }

    private fun apply(snapshot: Snapshot, field: ReviewField, state: ReviewState = ReviewState.CORRECT, value: ReviewValue? = null): Snapshot {
        val id = snapshot.dialogues.last().id
        val unlocked = if (field.locked) Dialogues.unlock(snapshot, id, field.id) else snapshot
        val marked = if (value != null) Dialogues.edit(unlocked, id, field.id, value) else Dialogues.decide(unlocked, id, field.id, state)
        return TaskQueue.reconcile(marked, Dialogues.apply(marked, id, newId(), Dialogues.get(marked, id).revision, setOf(field.id))).also(Validation::snapshot)
    }

    private fun editedIntake(snapshot: Snapshot, edit: (Item) -> Item): Snapshot {
        val source = snapshot.item(snapshot.receipts.last().sourceId)
        val draft = TaskQueue.reconcile(snapshot, Captures.begin(snapshot, source))
        val changed = TaskQueue.reconcile(draft, draft.saveItem(edit(source)))
        return TaskQueue.reconcile(changed, Captures.finish(changed, source.id))
    }

    private fun backedUp(snapshot: Snapshot, current: Snapshot = Snapshot()): Snapshot {
        val dir = Files.createTempDirectory("i12-synthetic").toFile()
        try {
            snapshot.media.forEach { image -> dir.resolve(image.file).writeBytes(pixels.single { sha(it) == image.sha256 }) }
            val portable = snapshot.copy(providers = snapshot.providers.map { it.copy(baseUrl = it.baseUrl.replaceFirst("http://", "https://")) })
            val output = ByteArrayOutputStream(); Backup.write(portable, dir, output)
            return Backup.inspect(output.toByteArray().inputStream(), dir).use { KnowledgeRestoration.prepare(it.snapshot, current) }
        } finally { dir.deleteRecursively() }
    }

    @Test fun singleIntakePersistsExactLinesInImageOrderWithoutPromotingFeedbackOrEvidence() {
        val start = start(); val proposal = proposal(start)
        val raw = codec.parseToJsonElement(codec.encodeToString(proposal)).jsonObject
        val noIds = JsonObject(raw + ("segments" to JsonArray(raw.getValue("segments").jsonArray.map { JsonObject(it.jsonObject - "id") })))
        val saved = cached(start, noIds.toString()); val item = saved.items.single(); val dialogue = saved.dialogues.single()
        assertEquals("$wrong\n$wrong\n又写一行", item.work); assertEquals("x=−2", item.annotation)
        assertEquals(TranscriptOrigin.AUTOMATIC, item.workSource?.origin); assertEquals(3, item.workSource?.pieces?.distinct()?.size)
        assertEquals(listOf(start.media[0].id, start.media[0].id, start.media[1].id), item.workSource!!.pieces.map { it.image.mediaId })
        assertEquals(saved.receipts.single().id, item.annotationSource?.receiptId)
        val lane = dialogue.fields.single { it.kind == ReviewKind.WORK }
        assertEquals(item.work, lane.value.text); assertFalse(lane.locked); assertEquals(ReviewState.PENDING, lane.applied)
        assertEquals(saved, Dialogues.edit(saved, dialogue.id, lane.id, lane.value))
        assertTrue(dialogue.fields.any { it.value.segment?.text == "作者不清" }); assertTrue(dialogue.applications.isEmpty())
        assertTrue(saved.events.isEmpty() && saved.methodAttempts.isEmpty()); assertFalse(ImageInputs.fullText(saved, item.id).contains(wrong))
        assertEquals(saved, IntakeBodies.reuseSaved(RecordCodec.decode(RecordCodec.encode(saved)), item.id))
    }

    @Test fun oneAuthorizedRequestThenTwoBodyTransactionsAndRepeatedReadsDoNotSendAgain() = runBlocking {
        MockWebServer().use { server ->
            val start = start(server); val task = start.tasks.single(); val raw = codec.encodeToString(proposal(start, true, boundaryClear = false))
            server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { add(buildJsonObject {
                putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop")
            }) } }.toString()))
            var sent = TaskQueue.claim(start, task.id, "wire")
            val images = ImagePayloads.encode(sent, requireNotNull(task.itemId)) { image -> pixels.single { sha(it) == image.sha256 } }
            val result = AnalysisPipeline.request(sent, task, ProviderApi(true), "synthetic-only", images, {}) { sent = TaskQueue.markDispatch(sent, task.id, "wire") }
            val wire = server.takeRequest().body.readUtf8()
            assertTrue(wire.indexOf(images.first()) in 0 until wire.indexOf(images.last())); assertFalse(wire.contains(java.util.Base64.getEncoder().encodeToString(pixels.first())))
            val page = finish(sent, result); val receipt = page.receipts.single(); val (first, second) = receipt.targets
            assertEquals(1, page.items.size); assertEquals("乙题错行", page.dialogues.single().fields.single { it.kind == ReviewKind.WORK && it.problem == 1 }.value.text)
            val op = newId(); val partial = IntakeBodies.saveBodies(page, receipt.id, 1, setOf(second.itemId), op).snapshot
            assertEquals("乙题错行", partial.item(second.itemId).work); assertEquals("乙题批注", partial.item(second.itemId).annotation)
            assertTrue(partial.items.none { it.id == first.itemId }); assertEquals("", partial.item(receipt.sourceId).work)
            assertEquals(partial, IntakeBodies.saveBodies(partial, receipt.id, 1, setOf(second.itemId), op).snapshot)
            assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(partial, receipt.id, 2, setOf(first.itemId), op) }
            assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(partial, receipt.id, 1, setOf(first.itemId), newId()) }
            val skipped = IntakeBodies.skip(partial, receipt.id, 2, first.itemId); assertTrue(skipped.items.none { it.id == first.itemId })
            val both = IntakeBodies.saveBodies(partial, receipt.id, 2, setOf(first.itemId), newId()).snapshot
            assertEquals("$wrong\n$wrong\n又写一行", both.item(first.itemId).work); assertEquals("乙题错行", both.item(second.itemId).work)
            assertTrue(both.dialogues.single().applications.flatMap { it.changes }.all { change -> both.dialogues.single().fields.single { it.id == change.fieldId }.kind == ReviewKind.TEXT })
            val loaded = RecordCodec.decode(RecordCodec.encode(both)); assertEquals(loaded, IntakeBodies.reuseSaved(loaded, first.itemId))
            assertEquals(loaded, Dialogues.open(loaded, receipt.sourceId, task.id)); assertTrue(loaded.events.isEmpty() && loaded.methodAttempts.isEmpty())
            val restored = backedUp(loaded); assertEquals(loaded.item(second.itemId), restored.item(second.itemId)); assertEquals(restored, IntakeBodies.reuseSaved(restored, first.itemId))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun summaryAloneAndWholeImageLabelsCannotSupplyAuthorshipOrReplaceExistingWork() {
        val start = start(item = Item(text = "手工题干", work = "原有手记")); val proposal = proposal(start)
        val summary = cached(start, codec.encodeToString(proposal.copy(segments = emptyList())))
        assertEquals("原有手记", summary.items.single().work); assertNull(summary.items.single().workSource); assertEquals("", summary.items.single().annotation)
        val unknown = proposal.segments.first().copy(author = ImageAuthor.UNKNOWN, attribution = "", userEdited = true)
        val labelled = start(item = Item(title = "只有整图标签")); val draft = Captures.begin(labelled, labelled.items.single())
        val marked = Captures.correct(draft, labelled.items.single().id, labelled.media.first().id, MediaRole.WORK, emptyList())
        val closed = TaskQueue.reconcile(draft, marked).let { TaskQueue.reconcile(it, Captures.finish(it, labelled.items.single().id)) }
        val result = cached(closed, codec.encodeToString(proposal.copy(segments = listOf(unknown.copy(mediaId = labelled.media.first().id)))))
        assertTrue(result.items.single().work.isEmpty()); assertEquals(ImageAuthor.UNKNOWN, result.dialogues.last().fields.single { it.kind == ReviewKind.SEGMENT }.value.segment?.author)
    }

    @Test fun segmentMovedFromSavedChildWaitsForNewBodyAndDuplicateLinesAreIndividuallyRetractable() {
        val start = start(); val page = cached(start, codec.encodeToString(proposal(start, true, boundaryClear = false))); val receipt = page.receipts.single()
        val (first, second) = receipt.targets
        val saved = IntakeBodies.saveBodies(page, receipt.id, 1, setOf(first.itemId), newId()).snapshot
        val segment = saved.dialogues.single().fields.first { it.value.segment?.text == wrong }
        val moved = apply(saved, segment, value = ReviewValue(segment = segment.value.segment!!.copy(problemIndex = 1)))
        assertEquals("$wrong\n又写一行", moved.item(first.itemId).work); assertTrue(moved.items.none { it.id == second.itemId })
        assertEquals(saved.item(first.itemId).annotationSource, moved.item(first.itemId).annotationSource)
        assertEquals("$wrong\n乙题错行", moved.dialogues.single().fields.single { it.kind == ReviewKind.WORK && it.problem == 1 }.value.text)
        val both = IntakeBodies.saveBodies(moved, receipt.id, moved.dialogues.single().revision, setOf(second.itemId), newId()).snapshot
        assertEquals("$wrong\n乙题错行", both.item(second.itemId).work); assertEquals("x=−2", both.item(first.itemId).annotation)
        val other = both.dialogues.single().fields.single { it.value.segment?.text == wrong && it.id != segment.id }
        val denied = apply(both, other, ReviewState.UNSURE); assertEquals("又写一行", denied.item(first.itemId).work)
        assertEquals(both.item(second.itemId).work, denied.item(second.itemId).work); assertEquals(denied, IntakeBodies.reuseSaved(denied, first.itemId))
        assertTrue(denied.events.isEmpty() && denied.methodAttempts.isEmpty())
        val newIntake = editedIntake(denied) { it.copy(title = "第二次收录") }; val reordered = proposal(newIntake, true).let { candidate ->
            val crossRole = candidate.segments.first { it.text == wrong }.copy(id = newId(), role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER, problemIndex = 1)
            candidate.copy(items = candidate.items.reversed(), segments = candidate.segments.map { seg -> seg.copy(problemIndex = seg.problemIndex?.let { 1 - it }) } + crossRole)
        }
        val rebound = cached(newIntake, codec.encodeToString(reordered)); val latest = rebound.receipts.last(); assertNotEquals(receipt.id, latest.id)
        val reboth = RecordCodec.decode(RecordCodec.encode(rebound)); assertTrue(latest.targets.all { it.body == BodyState.SAVED })
        assertTrue(reboth.dialogues.last().applications.isEmpty()); assertEquals(denied.item(first.itemId), reboth.item(first.itemId)); assertEquals(denied.item(second.itemId), reboth.item(second.itemId))
        assertEquals("乙题错行", reboth.item(latest.targets.first().itemId).work); assertEquals("又写一行", reboth.item(latest.targets.last().itemId).work)
        assertEquals("", reboth.item(latest.targets.last().itemId).annotation)
        assertEquals("$wrong\n乙题错行", reboth.item(second.itemId).work); assertNotEquals(first.itemId, latest.targets.first().itemId)
        val teacher = reboth.dialogues.last().fields.single { it.value.segment?.text == "x=−2" }
        val checked = apply(reboth, teacher); assertEquals("x=−2", checked.item(latest.targets.last().itemId).annotation)
    }

    @Test fun editorAndFieldVerdictsProtectEachLaneIncludingAnIntentionalBlankAndRestoreOfOlderBackup() {
        val start = start(); val first = cached(start, codec.encodeToString(proposal(start))); val item = first.items.single()
        val opening = Captures.begin(first, item); val closed = TaskQueue.reconcile(opening, Captures.finish(opening, item.id))
        assertEquals(item, closed.item(item.id)); assertEquals(first.tasks, closed.tasks)
        val cleared = editedIntake(first) { it.copy(work = "", annotation = "老师批注的手工校正") }
        val second = cached(cleared, codec.encodeToString(proposal(cleared))); assertEquals("", second.item(item.id).work)
        assertEquals("老师批注的手工校正", second.item(item.id).annotation); assertEquals(TranscriptOrigin.MANUAL, second.item(item.id).workSource?.origin)
        val restore = backedUp(first, second); assertEquals("", restore.item(item.id).work); assertEquals(second.item(item.id).annotation, restore.item(item.id).annotation)
        assertTrue(restore.item(item.id).workSource?.origin == TranscriptOrigin.MANUAL); assertFalse(Dialogues.current(restore, restore.dialogues.single()))
        for (decision in listOf(ReviewState.REJECTED, ReviewState.UNSURE)) {
            val work = first.dialogues.single().fields.single { it.kind == ReviewKind.WORK }
            val denied = apply(first, work, decision); assertEquals("", denied.item(item.id).work); assertEquals(item.annotationSource, denied.item(item.id).annotationSource)
            val next = editedIntake(denied) { it.copy(title = "新一批") }; val saved = cached(next, codec.encodeToString(proposal(next)))
            assertEquals("", saved.item(item.id).work); assertEquals(denied.item(item.id).workSource, saved.item(item.id).workSource)
            assertEquals(saved.item(item.id).workSource?.origin, backedUp(first, saved).item(item.id).workSource?.origin)
        }
        val amended = apply(first, first.dialogues.single().fields.single { it.kind == ReviewKind.WORK }, value = ReviewValue(text = "我亲自订正的错行"))
        assertEquals("我亲自订正的错行", amended.item(item.id).work); assertEquals(TranscriptOrigin.MANUAL, amended.item(item.id).workSource?.origin)
        assertEquals(item.annotationSource, amended.item(item.id).annotationSource)
    }

    @Test fun verifiedLegacyBodyReusesOnlyItsOwnCacheAndUnverifiableOrRevokedSourcesDoNotWrite() {
        MockWebServer().use { server ->
            val start = start(server); val raw = codec.encodeToString(proposal(start)); val task = start.tasks.single()
            val sent = TaskQueue.markDispatch(TaskQueue.claim(start, task.id, "wire"), task.id, "wire")
            val oldReceipt = sent.receipts.single().copy(transcriptionAllowed = false)
            val checkpoint = TaskResults.saveStage(Intakes.put(sent, oldReceipt), task.id, "wire", raw, TaskStage.APPLY)
            val legacyPage = IntakeBodies.bind(checkpoint, oldReceipt, IntakeAnalysis.decode(raw).first)
            val bodyOnly = IntakeBodies.saveBodies(legacyPage, oldReceipt.id, legacyPage.dialogues.single().revision, setOf(oldReceipt.sourceId), newId()).snapshot
            val rows = RecordCodec.encode(bodyOnly).map { row ->
                if (row.type !in setOf("item", "task", "intake")) row else {
                    val doc = codec.parseToJsonElement(row.payload).jsonObject
                    val legacy = when (row.type) {
                        "item" -> doc - setOf("workSource", "annotationSource", "transcriptHolds")
                        "task" -> doc - "intakeDispatchStamp"
                        else -> doc - setOf("transcriptionAllowed", "responseDigest") + ("targets" to JsonArray(doc.getValue("targets").jsonArray.map { JsonObject(it.jsonObject - "transcriptChecked") }))
                    }; row.copy(payload = JsonObject(legacy).toString())
                }
            }
            val old = RecordCodec.decode(rows); val id = old.items.single().id; assertEquals("", old.item(id).work)
            val cached = IntakeBodies.reuseSaved(old, id); assertEquals("$wrong\n$wrong\n又写一行", cached.item(id).work); assertEquals("x=−2", cached.item(id).annotation)
            assertEquals(cached, IntakeBodies.reuseSaved(cached, id)); assertEquals(cached, IntakeBodies.refreshPreview(cached, cached.dialogues.single().id))
            val revoked = TaskQueue.reconcile(old, old.copy(preferences = old.preferences.copy(autoConsent = false)))
            val enabledAgain = TaskQueue.reconcile(revoked, revoked.copy(preferences = old.preferences))
            val editing = Captures.begin(old, old.item(id)); val pending = Captures.recrop(editing, id, old.media.first().id)
            val rect = CropSpec(CropRect(.1f, .2f, .8f, .9f)); val derivedId = newId()
            val recrop = Captures.confirmImage(pending, pending.pendingImages.single().id, Media(derivedId, "$derivedId.png", "a".repeat(64), 1, "image/png", old.media.first().id, rect), rect, false)
            val recropped = TaskQueue.reconcile(editing, Captures.finish(recrop, id))
            val extra = proposal(start).segments.first().copy(mediaId = newId())
            val outside = old.copy(tasks = old.tasks.map { it.copy(artifact = codec.encodeToString(proposal(start).copy(segments = listOf(extra)))) })
            val changed = old.saveItem(old.item(id).copy(work = "我的新写法"))
            val restored = backedUp(old).let { it.copy(preferences = old.preferences) }
            for (blocked in listOf(revoked, enabledAgain, editing, pending, recropped, outside, changed, restored,
                old.copy(tasks = old.tasks.map { it.copy(possiblySent = false) }), old.copy(links = old.links.reversed()),
                old.copy(dialogues = old.dialogues.map { it.copy(invalidReason = "子题已移除") }))) assertEquals(blocked, IntakeBodies.reuseSaved(blocked, id))
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun approvedBodyUsesSameProjectionAndPendingOrDeniedLanesCannotLeakThroughIt() {
        val start = start(); val page = cached(start, codec.encodeToString(proposal(start, true, boundaryClear = false))); val receipt = page.receipts.single()
        val (first, second) = receipt.targets; val dialogue = page.dialogues.single()
        val lane = dialogue.fields.single { it.kind == ReviewKind.ANNOTATION && it.problem == 0 }
        val rejected = apply(page, lane, ReviewState.REJECTED); assertTrue(rejected.items.none { it.id == first.itemId })
        val segment = rejected.dialogues.single().fields.single { it.value.segment?.text == "又写一行" }
        val pending = Dialogues.decide(rejected, dialogue.id, segment.id, ReviewState.UNSURE)
        val preview = pending.dialogues.single().fields.single { it.kind == ReviewKind.WORK && it.problem == 0 }.value.text
        assertEquals("$wrong\n$wrong", preview)
        val partial = IntakeBodies.saveBodies(pending, receipt.id, pending.dialogues.single().revision, setOf(first.itemId), newId()).snapshot
        assertEquals(preview, partial.item(first.itemId).work); assertEquals("", partial.item(first.itemId).annotation)
        assertEquals(TranscriptOrigin.REJECTED, partial.item(first.itemId).annotationSource?.origin)
        val both = apply(partial, IntakeBodies.text(partial.dialogues.single(), 1))
        assertEquals(BodyState.SAVED, both.receipts.single().targets[1].body); assertEquals("乙题错行", both.item(second.itemId).work)
        assertEquals(TranscriptOrigin.AUTOMATIC, both.item(second.itemId).workSource?.origin); assertTrue(both.events.isEmpty())
    }

    @Test fun onlyStillOwnedTextIsReplacedAndExplicitRetractionNeedsNoNewAuthorization() {
        val start = start(); val first = cached(start, codec.encodeToString(proposal(start))); val item = first.items.single()
        val next = editedIntake(first) { it.copy(title = "再次整理") }
        val proposal = proposal(next); val one = proposal.segments.first().copy(text = "新图中这一行")
        val second = cached(next, codec.encodeToString(proposal.copy(segments = listOf(one))))
        assertEquals("新图中这一行", second.item(item.id).work); assertEquals("", second.item(item.id).annotation)
        assertEquals(second.receipts.last().id, second.item(item.id).workSource?.receiptId)
        val protected = apply(first, first.dialogues.single().fields.single { it.kind == ReviewKind.WORK }, value = ReviewValue(text = "保留我的写法"))
        val seg = first.dialogues.single().fields.first { it.value.segment?.text == wrong }
        assertEquals("保留我的写法", apply(protected, seg, ReviewState.REJECTED).item(item.id).work)
        val revoked = TaskQueue.reconcile(first, first.copy(preferences = first.preferences.copy(autoConsent = false)))
        val denied = apply(revoked, seg, ReviewState.REJECTED); assertEquals("$wrong\n又写一行", denied.item(item.id).work)
        assertEquals(2, denied.item(item.id).workSource!!.pieces.size); assertEquals(item.annotation, denied.item(item.id).annotation)
        assertEquals(denied.item(item.id).work, denied.dialogues.single().fields.single { it.kind == ReviewKind.WORK }.value.text)
        assertEquals(denied.item(item.id).work, backedUp(first, denied).item(item.id).work); assertTrue(denied.events.isEmpty() && denied.methodAttempts.isEmpty())
        val invalid = item.workSource!!.copy(pieces = listOf(TranscriptPiece(newId(), first.receipts.single().images.first())))
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(first.copy(items = listOf(item.copy(workSource = invalid)))) }
    }

    @Test fun lateResponseAndTamperedDispatchScopeCannotCreateOrReattributeTranscripts() {
        val start = start(); val task = start.tasks.single(); val receipt = start.receipts.single(); val claimed = TaskQueue.claim(start, task.id, "wire")
        val different = Intakes.put(claimed, receipt.copy(images = receipt.images.reversed()))
        assertThrows(IllegalArgumentException::class.java) { TaskQueue.markDispatch(different, task.id, "wire") }
        val sent = TaskQueue.markDispatch(claimed, task.id, "wire"); val raw = codec.encodeToString(proposal(sent))
        val paused = TaskQueue.reconcile(sent, Captures.begin(sent, sent.items.single())); val revoked = TaskQueue.reconcile(sent, sent.copy(preferences = sent.preferences.copy(autoAnalysis = false)))
        for (blocked in listOf(paused, revoked)) {
            assertEquals(blocked, TaskResults.saveStage(blocked, task.id, "wire", raw, TaskStage.APPLY)); assertEquals(blocked, TaskResults.finish(blocked, task.id, "wire"))
            assertTrue(blocked.receipts.single().targets.isEmpty()); assertEquals("", blocked.items.single().work)
        }
        val outside = proposal(sent).let { it.copy(segments = listOf(it.segments.first().copy(mediaId = newId()))) }
        assertThrows(IllegalArgumentException::class.java) { finish(sent, codec.encodeToString(outside)) }
        val crowded = proposal(sent).let { it.copy(segments = (1..6).map { index -> it.segments.first().copy(id = newId(), text = "$index".repeat(11_000)) }) }
        val result = finish(sent, codec.encodeToString(crowded)); assertEquals("合成题干", result.items.single().text); assertTrue(result.items.single().work.isEmpty())
        assertEquals(6, result.dialogues.single().fields.count { it.kind == ReviewKind.SEGMENT }); assertTrue(result.events.isEmpty())
    }

    @Test fun sameImageAndPrintedNumberCannotSubstituteAnotherResponseOrAnotherTargetsSourceReference() {
        val start = start(); val proposal = proposal(start, true, boundaryClear = false); val page = cached(start, codec.encodeToString(proposal)); val receipt = page.receipts.single()
        val (first, second) = receipt.targets
        val substituted = page.copy(tasks = page.tasks.map { it.copy(artifact = codec.encodeToString(proposal.copy(items = proposal.items.reversed()))) })
        assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(substituted, receipt.id, 1, setOf(second.itemId), newId()) }
        assertTrue(substituted.items.none { it.id == second.itemId }); assertTrue(substituted.dialogues.single().applications.isEmpty())
        val both = IntakeBodies.saveBodies(page, receipt.id, 1, setOf(first.itemId, second.itemId), newId()).snapshot
        val wrongRef = both.item(first.itemId).workSource!!.pieces.last(); val victim = both.item(second.itemId)
        val source = requireNotNull(victim.workSource); assertEquals(source.pieces.single().image, wrongRef.image)
        val swapped = victim.copy(workSource = source.copy(pieces = listOf(wrongRef)))
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(both.copy(items = both.items.filterNot { it.id == victim.id } + swapped)) }
    }
}
