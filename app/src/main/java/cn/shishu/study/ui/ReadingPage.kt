package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*

internal fun readerSource(vararg path: String?) = ReaderSource.of(*path)
internal fun Message.readerSource() = readerSource("message", itemId, id, role)

internal class ReadingInterval(val count: Int, val key: (Int) -> Any, val type: (Int) -> Any?,
    val content: @Composable (Int, ReaderContext) -> Unit)

internal class ReadingList(private val expanded: MutableMap<String, Boolean> = mutableStateMapOf()) {
    val intervals = mutableListOf<ReadingInterval>()
    fun block(key: String, content: @Composable ColumnScope.() -> Unit) {
        intervals.add(ReadingInterval(1, { key }, { key }) { _, _ ->
            Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        })
    }
    fun <T> items(values: List<T>, key: (T) -> Any, contentType: (T) -> Any? = { null }, content: @Composable (T) -> Unit) {
        intervals.add(ReadingInterval(values.size, { key(values[it]) }, { contentType(values[it]) }) { index, _ ->
            Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) { content(values[index]) }
        })
    }
    fun card(id: String, title: String, content: ReadingCard.() -> Unit) {
        val card = ReadingCard(id, expanded)
        card.section { Text(title, style = MaterialTheme.typography.titleMedium) }
        card.content()
        card.emit(intervals)
    }
    fun gate(id: String, title: String, note: String = "", content: ReadingList.() -> Unit) {
        val show = expanded[id] == true
        block("gate:$id") { Disclosure(title, note, show) { expanded[id] = !show } }
        if (show) content()
    }
    val cards = Cards()
    inner class Cards {
        fun <T> items(values: List<T>, key: (T) -> String, title: (T) -> String, content: ReadingCard.(T) -> Unit) {
            for (value in values) card(key(value), title(value)) { content(value) }
        }
    }
}

internal class ReadingCard(private val id: String, private val expanded: MutableMap<String, Boolean>) {
    private val parts = mutableListOf<ReadingInterval>()
    fun section(content: @Composable ColumnScope.() -> Unit) {
        val position = parts.size
        parts.add(ReadingInterval(1, { "section:$position" }, { "section" }) { _, _ ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        })
    }
    fun body(text: String, source: ReaderSource, streaming: Boolean = false) {
        if (text.isEmpty()) return
        val doc = InlineDocument(text, streaming)
        parts.add(ReadingInterval(doc.count, { "${source.digest}:${it * doc.stride}" }, { "text" }) { index, context ->
            ReaderRow(doc, index, source, context)
        })
    }
    fun gate(name: String, title: String, note: String = "", content: ReadingCard.() -> Unit) {
        val key = "$id:$name"
        val show = expanded[key] == true
        section { Disclosure(title, note, show) { expanded[key] = !show } }
        if (show) content()
    }
    fun emit(target: MutableList<ReadingInterval>) {
        parts.forEachIndexed { partIndex, part ->
            target.add(ReadingInterval(part.count, { "read:$id:${part.key(it)}" }, part.type) { index, context ->
                val first = partIndex == 0 && index == 0
                val last = partIndex == parts.lastIndex && index == part.count - 1
                val top = if (first) 16.dp else 0.dp
                val bottom = if (last) 16.dp else 0.dp
                Surface(Modifier.fillMaxWidth().padding(bottom = if (last) 14.dp else 0.dp),
                    shape = RoundedCornerShape(top, top, bottom, bottom), color = MaterialTheme.colorScheme.surface) {
                    Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp,
                        top = if (first) 18.dp else if (index == 0) 10.dp else 0.dp, bottom = if (last) 18.dp else 0.dp)) {
                        part.content(index, context)
                    }
                }
            })
        }
    }
}

@Composable private fun Disclosure(title: String, note: String, show: Boolean, toggle: () -> Unit) {
    TextButton(toggle) { Text(if (show) "收起$title" else title) }
    if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
}

@Composable internal fun ReadingPage(modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp), content: ReadingList.() -> Unit) {
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val state = rememberLazyListState()
    val context = readerContext()
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = padding) {
        val list = ReadingList(expanded).apply(content)
        for (interval in list.intervals) items(interval.count, interval.key, interval.type) { interval.content(it, context) }
    }
}

internal fun ReadingList.ItemBodyReader(item: Item) {
    card("body:${item.id}", if (item.collection == ItemCollection.NOTE || item.kind == ItemKind.NOTE) "笔记正文" else "题干") {
        body(item.text, readerSource("item", item.id, "body"))
    }
}
