package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun chineseCombinedSearchDoesNotNeedSpaces() {
        val question = Item(title = "导数零点", text = "讨论参数范围", knowledge = listOf("导数"), methods = listOf("分类讨论"), createdAt = 200)
        val state = Snapshot(items = listOf(question, Item(title = "圆锥曲线", createdAt = 300)))
        assertEquals(listOf(question), state.search(SearchFilter(query = "零点", knowledge = "导数", method = "分类", since = 100, until = 250)))
        assertTrue(state.search(SearchFilter(query = "零点", state = LearningState.STUCK)).isEmpty())
    }
    @Test fun collectingClassNotesDoesNotInferWeakness() {
        val item = Item(title = "课堂重点", reason = "课堂重点")
        val saved = Snapshot().saveItem(item)
        assertEquals(LearningState.UNASSESSED, saved.learningState(item.id))
        assertTrue(saved.events.isEmpty()); assertTrue(saved.memories.isEmpty()); assertTrue(item.answer.isEmpty())
    }
    @Test fun splitAndMergePreserveImagesAndOriginal() {
        val item = Item(title = "一页试卷", text = "原始输入")
        val media = Media(file = "test.jpg", sha256 = "abc", size = 10, mime = "image/jpeg")
        val state = Snapshot(items = listOf(item), media = listOf(media), links = listOf(ItemMedia(item.id, media.id)))
        val split = state.split(item.id, listOf("第一题" to "x", "第二题" to "y"))
        assertEquals("原始输入", split.item(item.id).text)
        assertTrue(split.item(item.id).archived)
        val children = split.search()
        assertEquals(2, children.size)
        assertTrue(children.all { child -> split.links.any { it.itemId == child.id && it.mediaId == media.id } })
        val merged = split.merge(children.map { it.id }, "合并")
        assertEquals(1, merged.search().size)
        assertEquals(2, merged.search().single().sourceIds.size)
        assertThrows(IllegalArgumentException::class.java) { merged.deleteItem(item.id) }
    }
}
