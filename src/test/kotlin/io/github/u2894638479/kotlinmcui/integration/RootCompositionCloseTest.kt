package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.dsl.ui.Row
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.center
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.text.CodePoints
import kotlinx.coroutines.Job
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.*

class RootCompositionCloseTest {
    private var previous: (() -> DslPlatformUtils)? = null
    private val roots = mutableListOf<DslRoot>()
    @BeforeEach fun before() { previous = TestRuntime.publish() }
    @AfterEach fun after() {
        try { roots.forEach { it.close() } } finally { TestRuntime.restore(previous) }
    }

    private class Value(var text: String = "") : StableRW<String> {
        override fun getValue() = text
        override fun setValue(value: String) { text = value }
    }

    private inner class ComposingField {
        val root = TestRoot.newRoot().also { roots += it }
        val value = Value()
        val events = mutableListOf<String>()
        var disposals = 0
        var onCancel: () -> Unit = {}
        var onEnd: () -> Unit = {}
        var onDispose: () -> Unit = {}
        var onKey: () -> Unit = {}
        val screen = TestRoot.screen(root, "composition close") {
            local.dispose("lifetime") { disposals++; events += "dispose"; onDispose() }
            EditableText(Modifier.size(100.px, 100.px), value, id = "edit").change { inner ->
                object : DslComponent by inner {
                    override fun preedit(info: PreeditInfo) {
                        assertEquals(0, disposals, "composition must end before local disposal")
                        inner.preedit(info)
                        events += if (info.isEmpty) "preedit:end" else "preedit:start"
                        if (info.isEmpty) onEnd()
                    }
                    override fun onPointer(event: PointerEvent): PointerResult {
                        val result = inner.onPointer(event)
                        if (event is PointerEvent.Cancel) {
                            assertEquals(0, disposals)
                            events += "cancel"
                            onCancel()
                        }
                        return result
                    }
                    context(eventModifier: KeyModifiers)
                    override fun keyDown(key: Key, scanCode: Int): Boolean { onKey(); return true }
                }
            }
        }
        init {
            root.children.collect(screen)
            root.rect.apply { left = 0.px; top = 0.px; right = 100.px; bottom = 100.px }
            context(TestRenderer, Unit) { root.component.render<Unit>() }
            root.dispatchPointer(PointerEvent.Down(PointerId(1), PointerKind.TOUCH, Position(10.px, 10.px),
                PointerButton.PRIMARY, setOf(PointerButton.PRIMARY), false))
            root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
            assertEquals("ni", value.text)
        }

        fun requestFromKey(block: () -> Unit) {
            onKey = block
            root.dispatchKeyDown(Key.A, 0, KeyModifiers())
        }

        fun assertEnded() {
            assertEquals(listOf("preedit:start", "cancel", "preedit:end", "dispose"), events)
            assertEquals("", value.text)
            assertEquals(1, disposals)
            assertTrue(root.isClosed)
            assertTrue(screen.isClosed)
            assertNull(root.state.focused)
            assertTrue(root.state.preedit.isEmpty)
            assertTrue(root.pointerRouter.activeTargets().isEmpty())
            assertEquals(0, root.ownedScreenCount)
            assertTrue(root.sessionScope.coroutineContext[Job]!!.isCancelled)
            assertTrue(screen.dataStore.screenJob.isCancelled)
            root.close(); screen.close()
            assertEquals(1, disposals)
            assertEquals(1, events.count { it == "preedit:end" })
            assertEquals(1, events.count { it == "cancel" })
        }
    }

    @Test fun `ordinary root close ends composition before local disposal`() {
        val field = ComposingField()
        field.root.close()
        field.assertEnded()
    }

    @Test fun `root cancellation can close its screen without losing the old composition target`() {
        val field = ComposingField()
        field.onCancel = { field.screen.close() }
        field.root.close()
        field.assertEnded()
    }

    @Test fun `a throwing cancellation that closes its screen still ends composition`() {
        val field = ComposingField()
        val failure = IllegalStateException("cancel")
        field.onCancel = { field.screen.close(); throw failure }
        assertSame(failure, assertFails { field.root.close() })
        field.assertEnded()
    }

    @Test fun `queued screen and root closes preserve the old target in either order`() {
        for (rootFirst in listOf(false, true)) {
            val field = ComposingField()
            field.onCancel = { field.screen.close(); field.root.close() }
            field.requestFromKey {
                if (rootFirst) { field.root.close(); field.screen.close() }
                else { field.screen.close(); field.root.close() }
            }
            field.assertEnded()
        }
    }

    @Test fun `composition ending can reenter screen and root close without repeating termination`() {
        val field = ComposingField()
        field.onEnd = { field.screen.close(); field.root.close() }
        field.root.close()
        field.assertEnded()
    }

    @Test fun `cancel preedit and local failures are aggregated while every close still drains`() {
        for (order in listOf("direct", "screen first", "root first")) {
            val field = ComposingField()
            var otherDisposals = 0
            val other = TestRoot.screen(field.root, "other") { local.dispose("other") { otherDisposals++ } }
            other.build()
            val cancel = IllegalStateException("cancel")
            val preedit = IllegalStateException("preedit")
            val dispose = IllegalStateException("dispose")
            field.onCancel = { field.screen.close(); other.close(); throw cancel }
            field.onEnd = { throw preedit }
            field.onDispose = { throw dispose }
            val failure = assertFails {
                when (order) {
                    "direct" -> field.root.close()
                    "screen first" -> field.requestFromKey { field.screen.close(); field.root.close() }
                    else -> field.requestFromKey { field.root.close(); field.screen.close() }
                }
            }
            assertSame(cancel, failure)
            assertEquals(listOf(preedit, dispose), failure.suppressed.toList())
            field.assertEnded()
            assertTrue(other.isClosed)
            assertEquals(1, otherDisposals)
        }
    }

    @Test fun `one owners throwing cancel cannot hide another owner or its composition from root close`() {
        val root = TestRoot.newRoot().also { roots += it }
        val value = Value()
        val events = mutableListOf<String>()
        val failure = IllegalStateException("first cancel")
        lateinit var screen: DslScreen
        screen = TestRoot.screen(root, "two owners") {
            local.dispose("lifetime") { events += "dispose" }
            Row {
                Spacer(Modifier.size(50.px, 100.px), "first").change { inner -> object : DslComponent by inner {
                    override fun onPointer(event: PointerEvent): PointerResult {
                        if (event is PointerEvent.Cancel) {
                            events += "first:cancel"
                            screen.close()
                            throw failure
                        }
                        return if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                    }
                } }
                EditableText(Modifier.size(50.px, 100.px), value, id = "edit").change { inner -> object : DslComponent by inner {
                    override fun onPointer(event: PointerEvent): PointerResult = inner.onPointer(event).also {
                        if (event is PointerEvent.Cancel) events += "edit:cancel"
                    }
                    override fun preedit(info: PreeditInfo) {
                        inner.preedit(info)
                        if (info.isEmpty) events += "preedit:end"
                    }
                } }
            }
        }
        root.children.collect(screen)
        root.rect.apply { left = 0.px; top = 0.px; right = 100.px; bottom = 100.px }
        context(TestRenderer, Unit) { root.component.render<Unit>() }
        screen.children[0].children.forEachIndexed { index, component ->
            root.dispatchPointer(PointerEvent.Down(PointerId(index.toLong() + 1), PointerKind.TOUCH, component.rect.center,
                PointerButton.PRIMARY, setOf(PointerButton.PRIMARY), false))
        }
        root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
        assertEquals("ni", value.text)
        assertSame(failure, assertFails { root.close() })
        for (event in listOf("first:cancel", "edit:cancel", "preedit:end", "dispose")) assertEquals(1, events.count { it == event })
        assertTrue(events.indexOf("preedit:end") > events.indexOf("first:cancel"))
        assertTrue(events.indexOf("preedit:end") > events.indexOf("edit:cancel"))
        assertTrue(events.indexOf("dispose") > events.indexOf("preedit:end"))
        assertEquals("", value.text)
        assertNull(root.state.focused)
        assertTrue(root.state.preedit.isEmpty)
        assertTrue(root.pointerRouter.activeTargets().isEmpty())
        assertEquals(0, root.ownedScreenCount)
        assertTrue(root.sessionScope.coroutineContext[Job]!!.isCancelled)
    }
}
