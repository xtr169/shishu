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

class I12AutoMethodPerformanceTest {
    private val split = KnowledgePoint(name = "分单调段数根", type = KnowledgeType.METHOD, methods = "分段后分别比较端点函数值")
    private val other = KnowledgePoint(name = "配方法", type = KnowledgeType.METHOD)
    private val group = KnowledgePoint(name = "函数", type = KnowledgeType.METHOD_GROUP)
    private val body = "7. 根据单调区间判断根的个数。"
    private val step = "我分单调段数根，分别比较两段端点的函数值。"
    private fun start(work: String = step, server: MockWebServer? = null, protocol: Protocol = Protocol.RESPONSES,
        settings: Preferences = Preferences(autoAnalysis = true, autoConsent = true), item: Item = Item(text = body, work = work,
            workSource = TranscriptSource(TranscriptOrigin.MANUAL), collection = ItemCollection.WRONG)): Snapshot {
        val provider = Provider(model = "synthetic", protocol = protocol, stream = false, baseUrl = server?.url("/v1")?.toString() ?: "https://study.invalid/v1")
        return completeIntake(Snapshot(knowledgePoints = listOf(split, other, group), providers = listOf(provider),
            preferences = settings.copy(defaultProviderId = provider.id)), item)
    }
    private fun proposal() = AnalysisProposal(listOf(OrganizedItem("合成练习", body, methods = listOf(split.id, other.id), printedNumber = "7")),
        confidence = Confidence.SUPPORTED, methodObservations = listOf(MethodObservation(0, "7", split.id, "work", step, MethodOutcome.SUCCESS, "已分段并比较各段端点值")))
    private fun dispatch(s: Snapshot): Snapshot { val id = s.tasks.last().id; return TaskQueue.markDispatch(TaskQueue.claim(s, id, "wire"), id, "wire") }
    private fun finish(sent: Snapshot, raw: String): Snapshot {
        val id = sent.tasks.last().id; val queued = TaskResults.saveStage(sent, id, "wire", raw, TaskStage.APPLY)
        val local = TaskQueue.claim(queued, id, "local")
        return TaskQueue.reconcile(local, TaskResults.finish(local, id, "local")).also(Validation::snapshot)
    }

    @Test fun optionalBadRowsCannotSpoilBodyOrSmuggleScores() {
        val document = codec.encodeToJsonElement(proposal()).jsonObject; val valid = document.getValue("methodObservations").jsonArray.single().jsonObject
        val injected = JsonObject(valid + ("confirmed" to JsonPrimitive(true)) + ("score" to JsonPrimitive(92)))
        fun read(rows: List<JsonElement>) = IntakeAnalysis.decode(JsonObject(document + ("methodObservations" to JsonArray(rows))).toString()).first
        assertEquals(proposal(), read(listOf(injected, JsonNull, valid)))
        assertTrue(read(List(9) { valid }).methodObservations.isEmpty()); assertEquals(body, read(List(99) { valid }).items.single().text)
        assertTrue(IntakeAnalysis.decode(JsonObject(document - "methodObservations").toString()).first.methodObservations.isEmpty())
    }

    @Test fun revokedOrNeverGrantedCollectionDropsEvenALateResponse() {
        for (memory in listOf(true, false)) {
            val sent = dispatch(start()); val id = sent.tasks.single().id
            val off = TaskQueue.reconcile(sent, sent.copy(preferences = if (memory) sent.preferences.copy(memoryEnabled = false) else sent.preferences.copy(autoMethodEvidence = false)))
            val on = TaskQueue.reconcile(off, off.copy(preferences = off.preferences.copy(memoryEnabled = true, autoMethodEvidence = true)))
            val raw = codec.encodeToString(proposal()); assertEquals(on, TaskQueue.partial(on, id, "wire", raw))
            val saved = finish(on, raw); assertEquals(body, saved.items.single().text); assertFalse("methodObservations" in saved.tasks.single().artifact)
            assertTrue(saved.methodAttempts.isEmpty()); assertTrue(saved.messages.isEmpty()); assertFalse("方法观察白名单" in AnalysisPipeline.requestText(on, on.items.single().id, on.tasks.single()))
        }
    }

    @Test fun bothProtocolsOfferOnlyConcreteIdsInOneOrganizeRequest() = runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            val initial = start(server = server, protocol = protocol); val task = initial.tasks.single(); val raw = codec.encodeToString(proposal())
            server.enqueue(MockResponse().setBody(buildJsonObject {
                if (protocol == Protocol.CHAT) putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop") } }
                else { put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "message"); putJsonArray("content") { addJsonObject { put("type", "output_text"); put("text", raw) } } } } }
            }.toString()))
            var sent = TaskQueue.claim(initial, task.id, "wire")
            val response = AnalysisPipeline.request(sent, task, ProviderApi(true), "synthetic-only", emptyList(), {}) { sent = TaskQueue.markDispatch(sent, task.id, "wire") }
            assertEquals(setOf(split.id, other.id), sent.tasks.single().methodScope.keys)
            val request = server.takeRequest().body.readUtf8(); assertTrue("methodObservations" in request && "方法观察白名单" in request)
            val saved = finish(sent, response); assertEquals(proposal().methodObservations, IntakeAnalysis.decode(saved.tasks.single().artifact).first.methodObservations)
            val attempt = saved.methodAttempts.single(); val row = AutomaticMethods.visible(saved).single().performances.single()
            assertEquals(split.id, row.methodId); assertEquals(step, row.evidence); assertFalse(row.confirmed); assertEquals(Assistance.UNKNOWN, row.assistance)
            assertEquals(EvidenceOrigin.AI_INFERENCE, attempt.origin); assertTrue(Mastery.estimate(saved, split.id)!!.steps.isEmpty())
            val reopened = RecordCodec.decode(RecordCodec.encode(saved)); assertEquals(saved, reopened)
            assertEquals(reopened, IntakeBodies.reuseSaved(reopened, attempt.itemId)); assertEquals(listOf(split.id), AutomaticMethods.visible(reopened).flatMap { it.performances }.map { it.methodId })
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun onlyAnExecutedStepSurvivesScopeAuthorAndBodyChecks() {
        val original = proposal(); val row = original.methodObservations.single()
        val initial = start(work = "$step\n可用配方法，也可构造平方。\n答案是2。\n我用配方法得出x=2。")
        val bad = listOf(row.copy(methodId = group.id), row.copy(methodId = newId()), row.copy(methodId = other.id),
            row.copy(quote = "答案是2。"), row.copy(quote = "可用配方法，也可构造平方。", methodId = other.id), row.copy(methodId = other.id, quote = "我用配方法得出x=2。"), row.copy(printedNumber = "8"))
        for (invalid in bad) {
            val saved = finish(dispatch(initial), codec.encodeToString(original.copy(methodObservations = listOf(invalid))))
            assertEquals(body, saved.items.single().text); assertTrue(saved.methodAttempts.isEmpty())
        }
        val teachers = listOf(Item(text = body, work = "教师订正：\n$step", workSource = TranscriptSource(TranscriptOrigin.MANUAL)),
            Item(text = body, work = step), Item(kind = ItemKind.NOTE, collection = ItemCollection.NOTE, text = body, work = step, workSource = TranscriptSource(TranscriptOrigin.MANUAL)))
        for (item in teachers) assertTrue(finish(dispatch(start(item = item)), codec.encodeToString(original)).methodAttempts.isEmpty())
    }

    @Test fun arithmeticObstacleHintAndUnknownHaveDifferentLocalEffects() {
        val original = proposal(); val row = original.methodObservations.single()
        fun run(extra: String, outcome: MethodOutcome, reason: String): Pair<MethodPerformance, MasteryEstimate> {
            val text = "$step\n$extra"
            val saved = finish(dispatch(start(work = text)), codec.encodeToString(original.copy(methodObservations = listOf(row.copy(outcome = outcome, reason = reason,
                quote = if (extra.startsWith("不会")) text else step)))))
            return AutomaticMethods.visible(saved).single().performances.single() to Mastery.estimate(saved, split.id)!!
        }
        val slip = run("我独立完成，最后把 2+3 加成了 6", MethodOutcome.BLOCKED, "分段列式正确，最后加错")
        assertEquals(MethodOutcome.CALCULATION_SLIP, slip.first.outcome); assertTrue(slip.second.steps.isEmpty())
        val blocked = run("不会判断端点是否取到", MethodOutcome.BLOCKED, "分段后不会判断公共端点是否重复计根")
        assertEquals(MethodOutcome.BLOCKED, blocked.first.outcome); assertEquals(Assistance.UNKNOWN, blocked.first.assistance); assertTrue(blocked.second.steps.isEmpty())
        val hint = run("我用了提示", MethodOutcome.SUCCESS, row.reason); assertEquals(Assistance.HINT, hint.first.assistance)
        assertEquals(.275, hint.second.steps.single().weight, 1e-9); assertNull(hint.second.score); assertEquals(0, hint.second.independent)
        val seen = run("我看过解答", MethodOutcome.SUCCESS, row.reason); assertEquals(Assistance.SOLUTION, seen.first.assistance); assertTrue(seen.second.steps.isEmpty())
    }

    private fun page(): Snapshot {
        val item = Item(title = "合成题页", collection = ItemCollection.WRONG)
        val media = Media(file = "${newId()}.png", size = 40, mime = "image/png", sha256 = "a".repeat(64))
        val crop = CropSpec(CropRect(.1f, 0f, 1f, 1f)); val derived = media.copy(id = newId(), file = "${newId()}.png", sha256 = "b".repeat(64), sourceId = media.id, crop = crop)
        return completeIntake(Snapshot(knowledgePoints = listOf(split, other, group), media = listOf(media, derived), links = listOf(ItemMedia(item.id, media.id,
            effectiveMediaId = derived.id, choice = ImageChoice.CROPPED, crop = crop, cropVersion = 1)), preferences = Preferences(autoAnalysis = true, autoConsent = true)), item)
    }
    private fun pictured(s: Snapshot, twoMethods: Boolean = false): AnalysisProposal {
        val added = "我用配方法，配成 (x+1)²=4。"
        val segment = ImageSegment(mediaId = s.media.first().id, text = listOfNotNull("我独立完成", step, added.takeIf { twoMethods }).joinToString("\n"),
            problemIndex = 0, author = ImageAuthor.STUDENT, role = MediaRole.WORK, confidence = Confidence.SUPPORTED, attribution = "第7题下方署名的学生作答框")
        val row = proposal().methodObservations.single().copy(segmentId = segment.id)
        return proposal().copy(segments = listOf(segment), methodObservations = listOfNotNull(row, row.copy(methodId = other.id, quote = added, reason = "把左侧配成完全平方").takeIf { twoMethods }))
    }
    private fun tx(s: Snapshot, edit: (Snapshot) -> Snapshot) = TaskQueue.reconcile(s, edit(s)).also(Validation::snapshot)
    private fun recrop(s: Snapshot): Snapshot {
        val id = s.receipts.last().sourceId; val media = s.media.first()
        val opened = tx(s) { Captures.recrop(Captures.begin(it, it.item(id)), id, media.id) }
        assertTrue(AutomaticMethods.visible(opened, id).isEmpty())
        val crop = CropSpec(CropRect(.2f, .1f, 1f, 1f)); val derived = media.copy(id = newId(), file = "${newId()}.png", sourceId = media.id, crop = crop, sha256 = "c".repeat(64))
        val replaced = tx(opened) { Captures.confirmImage(it, it.pendingImages.single().id, derived, crop, false) }
        return tx(replaced) { Captures.finish(it, id) }
    }

    @Test fun splitPageRequiresSavedTargetMatchingPieceAuthorAndPrintedNumber() {
        val initial = page(); val good = pictured(initial); val first = good.items.single(); val part = good.segments.single(); val row = good.methodObservations.single()
        val teacher = part.copy(id = newId(), author = ImageAuthor.TEACHER, role = MediaRole.ANNOTATION, attribution = "教师署名订正", problemIndex = 1)
        val raw = good.copy(items = listOf(first, first.copy(text = "8. 解另一方程。", printedNumber = "8")), segments = listOf(part, teacher),
            methodObservations = listOf(row, row.copy(problemIndex = 1, printedNumber = "8"), row.copy(problemIndex = 1, printedNumber = "8", segmentId = teacher.id)))
        val page = finish(dispatch(initial), codec.encodeToString(raw)); val receipt = page.receipts.single(); val (left, right) = receipt.targets
        assertTrue(page.methodAttempts.isEmpty()); val savedSecond = tx(page) { IntakeBodies.saveBodies(it, receipt.id, it.dialogues.single().revision, setOf(right.itemId), newId()).snapshot }
        assertTrue(savedSecond.methodAttempts.isEmpty()); val both = tx(savedSecond) { IntakeBodies.saveBodies(it, receipt.id, it.dialogues.single().revision, setOf(left.itemId), newId()).snapshot }
        val attempt = AutomaticMethods.visible(both).single(); assertEquals(left.itemId, attempt.itemId); assertEquals(part.id, attempt.performances.single().source!!.segmentId)
        val ref = attempt.performances.single().source!!; assertEquals(initial.media.last().id, ref.image!!.effectiveMediaId)
        val stale = both.saveItem(both.item(left.itemId).copy(text = "7. 条件已改")); assertTrue(AutomaticMethods.visible(stale).isEmpty()); assertTrue(Mastery.estimate(stale, split.id)!!.steps.isEmpty())
        assertTrue(AutomaticMethods.visible(Intakes.put(both, both.receipts.single().copy(responseDigest = "d".repeat(64)))).isEmpty())
    }

    @Test fun correctingStudentPieceToTeacherWithdrawsOnlyItsGroundedObservation() {
        val initial = page(); val saved = finish(dispatch(initial), codec.encodeToString(pictured(initial)))
        val before = AutomaticMethods.visible(saved).single(); assertEquals(.5, Mastery.estimate(saved, split.id)!!.steps.single().weight, 1e-9)
        val d = saved.dialogues.single(); val field = d.fields.single { it.kind == ReviewKind.SEGMENT }
        val edited = tx(saved) { Dialogues.edit(it, d.id, field.id, field.value.copy(segment = field.value.segment!!.copy(role = MediaRole.ANNOTATION, author = ImageAuthor.TEACHER))) }
        assertTrue(AutomaticMethods.visible(edited).isEmpty()); val after = tx(edited) { Dialogues.apply(it, d.id, newId(), it.dialogues.single().revision, setOf(field.id)) }
        assertTrue(AutomaticMethods.visible(after).isEmpty()); assertTrue(Mastery.estimate(after, split.id)!!.steps.isEmpty()); assertEquals(before.id, after.methodAttempts.single().id)
        assertTrue(after.items.single().annotation.contains(step)); assertEquals(after, IntakeBodies.reuseSaved(after, before.itemId))
    }

    @Test fun recropAfterADayAndManualCorrectionReuseOriginalSittingAndTime() {
        val start = page(); val receipt = start.receipts.single(); val earlier = now() - 2 * Mastery.DAY
        val first = Intakes.put(start, receipt.copy(methodSitting = receipt.methodSitting!!.copy(time = earlier)))
        val initial = finish(dispatch(first), codec.encodeToString(pictured(first))); val old = initial.methodAttempts.single()
        val cropped = recrop(initial); val next = finish(dispatch(cropped), codec.encodeToString(pictured(cropped))); val updated = AutomaticMethods.visible(next).single()
        assertEquals(old.id, updated.id); assertEquals(earlier, updated.time); assertEquals(old.sampleKey, updated.sampleKey); assertEquals(2L, updated.performances.single().source!!.image!!.cropVersion)
        val corrected = tx(next) { AutomaticMethods.correct(it, updated.id, updated.revision, split.id, other.id, MethodOutcome.BLOCKED, Assistance.HINT) }
        val same = corrected.methodAttempts.single(); assertEquals(updated.revision + 1, same.revision); assertEquals(old.time, same.time)
        assertEquals(corrected, IntakeBodies.reuseSaved(corrected, old.itemId)); assertTrue(Mastery.estimate(corrected, split.id)!!.steps.isEmpty())
        assertEquals(.55, Mastery.estimate(corrected, other.id)!!.steps.single().weight, 1e-9); assertTrue(same.performances.single().confirmed)
    }

    @Test fun manualSaveBeforeResponseCannotBeOverwrittenOrDoubleCounted() {
        val sent = dispatch(start(work = "$step\n我独立完成")); val id = sent.items.single().id
        val row = MethodPerformance(split.id, MethodOutcome.UNASSESSED, Assistance.UNKNOWN, AttemptBasis.WORK_SHOWN, step)
        val manual = tx(sent) { MethodLearning.record(it, id, listOf(row), it.item(id).work) }; val expected = manual.methodAttempts.single()
        val done = finish(manual, codec.encodeToString(proposal())); assertEquals(TaskStatus.COMPLETED, done.tasks.single().status)
        assertEquals(expected, done.methodAttempts.single()); assertEquals(expected, AutomaticMethods.visible(done).single()); assertTrue(Mastery.estimate(done, split.id)!!.steps.isEmpty())
        val removed = tx(manual) { MethodLearning.exclude(it, expected.id, delete = true) }; val replay = finish(removed, codec.encodeToString(proposal()))
        assertEquals(body, replay.items.single().text); assertEquals(TaskStatus.COMPLETED, replay.tasks.single().status)
        assertTrue(replay.methodAttempts.isEmpty()); assertTrue(expected.id in replay.preferences.suppressedEventIds)
    }

    @Test fun confirmingOcrIsNotConfirmingLearningAndRejectingOneRowLeavesSibling() {
        val initial = page(); val first = finish(dispatch(initial), codec.encodeToString(pictured(initial, true))); val d = first.dialogues.single()
        val field = d.fields.single { it.kind == ReviewKind.WORK }; val decided = tx(first) { Dialogues.decide(it, d.id, field.id, ReviewState.CORRECT) }
        val confirmed = tx(decided) { Dialogues.apply(it, d.id, newId(), it.dialogues.single().revision, setOf(field.id)) }
        val attempt = AutomaticMethods.visible(confirmed).single(); assertEquals(2, attempt.performances.size); assertTrue(attempt.performances.none { it.confirmed })
        val rejected = tx(confirmed) { AutomaticMethods.reject(it, attempt.id, attempt.revision, split.id) }
        assertEquals(listOf(other.id), AutomaticMethods.visible(rejected).single().performances.map { it.methodId }); assertTrue(Mastery.estimate(rejected, split.id)!!.steps.isEmpty())
        assertEquals(rejected, AutomaticMethods.reject(rejected, attempt.id, attempt.revision, split.id)); assertEquals(rejected, IntakeBodies.reuseSaved(rejected, attempt.itemId))
    }

    @Test fun historicalWeightsThresholdAndIndependentCounterSurviveAiReplay() {
        val chosen = now() - 5 * Mastery.DAY; var state = Snapshot(knowledgePoints = listOf(split, other, group), preferences = Preferences(autoAnalysis = true, autoConsent = true))
        for (day in 0..2) {
            val text = "$body 题设分支 $day"; val item = Item(text = text, work = "我独立完成\n$step", workSource = TranscriptSource(TranscriptOrigin.MANUAL))
            val capture = completeIntake(state, item); val receipt = capture.receipts.last()
            val dated = Intakes.put(capture, receipt.copy(methodSitting = receipt.methodSitting!!.copy(time = chosen + day * Mastery.DAY)))
            val raw = proposal(); state = finish(dispatch(dated), codec.encodeToString(raw.copy(items = listOf(raw.items.single().copy(text = text)))))
            val estimate = Mastery.estimate(state, split.id)!!; assertEquals(day + 1, estimate.steps.size); assertEquals(0, estimate.independent)
            assertEquals(day == 2, estimate.score != null); assertTrue(estimate.steps.all { it.weight == .5 })
        }
        val sample = state.methodAttempts.first(); val confirmed = AutomaticMethods.correct(state, sample.id, sample.revision, split.id, split.id, MethodOutcome.SUCCESS, Assistance.INDEPENDENT)
        val estimate = Mastery.estimate(confirmed, split.id)!!; assertEquals(3, estimate.steps.size); assertEquals(1, estimate.independent); assertEquals(1.0, estimate.steps.first().weight, 0.0)
    }

    @Test fun backupChecksOffsetsAndPreservesManualTakeoverAndExclusion() {
        val start = start(work = "我独立完成\n$step"); val saved = finish(dispatch(start), codec.encodeToString(proposal())); val original = saved.methodAttempts.single()
        val row = original.performances.single(); val ref = row.source!!
        val forged = saved.copy(methodAttempts = listOf(original.copy(performances = listOf(row.copy(source = ref.copy(offset = ref.offset + 1))))))
        assertThrows(IllegalArgumentException::class.java) { RecordCodec.decode(RecordCodec.encode(forged)) }
        val root = Files.createTempDirectory("method-backup").toFile()
        try {
            val bytes = ByteArrayOutputStream().also { Backup.write(saved, root, it) }.toByteArray()
            Backup.inspect(bytes.inputStream(), root).use { staged ->
                assertEquals(row, staged.snapshot.methodAttempts.single().performances.single())
                val fixed = AutomaticMethods.correct(saved, original.id, original.revision, split.id, other.id, MethodOutcome.UNASSESSED, Assistance.UNKNOWN)
                assertEquals(fixed.methodAttempts, KnowledgeRestoration.prepare(staged.snapshot, fixed).methodAttempts)
                val denied = MethodLearning.exclude(fixed, original.id, delete = true); val restored = KnowledgeRestoration.prepare(staged.snapshot, denied)
                val optedOut = KnowledgeRestoration.prepare(staged.snapshot, denied.copy(preferences = denied.preferences.copy(memoryEnabled = false, autoMethodEvidence = false)))
                assertFalse(optedOut.preferences.memoryEnabled); assertFalse(optedOut.preferences.autoMethodEvidence)
                val enabled = tx(restored) { it.copy(preferences = it.preferences.copy(autoConsent = true, autoAnalysis = true)) }
                assertTrue(AutomaticMethods.visible(enabled).isEmpty()); assertTrue(original.id in enabled.preferences.suppressedEventIds); assertTrue(Mastery.estimate(enabled, split.id)!!.steps.isEmpty())
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun methodReviewConfirmsOnlyExplicitPerformanceNeverTheStudentManuscript() {
        val start = start(work = "我独立完成\n$step"); val saved = finish(dispatch(start), codec.encodeToString(proposal()))
        val attempt = saved.methodAttempts.single(); val opened = Dialogues.openMethods(saved, attempt.itemId); val d = opened.dialogues.last()
        val field = d.fields.single(); assertEquals(ReviewKind.METHOD_ATTEMPT, field.kind); assertEquals(ReviewState.PENDING, field.state); assertTrue(field.evidenceAllowed)
        val observed = field.value.performances.single(); val ref = observed.source!!
        assertThrows(IllegalArgumentException::class.java) { Dialogues.edit(opened, d.id, field.id, field.value.copy(performances = listOf(observed.copy(source = ref.copy(quote = "伪引文"))))) }
        val marked = Dialogues.decide(opened, d.id, field.id, ReviewState.CORRECT); val operation = newId()
        val corrected = tx(marked) { Dialogues.apply(it, d.id, operation, it.dialogues.last().revision, setOf(field.id)) }
        assertEquals(corrected, Dialogues.apply(corrected, d.id, operation, marked.dialogues.last().revision, setOf(field.id)))
        assertThrows(IllegalArgumentException::class.java) { Dialogues.apply(corrected, d.id, operation, d.revision, setOf(field.id)) }
        assertEquals(saved.items, corrected.items); assertEquals(saved.analyses, corrected.analyses)
        assertEquals(1, corrected.methodAttempts.size); assertEquals(attempt.time, corrected.methodAttempts.single().time); assertEquals(1.0, Mastery.estimate(corrected, split.id)!!.steps.single().weight, 1e-9)
        assertEquals(saved.tasks.size, corrected.tasks.size)
        val off = tx(corrected) { it.copy(preferences = it.preferences.copy(autoMethodEvidence = false)) }; assertTrue(AutomaticMethods.visible(off).isEmpty())
        assertFalse(Dialogues.current(off, off.dialogues.last())); assertTrue(off.tasks.none { "methodObservations" in it.artifact }); assertEquals(saved.items.single().work, off.items.single().work)
    }

    @Test fun ambiguousHelpOrQuestionIdentityNeverBecomesAnIndependentSuccess() {
        for (prefix in listOf("下次我希望独立完成", "请独立完成", "我没有独立完成", "我是否独立完成了？")) {
            val saved = finish(dispatch(start(work = "$prefix\n$step")), codec.encodeToString(proposal())); assertEquals(Assistance.UNKNOWN, AutomaticMethods.visible(saved).single().performances.single().assistance)
            assertTrue(Mastery.estimate(saved, split.id)!!.steps.isEmpty())
        }
        val initial = page(); val raw = pictured(initial); val part = raw.segments.single()
        for (attribution in listOf("第8题下方署名的学生作答", "疑似第7题学生笔迹")) {
            assertTrue(finish(dispatch(initial), codec.encodeToString(raw.copy(segments = listOf(part.copy(attribution = attribution))))).methodAttempts.isEmpty())
        }
        assertTrue(finish(dispatch(initial), codec.encodeToString(raw.copy(items = listOf(raw.items.single().copy(title = "课堂例题一"))))).methodAttempts.isEmpty())
    }

    @Test fun multiPageReorderingAndNewlyReadNumberRetainTheOriginalOpportunity() {
        val start = page(); val raw = pictured(start); val first = raw.items.single().copy(printedNumber = null); val second = first.copy(text = "8. 求另一方程的根。", printedNumber = "8")
        val segment = raw.segments.single().copy(attribution = "本题下方署名的学生作答框")
        val initial = finish(dispatch(start), codec.encodeToString(raw.copy(items = listOf(first, second), segments = listOf(segment),
            methodObservations = listOf(raw.methodObservations.single().copy(printedNumber = null)))))
        fun saveAll(s: Snapshot): Snapshot { val receipt = s.receipts.last(); return tx(s) { IntakeBodies.saveBodies(it, receipt.id,
            it.dialogues.single { d -> d.sourceTaskId == receipt.taskId }.revision, receipt.targets.map { target -> target.itemId }.toSet(), newId()).snapshot } }
        val saved = saveAll(initial); val old = AutomaticMethods.visible(saved).single(); val cropped = recrop(saved)
        val moved = finish(dispatch(cropped), codec.encodeToString(raw.copy(items = listOf(second, first.copy(printedNumber = "7")), segments = listOf(segment.copy(problemIndex = 1)),
            methodObservations = listOf(raw.methodObservations.single().copy(problemIndex = 1)))))
        val after = saveAll(moved); val actual = AutomaticMethods.visible(after).single(); assertEquals(1, after.methodAttempts.size); assertEquals(old.id, actual.id)
        assertEquals(old.time, actual.time); assertEquals(old.sampleKey, actual.sampleKey); assertNotEquals(old.itemId, actual.itemId)
        assertEquals(after.receipts.last().targets[1].itemId, actual.itemId); assertEquals(1, Mastery.estimate(after, split.id)!!.steps.size)
    }

    @Test fun oldGrantCannotDispatchAndAnAlreadyBoundCheckpointCannotBypassAWithdrawnLane() {
        val initial = start(); val prepared = initial.tasks.single(); val running = TaskQueue.claim(initial, prepared.id, "wire")
        val disabled = tx(running) { it.copy(preferences = it.preferences.copy(autoMethodEvidence = false)) }
        assertThrows(IllegalArgumentException::class.java) { TaskQueue.markDispatch(disabled, prepared.id, "wire", prepared) }
        val saved = finish(dispatch(initial), codec.encodeToString(proposal())); val dialogue = saved.dialogues.single()
        val withdrawn = Dialogues.put(saved, dialogue.copy(fields = dialogue.fields.map { if (it.kind == ReviewKind.WORK) it.copy(evidenceAllowed = false) else it }))
        assertTrue(AutomaticMethods.visible(withdrawn).isEmpty()); assertEquals(withdrawn, IntakeBodies.reuseSaved(withdrawn, saved.items.single().id))
        val cached = saved.copy(methodAttempts = emptyList()); val rebound = IntakeBodies.reuseSaved(cached, saved.items.single().id)
        assertEquals(saved.methodAttempts.single().id, rebound.methodAttempts.single().id); assertEquals(saved.tasks, rebound.tasks)
    }

    @Test fun onlyExplicitHintUsageOnThisSittingChangesTheLocalReplay() {
        val saved = finish(dispatch(start()), codec.encodeToString(proposal())); val attempt = saved.methodAttempts.single()
        val log = LearningEvent(itemId = attempt.itemId, kind = EvidenceKind.ATTEMPT, detail = "演算时用过提示", hintLevel = 1)
        val unbound = tx(saved) { Learning.append(it, log) }; assertEquals(Assistance.UNKNOWN, AutomaticMethods.visible(unbound).single().performances.single().assistance)
        assertThrows(IllegalArgumentException::class.java) { Learning.append(saved, log, forSitting = newId()) }
        val linked = tx(saved) { Learning.append(it, log, forSitting = attempt.id) }; val row = AutomaticMethods.visible(linked).single().performances.single()
        assertEquals(Assistance.HINT, row.assistance); assertEquals(log.id, row.source!!.hintEventId); assertEquals(.275, Mastery.estimate(linked, split.id)!!.steps.single().weight, 1e-9)
        val without = tx(linked) { Learning.excludeEvent(it, log.id) }; assertEquals(Assistance.UNKNOWN, AutomaticMethods.visible(without).single().performances.single().assistance)
        assertEquals(attempt.time, without.methodAttempts.single().time); assertTrue(Mastery.estimate(without, split.id)!!.steps.isEmpty())
    }

    @Test fun supplementAndExplicitRedoDoNotTurnOneDayIntoMultipleEffectiveOpportunities() {
        val saved = finish(dispatch(start(work = "我独立完成\n$step")), codec.encodeToString(proposal())); val attempt = saved.methodAttempts.single()
        val extra = MethodPerformance(other.id, MethodOutcome.UNASSESSED, Assistance.UNKNOWN, evidence = "我还尝试了配方")
        val plus = tx(saved) { MethodLearning.record(it, attempt.itemId, listOf(extra)) }; assertEquals(1, plus.methodAttempts.size)
        assertEquals(setOf(other.id,split.id), AutomaticMethods.visible(plus).single().performances.map { it.methodId }.toSet())
        assertEquals(plus, MethodLearning.record(plus, attempt.itemId, listOf(extra))); assertEquals(plus, IntakeBodies.reuseSaved(plus, attempt.itemId))
        val redo = tx(plus) { MethodLearning.record(it, attempt.itemId, listOf(MethodPerformance(split.id, MethodOutcome.SUCCESS, evidence = "重新做了一遍")), anotherSitting = true) }
        assertEquals(2, redo.methodAttempts.size); assertEquals(1, redo.methodAttempts.map { it.sampleKey }.distinct().size); assertEquals(1, Mastery.estimate(redo, split.id)!!.steps.size)
    }

    @Test fun legacyMasteryVersionReopensWithoutInferringNewEvidence() {
        val initial = Snapshot(items = listOf(Item(text = body)), knowledgePoints = listOf(split)); val legacy = MethodLearning.record(initial, initial.items.single().id,
            listOf(MethodPerformance(split.id, MethodOutcome.SUCCESS, evidence = "我完成了这一步"))).copy(masteryVersion = 1)
        val reopened = RecordCodec.decode(RecordCodec.encode(legacy)); assertEquals(Mastery.VERSION, reopened.masteryVersion)
        assertEquals(legacy.methodAttempts, reopened.methodAttempts); assertEquals(.6, Mastery.estimate(reopened, split.id)!!.steps.single().weight, 1e-9)
        assertTrue(reopened.tasks.isEmpty()); assertNull(Mastery.estimate(reopened, split.id)!!.score)
    }
}
