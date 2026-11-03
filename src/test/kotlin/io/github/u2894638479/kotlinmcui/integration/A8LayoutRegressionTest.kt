package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.mixed
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.withColor
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.ui.Column
import io.github.u2894638479.kotlinmcui.dsl.ui.LateBox
import io.github.u2894638479.kotlinmcui.dsl.ui.LazyColumn
import io.github.u2894638479.kotlinmcui.dsl.ui.LazyRow
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.dsl.ui.TextAutoFold
import io.github.u2894638479.kotlinmcui.dsl.ui.TextFlatten
import io.github.u2894638479.kotlinmcui.dsl.withScale
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.width
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.prop.value
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.scroll.scroll
import io.github.u2894638479.kotlinmcui.text.DslText
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * A sibling whose layout runs after the component under test and can force one more
 * layout pass from inside the frame, where the declaration context still has a scale.
 */
private context(ctx: DslContext)
fun relayoutSibling(id: Any, axis: Axis, action: () -> Unit) {
    Spacer(Modifier, id).change { component ->
        object : DslComponent by component {
            override fun layoutHorizontal() {
                if (axis == Axis.Horizontal) action()
            }

            override fun layoutVertical() {
                if (axis == Axis.Vertical) action()
            }
        }
    }
}

/**
 * Regression coverage for the layout phase contract: late content, width-dependent text
 * processing, and the virtual materialisation boundary of lazy lists.
 */
class A8LayoutRegressionTest {

    private var previousBackendProvider: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() { previousBackendProvider = TestRuntime.publish() }

    @AfterEach
    fun tearDown() {
        TestRoot.setFocus(null)
        TestBackend.resetPreview()
        TestRuntime.restore(previousBackendProvider)
    }

    private fun buildScreen(function: DslFunction): DslScreen {
        val screen = TestBackend.create("test", function).dslScreen
        TestBackend.renderFrame(screen)
        return screen
    }

    /** Render the fixture root without mounting another screen, for a page that was already shown. */
    private fun renderMountedRoot() {
        TestRoot.rect.apply {
            left = 0.px; top = 0.px
            right = 800.px; bottom = 600.px
        }
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { TestRoot.render<Unit>() }
    }

    @Test
    fun `LateBox re-lays existing children after its rect changes in one frame`() {
        var bodyRuns = 0
        var secondLayout = false
        lateinit var late: DslComponent
        buildScreen {
            late = LateBox(Modifier.size(100.px, 100.px), id = "late") {
                bodyRuns++
                TextAutoFold(Modifier, id = "text") { "abcdefghijklmnopqrstuvwxyz".emit() }
            }.currentComponent()
            relayoutSibling("relayout-late", Axis.Vertical) {
                if (secondLayout) return@relayoutSibling
                secondLayout = true
                late.rect.right = late.rect.left + 30.px
                late.layoutVertical()
            }
        }

        val text = late.children.single() as DslText
        assertEquals(1, bodyRuns, "the body must not re-run to move existing children")
        assertTrue(secondLayout, "the regression needs the second layout pass to have run")
        assertEquals(1, late.children.size, "a second layout must not duplicate content")
        assertEquals(30.px, text.rect.width, "the existing child must be re-laid out at the new width")
        assertEquals(9, text.lines().size, "width-dependent folding must follow the new width")
    }

    @Test
    fun `LateBox body runs once per frame`() {
        var bodyRuns = 0
        lateinit var late: DslComponent
        val screen = buildScreen {
            late = LateBox(Modifier.size(100.px, 100.px)) {
                bodyRuns++
                TextFlatten { "late".emit() }
            }.currentComponent()
        }
        assertEquals(1, bodyRuns)
        assertEquals(1, late.children.size)

        TestBackend.renderFrame(screen)
        assertEquals(2, bodyRuns, "a new frame rebuilds the LateBox once")
        assertEquals(1, late.children.size, "a new frame must not accumulate the previous content")
    }

    @Test
    fun `LazyRow only materialises visible children`() {
        var bodies = 0
        lateinit var lazy: DslComponent
        buildScreen {
            lazy = LazyRow(Modifier.size(100.px, 100.px)) {
                for (i in 1..5) {
                    LateBox(Modifier.size(40.px, 100.px), id = i) {
                        bodies++
                        TextAutoFold(Modifier, id = "text-$i") { "abcdefghijklmnopqrstuvwxyz".emit() }
                    }
                }
            }.currentComponent()
        }

        val visible = lazy.children.filter { it.rect.width > 0.px }
        assertTrue(visible.size in 1 until lazy.children.size, "the fixture must leave some items offscreen")
        assertEquals(visible.size, bodies, "only visible items may execute their content")
        visible.forEach { item ->
            assertEquals(1, item.children.size)
            val text = item.children.single() as DslText
            assertEquals(item.rect.width, text.rect.width, "the item's final cross-axis width is measured")
            assertTrue(text.lines().size > 1, "text inside the item folds at that width")
        }
        (lazy.children - visible.toSet()).forEach {
            assertTrue(it.children.isEmpty(), "offscreen items must stay unmaterialised")
        }
    }

    @Test
    fun `LazyRow repeated layout does not duplicate built subtrees`() {
        lateinit var lazy: DslComponent
        var secondLayout = false
        buildScreen {
            lazy = LazyRow(Modifier.size(100.px, 100.px)) {
                for (i in 1..5) {
                    Box(Modifier.size(40.px, 50.px), id = i) {
                        TextFlatten { "x".emit() }
                    }
                }
            }.currentComponent()
            relayoutSibling("relayout-lazy", Axis.Horizontal) {
                if (secondLayout) return@relayoutSibling
                secondLayout = true
                lazy.layoutHorizontal()
            }
        }

        assertTrue(secondLayout)
        assertEquals(
            listOf(1, 1, 1, 0, 0),
            lazy.children.map { it.children.size },
            "a second layout must position the same children instead of building them again"
        )
    }

    @Test
    fun `LazyColumn materialises the visible range with the viewport cross-axis size`() {
        var bodies = 0
        lateinit var lazy: DslComponent
        buildScreen {
            lazy = LazyColumn(Modifier.size(90.px, 100.px)) {
                for (i in 1..6) {
                    LateBox(Modifier.size(90.px, 30.px), id = i) {
                        bodies++
                        TextAutoFold(Modifier, id = "text-$i") { "abcdefghijklmnopqrstuvwxyz".emit() }
                    }
                }
            }.currentComponent()
        }

        val visible = lazy.children.filter { it.rect.width > 0.px }
        assertTrue(visible.size in 1 until lazy.children.size)
        assertEquals(visible.size, bodies)
        visible.forEach { item ->
            assertEquals(90.px, item.rect.width, "the cross-axis pass uses the viewport width")
            val text = item.children.single() as DslText
            assertEquals(90.px, text.rect.width)
            assertEquals(3, text.lines().size)
        }
        (lazy.children - visible.toSet()).forEach { assertTrue(it.children.isEmpty()) }
    }

    @Test
    fun `LazyRow re-materialises when the viewport width changes on the next frame`() {
        var viewport = 100.px
        var bodies = 0
        lateinit var lazy: DslComponent
        val screen = buildScreen {
            lazy = LazyRow(Modifier.size(viewport, 100.px)) {
                for (i in 1..6) {
                    LateBox(Modifier.size(40.px, 100.px), id = i) {
                        bodies++
                        TextFlatten { "x".emit() }
                    }
                }
            }.currentComponent()
        }
        val wideVisible = lazy.children.count { it.rect.width > 0.px }
        assertEquals(wideVisible, bodies)

        viewport = 50.px
        bodies = 0
        TestBackend.renderFrame(screen)

        val narrowVisible = lazy.children.count { it.rect.width > 0.px }
        assertTrue(narrowVisible < wideVisible, "a narrower viewport must show fewer items")
        assertEquals(narrowVisible, bodies, "the new frame materialises exactly the new visible range")
        (lazy.children.filter { it.rect.width == 0.px }).forEach {
            assertTrue(it.children.isEmpty())
        }
    }

    @Test
    fun `text minimum height follows a width change without another processing query`() {
        lateinit var text: DslText
        buildScreen {
            text = TextAutoFold(Modifier.size(100.px, 20.px), id = "text") {
                "abcdefghijklmnopqrstuvwxyz".emit()
            }.currentComponent() as DslText
        }

        assertEquals(27.px, text.contentMinHeight, "11 characters per line give three lines")
        text.rect.right = text.rect.left + 30.px
        assertEquals(
            81.px,
            text.contentMinHeight,
            "the minimum must be derived from the new width, not from the previous width's cache"
        )
    }

    @Test
    fun `independent lazy lists keep separate scroll state across frames`() {
        lateinit var first: DslComponent
        lateinit var second: DslComponent
        lateinit var firstScroller: StableRW<Scroller>
        lateinit var secondScroller: StableRW<Scroller>
        val screen = buildScreen {
            Column(Modifier.size(200.px, 200.px)) {
                firstScroller = local { Scroller.empty }
                first = LazyRow(Modifier.size(100.px, 100.px), firstScroller) {
                    repeat(8) { i ->
                        Box(Modifier.size(40.px, 100.px), id = "a$i") { TextFlatten { "a".emit() } }
                    }
                }.currentComponent()
                secondScroller = local { Scroller.empty }
                second = LazyRow(Modifier.size(100.px, 100.px), secondScroller) {
                    repeat(8) { i ->
                        Box(Modifier.size(40.px, 100.px), id = "b$i") { TextFlatten { "b".emit() } }
                    }
                }.currentComponent()
            }
        }

        assertTrue(first.children.isNotEmpty())
        assertTrue(second.children.isNotEmpty())
        firstScroller.value.scroll(80.0)
        TestBackend.renderFrame(screen)

        assertTrue(firstScroller.value.rawScroll > 0.0, "the first list must have consumed the scroll")
        assertEquals(0.0, secondScroller.value.rawScroll, "the sibling list must not inherit the scroll")
    }

    @Test
    fun `lazy list keeps its declaration scale for deferred scrolling`() {
        lateinit var list: DslComponent
        lateinit var scrollerProp: StableRW<Scroller>
        lateinit var scrollProp: StableRW<Double>
        val screen = buildScreen {
            withScale(3.0) {
                scrollerProp = local { Scroller.empty }
                // A direct property keeps the test independent of the default scroll animation:
                // the next frame must see the exact position that was requested.
                scrollProp = local { 0.0 }
                list = LazyRow(Modifier.size(100.px, 30.px), scrollerProp, scrollProp) {
                    repeat(6) { i ->
                        Box(Modifier.size(90.px, 30.px), id = i) { TextFlatten { "x".emit() } }
                    }
                }.currentComponent()
            }
        }

        assertEquals(3.0, scrollerProp.value.scale, "deferred work must use the declaration scale")
        val before = list.children[0].rect.left
        scrollerProp.value.scroll(10.0)
        TestBackend.renderFrame(screen)

        assertEquals(
            before - 30.px,
            list.children[0].rect.left,
            "10 unscaled units must move the content by 30 scaled pixels " +
                "(viewport=${list.rect.left}..${list.rect.right}, before=$before, " +
                "after=${list.children[0].rect.left}, raw=${scrollerProp.value.rawScroll})"
        )
    }

    @Test
    fun `LazyRow applies its declaration colour to deferred item builds`() {
        var itemColor: Color? = null
        var nestedColor: Color? = null
        var innerColor: Color? = null
        var afterInnerColor: Color? = null
        var outerColor: Color? = null
        buildScreen {
            withColor(Color.RED) {
                LazyRow(Modifier.size(100.px, 100.px)) {
                    LateBox(Modifier.size(40.px, 100.px), id = "red-row-item") {
                        itemColor = Color.WHITE.mixed
                        withColor(Color.GREEN) { innerColor = Color.WHITE.mixed }
                        afterInnerColor = Color.WHITE.mixed
                        Box(Modifier.size(40.px, 100.px), id = "red-row-nested") {
                            nestedColor = Color.WHITE.mixed
                        }
                    }
                }
            }
            outerColor = Color.WHITE.mixed
        }

        assertEquals(Color.RED, itemColor, "items declared by the deferred build must keep the list's colour")
        assertEquals(Color.GREEN, innerColor, "the item body may narrow the colour for its own subtree")
        assertEquals(Color.RED, afterInnerColor, "leaving an inner scope inside the item must restore the list's colour")
        assertEquals(Color.RED, nestedColor, "a child declared inside the item must inherit the same colour")
        assertEquals(Color.WHITE, outerColor, "the caller's colour scope must be exited before the item is built")
    }

    @Test
    fun `LazyColumn applies its declaration colour to deferred item builds`() {
        var itemColor: Color? = null
        var nestedColor: Color? = null
        var outerColor: Color? = null
        buildScreen {
            withColor(Color.RED) {
                LazyColumn(Modifier.size(90.px, 100.px)) {
                    LateBox(Modifier.size(90.px, 30.px), id = "red-column-item") {
                        itemColor = Color.WHITE.mixed
                        Box(Modifier.size(90.px, 30.px), id = "red-column-nested") {
                            nestedColor = Color.WHITE.mixed
                        }
                    }
                }
            }
            outerColor = Color.WHITE.mixed
        }

        assertEquals(Color.RED, itemColor, "items declared by the deferred build must keep the list's colour")
        assertEquals(Color.RED, nestedColor, "a child declared inside the item must inherit the same colour")
        assertEquals(Color.WHITE, outerColor, "the caller's colour scope must be exited before the item is built")
    }

    @Test
    fun `keyboard navigation through a lazy row autoscrolls offscreen items`() {
        lateinit var list: DslComponent
        lateinit var scrollerProp: StableRW<Scroller>
        lateinit var scrollProp: StableRW<Double>
        val holder = TestBackend.create("test") {
            scrollerProp = local { Scroller.empty }
            // Direct scroll position: the keyboard's autoscroll must be visible in the next frame,
            // not still animating towards its target.
            scrollProp = local { 0.0 }
            list = LazyRow(Modifier.size(100.px, 50.px), scrollerProp, scrollProp) {
                repeat(8) { i ->
                    Box(Modifier.size(40.px, 50.px), id = i) {
                        TextFlatten { "item $i".emit() }
                    }.clickable {}
                }
            }.currentComponent()
        }
        holder.show()
        renderMountedRoot()

        context(KeyModifiers()) { TestRoot.keyDown(Key.HOME, 0) }
        repeat(5) { context(KeyModifiers()) { TestRoot.keyDown(Key.RIGHT, 0) } }

        assertEquals(list.children[5].identity, TestRoot.focused, "keyboard traversal must reach declared items")
        renderMountedRoot()

        // The frame rebuilt the tree, so read the item from the tree that was just laid out.
        val target = list.children[5]
        assertTrue(scrollerProp.value.rawScroll > 0.0, "focusing an offscreen item must scroll the list")
        assertTrue(target.children.isNotEmpty(), "the focused item must be materialised after the scroll")
        assertTrue(
            target.rect.left >= list.rect.left && target.rect.right <= list.rect.right,
            "the focused item must end up inside the viewport " +
                "(item=${target.rect.left}..${target.rect.right}, list=${list.rect.left}..${list.rect.right})"
        )
    }
}
