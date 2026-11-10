package io.github.u2894638479.kotlinmcui.backend

import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.Rect

/** Keyboard state and platform IME placement. Pointer samples enter through DslRoot.dispatchPointer. */
interface DslRootInput {
    /** Returns `true` while the given [key] is held down. */
    fun isKeyDown(key: Key): Boolean

    /**
     * Notify the platform of the rectangle where the IME candidate window
     * should appear. Called each frame by the framework when a focused
     * component declares a non-null [io.github.u2894638479.kotlinmcui.component.DslComponentMetadata.preeditArea].
     */
    fun setPreeditArea(rect: Rect)
}
