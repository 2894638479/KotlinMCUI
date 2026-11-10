package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.decorator.scissor
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.widget.Presets
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

class DslEventTest {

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
    fun `clickable component consumes mouseDown`() {
        val screen = buildScreen {
            Presets.Button("click") {}.clickable { /* no-op */ }
        }
        val button = screen.children[0]
        val pos = Position(button.rect.left + 1.px, button.rect.top + 1.px)
        val modifiers = KeyModifiers()

        context(modifiers, pos) {
            val consumed = button.pointerDown(PointerButton.PRIMARY)
            assertTrue(consumed, "clickable button should consume mouseDown event")
        }
    }

    @Test
    fun `click outside component does not trigger`() {
        var clicked = false
        val screen = buildScreen {
            Presets.Button("click") {}.clickable { clicked = true }
        }
        val button = screen.children[0]

        // Click far outside the button
        val outside = Position(9999.px, 9999.px)
        val modifiers = KeyModifiers()
        context(modifiers, outside) {
            button.pointerDown(PointerButton.PRIMARY)
        }
        assertFalse(clicked, "click outside button should not trigger handler")
    }

    @Test
    fun `hit test finds component at position`() {
        val screen = buildScreen {
            Box {
                Spacer(Modifier.size(50.px, 50.px), id = "target")
            }
        }
        val spacer = screen.children[0].children[0]
        val inside = Position(spacer.rect.left + 1.px, spacer.rect.top + 1.px)

        val hit = screen.testHit(inside) { it.takeIf { it.identity == spacer.identity } }
        assertNotNull(hit, "should hit the spacer when mouse is inside it")
    }

    @Test
    fun `hit test returns null for position outside`() {
        val screen = buildScreen {
            Box {
                Spacer(Modifier.size(10.px, 10.px), id = "target")
            }
        }
        val spacer = screen.children[0].children[0]
        val outside = Position(9999.px, 9999.px)

        val hit = screen.testHit(outside) { it.takeIf { it.identity == spacer.identity } }
        assertNull(hit, "should not hit spacer from outside position")
    }

    @Test
    fun `tab navigation finds next focusable component`() {
        val screen = buildScreen {
            Row {
                Presets.Button("a") {}.clickable {}
                Presets.Button("b") {}.clickable {}
            }
        }
        val row = screen.children[0]
        val a = row.children[0]
        val b = row.children[1]

        assertTrue(a.focusable)
        assertTrue(b.focusable)

        val next = screen.nextFocusable(a.identity) { it.viewSequential }
        assertEquals(b.identity, next?.identity)
    }

    @Test
    fun `scroll event passes through when unhandled`() {
        val screen = buildScreen {
            Presets.Button("scroll") {}.clickable {}
        }
        val button = screen.children[0]
        val center = Position(
            (button.rect.left + button.rect.right) / 2,
            (button.rect.top + button.rect.bottom) / 2
        )

        context(center) {
            val unconsumed = button.mouseScrollVertical(10.0)
            assertEquals(10.0, unconsumed, "unhandled scroll should pass through")
        }
    }

    @Test
    fun `clickable only reacts to the primary button`() {
        var clicked = false
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "click")
            spacer.clickable { clicked = true }
        }
        val button = screen.children[0]
        val pos = Position(button.rect.left + 1.px, button.rect.top + 1.px)

        context(KeyModifiers(), pos) {
            assertFalse(button.pointerDown(PointerButton.SECONDARY), "right click should not be consumed")
        }
        assertFalse(clicked, "right click must not run the click handler")

        context(KeyModifiers(), pos) {
            assertTrue(button.pointerDown(PointerButton.PRIMARY))
        }
        assertTrue(clicked, "left click should run the click handler")
    }

    @Test
    fun `scissor gates admission while a capture receives outside moves and final position`() {
        var downs = 0
        var ups = 0
        var moves = 0
        var dropped = false
        val screen = buildScreen {
            Box(Modifier.size(50.px, 50.px)) {
                Spacer(Modifier.size(20.px, 20.px), id = "inside").change { inner ->
                    object : DslComponent by inner {
                        override fun onPointer(event: PointerEvent): PointerResult = when (event) {
                            is PointerEvent.Down -> { downs++; PointerResult.CAPTURE }
                            is PointerEvent.Up -> { ups++; PointerResult.HANDLED }
                            is PointerEvent.Move -> { moves++; PointerResult.HANDLED }
                            else -> PointerResult.IGNORED
                        }
                        context(mouse: Position)
                        override fun dropFiles(files: Array<Path>): Boolean { dropped = true; return true }
                    }
                }
            }.scissor()
        }
        val root = TestRoot.root
        root.cancelSample()
        val handle = root.children.collect(screen)
        val inside = screen.children[0].children[0].rect.run { Position((left + right) / 2, (top + bottom) / 2) }
        val outside = Position(9999.px, 9999.px)
        try {
            assertFalse(root.press(outside))
            assertFalse(root.release(outside))
            assertFalse(root.dispatchDropFiles(outside, emptyArray()))
            assertEquals(0, downs)
            assertEquals(0, ups)
            assertFalse(dropped)
            assertTrue(root.press(inside))
            root.move(outside)
            assertTrue(root.release(outside))
            assertEquals(1, downs)
            assertEquals(1, moves)
            assertEquals(1, ups)
        } finally { root.cancelSample(); root.children.remove(handle) }
    }
}
