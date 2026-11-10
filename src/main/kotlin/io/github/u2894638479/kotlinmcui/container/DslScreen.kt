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
 *
 * A screen belongs to the root of its [DslDataStore] for its whole life. Mounting is only visibility:
 * it does not move the screen or dispose it, and the same root may hide and show it again while it is
 * open. Closing is terminal.
 */
class DslScreen private constructor(
    override val dataStore: DslDataStore,
    internal val dslFunction: DslFunction,
    private val delegate: DslScope
) : DslScope by delegate {
    internal constructor(dataStore: DslDataStore, dslFunction: DslFunction) : this(
        dataStore, dslFunction,
        // Screens may be mounted before the output exists; read the root scale when used.
        DslScopeImpl(DslId(dataStore), Modifier, DslContext(dataStore), {}, scaleContext = dataStore),
    )

    private val closeLock = Any()
    @Volatile private var closed = false
    private var cleanupStarted = false
    private val closeFinished = java.util.concurrent.CompletableFuture<Unit>()

    /**
     * Whether this screen has left the open state.
     *
     * A closed screen is terminal: it accepts no build, render, mount or event work. The boolean is
     * the only authority for the transition.
     */
    val isClosed: Boolean get() = closed

    internal fun checkOpen(what: String) {
        check(!closed) {
            "this screen is closed or closing: $what is not available after DslScreen.close()"
        }
    }

    /**
     * Release this screen's properties and hand control back to the backend exactly once.
     *
     * Cleanup runs even when one dispose callback throws; the first failure is rethrown with later ones
     * suppressed. Captured pointer interactions this screen owns are canceled before its state is
     * disposed. A close that races with [DslRoot.close] does not notify the backend twice: whichever
     * call claims the open state decides whether navigation is requested.
     */
    fun close() = close(notifyBackend = true)

    /** Terminal close from the owning root: release state without a per-screen navigation callback. */
    internal fun closeFromRoot() {
        synchronized(closeLock) { closed = true }
        finishClaimedClose(notifyBackend = false)
    }

    private fun close(notifyBackend: Boolean) {
        val claimed = synchronized(closeLock) {
            if (closed) false else { closed = true; true }
        }
        if (claimed) dataStore.root.onSessionThread {
            dataStore.root.afterRouting { finishClaimedClose(notifyBackend) }
        } else if (!dataStore.root.rootUtils.isOnSessionThread) {
            try { closeFinished.get() } catch (failure: java.util.concurrent.ExecutionException) { throw failure.cause ?: failure }
        }
    }

    private fun finishClaimedClose(notifyBackend: Boolean) {
        synchronized(closeLock) { if (cleanupStarted) return; cleanupStarted = true }
        try { finishClose(notifyBackend); closeFinished.complete(Unit) }
        catch (failure: Throwable) { closeFinished.completeExceptionally(failure); throw failure }
    }

    private fun finishClose(notifyBackend: Boolean) {
        val failures = CleanupFailures()
        try {
            // Before dispose: a captured control still has its interaction state to clear.
            failures.run { dataStore.root.detachScreen(this) }
            children = DslChild.Group()
            overlays = DslChild.Group()
            dataStore.root.invalidateInputPaths()
            failures.run { dataStore.dispose() }
            if(notifyBackend) failures.run { dataStore.onClose() }
        } finally {
            // Leaving the root's ownership set is part of becoming terminal, not part of success:
            // a throwing dispose or navigation callback must not leave the store retained forever.
            failures.run { dataStore.root.unregisterScreen(dataStore) }
        }
        failures.throwIfAny()
    }

    init { instance = this }

    private var overlays = DslChild.Group()
    override var children = DslChild.Group()

    /**
     * Rebuild the tree into provisional child groups.
     *
     * A failed build restores the groups of the last successfully built tree, so a page that throws
     * mid-body, mid-layout or while materialising an overlay/tooltip keeps answering queries with the
     * previous complete tree. A first failed build leaves the tree empty. Components are rebuilt every
     * frame, so restoring the old groups is enough: the failed candidate never mutated them.
     */
    override fun build() = dataStore.root.buildBoundary { buildCandidate() }

    private fun buildCandidate() {
        checkOpen("building")
        val previousInput = dataStore.root.snapshotInput()
        dataStore.root.invalidateInputPaths()
        val previousChildren = children
        val previousOverlays = overlays
        children = DslChild.Group()
        overlays = DslChild.Group()
        try {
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
            // A page may close its screen (or its root) from inside the DSL. That is terminal: the
            // candidates built after that point must not become the visible tree of a dead owner.
            checkOpen("finishing a build")
            dataStore.root.inputTree().validate()
        } catch(failure: Throwable) {
            children = previousChildren
            overlays = previousOverlays
            dataStore.root.invalidateInputPaths()
            throw failure
        }
        dataStore.root.invalidateInputPaths()
        // The candidate is committed; notification failures cannot restore an ended interaction.
        dataStore.root.reconcilePointers(previousInput)
    }

    /**
     * First phase: execute the DSL function, attach instances, run build and
     * layout on all children. Returns overlays created during this phase.
     */
    context(ctx: DslContext)
    private fun buildMainTree(): DslChild.Group {
        val batch = DslChild.Group()
        ctx.withChildren(children) {
            ctx.withOverlays(batch) {
                dslFunction()
                children.forEach {
                    it.attachInstance()
                    it.build()
                }
            }
        }
        layoutHorizontal()
        layoutVertical()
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

    context(backend: DslRootRenderer<RP>, renderParam: RP)
    override fun <RP> render() {
        checkOpen("rendering")
        dataStore.frame { buildFinish ->
            build()
            buildFinish()
            // The successful build replaced this screen's tree; end gestures whose owner is gone
            // while the screen's properties still exist, before rendering the new tree.

            delegate.render()
        }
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
                    context(backend: DslRootRenderer<RP>, renderParam: RP)
                    override fun <RP> render() {
                        it.render()
                        this@DslScreen.dataStore.root.input.setPreeditArea(instance.rect)
                    }
                }
            }
        }
    }

    /**
     * Render the selected pointer branch's tooltip on its owning screen. Focus supplies a tooltip
     * only when no hover anchor exists, so an opaque branch cannot expose background focus hints.
     */
    context(ctx: DslContext)
    private fun Tooltip() {
        val root = dataStore.root
        val tree = root.inputTree()
        val pointing = root.pointerRouter.tooltipAnchor(tree)
        val hovered = pointing?.first?.path()?.firstOrNull { it.component.tooltip != null }?.component
        val focused = if (pointing == null) dataStore.rootState?.focused?.let { tree[it]?.component } else null
        val target = hovered ?: focused ?: return
        if (target.dataStore?.dslScreen !== this) return
        val func = target.tooltip ?: return
        val align = if (hovered != null) OverlayAlign.AutoToPoint(pointing.second, rect) else {
            val transform = target.relativeTransform(this) ?: return
            OverlayAlign.AutoToRect(target.rect.transformedMaxBound(transform), rect)
        }
        Overlay(Modifier, align) { func() }
    }
}
