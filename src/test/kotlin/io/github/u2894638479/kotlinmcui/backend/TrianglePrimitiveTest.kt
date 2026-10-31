package io.github.u2894638479.kotlinmcui.backend

import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.transform.Transform
import io.github.u2894638479.kotlinmcui.text.DslFont
import kotlin.test.*
import org.junit.jupiter.api.Test

/**
 * The triangle-list primitive is part of the renderer contract — a quad cannot express a
 * shape that is not a parallelogram — and [fillPolygon] is the convenience that turns a
 * convex polygon into a fan of it.
 */
class TrianglePrimitiveTest {

    /** A renderer that records the triangle list it was handed; everything else is a stub. */
    private class Recorder : DslRootRenderer<Unit> by Plain {
        var vertices: DoubleArray? = null
        var colors: IntArray? = null
        var textured = false
        var calls = 0

        context(renderParam: Unit)
        override fun renderTriangles(vertices: MeasureArray, colors: ColorArray) {
            calls++
            this.vertices = DoubleArray(vertices.size) { vertices[it].raw }
            this.colors = IntArray(colors.size) { colors[it].rgbaInt }
        }

        context(renderParam: Unit)
        override fun renderTriangles(vertices: MeasureArray, colors: ColorArray, image: ImageHolder) {
            textured = true
            renderTriangles(vertices, colors)
        }
    }

    private fun Recorder.polygon(points: List<Position>, colors: List<Color>) {
        kotlin.context(Unit) { fillPolygon(points, colors) }
    }

    @Test
    fun `a convex polygon becomes a fan around its first vertex`() {
        val recorder = Recorder()

        recorder.polygon(square, squareColors)

        assertEquals(1, recorder.calls, "one call, whatever the vertex count")
        assertContentEquals(
            doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 0.0, 10.0, 10.0, 0.0, 10.0),
            recorder.vertices!!,
            "two triangles, each starting from the apex",
        )
        assertContentEquals(
            intArrayOf(
                Color.RED.rgbaInt, Color.GREEN.rgbaInt, Color.BLUE.rgbaInt,
                Color.RED.rgbaInt, Color.BLUE.rgbaInt, Color.WHITE.rgbaInt,
            ),
            recorder.colors!!,
            "the colours follow the vertices",
        )
        assertFalse(recorder.textured, "the convenience form is untextured")
    }

    @Test
    fun `a triangle is a single triangle`() {
        val recorder = Recorder()

        recorder.polygon(square.take(3), squareColors.take(3))

        assertContentEquals(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0), recorder.vertices!!)
        assertEquals(3, recorder.colors!!.size)
    }

    @Test
    fun `a vertex that is not a plain number draws nothing`() {
        val recorder = Recorder()

        recorder.polygon(
            listOf(Position(0.px, 0.px), Position(Measure.AUTO, 0.px), Position(10.px, 10.px)),
            squareColors.take(3),
        )

        assertEquals(0, recorder.calls, "an unmeasured coordinate must skip the draw, not draw at zero")
    }

    @Test
    fun `nonfinite and Float-overflowing vertices draw nothing`() {
        val recorder = Recorder()

        recorder.polygon(
            listOf(
                Position(0.px, 0.px),
                Position(Double.POSITIVE_INFINITY.px, 0.px),
                Position(10.px, 10.px),
            ),
            squareColors.take(3),
        )
        recorder.polygon(
            listOf(
                Position(0.px, 0.px),
                Position(Measure.ofRaw(1e40), 0.px),
                Position(10.px, 10.px),
            ),
            squareColors.take(3),
        )

        assertEquals(0, recorder.calls, "both invalid coordinate sets must skip the whole draw")
    }

    @Test
    fun `the shape of the input is checked`() {
        assertFailsWith<IllegalArgumentException>("two vertices are not a polygon") {
            Recorder().polygon(square.take(2), squareColors.take(2))
        }
        assertFailsWith<IllegalArgumentException>("every vertex needs a colour") {
            Recorder().polygon(square, squareColors.take(3))
        }
    }

    private val square = listOf(
        Position(0.px, 0.px), Position(10.px, 0.px), Position(10.px, 10.px), Position(0.px, 10.px)
    )
    private val squareColors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)

    /** A renderer that draws nothing; the recording subclass overrides what it needs. */
    private object Plain : DslRootRenderer<Unit> {
        override val guiScale = 1.0
        context(renderParam: Unit) override fun renderQuad(
            rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color
        ) {}
        context(renderParam: Unit) override fun renderQuad(
            rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color, image: ImageHolder, uv: Rect
        ) {}
        context(renderParam: Unit) override fun renderTriangles(vertices: MeasureArray, colors: ColorArray) {}
        context(renderParam: Unit) override fun renderTriangles(vertices: MeasureArray, colors: ColorArray, image: ImageHolder) {}
        context(renderParam: Unit, ctx: DslScaleContext) override fun renderButton(rect: Rect, highlighted: Boolean, active: Boolean, color: Color) {}
        context(renderParam: Unit, ctx: DslScaleContext) override fun renderSlot(rect: Rect) {}
        context(renderParam: Unit, ctx: DslScaleContext) override fun renderContainer(rect: Rect) {}
        context(renderParam: Unit, ctx: DslScaleContext) override fun renderTooltip(rect: Rect) {}
        context(renderParam: Unit, ctx: DslScaleContext) override fun renderItem(rect: Rect, item: String, count: Int, damage: Double?, enchanted: Boolean) {}
        context(ctx: DslScaleContext, renderParam: Unit) override fun renderDefaultBackground(rect: Rect) {}
        context(renderParam: Unit) override fun withScissor(rect: Rect, block: () -> Unit) = block()
        context(renderParam: Unit) override fun withTransform(transform: Transform, block: () -> Unit) = block()
        override fun getFont(name: String?): DslFont<Unit> = error("not used")
    }
}
