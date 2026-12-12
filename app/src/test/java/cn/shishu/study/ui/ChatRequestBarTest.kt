@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.UiApplier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.button
import cn.shishu.study.ui.ComposeJvmHost.click
import cn.shishu.study.ui.ComposeJvmHost.nodes
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ChatRequestBarTest {
    @Test fun realComposerKeepsPrivateBodyOutOfSavedStateAndOnlyExplicitlySendsItsVersion() = runBlocking(ComposeJvmHost.clock) {
        val source = (1..14).joinToString("\n") { "合成私密标记$it：" + "本次推导".repeat(32) + "+" }
        val pages = EditorPages(); val first = listOf(Address(Place.CHAT, "first")); var route by mutableStateOf(first)
        var mode by mutableStateOf(TaskKind.HINT); var density by mutableStateOf(Density(1f)); var mounted: Address? = null
        val registry = SaveableStateRegistry(null) { true }; val locals = ComposeJvmHost.locals(); val root = LayoutNode()
        val recomposer = Recomposer(coroutineContext); val composition = Composition(UiApplier(root), recomposer)
        val runner = launch { recomposer.runRecomposeAndApplyChanges() }; val requests = mutableListOf<Pair<TaskKind, String>>()
        var queued: ((Boolean) -> Unit)? = null
        fun input() = nodes(root).map { it.actions() }.single { it.contains(SemanticsActions.SetText) }
        fun text() = input()[SemanticsProperties.EditableText].text
        try {
            composition.setContent { CompositionLocalProvider(*locals, LocalSaveableStateRegistry provides registry, LocalDensity provides density,
                LocalEditorWindow provides { _, content -> content() }) {
                rememberSaveable { "可恢复的短标识" }
                key(route) { EditorRoute(pages, route) {
                    val address = route.last(); SideEffect { mounted = address }
                    ChatRequestBar(LocalEditorPage.current.group, mode, false) { task, value, callback -> requests += task to value; queued = callback }
                } }
            } }
            root.click("展开编辑"); assertTrue(input()[SemanticsActions.SetText].action!!.invoke(AnnotatedString(source)))
            until { text() == source }; root.click("定位到首行"); root.click("定位到末行")
            assertTrue(input()[SemanticsActions.SetSelection].action!!.invoke(source.length, source.length - 1, true))
            until { input()[SemanticsProperties.TextSelectionRange] == TextRange(source.length, source.length - 1) }
            val payload = registry.performSave().toString(); assertTrue(payload.contains("可恢复的短标识")); assertFalse(payload.contains("合成私密标记")); assertTrue(payload.length < 1024)
            route = first + Address(Place.CHAT); until { mounted == Address(Place.CHAT) }; assertEquals("", text())
            assertTrue(input()[SemanticsActions.SetText].action!!.invoke(AnnotatedString(source))); until { text() == source }
            assertEquals(TextRange(source.length), input()[SemanticsProperties.TextSelectionRange]); mode = TaskKind.ANALYZE
            route = first; density = Density(1.5f, 1.7f); until { mounted == first.last() }
            assertEquals(TextRange(source.length, source.length - 1), input()[SemanticsProperties.TextSelectionRange])
            assertTrue(input()[SemanticsActions.SetSelection].action!!.invoke(source.length - 1, source.length, true))
            until { input()[SemanticsProperties.TextSelectionRange] == TextRange(source.length - 1, source.length) }
            assertTrue(input()[SemanticsActions.InsertTextAtCursor].action!!.invoke(AnnotatedString("−\n再问")))
            val edited = source.dropLast(1) + "−\n再问"; until { text() == edited }; root.click("收起")
            assertEquals(source.lines().first(), text().lines().first()); assertTrue(requests.isEmpty())
            val send = root.button("发送"); send(); send(); assertEquals(listOf(TaskKind.ANALYZE to edited), requests)
            assertTrue(input()[SemanticsActions.SetText].action!!.invoke(AnnotatedString("继续输入"))); queued!!(true); until { text() == "继续输入" }
            assertEquals(1, requests.size)
        } finally { composition.dispose(); recomposer.cancel(); runner.join() }
    }
}
