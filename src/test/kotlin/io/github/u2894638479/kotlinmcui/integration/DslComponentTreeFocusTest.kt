package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.isFocused
import io.github.u2894638479.kotlinmcui.component.isHovered
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.prop.StableRW
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * A component answers about focus from the root it belongs to, not from the process-wide test root.
 *
 * Each screen is created through a factory bound to its own root and mounted there. The test then
 * drives the two roots' states directly, which is the same path the input handlers use.
 */
class DslComponentTreeFocusTest {
    private var previous: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() {
        previous = TestRuntime.publish()
    }

    @AfterEach
    fun tearDown() {
        TestRoot.setFocus(null)
        TestBackend.resetPreview()
        TestRuntime.restore(previous)
    }

    private fun editable(initial: String): StableRW<String> {
        var text = initial
        return object : StableRW<String> {
            override fun getValue() = text
            override fun setValue(value: String) { text = value }
        }
    }

    private fun render(root: DslRoot, screen: DslScreen) {
        root.rect.apply { left = 0.px; top = 0.px; right = 800.px; bottom = 600.px }
        val child = root.children.collect(screen)
        try {
            kotlin.context(TestRenderer, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
        } finally {
            root.children.remove(child)
        }
    }

    @Test
    fun `each component reads the focus of its own tree`() {
        val rootA = TestRoot.newRoot()
        val rootB = TestRoot.newRoot()
        val screenA = TestRoot.screen(rootA, "tree a") { EditableText(stringProp = editable("a"), id = "box") }
        val screenB = TestRoot.screen(rootB, "tree b") { EditableText(stringProp = editable("b"), id = "box") }
        try {
            // One frame each, so both trees are built and their components have rects.
            render(rootA, screenA)
            render(rootB, screenB)
            val a = screenA.children[0]
            val b = screenB.children[0]

            rootA.state.setFocus(a.identity)
            assertTrue(a.isFocused, "a's own tree has it focused")
            assertFalse(b.isFocused, "b's tree must not see a's focus")

            // The fixture's main root is a third tree: what it focuses changes neither answer.
            TestRoot.setFocus(b.identity)
            assertTrue(a.isFocused, "a keeps answering from its own tree")
            assertFalse(b.isFocused, "b's own tree has nothing focused, whatever the main root focuses")

            rootB.state.setFocus(b.identity)
            assertTrue(b.isFocused, "b's own tree has it focused")
            assertTrue(a.isFocused, "both trees hold their own focus at the same time")

            rootA.state.setFocus(null)
            assertFalse(a.isFocused, "clearing a's tree unfocuses a")
            assertTrue(b.isFocused, "and leaves b's tree alone")
        } finally {
            rootA.close()
            rootB.close()
        }
    }

    /**
     * A tree nobody mounted has no focus to report, and saying "not focused" would be a lie that hides
     * the real mistake. It fails loudly instead, and the message has to point at the cause.
     */
    @Test
    fun `a component of a tree that is not mounted fails loudly`() {
        val root = TestRoot.newRoot()
        try {
            val screen = TestRoot.screen(root, "unmounted") {
                EditableText(stringProp = editable("abc"), id = "box")
            }
            // Build the tree without mounting it: building is what creates the components.
            screen.build()
            val component = screen.children[0]
            assertNull(screen.dataStore.rootState, "nothing mounted this screen, so it has no tree")

            val focused = assertFailsWith<IllegalStateException>("focus must not be answered from nowhere") {
                component.isFocused
            }
            assertTrue(
                focused.message.orEmpty().contains("not mounted"),
                "the message must name the cause, was: ${focused.message}",
            )
            assertFailsWith<IllegalStateException>("hover must not be answered from nowhere") { component.isHovered }
        } finally {
            root.close()
        }
    }
}
