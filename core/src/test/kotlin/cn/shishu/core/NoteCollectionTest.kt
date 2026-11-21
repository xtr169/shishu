package cn.shishu.core

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class NoteCollectionTest {
    @Test fun threeWritableCollectionsAndEveryNewDraftHasSelectableMetadata() {
        assertEquals(listOf("WRONG", "NOTE", "SAVED"), ItemCollection.entries.map { it.name })
        assertEquals(listOf("错题", "笔记", "收藏"), ItemCollection.entries.map { it.label })
        ItemCollection.entries.forEach { collection ->
            val preferences = Preferences(importCollection = collection)
            val draft = Captures.newItem(preferences)
            assertEquals(collection, draft.collection); assertEquals(collection.defaultReason, draft.reason)
            assertTrue(draft.source in Captures.sources); assertTrue(draft.reason in Captures.reasons)
        }
        val legacy = codec.decodeFromString<Preferences>("""{"importCollection":"CLASSROOM"}""")
        assertEquals(ItemCollection.NOTE, legacy.importCollection)
        assertEquals("\"NOTE\"", codec.encodeToString(legacy.importCollection))
    }

    @Test fun categoryAndClassroomMarkersFilterTheSameRecordsInCoreAndLibrary() {
        val preferences = Preferences(importCollection = ItemCollection.NOTE)
        val plain = Captures.newItem(preferences).copy(title = "例一", text = "求 \\(x^2\\) 的值")
        val marked = Captures.classify(Captures.newItem(Preferences()), ItemCollection.NOTE)
            .copy(title = "例二", source = "课堂", reason = "课堂重点")
        assertEquals(ItemKind.NOTE, marked.kind); assertEquals(marked, Captures.classify(marked, ItemCollection.NOTE))
        val other = Captures.newItem(Preferences()).copy(title = "例三", source = "课堂")
        var library = Snapshot(preferences = preferences)
        for (item in listOf(plain, marked, other, Item(title = "例四"))) {
            library = Captures.finish(Captures.begin(library, item).saveItem(item), item.id)
        }
        library = RecordCodec.decode(RecordCodec.encode(library)); assertEquals(preferences, library.preferences)
        val index = LibraryProjector().update(library).index
        fun matches(filter: SearchFilter, vararg ids: String) {
            assertEquals(ids.toSet(), library.search(filter).map { it.id }.toSet())
            assertEquals(ids.toSet(), index.search(filter).map { it.item.id }.toSet())
        }
        matches(SearchFilter(collection = ItemCollection.NOTE), plain.id, marked.id)
        matches(SearchFilter(query = "笔记"), plain.id, marked.id)
        matches(SearchFilter(query = "课堂重点", collection = ItemCollection.NOTE), marked.id)
        matches(SearchFilter(source = "课堂"), marked.id, other.id)
        matches(SearchFilter(reason = "课堂重点", collection = ItemCollection.NOTE), marked.id)
        matches(SearchFilter(reason = "笔记", collection = ItemCollection.NOTE), plain.id)
        assertTrue(library.events.isEmpty()); assertTrue(library.methodAttempts.isEmpty())
    }
}
