package io.github.u2894638479.kotlinmcui.dsl.ui

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.MouseButton
import java.nio.file.Path
import io.github.u2894638479.kotlinmcui.component.alignable
import io.github.u2894638479.kotlinmcui.component.attachInstance
import io.github.u2894638479.kotlinmcui.component.outerMinSize
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.scissor
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.contains
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.align.Align
import io.github.u2894638479.kotlinmcui.math.align.Aligner
import io.github.u2894638479.kotlinmcui.math.align.align
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.bound
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.prop.getValue
import io.github.u2894638479.kotlinmcui.util.mapView
import io.github.u2894638479.kotlinmcui.prop.setValue
import io.github.u2894638479.kotlinmcui.scroll.AutoScroll
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.scroll.scroll
import io.github.u2894638479.kotlinmcui.scroll.scrollTo
import io.github.u2894638479.kotlinmcui.scroll.updateIndex
import io.github.u2894638479.kotlinmcui.scroll.updateScroll
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslChild.Companion.buildThis
import io.github.u2894638479.kotlinmcui.container.DslScope
import io.github.u2894638479.kotlinmcui.container.DslScopeImpl

// ── Public API ───────────────────────────────────────────────────────────────

context(ctx: DslContext)
fun LazyColumn(
    modifier: Modifier = Modifier,
    scrollerProp: StableRW<Scroller>? = null,
    scrollProp: StableRW<Double>? = null,
    sensitivity: Double = 30.0,
    autoScroll: AutoScroll? = AutoScroll(setOf(FocusSource.KEYBOARD)),
    id: Any? = null,
    function: DslFunction
) = LazyScrollable(modifier, Axis.Vertical, scrollerProp, scrollProp, sensitivity, autoScroll, id, function)

context(ctx: DslContext)
fun LazyRow(
    modifier: Modifier = Modifier,
    scrollerProp: StableRW<Scroller>? = null,
    scrollProp: StableRW<Double>? = null,
    sensitivity: Double = 30.0,
    autoScroll: AutoScroll? = AutoScroll(setOf(FocusSource.KEYBOARD)),
    id: Any? = null,
    function: DslFunction
) = LazyScrollable(modifier, Axis.Horizontal, scrollerProp, scrollProp, sensitivity, autoScroll, id, function)

// ── Implementation ───────────────────────────────────────────────────────────

/**
 * A scrollable container that only builds and renders children within the
 * visible region. Children outside the viewport are never loaded — their
 * size is discovered on first access and cached thereafter.
 */
context(ctx: DslContext)
private fun LazyScrollable(
    modifier: Modifier = Modifier,
    axis: Axis,
    scrollerProp: StableRW<Scroller>? = null,
    scrollProp: StableRW<Double>? = null,
    sensitivity: Double = 30.0,
    autoScroll: AutoScroll? = AutoScroll(setOf(FocusSource.KEYBOARD)),
    id: Any? = null,
    function: DslFunction
): DslChild = withId(id ?: function::class) {
    // Resolve the defaults inside this container's own identity scope. A default
    // evaluated at the call site would be keyed by the *caller*, so every container
    // that omitted the argument would end up sharing one scroller.
    val scrollerProp = scrollerProp ?: local { Scroller.empty }
    val scrollProp = scrollProp ?: local.animatable { 0.0 }
    val delegate = DslScopeImpl(identity, modifier, ctx, function)
    // Layout and item materialisation run after the declaration scope has been left. Freeze the
    // scope here so the deferred work cannot pick up the screen's scale, colour or identity.
    val declarationIdentity = delegate.identity
    val declarationScale = delegate.scale
    val declarationColor = ctx.color
    fun <T> inDeclarationScope(block: () -> T): T = ctx.withIdentity(declarationIdentity) {
        ctx.withScale(declarationScale) {
            ctx.withColor(declarationColor) { block() }
        }
    }
    collect(object : DslScope by delegate {
        var scroller by scrollerProp

        private var visibleChildren: List<DslComponent> = emptyList()
        private var builtFrame = ULong.MAX_VALUE
        private val builtChildren = mutableSetOf<DslComponent>()

        /** Build a virtual child at most once per frame; a repeated layout only repositions it. */
        private fun ensureBuilt(child: DslComponent) {
            if (builtFrame != ctx.dataStore.frameIndex) {
                builtFrame = ctx.dataStore.frameIndex
                builtChildren.clear()
            }
            if (builtChildren.add(child)) child.build()
        }

        override fun globalFocusChanged(newFocus: DslId?, source: FocusSource) {
            super.globalFocusChanged(newFocus, source)
            if (newFocus == null || autoScroll == null || source !in autoScroll.sources) return
            val child = children.firstOrNull { it.testHit { it.takeIf { it.identity == newFocus } } != null } ?: return
            inDeclarationScope { scroller.scrollTo(child.identity, autoScroll.constraint) }
        }

        override fun build() = inDeclarationScope {
            // The item declarations run in this build, after the caller's lexical colour scope has
            // been left; they must capture the scope the list itself was declared in.
            instance.children.buildThis(ctx, function)
            instance.children.forEach { it.attachInstance() }
        }

        // Cross-axis (e.g. horizontal for LazyColumn, vertical for LazyRow):
        // minimum content size is 0 so the parent can shrink us.
        override val contentMinWidth by lazy {
            if (axis == Axis.Horizontal) super.contentMinWidth else 0.px
        }
        override val contentMinHeight by lazy {
            if (axis == Axis.Vertical) super.contentMinHeight else 0.px
        }

        override fun layoutVertical() = layoutAxis(Axis.Vertical)
        override fun layoutHorizontal() = layoutAxis(Axis.Horizontal)

        private fun layoutAxis(layoutAxis: Axis) = inDeclarationScope {
            // Cross-axis layout only applies to materialised children. Laying out every child here
            // would execute content that is still outside the viewport (a late container materialises
            // in vertical layout); the scroll-axis pass loads the visible range first.
            if (layoutAxis != axis) return@inDeclarationScope layoutCrossAxis(layoutAxis)

            val scroller = createLazyScroller()
            scroller.updateScroll()
            val visibleIndices = scroller.updateIndex()
            visibleChildren = if (visibleIndices.isEmpty()) emptyList()
            else children.subList(visibleIndices.first, visibleIndices.last + 1).toList()

            val rect = instance.rect
            val move = (scroller.scroll - scroller.offset).scaled
            val low = rect.bound(axis).low - move
            val high = rect.bound(axis).high
            Aligner.close(Align.LOW).align(low, high, visibleChildren.map { it.alignable(axis) })
            if (axis == Axis.Vertical) visibleChildren.forEach { it.layoutVertical() }
            else visibleChildren.forEach { it.layoutHorizontal() }
            this.scroller = scroller
        }

        private fun layoutCrossAxis(crossAxis: Axis) {
            if (visibleChildren.isEmpty()) return
            Aligner.simplePlace.align(instance.rect.bound(crossAxis), visibleChildren.map { it.alignable(crossAxis) })
            if (crossAxis == Axis.Vertical) visibleChildren.forEach { it.layoutVertical() }
            else visibleChildren.forEach { it.layoutHorizontal() }
        }

        // Only materialised children are hit-test targets: an unbuilt child has no meaningful rect,
        // and its zero rect would otherwise sit at the viewport origin.
        override fun <T> testHit(mouse: Position, get: (DslComponent) -> T?): T? =
            visibleChildren.firstNotNullOfOrNull { it.testHit(mouse, get) }
                ?: if (mouse in instance.rect) get(instance) else null

        override fun <T> testHit(get: (DslComponent) -> T?): T? =
            visibleChildren.firstNotNullOfOrNull { it.testHit(get) } ?: get(instance)

        context(eventModifier: KeyModifiers)
        override fun keyDown(key: Key, scanCode: Int) = visibleChildren.firstOrNull { it.keyDown(key, scanCode) } != null

        context(eventModifier: KeyModifiers)
        override fun keyUp(key: Key, scanCode: Int) = visibleChildren.firstOrNull { it.keyUp(key, scanCode) } != null

        override fun charTyped(c: Char) = visibleChildren.firstOrNull { it.charTyped(c) } != null

        context(mouse: Position)
        override fun dropFiles(files: Array<Path>) = visibleChildren.firstOrNull { it.dropFiles(files) } != null

        context(eventModifier: KeyModifiers, mouse: Position)
        override fun mouseDown(mouseButton: MouseButton) = visibleChildren.firstOrNull { it.mouseDown(mouseButton) } != null

        context(eventModifier: KeyModifiers, mouse: Position)
        override fun mouseUp(mouseButton: MouseButton) = visibleChildren.firstOrNull { it.mouseUp(mouseButton) } != null

        context(mouse: Position)
        override fun mouseMove() = visibleChildren.forEach { it.mouseMove() }

        context(eventModifier: KeyModifiers, mouse: Position)
        override fun mouseUpTo(target: DslId, mouseButton: MouseButton): Boolean? {
            if(instance.identity == target) return instance.mouseUp(mouseButton)
            for(child in visibleChildren) child.mouseUpTo(target, mouseButton)?.let { return it }
            return null
        }

        context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
        override fun <RP> render() = visibleChildren.asReversed().forEach { it.render() }

        context(mouse: Position)
        override fun mouseScrollVertical(amount: Double): Double {
            var remain = amount
            for(child in visibleChildren) {
                if(remain == 0.0) break
                remain = child.mouseScrollVertical(remain)
            }
            // Shift+scroll on LazyRow acts as horizontal scroll
            if (axis != Axis.Vertical && !root.input.isKeyDown(Key.LEFT_SHIFT)) return remain
            return handleScroll(remain)
        }

        context(mouse: Position)
        override fun mouseScrollHorizontal(amount: Double): Double {
            var remain = amount
            for(child in visibleChildren) {
                if(remain == 0.0) break
                remain = child.mouseScrollHorizontal(remain)
            }
            if (axis != Axis.Horizontal) return remain
            return handleScroll(remain)
        }

        context(mouse: Position)
        private fun handleScroll(amount: Double): Double {
            val remain = amount * -sensitivity
            return inDeclarationScope {
                scroller.run {
                    updateScroll()
                    val before = rawScroll
                    scroll(remain)
                    updateScroll()
                    val after = rawScroll
                    (remain - (after - before)) / -sensitivity
                }
            }
        }

        override val viewHorizontal get() = if (axis == Axis.Horizontal) children.mapView { listOf(it) } else listOf(children)
        override val viewVertical get() = if (axis == Axis.Vertical) children.mapView { listOf(it) } else listOf(children)

        // ── Scroller factory ─────────────────────────────────────────────

        /**
         * Create a scroller whose [items] are lazily loaded. Accessing
         * `items[i]` triggers build + layout of child [i] and caches the
         * result for subsequent access.
         */
        private fun createLazyScroller(): Scroller = inDeclarationScope {
            object : Scroller {
                override val scale = declarationScale
                override val low by instance.rect.bound(axis)::low
                override val high by instance.rect.bound(axis)::high

                override val items = object : AbstractList<Scroller.Item>() {
                    private val cache = MutableList<Scroller.Item?>(children.size) { null }
                    override val size by cache::size
                    override fun get(index: Int) = cache[index] ?: loadItem(index).also { cache[index] = it }
                }

                override var offset by with(ctx) { local { 0.0 } }
                override var rawScroll by with(ctx) { local { 0.0 } }
                override var scroll by scrollProp
                override var scrollIndex by with(ctx) { local { 0 } }

                // Resolve identities against the child list: asking an item for its
                // identity would load it, which would defeat the whole point.
                override fun indexOf(identity: DslId) = children.indexOfFirst { it.identity == identity }
            }
        }

        private fun loadItem(index: Int): Scroller.Item = inDeclarationScope {
            val child = children[index]
            ensureBuilt(child)
            val crossAxis = if (axis == Axis.Vertical) Axis.Horizontal else Axis.Vertical
            // The cross-axis range comes from this viewport, not from the child's stale or empty rect:
            // the first measurement of an item happens before any layout has placed it.
            Aligner.simplePlace.align(instance.rect.bound(crossAxis), listOf(child.alignable(crossAxis)))
            if (crossAxis == Axis.Vertical) child.layoutVertical() else child.layoutHorizontal()
            val size = child.outerMinSize(axis)
            object : Scroller.Item {
                override val identity get() = child.identity
                override val size = size
            }
        }
    }).scissor()
}
