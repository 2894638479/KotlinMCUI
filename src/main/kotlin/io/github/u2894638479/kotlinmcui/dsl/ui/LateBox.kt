package io.github.u2894638479.kotlinmcui.dsl.ui

import io.github.u2894638479.kotlinmcui.component.alignable
import io.github.u2894638479.kotlinmcui.component.attachInstance
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.dsl.collect
import io.github.u2894638479.kotlinmcui.dsl.newChildId
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.align.Aligner
import io.github.u2894638479.kotlinmcui.math.align.align
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.bound
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.container.DslChild.Companion.buildThis
import io.github.u2894638479.kotlinmcui.container.DslScope
import io.github.u2894638479.kotlinmcui.container.DslScopeImpl

context(ctx: DslContext)
fun LateBox(modifier: Modifier = Modifier,id:Any? = null,content:context(DslContext) Rect.() -> Unit) = collect(
    object : DslScope by DslScopeImpl(newChildId(id ?: content::class),modifier,ctx,{}) {
        /** Frame the content was materialised in, so its declarations run once per frame. */
        private var builtFrame = ULong.MAX_VALUE

        /** Theme colour in effect where this LateBox was declared; the content runs much later. */
        private val color = ctx.color

        override fun build() {}
        override fun layoutHorizontal() {}
        override fun layoutVertical() {
            val children = instance.children
            if (builtFrame != ctx.dataStore.frameIndex) {
                builtFrame = ctx.dataStore.frameIndex
                // The body observes the rect allocated at this point. It runs once per frame: a later
                // same-frame layout moves the existing children instead of declaring them again.
                ctx.withColor(color) { children.buildThis(ctx) { instance.rect.content() } }
                children.forEach { it.attachInstance(); it.build() }
            }

            Aligner.simplePlace.align(rect.bound(Axis.Horizontal),children.map { it.alignable(Axis.Horizontal) })
            children.forEach { it.layoutHorizontal() }
            Aligner.simplePlace.align(rect.bound(Axis.Vertical),children.map { it.alignable(Axis.Vertical) })
            children.forEach { it.layoutVertical() }
        }
    }
)