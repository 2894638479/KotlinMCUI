package io.github.u2894638479.kotlinmcui.input

import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.relativeTransform
import io.github.u2894638479.kotlinmcui.component.mapFinite
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.scroll.scroll

/** Root-space baselines survive layout changes between real samples. */
internal class TouchScroll {
    private var id: PointerId? = null
    private var origin: Position? = null
    private var previous: Position? = null
    private var captured = false

    fun onPointer(component: DslComponent, event: PointerEvent, axis: Axis, scroller: Scroller): PointerResult {
        val ending = event.id == id && (event is PointerEvent.Cancel || event is PointerEvent.Up && event.buttons.isEmpty())
        try {
            val root = component.dataStore?.root ?: return PointerResult.IGNORED
            val transform = component.relativeTransform(root.component) ?: return PointerResult.IGNORED
            val inverse = transform.inverseOrNull() ?: return PointerResult.IGNORED
            when (event) {
                is PointerEvent.Down -> {
                    if (event.kind != PointerKind.TOUCH || event.button != PointerButton.PRIMARY) return PointerResult.IGNORED
                    if (id != null) return PointerResult.HANDLED
                    id = event.id
                    origin = transform.mapFinite(event.position)
                    previous = origin
                    captured = false
                    return PointerResult.TRACK
                }
                is PointerEvent.Move, is PointerEvent.Up -> {
                    if (id != event.id) return PointerResult.IGNORED
                    val point = transform.mapFinite(event.position ?: return PointerResult.IGNORED) ?: return PointerResult.IGNORED
                    val last = previous ?: point
                    val delta = (inverse.mapFinite(last) ?: return PointerResult.IGNORED) - (inverse.mapFinite(point) ?: return PointerResult.IGNORED)
                    if (!captured && event is PointerEvent.Move) {
                        val start = origin ?: point
                        val startLocal = inverse.mapFinite(start) ?: return PointerResult.IGNORED
                        val pointLocal = inverse.mapFinite(point) ?: return PointerResult.IGNORED
                        val alongPoint = if (axis == Axis.Horizontal) Position(pointLocal.x, startLocal.y)
                            else Position(startLocal.x, pointLocal.y)
                        val acrossPoint = if (axis == Axis.Horizontal) Position(startLocal.x, pointLocal.y)
                            else Position(pointLocal.x, startLocal.y)
                        val along = transform.mapFinite(alongPoint)?.distanceTo(start)?.raw ?: return PointerResult.IGNORED
                        val across = transform.mapFinite(acrossPoint)?.distanceTo(start)?.raw ?: return PointerResult.IGNORED
                        val direction = delta[axis].raw
                        // Boundary admission follows the raw destination, not a lagging animated viewport.
                        val pending = scroller.rawScroll - scroller.scroll
                        val before = scroller.spaceBefore() + pending
                        val after = scroller.spaceAfter() - pending
                        if (along > 8 * root.scale && along >= across &&
                            (direction > 0 && after > 1e-7 || direction < 0 && before > 1e-7)) {
                            captured = true
                        }
                    }
                    previous = point
                    if (captured) {
                        val amount = delta[axis].raw / component.scale
                        if (amount != 0.0) scroller.scroll(amount)
                        return if (event is PointerEvent.Move) PointerResult.CAPTURE else PointerResult.HANDLED
                    }
                }
                else -> Unit
            }
            return PointerResult.IGNORED
        } finally {
            if (ending) { id = null; origin = null; previous = null; captured = false }
        }
    }
}
