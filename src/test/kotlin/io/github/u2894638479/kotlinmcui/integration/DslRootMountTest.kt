package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.isFocused
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.tooltip
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Column
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.entry.installEntryOverlays
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.text.CodePoints
import io.github.u2894638479.kotlinmcui.widget.Presets
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * A screen belongs to the root that created it, and mounting only decides whether it is visible.
 *
 * All mount and removal paths, including the framework overlay, go through the same root check. A
 * child wrapper is a mount handle: it cannot be retargeted to insert a component that skipped the
 * check.
 */
class DslRootMountTest {
    private var previous: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() {
        previous = TestRuntime.publish()
        TestBackend.resetPreview()
    }

    @AfterEach
    fun tearDown() {
        TestRoot.setFocus(null)
        TestBackend.resetPreview()
        TestRuntime.restore(previous)
    }

    private fun page(root: DslRoot, title: String = "page") =
        TestRoot.screen(root, title) { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    private fun screenOn(root: DslRoot, title: String, body: DslFunction) =
        TestRoot.screen(root, title, body)

    private fun editable(initial: String): StableRW<String> {
        var text = initial
        return object : StableRW<String> {
            override fun getValue() = text
            override fun setValue(value: String) { text = value }
        }
    }

    /** Render the screen directly; mounting is separate because the screen already belongs to the root. */
    private fun render(screen: DslScreen) =
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { screen.render<Unit>() }

    @Test
    fun `mounting binds the screen to the root that created it`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root)
            assertSame(root, screen.dataStore.root)
            assertNull(screen.dataStore.rootState, "a screen has no tree before it is mounted")

            root.children.collect(screen)

            assertSame(root.state, screen.dataStore.rootState, "the store now reads the owner's state")
        } finally {
            root.close()
        }
    }

    @Test
    fun `an explicitly installed entry overlay is a screen of this root`() {
        val root = TestRoot.newRoot()
        try {
            assertTrue(root.children.isEmpty(), "the generic root starts empty")
            installEntryOverlays(root)
            val overlay = assertIs<DslScreen>(root.children.firstOrNull(), "the installer mounts the overlay first")
            assertEquals("Dsl Overlay", overlay.dataStore.title)
            assertSame(root, overlay.dataStore.root)
            assertSame(root.state, overlay.dataStore.rootState)
        } finally {
            root.close()
        }
    }

    @Test
    fun `collectAll binds every screen and rejects a duplicate before mutating`() {
        val root = TestRoot.newRoot()
        try {
            val first = page(root, "first")
            val second = page(root, "second")
            root.children.collectAll(listOf(first, second))
            assertSame(root.state, first.dataStore.rootState)
            assertSame(root.state, second.dataStore.rootState)

            val before = root.children.size
            val third = page(root, "third")
            assertFailsWith<IllegalStateException>("the same screen twice") {
                root.children.collectAll(listOf(third, third))
            }
            assertEquals(before, root.children.size, "a rejected list leaves no partial mount")
            assertNull(third.dataStore.rootState, "the rejected screen was not bound")
        } finally {
            root.close()
        }
    }

    @Test
    fun `a screen cannot be mounted on another root`() {
        val owner = TestRoot.newRoot()
        val other = TestRoot.newRoot()
        try {
            val screen = page(owner)
            val before = other.children.size

            assertFailsWith<IllegalStateException>("foreign-root mount") {
                other.children.collect(screen)
            }

            assertEquals(before, other.children.size, "a rejected mount does not mutate the other root")
            assertNull(screen.dataStore.rootState, "the screen was never mounted")
            assertSame(owner, screen.dataStore.root)
        } finally {
            owner.close()
            other.close()
        }
    }

    @Test
    fun `the same screen cannot be mounted twice at once`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root)
            root.children.collect(screen)
            val before = root.children.size

            assertFailsWith<IllegalStateException>("duplicate simultaneous mount") {
                root.children.collect(screen)
            }

            assertEquals(before, root.children.size, "the rejected mount did not add a second child")
        } finally {
            root.close()
        }
    }

    @Test
    fun `unmounting hides a screen and allows the same root to mount it again`() {
        val root = TestRoot.newRoot()
        try {
            var cleanups = 0
            val screen = screenOn(root, "page") {
                stable.dispose { cleanups++ }
                Spacer(Modifier.size(10.px, 10.px), "spacer")
            }
            val child = root.children.collect(screen)
            render(screen)

            root.children.remove(child)
            assertSame(root.state, screen.dataStore.rootState, "a hidden screen still belongs to its root")
            assertEquals(0, cleanups, "unmounting is reversible and does not dispose the screen")

            root.children.collect(screen)
            render(screen)
            assertEquals(0, cleanups)
        } finally {
            root.close()
        }
    }

    @Test
    fun `a stale handle cannot cancel a capture on a remounted screen`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root, "remount")
            val stale = root.children.collect(screen)
            render(screen)
            root.children.remove(stale)
            val current = root.children.collect(screen)
            val owner = screen.children.first()
            root.capturePointer(io.github.u2894638479.kotlinmcui.input.MouseButton.LEFT, owner)
            assertFailsWith<IllegalStateException> { root.children.remove(stale) }
            assertEquals(1, root.children.size)
            assertSame(owner, root.takePointer(io.github.u2894638479.kotlinmcui.input.MouseButton.LEFT)?.component)
            root.children.remove(current)
        } finally { root.close() }
    }

    @Test
    fun `root close empties a previously obtained children view`() {
        val root = TestRoot.newRoot()
        val view = root.children
        root.children.collect(page(root))
        assertEquals(1, view.size)
        root.close()
        assertTrue(view.isEmpty())
    }

    @Test
    fun `closing a mounted screen detaches its input tree`() {
        val root = TestRoot.newRoot()
        var activations = 0
        try {
            val screen = TestRoot.screen(root, "terminal") {
                Spacer(Modifier.size(30.px, 30.px), "target").clickable { activations++ }
            }
            root.children.collect(screen)
            render(screen)
            screen.close()
            assertTrue(screen.children.isEmpty())
            val position = Position(5.px, 5.px)
            context(io.github.u2894638479.kotlinmcui.input.KeyModifiers(), position) {
                root.component.mouseDown(io.github.u2894638479.kotlinmcui.input.MouseButton.LEFT)
            }
            assertEquals(0, activations)
        } finally { root.close() }
    }

    @Test
    fun `a closed screen cannot be mounted`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root)
            screen.close()
            val before = root.children.size

            assertFailsWith<IllegalStateException>("closed-screen mount") {
                root.children.collect(screen)
            }

            assertEquals(before, root.children.size, "a rejected mount does not mutate the tree")
        } finally {
            root.close()
        }
    }

    @Test
    fun `a root child handle cannot be retargeted`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root)
            val child = root.children.collect(screen)
            val replacementScreen = TestRoot.screen(root, "replacement") {
                Spacer(Modifier.size(20.px, 20.px), "replacement")
            }
            replacementScreen.build()
            val replacement = replacementScreen.children[0]

            assertFailsWith<IllegalStateException>("retargeting a root child") {
                child.change(replacement)
            }

            assertSame(screen, child.currentComponent(), "the failed change leaves the mount handle intact")
            assertSame(screen, root.children.last())
        } finally {
            root.close()
        }
    }

    @Test
    fun `the debug overlay reports the focus of its own tree`() {
        val root = TestRoot.newRoot()
        try {
            val screen = page(root)
            root.children.collect(screen)
            val target = DslId("target")

            root.state.setFocus(target)

            assertEquals(target, screen.dataStore.debugOverlay.focusedId, "the overlay reads its own root")
            assertNotEquals(target, TestRoot.focused, "the fixture's main root did not see the write")
        } finally {
            root.close()
        }
    }

    @Test
    fun `preeditUsing reports whether the focused component accepts text input`() {
        val root = TestRoot.newRoot()
        try {
            val screen = screenOn(root, "ime") {
                Column {
                    EditableText(stringProp = editable("abc"), preeditSelfRendered = false, id = "editor")
                    Spacer(Modifier.size(10.px, 10.px), "plain")
                }
            }
            root.children.collect(screen)
            TestBackend.mouseAt(Position(500.px, 500.px))
            render(screen)
            val column = screen.children[0]
            val editor = column.children[0]
            val plain = column.children[1]

            assertFalse(root.preeditUsing, "nothing is focused")

            root.state.setFocus(editor.identity)
            assertTrue(root.preeditUsing, "the focused editor accepts text input")

            root.state.setFocus(plain.identity)
            assertFalse(root.preeditUsing, "a spacer has no preedit area")
        } finally {
            root.close()
        }
    }

    @Test
    fun `the tooltip is built from the focus of its own tree`() {
        val root = TestRoot.newRoot()
        try {
            val screen = screenOn(root, "tooltip") {
                Spacer(Modifier.size(10.px, 10.px), "target").tooltip { Presets.Text { "tip" } }
            }
            root.children.collect(screen)
            // Keep the pointer off the component: only the focused path may build a tooltip layer here.
            TestBackend.mouseAt(Position(500.px, 500.px))
            render(screen)
            val target = screen.children[0]
            val withoutFocus = screen.children.size

            root.state.setFocus(target.identity)
            render(screen)

            assertEquals(withoutFocus + 1, screen.children.size, "the tooltip layer comes from its own root")
        } finally {
            root.close()
        }
    }

    @Test
    fun `the IME box is built from the preedit of its own tree`() {
        val root = TestRoot.newRoot()
        try {
            val screen = screenOn(root, "ime") {
                // Let the framework draw the IME box: an editor that renders its own preedit has none.
                EditableText(stringProp = editable("abc"), preeditSelfRendered = false, id = "box")
            }
            root.children.collect(screen)
            TestBackend.mouseAt(Position(500.px, 500.px))
            render(screen)
            val box = screen.children[0]
            val withoutPreedit = screen.children.size

            root.state.setFocus(box.identity)
            root.state.setPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
            render(screen)

            assertEquals(withoutPreedit + 1, screen.children.size, "the IME box comes from its own root")
        } finally {
            root.close()
        }
    }

    /** The public entry for driving focus from code, and the fact that it acts on one root only. */
    @Test
    fun `setFocus moves the focus of its own root and leaves another root alone`() {
        val rootA = TestRoot.newRoot()
        val rootB = TestRoot.newRoot()
        try {
            val screenA = screenOn(rootA, "a") {
                EditableText(stringProp = editable("abc"), preeditSelfRendered = false, id = "field")
            }
            val screenB = screenOn(rootB, "b") {
                EditableText(stringProp = editable("def"), preeditSelfRendered = false, id = "field")
            }
            rootA.children.collect(screenA)
            rootB.children.collect(screenB)
            TestBackend.mouseAt(Position(500.px, 500.px))
            render(screenA)
            render(screenB)
            val fieldA = screenA.children[0]
            val fieldB = screenB.children[0]

            rootA.setFocus(fieldA.identity)

            assertTrue(fieldA.isFocused, "the root's own component takes the focus")
            assertFalse(fieldB.isFocused, "a component with the same identity on another root is untouched")
        } finally {
            rootA.close()
            rootB.close()
        }
    }

    /** Closing a root is a door: after it, every way of using the root fails, and only that root. */
    @Test
    fun `a closed root refuses mounting, rendering and setting focus`() {
        val root = TestRoot.newRoot()
        val open = TestRoot.newRoot()
        try {
            val mounted = root.children.collect(page(root))
            val hidden = page(root, "hidden")
            root.close()

            assertFailsWith<IllegalStateException>("accessing children") { root.children }
            assertFailsWith<IllegalStateException>("mounting") { root.children.collect(hidden) }
            assertFailsWith<IllegalStateException>("unmounting") { root.children.remove(mounted) }
            assertFailsWith<IllegalStateException>("rendering") {
                kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
            }
            assertFailsWith<IllegalStateException>("setting the focus") { root.setFocus(DslId("target")) }

            // Another root is unaffected: the door closes one tree, not the process.
            open.children.collect(page(open, "open"))
            open.setFocus(DslId("target"))
            assertFalse(open.isClosed)
        } finally {
            open.close()
        }
    }

    @Test
    fun `closing a root twice is fine and isClosed reports it`() {
        val root = TestRoot.newRoot()
        assertFalse(root.isClosed)

        root.close()
        root.close()

        assertTrue(root.isClosed)
    }
}
