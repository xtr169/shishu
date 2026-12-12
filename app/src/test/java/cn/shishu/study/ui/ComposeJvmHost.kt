@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.widget.FrameLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.*
import java.lang.reflect.Proxy

internal object ComposeJvmHost {
    val clock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { delay(5); return onFrame(System.nanoTime()) }
    }
    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { instance, method, args ->
        when (method.name) { "equals" -> instance === args[0]; "hashCode" -> System.identityHashCode(instance)
            "toString" -> T::class.java.simpleName; else -> error("Unexpected platform call: ${method.name}") }
    } as T

    @OptIn(ExperimentalFoundationApi::class)
    fun locals(): Array<ProvidedValue<*>> {
        val resources = object : Resources(null, null, null) { override fun getString(id: Int) = "host resource $id" }
        val context = object : ContextWrapper(null) { override fun getResources() = resources }
        val typeface = Typeface::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val fonts = Proxy.newProxyInstance(FontFamily.Resolver::class.java.classLoader, arrayOf(FontFamily.Resolver::class.java)) { instance, method, args ->
            when { method.name.startsWith("resolve-") -> mutableStateOf(typeface); method.name == "equals" -> instance === args[0]
                method.name == "hashCode" -> System.identityHashCode(instance); else -> error("Unexpected font call: ${method.name}") }
        } as FontFamily.Resolver
        return arrayOf(LocalContext provides context, LocalView provides FrameLayout(context),
            LocalTextStyle provides TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = true)),
            LocalInspectionMode provides true, LocalConfiguration provides Configuration(), LocalDensity provides Density(1f),
            LocalOverscrollConfiguration provides null, LocalWindowInfo provides object : WindowInfo { override val isWindowFocused = true },
            LocalLayoutDirection provides LayoutDirection.Ltr, LocalFontFamilyResolver provides fonts,
            LocalHapticFeedback provides unused(), LocalClipboardManager provides unused(), LocalTextToolbar provides object : TextToolbar {
                override val status = TextToolbarStatus.Hidden
                override fun hide() = Unit
                override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
                    onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) = error("No Android selection handles on host")
            },
            LocalFocusManager provides unused(), LocalViewConfiguration provides object : ViewConfiguration {
                override val longPressTimeoutMillis = 500L; override val doubleTapTimeoutMillis = 300L
                override val doubleTapMinTimeMillis = 40L; override val touchSlop = 8f
            })
    }
    fun nodes(node: LayoutNode): Sequence<LayoutNode> = sequence { yield(node); node.children.forEach { yieldAll(nodes(it)) } }
    fun LayoutNode.actions(): SemanticsConfiguration {
        val result = SemanticsConfiguration()
        fun collect(node: Modifier.Node) {
            if (node is SemanticsModifierNode && node.kindSet and Nodes.Semantics.mask != 0) with(node) { result.applySemantics() }
            if (node is DelegatingNode) generateSequence(node.delegate) { it.child }.forEach(::collect)
        }
        generateSequence(this.nodes.head) { it.child }.forEach(::collect)
        return result
    }
    fun LayoutNode.labeled(label: String) = nodes(this).firstOrNull { node ->
        node.actions().getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            label in node.actions().getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }
    suspend fun until(predicate: () -> Boolean) = withTimeout(5000) {
        while (!predicate()) { Snapshot.sendApplyNotifications(); delay(10) }
    }
    private fun LayoutNode.buttonNode(label: String) = generateSequence(labeled(label)) { it.parent }.firstOrNull { it.actions().contains(SemanticsActions.OnClick) }
    fun LayoutNode.button(label: String): () -> Boolean {
        val node = requireNotNull(buttonNode(label))
        check(!node.actions().contains(SemanticsProperties.Disabled))
        return node.actions()[SemanticsActions.OnClick].action!!
    }
    suspend fun LayoutNode.click(label: String) {
        until { buttonNode(label)?.actions()?.contains(SemanticsProperties.Disabled) == false }; check(button(label).invoke())
        Snapshot.sendApplyNotifications(); delay(20)
    }
}
