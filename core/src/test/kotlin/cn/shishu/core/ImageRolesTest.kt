package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ImageRolesTest {
    private fun base(): Snapshot {
        val s = Snapshot().saveItem(Item(title = "多图题", collection = ItemCollection.WRONG, knowledge = listOf("导数")))
        val media = (0..2).map { Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 1, mime = "image/png") }
        return s.copy(media = media, links = media.map { ItemMedia(s.items.single().id, it.id, effectiveMediaId = it.id, choice = ImageChoice.WHOLE) })
    }
    private fun segment(s: Snapshot, role: MediaRole, author: ImageAuthor, index: Int? = 0, text: String = "x平方导数为x") =
        ImageSegment(mediaId = s.media.first().id, role = role, author = author, problemIndex = index, text = text,
            attribution = if (author == ImageAuthor.UNKNOWN) "" else "用户标注对应作者与题号", confidence = Confidence.SUPPORTED)
    private fun proposal(segments: List<ImageSegment>, items: List<OrganizedItem> = listOf(OrganizedItem("题", "求导", knowledge = listOf("导数")))) =
        AnalysisProposal(items, segments = segments, confidence = Confidence.SUPPORTED,
            errors = listOf(ErrorCandidate("导数", ErrorCategory.CALCULATION, "x平方导数为x", "合成引用", QuoteSource.EXTRACTED_WORK, Confidence.SUPPORTED, problemIndex = 0)))
    private fun apply(s: Snapshot, p: AnalysisProposal): Snapshot {
        var next = TaskQueue.enqueue(s, TaskKind.ORGANIZE, s.items.first().id); val t = next.tasks.last()
        next = TaskQueue.claim(next, t.id, "lease"); next = TaskQueue.checkpoint(next, t.id, "lease", codec.encodeToString(p), TaskStage.APPLY)
        next = AnalysisPipeline.apply(next, t.id, "lease")
        return if (next.tasks.last().status == TaskStatus.NEEDS_CONFIRMATION) AnalysisPipeline.confirm(next, t.id) else next
    }
    @Test fun sameImageCanRetainQuestionStudentWorkAndTeacherCorrection() {
        val s = base(); val segments = listOf(segment(s, MediaRole.QUESTION, ImageAuthor.UNKNOWN, text = "题干"),
            segment(s, MediaRole.WORK, ImageAuthor.STUDENT), segment(s, MediaRole.ANNOTATION, ImageAuthor.TEACHER, text = "正确答案2x"))
        val result = apply(s, proposal(segments))
        assertEquals(3, result.analyses.single().segments.size); assertEquals(1, result.events.size)
        assertEquals("x平方导数为x", result.analyses.single().extractedWork)
        assertEquals("正确答案2x", result.analyses.single().extractedAnnotation)
        assertEquals("求导", result.items.single().text)
    }
    @Test fun teacherAndUnknownAuthorsNeverBecomeStudentFailureEvenAfterConfirmation() {
        val s = base()
        for (author in listOf(ImageAuthor.TEACHER, ImageAuthor.UNKNOWN)) {
            val result = apply(s, proposal(listOf(segment(s, MediaRole.WORK, author))))
            assertTrue(result.events.isEmpty()); assertTrue(result.analyses.single().errors.isEmpty())
        }
    }
    @Test fun inventedUnattributedExtractedTextCannotBecomeEvidence() {
        val s = base()
        val result = apply(s, proposal(emptyList()).copy(extractedWork = "x平方导数为x"))
        assertTrue(result.events.isEmpty()); assertEquals("", result.analyses.single().extractedWork)
    }
    @Test fun manualSegmentsOverrideContradictoryModelAndSurviveReanalysis() {
        val s = base(); val manual = segment(s, MediaRole.ANNOTATION, ImageAuthor.TEACHER).copy(userEdited = true, confidence = Confidence.CONFIRMED)
        val corrected = s.copy(links = s.links.mapIndexed { n, l -> if (n == 0) l.copy(role = MediaRole.MIXED, userRole = true, segments = listOf(manual)) else l })
        val result = apply(corrected, proposal(listOf(segment(s, MediaRole.WORK, ImageAuthor.STUDENT))))
        assertEquals(listOf(manual), result.analyses.single().segments); assertTrue(result.events.isEmpty()); assertEquals(listOf(manual), result.links.first().segments)
    }
    @Test fun unsupportedImageOrQuestionAttributionIsRejectedOrRemainsUnknown() {
        val s = base()
        assertThrows(IllegalArgumentException::class.java) { AnalysisPipeline.sourced(s, s.items.single().id, proposal(listOf(segment(s, MediaRole.WORK, ImageAuthor.STUDENT).copy(mediaId = newId())))) }
        val result = apply(s, proposal(listOf(segment(s, MediaRole.WORK, ImageAuthor.STUDENT, index = null))))
        assertTrue(result.events.isEmpty()); assertNull(result.analyses.single().segments.single().problemIndex)
    }
    @Test fun multiProblemPageOnlyAssignsErrorsToExplicitlyMatchedChild() {
        val s = base(); val segments = listOf(segment(s, MediaRole.WORK, ImageAuthor.STUDENT, 0),
            segment(s, MediaRole.WORK, ImageAuthor.STUDENT, 1, "另一题过程"), segment(s, MediaRole.UNKNOWN, ImageAuthor.UNKNOWN, null, "模糊区域"))
        val p = proposal(segments, listOf(OrganizedItem("甲", "求x平方导数", knowledge = listOf("导数")), OrganizedItem("乙", "求x立方导数", knowledge = listOf("导数"))))
        val result = apply(s, p)
        assertEquals(3, result.items.size); assertTrue(result.items.first().archived)
        assertEquals(1, result.events.size); assertEquals(result.items[1].id, result.events.single().itemId)
        assertEquals("另一题过程", result.analyses.first { it.itemId == result.items[2].id }.extractedWork)
        assertTrue(result.analyses.none { a -> a.segments.any { it.role == MediaRole.UNKNOWN } })
        Validation.snapshot(result)
    }
    @Test fun fullInputUsesAllImagesInUserOrderAndExcludesOldAiConclusions() {
        val s = base(); val item = s.items.single()
        val updated = s.copy(items = listOf(item.copy(text = "旧AI猜题干", aiFilledText = true, work = "新的手工过程", originalText = "已被人工更正的旧输入")), links = s.links.reversed())
        val full = ImageInputs.fullText(updated, item.id)
        assertTrue(full.contains("新的手工过程")); assertFalse(full.contains("旧AI猜题干")); assertFalse(full.contains("已被人工更正的旧输入"))
        assertEquals(s.media.map { it.id }.reversed(), ImageInputs.sources(updated, item.id).map { it.mediaId })
        assertEquals(MediaRole.AUTO, ItemMedia(item.id, newId()).role)
    }
    @Test fun manualRoleChangeDoesNotRevalidateSegmentsOutsideNewCrop() {
        var s = base(); val id = s.items.single().id
        val old = segment(s, MediaRole.WORK, ImageAuthor.STUDENT).copy(userEdited = true, cropVersion = 1)
        s = s.copy(links = s.links.mapIndexed { n, l -> if (n == 0) l.copy(cropVersion = 2, segments = listOf(old)) else l })
        s = Captures.begin(s, s.item(id))
        s = Captures.correct(s, id, s.media.first().id, MediaRole.MIXED, listOf(old), confirmSegments = false)
        assertEquals(1L, s.links.first().segments.single().cropVersion)
        assertTrue(AnalysisPipeline.sourced(s, id, proposal(emptyList())).segments.isEmpty())
    }
}
