package io.github.u2894638479.kotlinmcui.component

import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.PreeditInfo

/** State notifications are broadcast once per materialized logical node by Root. */
interface DslComponentGlobalEvent {
    fun globalFocusChanged(newFocus: DslId?, source: FocusSource) {}
    fun globalHoverChanged(pointerId: io.github.u2894638479.kotlinmcui.input.PointerId, newHover: DslId?) {}
}
