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
 * #### Colour interpolation and composition
 *
 * Colours are straight `RGBA8888`. Divide each encoded sRGB channel and the alpha by 255; do not
 * convert to linear light or another colour space. At every corner or vertex, premultiply the RGB
 * components by that colour's alpha, then interpolate premultiplied RGB and alpha in floating point
 * without quantising intermediate results to 8 bits.
 *
 * For a quad, [lt], [rt], [lb] and [rb] define one bilinear field over the **untransformed** `rect`:
 * with `u = (x - left) / width` and `v = (y - top) / height`, the weights are `(1-u)(1-v)`,
 * `u(1-v)`, `(1-u)v` and `uv`. Splitting the rectangle into two triangles is only a tessellation
 * detail: both triangles must evaluate that same field and cover each sample exactly once, with no
 * diagonal crack, crease, doubled coverage or alpha step. A triangle list instead uses barycentric
 * weights per triangle under the same premultiplied, encoded-space rule.
 *
 * The source is premultiplied RGB plus alpha. Untextured, it is the interpolated gradient colour.
 * Textured, `sourceP = gradientP * sampleRGB * sampleAlpha` and
 * `sourceA = gradientA * sampleAlpha`; equivalently, multiply the premultiplied texture texel by the
 * premultiplied gradient colour. Each alpha factor is applied once. The gradient domain is the
 * local `rect` and is independent of the UV rectangle and the image's nominal size: wrapping or
 * cropping the texture must neither repeat nor restart the gradient. A zero texture alpha or a zero
 * gradient alpha leaves the destination unchanged.
 *
 * Every draw ends in one source-over composition against the existing destination:
 * `outP = sourceP + destP * (1 - sourceA)` and `outA = sourceA + destA * (1 - sourceA)`. Both the
 * colour and the destination alpha must be correct, including on transparent targets; an opaque
 * destination stays opaque. Intermediate passes are allowed only when isolated before that single
 * composition; a backend must not apply multiply or destination-in to the existing UI destination.
 * Draw order still determines the result.
 *
 * The field follows affine and valid positive-`w` projective transforms. Recover the original local
 * coordinates through the inverse homography or perspective-correct attributes; do not average the
 * four colours, map them onto the projected bounding box, or replace a valid projective quad with
 * two affine colour triangles. Clipping limits coverage only and never rescales or restarts the
 * gradient. Degenerate or eye-plane-crossing transforms remain outside this contract, but a backend
 * must still avoid partial output for them.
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
     * [lt], [rt], [lb] and [rb] are the left-top, right-top, left-bottom and right-bottom corners of
     * [rect] and define one bilinear colour field over the **untransformed** rectangle. A backend
     * may tessellate it as `(lt, rt, lb)` and `(rt, rb, lb)`; that split is only geometry, and both
     * triangles must evaluate the same field. See the interface contract for the interpolation,
     * alpha, composition and validation rules. This overload allocates nothing on the framework
     * side.
     */
    context(renderParam: RP)
    fun renderQuad(rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color)

    /**
     * Draw one textured quad, tinted by four corner colours.
     *
     * The geometry, corner order and bilinear tint are the same as [renderQuad] without an image.
     * The sampled texel multiplies the premultiplied gradient as described by the interface
     * contract, so the tint alpha and texture alpha each apply once and the gradient stays tied to
     * [rect], not to [uv]. [image] and [uv] are required: [uv] is the source rectangle in image
     * pixel space (top-left origin) and may be negative or out of bounds. An empty or pending
     * [image] draws nothing; a confirmed resource failure uses the backend's missing texture with
     * this same geometry, UV and tint.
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
     * [vertices] holds `x, y` for each vertex in the same order as [colors]. Each triangle
     * interpolates its three premultiplied colours with barycentric weights under the same
     * encoded-space rule as the quad overloads. See the interface contract for the exact length,
     * validation and borrowing rules. [renderQuad] cannot express an arbitrary triangle because an
     * affine image of a rectangle is always a parallelogram; fans, slanted shapes and charts come
     * through here.
     */
    context(renderParam: RP)
    fun renderTriangles(vertices: MeasureArray, colors: ColorArray)

    /**
     * Submit a textured triangle list; every three vertices form one triangle.
     *
     * [vertices] holds `x, y, u, v` for each vertex in the same order as [colors]. Each triangle
     * uses the same barycentric premultiplied interpolation as the untextured overload, and each
     * sampled texel multiplies that gradient colour. [image] is required. A malformed list is
     * reported before the image is examined; an empty or pending image draws nothing, and a
     * confirmed resource failure uses the missing texture through the same geometry, UV and colour
     * data.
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
     * Execute [block] with all drawing clipped to [rect] in the current local coordinates.
     *
     * At entry, snapshot the four edges and map all four corners through the complete local-to-output
     * transform, including GUI scaling and any projective part. Intersect the resulting quadrilateral
     * with the existing output-space clip. This region is frozen: inner transforms and later writes
     * to a mutable [rect] do not move it. Each nested clip uses its own entry transform.
     *
     * Final coverage must follow the true shape under rotation, shear, reflection and valid positive-w
     * perspective. A bounding box may accelerate rejection but cannot replace that shape. All drawing
     * obeys the clip, including text, decorations, widget backgrounds, items and native pipelines.
     * Clipping preserves source colour/UV fields, draw order and blending against the existing target;
     * it does not turn the scope into a transparent isolated group.
     *
     * The clip is empty if the rectangle has nonpositive extents, an edge or extent is
     * unmeasured/nonfinite or overflows Float, the entry transform is nonfinite or singular, or any
     * corner has w <= 0. Empty clips suppress all drawing, never fall back to unclipped output, and
     * remain empty under nested clips. [block] still executes exactly once.
     *
     * Restore the previous state in finally on normal or exceptional exit, propagating the same
     * exception. Recorders must emit balanced push/pop commands even on exception; already executed
     * draws need not roll back. Deferred draws retain their call-time clip. Scope transitions may
     * submit queued batches; one submission per primitive is not required.
     *
     * Precision concerns geometric coverage; floating-point, rasterisation and outer-edge
     * antialiasing differences are permitted. No cross-platform equality of edge or glyph pixels is
     * required. Native content need not gain projective geometry support to obey this clip.
     */
    context(renderParam: RP)
    fun withScissor(rect: Rect, block: () -> Unit)

    /**
     * Execute [block] with [transform] composed onto the current transform.
     *
     * Composition is outer * inner: the innermost transform acts first. Existing output-space clips
     * stay fixed; any [withScissor] entered inside uses the composed transform at its own entry.
     * [block] executes exactly once. Restore the previous state in finally on normal or exceptional
     * exit and propagate the same exception. Recorders emit balanced push/pop commands; already
     * executed draws need not roll back. An invalid transform must never widen an existing clip;
     * a new clip entered under a nonfinite or singular transform is empty.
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
