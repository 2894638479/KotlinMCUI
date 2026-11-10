package io.github.u2894638479.kotlinmcui.input

import io.github.u2894638479.kotlinmcui.math.Position

@JvmInline
value class PointerId(val value: Long)

enum class PointerKind { MOUSE, TOUCH, PEN }
enum class PointerButton { PRIMARY, SECONDARY, AUXILIARY, BUTTON4, BUTTON5, BUTTON6, BUTTON7 }
enum class PointerResult { IGNORED, HANDLED, TRACK, CAPTURE }

/** Button snapshots describe the state after this event; positions enter Root in output pixels. */
sealed interface PointerEvent {
    val id: PointerId

    data class Down(
        override val id: PointerId,
        val kind: PointerKind,
        val position: Position,
        val button: PointerButton,
        val buttons: Set<PointerButton>,
        val canHover: Boolean,
        val modifiers: KeyModifiers = KeyModifiers(),
        val pressure: Float = if (buttons.isEmpty()) 0f else 0.5f,
    ) : PointerEvent

    data class Move(
        override val id: PointerId,
        val kind: PointerKind,
        val position: Position,
        val buttons: Set<PointerButton>,
        val canHover: Boolean,
        val modifiers: KeyModifiers = KeyModifiers(),
        val pressure: Float = if (buttons.isEmpty()) 0f else 0.5f,
    ) : PointerEvent

    data class Up(
        override val id: PointerId,
        val kind: PointerKind,
        val position: Position,
        val button: PointerButton,
        val buttons: Set<PointerButton>,
        val canHover: Boolean,
        val modifiers: KeyModifiers = KeyModifiers(),
        val pressure: Float = if (buttons.isEmpty()) 0f else 0.5f,
    ) : PointerEvent

    data class Cancel(override val id: PointerId) : PointerEvent
    data class Leave(override val id: PointerId) : PointerEvent
}

internal val PointerEvent.position: Position? get() = when (this) {
    is PointerEvent.Down -> position
    is PointerEvent.Move -> position
    is PointerEvent.Up -> position
    else -> null
}

internal fun PointerEvent.at(position: Position): PointerEvent = when (this) {
    is PointerEvent.Down -> copy(position = position)
    is PointerEvent.Move -> copy(position = position)
    is PointerEvent.Up -> copy(position = position)
    else -> this
}
