package io.github.u2894638479.kotlinmcui.text

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.DslComponentImpl
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.Measure.Companion.max
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.align.Aligner
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.width
import io.github.u2894638479.kotlinmcui.modifier.Modifier

open class DslText(
    identity: DslId,
    modifier: Modifier,
    val fontName: String?,
    val font: DslFont<*>,
    val ctx: DslContext,
    val chars:List<List<DslRenderableChar>>,
    val defaultLineHeight: Measure,
    val horizontalAligner: Aligner,
    val verticalAligner: Aligner
) : DslComponent by DslComponentImpl(identity,modifier,ctx) {
    override val narratable get() = true
    override val narration get() = chars.joinToString {
        val arr = IntArray(it.size) { i -> it[i].code }
        String(arr,0,arr.size)
    }
    context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
    override fun <RP> render() {
        val font = backend.getFont(fontName)
        lines().forEach { it.renderChars(font,it.alignedChars(font)) }
    }
    open fun processChars(chars:List<List<DslRenderableChar>>) = chars

    /**
     * Characters after [processChars], cached while the allocated width is unchanged.
     *
     * Width-dependent subclasses (such as auto-folding text) must be re-processed when the rect
     * changes during a frame, so this is not an unconditional per-frame cache. A width-independent
     * subclass pays only a width comparison on repeated reads.
     */
    private var processedWidth: Measure? = null
    private var cachedProcessedChars: List<List<DslRenderableChar>>? = null
    private var cachedContentMinWidth: Measure? = null
    private var cachedContentMinHeight: Measure? = null

    private fun processedForCurrentWidth(): List<List<DslRenderableChar>> {
        val width = instance.rect.width
        if (cachedProcessedChars != null && processedWidth == width) return cachedProcessedChars!!
        return processChars(chars).also {
            cachedProcessedChars = it
            processedWidth = width
            cachedContentMinWidth = null
            cachedContentMinHeight = null
        }
    }

    val processedChars get() = processedForCurrentWidth()

    fun lines(): List<DslTextLine> {
        val rect = instance.rect
        return processedChars.map {
            val rect = MutRect(left = rect.left, right = rect.right)
            DslTextLine(font,rect , it, horizontalAligner,defaultLineHeight)
        }.also { verticalAligner.align(rect.top, rect.bottom,it) }
    }

    override val contentMinHeight get(): Measure {
        // Resolve the width-dependent processing first: it invalidates the derived minimums
        // when the rect changed, even if no other accessor ran in between.
        val processed = processedForCurrentWidth()
        return cachedContentMinHeight ?: max(processed.totalHeight(font, defaultLineHeight),super.contentMinHeight).also {
            cachedContentMinHeight = it
        }
    }

    override val contentMinWidth get(): Measure {
        val processed = processedForCurrentWidth()
        return cachedContentMinWidth ?: max(processed.totalWidth(font),super.contentMinWidth).also {
            cachedContentMinWidth = it
        }
    }
}
