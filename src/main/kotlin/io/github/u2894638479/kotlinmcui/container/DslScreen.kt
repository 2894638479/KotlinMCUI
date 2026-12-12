package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.attachInstance
import io.github.u2894638479.kotlinmcui.component.relativeTransform
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.background
import io.github.u2894638479.kotlinmcui.dsl.decorator.outline
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.ui.Overlay
import io.github.u2894638479.kotlinmcui.dsl.ui.TextFlatten
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.align.OverlayAlign
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.transformedMaxBound
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.padding

/**
 * The top-level screen component that orchestrates the build-layout-render cycle.
 */
class DslScreen private constructor(
    override val dataStore: DslDataStore,
    internal val dslFunction: DslFunction,
    private val delegate: DslScope
) : DslScope by delegate {
    internal constructor(dataStore: DslDataStore, dslFunction: DslFunction) : this(
        dataStore, dslFunction,
        with(DslContext(dataStore)) {
            withScale(0.0) {
                DslScopeImpl(DslId(dataStore), Modifier, this, {})
            }
        },
    )

    private var closed = false

    /** Whether this screen has reached the end of its lifetime. */
    val isClosed: Boolean get() = closed

    /** Ask the host to close this screen. The host may decline and keep the screen alive. */
    fun requestClose() {
        checkOpen()
        dataStore.root.checkOpen("requesting a screen close")
        dataStore.onCloseRequest(this)
    }

    /** End this unmounted screen on its root's thread, outside a frame. */
    fun close() {
        close(null)?.let { throw it }
    }

    internal fun close(primary: Throwable?): Throwable? {
        checkOpen()
        check(!dataStore.root.isMounted(this)) {
            "screen '${dataStore.title}' is still mounted: request its closure or unmount it before closing"
        }
        closed = true
        return dataStore.dispose(primary)
    }

    internal fun checkOpen() = check(!closed) { "screen '${dataStore.title}' is closed" }

    init { instance = this }

    private var overlays = DslChild.Group()
    override var children = DslChild.Group()
    internal var frameFailed = false
        private set

    override fun build() {
        dataStore.root.checkOpen("building a screen")
        checkOpen()
        val locals = dataStore.localLifeScope
        locals.beginAttempt()
        try {
            buildTree()
        } catch(failure: Throwable) {
            discardFailedTree()
            throw (locals.clearAfterAttempt(failure) ?: failure)
        }
        locals.completeBuild()
    }

    internal fun discardFailedTree() {
        frameFailed = true
        children = DslChild.Group.empty
        overlays = DslChild.Group.empty
    }

    private fun buildTree() {
        children = DslChild.Group()
        overlays = DslChild.Group()
        val ctx = DslContext(dataStore)
        context(ctx) {
            ctx.withScale(dataStore.scale) {
                ctx.withIdentity(identity) {
                    val initialOverlays = buildMainTree()
                    buildOverlayTree(initialOverlays)
                    buildTooltips()
                }
            }
        }
    }

    /**
     * First phase: execute the DSL function, attach instances, run build and
     * layout on all children. Returns overlays created during this phase.
     */
    context(ctx: DslContext)
    private fun buildMainTree(): DslChild.Group {
        val batch = DslChild.Group()
        ctx.withOverlays(batch) {
            ctx.withChildren(children) {
                dslFunction()
                children.forEach {
                    it.attachInstance()
                    it.build()
                }
            }
            layoutHorizontal()
            layoutVertical()
        }
        return batch
    }

    /**
     * Second phase: iteratively build and layout overlay components. Overlay
     * builds can create more overlays, so this loops until no new overlays
     * are produced.
     */
    context(ctx: DslContext)
    private fun buildOverlayTree(initial: DslChild.Group) {
        overlays.collectAll(initial)
        var batch = initial
        while (batch.isNotEmpty()) {
            val next = DslChild.Group()
            ctx.withOverlays(next) {
                batch.forEach {
                    it.attachInstance()
                    it.build()
                    it.layoutHorizontal()
                    it.layoutVertical()
                }
            }
            overlays.collectAll(next)
            batch = next
        }
    }

    /**
     * Third phase: build tooltip-layer components (IME preedit box and
     * hover/focus tooltip). These are rendered on top of everything else.
     */
    context(ctx: DslContext)
    private fun buildTooltips() {
        children = DslChild.Group().also { it.collectAll(overlays + children) }
        val tooltips = DslChild.Group()
        ctx.withOverlays(tooltips) {
            ImeBox()
            Tooltip()
        }
        tooltips.forEach {
            it.attachInstance()
            it.build()
            it.layoutHorizontal()
            it.layoutVertical()
        }
        children = DslChild.Group().apply { collectAll(tooltips + children) }
    }

    context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
    override fun <RP> render() {
        dataStore.root.checkOpen("rendering a screen")
        renderFrame()
    }

    /** Called after either the screen or its root has admitted the frame. */
    context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
    internal fun <RP> renderFrame() {
        checkOpen()
        dataStore.frame { buildFinish ->
            buildTree()
            buildFinish()
            delegate.render()
        }
        frameFailed = false
    }

    /**
     * Render the default IME preedit preview box in the overlay layer,
     * positioned at the focused component's preedit cursor.
     *
     * Both the focused identity and the preedit come from the tree this screen is mounted on. A screen
     * that was never mounted has no root state and draws no box - every rendering path mounts first.
     */
    context(ctx: DslContext)
    private fun ImeBox() {
        val state = dataStore.rootState ?: return
        // No composition in progress is the common case; return before any tree walk so a frame without
        // IME input does not pay for one.
        if (state.preedit.isEmpty) return
        val component = testHit { it.takeIf { it.identity == state.focused } } ?: return
        val rect = component.preeditArea?.transformedMaxBound(component.relativeTransform(this) ?: return) ?: return
        if (component.selfRenderPreedit) return
        Overlay(Modifier, OverlayAlign.AutoToRect(rect, this.rect)) {
            Box {
                TextFlatten(Modifier.padding(3.scaled)) { state.preedit.toString().emit(color = Color.BLACK) }
            }.background(Color.WHITE).outline(color = Color.GREEN).change {
                object : DslComponent by it {
                    context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
                    override fun <RP> render() {
                        it.render()
                        this@DslScreen.dataStore.root.input.setPreeditArea(instance.rect)
                    }
                }
            }
        }
    }

    /**
     * Render a tooltip near the hovered or focused component. If a component
     * is focused but not hovered, the tooltip anchors to the component's rect.
     * Otherwise it anchors to the mouse position.
     *
     * The focus is the one of the tree this screen is mounted on; a screen that was never mounted has
     * no root state, so it can only anchor to the pointer.
     */
    context(ctx: DslContext)
    private fun Tooltip() {
        val hovered = testHit(this@DslScreen.dataStore.root.input.mouse) { it.tooltip }
        val focusedId = dataStore.rootState?.focused
        val focused = if (focusedId == null) null else testHit { it.takeIf { it.identity == focusedId } }
        val func = hovered ?: focused?.tooltip ?: return
        val focusedRect = if (focusedId != null && hovered == null) run {
            focused?.rect?.transformedMaxBound(focused.relativeTransform(this) ?: return@run null)
        } else null
        val outline: Rect = rect
        val align = focusedRect?.let { OverlayAlign.AutoToRect(it, outline) }
            ?: OverlayAlign.AutoToPoint(this@DslScreen.dataStore.root.input.mouse, outline)
        Overlay(Modifier, align) { func() }
    }
}
