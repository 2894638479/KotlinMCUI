package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.prop.PropertyFrameClock
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope.TimedProperty
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.ConcurrentHashMap

/**
 * Central data store for a screen instance.
 *
 * Holds the platform's utils and the root it belongs to, frame timing, and four [PropertyLifeScope]
 * instances, one per boundary. Their lifetimes only ever grow:
 *
 * - [localLifeScope]: one **frame** - a property not read in a successful frame is disposed at its end
 * - [stableLifeScope]: one **screen** - survives frames in which the declaring code did not run,
 *   released by [dispose] when the screen closes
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
    /** The root this screen is mounted on: drawing, input, screens and per-output helpers all come from it. */
    val root: DslRoot,
    val title:String,
    val onClose:()-> Unit,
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

    override val scale get() = root.scale

    var frameBeginNano = 0L
        private set

    /** Per-screen frame time for `local`/`stable` animations; `session` uses the root's clock. */
    internal val propertyClock = PropertyFrameClock()

    /**
     * The screen's place in the root -> screen -> entry job hierarchy.
     *
     * `local` entry scopes and the `stable` shared scope are its children, so closing this screen
     * cancels even a `local` initializer that has not published its entry yet. The screen job itself
     * is a child of the root's session job, so a root close still reaches all of them.
     */
    internal val screenJob: Job = SupervisorJob(root.sessionScope.coroutineContext[Job])

    var frameIndex = ULong.MAX_VALUE
        private set



    @Volatile private var mountedOnce = false

    /**
     * The state of [root], or `null` until this screen has been mounted at least once.
     *
     * The root is fixed at construction, so this is only a derived view of its one owner. Once mounted,
     * hiding the screen does not clear it: a hidden screen still belongs to that root. `null` therefore
     * means "never mounted", and reading focus or hover from a component in that state fails loudly
     * rather than falling back to another tree's state.
     */
    internal val rootState: DslRootState? get() = if(mountedOnce) root.state else null

    internal fun markMounted() {
        mountedOnce = true
    }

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
    /** The root-bounded scope: shared by every screen created for this root, released by `root.close()`. */
    val sessionLifeScope = PropertyLifeScope(this, false, root.sessionPropertyMap, isSession = true)

    /**
     * Run one frame and sweep unused `local` entries only when the whole frame succeeds.
     *
     * A failed build or render means the frame did not reach every old local declaration, so treating
     * the unvisited entries as removed would release state the last complete frame still owns. They
     * stay until a later successful frame visits or drops them, or until the screen/root closes. Entries
     * first created by a failed frame stay under the same bound; nothing here rolls back user effects.
     *
     * [buildFinish] marks the end of the DSL build and records its elapsed time. Rendering may still
     * fail afterwards; that failure keeps the complete new tree and also skips the sweep.
     */
    fun frame(action:(() -> Unit) -> Unit) {
        frameBeginNano = System.nanoTime()
        propertyClock.frameBeginNano = frameBeginNano
        // Session animations share the root timestamp; screen metrics keep their own start time.
        root.propertyClock.beginScreenFrame()
        frameIndex++
        var buildFinished = false
        var primary: Throwable? = null
        try {
            action {
                debugOverlay.dslRenderTimeMs = (System.nanoTime() - frameBeginNano) / 1e6
                buildFinished = true
            }
        } catch(failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            // A build that never reached buildFinish must not report the previous frame's DSL time.
            if(!buildFinished) debugOverlay.dslRenderTimeMs = (System.nanoTime() - frameBeginNano) / 1e6
            var cleanupFailure: Throwable? = null
            if(primary == null) {
                try {
                    localLifeScope.clearOutdated()
                } catch(failure: Throwable) {
                    cleanupFailure = failure
                }
            }
            debugOverlay.frameRenderTimeMs = (System.nanoTime() - frameBeginNano) / 1e6
            debugOverlay.backendRenderTimeMs = debugOverlay.frameRenderTimeMs - debugOverlay.dslRenderTimeMs
            cleanupFailure?.let { failure ->
                val businessFailure = primary
                if(businessFailure == null) throw failure
                if(businessFailure !== failure) businessFailure.addSuppressed(failure)
            }
        }
    }

    /**
     * Release this screen's per-screen state, running the cleanup actions of every remaining
     * [stableLifeScope] and [localLifeScope] entry.
     *
     * Both scopes are drained even when an earlier cleanup throws; the first failure is rethrown with
     * later ones suppressed. The static scope is process-wide and is deliberately left alone.
     */
    fun dispose() {
        val failures = CleanupFailures()
        failures.run { stableLifeScope.clear() }
        failures.run { localLifeScope.clear() }
        // Clear first so user cleanup runs while its scope is still usable, then cancel the boundary.
        // This reaches jobs whose entries were never published (an initializer still running).
        failures.run { screenJob.cancel() }
        failures.throwIfAny()
    }

    var pauseGame = true

    val dslScreen = DslScreen(this,dslFunction)

    val debugOverlay: DebugMetrics field = object: DebugMetrics {
        override val screenTitle get() = title
        override val rootScale get() = root.scale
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

    init {
        root.registerScreen(this)
    }
}
