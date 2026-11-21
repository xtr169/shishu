package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class I12StudentWorkTest {
    private val wrong = "  x−2=−4\nx=2  "
    private fun start(server: MockWebServer? = null, item: Item = Item(title = "合成作业页")): Snapshot {
        val provider = Provider(model = "synthetic", baseUrl = server?.url("/v1").toString(), protocol = Protocol.CHAT, stream = false, vision = true)
        val media = listOf("甲", "乙").map { Media(file = "${newId()}.png", sha256 = transcriptDigest(it), size = it.toByteArray().size.toLong(), mime = "image/png") }
        return completeIntake(Snapshot(providers = listOf(provider), preferences = Preferences(defaultProviderId = provider.id, autoAnalysis = true, autoConsent = true),
            media = media, links = media.mapIndexed { order, image -> ItemMedia(item.id, image.id, effectiveMediaId = image.id, choice = ImageChoice.WHOLE, order = order) }), item)
    }

    private fun proposal(s: Snapshot, multi: Boolean = false): AnalysisProposal {
        val media = s.media
        fun part(image: Int, role: MediaRole, author: ImageAuthor, text: String, position: Int? = 0) = ImageSegment(mediaId = media[image].id,
            role = role, author = author, text = text, problemIndex = position, attribution = "该小题的署名作答框或批改框", confidence = Confidence.SUPPORTED)
        val parts = (if (multi) listOf("甲的题干", "乙的题干") else listOf("合成题干")).map { OrganizedItem("", it, printedNumber = "6") }
        val work = part(0, MediaRole.WORK, ImageAuthor.STUDENT, wrong)
        return AnalysisProposal(parts, extractedWork = "不能使用的合并概括", confidence = Confidence.SUPPORTED, segments = listOf(
            part(1, MediaRole.WORK, ImageAuthor.STUDENT, "又写一行"), work, work.copy(id = newId()),
            part(0, MediaRole.ANNOTATION, ImageAuthor.TEACHER, "x=−2"), part(0, MediaRole.WORK, ImageAuthor.UNKNOWN, "作者不清"),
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
        assertTrue(dialogue.fields.any { it.value.segment?.text == "作者不清" }); assertTrue(dialogue.applications.isEmpty())
        assertTrue(saved.events.isEmpty() && saved.methodAttempts.isEmpty()); assertFalse(ImageInputs.fullText(saved, item.id).contains(wrong))
        assertEquals(saved, IntakeBodies.reuseSaved(RecordCodec.decode(RecordCodec.encode(saved)), item.id))
    }

    @Test fun oneAuthorizedRequestThenTwoBodyTransactionsAndRepeatedReadsDoNotSendAgain() = runBlocking {
        MockWebServer().use { server ->
            val start = start(server); val task = start.tasks.single(); val raw = codec.encodeToString(proposal(start, true))
            server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { add(buildJsonObject {
                putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop")
            }) } }.toString()))
            var sent = TaskQueue.claim(start, task.id, "wire")
            val images = ImagePayloads.encode(sent, requireNotNull(task.itemId)) { (if (it == start.media.first()) "甲" else "乙").toByteArray() }
            val result = AnalysisPipeline.request(sent, task, ProviderApi(true), "synthetic-only", images, {}) { sent = TaskQueue.markDispatch(sent, task.id, "wire") }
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
            assertEquals(loaded, Dialogues.open(loaded, receipt.sourceId, task.id)); assertTrue(loaded.events.isEmpty() && loaded.methodAttempts.isEmpty()); assertEquals(1, server.requestCount)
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
}
