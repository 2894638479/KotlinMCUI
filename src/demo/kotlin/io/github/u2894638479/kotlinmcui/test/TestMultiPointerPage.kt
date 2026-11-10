package io.github.u2894638479.kotlinmcui.test

import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.decorator.*
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.math.*
import io.github.u2894638479.kotlinmcui.modifier.*
import io.github.u2894638479.kotlinmcui.prop.getValue
import io.github.u2894638479.kotlinmcui.prop.setValue

context(ctx: DslContext)
fun TestMultiPointerPage() = Column {
    TextAutoFold { "Drag both sliders independently. Pan the canvas with one contact; pinch and rotate with two.".emit() }
    val first = local { 0.25 }
    val second = local { 0.75 }
    Slider(Modifier.size(240.scaled, 24.scaled), Axis.Horizontal, first, id = "first") {}
    Slider(Modifier.size(240.scaled, 24.scaled), Axis.Horizontal, second, id = "second") {}
    var translation by local { Position(0.px, 0.px) }
    var zoom by local { 1.0 }
    var angle by local { 0.0 }
    PointerCanvas(Modifier.size(240.scaled, 160.scaled), id = "canvas", onGesture = { move, ratio, rotation ->
        translation += move
        zoom = (zoom * ratio).coerceIn(0.1, 10.0)
        angle += rotation
    }) {
        ColorRect(Modifier.size(80.scaled, 50.scaled), Color(60, 160, 240), "content")
            .rotate(angle).scale(zoom).move(translation)
    }.background(Color(30, 30, 40)).scissor()
    TextFlatten { "zoom: $zoom; rotation: $angle".emit() }
}
