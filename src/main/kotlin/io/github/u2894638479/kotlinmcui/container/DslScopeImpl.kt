package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.attachInstance
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.align.Aligner
import io.github.u2894638479.kotlinmcui.math.align.align
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.bound
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.container.DslChild.Companion.buildThis

internal class DslScopeImpl(
    override val identity: DslId,
    override val modifier: Modifier,
    val ctx: DslContext,
    val dslFunction: DslFunction,
    val alignerHorizontal: Aligner = Aligner.simplePlace,
    val alignerVertical: Aligner = Aligner.simplePlace,
    private val scaleContext: DslScaleContext? = null,
) : DslScope {
    private val declaredScale = if(scaleContext == null) ctx.scale else Double.NaN
    override val scale get() = scaleContext?.scale ?: declaredScale
    override val dataStore get() = ctx.dataStore

    /**
     * The theme colour that was in effect where this scope was declared.
     *
     * The body runs later — for overlays in a separate pass — by which time the
     * caller's colour scope has been left, so it is captured here and re-applied.
     */
    private val color = ctx.color

    override val rect = MutRect()
    override val children = DslChild.Group()
    private var _instance: DslComponent? = null
    override var instance: DslComponent get() = _instance ?: error("using `instance` before initialize")
        set(value) { if(_instance == null) _instance = value else error("`instance` is set twice") }

    override fun layoutHorizontal() {
        val children = instance.children
        alignerHorizontal.align(instance.rect.bound(Axis.Horizontal),children.map { it.alignableHorizontal })
        children.forEach { it.layoutHorizontal() }
    }

    override fun layoutVertical() {
        val children = instance.children
        alignerVertical.align(instance.rect.bound(Axis.Vertical),children.map { it.alignableVertical })
        children.forEach { it.layoutVertical() }
    }

    override fun build() {
        ctx.withColor(color) { instance.children.buildThis(ctx,dslFunction) }
        instance.children.forEach { it.attachInstance();it.build() }
    }
}
