/**
 * Interactive decorator functions for [DslChild] components.
 *
 * Each function wraps a component to add interactive behaviour: click handling,
 * focus/hover change callbacks, tooltips, file drop handling, and scissor clipping
 * for both rendering and input.
 */
package io.github.u2894638479.kotlinmcui.dsl.decorator
import io.github.u2894638479.kotlinmcui.prop.getValue


import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.component.isFocused
import io.github.u2894638479.kotlinmcui.component.isHovered
import io.github.u2894638479.kotlinmcui.component.mapFinite
import io.github.u2894638479.kotlinmcui.component.relativeTransform
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.DslExecuteContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.root
import io.github.u2894638479.kotlinmcui.dsl.executeContext
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.contains
import io.github.u2894638479.kotlinmcui.container.DslChild
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Path

context(ctx: DslContext)
fun DslChild.clickable(enabled:Boolean = true, block: context(DslExecuteContext) CoroutineScope.()->Unit)
= change { object : DslComponent by it {
    val coroutineScope = local.coroutineScope
    fun click() {
        root.rootUtils.playButtonSound()
        block(DslExecuteContext(),coroutineScope)
    }

    override val focusable get() = enabled
    override val highlightable get() = enabled
    val touch by local { TouchClick() }

    fun checkTouchPosition(position: Position) {
        val point = instance.relativeTransform(root.component)?.mapFinite(position)
        if (point == null || touch.origin?.distanceTo(point)?.raw?.let { it > 8 * root.scale } != false) touch.valid = false
    }

    override fun onPointer(event: PointerEvent): PointerResult {
        val ending = event.id == touch.id && (event is PointerEvent.Cancel || event is PointerEvent.Up && event.buttons.isEmpty())
        try {
            val delegated = it.onPointer(event)
            if (delegated != PointerResult.IGNORED) return delegated
            if (!enabled) { touch.valid = false; return PointerResult.IGNORED }
            return when (event) {
                is PointerEvent.Down -> {
                    if (touch.id != null) PointerResult.HANDLED
                    else if (event.button != PointerButton.PRIMARY || event.position !in instance.rect) PointerResult.IGNORED
                    else if (event.kind != PointerKind.TOUCH) { click(); PointerResult.HANDLED }
                    else {
                        touch.id = event.id
                        touch.origin = instance.relativeTransform(root.component)?.mapFinite(event.position)
                        touch.valid = true
                        PointerResult.TRACK
                    }
                }
                is PointerEvent.Move -> {
                    if (event.id == touch.id) {
                        checkTouchPosition(event.position)
                    }
                    PointerResult.IGNORED
                }
                is PointerEvent.Up -> {
                    if (event.id == touch.id) checkTouchPosition(event.position)
                    if (ending && touch.valid) { click(); PointerResult.HANDLED } else PointerResult.IGNORED
                }
                else -> PointerResult.IGNORED
            }
        } finally { if (ending) { touch.id = null; touch.origin = null; touch.valid = false } }
    }

    context(eventModifier: KeyModifiers)
    override fun keyDown(key: Key, scanCode: Int): Boolean {
        if(it.keyDown(key, scanCode)) return true
        if(enabled && key == Key.ENTER && instance.isFocused) {
            click()
            return true
        }
        return false
    }
}}

context(ctx: DslContext)
fun DslChild.onHovered(
    action: context(DslExecuteContext) CoroutineScope.(Boolean) -> Unit
) = change {
    object : DslComponent by it {
        val coroutineScope = local.coroutineScope
        override fun globalHoverChanged(pointerId: PointerId, newHover: DslId?) {
            it.globalHoverChanged(pointerId, newHover)
            action(executeContext,coroutineScope,instance.isHovered)
        }
    }
}

context(ctx: DslContext)
fun DslChild.narrate(string: String) = change {
    object : DslComponent by it {
        override val narration get() = string
        override val narratable get() = true
    }
}

context(ctx: DslContext)
fun DslChild.onFocused(
    action: context(DslExecuteContext) CoroutineScope.(Boolean) -> Unit
) = change {
    object: DslComponent by it {
        val coroutineScope = local.coroutineScope
        override fun globalFocusChanged(newFocus: DslId?, source: FocusSource) {
            it.globalFocusChanged(newFocus, source)
            action(executeContext,coroutineScope,instance.identity == newFocus)
        }
    }
}

context(ctx: DslContext)
fun DslChild.onFocusChanged(
    action: context(DslExecuteContext) CoroutineScope.(DslId?) -> Unit
) = change {
    object: DslComponent by it {
        val coroutineScope = local.coroutineScope
        override fun globalFocusChanged(newFocus: DslId?, source: FocusSource) {
            it.globalFocusChanged(newFocus, source)
            action(executeContext,coroutineScope,newFocus)
        }
    }
}

context(ctx: DslContext)
fun DslChild.onHoverChanged(
    action: context(DslExecuteContext) CoroutineScope.(DslId?) -> Unit
) = change {
    object: DslComponent by it {
        val coroutineScope = local.coroutineScope
        override fun globalHoverChanged(pointerId: PointerId, newHover: DslId?) {
            it.globalHoverChanged(pointerId, newHover)
            action(executeContext,coroutineScope,newHover)
        }
    }
}

context(ctx: DslContext)
fun DslChild.tooltip(function: DslFunction) = change {
    object : DslComponent by it {
        override val tooltip get() = function
    }
}

context(ctx: DslContext)
fun DslChild.onFilesDropped(action:context(DslExecuteContext) CoroutineScope.(Array<Path>) -> Unit) = change {
    object : DslComponent by it {
        val coroutineScope = local.coroutineScope
        context(mouse: Position)
        override fun dropFiles(files: Array<Path>): Boolean {
            if(mouse in instance.rect) {
                action(executeContext,coroutineScope,files)
                return true
            }
            return it.dropFiles(files)
        }
    }
}

context(ctx: DslContext)
fun DslChild.scissor() = change {
    object:DslComponent by it {
        override fun visitInput(visitor: io.github.u2894638479.kotlinmcui.component.InputTraversal) =
            visitor.withClip(instance.rect) { it.visitInput(visitor) }

        context(backend: DslRootRenderer<RP>, renderParam: RP)
        override fun <RP> render() = backend.withScissor(instance.rect) { it.render() }
    }
}
private class TouchClick {
    var id: PointerId? = null
    var origin: Position? = null
    var valid = false
}

/** Blocks new pointer, wheel and file-drop input and provides a pointing anchor for a modal surface. */
context(ctx: DslContext)
fun DslChild.modalBarrier() = change { inner -> object : DslComponent by inner {
    override val highlightable get() = true
    override fun onPointer(event: PointerEvent) = when (event) {
        is PointerEvent.Down, is PointerEvent.Move -> PointerResult.HANDLED
        else -> inner.onPointer(event)
    }
    context(mouse: Position)
    override fun mouseScrollVertical(amount: Double) = 0.0
    context(mouse: Position)
    override fun mouseScrollHorizontal(amount: Double) = 0.0
    context(mouse: Position)
    override fun dropFiles(files: Array<Path>) = true
} }
