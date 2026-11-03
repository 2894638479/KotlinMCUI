package io.github.u2894638479.kotlinmcui.test

import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.ui.ColorRect
import io.github.u2894638479.kotlinmcui.dsl.ui.Column
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.height
import io.github.u2894638479.kotlinmcui.widget.Presets

/** Dense glyphs interleaved with translucent panels, for ordering and frame-cost measurements. */
context(ctx: DslContext)
fun TestRenderLoadPage() = Column {
    repeat(40) { row ->
        Box(Modifier.height(10.scaled)) {
            Presets.Text { "row $row: abcdefghijklmnopqrstuvwxyz 0123456789 ABCDEFGHIJKLMNOPQRSTUVWXYZ" }
            ColorRect(Modifier,Color(20,60,120,96)) {}
        }
    }
}
