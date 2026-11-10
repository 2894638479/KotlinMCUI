package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.math.Position
import java.nio.file.Path

/** A layout container that renders children in reverse declaration order. Root owns input routing. */
interface DslScope : DslComponent {

    context(backend: DslRootRenderer<RP>, renderParam: RP)
    override fun <RP> render() =
        instance.children.asReversed().forEach { it.render() }

    override val viewHorizontal: List<List<DslComponent>> get() = instance.children.groupBy { it.rect.run { left + right } }.toSortedMap().values.toList()
    override val viewVertical: List<List<DslComponent>> get() = instance.children.groupBy { it.rect.run { top + bottom } }.toSortedMap().values.toList()
    override val viewSequential: List<DslComponent> get() = instance.children

    override val narration get() = instance.children.mapNotNull { it.narration }.joinToString()
}