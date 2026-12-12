package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope.TimedProperty
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Central data store for a screen instance.
 *
 * Holds the platform's utils and the root it is mounted on, frame timing, and four [PropertyLifeScope]
 * instances, one per boundary. Their lifetimes only ever grow:
 *
 * - [localLifeScope]: per frame. A completed build clears entries it did not read.
 * - [stableLifeScope]: one **screen** - survives frames in which the declaring code did not run,
 *   released by [DslScreen.close]
 * - [sessionLifeScope]: one **root** - shared by every screen mounted there, cleaned and emptied by
 *   `root.close()`; this is the scope for state that one screen sets and another reads
 * - [staticLifeScope]: the **process** - never released
 *
 * Global UI state (focus, hover, narration, IME) belongs to the root this screen is mounted on and is
 * reached through [rootState] rather than held here.
 *
 * Also provides a [debugOverlay] with performance metrics that report this screen's own focus/hover
 * state.
 */
class DslDataStore(
    /** The platform helpers this screen's root runs on: process-level queries and commands. */
    val utils: DslPlatformUtils,
    /** The root this screen belongs to. Drawing, input, screens and per-output helpers all come from it. */
    val root: DslRoot,
    val title:String,
    /** The host decides whether to end the requesting screen. */
    internal val onCloseRequest: (DslScreen) -> Unit,
    dslFunction: DslFunction
): DslScaleContext {
    /**
     * The renderer of this screen's root, or `null` when the root draws nothing.
     *
     * Components that cannot exist without drawing (text, images) call [requireRenderer] instead, so
     * a renderer-less root fails where the impossible thing is asked for rather than drawing blank.
     */
    val renderer get() = root.renderer

    /** The renderer, or a loud failure: something that has to draw is attached to a root that cannot. */
    fun requireRenderer(): DslRootRenderer<*> =
        root.renderer ?: error("this screen's root has no renderer: text and images cannot be drawn on it")

    override val scale get() = root.renderer?.guiScale ?: 1.0

    var frameBeginNano = 0L
        private set

    var frameIndex = ULong.MAX_VALUE
        private set



    /**
     * The owning root's tree state. Mounting sets it, and hiding the screen retains it.
     * Before the first mount it is `null`, and a component's focus and hover queries require it.
     */
    internal var rootState: DslRootState? = null

    companion object {
        /**
         * The process-wide `static` slots: one map shared by every root and screen.
         *
         * A **concurrent** map, not a locked one: a process can render several roots
         * on different threads, and `static` slots are touched on every frame - a lock would serialise
         * all roots on the hottest path for no gain. Every operation below is a single-key map operation
         * (`get`, `put`, `remove`, `keys`), which is exactly the shape `ConcurrentHashMap` makes safe.
         *
         * Its keys are **bare ids**: unlike the per-screen scopes, the declaration site is not part of
         * the key, so two declaration sites using one id share a slot. See `stable()` on
         * `PropertyLifeScope` for the contract that follows ("same id, same type, per process").
         */
        internal val staticPropertyMap: ConcurrentHashMap<DslId, TimedProperty<*>> = ConcurrentHashMap()

        /**
         * The ids that hold a `static` slot right now, for the debug overlay.
         *
         * Internal on purpose: the overlay is a development tool, and `staticProps` is a count that
         * cannot answer "what is in there". Nothing outside the module needs this list.
         */
        internal val staticIds: Set<DslId> get() = staticPropertyMap.keys.toSet()
    }

    val stableLifeScope = PropertyLifeScope(this)
    /** The only life scope whose entries are cleared one by one, so each of its entries owns a scope. */
    val localLifeScope = PropertyLifeScope(this, scopePerEntry = true)
    /**
     * The process-wide scope: **kept for cross-root sharing and cross-mod contracts, not for UI state**.
     *
     * Its keys are bare ids, so any mod can address a slot by name - and that is also why nothing here is
     * ever released.
     *
     * - **Do not** put screen-local UI state here; that is [stableLifeScope] (screen) or [localLifeScope]
     *   (frame).
     * - **Do not** build keys dynamically: nothing is released, so every distinct key grows the map for
     *   the life of the process.
     * - **Do not** use it as per-connection state; that is [sessionLifeScope], which is bounded by a root.
     *
     * **Contract**: one id, one type, for the whole process. A static key does not carry the declaration
     * site, so two sites sharing an id share the slot, and reading it as the wrong type throws a
     * `ClassCastException`.
     */
    val staticLifeScope = PropertyLifeScope(this,true,staticPropertyMap)
    /** The root-bounded scope: shared by every screen on this root, released by `root.close()`. */
    val sessionLifeScope = PropertyLifeScope(this, false, root.sessionPropertyMap, isSession = true)

    /**
     * Run a frame. The `buildFinish` callback passed to [action] marks declaration and layout as
     * complete. If [action] throws before that point, clear only the local identities it introduced.
     */
    fun frame(action:(() -> Unit) -> Unit) {
        var failure: Throwable? = null
        try {
            frameBeginNano = System.nanoTime()
            frameIndex++
            localLifeScope.beginAttempt()
            action {
                localLifeScope.completeBuild()
                debugOverlay.dslRenderTimeMs = (System.nanoTime() - frameBeginNano) / 1e6
            }
        } catch(frameFailure: Throwable) {
            dslScreen.discardFailedTree()
            failure = frameFailure
        }
        val cleanupFailure = localLifeScope.clearAfterAttempt(failure)
        debugOverlay.frameRenderTimeMs = (System.nanoTime() - frameBeginNano) / 1e6
        debugOverlay.backendRenderTimeMs = debugOverlay.frameRenderTimeMs - debugOverlay.dslRenderTimeMs
        if(cleanupFailure != null) {
            if(failure == null) dslScreen.discardFailedTree()
            throw cleanupFailure
        }
    }

    /**
     * Release this screen's per-screen state, running the cleanup actions of every
     * remaining [stableLifeScope] and [localLifeScope] entry.
     *
     * The static scope is process-wide and is deliberately left alone.
     */
    internal fun dispose(primary: Throwable?): Throwable? {
        val failure = stableLifeScope.clear(primary)
        return localLifeScope.clear(failure)
    }

    var pauseGame = true

    val dslScreen = DslScreen(this,dslFunction)

    val debugOverlay: DebugMetrics field = object: DebugMetrics {
        override val screenTitle get() = title
        override val guiScale get() = root.renderer?.guiScale ?: 1.0
        override val localProps get() = localLifeScope.size
        override val stableProps get() = stableLifeScope.size
        override val staticProps get() = staticLifeScope.size
        private val frameQueue = mutableListOf<Long>()
        private fun addFrame(timeNano: Long) {
            frameQueue.firstOrNull()?.let {
                if(it == timeNano) return
                frameTimeMs = (timeNano - it) / 1e6
                frameRate = 1e9 / (timeNano - it)
            }
            frameQueue.lastOrNull()?.let {
                frameTimeMsSmooth = (timeNano - it) / 1e6 / frameQueue.size
                frameRateSmooth = 1e9 / (timeNano - it) * frameQueue.size
            }
            frameQueue.add(0,timeNano)
            while(timeNano - frameQueue.last() > 1e9) {
                frameQueue.removeAt(frameQueue.lastIndex)
            }
        }
        override var frameRate = 0.0
            get() = field.also { addFrame(frameBeginNano) }
        override var frameTimeMs = 0.0
        override var frameRateSmooth = 0.0
        override var frameTimeMsSmooth = 0.0
        override var frameRenderTimeMs = 0.0
        override var dslRenderTimeMs = 0.0
        override var backendRenderTimeMs = 0.0
        override val components: Int get() {
            fun DslComponent.components(): Int = 1 + children.sumOf { it.components() }
            return dslScreen.components()
        }
        // The overlay describes this screen's own tree. A screen that was never mounted has no root
        // state yet, so these read as "nothing focused / nothing hovered".
        override val focusedId get() = rootState?.focused
        override val hoveredId get() = rootState?.hovered
        override val mouse get() = root.input.mouse
    }
}
