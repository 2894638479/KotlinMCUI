package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.*
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.padding
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.widget.Presets
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

class DslDecoratorTest {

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
    fun `background decorator exists`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "bg")
            spacer.background(Color.RED)
        }
        assertEquals(1, screen.children.size)
    }

    @Test
    fun `highlightBox sets highlightable`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "hl")
            spacer.highlightBox()
        }
        val child = screen.children[0]
        assertTrue(child.highlightable)
    }

    @Test
    fun `clickable sets focusable and highlightable`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "click")
            spacer.clickable { /* no-op */ }
        }
        val child = screen.children[0]
        assertTrue(child.focusable)
        assertTrue(child.highlightable)
    }

    @Test
    fun `narrate sets narration properties`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "narr")
            spacer.narrate("test narration")
        }
        val child = screen.children[0]
        assertTrue(child.narratable)
        assertEquals("test narration", child.narration)
    }

    @Test
    fun `tooltip sets tooltip function`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "tt")
            spacer.tooltip { Presets.Text { "tip" } }
        }
        val child = screen.children[0]
        assertNotNull(child.tooltip)
    }

    @Test
    fun `padding modifier increases spacing`() {
        val screen = buildScreen {
            Spacer(Modifier.size(50.px, 50.px).padding(10.px), id = "padded")
        }
        val child = screen.children[0]
        assertEquals(10.px, child.modifier.paddingLeft)
        assertEquals(10.px, child.modifier.paddingTop)
        assertEquals(10.px, child.modifier.paddingRight)
        assertEquals(10.px, child.modifier.paddingBottom)
    }

    @Test
    fun `buttonBackground decorator adds narration`() {
        val screen = buildScreen {
            val box = Box { Presets.Text { "btn" } }
            box.buttonBackground()
        }
        val child = screen.children[0]
        assertTrue(child.narratable)
    }

    @Test
    fun `scissor decorator clips to rect`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(100.px, 100.px), id = "scissor")
            spacer.scissor()
        }
        assertEquals(1, screen.children.size)
    }

    @Test
    fun `tooltipBackground applies the requested padding`() {
        val screen = buildScreen {
            val spacer = Spacer(Modifier.size(50.px, 50.px), id = "tooltip")
            spacer.tooltipBackground(10.px)
        }
        val child = screen.children[0]
        assertEquals(10.px, child.modifier.paddingLeft)
        assertEquals(10.px, child.modifier.paddingTop)
        assertEquals(10.px, child.modifier.paddingRight)
        assertEquals(10.px, child.modifier.paddingBottom)
    }

    @Test
    fun `transform preserves rendering and reports the same input geometry`() {
        var rendered = false
        val screen = buildScreen {
            Box(Modifier.size(50.px, 50.px)) {}.change { inner -> object : DslComponent by inner {
                context(backend: DslRootRenderer<RP>, renderParam: RP)
                override fun <RP> render() { rendered = true }
            } }.move(30.px, 0.px)
        }
        assertTrue(rendered)
        val transform = assertNotNull(screen.children[0].relativeTransform(screen))
        assertEquals(30.px, (transform * Position(0.px, 0.px)).x)
    }

    @Test
    fun `transform converts the mouse for scroll and drop events too`() {
        // Scroll and file drops carry the mouse as well; a subtree that only
        // converted press/move/release would see the parent's coordinates here and
        // disagree with the rects it laid out.
        var scrolled: Position? = null
        var dropped: Position? = null
        val screen = buildScreen {
            val box = Box(Modifier.size(50.px, 50.px)) {}.change { object : DslComponent by it {
                context(mouse: Position)
                override fun mouseScrollVertical(amount: Double): Double { scrolled = mouse; return amount }
                context(mouse: Position)
                override fun dropFiles(files: Array<Path>): Boolean { dropped = mouse; return true }
            } }
            box.move(10.px, 20.px)
        }
        val target = screen.children[0].rect.run { Position(left + 30.px, top + 50.px) }
        val handle = TestRoot.children.collect(screen)
        try {
            TestRoot.root.dispatchScrollVertical(target, 1.0)
            TestRoot.root.dispatchDropFiles(target, emptyArray())
        } finally { TestRoot.children.remove(handle) }

        assertEquals(screen.children[0].rect.left + 20.px, assertNotNull(scrolled).x)
        assertEquals(screen.children[0].rect.top + 30.px, assertNotNull(scrolled).y)
        assertEquals(screen.children[0].rect.left + 20.px, assertNotNull(dropped).x)
        assertEquals(screen.children[0].rect.top + 30.px, assertNotNull(dropped).y)
    }
}
