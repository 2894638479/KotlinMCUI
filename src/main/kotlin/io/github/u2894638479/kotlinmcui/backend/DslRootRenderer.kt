package io.github.u2894638479.kotlinmcui.backend

import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.transform.Transform
import io.github.u2894638479.kotlinmcui.text.DslFont

/**
 * The rendering contract for a backend.
 *
 * All drawing operations use [context receivers] to implicitly receive the
 * render parameter ([RP]) — a platform-specific object such as a matrix stack
 * or pose stack. Methods drawing Minecraft-styled widgets also receive
 * [DslScaleContext] to adjust for the current GUI scale.
 *
 * **Every draw reaches the screen in the order the calls were made.** A backend may batch, defer or
 * reorder freely, as long as the order it produces draws each pixel the same way the call order would:
 * draws whose pixels are disjoint may swap, and nothing else may. The framework states its layering by
 * calling in order - a container renders its children last-to-first, so the first declared child is on
 * top - and relies on this one property to keep it.
 *
 * ### Primitive input contract
 *
 * The four primitive overloads make the intent part of the type: a quad is either colour-only or
 * textured (and then it requires both an image and a UV rectangle), and a triangle list is either
 * `x, y` per vertex or `x, y, u, v` per vertex with a required image. There is no nullable format
 * flag, no variable stride, and no fallback that changes a textured call into a colour-only one.
 *
 * [rect], [uv], [MeasureArray] and [ColorArray] are borrowed for the duration of the call only.
 * [Rect] may be a mutable implementation that the caller rewrites immediately after the call. A
 * backend that defers drawing must consume the values before returning, or copy them; it may not
 * retain the mutable objects. Texture pixels need not be ready before a call returns.
 *
 * #### Triangles
 *
 * Let `N = colors.size`. Every three vertices form one triangle, and every vertex has one colour:
 *
 * - the untextured overload reads two measures `(x, y)` per vertex, so `vertices.size == 2N`;
 * - the textured overload reads four measures `(x, y, u, v)` per vertex, so `vertices.size == 4N`;
 * - `N % 3 == 0` is required in both forms, and both arrays empty is a valid no-op.
 *
 * A malformed structure throws [IllegalArgumentException] before any resource lookup or command
 * mutation, including when the image is empty or pending. Backends must validate by division and
 * remainder rather than by multiplying `N` by a stride, so the check itself cannot overflow.
 *
 * #### Values and failure
 *
 * Coordinates, UVs and the destination rectangle must be finite, and coordinates must remain finite
 * after conversion to the backend's `Float` representation (a `Double` too large for a `Float` is
 * invalid). A nonpositive destination width or height is invalid, as are a textured image's
 * nonpositive or nonfinite nominal dimensions. If any required value is invalid, the **entire call**
 * is skipped: no command is emitted and no visible partial draw is allowed. A triangle call is not
 * partially skipped because one vertex is bad.
 *
 * UV coordinates outside the image rectangle, including negative values, are valid and must not be
 * clamped; wrapping, cropping and sampling are backend texture semantics. An unmeasured [Measure]
 * (`NaN` sentinel) is invalid input, not zero.
 *
 * #### Resources
 *
 * For a textured overload, a holder whose [ImageHolder.source] is `null`, including one whose pixels
 * are still pending, draws nothing. A confirmed invalid identifier, missing resource, unsupported
 * source or failed load must not throw a caller argument exception: the backend draws its missing
 * texture through exactly the same geometry, UVs and vertex colours, keeping the textured stride.
 * It must never silently fall back to an untextured draw or change the input format based on resource
 * state. Loading, caching and readiness live entirely inside the backend; there are no public
 * load-state callbacks or per-draw failure policy parameters.
 *
 * @param RP The platform-specific render parameter type.
 */
interface DslRootRenderer<RP> {
    /** The current GUI scale factor (e.g. 2.0 for doubled resolution). */
    val guiScale: Double

    /**
     * Draw one colour-only quad.
     *
     * The four corners of [rect] are shaded individually — [lt], [rt], [lb], [rb] are left-top,
     * right-top, left-bottom and right-bottom — and drawn as the two triangles `(lt, rt, lb)` and
     * `(rt, rb, lb)`. See the interface contract for input validation and borrowing. This overload
     * allocates nothing on the framework side.
     */
    context(renderParam: RP)
    fun renderQuad(rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color)

    /**
     * Draw one textured quad, tinted by four corner colours.
     *
     * The geometry and corner order are the same as [renderQuad] without an image. [image] and [uv]
     * are required: [uv] is the source rectangle in image pixel space (top-left origin) and may be
     * negative or out of bounds. An empty or pending [image] draws nothing; a confirmed resource
     * failure uses the backend's missing texture with this same geometry, UV and tint.
     */
    context(renderParam: RP)
    fun renderQuad(
        rect: Rect,
        lt: Color,
        rt: Color,
        lb: Color,
        rb: Color,
        image: ImageHolder,
        uv: Rect,
    )

    /**
     * Submit an untextured triangle list; every three vertices form one triangle.
     *
     * [vertices] holds `x, y` for each vertex in the same order as [colors]. See the interface
     * contract for the exact length, validation and borrowing rules. [renderQuad] cannot express an
     * arbitrary triangle because an affine image of a rectangle is always a parallelogram; fans,
     * slanted shapes and charts come through here.
     */
    context(renderParam: RP)
    fun renderTriangles(vertices: MeasureArray, colors: ColorArray)

    /**
     * Submit a textured triangle list; every three vertices form one triangle.
     *
     * [vertices] holds `x, y, u, v` for each vertex in the same order as [colors]. [image] is
     * required. A malformed list is reported before the image is examined; an empty or pending image
     * draws nothing, and a confirmed resource failure uses the missing texture through the same
     * geometry, UV and colour data.
     */
    context(renderParam: RP)
    fun renderTriangles(vertices: MeasureArray, colors: ColorArray, image: ImageHolder)

    /**
     * Render a Minecraft-style button background.
     * @param highlighted Whether the button is currently hovered or focused.
     * @param active Whether the button is interactive.
     */
    context(renderParam: RP, ctx: DslScaleContext)
    fun renderButton(rect: Rect, highlighted: Boolean, active: Boolean, color: Color = Color.WHITE)

    /** Render a Minecraft-style item slot background. */
    context(renderParam: RP, ctx: DslScaleContext)
    fun renderSlot(rect: Rect)

    /** Render a Minecraft-style container/inventory background. */
    context(renderParam: RP, ctx: DslScaleContext)
    fun renderContainer(rect: Rect)

    /** Render a tooltip background. */
    context(renderParam: RP, ctx: DslScaleContext)
    fun renderTooltip(rect: Rect)

    /**
     * Render a Minecraft item icon.
     * @param item The item identifier (e.g. `"minecraft:diamond"`).
     * @param count Stack size displayed on the icon.
     * @param damage Durability fraction (0.0 = full, 1.0 = broken), or null to hide.
     * @param enchanted Whether to render the enchantment glint effect.
     */
    context(renderParam: RP, ctx: DslScaleContext)
    fun renderItem(rect: Rect, item: String, count: Int, damage: Double?, enchanted: Boolean)

    /**
     * Render the default screen background (e.g. dirt texture in Minecraft).
     */
    context(ctx: DslScaleContext, renderParam: RP)
    fun renderDefaultBackground(rect: Rect)

    /**
     * Execute [block] with rendering clipped to [rect].
     * Nested scissor calls should intersect with the current clip region.
     */
    context(renderParam: RP)
    fun withScissor(rect: Rect, block: () -> Unit)

    /**
     * Execute [block] with the given transform matrix applied.
     * Nested transform calls should compose with the current transform.
     */
    context(renderParam: RP)
    fun withTransform(transform: Transform, block: () -> Unit)

    /**
     * Retrieve a font for text rendering.
     * @param name Optional font identifier, or `null` for the default font.
     */
    fun getFont(name: String? = null): DslFont<RP>
}

/**
 * Draw a gradient-filled rectangle.
 *
 * One of the drawing helpers written in terms of [DslRootRenderer.renderQuad]. It is an
 * extension so every call site shares one implementation; a backend that wants its own
 * solid-rectangle fast path does it inside `renderQuad`, where every caller benefits.
 * Allocates nothing.
 */
context(renderParam: RP)
fun <RP> DslRootRenderer<RP>.fillRectGradient(rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color) =
    renderQuad(rect, lt, rt, lb, rb)

/** Draw a solid filled rectangle. See [fillRectGradient] for why this is an extension. */
context(renderParam: RP)
fun <RP> DslRootRenderer<RP>.fillRect(rect: Rect, color: Color) =
    renderQuad(rect, color, color, color, color)

/**
 * Draw [image] into [rect], taking its pixels from [uv] (image pixel space) and tinting
 * them with [color]. See [fillRectGradient] for why this is an extension.
 */
context(renderParam: RP)
fun <RP> DslRootRenderer<RP>.renderImage(image: ImageHolder, rect: Rect, uv: Rect, color: Color = Color.WHITE) =
    renderQuad(rect, color, color, color, color, image, uv)

/**
 * Fill a convex polygon as a triangle fan, one colour per vertex.
 *
 * Convenience for [DslRootRenderer.renderTriangles]: it builds typed arrays for one untextured fan.
 * A concave polygon, or one that needs texture coordinates, submits its own triangles through the
 * renderer directly. The shape of the input is checked first: fewer than three vertices, or a colour
 * count that differs from the vertex count, throws [IllegalArgumentException]. If any coordinate is
 * not a finite number after conversion to `Float`, the whole call draws nothing.
 */
context(renderParam: RP)
fun <RP> DslRootRenderer<RP>.fillPolygon(points: List<Position>, colors: List<Color>) {
    require(points.size >= 3) { "a polygon needs at least three vertices, got ${points.size}" }
    require(colors.size == points.size) {
        "one colour per vertex, got ${colors.size} for ${points.size} vertices"
    }
    for (index in points.indices) {
        val point = points[index]
        if(!point.x.isFiniteCoordinate() || !point.y.isFiniteCoordinate()) return
    }

    val triangleCount = points.size - 2
    val vertices = MeasureArray(triangleCount * 6)
    val packed = ColorArray(triangleCount * 3)
    var v = 0
    var c = 0
    for (i in 1 until points.size - 1) {
        // The fan's apex is the first vertex, so every triangle is (0, i, i + 1).
        val apex = points[0]
        val current = points[i]
        val next = points[i + 1]
        vertices[v++] = apex.x
        vertices[v++] = apex.y
        vertices[v++] = current.x
        vertices[v++] = current.y
        vertices[v++] = next.x
        vertices[v++] = next.y
        packed[c++] = colors[0]
        packed[c++] = colors[i]
        packed[c++] = colors[i + 1]
    }
    renderTriangles(vertices, packed)
}

/** Whether this measure survives both the finite check and the backend's `Float` conversion. */
private fun Measure.isFiniteCoordinate() = isFinite && raw.toFloat().isFinite()
