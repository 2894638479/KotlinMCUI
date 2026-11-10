package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position

internal val samplePointer = PointerId(0)
private val buttons = java.util.WeakHashMap<DslRoot, Set<PointerButton>>()

internal fun DslRoot.press(at: Position, button: PointerButton = PointerButton.PRIMARY, modifiers: KeyModifiers = KeyModifiers()): Boolean {
    val snapshot = buttons[this].orEmpty() + button
    buttons[this] = snapshot
    return dispatchPointer(PointerEvent.Down(samplePointer, PointerKind.MOUSE, at, button, snapshot, true, modifiers))
}
internal fun DslRoot.release(at: Position, button: PointerButton = PointerButton.PRIMARY, modifiers: KeyModifiers = KeyModifiers()): Boolean {
    val snapshot = buttons[this].orEmpty() - button
    buttons[this] = snapshot
    return dispatchPointer(PointerEvent.Up(samplePointer, PointerKind.MOUSE, at, button, snapshot, true, modifiers))
}
internal fun DslRoot.move(at: Position): Boolean =
    dispatchPointer(PointerEvent.Move(samplePointer, PointerKind.MOUSE, at, buttons[this].orEmpty(), true))
internal fun DslRoot.cancelSample() {
    buttons.remove(this)
    dispatchPointer(PointerEvent.Cancel(samplePointer))
}

context(modifiers: KeyModifiers, position: Position)
internal fun DslComponent.pointerDown(button: PointerButton): Boolean =
    if (this === TestRoot.root.component) TestRoot.root.press(position, button, modifiers)
    else onPointer(PointerEvent.Down(samplePointer, PointerKind.MOUSE, position, button, setOf(button), true, modifiers)) != PointerResult.IGNORED

context(modifiers: KeyModifiers, position: Position)
internal fun DslComponent.pointerUp(button: PointerButton): Boolean =
    if (this === TestRoot.root.component) TestRoot.root.release(position, button, modifiers)
    else onPointer(PointerEvent.Up(samplePointer, PointerKind.MOUSE, position, button, emptySet(), true, modifiers)) != PointerResult.IGNORED

context(position: Position)
internal fun DslComponent.pointerMove() {
    onPointer(PointerEvent.Move(samplePointer, PointerKind.MOUSE, position, setOf(PointerButton.PRIMARY), true))
}
