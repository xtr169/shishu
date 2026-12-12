@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.UiApplier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.button
import cn.shishu.study.ui.ComposeJvmHost.click
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.nodes
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager

class ReviewFeedbackEditorTest {
    @Test fun correctionCancelDropsOnlyThisFormAndAStaleSaveCannotApply() = runBlocking(ComposeJvmHost.clock) {
        val source = (1..14).joinToString("\n") { "第${it}行笔记 = 3" }
        val item = Item(title = "合成笔记", text = source, aiFilledText = true)
        val analysis = ItemAnalysis(itemId = item.id, inputVersion = item.inputVersion, taskId = newId())
        var snapshot by mutableStateOf(Dialogues.open(Snapshot(items = listOf(item), analyses = listOf(analysis)), item.id, analysisId = analysis.id))
        val before = snapshot; val id = before.dialogues.single().id; val page = EditorPage(); var saved = 0
        val queue = ArrayDeque<suspend () -> Unit>()
        fun open() { val dialogue = Dialogues.get(snapshot, id); page.beginReview(dialogue, dialogue.fields.single { it.kind == ReviewKind.TEXT }) }
        val root = LayoutNode(); val recomposer = Recomposer(coroutineContext); val composition = Composition(UiApplier(root), recomposer)
        val runner = launch { recomposer.runRecomposeAndApplyChanges() }; val locals = ComposeJvmHost.locals()
        fun input() = nodes(root).map { it.actions() }.single { it.contains(SemanticsActions.SetText) }
        try {
            open()
            composition.setContent { CompositionLocalProvider(*locals, LocalEditorWindow provides { _, content -> content() }) {
                ReviewCorrectionDialog(page, snapshot, Dialogues.get(snapshot, id), true, queue::addLast, { mutate -> snapshot = mutate(snapshot) }) { saved++ }
            } }
            suspend fun editLast() {
                root.click("展开编辑"); until { page.form?.group?.expanded != null && root.labeled("收起") != null }
                assertEquals(source, input()[SemanticsProperties.EditableText].text)
                assertTrue(input()[SemanticsActions.SetSelection].action!!.invoke(source.length - 1, source.length, true))
                until { input()[SemanticsProperties.TextSelectionRange] == TextRange(source.length - 1, source.length) }
                assertTrue(input()[SemanticsActions.InsertTextAtCursor].action!!.invoke(AnnotatedString("4")))
                until { input()[SemanticsProperties.EditableText].text == source.dropLast(1) + "4" }; root.click("收起")
            }
            suspend fun cancel() { root.click("取消"); until { root.labeled("取消") == null }; assertNull(page.form) }
            editLast(); cancel(); assertTrue(queue.isEmpty()); assertEquals(before, snapshot)
            open(); editLast(); root.click("保存待应用修订"); val field = snapshot.dialogues.single().fields.single { it.kind == ReviewKind.TEXT }
            snapshot = Dialogues.decide(snapshot, id, field.id, ReviewState.UNSURE)
            assertTrue(runCatching { queue.removeFirst().invoke() }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(snapshot.dialogues.single().edits.isEmpty()); assertEquals(0, saved)
            cancel(); open(); editLast(); val save = root.button("保存待应用修订"); save(); save(); assertEquals(1, queue.size)
            queue.removeFirst().invoke(); assertNull(page.form); assertEquals(1, saved)
            val dialogue = snapshot.dialogues.single(); assertEquals(source.dropLast(1) + "4", dialogue.edits.single().change.after.text)
            assertTrue(dialogue.applications.isEmpty()); assertTrue(snapshot.tasks.isEmpty()); assertEquals(source, snapshot.item(item.id).text)
        } finally { composition.dispose(); recomposer.cancel(); runner.join() }
    }

    @Test fun nativeFeedbackSelectionEditRecreationAndExplicitSendUseTheOrderedStore() = runBlocking(ComposeJvmHost.clock) {
        val original = (1..7).joinToString("\n") { "合成反馈第${it}行 +" }
        val item = Item(title = "合成题", text = "x²−1")
        val analysis = ItemAnalysis(itemId = item.id, inputVersion = item.inputVersion, taskId = newId())
        val opened = Dialogues.open(Snapshot(items = listOf(item), analyses = listOf(analysis)), item.id, analysisId = analysis.id)
        val id = opened.dialogues.single().id
        val file = Files.createTempFile("feedback-", ".sqlite"); val url = "jdbc:sqlite:$file"
        val db = DriverManager.getConnection(url)
        db.createStatement().use { it.execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT)") }
        fun persist(snapshot: Snapshot) {
            db.createStatement().use { it.executeUpdate("DELETE FROM records") }
            db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { statement ->
                RecordCodec.encode(snapshot).forEach { row ->
                    statement.setString(1, row.type); statement.setString(2, row.id); statement.setString(3, row.owner)
                    statement.setString(4, row.payload); statement.addBatch()
                }; statement.executeBatch()
            }
        }
        fun read() = DriverManager.getConnection(url).use { reader -> reader.createStatement().use { statement ->
            statement.executeQuery("SELECT * FROM records").use { rows -> RecordCodec.decode(buildList {
                while (rows.next()) add(LogicalRecord(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4)))
            }) }
        } }
        fun changes() = db.createStatement().use { it.executeQuery("SELECT total_changes()").use { rows -> rows.next(); rows.getInt(1) } }
        persist(Dialogues.draft(opened, id, original)); val before = changes()
        var current by mutableStateOf(read())
        val queue = ArrayDeque<suspend () -> Unit>(); val pages = EditorPages(); val path = listOf(Address(Place.DIALOGUE, id))
        val group = pages.at(path).group
        val locals = ComposeJvmHost.locals(); val root = LayoutNode(); val recomposer = Recomposer(coroutineContext)
        val composition = Composition(UiApplier(root), recomposer); val runner = launch { recomposer.runRecomposeAndApplyChanges() }
        val registry = SaveableStateRegistry(null) { true }
        var generation by mutableIntStateOf(0); var mounted = -1; var sent = 0
        fun input() = nodes(root).map { it.actions() }.single { it.contains(SemanticsActions.SetText) }
        fun text() = input()[SemanticsProperties.EditableText].text
        fun range() = input()[SemanticsProperties.TextSelectionRange]
        try {
            composition.setContent { key(generation) {
                CompositionLocalProvider(*locals, LocalSaveableStateRegistry provides registry, LocalEditorWindow provides { _, content -> content() }) {
                    val instance = generation
                    SideEffect { mounted = instance }
                    ReviewFeedbackEntry(group, Dialogues.get(current, id), { Dialogues.get(read(), id).draft }, queue::addLast,
                        { mutate -> persist(mutate(read())); current = read() }, current.tasks.none { it.dialogueId == id }, false, { sent++ }) { card -> card() }
                }
            } }
            root.click("展开编辑"); root.click("定位到末行"); assertEquals(TextRange(original.length), range())
            val select = input()[SemanticsActions.SetSelection].action!!
            assertTrue(select(original.length - 1, original.length, true)); until { range() == TextRange(original.length - 1, original.length) }
            assertTrue(queue.isEmpty()); assertEquals(before, changes()); assertEquals(original, text())
            assertTrue(input()[SemanticsActions.InsertTextAtCursor].action!!.invoke(AnnotatedString("−\n已核对")))
            val edited = original.dropLast(1) + "−\n已核对"; until { text() == edited }
            assertEquals(1, queue.size); queue.removeFirst().invoke(); val afterEdit = changes(); assertTrue(afterEdit > before)
            assertEquals(edited, Dialogues.get(read(), id).draft); assertTrue(read().tasks.isEmpty()); assertTrue(read().reviewTurns.isEmpty())
            val savedSelection = range(); generation++; until { mounted == generation }; assertNotNull(group.expanded); assertEquals(savedSelection, range())
            root.click("定位到首行"); root.click("收起"); assertEquals(TextRange.Zero, range()); assertEquals(original.lines().first(), text().lines().first())
            assertFalse(registry.performSave().toString().contains("合成反馈")); assertEquals(afterEdit, changes()); assertTrue(queue.isEmpty())
            val send = root.button("发送本轮反馈（一次请求）"); assertTrue(send()); assertTrue(send()); assertEquals(1, queue.size)
            assertTrue(input()[SemanticsActions.SetText].action!!.invoke(AnnotatedString("下一轮新草稿")))
            assertEquals(2, queue.size); queue.removeFirst().invoke(); queue.removeFirst().invoke()
            until { text() == "下一轮新草稿" }; send(); assertTrue("活动任务期间不能再排发送命令", queue.isEmpty())
            val stored = read(); assertEquals("下一轮新草稿", Dialogues.get(stored, id).draft); assertEquals(edited, stored.tasks.single().request)
            assertEquals(edited, stored.reviewTurns.single().text); assertEquals(1, sent); assertEquals(opened.items, stored.items)
        } finally { composition.dispose(); recomposer.cancel(); runner.join(); db.close(); Files.deleteIfExists(file) }; Unit
    }
}
