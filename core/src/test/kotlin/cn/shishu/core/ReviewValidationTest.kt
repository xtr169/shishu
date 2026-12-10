package cn.shishu.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test
import cn.shishu.core.ReviewDialogueTest.Companion.fixture
import cn.shishu.core.ReviewDialogueTest.Companion.tx
import cn.shishu.core.ReviewDialogueTest.Companion.field
import cn.shishu.core.ReviewDialogueTest.Companion.applyFields
import cn.shishu.core.ReviewDialogueTest.Companion.propose
import java.nio.file.Files
import java.sql.DriverManager
import java.io.ByteArrayOutputStream

class ReviewValidationTest {
    private fun request(): Pair<Snapshot, ReviewReply> {
        var s = fixture(image = true); val d = s.dialogues.single()
        s = tx(s) { Dialogues.send(Dialogues.draft(it, d.id, "合成反馈"), d.id) }
        val current = s.dialogues.single(); val f = field(s, ReviewKind.SEGMENT)
        return s to ReviewReply(dialogueId = d.id, itemId = d.itemId, inputVersion = d.inputVersion,
            inputDigest = d.inputDigest, revision = current.revision, images = d.images, message = "合成澄清", unresolved = emptyList(),
            changes = listOf(ReviewChange(f.id, f.value, f.value.copy(segment = f.value.segment!!.copy(text = "局部修订")), "仅修改此片段")))
    }
    @Test fun invalidIdsSourcesVersionBeforeDuplicateAndBoundsAreRejected() {
        val (s, good) = request(); val c = good.changes.single(); val seg = c.after.segment!!
        val bad = listOf(good.copy(schema = 2), good.copy(itemId = newId()), good.copy(dialogueId = newId()), good.copy(inputVersion = 999),
            good.copy(revision = 999), good.copy(inputDigest = "not-current"), good.copy(images = emptyList()), good.copy(unresolved = listOf(newId())),
            good.copy(changes = listOf(c, c)), good.copy(changes = listOf(c.copy(fieldId = newId()))),
            good.copy(changes = listOf(c.copy(before = ReviewValue()))), good.copy(changes = listOf(c.copy(reason = "")))) +
            listOf(seg.copy(id = newId()), seg.copy(mediaId = newId()), seg.copy(cropVersion = 9), seg.copy(userEdited = true),
                seg.copy(confidence = Confidence.CONFIRMED), seg.copy(problemIndex = 4), seg.copy(role = MediaRole.MIXED), seg.copy(text = "x".repeat(12001)))
                .map { good.copy(changes = listOf(c.copy(after = c.after.copy(segment = it)))) }
        assertEquals(good, Dialogues.checkReply(s, s.tasks.last(), good))
        bad.forEach { invalid -> assertThrows(Exception::class.java) { Dialogues.checkReply(s, s.tasks.last(), invalid) } }
    }
    @Test fun unknownOrPermissionFieldsAndMalformedJsonRejected() {
        val (_, reply) = request(); val raw = codec.encodeToString(reply)
        listOf(raw.dropLast(1), raw.replace("\"schema\":1", "\"schema\":1,\"sql\":\"DELETE\""),
            raw.replace("\"reason\":", "\"confirmed\":true,\"reason\":"), "{}", "已帮你修改").forEach {
            assertThrows(Exception::class.java) { Dialogues.parse(it) }
        }
    }
    @Test fun fabricatedErrorSegmentAndCrossTypeValueRejected() {
        val (s, r) = request(); val error = field(s, ReviewKind.ERROR)
        val c = ReviewChange(error.id, error.value, error.value.copy(error = error.value.error!!.copy(segmentIds = listOf(newId()))), "未知引用")
        assertThrows(Exception::class.java) { Dialogues.checkReply(s, s.tasks.last(), r.copy(changes = listOf(c))) }
        val field = field(s, ReviewKind.KNOWLEDGE)
        Dialogues.validateValue(s.dialogues.single(), field, ReviewValue(labels = listOf("重复", "重复")))
        listOf(ReviewValue(text = "混入非法字段", labels = listOf("函数零点")), ReviewValue(labels = List(21) { "知识$it" }), ReviewValue(labels = List(21) { "重复" }), ReviewValue(labels = listOf(" "))).forEach {
            assertThrows(Exception::class.java) { Dialogues.validateValue(s.dialogues.single(), field, it) }
        }
    }
    @Test fun cancellationRecoveryAndFailedParseNeverCreateAnApplicablePatch() {
        val (start, reply) = request(); val t = start.tasks.last()
        var s = TaskQueue.claim(start, t.id, "lease")
        s = TaskQueue.partial(s, t.id, "lease", "{\"message\":\"接收一部分")
        val stopped = TaskQueue.stop(s, t.id)
        assertEquals(stopped, TaskResults.saveStage(stopped, t.id, "lease", codec.encodeToString(reply), TaskStage.APPLY))
        assertTrue(stopped.dialogues.single().edits.isEmpty()); assertFalse(stopped.messages.single().text.isBlank())
        val recovered = TaskQueue.recover(s.copy(tasks = s.tasks.map { if (it.id == t.id) it.copy(manualRetry = true) else it }))
        assertEquals(TaskStatus.FAILED, recovered.tasks.last().status); assertTrue(recovered.dialogues.single().edits.isEmpty())
        assertEquals(s.reviewTurns, recovered.reviewTurns)
    }
    @Test fun overContextBudgetNeverSilentlyDropsHistory() {
        val s = fixture(); val d = s.dialogues.single()
        val huge = s.copy(reviewTurns = List(20) { ReviewTurn(dialogueId = d.id, taskId = newId(), role = "user", text = "字".repeat(6000)) })
        assertThrows(IllegalArgumentException::class.java) { Dialogues.send(Dialogues.draft(huge, d.id, "继续"), d.id) }
        assertEquals(0, huge.tasks.count { it.kind == TaskKind.REVIEW })
    }
    @Test fun sqliteReopenRetainsPendingPatchLocksDraftTurnsAndApplyHistory() {
        var s = fixture(); val f = field(s, ReviewKind.KNOWLEDGE)
        s = applyFields(s, listOf(f.id))
        s = propose(s, field(s, ReviewKind.TEXT), ReviewValue(text = "x²−1"))
        s = Dialogues.draft(s, s.dialogues.single().id, "还没发出的反馈")
        val file = Files.createTempFile("review-synthetic", ".sqlite").toFile()
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
                c.createStatement().execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))")
                c.autoCommit = false
                c.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { stmt -> RecordCodec.encode(s).forEach { r ->
                    stmt.setString(1,r.type); stmt.setString(2,r.id); stmt.setString(3,r.owner); stmt.setString(4,r.payload); stmt.addBatch()
                }; stmt.executeBatch() }; c.commit()
            }
            val restored = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c -> c.createStatement().executeQuery("SELECT * FROM records").use { rows ->
                RecordCodec.decode(buildList { while(rows.next()) add(LogicalRecord(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4))) })
            } }
            assertEquals(s, restored); assertTrue(Dialogues.current(restored, restored.dialogues.single()))
        } finally { file.delete() }
    }
    @Test fun backupRoundTripAndSchemasOneTwoThreeMigrateWithoutChangingProvider() {
        var s = fixture(); s = propose(s, field(s, ReviewKind.TEXT), ReviewValue(text = "x²−1"))
        val dir = Files.createTempDirectory("review-backup").toFile()
        try {
            val bytes = ByteArrayOutputStream().also { Backup.write(s, dir, it) }.toByteArray()
            Backup.inspect(bytes.inputStream(), dir).use { assertEquals(s.dialogues, it.snapshot.dialogues); assertEquals(s.reviewTurns, it.snapshot.reviewTurns) }
            val provider = Provider(model = "synthetic", effort = "max", outputTokens = 524288, timeoutSeconds = 6000)
            for (schema in 1..3) {
                val old = Snapshot(schema = schema, items = listOf(Item(text = "合成旧题")), providers = listOf(provider), preferences = Preferences(defaultProviderId = provider.id))
                val next = RecordCodec.decode(RecordCodec.encode(old))
                assertEquals(7, next.schema); assertEquals(old.providers, next.providers); assertEquals(old.items.single().id, next.items.single().id)
                assertTrue(next.dialogues.isEmpty())
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun restoredEpochRequiresExplicitRenewalAndInvalidatesOldLeases() {
        val (s, _) = request(); val d = s.dialogues.single(); val t = s.tasks.last()
        val old = TaskQueue.claim(s, t.id, "old")
        val restored = old.copy(preferences = old.preferences.copy(contextEpoch = old.preferences.contextEpoch + 1))
        assertFalse(TaskQueue.owns(restored, t.id, "old")); assertFalse(Dialogues.current(restored, d))
        val renewed = Dialogues.renew(restored, d.id)
        assertTrue(Dialogues.current(renewed, renewed.dialogues.single())); assertTrue(renewed.dialogues.single().edits.isEmpty())
    }
    @Test fun originalAmbiguityAndStableAnalysisProvenanceSurviveAndAreValidated() {
        val base = fixture(); val task = base.tasks.single()
        val proposal = codec.decodeFromString<AnalysisProposal>(task.artifact)
        val input = base.copy(dialogues = emptyList(), tasks = listOf(task.copy(artifact = codec.encodeToString(proposal.copy(
            items = proposal.items.map { it.copy(uncertainty = "第二行字符不清，不能猜测") } )))))
        var s = Dialogues.open(input, input.items.single().id, taskId = task.id); val d = s.dialogues.single()
        assertTrue(d.sourceNotes.single().contains("第二行字符不清"))
        s = Dialogues.send(Dialogues.draft(s, d.id, "继续核对"), d.id)
        assertTrue(Dialogues.context(s, s.tasks.last()).contains("第二行字符不清"))
        val invalid = s.copy(analyses = listOf(ItemAnalysis(itemId = d.itemId, inputVersion = 1, taskId = task.id,
            sourceItemId = newId(), sourceVersion = 1)))
        assertThrows(IllegalArgumentException::class.java) { Validation.snapshot(invalid) }
    }

}
