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
import java.nio.file.Files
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
            val current = displayed(reopened, first.itemId).single(); val operation = newId(); val text = "等式两边不相等，不能从这里推出这一行。"
            val revised = tx(reopened) { ErrorFeedback.revise(it, current, ErrorCategory.REASONING, text, operation) }
            assertEquals(revised, ErrorFeedback.revise(revised, current, ErrorCategory.REASONING, text, operation))
            assertThrows(IllegalArgumentException::class.java) { ErrorFeedback.revise(revised, current, ErrorCategory.REASONING, "不是同一修订", operation) }
            assertThrows(IllegalArgumentException::class.java) { ErrorFeedback.reject(revised, current, newId()) }
            val offline = RecordCodec.decode(RecordCodec.encode(revised)); val correction = displayed(offline, first.itemId).single()
            assertEquals(text, correction.explanation); assertEquals(ReviewOrigin.USER_PROVIDED, correction.origin); assertEquals(ErrorCategory.REASONING, correction.category)
            assertEquals(reopened.items, offline.items); assertTrue(offline.events.isEmpty() && offline.methodAttempts.isEmpty() && offline.analyses.isEmpty())
            assertFalse(offline.dialogues.single().fields.single { it.id == current.fieldId }.evidenceAllowed)
            val rejection = newId(); val denied = tx(offline) { ErrorFeedback.reject(it, correction, rejection) }
            assertEquals(denied, ErrorFeedback.reject(denied, correction, rejection)); assertTrue(displayed(denied, first.itemId).isEmpty())
            assertEquals(denied, IntakeBodies.reuseSaved(denied, first.itemId)); assertEquals(1, server.requestCount)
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
            response.copy(errors = listOf(response.errors.single().copy(explanation = "这行写错了"))),
            response.copy(errors = listOf(response.errors.single().copy(segmentIds = listOf(student.id, newId())))),
            response.copy(errors = listOf(response.errors.single().copy(conditionQuote = right))))
        for (candidate in scenarios) {
            val result = cached(initial, candidate); assertEquals(wrong, result.items.single().text); assertTrue(displayed(result).isEmpty()); assertTrue(result.events.isEmpty())
        }
        for (collection in listOf(ItemCollection.SAVED, ItemCollection.NOTE)) {
            val other = start(item = Item(title = "非错题", collection = collection)); val saved = cached(other, proposal(other))
            assertTrue(displayed(saved).isEmpty()); assertTrue(saved.dialogues.single().fields.none { it.kind == ReviewKind.ERROR })
        }
    }

    @Test fun onlyDispatchedTypedWorkOrVerifiedImagesCanBeReusedOffline() {
        MockWebServer().use { server ->
            val initial = start(item = Item(text = wrong, work = work, workSource = TranscriptSource(TranscriptOrigin.MANUAL), collection = ItemCollection.WRONG), image = false, server = server)
            val snapshot = cached(initial, proposal(initial)); assertNull(displayed(snapshot).single().image)
            val receipt = snapshot.receipts.single(); val task = snapshot.tasks.single()
            assertTrue(displayed(TaskQueue.update(snapshot, task.copy(dispatchedWorkDigest = "0".repeat(64)))).isEmpty())
            assertTrue(displayed(TaskQueue.update(snapshot, task.copy(intakeDispatchStamp = ""))).isEmpty())
            assertTrue(displayed(Intakes.put(snapshot, receipt.copy(responseDigest = "0".repeat(64)))).isEmpty())
            assertTrue(displayed(Intakes.put(snapshot, receipt.copy(transcriptionAllowed = false))).isEmpty())
            assertTrue(displayed(Captures.begin(snapshot, snapshot.items.single())).isEmpty())
            assertTrue(displayed(snapshot.saveItem(snapshot.items.single().copy(work = "重新手填\nx=2"))).isEmpty())
            val noReceipt = Snapshot(items = snapshot.items.map { it.copy(currentIntakeId = null) }); assertTrue(displayed(noReceipt).isEmpty())
            val unmarked = start(item = initial.items.single().copy(currentIntakeId = null, workSource = null), image = false, server = server)
            assertTrue(displayed(cached(unmarked, proposal(unmarked))).isEmpty())
            for (label in listOf("老师的订正：", "作者不明：")) {
                val cited = start(item = initial.items.single().copy(currentIntakeId = null, work = "$label\nx=2"), image = false, server = server)
                assertTrue(displayed(cached(cited, proposal(cited))).isEmpty())
            }
            assertEquals(0, server.requestCount)
        }
    }

    private fun tx(snapshot: Snapshot, change: (Snapshot) -> Snapshot) = TaskQueue.reconcile(snapshot, change(snapshot)).also(Validation::snapshot)
    private fun applied(snapshot: Snapshot, id: String, state: ReviewState): Snapshot {
        val dialogue = snapshot.dialogues.last(); val marked = tx(snapshot) { Dialogues.decide(it, dialogue.id, id, state) }
        return tx(marked) { Dialogues.apply(it, dialogue.id, newId(), Dialogues.get(it, dialogue.id).revision, setOf(id)) }
    }

    private fun twoLines(): Snapshot {
        val initial = start(item = Item(title = "合成等式", collection = ItemCollection.WRONG, knowledge = listOf("等式变形")))
        val first = segment(initial); val second = first.copy(id = newId(), text = "x=3")
        val teacher = first.copy(id = newId(), role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER, text = "请代回验算")
        return cached(initial, proposal(initial).copy(segments = listOf(first, teacher, second), errors = listOf(error(0, wrong, first),
            error(0, wrong, second).copy(quote = "x=3", explanation = "把 x=3 代入 x+3=1，两边不等。"))))
    }

    @Test fun anExplicitPriorMemoryGrantIsRevisedInPlaceAndRetractedWithItsSourceOnly() {
        val initial = twoLines(); val first = displayed(initial).first(); val other = displayed(initial).last()
        assertTrue(initial.events.isEmpty()); assertEquals(3, other.lineNumber)
        val accepted = applied(initial, first.fieldId, ReviewState.CORRECT); val old = accepted.evidenceEvents().single(); assertEquals(first.eventId, old.id)
        val withMemory = accepted.copy(memories = listOf(Memory(itemId = first.itemId, text = "合成依据", eventIds = listOf(old.id))))
        val row = displayed(withMemory).first(); val op = newId(); val corrected = "原式左右不相等，此步等式变形不成立。"
        val revised = tx(withMemory) { ErrorFeedback.revise(it, row, ErrorCategory.REASONING, corrected, op) }
        val updated = revised.events.single(); assertEquals(old.id, updated.id); assertEquals(old.time, updated.time); assertTrue(corrected in updated.detail)
        assertTrue(revised.memories.isEmpty()); assertEquals(revised, ErrorFeedback.revise(revised, row, ErrorCategory.REASONING, corrected, op))
        assertEquals(initial.items.single().workSource, revised.items.single().workSource); assertEquals(initial.items.single().annotationSource, revised.items.single().annotationSource)
        val segment = revised.dialogues.single().fields.single { it.value.segment?.text == work }
        val denied = applied(revised, segment.id, ReviewState.UNSURE); assertEquals(listOf(other.quote), displayed(denied).map { it.quote })
        assertEquals("x=3", denied.items.single().work); assertEquals("请代回验算", denied.items.single().annotation)
        assertTrue(denied.evidenceEvents().isEmpty()); assertTrue(denied.events.single().excluded); assertTrue(old.id in denied.preferences.suppressedEventIds)
        assertEquals(LearningState.UNASSESSED, denied.learningState(row.itemId)); assertTrue(denied.knowledgeLinks.none { it.role == LinkRole.EVALUATED }); assertTrue(denied.methodAttempts.isEmpty())
        val masked = tx(revised) { Learning.excludeEvent(it, old.id) }; assertEquals(listOf(other.quote), displayed(masked).map { it.quote })
        val manual = tx(revised) { Assessments.reviseEvent(it, old.id, old.topicIds, EvidenceKind.CORRECTION, "手工保留的不同判断") }
        val revokedManual = tx(manual) { it.copy(preferences = it.preferences.copy(autoConsent = false)) }
        assertEquals(manual.events, revokedManual.events); assertEquals(EvidenceOrigin.USER_CORRECTION, revokedManual.events.single().origin)
        assertEquals(manual.events.single(), backup(accepted, manual).events.single()); assertTrue(displayed(reorganize(manual)).isEmpty())
        val revoked = tx(revised) { it.copy(preferences = it.preferences.copy(autoAnalysis = false)) }
        assertTrue(revoked.events.single().excluded); assertTrue(displayed(tx(revoked) { it.copy(preferences = it.preferences.copy(autoAnalysis = true)) }).isEmpty())
    }

    private fun reorganize(snapshot: Snapshot, change: (AnalysisProposal) -> AnalysisProposal = { it }): Snapshot {
        val source = snapshot.item(snapshot.receipts.last().sourceId); val open = tx(snapshot) { Captures.begin(it, source) }
        val edit = tx(open) { it.saveItem(source.copy(title = source.title + "·重整")) }; val next = tx(edit) { Captures.finish(it, source.id) }
        return cached(next, change(proposal(next)))
    }

    private fun backup(snapshot: Snapshot, local: Snapshot): Snapshot {
        val directory = Files.createTempDirectory("i12-error-synthetic").toFile()
        return try {
            snapshot.media.forEachIndexed { index, media -> directory.resolve(media.file).writeBytes(bytes[index]) }
            val output = ByteArrayOutputStream(); Backup.write(snapshot, directory, output)
            Backup.inspect(output.toByteArray().inputStream(), directory).use { KnowledgeRestoration.prepare(it.snapshot, local) }
        } finally { directory.deleteRecursively() }
    }

    @Test fun changedTaskIdsParaphrasesAndOlderBackupCannotResurrectAHumanDecision() {
        val original = twoLines(); val row = displayed(original).first(); val text = "本行代入后不等，是等式推理问题。"
        val revised = tx(original) { ErrorFeedback.revise(it, row, ErrorCategory.REASONING, text, newId()) }
        val older = backup(original, revised); val restoredField = older.dialogues.single().fields.single { it.id == row.fieldId }
        assertEquals(text, restoredField.value.error?.explanation); assertFalse(restoredField.evidenceAllowed); assertTrue(displayed(older).isEmpty())
        val negative = tx(revised) { ErrorFeedback.reject(it, displayed(it).first(), newId()) }
        for (snapshot in listOf(revised, negative, backup(negative, Snapshot()), older)) {
            val enabled = tx(snapshot) { it.copy(preferences = it.preferences.copy(autoAnalysis = true, autoConsent = true)) }
            val again = reorganize(enabled) { result -> result.copy(errors = result.errors.map { it.copy(explanation = "检查同一行发现代回的两边不相等。") }) }
            assertNotEquals(row.receiptId, again.receipts.last().id); assertEquals(work, again.items.single().work)
            assertTrue(displayed(again).isEmpty()); assertTrue(again.events.isEmpty()); assertTrue(again.methodAttempts.isEmpty())
        }
    }

    @Test fun evenExplicitErrorApprovalCannotTurnASiblingSegmentOrCorrectEquationIntoEvidence() {
        val initial = start(item = Item(title = "同页练习", collection = ItemCollection.WRONG, knowledge = listOf("等式变形")))
        val raw = proposal(initial, multi = true)
        val page = cached(initial, raw.copy(errors = listOf(raw.errors.first().copy(segmentIds = raw.segments.map { it.id }), raw.errors.last())))
        val receipt = page.receipts.single(); val saved = IntakeBodies.saveBodies(page, receipt.id, page.dialogues.single().revision, receipt.targets.map { it.itemId }.toSet(), newId()).snapshot
        var result = saved
        for (error in saved.dialogues.single().fields.filter { it.kind == ReviewKind.ERROR }) result = applied(result, error.id, ReviewState.CORRECT)
        for (target in receipt.targets) assertTrue(displayed(result, target.itemId).isEmpty())
        assertTrue(result.events.isEmpty()); assertTrue(result.methodAttempts.isEmpty())
        val memoryOff = tx(twoLines()) { it.copy(preferences = it.preferences.copy(memoryEnabled = false)) }
        val local = tx(memoryOff) { ErrorFeedback.revise(it, displayed(it).first(), ErrorCategory.REASONING, "这一步未保持等式。", newId()) }
        assertTrue(local.events.isEmpty()); assertEquals(2, displayed(local).size)
    }

    @Test fun recroppingInvalidatesTheOldQuoteAndLateCheckpointDoesNotRestoreIt() {
        val initial = start(); val snapshot = cached(initial, proposal(initial)); val row = displayed(snapshot).single(); val item = snapshot.items.single()
        val open = tx(snapshot) { Captures.begin(it, item) }; val pending = tx(open) { Captures.recrop(it, item.id, it.media.first().id) }
        val crop = CropSpec(CropRect(.3f, 0f, 1f, 1f)); val derived = pending.media.last().copy(id = newId(), file = "${newId()}.png", crop = crop)
        val changed = tx(pending) { Captures.confirmImage(it, it.pendingImages.single().id, derived, crop, false) }
        val closed = tx(changed) { Captures.finish(it, item.id) }; assertTrue(displayed(closed).isEmpty())
        val late = TaskResults.saveStage(closed, snapshot.tasks.single().id, "wire", snapshot.tasks.single().artifact, TaskStage.APPLY)
        assertEquals(closed, late); assertThrows(IllegalArgumentException::class.java) { ErrorFeedback.reject(late, row, newId()) }
        assertTrue(late.tasks.last().artifact.isEmpty()); assertTrue(late.events.isEmpty())
    }

    @Test fun distinguishesLegitimateStepsTrialValuesAndConcreteNonNumericConflicts() {
        val initial = start(); val source = segment(initial); val original = proposal(initial)
        fun rows(body: String, process: String, quote: String, condition: String, explanation: String): List<ErrorAttribution> {
            val part = source.copy(text = process); val candidate = error(0, condition, part).copy(quote = quote, explanation = explanation)
            return displayed(cached(initial, original.copy(items = listOf(OrganizedItem("", body)), segments = listOf(part), errors = listOf(candidate))))
        }
        assertTrue(rows("解方程：x+3=5。", "x+2=4", "x+2=4", "解方程：x+3=5。", "移项后两边不同。 ").isEmpty())
        assertTrue(rows(wrong, "先试取一个数\nx=2\n不满足，舍去", "x=2", wrong, "代回后两边不等。").isEmpty())
        assertTrue(rows(right, "$wrong\nx=2", "x=2", wrong, "代回后两边不等。").isEmpty())
        assertTrue(rows("x≠0", "x=2", "x=2", "x≠0", "把 x=2 代入 x≠0，声称分母为零，不能成立。").isEmpty())
        assertTrue(rows("x≥3", "x=2", "x=2", "x≥3", "代回不满足给定范围。").single().explanation.contains("不满足「≥」"))
        assertTrue(rows(wrong, "x=20", "x=2", wrong, "代回两边不等。").isEmpty())
        val condition = "函数在 A 点不连续"; val line = "A 点也可导"
        val explanation = "「$line」与「$condition」不相容：可导要求在该点连续，题设不满足这个必要条件。"
        assertEquals(explanation, rows(condition, line, line, condition, explanation).single().explanation)
        assertEquals(explanation, rows("合成条件：$condition。请判断这一步。", line, line, "", explanation).single().explanation)
        assertTrue(rows(condition, line, line, condition, "「$line」和「$condition」有矛盾，请再核对。").isEmpty())
        assertTrue(rows(condition, line, line, "另一个条件", explanation).isEmpty())
    }

    @Test fun pendingDirectoryAndMalformedIndividualCandidatesDoNotBlockTheSavedBodyOrGoodLine() {
        val initial = start(item = Item(title = "合成目录题", collection = ItemCollection.WRONG, knowledge = listOf("已存在的主题")))
        val node = initial.knowledgePoints.single(); val source = listOf(initial.items.single().id)
        val directory = KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ADD, "新建主题", source, localId = "@new", node = NodeDraft("上级", KnowledgeType.TOPIC)),
            KnowledgeChange(KnowledgeOperation.UPDATE, "移动已有节点", source, ref = node.id, expectedRevision = node.revision, node = NodeDraft(node.name, node.type, "@new"))), confidence = Confidence.SUPPORTED)
        val raw = codec.parseToJsonElement(codec.encodeToString(proposal(initial).copy(knowledgeChanges = directory))).jsonObject
        val response = JsonObject(raw + ("errors" to JsonArray(listOf(buildJsonObject { put("unrecognized", "合成无效字段") }) + raw.getValue("errors").jsonArray)))
        val id = initial.tasks.single().id; val saved = finish(TaskQueue.markDispatch(TaskQueue.claim(initial, id, "wire"), id, "wire"), response.toString())
        val proposal = saved.knowledgeProposals.single(); assertTrue(proposal.needsDecision); assertEquals(wrong, saved.items.single().text)
        val row = displayed(saved).single(); val revised = tx(saved) { ErrorFeedback.revise(it, row, row.category, "移项后代回，两边不相等。", newId()) }
        assertEquals(saved.knowledgeProposals, revised.knowledgeProposals); assertEquals(saved.knowledgePoints, revised.knowledgePoints); assertTrue(revised.events.isEmpty())
    }

    @Test fun reorderedChildrenWithNewIdsRespectTheEditedLineButNotAtTheExpenseOfAnotherQuestion() {
        val initial = start(); val response = proposal(initial, true)
        fun saveAll(page: Snapshot): Snapshot {
            val receipt = page.receipts.last(); return IntakeBodies.saveBodies(page, receipt.id, page.dialogues.last().revision, receipt.targets.map { it.itemId }.toSet(), newId()).snapshot
        }
        val page = saveAll(cached(initial, response)); val receipt = page.receipts.single(); val row = displayed(page, receipt.targets.first().itemId).single()
        val denied = tx(page) { ErrorFeedback.reject(it, row, newId()) }
        val again = saveAll(reorganize(denied) {
            val another = "x+3=0"; val first = segment(denied); val second = segment(denied, 1)
            it.copy(items = listOf(OrganizedItem("", another, printedNumber = "7"), OrganizedItem("", wrong, printedNumber = "7")), segments = listOf(first, second),
                errors = listOf(error(0, another, first), error(1, wrong, second).copy(explanation = "重新代入，这一步与条件不符。")))
        })
        val (other, protected) = again.receipts.last().targets; assertNotEquals(row.itemId, protected.itemId)
        assertEquals(2, displayed(again, other.itemId).single().lineNumber); assertTrue(displayed(again, protected.itemId).isEmpty())
        assertEquals(work, again.item(protected.itemId).work); assertTrue(again.events.isEmpty())
    }

    @Test fun legacyCacheWithNoSegmentIdsNeedsUniqueOriginalPieceAndProvenDispatch() {
        val initial = start(); val proposal = proposal(initial); val obj = codec.parseToJsonElement(codec.encodeToString(proposal)).jsonObject
        val response = JsonObject(obj + mapOf("errors" to JsonArray(listOf(JsonObject(obj.getValue("errors").jsonArray.single().jsonObject - setOf("segmentIds", "conditionQuote")))),
            "segments" to JsonArray(listOf(JsonObject(obj.getValue("segments").jsonArray.single().jsonObject - "id")))))
        val task = initial.tasks.single(); val saved = finish(TaskQueue.markDispatch(TaskQueue.claim(initial, task.id, "wire"), task.id, "wire"), response.toString())
        assertEquals("x=2", displayed(RecordCodec.decode(RecordCodec.encode(saved))).single().quote)
        val old = RecordCodec.decode(RecordCodec.encode(saved).map { record ->
            val omit = when (record.type) { "task" -> setOf("intakeDispatchStamp", "dispatchedWorkDigest"); "preferences" -> setOf("errorLineHolds"); "intake" -> setOf("responseDigest"); else -> emptySet() }
            if (omit.isEmpty()) record else record.copy(payload = JsonObject(codec.parseToJsonElement(record.payload).jsonObject - omit).toString())
        }); Validation.snapshot(old)
        assertTrue(displayed(old).isEmpty()); assertEquals(work, old.items.single().work); assertTrue(old.events.isEmpty())
    }
}
