package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.component.nextFocusable
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.copyFrom

/**
 * The component that represents one root in the tree.
 *
 * It is not the root: the root owns the state, the viewport and the children, while this component is
 * the node the tree walks, the focus broadcast enters, and the backend drives. One root has exactly
 * one of these for its whole lifetime - that stability is what `instance` and the focused identity
 * rest on, so it must never be rebuilt while the root lives.
 *
 * Every piece of state it reads or writes goes through [DslRoot.state]; the tree it walks is
 * [DslRoot.children].
 */
internal class DslRootComponent(private val root: DslRoot) : DslScope {
    private val state get() = root.state

    override val rect get() = root.rect
    override val modifier get() = error("modifier is not available on a root component")
    override var instance: DslComponent get() = this
        set(value) {}
    override val identity get() = error("identity is not available on a root component")
    override val scale get() = root.scale
    override val children get() = root.inputChildren

    val preeditUsing get() = root.state.focused?.let { root.inputTree()[it]?.component?.preeditArea } != null

    override fun <T> testHit(mouse: Position, get: (DslComponent) -> T?): T? =
        root.inputTree().hits(mouse).firstNotNullOfOrNull { get(it.component) }
    override fun <T> testHit(get: (DslComponent) -> T?): T? =
        root.inputTree().nodes.firstNotNullOfOrNull { get(it.component) }

    context(backend: DslRootRenderer<RP>, renderParam: RP)
    override fun <RP> render() = root.renderFrame {
        state.advanceFrame()
        children.forEach { it.rect copyFrom rect }
        children.asReversed().forEach { child ->
            try {
                child.render()
            } catch(e: Throwable) {
                // Recorded for the preview session and rethrown: a development tool watching must
                // not change what the platform does with a broken page.
                state.noteRenderFailure(e)
                throw e
            }
        }
        root.pointerRouter.refreshHover()
    }
}
