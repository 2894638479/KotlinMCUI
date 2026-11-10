package io.github.u2894638479.kotlinmcui.dsl.ui

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.isHighlighted
import io.github.u2894638479.kotlinmcui.component.relativeTransform
import io.github.u2894638479.kotlinmcui.component.mapFinite
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.unscaled
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.translate
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.contains
import io.github.u2894638479.kotlinmcui.math.rect.height
import io.github.u2894638479.kotlinmcui.math.rect.size
import io.github.u2894638479.kotlinmcui.math.rect.width
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.weight
import io.github.u2894638479.kotlinmcui.prop.StableRO
import io.github.u2894638479.kotlinmcui.prop.getValue
import io.github.u2894638479.kotlinmcui.prop.setValue
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.scroll.scroll

context(ctx: DslContext)
fun ScrollBarVertical(
    modifier: Modifier = Modifier,
    scrollerProp: StableRO<Scroller>,
    id:Any?
) = ScrollBar(modifier,scrollerProp,Axis.Vertical,id)

context(ctx: DslContext)
fun ScrollBarHorizontal(
    modifier: Modifier = Modifier,
    scrollerProp: StableRO<Scroller>,
    id:Any?
) = ScrollBar(modifier,scrollerProp,Axis.Horizontal,id)

context(ctx: DslContext)
fun ScrollBar(
    modifier: Modifier = Modifier,
    scrollerProp: StableRO<Scroller>,
    axis: Axis,
    id:Any?
) = Button(modifier,id = id) {
    val drag by local { ScrollBarDrag() }
    var track: DslComponent? = null
    val scroller by scrollerProp
    val before = scroller.spaceBefore()
    val mid = scroller.size.unscaled
    val after = scroller.spaceAfter()
    context(ctx: DslContext)
    fun Bar(function: DslFunction) = when(axis) {
        Axis.Horizontal -> Row(function = function)
        Axis.Vertical -> Column(function = function)
    }
    Bar {
        Spacer(Modifier.weight(before)) {}
        Box(Modifier.weight(mid)) {}.change { object: DslComponent by it {
            override val focusable get() = true
            override fun onPointer(event: PointerEvent): PointerResult {
                val endingAction = event.id == drag.id && (event is PointerEvent.Cancel || event is PointerEvent.Up && event.button == PointerButton.PRIMARY)
                val endingPointer = event.id == drag.id && (event is PointerEvent.Cancel || event is PointerEvent.Up && event.buttons.isEmpty())
                fun update(position: Position) {
                    val root = instance.dataStore?.root ?: return
                    val transform = instance.relativeTransform(root.component) ?: return
                    val inverse = transform.inverseOrNull() ?: return
                    val point = transform.mapFinite(position) ?: return
                    val previous = drag.previous?.let { inverse.mapFinite(it) }
                    drag.previous = point
                    if (previous == null) return
                    val span = track?.rect?.let { if (axis == Axis.Horizontal) it.width else it.height } ?: return
                    if (span.raw <= 0) return
                    val amount = (position[axis] - previous[axis]) / span * (after + mid + before)
                    if (amount != 0.0) scroller.scroll(amount)
                }
                try {
                    val delegated = it.onPointer(event)
                    if (delegated != PointerResult.IGNORED) return delegated
                    return when (event) {
                        is PointerEvent.Down -> {
                            if (drag.id != null && drag.id != event.id) PointerResult.HANDLED
                            else if (event.button != PointerButton.PRIMARY || event.position !in instance.rect) PointerResult.IGNORED
                            else {
                                drag.id = event.id
                                drag.previous = null
                                update(event.position)
                                PointerResult.CAPTURE
                            }
                        }
                        is PointerEvent.Move -> if (event.id == drag.id && drag.previous != null) { update(event.position); PointerResult.HANDLED } else PointerResult.IGNORED
                        is PointerEvent.Up -> if (endingAction && drag.previous != null) { update(event.position); PointerResult.HANDLED } else PointerResult.IGNORED
                        else -> PointerResult.IGNORED
                    }
                } finally {
                    if (endingAction) drag.previous = null
                    if (endingPointer) drag.id = null
                }
            }
            override val narratable get() = true
            override val narration get() = "${it.run { narration ?: "" }} ${translate("kotlinmcui.narration.scroller")}"
            context(backend: DslRootRenderer<RP>, renderParam: RP)
            override fun <RP> render() {
                backend.renderButton(instance.rect, instance.isHighlighted,instance.highlightable)
                it.render()
            }
        } }
        Spacer(Modifier.weight(after)) {}
    }.change { track = it; it }
}

private class ScrollBarDrag {
    var id: PointerId? = null
    var previous: Position? = null
}
