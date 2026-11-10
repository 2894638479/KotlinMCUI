package io.github.u2894638479.kotlinmcui.component

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.math.Position
import java.nio.file.Path

/**
 * Input event handling contract for a DSL component.
 *
 * Root routes input through the materialized input tree; callbacks handle only this node.
 *
 * Contrast with [DslComponentGlobalEvent] which is dispatched from the root
 * and may target specific components.
 *
 * Scroll methods return the unconsumed scroll amount rather than a boolean.
 */
interface DslComponentEvent {
    /** Render this component. */
    context(backend: DslRootRenderer<RP>, renderParam: RP)
    fun <RP> render() {}

    /** A key was pressed. */
    context(eventModifier: KeyModifiers)
    fun keyDown(key: Key, scanCode: Int) = false

    /** A key was released. */
    context(eventModifier: KeyModifiers)
    fun keyUp(key: Key, scanCode: Int) = false

    fun onPointer(event: io.github.u2894638479.kotlinmcui.input.PointerEvent): io.github.u2894638479.kotlinmcui.input.PointerResult =
        io.github.u2894638479.kotlinmcui.input.PointerResult.IGNORED

    fun preedit(info: io.github.u2894638479.kotlinmcui.input.PreeditInfo) {}

    /**
     * The mouse wheel was scrolled vertically.
     * @param amount The scroll delta.
     * @return The unconsumed scroll amount (pass-through if not handled).
     */
    context(mouse: Position)
    fun mouseScrollVertical(amount: Double) = amount

    /**
     * The mouse wheel was scrolled horizontally.
     * @return The unconsumed scroll amount.
     */
    context(mouse: Position)
    fun mouseScrollHorizontal(amount: Double) = amount

    /**
     * A character was typed (for text input fields).
     * Unlike key events, character input does not carry modifier state —
     * composed characters from IME are delivered directly.
     */
    fun charTyped(c: Char) = false

    /** Hit-test: determine which component is at [mouse]. */
    fun <T> testHit(mouse: Position, get: (DslComponent) -> T?): T? = null

    /**
     * Hit-test without a position constraint.
     * @see testHit
     */
    fun <T> testHit(get: (DslComponent) -> T?): T? = null

    /** Files were dropped onto this component. Returns `true` if handled. */
    context(mouse: Position)
    fun dropFiles(files: Array<Path>) = false
}
