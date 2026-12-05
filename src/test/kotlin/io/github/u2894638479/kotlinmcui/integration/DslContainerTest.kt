package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.ui.LateBox
import io.github.u2894638479.kotlinmcui.dsl.ui.Overlay
import io.github.u2894638479.kotlinmcui.dsl.ui.TextFlatten
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.align.OverlayAlign
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.vertices
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

class DslContainerTest {

    private var previousBackendProvider: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() {
        previousBackendProvider = TestRuntime.publish()
    }

    @AfterEach
    fun tearDown() { TestRuntime.restore(previousBackendProvider) }

    private fun buildScreen(function: DslFunction): DslScreen {
        val screen = TestBackend.create("test", function).dslScreen
        TestBackend.renderFrame(screen)
        return screen
    }

    @Test
    fun `LateBox does not repeat its content when laid out twice`() {
        val screen = buildScreen {
            LateBox(Modifier.size(100.px, 100.px)) {
                Box { TextFlatten { "late".emit() } }
            }
        }
        val lateBox = screen.children[0]
        val declared = lateBox.children.size
        assertTrue(declared > 0, "LateBox should have built its content")

        lateBox.layoutVertical()
        assertEquals(declared, lateBox.children.size, "a second layout pass must not re-run the content")
    }

    @Test
    fun `overlay declared during main layout joins the first batch at its final anchor`() {
        val clicks = mutableListOf<String>()
        val screen = buildScreen {
            LateBox(Modifier.size(100.px, 60.px)) {
                Overlay(align = OverlayAlign.FixRect(this)) { Box {}.clickable { clicks += "late" } }
            }
            Overlay(align = OverlayAlign.FixRect(Rect(390.px, 290.px, 410.px, 310.px))) {
                Box {}.clickable { clicks += "early" }
            }
        }
        val (_, late, anchor) = screen.children
        assertEquals(anchor.rect.vertices, late.rect.vertices)
        val mounted = TestRoot.children.collect(screen)
        try {
            context(KeyModifiers(), Position(400.px, 300.px)) { TestRoot.mouseDown(MouseButton.LEFT) }
            context(KeyModifiers(), Position(360.px, 280.px)) { TestRoot.mouseDown(MouseButton.LEFT) }
            assertEquals(listOf("early", "late"), clicks)
        } finally {
            TestRoot.setFocus(null)
            TestRoot.children.remove(mounted)
        }
    }

    @Test
    fun `overlay identity is derived from its parent`() {
        val screen = buildScreen {
            Overlay(Modifier, OverlayAlign.ToPoint(Position(0.px, 0.px))) { TextFlatten { "o".emit() } }
        }
        val overlay = screen.children.single()
        assertNotNull(
            overlay.identity.prevNode,
            "an overlay must extend its parent's identity instead of using a root-level one"
        )
    }
}
