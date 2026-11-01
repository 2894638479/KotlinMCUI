package io.github.u2894638479.kotlinmcui.context

import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.px


/** DSL size conversion; local scopes replace this finite positive factor without transforming geometry. */
interface DslScaleContext {
    val scale: Double
    companion object {
        operator fun invoke(scale:Double) = object : DslScaleContext {
            override val scale = checkedScale(scale)
        }
    }
}

@PublishedApi
internal fun checkedScale(scale: Double): Double {
    require(scale.isFinite() && scale > 0.0) { "scale must be finite and positive, got $scale" }
    return scale
}

context(ctx: DslScaleContext)
val Double.scaled get() = px * ctx.scale

context(ctx: DslScaleContext)
val Float.scaled get() = px * ctx.scale

context(ctx: DslScaleContext)
val Int.scaled get() = px * ctx.scale

context(ctx: DslScaleContext)
val Measure.unscaled get() = pixelsOrElse { 0.0 } / ctx.scale
