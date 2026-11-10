package io.github.u2894638479.kotlinmcui.dsl.ui

import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.mapFinite
import io.github.u2894638479.kotlinmcui.component.relativeTransform
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.prop.getValue
import kotlin.math.PI
import kotlin.math.atan2

/**
 * A stable gesture surface. [onGesture] receives local translation, a distance ratio and radians.
 * Transform child content rather than the surface itself. Adding/removing a pointer resets the
 * baseline without emitting a gesture; two stable pointer identities determine distance and angle.
 */
context(ctx: DslContext)
fun PointerCanvas(
    modifier: Modifier = Modifier,
    id: Any? = null,
    onGesture: (translation: Position, scale: Double, rotation: Double) -> Unit,
    function: DslFunction,
) = Box(modifier, id, function).change { inner ->
    val points by context(inner as DslIdContext) { local { LinkedHashMap<PointerId, Position>() } }
    object : DslComponent by inner {
        override val highlightable get() = true

        fun update(id: PointerId, position: Position) {
            val root = dataStore?.root ?: return
            val transform = instance.relativeTransform(root.component) ?: return
            val inverse = transform.inverseOrNull() ?: return
            val point = transform.mapFinite(position) ?: return
            val previous = points.toMap()
            points[id] = point
            val ids = points.keys.sortedBy { it.value }
            val before = ids.map { inverse.mapFinite(previous[it] ?: point) ?: return }
            val after = ids.map { inverse.mapFinite(points.getValue(it)) ?: return }
            fun center(values: List<Position>) = values.fold(Position(0.px, 0.px)) { a, b -> a + b } / values.size
            var ratio = 1.0
            var angle = 0.0
            if (ids.size > 1) {
                val old = before[1] - before[0]
                val new = after[1] - after[0]
                val distance = before[1].distanceTo(before[0]).raw
                if (distance > 0) {
                    ratio = after[1].distanceTo(after[0]).raw / distance
                    angle = atan2(new.y.raw, new.x.raw) - atan2(old.y.raw, old.x.raw)
                    if (angle > PI) angle -= 2 * PI
                    if (angle < -PI) angle += 2 * PI
                }
            }
            val translation = center(after) - center(before)
            if (translation != Position(0.px, 0.px) || ratio != 1.0 || angle != 0.0)
                onGesture(translation, ratio, angle)
        }

        override fun onPointer(event: PointerEvent): PointerResult {
            val ending = event is PointerEvent.Cancel || event is PointerEvent.Up &&
                (event.button == PointerButton.PRIMARY || event.buttons.isEmpty())
            try {
                val delegated = inner.onPointer(event)
                if (delegated != PointerResult.IGNORED) return delegated
                return when (event) {
                    is PointerEvent.Down -> if (event.button != PointerButton.PRIMARY) PointerResult.IGNORED else {
                        if (event.id !in points) {
                            val root = dataStore?.root ?: return PointerResult.IGNORED
                            val transform = instance.relativeTransform(root.component) ?: return PointerResult.IGNORED
                            points[event.id] = transform.mapFinite(event.position) ?: return PointerResult.IGNORED
                        }
                        PointerResult.CAPTURE
                    }
                    is PointerEvent.Move -> if (event.id in points) { update(event.id, event.position); PointerResult.HANDLED } else PointerResult.IGNORED
                    is PointerEvent.Up -> if (event.id in points) { update(event.id, event.position); PointerResult.HANDLED } else PointerResult.IGNORED
                    else -> PointerResult.IGNORED
                }
            } finally { if (ending) points.remove(event.id) }
        }
    }
}
