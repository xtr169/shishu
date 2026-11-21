package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

internal fun pageFixture(): Snapshot {
    val original = Item(title = "合成原页", collection = ItemCollection.WRONG)
    val media = Media(file = "${newId()}.png", sha256 = "b".repeat(64), size = 1, mime = "image/png")
    val draft = Captures.begin(Snapshot(preferences = Preferences(autoConsent = true, autoAnalysis = true), media = listOf(media),
        links = listOf(ItemMedia(original.id, media.id, effectiveMediaId = media.id, choice = ImageChoice.WHOLE))), original)
    val closed = Captures.finish(draft, original.id); val saved = Intakes.finish(closed, closed.captures.single())
    val receipt = saved.receipts.single(); val task = saved.tasks.single()
    val proposal = AnalysisProposal((5..7).map { OrganizedItem("", "合成条件 $it", printedNumber = "$it") }, confidence = Confidence.SUPPORTED,
        segments = listOf(ImageSegment(mediaId = media.id, role = MediaRole.ANNOTATION, text = "归属不明的批注")))
    return IntakeBodies.bind(TaskQueue.update(saved, task.copy(artifact = codec.encodeToString(proposal))), receipt, proposal).also(Validation::snapshot)
}

class IntakeBodiesTest {
    @Test fun pageFiveSixSevenReopensWithExactIdsAndIndependentRemainingActions() {
        val original = pageFixture(); val receipt = original.receipts.single(); val ids = receipt.targets.map { it.itemId }
        val operation = newId(); val selected = ids.take(2).toSet()
        val partial = IntakeBodies.saveBodies(original, receipt.id, 1, selected, operation)
        val saved = RecordCodec.decode(RecordCodec.encode(partial.snapshot)); val view = IntakeProjector.all(saved).getValue(receipt.sourceId)
        assertEquals("已存 2 道，1 道待核对", view.summary); assertEquals("合成条件 6", saved.item(view.openIds[1]).text)
        assertEquals(receipt.images.single().effectiveMediaId, saved.links.single { it.itemId == ids[1] }.effectiveMediaId)
        assertEquals("合成原页", saved.item(receipt.sourceId).title); assertEquals(listOf(receipt.sourceId), saved.item(ids[1]).sourceIds)
        assertEquals(saved, IntakeBodies.saveBodies(saved, receipt.id, 1, selected, operation).snapshot)
        assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(saved, receipt.id, 1, setOf(ids.last()), newId()) }
        val final = IntakeBodies.saveBodies(saved, receipt.id, 2, setOf(ids.last()), newId()).snapshot
        val skipped = IntakeBodies.skip(saved, receipt.id, 2, ids.last())
        for (result in listOf(final, skipped)) {
            Validation.snapshot(result); assertEquals(TaskStatus.COMPLETED, result.tasks.single().status)
            assertTrue(result.items.all { it.annotation.isEmpty() && it.work.isEmpty() }); assertTrue(result.events.isEmpty() && result.methodAttempts.isEmpty())
        }
        assertEquals(4, final.items.size); assertEquals(3, skipped.items.size); assertEquals(3, skipped.dialogues.single().targets.size)
        assertEquals("已存 2 道，跳过 1 道", IntakeProjector.all(skipped).getValue(receipt.sourceId).summary)
        val removed = final.deleteItem(ids[0]); Validation.snapshot(removed); assertFalse(ids[0] in IntakeProjector.all(removed).getValue(receipt.sourceId).openIds)
    }

    @Test fun deniedFieldRollsBackWholeSelectedSetAndEvidenceCannotCreateChild() {
        val original = pageFixture(); val receipt = original.receipts.single(); val dialogue = original.dialogues.single()
        val rejected = Dialogues.decide(original, dialogue.id, IntakeBodies.text(dialogue, 1).id, ReviewState.REJECTED)
        assertThrows(IllegalArgumentException::class.java) { IntakeBodies.saveBodies(rejected, receipt.id, 2, receipt.targets.take(2).map { it.itemId }.toSet(), newId()) }
        assertEquals(1, rejected.items.size); assertTrue(rejected.dialogues.single().applications.isEmpty())
        assertEquals(2, IntakeBodies.saveBodies(rejected, receipt.id, 2, setOf(receipt.targets.first().itemId), newId()).snapshot.items.size)
        val title = dialogue.fields.first { it.kind == ReviewKind.TITLE }; val marked = Dialogues.decide(original, dialogue.id, title.id, ReviewState.CORRECT)
        assertThrows(IllegalArgumentException::class.java) { Dialogues.apply(marked, dialogue.id, newId(), 2, setOf(title.id)) }
    }
}
