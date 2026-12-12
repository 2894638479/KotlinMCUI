package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.isFocused
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.tooltip
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Column
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.text.CodePoints
import io.github.u2894638479.kotlinmcui.widget.Presets
import kotlinx.coroutines.Job
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * A screen keeps its construction root across mounts. Focus, tooltip and preedit readers use the
 * state that root stamps at mount time.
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

    private fun screenOn(root: DslRoot, title: String, body: DslFunction) =
        DslDataStore(TestPlatform, root, title, {}, body).dslScreen

    private fun page(root: DslRoot) = screenOn(root, "page") { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    private fun editable(initial: String): StableRW<String> {
        var text = initial
        return object : StableRW<String> {
            override fun getValue() = text
            override fun setValue(value: String) { text = value }
        }
    }

    /** Render the screen without mounting it: its store still points at the root that collected it. */
    private fun render(screen: DslScreen) =
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { screen.render<Unit>() }

    @Test
    fun `mounting stamps the screen with the root it was mounted on`() {
        val root = TestRoot.newRoot()
        val screen = page(root)
        assertNull(screen.dataStore.rootState, "a screen has no tree before it is mounted")

        root.children.collect(screen)

        assertSame(root.state, screen.dataStore.rootState, "the store now points at the root's state")
    }

    @Test
    fun `collectAll stamps every screen it adds`() {
        val root = TestRoot.newRoot()
        val screen = page(root)

        root.children.collectAll(listOf(screen))

        assertSame(root.state, screen.dataStore.rootState, "a bulk mount stamps like a single one")
    }

    @Test
    fun `a hidden screen can only be mounted again by its owning root`() {
        val rootA = TestRoot.newRoot()
        val rootB = TestRoot.newRoot()
        val screen = page(rootA)

        val child = rootA.children.collect(screen)
        assertSame(rootA.state, screen.dataStore.rootState)

        // Taking it off does not clear the stamp: a hidden screen is not a destroyed one.
        rootA.children.remove(child)
        assertSame(rootA.state, screen.dataStore.rootState, "removing keeps the last owner's state")

        val childrenBefore = rootB.children.toList()
        assertFailsWith<IllegalStateException> { rootB.children.collect(screen) }
        assertEquals(childrenBefore, rootB.children)
        assertSame(rootA.state, screen.dataStore.rootState)

        rootA.children.collect(screen)
        assertSame(screen, rootA.children.last())
    }

    @Test
    fun `collectAll rejects a foreign screen before mounting any screen in the batch`() {
        val rootA = TestRoot.newRoot()
        val rootB = TestRoot.newRoot()
        val local = page(rootA)
        val foreign = page(rootB)
        val childrenBefore = rootA.children.toList()

        assertFailsWith<IllegalStateException> { rootA.children.collectAll(listOf(local, foreign)) }

        assertEquals(childrenBefore, rootA.children)
        assertNull(local.dataStore.rootState)
        assertNull(foreign.dataStore.rootState)
    }

    @Test
    fun `the built in overlay must belong to the root that mounts it`() {
        val root = TestRoot.newRoot()
        val foreignRoot = DslRoot(TestInput, TestRenderer, root.screenFactory, TestUtils)

        assertFailsWith<IllegalStateException> { foreignRoot.children }
    }

    @Test
    fun `the debug overlay reports the focus of its own tree`() {
        val root = TestRoot.newRoot()
        val screen = page(root)
        root.children.collect(screen)
        TestRoot.setFocus(null)
        val target = DslId("target")

        root.state.setFocus(target)

        assertEquals(target, screen.dataStore.debugOverlay.focusedId, "the overlay reads its own root")
    }

    @Test
    fun `preeditUsing reports whether the focused component accepts text input`() {
        val root = TestRoot.newRoot()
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
    }

    @Test
    fun `the tooltip is built from the focus of its own tree`() {
        val root = TestRoot.newRoot()
        val screen = screenOn(root, "tooltip") {
            Spacer(Modifier.size(10.px, 10.px), "target").tooltip { Presets.Text { "tip" } }
        }
        root.children.collect(screen)
        TestRoot.setFocus(null)
        // Keep the pointer off the component: only the focused path may build a tooltip layer here.
        TestBackend.mouseAt(Position(500.px, 500.px))
        render(screen)
        val target = screen.children[0]
        val withoutFocus = screen.children.size

        root.state.setFocus(target.identity)
        render(screen)

        assertEquals(withoutFocus + 1, screen.children.size, "the tooltip layer comes from its own root")
    }

    @Test
    fun `the IME box is built from the preedit of its own tree`() {
        val root = TestRoot.newRoot()
        val screen = screenOn(root, "ime") {
            // Let the framework draw the IME box: an editor that renders its own preedit has none.
            EditableText(stringProp = editable("abc"), preeditSelfRendered = false, id = "box")
        }
        root.children.collect(screen)
        TestRoot.setFocus(null)
        TestBackend.mouseAt(Position(500.px, 500.px))
        render(screen)
        val box = screen.children[0]
        val withoutPreedit = screen.children.size

        root.state.setFocus(box.identity)
        root.state.setPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
        render(screen)

        assertEquals(withoutPreedit + 1, screen.children.size, "the IME box comes from its own root")
    }

    /** The public entry for driving focus from code, and the fact that it acts on one root only. */
    @Test
    fun `setFocus moves the focus of its own root and leaves another root alone`() {
        val rootA = TestRoot.newRoot()
        val rootB = TestRoot.newRoot()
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
    }

    /** Closing a root is a door: after it, every way of using the root fails, and only that root. */
    @Test
    fun `a closed root refuses mounting, rendering and setting focus`() {
        val root = TestRoot.newRoot()
        val open = TestRoot.newRoot()
        val mounted = root.children.collect(page(root))
        root.close()

        assertFailsWith<IllegalStateException>("mounting") { root.children.collect(page(root)) }
        assertFailsWith<IllegalStateException>("unmounting") { root.children.remove(mounted) }
        assertFailsWith<IllegalStateException>("rendering") {
            kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
        }
        assertFailsWith<IllegalStateException>("setting the focus") { root.setFocus(DslId("target")) }

        // Another root is unaffected: the door closes one tree, not the process.
        open.children.collect(page(open))
        open.setFocus(DslId("target"))
        assertFalse(open.isClosed)
    }

    @Test
    fun `closing a root twice is fine and isClosed reports it`() {
        val factory = TestScreenFactory { error("an unused root should never create its overlay") }
        val root = DslRoot(TestInput, TestRenderer, factory, TestUtils)
        assertFalse(root.isClosed)

        root.beginClose()
        assertTrue(root.children.isEmpty())
        root.close()
        root.close()

        assertTrue(root.isClosed)
    }

    @Test
    fun `root shutdown finishes the admitted frame and releases the pages still mounted`() {
        val root = TestRoot.newRoot()
        val cleanups = mutableListOf<String>()
        var notified = false
        lateinit var job: Job
        val retained = DslDataStore(TestPlatform, root, "retained", { notified = true }) {
            stable.dispose {
                cleanups += "stable"
                root.close()
            }
            local.dispose { cleanups += "local" }
            job = stable.coroutineScope.coroutineContext[Job]!!
        }.dslScreen
        val overlay = root.children.first() as DslScreen
        root.children.collect(retained)
        val hosted = screenOn(root, "hosted") {
            stable.dispose { cleanups += "hosted" }
            root.beginClose()
        }
        val hostMount = root.children.collect(hosted)
        root.setFocus(retained.identity)

        // The hosted page draws first and stops admission. The retained page still gets its frame.
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
        assertTrue(root.isClosed)
        assertTrue(job.isActive)
        assertFailsWith<IllegalStateException> { root.children.collect(page(root)) }
        assertFailsWith<IllegalStateException> { overlay.build() }
        assertFailsWith<IllegalStateException> { render(retained) }
        root.children.remove(hostMount)

        root.close()

        assertEquals(listOf("stable", "local"), cleanups)
        assertFalse(job.isActive)
        assertFalse(notified)
        assertTrue(retained.isClosed)
        assertTrue(overlay.isClosed)
        assertTrue(root.children.isEmpty())
        assertNull(root.state.focused)
        assertNull(root.state.hovered)
        assertFailsWith<IllegalStateException> { retained.build() }
        assertFalse(hosted.isClosed)
        hosted.close()
        assertEquals("hosted", cleanups.last())
    }
}
