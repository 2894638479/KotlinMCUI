package io.github.u2894638479.kotlinmcui.math.rect

import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.transform.Transform


/**
 * An immutable 2D rectangle defined by its four edges.
 *
 * Factory function: `Rect(left, top, right, bottom)`. Use extension properties
 * ([width], [height], [center], [isEmpty], [vertices]) and functions
 * ([contains], [overlap], [expand], [bound]) for common operations.
 */
interface Rect {
    val left: Measure
    val top: Measure
    val right: Measure
    val bottom: Measure
    companion object {
        val empty = object : Rect {
            override val left get() = 0.px
            override val top get() = 0.px
            override val right get() = 0.px
            override val bottom get() = 0.px
        }
    }
}

fun Rect(
    left: Measure = 0.px,
    top: Measure = 0.px,
    right: Measure = 0.px,
    bottom: Measure = 0.px,
):Rect = RectImpl(left,top,right,bottom)

fun Rect(horizontal: Bound,vertical: Bound) = object: Rect {
    override val left by horizontal::low
    override val top by vertical::low
    override val right by horizontal::high
    override val bottom by vertical::high
}

operator fun Rect.get(axis: Axis) = bound(axis)

internal val Rect.fixed get() = object: MutRect {
    override var left get() = this@fixed.left
        set(value) {}
    override var top get() = this@fixed.top
        set(value) {}
    override var right get() = this@fixed.right
        set(value) {}
    override var bottom get() = this@fixed.bottom
        set(value) {}
}

inline val Rect.width get() = right - left
inline val Rect.height get() = bottom - top
inline val Rect.center get() = Position((left + right) / 2,(top + bottom) / 2)
inline val Rect.isEmpty get() = width <= 0.px || height <= 0.px
inline fun Rect.ifEmpty(action: ()-> Rect) = if (isEmpty) action() else this
val Rect.vertices:List<Position> get() = object: AbstractList<Position>() {
    override val size get() = 4
    override fun get(index: Int) = when(index) {
        0 -> Position(left,top)
        1 -> Position(right,top)
        2 -> Position(left,bottom)
        3 -> Position(right,bottom)
        else -> throw IndexOutOfBoundsException()
    }
}

fun Rect.bound(axis: Axis) = when(axis) {
    Axis.Horizontal -> object : Bound {
        override val low get() = left
        override val high get() = right
    }
    Axis.Vertical -> object : Bound {
        override val low get() = top
        override val high get() = bottom
    }
}

fun Rect.contains(x: Measure, y: Measure) = x >= left && x <= right && y >= top && y <= bottom
operator fun Rect.contains(pos: Position) = contains(pos.x,pos.y)
operator fun Rect.contains(other: Rect) =
    other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom

operator fun Rect.times(time: Double) = object: Rect {
    override val left get() = this@times.left * time
    override val top get() = this@times.top * time
    override val right get() = this@times.right * time
    override val bottom get() = this@times.bottom * time
}

operator fun Rect.div(div: Double) = times(1/div)
fun Rect.expand(expand: Measure) = object: Rect {
    override val left get() = this@expand.left - expand
    override val top get() = this@expand.top - expand
    override val right get() = this@expand.right + expand
    override val bottom get() = this@expand.bottom + expand
}

fun Rect.overlap(other: Rect): Boolean {
    if(right < other.left || left > other.right) return false
    if(bottom < other.top || top > other.bottom) return false
    return true
}

/**
 * Compute the axis-aligned bounding box of this rectangle after applying
 * [transform]. Returns `this` if the transform is identity.
 */
fun Rect.transformedMaxBound(transform: Transform): Rect {
    if(transform.isEmpty) return this
    val vertices = vertices.map { transform * it }
    return Rect(vertices.minOf { it.x }, vertices.minOf { it.y }, vertices.maxOf { it.x }, vertices.maxOf { it.y })
}
