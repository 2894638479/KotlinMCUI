package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.prop.value
import io.github.u2894638479.kotlinmcui.text.CodePoints
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * A composition from the platform is addressed to the focused field, and a hit test that finds no
 * match falls back to the component it was called on - which for this path is the root, a node with
 * no identity to compare against.
 */
class DslPreeditTest {

    private var previousBackendProvider: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() {
        previousBackendProvider = TestRuntime.publish()
    }

    @AfterEach
    fun tearDown() {
        TestRoot.setFocus(null)
        TestRoot.globalPreedit(PreeditInfo.empty)
        TestBackend.resetPreview()
        TestRuntime.restore(previousBackendProvider)
    }

    private fun buildScreen(function: DslFunction): DslScreen {
        val holder = TestBackend.create("test", function)
        holder.show()
        TestBackend.renderFrame(holder.dslScreen)
        return holder.dslScreen
    }

    private fun editable(initial: String): StableRW<String> {
        var text = initial
        return object : StableRW<String> {
            override fun getValue() = text
            override fun setValue(value: String) { text = value }
        }
    }

    private fun composing(text: String = "ni") = PreeditInfo(listOf(CodePoints.Const(text)), 0, text.length)

    @Test
    fun `a composition reaches the focused field`() {
        val screen = buildScreen { EditableText(stringProp = editable("abc"), id = "box") }
        TestRoot.setFocus(screen.children[0].identity)

        TestRoot.globalPreedit(composing())

        assertFalse(TestRoot.preedit.isEmpty, "the composition is recorded")
    }

    @Test
    fun `inline composition replaces only the selection in either direction`() {
        for (direction in listOf(Key.RIGHT, Key.LEFT)) {
            val text = editable("this text")
            val screen = buildScreen { EditableText(stringProp = text, id = "box") }
            TestRoot.setFocus(screen.children.single().identity)
            context(KeyModifiers()) {
                TestRoot.keyDown(Key.HOME, 0)
                repeat(if (direction == Key.LEFT) 4 else 2) { TestRoot.keyDown(Key.RIGHT, 0) }
            }
            context(KeyModifiers(shift = true)) { repeat(2) { TestRoot.keyDown(direction, 0) } }
            TestRoot.globalPreedit(composing("a"))
            TestBackend.renderFrame(screen)
            TestRoot.globalPreedit(composing())
            assertEquals("thni text", text.value, "$direction")
            TestRoot.globalPreedit(PreeditInfo.empty)
            TestRoot.root.component.charTyped('你')
            assertEquals("th你 text", text.value, "$direction")
            TestBackend.resetPreview()
        }
    }

    @Test
    fun `a composition nobody is focused for is still recorded`() {
        buildScreen { EditableText(stringProp = editable("abc"), id = "box") }

        TestRoot.globalPreedit(composing())

        assertFalse(TestRoot.preedit.isEmpty, "the composition is recorded")
    }
}
