package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO

class I12DefaultAdoptionTest {
    private class Page(val consent: Boolean = true, val memory: Boolean = true) : AutoCloseable {
        val dir = Files.createTempDirectory("three-problems-").toFile()
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val topic = KnowledgePoint(name = "等式变形")
        val move = KnowledgePoint(name = "移项法", type = KnowledgeType.METHOD, methods = "移项后比较等式两侧")
        val square = KnowledgePoint(name = "配方法", type = KnowledgeType.METHOD, methods = "配成完全平方式")
        val protected = KnowledgePoint(name = "作差法", type = KnowledgeType.METHOD)
        val page = Item(title = "合成的三题原页", collection = ItemCollection.WRONG)
        val provider = Provider(baseUrl = "http://127.0.0.1:${server.port}/v1", protocol = Protocol.CHAT, model = "fixture", vision = true, stream = false)
        val store = IntakeSqliteStore(Snapshot(knowledgePoints = listOf(topic, move, square, protected), providers = listOf(provider), preferences = Preferences(
            defaultProviderId = provider.id, autoAnalysis = consent, autoConsent = consent, memoryEnabled = memory)))
        val step = "我用了提示\n我用移项法，移项时不会判断常数项的符号。\nx=2"
        val sibling = "用配方法，配成 (x+1)²=4"
        val crop = CropSpec(CropRect(.125f, 0f, 1f, 1f))
        val image = BufferedImage(320, 210, BufferedImage.TYPE_INT_RGB).apply { createGraphics().let { pen -> try {
            pen.color = Color.WHITE; pen.fillRect(0, 0, width, height); pen.color = Color.BLUE; pen.fillRect(0, 0, 38, height)
            for (position in 0..2) {
                val top = 24 + position * 60; pen.color = Color.BLACK; pen.drawString("${5 + position}.   x+3=${1 + 4 * position}", 50, top)
                pen.drawString("x=${2 + position}", 62, top + 17); pen.color = Color.RED; pen.drawString("check!", 150, top + 22)
            }
        } finally { pen.dispose() } } }
        val original = dir.resolve("${newId()}.png").let { file -> ImageIO.write(image, "png", file); Media(file = file.name, size = file.length(), sha256 = Backup.sha(file), mime = "image/png") }
        val derived = DerivedImageStore.write(dir, original, crop) { output -> ImageIO.write(image.getSubimage(40, 0, 280, 210), "png", output) }
        val raw: AnalysisProposal
        init {
            val draft = store.change { Captures.begin(it, page) }
            val reserve = store.change { Captures.reserve(it, draft.items.single().id, listOf("content://synthetic/5-6-7")) }
            val pending = reserve.pendingImages.single().id
            store.change { Captures.copied(it, pending, original) }; store.change { Captures.confirmImage(it, pending, derived, crop, false) }
            val parts = (5..7).map { number -> OrganizedItem("练习 $number", "求方程的解。\nx+3=${1 + 4 * (number - 5)}", printedNumber = number.toString(),
                knowledge = listOf(topic.id), methods = if (number == 5) listOf(move.id, square.id) else emptyList()) }
            fun segment(pos: Int, role: MediaRole, text: String) = ImageSegment(mediaId = original.id, problemIndex = pos, role = role, text = text,
                author = when (role) { MediaRole.WORK -> ImageAuthor.STUDENT; MediaRole.ANNOTATION -> ImageAuthor.TEACHER; else -> ImageAuthor.UNKNOWN },
                attribution = "第${pos + 5}题对应的印刷题框、学生署名栏或教师批注栏", confidence = Confidence.SUPPORTED)
            val pieces = parts.flatMapIndexed { pos, part -> listOf(segment(pos, MediaRole.QUESTION, part.text),
                segment(pos, MediaRole.WORK, if (pos == 0) step else "记录${pos + 5}题的过程"), segment(pos, MediaRole.ANNOTATION, "老师批注${pos + 5}")) } + segment(0, MediaRole.WORK, sibling)
            raw = AnalysisProposal(parts, confidence = Confidence.SUPPORTED, segments = pieces,
                errors = listOf(ErrorCandidate(topic.name, ErrorCategory.CALCULATION, "x=2", "把 x=2 代入 x+3=1，两边不相等。", QuoteSource.EXTRACTED_WORK,
                    Confidence.SUPPORTED, listOf(pieces[1].id), 0, "x+3=1")),
                methodObservations = listOf(MethodObservation(0, "5", move.id, pieces[1].id, step.lines()[1], MethodOutcome.BLOCKED, "学生移项时不会判断常数项的符号"),
                    MethodObservation(0, "5", square.id, pieces.last().id, sibling, MethodOutcome.UNASSESSED, "学生写出了配成完全平方式的过程")))
        }
        fun finish() = store.change { Captures.finish(it, page.id) }
        fun receive(proposal: AnalysisProposal = raw): Snapshot = runBlocking {
            val ready = finish(); val task = ready.tasks.last(); val claimed = store.change { TaskQueue.claim(it, task.id, "wire", expectedGeneration = task.generation, expectedStage = TaskStage.REQUEST) }
            val images = ImagePayloads.encode(claimed, page.id) { dir.resolve(it.file).readBytes() }
            server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", codec.encodeToString(proposal)) }; put("finish_reason", "stop") } } }.toString()))
            val artifact = AnalysisPipeline.request(claimed, task, ProviderApi(true), "synthetic-only", images, {}) { store.change { TaskQueue.markDispatch(it, task.id, "wire", task) } }
            val sent = server.takeRequest().body.readUtf8(); assertTrue(images.single() in sent); assertFalse(Base64.getEncoder().encodeToString(dir.resolve(original.file).readBytes()) in sent)
            store.change { TaskResults.saveStage(it, task.id, "wire", artifact, TaskStage.APPLY) }; store.change(TaskQueue::recover)
            store.change { TaskQueue.claim(it, task.id, "disk") }; store.change { TaskResults.finish(it, task.id, "disk") }
        }
        fun backup(snapshot: Snapshot, current: Snapshot = Snapshot()): Snapshot {
            val portable = snapshot.copy(providers = listOf(provider.copy(baseUrl = "https://synthetic.invalid/v1")))
            val output = ByteArrayOutputStream(); Backup.write(portable, dir, output)
            return Backup.inspect(output.toByteArray().inputStream(), dir).use { KnowledgeRestoration.prepare(it.snapshot, current) }
        }
        override fun close() { store.close(); server.close(); dir.deleteRecursively() }
    }

    private fun Snapshot.command(anchor: String, change: IntakeChange): IntakeCorrection {
        val view = LibraryProjector().update(this).intakes.getValue(anchor); assertEquals(anchor, view.revisionAnchor)
        val receipt = requireNotNull(IntakeRevisions.forItem(this, view.revisionAnchor!!)); val dialogue = dialogues.single { it.sourceTaskId == receipt.taskId }
        return IntakeCorrection(receipt.id, dialogue.revision, anchor, change)
    }
    private fun Snapshot.segment(text: String) = dialogues.single().fields.single { it.value.segment?.text == text }

    @Test fun finishOnceThenReadThreeRealRecordsTheirAuthorsAndCropWithoutAnApproval() {
        Page().use { fixture ->
            fixture.receive(); val stored = fixture.store.read(); val receipt = stored.receipts.single(); val dialogue = stored.dialogues.single()
            assertTrue(IntakeRevisions.writable(stored, receipt, dialogue))
            val route = StudyNavState().push(Place.CAPTURE, fixture.page.id).endCapture(fixture.page.id, true)
            assertEquals(Address(Place.ITEM, receipt.sourceId), route.current)
            val library = LibraryProjector().update(stored); val result = library.intakes.getValue(route.current.id!!)
            assertEquals("已收 3 道", result.summary); assertEquals(IntakeAction.READ, result.action); assertFalse(result.attention)
            assertEquals(receipt.targets.map { it.itemId }, result.openIds); assertEquals(3, result.openIds.size); assertTrue(dialogue.applications.isEmpty() && receipt.revisions.isEmpty())
            for ((index, id) in result.openIds.withIndex()) {
                val item = stored.item(id); assertEquals(id, library.index.search(SearchFilter(query = "第${index + 5}题")).single().item.id)
                assertEquals(fixture.raw.items[index].title, item.title); assertEquals(fixture.raw.items[index].text, item.text); assertTrue(item.aiFilledText && item.aiFilledTitle && item.answer.isEmpty())
                assertEquals(if (index == 0) fixture.step + "\n" + fixture.sibling else "记录${index + 5}题的过程", item.work); assertEquals("老师批注${index + 5}", item.annotation)
                assertEquals(TranscriptOrigin.AUTOMATIC, item.workSource!!.origin); assertEquals(listOf(receipt.sourceId), item.sourceIds)
                assertEquals(receipt.images.single(), item.workSource.pieces.first().image); assertEquals(fixture.original.id, receipt.images.single().mediaId)
                assertEquals(fixture.derived.id, stored.links.single { it.itemId == id }.effectiveMediaId); assertEquals(id, library.intakes.getValue(id).revisionAnchor)
                assertTrue(library.index.rows.getValue(id).points.any { it.id == fixture.topic.id }); assertEquals(ReviewState.PENDING, IntakeBodies.text(dialogue, index).applied)
            }
            assertEquals(TaskStatus.COMPLETED, stored.tasks.single().status); assertTrue(stored.events.isEmpty()); assertEquals(2, AutomaticMethods.visible(stored).single().performances.size)
            assertTrue(AutomaticMethods.visible(stored).single().performances.none { it.confirmed }); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun doubtfulButLegibleWorkIsLabelledAndUnassignedFragmentsStayOnPageOnly() {
        Page().use { fixture ->
            val raw = fixture.raw; val pieces = raw.segments.map { if (it.text == fixture.step) it.copy(legible = true, confidence = Confidence.PENDING) else it }
            val unclear = pieces[1].copy(id = newId(), text = "[模糊]", author = ImageAuthor.UNKNOWN, problemIndex = null, confidence = Confidence.PENDING)
            val parts = raw.items.mapIndexed { pos, part -> if (pos != 2) part else part.copy(boundaryClear = false, text = "", uncertainty = "分界读不清") }
            val saved = fixture.receive(raw.copy(items = parts, segments = pieces + unclear)); val receipt = saved.receipts.single(); val (five, six, seven) = receipt.targets
            assertEquals(setOf(five.itemId, six.itemId), IntakeProjector.all(saved).getValue(receipt.sourceId).openIds.toSet()); assertTrue(saved.items.none { it.id == seven.itemId })
            assertEquals(BodyState.PENDING, seven.body); assertEquals(TaskStatus.COMPLETED, saved.tasks.single().status); assertTrue(saved.segment(unclear.text).id in receipt.localSegments)
            assertEquals("已收 2 道，原页有 2 处未辨明", IntakeProjector.all(saved).getValue(receipt.sourceId).summary)
            assertTrue(saved.item(five.itemId).transcriptLabel(ReviewKind.WORK).contains("存疑")); assertTrue(fixture.step in saved.item(five.itemId).work); assertTrue(saved.items.none { unclear.text in it.work })
            assertTrue(ErrorAttributions.forItem(saved, five.itemId).isEmpty()); assertEquals(listOf(fixture.square.id), AutomaticMethods.visible(saved).single().performances.map { it.methodId }); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun movingAStudentLineAndChangingItsAuthorWithdrawsOnlyItsOwnEvidence() {
        Page().use { fixture ->
            val adopted = fixture.receive(); val (five, six, seven) = adopted.receipts.single().targets; val field = adopted.segment(fixture.step); val original = requireNotNull(field.value.segment)
            val row = ErrorAttributions.forItem(adopted, five.itemId).single(); assertEquals("x=2", row.quote)
            val method = adopted.dialogues.single().fields.single { it.kind == ReviewKind.METHODS && it.problem == 0 }
            fixture.store.change { MethodCatalog.link(it, five.itemId, fixture.protected.id, false) }
            fixture.store.change { Dialogues.edit(it, row.dialogueId, method.id, ReviewValue(labels = method.value.labels + fixture.protected.id)) }
            val marked = fixture.store.change { Dialogues.decide(it, row.dialogueId, row.fieldId, ReviewState.CORRECT) }
            val confirmation = ReviewConfirmation.freeze(marked.dialogues.single(), setOf(row.fieldId, method.id)); val partial = fixture.store.confirm(confirmation)
            assertEquals(ReviewDisposition.WRITTEN, partial.results.getValue(row.fieldId).disposition); assertEquals(ReviewDisposition.BLOCKED, partial.results.getValue(method.id).disposition)
            val saved = fixture.store.read(); assertTrue(saved.evidenceEvents().any { it.id == row.eventId }); assertEquals(1, Mastery.estimate(saved, fixture.move.id)!!.steps.size)
            val attempt = AutomaticMethods.visible(saved).single()
            val request = saved.command(five.itemId, IntakeChange.Field(field.id, ReviewValue(segment = original.copy(problemIndex = six.position, attribution = "学生对照第6题的署名栏修正"))))
            val result = fixture.store.correct(request); val moved = fixture.store.read(); val writes = fixture.store.writes
            assertEquals(setOf(five.itemId, six.itemId), result.affected.toSet()); assertEquals(fixture.sibling, moved.item(five.itemId).work); assertTrue(fixture.step in moved.item(six.itemId).work)
            assertEquals(saved.item(seven.itemId), moved.item(seven.itemId)); assertEquals(saved.links.filter { it.itemId == seven.itemId }, moved.links.filter { it.itemId == seven.itemId })
            assertTrue(ErrorAttributions.forItem(moved, five.itemId).isEmpty() && ErrorAttributions.forItem(moved, six.itemId).isEmpty()); assertTrue(AutomaticMethods.visible(moved, six.itemId).isEmpty())
            assertTrue(moved.events.single { it.id == row.eventId }.excluded); assertTrue(Mastery.estimate(moved, fixture.move.id)!!.steps.isEmpty()); assertEquals(partial, fixture.store.confirm(confirmation))
            val retained = AutomaticMethods.visible(moved, five.itemId).single(); assertEquals(attempt.id, retained.id); assertEquals(attempt.time, retained.time); assertEquals(listOf(fixture.square.id), retained.performances.map { it.methodId })
            assertEquals(result, fixture.store.correct(request)); assertEquals(writes, fixture.store.writes)
            val teacher = moved.segment(fixture.step); val after = teacher.value.segment!!.copy(role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER)
            assertThrows(IllegalArgumentException::class.java) { fixture.store.correct(request.copy(change = IntakeChange.Field(teacher.id, ReviewValue(segment = after)))) }
            fixture.store.correct(moved.command(six.itemId, IntakeChange.Field(teacher.id, ReviewValue(segment = after), replaceLocked = true)))
            val corrected = fixture.store.read(); assertFalse(fixture.step in corrected.item(six.itemId).work); assertTrue(fixture.step in corrected.item(six.itemId).annotation)
            val history = corrected.dialogues.single().applications; assertEquals(partial, history.first()); assertEquals(original, history[1].changes.single().before.segment); assertEquals(after, history.last().changes.single().after.segment)
            assertEquals(1, corrected.methodAttempts.size); val restored = fixture.backup(corrected); assertEquals(history, restored.dialogues.single().applications); assertEquals(corrected.receipts.single().revisions, restored.receipts.single().revisions)
            assertEquals(corrected.item(six.itemId).annotationSource, restored.item(six.itemId).annotationSource); assertThrows(IllegalArgumentException::class.java) { fixture.backup(saved, corrected) }; assertEquals(1, fixture.server.requestCount)
            assertFalse(IntakeRevisions.writable(restored, restored.receipts.single(), restored.dialogues.single()))
            val relabelled = corrected.copy(dialogues = corrected.dialogues.map { review -> review.copy(applications = review.applications.map { app ->
                if (app.id != result.id) app else app.copy(changes = app.changes.map { it.copy(reason = "不同的历史出处") }) }) })
            assertThrows(IllegalArgumentException::class.java) { fixture.backup(relabelled, corrected) }
        }
    }

    @Test fun splitMergeNumberAndTheirInversesKeepIdsAndDoNotInventLearning() {
        Page().use { fixture ->
            val saved = fixture.receive(); val (five, six, seven) = saved.receipts.single().targets; val before = saved.item(six.itemId).text
            val split = fixture.store.correct(saved.command(six.itemId, IntakeChange.Split(before.indexOf('\n') + 1, "8"))); val separated = fixture.store.read(); val newItem = requireNotNull(split.other)
            assertEquals("x+3=5", separated.item(newItem).text); assertEquals("求方程的解。", separated.item(six.itemId).text); assertEquals(listOf(fixture.page.id), separated.item(newItem).sourceIds)
            assertTrue(separated.links.filter { it.itemId in setOf(six.itemId, newItem) }.flatMap { it.segments }.none { it.text == before })
            fixture.store.correct(separated.command(six.itemId, IntakeChange.Undo(split.id))); val together = fixture.store.read()
            assertEquals(before, together.item(six.itemId).text); assertTrue(together.item(newItem).archived); assertFalse(newItem in IntakeProjector.all(together).getValue(fixture.page.id).openIds)
            assertTrue(together.item(six.itemId).aiFilledText); assertEquals(ReviewState.PENDING, IntakeBodies.text(together.dialogues.single(), six.position).applied)
            assertTrue(together.links.single { it.itemId == six.itemId }.segments.any { it.text == before })
            val renumber = fixture.store.correct(together.command(seven.itemId, IntakeChange.Number("9"))); val nine = fixture.store.read()
            assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(nine, saved.receipts.single().id, renumber.revision, setOf(seven.itemId), renumber.id) }
            assertEquals(seven.itemId, LibraryProjector().update(nine).index.search(SearchFilter(query = "第9题")).single().item.id)
            fixture.store.correct(nine.command(seven.itemId, IntakeChange.Undo(renumber.id))); val priorMerge = fixture.store.read()
            val merge = fixture.store.correct(priorMerge.command(seven.itemId, IntakeChange.Merge(five.itemId))); val merged = fixture.store.read()
            assertTrue(merged.item(seven.itemId).archived); assertTrue(saved.item(seven.itemId).work in merged.item(five.itemId).work); assertEquals(five.itemId, merged.receipts.single().targets[2].mergedInto)
            fixture.store.correct(merged.command(five.itemId, IntakeChange.Undo(merge.id))); val restored = fixture.store.read()
            assertFalse(restored.item(seven.itemId).archived); assertEquals(saved.item(seven.itemId).work, restored.item(seven.itemId).work); assertEquals(saved.item(five.itemId).text, restored.item(five.itemId).text)
            assertEquals(saved.methodAttempts.map { it.id }, restored.methodAttempts.map { it.id }); assertEquals(6, restored.receipts.single().revisions.size); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun moveReplaysAnOriginalTargetSpecificObservationOnlyInTheExistingSitting() {
        Page().use { fixture ->
            val raw = fixture.raw; val sixthWork = raw.segments.single { it.text == "记录6题的过程" }.copy(text = fixture.sibling)
            val moveLine = raw.segments.single { it.text == fixture.step }.copy(text = fixture.step.lines()[1])
            val observations = raw.methodObservations + raw.methodObservations[1].copy(problemIndex = 1, printedNumber = "6", segmentId = sixthWork.id) +
                raw.methodObservations[0].copy(problemIndex = 1, printedNumber = "6", reason = "对题干 x+3=5，学生移项时不会判断常数项的符号")
            val saved = fixture.receive(raw.copy(segments = raw.segments.map { when (it.id) { sixthWork.id -> sixthWork; moveLine.id -> moveLine; else -> it } }, methodObservations = observations))
            val (five, six, seven) = saved.receipts.single().targets; val before = AutomaticMethods.visible(saved, six.itemId).single()
            assertEquals(listOf(fixture.square.id), before.performances.map { it.methodId }); val field = saved.segment(moveLine.text)
            val command = saved.command(five.itemId, IntakeChange.Field(field.id, ReviewValue(segment = field.value.segment!!.copy(problemIndex = 1, attribution = "学生核对第6题的作答框"))))
            fixture.store.correct(command); val after = fixture.store.read(); val sitting = AutomaticMethods.visible(after, six.itemId).single()
            assertEquals(before.id to before.time, sitting.id to sitting.time); assertEquals(saved.methodAttempts.map { it.id }.toSet(), after.methodAttempts.map { it.id }.toSet())
            assertEquals(setOf(fixture.move.id, fixture.square.id), sitting.performances.map { it.methodId }.toSet())
            val replay = sitting.performances.single { it.methodId == fixture.move.id }; assertEquals(six.itemId, replay.source!!.targetId); assertEquals(field.id, replay.source.fieldId)
            assertEquals(MethodOutcome.BLOCKED, replay.outcome); assertFalse(replay.confirmed); assertEquals(saved.item(seven.itemId), after.item(seven.itemId)); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun assigningThenRestoringAnUnknownFragmentRestoresItsOriginalLocalStatus() {
        Page().use { fixture ->
            val raw = fixture.raw; val unknown = raw.segments[1].copy(id = newId(), text = "边角的一行", role = MediaRole.UNKNOWN, author = ImageAuthor.UNKNOWN,
                confidence = Confidence.PENDING, attribution = "", problemIndex = null)
            val saved = fixture.receive(raw.copy(segments = raw.segments + unknown)); val receipt = saved.receipts.single(); val six = receipt.targets[1]
            val field = saved.segment(unknown.text); assertTrue(field.id in receipt.localSegments)
            val assigned = unknown.copy(cropVersion = field.value.segment!!.cropVersion, problemIndex = 1, role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER, attribution = "学生对照第6题教师批注栏")
            val edit = fixture.store.correct(saved.command(receipt.sourceId, IntakeChange.Field(field.id, ReviewValue(segment = assigned)))); val attributed = fixture.store.read()
            assertTrue(unknown.text in attributed.item(six.itemId).annotation); assertFalse(field.id in attributed.receipts.single().localSegments)
            fixture.store.correct(attributed.command(six.itemId, IntakeChange.Undo(edit.id))); val restored = fixture.backup(fixture.store.read()); val prior = restored.segment(unknown.text)
            assertEquals(field.value, prior.value); assertEquals(field.applied, prior.applied); assertEquals(field.origin, prior.origin); assertFalse(prior.locked)
            assertTrue(field.id in restored.receipts.single().localSegments); assertEquals(saved.item(six.itemId).annotation, restored.item(six.itemId).annotation)
            assertEquals(saved.methodAttempts, restored.methodAttempts); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun wrongCropAndContradictedManualBindingAreLocalAndCannotLeakIntoAnotherBody() {
        Page().use { fixture ->
            val raw = fixture.raw; val pinned = raw.segments[1].copy(role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER, text = "我已标为第5题的批注")
            fixture.store.change { Captures.correct(it, fixture.page.id, fixture.original.id, MediaRole.MIXED, listOf(pinned)) }
            val wrong = raw.segments[0].copy(id = newId(), text = "之前裁剪的条件", cropVersion = 9, legible = true)
            val proposal = raw.copy(items = raw.items.mapIndexed { pos, part -> if (pos == 1) part.copy(text = part.text + "\n学生：" + fixture.step + "\n（" + wrong.text + "）") else part },
                segments = raw.segments.map { if (it.id == pinned.id) it.copy(problemIndex = 1, role = MediaRole.QUESTION, author = ImageAuthor.UNKNOWN) else it } + wrong)
            val saved = fixture.receive(proposal); val receipt = saved.receipts.single(); val (five, six, seven) = receipt.targets
            assertEquals(3, IntakeProjector.all(saved).getValue(receipt.sourceId).openIds.size); assertEquals(raw.items[1].text, saved.item(six.itemId).text)
            assertFalse(saved.items.any { wrong.text in it.text || fixture.step in it.text || fixture.step in it.work }); assertEquals(fixture.sibling, saved.item(five.itemId).work)
            for (text in listOf(pinned.text, wrong.text)) assertTrue(saved.segment(text).id in receipt.localSegments)
            assertEquals(0, saved.segment(pinned.text).problemIndex()); assertTrue(saved.segment(pinned.text).locked); assertEquals(raw.items[2].text, saved.item(seven.itemId).text)
            assertEquals("记录7题的过程", saved.item(seven.itemId).work); assertEquals(1, fixture.server.requestCount)
        }
    }

    @Test fun rejectedLockedOrRecroppedMaterialAndOldCallbackCannotOverwriteTheStoredResult() {
        Page().use { fixture ->
            val uncertain = fixture.receive(fixture.raw.copy(items = fixture.raw.items.mapIndexed { index, part -> if (index == 2) part.copy(boundaryClear = false) else part }))
            val first = uncertain.receipts.single(); val saved = fixture.store.change { IntakeBodies.skip(it, first.id, uncertain.dialogues.single().revision, first.targets[2].itemId) }
            val receipt = saved.receipts.single(); val five = receipt.targets.first(); val source = receipt.sourceId; val task = saved.tasks.single(); val body = IntakeBodies.text(saved.dialogues.single(), 0)
            val change = saved.command(five.itemId, IntakeChange.Field(body.id, ReviewValue(text = "我的订正"))); val record = fixture.store.correct(change)
            val manual = fixture.store.read(); assertFalse(manual.item(five.itemId).aiFilledText); assertEquals(record, fixture.store.correct(change)); assertEquals(manual, TaskResults.finish(manual, task.id, "disk"))
            assertThrows(IllegalArgumentException::class.java) { fixture.store.correct(manual.command(five.itemId, IntakeChange.Field(body.id, ReviewValue(text = "越过锁")))) }
            val field = manual.segment(fixture.step); val dialogue = manual.dialogues.single(); val marked = fixture.store.change { Dialogues.decide(it, dialogue.id, field.id, ReviewState.REJECTED) }
            fixture.store.confirm(ReviewConfirmation.freeze(marked.dialogues.single(), setOf(field.id))); val denied = fixture.store.read()
            assertFalse(fixture.step in denied.item(five.itemId).work); assertThrows(IllegalArgumentException::class.java) { fixture.store.correct(denied.command(five.itemId, IntakeChange.Field(field.id, field.value, true))) }
            val draft = fixture.store.change { Captures.begin(it, it.item(source)) }; val left = fixture.store.change { Captures.leave(it, source) }; assertEquals(draft.receipts, left.receipts); assertEquals(1, left.tasks.size)
            fixture.store.change { Captures.begin(it, it.item(source)) }; val recrop = fixture.store.change { Captures.recrop(it, source, fixture.original.id) }
            val pending = recrop.pendingImages.single(); val spec = CropSpec(CropRect(.25f, 0f, 1f, 1f)); val derived = DerivedImageStore.write(fixture.dir, fixture.original, spec) { out -> ImageIO.write(fixture.image.getSubimage(80, 0, 240, 210), "png", out) }
            fixture.store.change { Captures.confirmImage(it, pending.id, derived, spec, false) }; val newVersion = fixture.finish()
            assertNotEquals(receipt.id, newVersion.item(source).currentIntakeId); assertEquals(denied.item(five.itemId), newVersion.item(five.itemId))
            assertThrows(IllegalArgumentException::class.java) { fixture.store.correct(change.copy(revision = denied.dialogues.single().revision, operationId = newId())) }
            assertEquals(newVersion, TaskResults.saveStage(newVersion, task.id, "wire", "{}", TaskStage.APPLY)); assertEquals(newVersion, TaskQueue.claim(newVersion, newVersion.tasks.last().id, "late", expectedGeneration = 99)); assertEquals(1, fixture.server.requestCount)
            val reread = fixture.receive(); val fresh = reread.receipts.single { it.id == reread.item(source).currentIntakeId }
            assertEquals(BodyState.PENDING, fresh.targets[0].body); assertEquals(denied.item(five.itemId), reread.item(five.itemId))
            val dialogueNow = reread.dialogues.single { it.sourceTaskId == fresh.taskId }; assertEquals(BodyState.PENDING, fresh.targets[2].body)
            for (position in listOf(0, 2)) {
                val fieldNow = IntakeBodies.text(dialogueNow, position); assertTrue(fieldNow.locked); assertEquals(ReviewState.PENDING, fieldNow.applied)
                assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(reread, fresh.id, dialogueNow.revision, setOf(fresh.targets[position].itemId), newId()) }
            }
            assertEquals(fixture.raw.items[1].text, reread.item(fresh.targets[1].itemId).text); assertTrue(reread.items.none { fixture.step in it.work }); assertEquals(2, fixture.server.requestCount)
        }
    }

    @Test fun noConsentOrNetworkKeepsOriginalAndDirectoryDecisionNeverBlocksTheBodies() {
        Page(consent = false).use { fixture -> val saved = fixture.finish(); assertTrue(saved.tasks.isEmpty()); assertNull(saved.receipts.single().taskId)
            assertEquals(fixture.derived.id, saved.links.single().effectiveMediaId); assertEquals(0, fixture.server.requestCount) }
        Page(memory = false).use { fixture ->
            val ready = fixture.finish(); val offline = TaskQueue.reconcile(ready, ready, { true }, false); assertEquals(TaskStatus.WAITING_NETWORK, offline.tasks.single().status); assertEquals(offline, TaskQueue.claim(offline, offline.tasks.single().id, "offline")); assertEquals(0, fixture.server.requestCount)
            val proposal = KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ARCHIVE, "目录另行决定", listOf(fixture.page.id), ref = fixture.square.id, expectedRevision = fixture.square.revision)), confidence = Confidence.SUPPORTED)
            val saved = fixture.receive(fixture.raw.copy(knowledgeChanges = proposal)); val pending = saved.knowledgeProposals.single { it.needsDecision }; val view = IntakeProjector.all(saved).getValue(fixture.page.id)
            assertEquals(3, view.openIds.size); assertEquals(IntakeAction.READ, view.action); assertFalse(saved.knowledgePoints.single { it.id == fixture.square.id }.archived)
            assertEquals(view.openIds.toSet(), Knowledge.linked(saved, fixture.topic.id).map { it.id }.toSet()); assertTrue(saved.methodLinks.none { it.methodId == fixture.square.id && it.active })
            assertTrue(KnowledgeChanges.current(saved, pending)); val denied = fixture.store.change { KnowledgeActions.reject(it, pending.id) }
            assertEquals(saved.items, denied.items); assertEquals(saved.knowledgeLinks, denied.knowledgeLinks); assertTrue(denied.methodAttempts.isEmpty() && denied.events.isEmpty() && denied.memories.isEmpty()); assertEquals(1, fixture.server.requestCount)
        }
    }
}
