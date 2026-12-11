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
import java.sql.DriverManager

class I12ReviewLinkBoundaryTest {
    private val topic = KnowledgePoint(name = "函数符号", aliases = listOf("符号判断"))
    private val method = KnowledgePoint(name = "分段讨论", type = KnowledgeType.METHOD, conditions = "在参数分界处分类", methods = "列出分界点后逐段检验")
    private val pixels = ByteArrayOutputStream().use { output ->
        val picture = java.awt.image.BufferedImage(32, 24, java.awt.image.BufferedImage.TYPE_INT_RGB)
        picture.createGraphics().let { pen -> try {
            pen.color = java.awt.Color.WHITE; pen.fillRect(0, 0, 32, 24)
            for (line in 1..6) { pen.color = if (line <= 4) java.awt.Color.BLACK else java.awt.Color.RED; pen.drawLine(1, line * 3, 20 + line, line * 3) }
        } finally { pen.dispose() } }
        javax.imageio.ImageIO.write(picture, "png", output); output.toByteArray()
    }

    private class Store(initial: Snapshot) : AutoCloseable {
        private val file = Files.createTempFile("review-confirmation-", ".sqlite").toFile()
        private fun connection() = DriverManager.getConnection("jdbc:sqlite:${file.path}")
        var writes = 0; private set
        var fail = false
        init {
            connection().use { it.createStatement().execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))") }
            persist(initial)
        }
        private fun persist(snapshot: Snapshot) = connection().use { db ->
            db.autoCommit = false
            db.createStatement().execute("DELETE FROM records")
            db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { statement ->
                for (row in RecordCodec.encode(snapshot)) {
                    statement.setString(1,row.type); statement.setString(2,row.id); statement.setString(3,row.owner); statement.setString(4,row.payload); statement.addBatch()
                }
                statement.executeBatch()
            }
            check(!fail) { "模拟事务提交失败" }; db.commit(); writes++
        }
        fun read(): Snapshot = connection().use { db -> db.createStatement().executeQuery("SELECT * FROM records").use { rows ->
            RecordCodec.decode(buildList { while (rows.next()) add(LogicalRecord(rows.getString(1),rows.getString(2),rows.getString(3),rows.getString(4))) })
        } }
        fun confirm(request: ReviewConfirmation) = runBlocking { request.submit(::read) { candidate ->
            persist(TaskQueue.reconcile(read(), candidate).also(Validation::snapshot))
        } }
        override fun close() { file.delete() }
    }

    private fun page(server: MockWebServer? = null, images: Boolean = false, points: List<KnowledgePoint> = listOf(topic, method),
        build: (Item, List<ImageSegment>) -> AnalysisProposal = { _, segments -> AnalysisProposal(listOf(OrganizedItem("函数练习", "讨论符号", knowledge = listOf(topic.id), boundaryClear = false)), segments = segments, confidence = Confidence.PENDING) }): Snapshot {
        val item = Item(title = "合成原页")
        val provider = Provider(model = "synthetic", baseUrl = server?.url("/v1")?.toString() ?: "https://mock.invalid/v1", protocol = Protocol.CHAT, stream = false, vision = true)
        val media = Media(file = "${newId()}.png", sha256 = java.security.MessageDigest.getInstance("SHA-256").digest(pixels).joinToString("") { "%02x".format(it) }, size = pixels.size.toLong(), mime = "image/png")
        val start = completeIntake(Snapshot(providers = listOf(provider), preferences = Preferences(defaultProviderId = provider.id, autoAnalysis = true, autoConsent = true),
            media = if (images) listOf(media) else emptyList(), links = if (images) listOf(ItemMedia(item.id, media.id, effectiveMediaId = media.id, choice = ImageChoice.WHOLE)) else emptyList(), knowledgePoints = points), item)
        val pieces = if (!images) emptyList() else (1..6).map { index ->
            val student = index <= 4
            ImageSegment(mediaId = media.id, text = if (student) "原作答第 $index 行" else "教师订正第 $index 行", role = if (student) MediaRole.WORK else MediaRole.ANNOTATION,
                author = if (student) ImageAuthor.STUDENT else ImageAuthor.TEACHER, problemIndex = 0, attribution = if (student) "本题学生署名栏" else "本题教师批改栏", confidence = Confidence.SUPPORTED)
        }
        val raw = codec.encodeToString(build(item, pieces)); val task = start.tasks.single()
        var sent = TaskQueue.claim(start, task.id, "wire")
        val result = if (server == null) { sent = TaskQueue.markDispatch(sent, task.id, "wire"); raw } else runBlocking {
            server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { add(buildJsonObject {
                putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop")
            }) } }.toString()))
            AnalysisPipeline.request(sent, task, ProviderApi(true), "mock-only", if (images) listOf("data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(pixels)) else emptyList(), {}) {
                sent = TaskQueue.markDispatch(sent, task.id, "wire")
            }
        }
        val local = TaskQueue.claim(TaskResults.saveStage(sent, task.id, "wire", result, TaskStage.APPLY), task.id, "apply")
        return TaskQueue.reconcile(local, TaskResults.finish(local, task.id, "apply")).also(Validation::snapshot)
    }

    private fun field(snapshot: Snapshot, kind: ReviewKind, position: Int = 0) = snapshot.dialogues.single().fields.single { it.kind == kind && it.problem == position }
    private fun edit(snapshot: Snapshot, kind: ReviewKind, value: ReviewValue, position: Int = 0): Snapshot {
        val dialogue = snapshot.dialogues.single(); val field = field(snapshot, kind, position)
        return Dialogues.edit(if (field.locked) Dialogues.unlock(snapshot, dialogue.id, field.id) else snapshot, dialogue.id, field.id, value)
    }
    private fun prepare(snapshot: Snapshot, ids: Set<String>, state: ReviewState = ReviewState.CORRECT): Pair<Snapshot, ReviewConfirmation> {
        val id = snapshot.dialogues.single().id
        val marked = ids.fold(snapshot) { current, fieldId -> Dialogues.decide(current, id, fieldId, state) }
        return marked to ReviewConfirmation.freeze(marked.dialogues.single(), ids)
    }
    private fun ids(snapshot: Snapshot, vararg kinds: ReviewKind) = snapshot.dialogues.single().fields.filter { it.kind in kinds }.map { it.id }.toSet()
    private fun submit(snapshot: Snapshot, selection: Set<String>, state: ReviewState = ReviewState.CORRECT): Snapshot {
        val (marked, request) = prepare(snapshot, selection, state)
        return Store(marked).use { it.confirm(request); it.read() }
    }

    @Test fun twelveSelectedPersistTextsPiecesAndOneEdgeButNotManuallyRemovedMethod() {
        MockWebServer().use { server ->
            var page = page(server, images = true)
            val original = page.items.single(); page = TaskQueue.reconcile(page, MethodCatalog.link(page, original.id, method.id, false))
            page = edit(page, ReviewKind.TITLE, ReviewValue(text = "人工核对标题"))
            page = edit(page, ReviewKind.METHODS, ReviewValue(labels = listOf(method.id)))
            val dialogue = page.dialogues.single(); val selection = dialogue.fields.map { it.id }.toSet(); assertEquals(12, selection.size)
            val (marked, request) = prepare(page, selection); val blocked = field(page, ReviewKind.METHODS); val knowledge = field(page, ReviewKind.KNOWLEDGE)
            Store(marked).use { store ->
                val result = store.confirm(request); val opened = store.read(); val item = opened.item(original.id)
                assertEquals(selection, result.intent.keys); assertEquals(selection - blocked.id, result.decisions.keys)
                assertEquals(11, result.results.values.count { it.disposition == ReviewDisposition.WRITTEN }); assertEquals(ReviewDisposition.WRITTEN, result.results[knowledge.id]?.disposition)
                assertEquals(ReviewDisposition.BLOCKED, result.results[blocked.id]?.disposition); assertTrue(result.results.getValue(blocked.id).reason.contains("人工移除"))
                assertEquals("人工核对标题", item.title); assertEquals("讨论符号", item.text)
                assertEquals((1..4).joinToString("\n") { "原作答第 $it 行" }, item.work); assertEquals((5..6).joinToString("\n") { "教师订正第 $it 行" }, item.annotation)
                assertEquals(TranscriptOrigin.REVIEWED, item.workSource?.origin); assertEquals(TranscriptOrigin.REVIEWED, item.annotationSource?.origin)
                assertEquals(opened.receipts.single().id, item.workSource?.receiptId); assertEquals(ReviewOrigin.USER_PROVIDED, field(opened, ReviewKind.TITLE).origin)
                assertEquals(6, opened.links.single().segments.count { it.userEdited && it.confidence == Confidence.CONFIRMED && it.problemIndex == 0 })
                assertEquals(listOf(topic.id), opened.knowledgeLinks.filter { it.active && it.role == LinkRole.INVOLVED }.map { it.knowledgeId })
                assertEquals(marked.methodLinks, opened.methodLinks); assertTrue(opened.methodAttempts.isEmpty() && opened.events.isEmpty())
                assertEquals(blocked.value, field(opened, ReviewKind.METHODS).value); assertEquals(ReviewState.PENDING, field(opened, ReviewKind.METHODS).applied)
                assertFalse(field(opened, ReviewKind.METHODS).locked); assertEquals(listOf(blocked.id), opened.dialogues.single().edits.map { it.change.fieldId })
                assertEquals(BodyState.SAVED, opened.receipts.single().targets.single().body); assertEquals(TaskStatus.COMPLETED, opened.tasks.single().status)
                assertEquals(IntakeAction.READ, IntakeProjector.all(opened).getValue(item.id).action); assertTrue(Dialogues.current(opened, opened.dialogues.single()))
                assertEquals(result, opened.dialogues.single().applications.single()); assertTrue(result.summary().contains("待处理 1 项"))
                val restart = IntakeDirectory.continueLocal(TaskQueue.recover(opened), opened.receipts.single().id)
                assertEquals(result, restart.dialogues.single().applications.single()); assertEquals(opened.items, restart.items); assertEquals(opened.methodLinks, restart.methodLinks)
                assertEquals(result, store.confirm(request)); assertEquals(2, store.writes); assertEquals(1, server.requestCount)
                assertThrows(IllegalArgumentException::class.java) { store.confirm(request.copy(fieldIds = setOf(blocked.id))) }
                assertThrows(IllegalArgumentException::class.java) { store.confirm(request.copy(revision = request.revision + 1)) }; assertEquals(opened, store.read())
            }
        }
    }

    @Test fun safeMethodAndKnowledgeAreInvolvedOnlyAndEquivalentAliasesDoNotRewrite() {
        val other = KnowledgePoint(name = "定义域", aliases = listOf("取值范围")); var page = page(points = listOf(topic, method, other))
        page = edit(page, ReviewKind.KNOWLEDGE, ReviewValue(labels = listOf("符号判断", other.id)))
        page = edit(page, ReviewKind.METHODS, ReviewValue(labels = listOf(method.id)))
        val first = submit(page, ids(page, ReviewKind.TEXT, ReviewKind.KNOWLEDGE, ReviewKind.METHODS)); val result = first.dialogues.single().applications.last()
        assertTrue(result.results.values.all { it.disposition == ReviewDisposition.WRITTEN }); assertEquals(setOf(topic.id, other.id), first.knowledgeLinks.map { it.knowledgeId }.toSet())
        assertTrue(first.knowledgeLinks.all { it.role == LinkRole.INVOLVED }); assertEquals(method.id, first.methodLinks.single().methodId); assertTrue(first.methodAttempts.isEmpty())
        val edited = edit(first, ReviewKind.KNOWLEDGE, ReviewValue(labels = listOf("取值范围", topic.id, "符号判断", topic.id)))
        val same = submit(edited, ids(edited, ReviewKind.KNOWLEDGE)); assertEquals(ReviewDisposition.UNCHANGED, same.dialogues.single().applications.last().results.values.single().disposition)
        assertEquals(first.items, same.items); assertEquals(first.knowledgeLinks, same.knowledgeLinks); assertEquals(first.knowledgeHistory, same.knowledgeHistory); assertEquals(first.events, same.events)
        val delete = edit(same, ReviewKind.KNOWLEDGE, ReviewValue(labels = listOf(topic.id))); val kept = submit(delete, ids(delete, ReviewKind.KNOWLEDGE))
        assertTrue(kept.dialogues.single().applications.last().results.values.single().reason.contains("移除")); assertEquals(first.knowledgeLinks, kept.knowledgeLinks)
    }

    @Test fun ambiguousOnlyWritesAttemptReceiptNotBodyTaskEvidenceOrApprovedHistory() {
        val twin = KnowledgePoint(name = topic.name, type = KnowledgeType.TOPIC)
        var page = page(points = listOf(topic, twin)) { _, _ -> AnalysisProposal(listOf(OrganizedItem("", "讨论符号")), confidence = Confidence.SUPPORTED) }
        page = edit(page, ReviewKind.KNOWLEDGE, ReviewValue(labels = listOf(topic.name)))
        val selected = ids(page, ReviewKind.KNOWLEDGE); val (marked, request) = prepare(page, selected)
        Store(marked).use { store ->
            val receipt = store.confirm(request); val after = store.read()
            assertEquals(ReviewDisposition.BLOCKED, receipt.results.values.single().disposition); assertTrue(receipt.results.values.single().reason.contains("唯一"))
            assertTrue(receipt.decisions.isEmpty() && receipt.changes.isEmpty() && receipt.origins.isEmpty()); assertTrue(receipt.summary().contains("本次未写入题目或关联"))
            assertEquals(marked.copy(dialogues = after.dialogues), after); assertEquals(marked.dialogues.single().fields, after.dialogues.single().fields); assertEquals(marked.dialogues.single().edits, after.dialogues.single().edits)
            assertEquals(receipt, store.confirm(request)); assertEquals(2, store.writes)
        }
    }

    @Test fun dangerousWholeBatchStaysSeparateBeforeOrAfterBodyAndRejectedCannotReplay() {
        for (order in listOf("预先同意", "预先拒绝", "先存正文")) {
            val start = page { item, _ -> AnalysisProposal(listOf(OrganizedItem("", "求最小值", knowledge = listOf(topic.id), boundaryClear = false), OrganizedItem("", "另一题", boundaryClear = false)),
                knowledgeChanges = KnowledgeReply(listOf(KnowledgeChange(KnowledgeOperation.ARCHIVE,"另行决定",listOf(item.id),ref=method.id,expectedRevision=method.revision),
                    KnowledgeChange(KnowledgeOperation.LINK,"涉及",listOf(item.id),ref=topic.id,itemId=item.id)), confidence = Confidence.SUPPORTED)) }
            val proposal = start.knowledgeProposals.single(); val page = when (order) {
                "预先同意" -> KnowledgeActions.accept(start, proposal.id)
                "预先拒绝" -> KnowledgeActions.reject(start, proposal.id)
                else -> start
            }
            val selection = setOf(field(page, ReviewKind.TEXT).id, field(page, ReviewKind.KNOWLEDGE).id)
            val after = submit(page, selection); val receipt = after.receipts.single(); val (child, other) = receipt.targets
            assertEquals(BodyState.SAVED, child.body); assertEquals(BodyState.PENDING, other.body); assertEquals("求最小值", after.item(child.itemId).text); assertFalse(after.items.any { it.id == other.itemId })
            assertTrue(after.knowledgeLinks.isEmpty()); assertEquals(page.knowledgePoints, after.knowledgePoints); assertTrue(after.knowledgeHistory.isEmpty())
            assertEquals(ReviewDisposition.BLOCKED, after.dialogues.single().applications.last().results[field(page, ReviewKind.KNOWLEDGE).id]?.disposition)
            assertTrue(IntakeDirectory.continueLocal(after, receipt.id).knowledgeLinks.isEmpty())
            if (order == "预先拒绝") assertThrows(IllegalArgumentException::class.java) { KnowledgeActions.accept(after, proposal.id) }
            else {
                val accepted = KnowledgeActions.accept(after, proposal.id); assertTrue(accepted.knowledgePoints.single { it.id == method.id }.archived)
                val checked = submit(accepted, setOf(field(after, ReviewKind.KNOWLEDGE).id)); assertEquals(ReviewDisposition.UNCHANGED, checked.dialogues.single().applications.last().results.values.single().disposition)
                assertEquals(2, checked.items.size); assertTrue(checked.events.isEmpty() && checked.methodAttempts.isEmpty())
            }
        }
    }

    @Test fun explicitlyRejectedLinkDoesNotReturnOnDirectoryContinuationOrBackupRestore() {
        val start = page(); val denied = submit(start, ids(start, ReviewKind.KNOWLEDGE), ReviewState.REJECTED)
        assertEquals(ReviewDisposition.RECORDED, denied.dialogues.single().applications.last().results.values.single().disposition)
        val saved = IntakeBodies.saveBodies(denied, denied.receipts.single().id, denied.dialogues.single().revision, setOf(denied.items.single().id),newId()).snapshot
        assertTrue(IntakeDirectory.continueLocal(saved, saved.receipts.single().id).knowledgeLinks.isEmpty())
        val again = submit(saved, ids(saved, ReviewKind.KNOWLEDGE)); assertEquals(ReviewDisposition.BLOCKED, again.dialogues.single().applications.last().results.values.single().disposition)
        val dir = Files.createTempDirectory("review-link-backup").toFile()
        try {
            for (version in listOf(start, saved)) {
                val bytes = ByteArrayOutputStream().also { Backup.write(version, dir, it) }.toByteArray()
                Backup.inspect(bytes.inputStream(), dir).use { staged ->
                    val restored = KnowledgeRestoration.prepare(staged.snapshot, saved); val receipt = restored.receipts.single()
                    assertTrue(receipt.targets.single().denies(topic)); assertFalse(receipt.directoryAllowed)
                    assertTrue(IntakeDirectory.continueLocal(restored, receipt.id).knowledgeLinks.isEmpty())
                }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun revokedInputLocksAndStorageFailureCannotBecomePartialSuccess() {
        val page = page(images = true); val (marked, request) = prepare(page, ids(page, ReviewKind.TITLE, ReviewKind.TEXT, ReviewKind.KNOWLEDGE))
        val dialogue = marked.dialogues.single(); val title = field(marked, ReviewKind.TITLE)
        assertTrue(title.locked); assertThrows(IllegalArgumentException::class.java) { Dialogues.edit(marked, dialogue.id, title.id, ReviewValue(text = "不准替换人工标题")) }
        val invalid = listOf(marked.copy(preferences = marked.preferences.copy(autoConsent = false)), marked.copy(preferences = marked.preferences.copy(contextEpoch = dialogue.contextEpoch + 1)),
            marked.copy(receipts = marked.receipts.map { it.copy(directoryAllowed = false) }),
            marked.copy(items = marked.items.map { it.copy(inputVersion = it.inputVersion + 1) }), marked.copy(items = marked.items.map { it.copy(archived = true) }),
            marked.copy(tasks = marked.tasks.map { it.copy(artifact = "{}") }), marked.copy(links = marked.links.map { it.copy(cropVersion = it.cropVersion + 1) }),
            Dialogues.put(marked, dialogue.copy(edits = listOf(ReviewEdit(ReviewChange(title.id, title.value, ReviewValue(text = "竞争值"), "冲突"))))),
            edit(marked, ReviewKind.TEXT, ReviewValue(text = "  ")))
        invalid.forEach { state -> Store(state).use { store ->
            assertThrows(IllegalArgumentException::class.java) { store.confirm(request.copy(revision = state.dialogues.single().revision)) }; assertEquals(1, store.writes); assertEquals(state, store.read())
        } }
        val outdated = Dialogues.put(marked, dialogue.copy(edits = listOf(ReviewEdit(ReviewChange(title.id, ReviewValue(text = "非当前旧值"), title.value, "过期")))))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { request.submit({ outdated }) { fail("过期修订不能提交") } } }
        assertThrows(IllegalArgumentException::class.java) { RecordCodec.decode(RecordCodec.encode(outdated)) }
        Store(marked).use { store -> store.fail = true; assertThrows(IllegalStateException::class.java) { store.confirm(request) }
            assertEquals(marked, store.read()); store.fail = false; assertEquals(request.operationId, store.confirm(request).id); assertEquals(2, store.writes) }
    }

    private fun pureBatch() = page { item, _ ->
        val links = listOf(topic, method).map { KnowledgeChange(KnowledgeOperation.LINK, "题中明确涉及", listOf(item.id), ref = it.id, itemId = item.id) }
        AnalysisProposal(listOf(OrganizedItem("", "讨论符号", knowledge = listOf(topic.id), methods = listOf(method.id), boundaryClear = false)),
            confidence = Confidence.PENDING, knowledgeChanges = KnowledgeReply(links, confidence = Confidence.SUPPORTED))
    }

    @Test fun originalPureBatchRequiresWholeSelectedScopeAndUsesActualEdges() {
        val page = pureBatch(); val proposal = page.knowledgeProposals.single(); assertTrue(proposal.awaitsBodyOnly)
        val premature = submit(page, ids(page, ReviewKind.KNOWLEDGE)); assertEquals(page.copy(dialogues = premature.dialogues), premature)
        assertTrue(premature.dialogues.single().applications.single().decisions.isEmpty())
        val partial = submit(page, ids(page, ReviewKind.TEXT, ReviewKind.KNOWLEDGE)); val receipt = partial.receipts.single()
        assertEquals(BodyState.SAVED, receipt.targets.single().body); assertTrue(partial.knowledgeLinks.isEmpty() && partial.methodLinks.isEmpty()); assertTrue(partial.knowledgeProposals.single().needsDecision)
        val resumed = IntakeDirectory.continueLocal(partial, receipt.id); assertEquals(partial, resumed)
        val done = submit(resumed, ids(resumed, ReviewKind.KNOWLEDGE, ReviewKind.METHODS)); val saved = done.knowledgeProposals.single()
        assertEquals(proposal.id, saved.id); assertEquals(ProposalState.APPLIED, saved.state); assertEquals(topic.id, done.knowledgeLinks.single().knowledgeId)
        assertEquals(method.id, done.methodLinks.single().methodId); assertEquals(1, done.knowledgeHistory.size)
        assertTrue(done.dialogues.single().applications.last().results.values.all { it.disposition == ReviewDisposition.WRITTEN }); assertTrue(done.methodAttempts.isEmpty())
    }

    @Test fun changedImpactOrFieldRejectionCannotBeRecoveredByRetryingTheOriginalBatch() {
        val page = pureBatch(); val original = page.knowledgeProposals.single(); val receiptId = page.receipts.single().id
        val accepted = KnowledgeActions.accept(page, original.id); assertNotNull(accepted.knowledgeProposals.single().agreedImpact)
        val competitor = Item(title = "另一个本地引用", knowledge = listOf(topic.name))
        val changed = accepted.copy(items = accepted.items + competitor, knowledgeLinks = listOf(ItemKnowledgeLink(competitor.id, topic.id)))
        val selection = ids(changed, ReviewKind.TEXT, ReviewKind.KNOWLEDGE, ReviewKind.METHODS); val partial = submit(changed, selection)
        assertEquals(BodyState.SAVED, partial.receipts.single().targets.single().body)
        assertEquals(2, partial.dialogues.single().applications.last().results.values.count { it.disposition == ReviewDisposition.BLOCKED })
        assertEquals(changed.knowledgeLinks, partial.knowledgeLinks); assertTrue(partial.methodLinks.isEmpty())
        val retry = submit(partial, ids(partial, ReviewKind.KNOWLEDGE, ReviewKind.METHODS)); assertTrue(retry.dialogues.single().applications.last().decisions.isEmpty())
        assertEquals(changed.knowledgeLinks, IntakeDirectory.continueLocal(retry, receiptId).knowledgeLinks)
        val denied = submit(page, ids(page, ReviewKind.METHODS), ReviewState.REJECTED); assertEquals(ProposalState.REJECTED, denied.knowledgeProposals.single().state)
        val saved = submit(denied, ids(denied, ReviewKind.TEXT, ReviewKind.KNOWLEDGE)); assertTrue(saved.knowledgeLinks.isEmpty() && saved.methodLinks.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { KnowledgeActions.accept(saved, original.id) }; assertEquals("讨论符号", saved.items.single().text)
    }

    @Test fun reviewIsNotANewEvidenceGrantEvenWhenCheckpointContainsAUsableObservation() {
        val split = KnowledgePoint(name = "分单调段数根", type = KnowledgeType.METHOD, methods = "分段后分别比较端点函数值")
        val step = "我分单调段数根，分别比较两段端点的函数值。"
        val page = page(images = true, points = listOf(split)) { _, segments ->
            val student = segments.first().copy(text = "我独立完成\n$step", attribution = "第7题下方署名的学生作答框")
            AnalysisProposal(listOf(OrganizedItem("合成练习", "7. 根据单调区间判断根的个数。", methods = listOf(split.id), printedNumber = "7", boundaryClear = false)),
                segments = listOf(student), confidence = Confidence.PENDING, methodObservations = listOf(MethodObservation(0, "7", split.id, student.id, step, MethodOutcome.SUCCESS, "已分段并比较各段端点值")))
        }
        val saved = submit(page, ids(page, ReviewKind.TEXT, ReviewKind.METHODS)); val item = saved.items.single(); val receipt = saved.receipts.single()
        assertEquals(split.id, MethodEvidence.rows(saved, receipt).getValue(item.id).single().methodId)
        assertTrue(saved.methodAttempts.isEmpty() && saved.evidenceEvents().isEmpty()); assertEquals(split.id, saved.methodLinks.single().methodId)
        val reopened = IntakeBodies.reuseSaved(RecordCodec.decode(RecordCodec.encode(saved)), item.id, receipt.id)
        assertTrue(reopened.methodAttempts.isEmpty() && reopened.evidenceEvents().isEmpty()); assertEquals(1, reopened.tasks.size)
    }

    @Test fun replayOfLinkBeforeBodyReturnsOldRefusalRatherThanContinuingIt() {
        val start = page(); val (marked, original) = prepare(start, ids(start, ReviewKind.KNOWLEDGE))
        val attempted = Store(marked).use { it.confirm(original); it.read() }; val refusal = attempted.dialogues.single().applications.single()
        assertTrue(refusal.decisions.isEmpty()); assertEquals(ReviewDisposition.BLOCKED, refusal.results.values.single().disposition)
        assertEquals(marked.items, attempted.items); assertEquals(marked.analyses, attempted.analyses); assertEquals(marked.receipts, attempted.receipts); assertEquals(marked.tasks, attempted.tasks)
        val saved = submit(attempted, ids(attempted, ReviewKind.TEXT)); val receipt = saved.receipts.single()
        Store(IntakeDirectory.continueLocal(saved, receipt.id)).use { store ->
            assertTrue(store.read().knowledgeLinks.isEmpty()); assertEquals(refusal, store.confirm(original)); assertEquals(1, store.writes)
            val current = store.read().dialogues.single(); val approved = store.confirm(ReviewConfirmation.freeze(current, original.fieldIds))
            assertEquals(ReviewDisposition.WRITTEN, approved.results.values.single().disposition); assertEquals(topic.id, store.read().knowledgeLinks.single().knowledgeId)
            assertEquals(1, store.read().items.size); assertTrue(store.read().events.isEmpty())
        }
    }

    @Test fun archivedOrRevisedIdentityCannotBeRestoredByAcceptingItsOldLabel() {
        for (archive in listOf(true, false)) {
            val page = page(); val proposal = if (archive) KnowledgeActions.archive(page, topic, false) else KnowledgeActions.propose(page, "修改节点条件", listOf(
                KnowledgeChange(KnowledgeOperation.UPDATE, "人工修订", ref = topic.id, expectedRevision = topic.revision, node = NodeDraft(topic.name, topic.type, aliases = topic.aliases, conditions = "新的条件"))), listOf(topic.id))
            val changed = TaskQueue.reconcile(proposal, KnowledgeActions.accept(proposal, proposal.knowledgeProposals.last().id))
            val dialogue = changed.dialogues.single(); assertFalse(Dialogues.current(changed, dialogue))
            val renewed = Dialogues.renew(changed, dialogue.id); val done = submit(renewed, ids(renewed, ReviewKind.TEXT, ReviewKind.KNOWLEDGE))
            assertEquals(BodyState.SAVED, done.receipts.single().targets.single().body); assertEquals(changed.knowledgePoints, done.knowledgePoints); assertTrue(done.knowledgeLinks.isEmpty())
            assertEquals(ReviewDisposition.BLOCKED, done.dialogues.single().applications.last().results[field(page, ReviewKind.KNOWLEDGE).id]?.disposition)
        }
    }
}
