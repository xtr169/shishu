package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.imageio.ImageIO

class I12ErrorAttributionTest {
    private val wrong = "x+3=1"
    private val right = "x+3=5"
    private val work = "记录等式\n  x=2  "
    private val bytes = (1..2).map { color -> ByteArrayOutputStream().use { output ->
        val bitmap = BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB); bitmap.setRGB(0, 0, color * 100)
        ImageIO.write(bitmap, "png", output); output.toByteArray()
    } }

    private fun start(item: Item = Item(title = "合成练习", collection = ItemCollection.WRONG), image: Boolean = true,
        protocol: Protocol = Protocol.RESPONSES, server: MockWebServer? = null): Snapshot {
        val provider = Provider(model = "synthetic", protocol = protocol, vision = true, stream = false,
            baseUrl = server?.url("/v1")?.toString() ?: "https://study.invalid/v1")
        val base = Snapshot(providers = listOf(provider), preferences = Preferences(autoConsent = true, autoAnalysis = true, defaultProviderId = provider.id))
        val media = bytes.map { Media(file = "${newId()}.png", size = it.size.toLong(), mime = "image/png",
            sha256 = MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { byte -> "%02x".format(byte) }) }
        val crop = CropSpec(CropRect(.25f, 0f, 1f, 1f)); val derived = media.last().copy(sourceId = media.first().id, crop = crop)
        return completeIntake(if (!image) base else base.copy(media = listOf(media.first(), derived), links = listOf(ItemMedia(item.id, media.first().id,
            effectiveMediaId = derived.id, choice = ImageChoice.CROPPED, crop = crop, cropVersion = 1))), item)
    }

    private fun segment(snapshot: Snapshot, position: Int = 0) = ImageSegment(mediaId = snapshot.media.first().id, role = MediaRole.WORK,
        author = ImageAuthor.STUDENT, text = work, problemIndex = position, attribution = "本题下方署名的原作答框", confidence = Confidence.SUPPORTED)
    private fun error(position: Int, condition: String, segment: ImageSegment?) = ErrorCandidate("等式变形", ErrorCategory.CALCULATION, "x=2",
        "把 x=2 代入 $condition，两边不相等。", if (segment == null) QuoteSource.STUDENT_WORK else QuoteSource.EXTRACTED_WORK,
        Confidence.SUPPORTED, listOfNotNull(segment?.id), position, condition)

    private fun proposal(snapshot: Snapshot, multi: Boolean = false): AnalysisProposal {
        val bodies = if (multi) listOf(wrong, right) else listOf(wrong)
        val segments = if (snapshot.media.isEmpty()) emptyList() else bodies.indices.map { segment(snapshot, it) }
        return AnalysisProposal(bodies.map { OrganizedItem("", it, printedNumber = "7") }, errors = bodies.mapIndexed { index, text -> error(index, text, segments.getOrNull(index)) },
            segments = segments, confidence = Confidence.SUPPORTED)
    }

    private fun finish(sent: Snapshot, raw: String): Snapshot {
        val task = sent.tasks.last(); val saved = TaskResults.saveStage(sent, task.id, "wire", raw, TaskStage.APPLY)
        val claimed = TaskQueue.claim(RecordCodec.decode(RecordCodec.encode(saved)), task.id, "local")
        return TaskQueue.reconcile(claimed, TaskResults.finish(claimed, task.id, "local")).also(Validation::snapshot)
    }
    private fun cached(start: Snapshot, response: AnalysisProposal): Snapshot {
        val id = start.tasks.last().id
        return finish(TaskQueue.markDispatch(TaskQueue.claim(start, id, "wire"), id, "wire"), codec.encodeToString(response))
    }
    private fun displayed(snapshot: Snapshot, item: String = snapshot.items.single().id) = ErrorAttributions.forItem(snapshot, item)

    private fun oneRequest(protocol: Protocol) = runBlocking {
        MockWebServer().use { server ->
            val initial = start(protocol = protocol, server = server); val task = initial.tasks.single()
            val raw = codec.encodeToString(proposal(initial, multi = true))
            server.enqueue(MockResponse().setBody(buildJsonObject {
                if (protocol == Protocol.CHAT) putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop") } }
                else { put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "message"); putJsonArray("content") { addJsonObject { put("type", "output_text"); put("text", raw) } } } } }
            }.toString()))
            var sent = TaskQueue.claim(initial, task.id, "wire")
            val images = ImagePayloads.encode(sent, requireNotNull(task.itemId)) { media -> bytes[initial.media.indexOf(media)] }
            val response = AnalysisPipeline.request(sent, task, ProviderApi(true), "synthetic-only", images, {}) { sent = TaskQueue.markDispatch(sent, task.id, "wire") }
            val page = finish(sent, response); val receipt = page.receipts.single(); val (first, second) = receipt.targets
            val saved = IntakeBodies.saveBodies(page, receipt.id, page.dialogues.single().revision, setOf(first.itemId), newId()).snapshot
            val row = displayed(saved, first.itemId).single()
            assertEquals(2, row.lineNumber); assertEquals("  x=2  ", row.line); assertEquals("x=2", row.quote); assertEquals(wrong, row.condition)
            assertEquals(ReviewOrigin.AI_CANDIDATE, row.origin); assertTrue(row.explanation.contains("左边为 5，右边为 1")); assertEquals(initial.media.last().id, row.image?.effectiveMediaId)
            val field = saved.dialogues.single().fields.single { it.id == row.fieldId }; assertEquals(ReviewState.PENDING, field.applied); assertFalse(field.evidenceAllowed)
            assertTrue(saved.items.none { it.id == second.itemId }); assertTrue(saved.events.isEmpty()); assertTrue(saved.analyses.isEmpty())
            val both = IntakeBodies.saveBodies(saved, receipt.id, saved.dialogues.single().revision, setOf(second.itemId), newId()).snapshot
            assertEquals(work, both.item(second.itemId).work); assertTrue(displayed(both, second.itemId).isEmpty())
            val reopened = RecordCodec.decode(RecordCodec.encode(both)); assertEquals(reopened, IntakeBodies.reuseSaved(reopened, first.itemId))
            repeat(3) { assertEquals(row.line, displayed(reopened, first.itemId).single().line) }
            assertTrue(reopened.events.isEmpty() && reopened.methodAttempts.isEmpty()); assertEquals(1, server.requestCount)
        }
    }
    @Test fun responsesShowsOnlyTheSavedStudentsWrongLineWithoutConfirmation() = oneRequest(Protocol.RESPONSES)
    @Test fun chatUsesTheSameGroundingAndDoesNotRetryOnRead() = oneRequest(Protocol.CHAT)

    @Test fun wrongCategoryAndMatchingWordsAloneDoNotProveAnError() {
        val initial = start(); val response = proposal(initial); val student = response.segments.single()
        val scenarios = listOf(response.copy(segments = emptyList()),
            response.copy(segments = listOf(student.copy(role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER))),
            response.copy(segments = listOf(student.copy(author = ImageAuthor.UNKNOWN))),
            response.copy(segments = listOf(student.copy(problemIndex = null))),
            response.copy(segments = listOf(student.copy(confidence = Confidence.PENDING))),
            response.copy(segments = listOf(student.copy(text = "$work\nx=2"))),
            response.copy(errors = listOf(response.errors.single().copy(quote = "x=−2"))),
            response.copy(errors = listOf(response.errors.single().copy(source = QuoteSource.STUDENT_WORK))),
            response.copy(errors = listOf(response.errors.single().copy(explanation = "粗心"))),
            response.copy(errors = listOf(response.errors.single().copy(segmentIds = listOf(student.id, newId())))),
            response.copy(errors = listOf(response.errors.single().copy(conditionQuote = right))))
        for (candidate in scenarios) {
            val result = cached(initial, candidate); assertEquals(wrong, result.items.single().text); assertTrue(displayed(result).isEmpty()); assertTrue(result.events.isEmpty())
        }
        for (collection in listOf(ItemCollection.SAVED, ItemCollection.NOTE)) {
            val other = start(item = Item(title = "非错题", collection = collection)); assertTrue(displayed(cached(other, proposal(other))).isEmpty())
        }
    }

    @Test fun onlyDispatchedTypedWorkOrVerifiedImagesCanBeReusedOffline() {
        MockWebServer().use { server ->
            val initial = start(item = Item(text = wrong, work = work, collection = ItemCollection.WRONG), image = false, server = server)
            val snapshot = cached(initial, proposal(initial)); assertNull(displayed(snapshot).single().image)
            val receipt = snapshot.receipts.single(); val task = snapshot.tasks.single()
            assertTrue(displayed(TaskQueue.update(snapshot, task.copy(dispatchedWorkDigest = "0".repeat(64)))).isEmpty())
            assertTrue(displayed(TaskQueue.update(snapshot, task.copy(intakeDispatchStamp = ""))).isEmpty())
            assertTrue(displayed(Intakes.put(snapshot, receipt.copy(responseDigest = "0".repeat(64)))).isEmpty())
            assertTrue(displayed(Intakes.put(snapshot, receipt.copy(transcriptionAllowed = false))).isEmpty())
            assertTrue(displayed(Captures.begin(snapshot, snapshot.items.single())).isEmpty())
            assertTrue(displayed(snapshot.saveItem(snapshot.items.single().copy(work = "重新手填\nx=2"))).isEmpty())
            val noReceipt = Snapshot(items = snapshot.items.map { it.copy(currentIntakeId = null) }); assertTrue(displayed(noReceipt).isEmpty())
            assertEquals(0, server.requestCount)
        }
    }
}
