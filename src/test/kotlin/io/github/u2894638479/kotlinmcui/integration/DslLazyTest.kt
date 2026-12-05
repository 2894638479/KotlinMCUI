package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.height
import io.github.u2894638479.kotlinmcui.modifier.padding
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.modifier.width
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

class DslLazyTest {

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

    private enum class ItemStage { Build, Horizontal, Vertical, Render }

    private fun DslChild.recordStages(stages: MutableList<ItemStage>) = change { child ->
        object : DslComponent by child {
            override fun build() {
                stages += ItemStage.Build
                child.build()
            }

            override fun layoutHorizontal() {
                stages += ItemStage.Horizontal
                child.layoutHorizontal()
            }

            override fun layoutVertical() {
                stages += ItemStage.Vertical
                child.layoutVertical()
            }

            context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
            override fun <RP> render() {
                stages += ItemStage.Render
                child.render()
            }
        }
    }

    @Test
    fun `LazyColumn builds without crash`() {
        val screen = buildScreen {
            LazyColumn(Modifier.size(200.px, 300.px)) {
                for (i in 1..10) Spacer(Modifier.size(200.px, 30.px), id = i)
            }
        }
        assertTrue(screen.children.isNotEmpty())
    }

    @Test
    fun `LazyRow builds without crash`() {
        val screen = buildScreen {
            LazyRow(Modifier.size(300.px, 50.px)) {
                for (i in 1..10) Spacer(Modifier.size(40.px, 50.px), id = i)
            }
        }
        assertTrue(screen.children.isNotEmpty())
    }

    @Test
    fun `visible lazy items complete layout and rendering while offscreen size reads only measure`() {
        val columnStages = List(10) { mutableListOf<ItemStage>() }
        val rowStages = List(10) { mutableListOf<ItemStage>() }
        lateinit var columnScroll: StableRW<Scroller>
        lateinit var rowScroll: StableRW<Scroller>
        val screen = buildScreen {
            Column {
                columnScroll = local { Scroller.empty }
                rowScroll = local { Scroller.empty }
                LazyColumn(Modifier.size(80.px, 80.px), columnScroll) {
                    val padded = Modifier.height(20.px).padding(left = 4.px, right = 11.px)
                    for (i in columnStages.indices) {
                        Spacer(padded, id = i).recordStages(columnStages[i])
                    }
                }
                LazyRow(Modifier.size(80.px, 80.px), rowScroll) {
                    for (i in rowStages.indices) {
                        Spacer(Modifier.size(20.px, 20.px), id = i).recordStages(rowStages[i])
                    }
                }
            }
        }
        val completed = listOf(ItemStage.Build, ItemStage.Horizontal, ItemStage.Vertical, ItemStage.Render)
        val firstFrame = List(4) { completed } + List(6) { emptyList<ItemStage>() }
        assertEquals(firstFrame, columnStages)
        assertEquals(firstFrame, rowStages)

        assertEquals(20.px, columnScroll.getValue().items[9].size)
        assertEquals(20.px, rowScroll.getValue().items[9].size)
        assertEquals(firstFrame.dropLast(1) + listOf(listOf(ItemStage.Build, ItemStage.Horizontal)), columnStages)
        assertEquals(firstFrame.dropLast(1) + listOf(listOf(ItemStage.Build)), rowStages)
        val column = screen.children.single().children[0]
        val item = column.children[9]
        assertEquals(4.px, item.rect.left - column.rect.left)
        assertEquals(11.px, column.rect.right - item.rect.right)
    }

    @Test
    fun `LazyColumn with many items builds without crash`() {
        val screen = buildScreen {
            LazyColumn(Modifier.size(200.px, 100.px)) {
                for (i in 1..100) Spacer(Modifier.size(200.px, 30.px), id = i)
            }
        }
        val lazy = screen.children[0]
        assertEquals(100, lazy.children.size, "all children should exist in the tree")
    }

    @Test
    fun `LazyRow with many items builds without crash`() {
        val screen = buildScreen {
            LazyRow(Modifier.size(100.px, 50.px)) {
                for (i in 1..100) Spacer(Modifier.size(40.px, 50.px), id = i)
            }
        }
        val lazy = screen.children[0]
        assertEquals(100, lazy.children.size, "all children should exist in the tree")
    }

    @Test
    fun `nested LazyColumn in LazyColumn builds`() {
        val screen = buildScreen {
            LazyColumn(Modifier.size(200.px, 200.px)) {
                for (i in 1..10) {
                    LazyColumn(Modifier.size(200.px, 60.px)) {
                        for (j in 1..5) Spacer(Modifier.size(200.px, 30.px), id = "$i-$j")
                    }
                }
            }
        }
        assertTrue(screen.children.isNotEmpty())
    }

    @Test
    fun `LazyRow builds each visible nested LazyColumn item once in a root frame`() {
        var builds = 0
        val screen = buildScreen {
            LazyRow(Modifier.size(80.px, 40.px)) {
                LazyColumn(Modifier.size(80.px, 40.px)) {
                    Box(Modifier.height(40.px)) {
                        builds++
                        Spacer(Modifier.size(12.px, 12.px), id = "content")
                    }
                }
            }
        }

        val item = screen.children.single().children.single().children.single()
        assertEquals(1, builds)
        assertEquals(1, item.children.size)
    }

    @Test
    fun `LazyColumn with conditional children`() {
        var toggle = true
        val screen = buildScreen {
            LazyColumn(Modifier.size(200.px, 100.px)) {
                if (toggle) Spacer(Modifier.size(200.px, 30.px), id = "present")
                else Spacer(Modifier.size(200.px, 30.px), id = "absent")
            }
        }
        assertEquals(1, screen.children[0].children.size)
    }

    @Test
    fun `LazyRow with scissor contains rendering`() {
        val screen = buildScreen {
            LazyRow(Modifier.size(200.px, 50.px)) {
                for (i in 1..10) Spacer(Modifier.size(100.px, 50.px), id = i)
            }
        }
        assertTrue(screen.children.isNotEmpty())
    }

    @Test
    fun `LazyColumn with ScrollBar builds`() {
        val screen = buildScreen {
            Row {
                val scrollerProp = local { Scroller.empty }
                LazyColumn(Modifier.size(200.px, 100.px), scrollerProp) {
                    for (i in 1..20) Spacer(Modifier.size(200.px, 30.px), id = i)
                }
                ScrollBarVertical(Modifier.width(10.px), scrollerProp) {}
            }
        }
        assertTrue(screen.children.isNotEmpty())
    }
}
