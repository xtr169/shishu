package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class LibraryProjectionTest {
    private fun library(size: Int): Snapshot {
        val points = (0 until 60).map { KnowledgePoint(id = newId(), name = "知识$it", aliases = listOf("别名$it")) }
        val items = (0 until size).map { Item(title = "合成题$it", text = "中文 函数 第${it}题", work = "过程$it", knowledge = listOf(points[it % 60].name), updatedAt = it.toLong()) }
        val media = items.map { Media(file = "${newId()}.png", sha256 = "0".repeat(64), size = 10, mime = "image/png") }
        return Snapshot(items = items, media = media, links = items.mapIndexed { n, i -> ItemMedia(i.id, media[n].id) },
            knowledgePoints = points, knowledgeLinks = items.mapIndexed { n, i -> ItemKnowledgeLink(i.id, points[n % 60].id) },
            events = items.mapIndexed { n, i -> LearningEvent(itemId = i.id, kind = EvidenceKind.STUCK, detail = "合成卡点", topicIds = listOf(points[n % 60].id)) })
    }
    @Test fun indexedSearchMatchesExistingChineseFilters() {
        val s = library(120); val index = LibraryIndex(LibraryInputs(s))
        listOf(SearchFilter(), SearchFilter(query = "函数 中文"), SearchFilter(knowledge = "别名1"),
            SearchFilter(query = "无匹配"), SearchFilter(state = LearningState.STUCK), SearchFilter(since = Long.MAX_VALUE),
            SearchFilter(knowledge = s.knowledgePoints[2].id)).forEach { f -> assertEquals(s.search(f).map { it.id }, index.search(f).map { it.item.id }) }
    }
    @Test fun streamingAndTaskArtifactsReuseExactProjectionAndRows() {
        val initial = library(50); val projector = LibraryProjector()
        val s = initial.copy(tasks = listOf(StudyTask(itemId = initial.items[0].id, kind = TaskKind.ORGANIZE)))
        val first = projector.update(s)
        repeat(100) { n ->
            val changed = s.copy(messages = listOf(Message(role = "assistant", text = "片段".repeat(n))),
                tasks = s.tasks.map { it.copy(phaseDetail = "新正文$n", artifact = "合成$n") })
            assertSame(first, projector.update(changed))
        }
        assertEquals(1, projector.builds)
    }
    @Test fun taskStatusUpdatesBadgeWithoutRebuildingLibrary() {
        val s = completeIntake(Snapshot(preferences=Preferences(autoAnalysis=true,autoConsent=true)),Item(text="当前资料")); val p = LibraryProjector(); val first = p.update(s)
        val second = p.update(TaskQueue.claim(s,s.tasks.single().id,"worker"))
        assertSame(first.index, second.index); assertTrue(second.intakes.getValue(s.items.single().id).summary.contains("正在识别"))
        assertEquals(1, p.builds)
    }
    @Test fun editsDeletionsAndKnowledgeRenamesInvalidate() {
        var s = library(5); val p = LibraryProjector(); p.update(s)
        val item = s.items.first()
        s = s.saveItem(item.copy(text = "新正文")); assertEquals("新正文", p.update(s).index.rows[item.id]?.item?.text)
        val topic = s.knowledgePoints.first(); s = Knowledge.edit(s, topic.copy(name = "新知识"))
        assertEquals("新知识", p.update(s).index.rows[item.id]?.points?.first()?.name)
        s = s.deleteItem(item.id); assertFalse(p.update(s).index.rows.containsKey(item.id)); assertEquals(4, p.builds)
    }
    @Test fun suppressedVersionedEvidenceAndMemorySwitchInvalidate() {
        val s = library(2); val p = LibraryProjector(); val id = s.items[0].id; val e = s.events[0]
        assertEquals(LearningState.STUCK, p.update(s).index.rows[id]?.state)
        assertEquals(LearningState.UNASSESSED, p.update(Learning.excludeEvent(s, e.id)).index.rows[id]?.state)
        val old = s.copy(events = listOf(e.copy(inputVersion = 1)), items = s.items.map { it.copy(inputVersion = 2) })
        assertTrue(p.update(old).index.evidence.isEmpty())
        assertTrue(p.update(s.copy(preferences = s.preferences.copy(memoryEnabled = false))).index.eventsByTopic.isEmpty())
    }
    @Test fun syntheticLargeLibraryBuildOnceThenOneHundredDeltas() {
        val s = library(5000); val p = LibraryProjector(); val start = System.nanoTime(); val first = p.update(s)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        repeat(100) { assertSame(first, p.update(s.copy(messages = listOf(Message(role = "assistant", text = "delta $it"))))) }
        assertEquals(5000, first.index.rows.size); assertEquals(5000, first.index.search(SearchFilter(query = "中文" )).size)
        assertEquals(1, p.builds)
        println("Synthetic host JVM only: 5000 items, 5000 media, 5000 events, 60 topics; build ${elapsed}ms; 100 message changes, 0 index rebuilds. Not Android frame timing.")
    }
}
