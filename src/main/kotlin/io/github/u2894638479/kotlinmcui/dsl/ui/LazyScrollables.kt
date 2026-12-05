package io.github.u2894638479.kotlinmcui.dsl.ui

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.component.alignable
import io.github.u2894638479.kotlinmcui.component.attachInstance
import io.github.u2894638479.kotlinmcui.component.outerMinSize
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.scissor
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Position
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
 * A scrollable container whose items are built and measured on demand.
 * Scrolling and boundary queries can measure offscreen items. Only items
 * intersecting the viewport complete both layout axes and render.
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
    val declarationColor = ctx.color
    collect(object : DslScope by delegate {
        var scroller by scrollerProp
        private var visibleChildren: List<DslComponent> = emptyList()

        override fun globalFocusChanged(newFocus: DslId?, source: FocusSource) {
            super.globalFocusChanged(newFocus, source)
            if (newFocus == null || autoScroll == null || source !in autoScroll.sources) return
            val child = children.firstOrNull { it.testHit { it.takeIf { it.identity == newFocus } } != null } ?: return
            scroller.scrollTo(child.identity, autoScroll.constraint)
        }

        override fun build() {
            ctx.withColor(declarationColor) { instance.children.buildThis(ctx, function) }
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

        override fun layoutHorizontal() {
            if (axis == Axis.Horizontal) layoutScrollAxis()
        }

        override fun layoutVertical() {
            if (axis == Axis.Vertical) {
                layoutScrollAxis()
            } else {
                Aligner.simplePlace.align(
                    instance.rect.bound(Axis.Vertical),
                    visibleChildren.map { it.alignableVertical },
                )
                visibleChildren.forEach { it.layoutVertical() }
            }
        }

        private fun layoutScrollAxis() {
            val scroller = createLazyScroller()
            scroller.updateScroll()
            val candidateIndices = scroller.updateIndex()
            val candidates = if (candidateIndices.isEmpty()) emptyList()
            else children.subList(candidateIndices.first, candidateIndices.last + 1)
            val viewport = instance.rect.bound(axis)
            val move = (scroller.scroll - scroller.offset).scaled
            val bounds = candidates.map { it.alignable(axis) }
            Aligner.close(Align.LOW).align(viewport.low - move, viewport.high, bounds)
            visibleChildren = if (viewport.high > viewport.low) {
                candidates.filterIndexed { index, _ ->
                    val item = bounds[index]
                    item.high > item.low && item.high > viewport.low && item.low < viewport.high
                }
            } else emptyList()
            if (axis == Axis.Vertical) visibleChildren.forEach { it.layoutVertical() }
            else visibleChildren.forEach { it.layoutHorizontal() }
            this.scroller = scroller
        }

        context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
        override fun <RP> render() = visibleChildren.asReversed().forEach { it.render() }

        context(mouse: Position)
        override fun mouseScrollVertical(amount: Double): Double {
            val remain = delegate.mouseScrollVertical(amount)
            // Shift+scroll on LazyRow acts as horizontal scroll
            if (axis != Axis.Vertical && !root.input.isKeyDown(Key.LEFT_SHIFT)) return remain
            return handleScroll(remain)
        }

        context(mouse: Position)
        override fun mouseScrollHorizontal(amount: Double): Double {
            val remain = delegate.mouseScrollHorizontal(amount)
            if (axis != Axis.Horizontal) return remain
            return handleScroll(remain)
        }

        context(mouse: Position)
        private fun handleScroll(amount: Double): Double {
            val remain = amount * -sensitivity
            scroller.run {
                updateScroll()
                val before = rawScroll
                scroll(remain)
                updateScroll()
                val after = rawScroll
                return (remain - (after - before)) / -sensitivity
            }
        }

        override val viewHorizontal get() = if (axis == Axis.Horizontal) children.mapView { listOf(it) } else listOf(children)
        override val viewVertical get() = if (axis == Axis.Vertical) children.mapView { listOf(it) } else listOf(children)

        // ── Scroller factory ─────────────────────────────────────────────

        /**
         * Accessing `items[i]` builds the item and caches its scroll-axis size.
         * Columns lay out each measured item horizontally first to determine its height.
         */
        private fun createLazyScroller(): Scroller = object : Scroller {
            override val scale = delegate.scale
            override val low by instance.rect.bound(axis)::low
            override val high by instance.rect.bound(axis)::high

            override val items = object : AbstractList<Scroller.Item>() {
                private val cache = MutableList<Scroller.Item?>(children.size) { null }
                override val size by cache::size
                override fun get(index: Int) = cache[index] ?: loadItem(index).also { cache[index] = it }
            }

            override var offset by local { 0.0 }
            override var rawScroll by local { 0.0 }
            override var scroll by scrollProp
            override var scrollIndex by local { 0 }

            // Resolve identities against the child list: asking an item for its
            // identity would load it, which would defeat the whole point.
            override fun indexOf(identity: DslId) = children.indexOfFirst { it.identity == identity }
        }

        private fun loadItem(index: Int): Scroller.Item {
            val child = children[index]
            child.build()
            if (axis == Axis.Vertical) {
                Aligner.simplePlace.align(instance.rect.bound(Axis.Horizontal), listOf(child.alignableHorizontal))
                child.layoutHorizontal()
            }
            val size = child.outerMinSize(axis)
            return object : Scroller.Item {
                override val identity get() = child.identity
                override val size = size
            }
        }
    }).scissor()
}
