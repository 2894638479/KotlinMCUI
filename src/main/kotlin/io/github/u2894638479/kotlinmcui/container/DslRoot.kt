package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.container.DslChild.Companion.collectPrepared
import io.github.u2894638479.kotlinmcui.backend.DslRootInput
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.DslRootScreenFactory
import io.github.u2894638479.kotlinmcui.backend.DslRootUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.context.checkedScale
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.math.Position
import java.nio.file.Path
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.transformedMaxBound
import io.github.u2894638479.kotlinmcui.prop.PropertyFrameClock
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * One root: the state, the viewport and the children that belong to it.
 *
 * The backend builds it and keeps it; nothing in the runtime hands roots out. A root is self-sufficient:
 * it takes the four platform pieces it draws with, owns its own state and its viewport, and never looks
 * anything up globally.
 *
 * It does not render itself. Each frame the owner writes [rect] and [scale] and then, inside the render context its
 * platform gives it, calls `component.render()` - those two calls together are "one frame of this
 * root", and the order between them is the contract because the render pass copies [rect] onto every
 * mounted screen.
 */
class DslRoot(
    /** Pointer and keyboard state, and the preedit area the platform should show. */
    val input: DslRootInput,
    /** Drawing, or `null` for a root that draws nothing - in which case there is not even a font. */
    val renderer: DslRootRenderer<*>?,
    /** Creates the screens mounted on this root, or `null` when this root cannot hold screens. */
    val screenFactory: DslRootScreenFactory<*>?,
    /** The per-output helpers: clipboard, narration, sounds, capture, quit. */
    val rootUtils: DslRootUtils,
) {
    private val rootComponent = DslRootComponent(this)

    /**
     * Coroutines started here are cancelled when this root closes.
     *
     * One scope per root, on the root's own thread: it is the session's lifetime, which is the lifetime
     * of the root. A concurrent coroutine that reads or writes the tree uses this scope, so it cannot
     * outlive the tree it touches.
     */
    val sessionScope: CoroutineScope = CoroutineScope(SupervisorJob() + rootUtils.sessionDispatcher)

    /**
     * Run [block] on this root's thread, inline when the caller is already on it.
     *
     * [sessionScope] is what makes it end with the root: a block queued after `close()` never runs.
     * Across threads the only ordering is the dispatcher's queue, so it is not a way to sequence work
     * against the frame loop.
     */
    fun post(block: () -> Unit) {
        if(rootUtils.isOnSessionThread) {
            if(!closed) block()
        } else {
            sessionScope.launch { if(!closed) block() }
        }
    }

    /**
     * The root's own state.
     *
     * Its callbacks are wired here, not by the caller: the root knows its component, so nobody outside
     * has to break the cycle between the state and the tree it belongs to.
     */
    internal val state: DslRootState = DslRootState(
        onFocusChanged = { focus, source -> routerFocusChanged(focus, source) },
        onHoverChanged = { id, hovered -> broadcast { it.globalHoverChanged(id, hovered) } },
        onNarrate = { text -> rootUtils.narrate(text) },
    )

    /**
     * The component that represents this root in the tree.
     *
     * Stable for the root's whole lifetime: the tree walks it, the focus broadcast enters it and the
     * backend drives it. Rebuilding it would break the `it !== this` checks and the focused identity.
     */
    val component: DslScope get() = rootComponent

    /**
     * Whether the component that currently holds the focus accepts IME input - that is, whether its
     * preedit area is non-`null`.
     *
     * The platform asks the root this question, because it needs to know whether text input belongs
     * to the game or to a field on screen. It lives here rather than on [DslScope] on purpose: that
     * would ask every container the same question and every implementation would have to answer it.
     */
    val preeditUsing: Boolean get() = rootComponent.preeditUsing

    /**
     * This root's viewport.
     *
     * The owner owns it: each frame it sets the rect to the full output size and then renders
     * [component]. The render pass copies this rect onto every mounted screen.
     */
    val rect: MutRect = MutRect()

    /**
     * Frame time for root-lifetime properties, shared by every screen on this root.
     *
     * A `session` animation belongs to the root, so it must advance when another screen renders after
     * the screen that created it is gone. A screen's own frame time would keep the animation frozen on
     * the first screen, which is exactly the lifetime leak this clock avoids.
     */
    internal val propertyClock = PropertyFrameClock()

    private var outputScale = Double.NaN
    private var rendering = false

    /**
     * The root's DSL size scale, inherited by screens until a local `withScale` replaces it.
     *
     * The owner must set a finite positive value on the root's thread before the first build or frame.
     * There is no implicit unit scale. Update it with [rect] before rendering, never during a frame;
     * changing it does not transform coordinates that have already been calculated.
     */
    var scale: Double
        get() {
            check(!outputScale.isNaN()) { "root scale is not initialized: set DslRoot.scale before building or rendering" }
            return outputScale
        }
        set(value) {
            val checked = checkedScale(value)
            check(!rendering) { "root scale cannot change during a frame" }
            outputScale = checked
        }

    internal fun renderFrame(block: () -> Unit) {
        checkOpen("rendering a frame")
        check(!rendering) { "this root is already rendering a frame" }
        scale
        rendering = true
        // One timestamp for the whole root frame: every screen mounted here reads the same instant.
        propertyClock.beginRootFrame()
        var failure: Throwable? = null
        try { block() } catch (error: Throwable) { failure = error; throw error }
        finally {
            propertyClock.endRootFrame()
            rendering = false
            try { drainDeferred() } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup else failure.addSuppressed(cleanup)
            }
        }
    }
    /**
     * Scratch buffers for the triangle swatches of this root's colour pickers.
     *
     * One pair **per root**, not one pair for the process: the arrays are filled and consumed inside a
     * single draw call, and two roots may be rendering on two threads at the same moment. Sharing one
     * pair would let one root's fill land between another's fill and its `renderTriangles` call.
     */
    internal val triangleVertices = MeasureArray(6)
    internal val triangleColors = ColorArray(3)

    /**
     * The session slots of this root: keyed by the bare key, shared by every screen created here.
     *
     * Concurrent for the same reason the process-wide static map is: one process may render several
     * roots on different threads, and every access is a single-key map operation. [close] runs each
     * slot's cleanup and empties the map - that is what "released with the root" means.
     */
    internal val sessionPropertyMap = java.util.concurrent.ConcurrentHashMap<DslId, PropertyLifeScope.TimedProperty<*>>()

    private val lifecycleLock = Any()
    @Volatile private var closed = false
    private val closeFinished = java.util.concurrent.CompletableFuture<Unit>()

    /**
     * Every store this root has created and not yet released, mounted or not.
     *
     * Hiding a screen only removes it from the tree; the root still owns its stable/local state and
     * releases it when the root closes. A screen that closes itself is unregistered when its terminal
     * release finishes, so a long-lived root does not retain every page it has ever shown. All access
     * is under [lifecycleLock]: screens may be constructed on a backend thread and closed from the
     * session thread or by [close].
     */
    private val createdScreens = mutableSetOf<DslDataStore>()

    /** Screens currently in [children]; used to reject a second simultaneous mount. */
    private val mountedScreens = ConcurrentHashMap<DslScreen, Boolean>().keySet(true)

    /** Whether [close] has run. */
    val isClosed: Boolean get() = closed

    /**
     * Close this root: idempotent, and from here on every way of *using* it fails loudly.
     *
     * The order is **close first, then stop your own driving** - the frame loop, the executor, the
     * recorder. This door deliberately does not stop those things: they belong to the backend, which is
     * the only one that knows what it started. What the door guarantees is that a frame arriving after
     * the close fails here, in the right place, instead of drawing into a root nobody is looking at.
     *
     * Captured pointer interactions are canceled before any screen store is released, so their
     * callbacks can still read the state they clear. Every screen store this root still owns is
     * closed, including hidden screens; that release does not call the backend's per-screen
     * navigation callback. Screens that already closed themselves
     * left the ownership set when their release finished, so they are not closed again. The root
     * claims the terminal transition once under the lifecycle lock. Cleanup runs on the session
     * dispatcher; callers on another thread wait without holding that lock. Callback requests defer
     * cleanup until the current routing/build boundary has unwound.
     */
    fun close() {
        val claimed = synchronized(lifecycleLock) {
            if (closed) false else { closed = true; true }
        }
        if (claimed) try { onSessionThread {
            afterRouting {
                try { finishClose(); closeFinished.complete(Unit) }
                catch (failure: Throwable) { closeFinished.completeExceptionally(failure); throw failure }
            }
        } } catch (failure: Throwable) { closeFinished.completeExceptionally(failure); throw failure }
        else if (!rootUtils.isOnSessionThread) {
            try { closeFinished.get() } catch (failure: java.util.concurrent.ExecutionException) { throw failure.cause ?: failure }
        }
    }

    internal fun onSessionThread(block: () -> Unit) {
        if (rootUtils.isOnSessionThread) { block(); return }
        val finished = java.util.concurrent.CountDownLatch(1)
        var failure: Throwable? = null
        rootUtils.sessionDispatcher.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
            try { block() } catch (error: Throwable) { failure = error } finally { finished.countDown() }
        })
        finished.await()
        failure?.let { throw it }
    }

    private fun finishClose() {
        val screens = synchronized(lifecycleLock) {
            createdScreens.toList().also { createdScreens.clear(); mountedScreens.clear() }
        }
        val failures = CleanupFailures()
        var previous = pointerRouter.tree(includeClosedScreens = true)
        // Cancel callbacks may close a screen before its composition has ended.
        failures.run {
            previous = previous.snapshot(pointerRouter.activeTargets() + listOfNotNull(state.focused, compositionTarget))
        }
        withPreviousInput(previous) {
            failures.run { pointerRouter.remove(null, previous) }
            failures.run { endComposition(previous) }
            failures.run { state.setFocus(null) }
            screens.forEach { screen -> failures.run { screen.dslScreen.closeFromRoot() } }
            rootChildGroup = null
            invalidateInputPaths()
            val sessionEntries = sessionPropertyMap.values.toList()
            sessionPropertyMap.clear()
            sessionEntries.forEach { property -> failures.run { property.onClear() } }
            failures.run { sessionScope.cancel() }
            failures.throwIfAny()
        }
    }

    internal fun checkOpen(what: String) {
        check(!closed) { "this root is closed: ${what} is not available after DslRoot.close()" }
    }

    internal fun registerScreen(store: DslDataStore) {
        synchronized(lifecycleLock) {
            check(!closed) { "this root is closed: creating a screen is not available after DslRoot.close()" }
            createdScreens += store
        }
    }

    /** Forget a screen store whose terminal release has finished, even if that release failed. */
    internal fun unregisterScreen(store: DslDataStore) {
        synchronized(lifecycleLock) { createdScreens -= store }
    }

    internal val pointerRouter = PointerRouter(this)
    internal val inputPaths = HashMap<DslId, List<Int>>()
    internal var routingQuery: InputTree? = null
        private set
    private var routing = false
    private var cleaning = false
    private var building = false
    internal val inputInterrupted get() = closed || deferred.isNotEmpty()
    private val deferred = java.util.ArrayDeque<() -> Unit>()

    internal fun inputTree() = pointerRouter.tree()
    internal fun snapshotInput(): InputTree = inputTree().snapshot(
        pointerRouter.activeTargets() + listOfNotNull(state.focused, compositionTarget),
    )
    internal fun invalidateInputPaths() { inputPaths.clear() }
    internal fun broadcast(block: (DslComponent) -> Unit) {
        val failures = CleanupFailures()
        inputTree().nodes.forEach { failures.run { block(it.component) } }
        failures.throwIfAny()
    }

    internal fun afterRouting(block: () -> Unit) {
        deferred.addLast(block)
        if (!routing && !rendering && !building && !cleaning) drainDeferred()
    }

    private fun drainDeferred() {
        if (cleaning) return
        cleaning = true
        val failures = CleanupFailures()
        try { while (deferred.isNotEmpty()) failures.run { deferred.removeFirst()() } }
        finally { cleaning = false }
        failures.throwIfAny()
    }

    internal fun <T> buildBoundary(block: () -> T): T {
        check(!routing && !cleaning && !building) { "building cannot reenter an input, build or cleanup callback" }
        building = true
        var failure: Throwable? = null
        try { return block() } catch (error: Throwable) { failure = error; throw error }
        finally {
            building = false
            if (!rendering) try { drainDeferred() } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup else failure.addSuppressed(cleanup)
            }
        }
    }

    internal fun <T> inputBoundary(block: () -> T): T {
        checkOpen("dispatching input")
        check(!routing && !rendering && !building && !cleaning) { "platform input cannot reenter input, build or cleanup callbacks" }
        routing = true
        var failure: Throwable? = null
        try {
            routingQuery = pointerRouter.tree()
            return block()
        } catch (error: Throwable) { failure = error; throw error }
        finally {
            routingQuery = null
            routing = false
            try { drainDeferred() } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup else failure.addSuppressed(cleanup)
            }
        }
    }

    fun dispatchPointer(event: io.github.u2894638479.kotlinmcui.input.PointerEvent): Boolean =
        inputBoundary { pointerRouter.dispatch(event) }

    internal var focusRevision = 0L
        private set
    private var compositionTarget: DslId? = null
    private var focusScreen: DslScreen? = null
    private var previousInput: InputTree? = null

    private fun withPreviousInput(tree: InputTree, block: () -> Unit) {
        val previous = previousInput
        previousInput = tree
        try { block() } finally { previousInput = previous }
    }

    private fun routerFocusChanged(focus: DslId?, source: FocusSource) {
        val failures = CleanupFailures()
        if (compositionTarget != null && compositionTarget != focus) failures.run { endComposition() }
        focusScreen = focus?.let { id -> inputTree()[id]?.component?.dataStore?.dslScreen } ?: focusScreen
        failures.run { broadcast { it.globalFocusChanged(focus, source) } }
        failures.throwIfAny()
    }

    private fun endComposition(tree: InputTree = inputTree()) {
        val target = compositionTarget
        compositionTarget = null
        state.setPreedit(PreeditInfo.empty)
        target?.let { (tree[it] ?: previousInput?.get(it))?.component?.preedit(PreeditInfo.empty) }
    }

    private fun navigationScreen(): DslScreen? = state.focused?.let { id ->
        inputTree()[id]?.component?.dataStore?.dslScreen ?: focusScreen
    } ?: children.firstOrNull { it is DslScreen && !it.isClosed } as? DslScreen

    fun dispatchKeyDown(key: Key, scanCode: Int, modifiers: KeyModifiers): Boolean = inputBoundary {
        val tree = inputTree()
        val focused = state.focused?.let { tree[it] }
        if (focused != null) for (node in focused.path()) {
            if (context(modifiers) { node.component.keyDown(key, scanCode) }) return@inputBoundary true
            if (inputInterrupted || node.component is DslScreen) break
        }
        if (inputInterrupted) return@inputBoundary true
        val screen = navigationScreen() ?: return@inputBoundary false
        val next = when (key) {
            Key.LEFT -> screen.nextFocusable(state.focused, true) { it.viewHorizontal }
            Key.RIGHT -> screen.nextFocusable(state.focused) { it.viewHorizontal }
            Key.UP -> screen.nextFocusable(state.focused, true) { it.viewVertical }
            Key.DOWN -> screen.nextFocusable(state.focused) { it.viewVertical }
            Key.TAB -> screen.nextFocusable(state.focused) { if (modifiers.shift) it.viewSequential.asReversed() else it.viewSequential }
            Key.HOME -> screen.nextFocusable(null) { it.viewSequential }
            Key.END -> screen.nextFocusable(null) { it.viewSequential.asReversed() }
            else -> return@inputBoundary false
        }
        if (state.focused == next?.identity) return@inputBoundary false
        focusScreen = screen
        setFocus(next?.identity, FocusSource.KEYBOARD)
        state.noteKeyboardNarration(next?.narration)
        true
    }

    fun dispatchKeyUp(key: Key, scanCode: Int, modifiers: KeyModifiers): Boolean = inputBoundary {
        val focused = state.focused?.let { inputTree()[it] } ?: return@inputBoundary false
        for (node in focused.path()) {
            if (context(modifiers) { node.component.keyUp(key, scanCode) }) return@inputBoundary true
            if (inputInterrupted || node.component is DslScreen) break
        }
        false
    }

    fun dispatchCharTyped(c: Char): Boolean = inputBoundary {
        val target = state.focused?.let { inputTree()[it]?.component }
        target?.takeIf { it.preeditArea != null }?.charTyped(c) ?: false
    }

    fun dispatchPreedit(info: PreeditInfo) = inputBoundary {
        val tree = inputTree()
        if (compositionTarget == null && !info.isEmpty)
            compositionTarget = state.focused?.takeIf { tree[it]?.component?.preeditArea != null }
        val node = compositionTarget?.let { tree[it] }
        val target = node?.component
        state.setPreedit(info)
        if (info.isEmpty) compositionTarget = null
        target?.preedit(info)
        if (target?.selfRenderPreedit == true) target.preeditArea?.let { area ->
            val mapped = area.transformedMaxBound(node.transform)
            if (mapped.left.raw.isFinite() && mapped.top.raw.isFinite() && mapped.right.raw.isFinite() && mapped.bottom.raw.isFinite())
                input.setPreeditArea(mapped)
        }
    }

    fun dispatchScrollVertical(position: Position, amount: Double): Double = inputBoundary {
        scroll(position, amount, true)
    }
    fun dispatchScrollHorizontal(position: Position, amount: Double): Double = inputBoundary {
        scroll(position, amount, false)
    }
    private fun scroll(position: Position, amount: Double, vertical: Boolean): Double {
        require(position.x.raw.isFinite() && position.y.raw.isFinite() && amount.isFinite())
        val tree = inputTree()
        var remaining = amount
        var pending = tree.hits(position).iterator()
        var consumed = false
        while (pending.hasNext()) {
            val node = pending.next()
            val local = node.local(position) ?: continue
            val previous = remaining
            remaining = context(local) {
                if (vertical) node.component.mouseScrollVertical(remaining) else node.component.mouseScrollHorizontal(remaining)
            }
            if (inputInterrupted || remaining == 0.0) return remaining
            if (!consumed && previous != remaining) {
                consumed = true
                pending = node.path().drop(1).filter { it.admits(position) }.iterator()
            }
        }
        return remaining
    }

    fun dispatchDropFiles(position: Position, files: Array<Path>): Boolean = inputBoundary {
        require(position.x.raw.isFinite() && position.y.raw.isFinite())
        val tree = inputTree()
        for (node in tree.hits(position)) {
            val local = node.local(position) ?: continue
            if (context(local) { node.component.dropFiles(files) } || inputInterrupted) return@inputBoundary true
        }
        false
    }

    private fun reconcileFocus() {
        val focused = state.focused ?: return
        val seen = HashSet<DslId>()
        fun declared(node: DslComponent): Boolean {
            if (!seen.add(node.identity)) return false
            if (node.identity == focused && node.focusable) return true
            return (node.children + node.viewSequential + node.viewHorizontal.flatten() + node.viewVertical.flatten()).any { declared(it) }
        }
        if (children.none { declared(it) }) setFocus(null)
    }

    internal fun detachScreen(screen: DslScreen) {
        val previous = pointerRouter.tree(includeClosedScreens = true)
        withPreviousInput(previous) {
            val failures = CleanupFailures()
            failures.run { pointerRouter.remove(screen, previous) }
            if (focusScreen === screen || state.focused?.let { previous[it]?.component?.dataStore?.dslScreen } === screen) {
                failures.run { endComposition(previous) }
                failures.run { state.setFocus(null) }
                focusScreen = null
            }
            failures.throwIfAny()
        }
    }

    internal fun reconcilePointers(previous: InputTree) {
        val current = inputTree()
        withPreviousInput(previous) {
            val failures = CleanupFailures()
            failures.run { pointerRouter.reconcile(previous, current) }
            if (compositionTarget != null && current[compositionTarget!!] == null) failures.run { endComposition(previous) }
            failures.run { reconcileFocus() }
            failures.throwIfAny()
        }
    }

    /** How many stores this root still owns; exposed internally so lifecycle tests need no reflection. */
    internal val ownedScreenCount: Int get() = synchronized(lifecycleLock) { createdScreens.size }

    private var rootChildGroup: DslChild.Group? = null
    private fun childGroup(): DslChild.Group = rootChildGroup ?: DslChild.Group {
        error("DslRoot.children rows are mount handles: unmount the current screen instead of replacing it")
    }.also { rootChildGroup = it }

    internal val inputChildren get() = childrenView

    private val childrenView: DslChild.Group by lazy {
        val view = object : AbstractList<DslComponent>() {
            private val current get() = rootChildGroup ?: DslChild.Group.empty
            override val size get() = current.size
            override fun get(index: Int) = current[index]
        }
        object : DslChild.Group, List<DslComponent> by view {
            override fun collect(child: DslComponent): DslChild {
                checkOpen("mounting screens")
                return mount(childGroup(), child.asRootScreen())
            }

            override fun collectAll(list: List<DslComponent>) {
                checkOpen("mounting screens")
                val group = childGroup()
                val screens = list.map { it.asRootScreen() }
                val seen = mutableSetOf<DslScreen>()
                screens.forEach { checkMountable(it, seen) }
                screens.forEach { mountedScreens += it }
                afterRouting {
                    group.collectAll(screens)
                    screens.forEach { it.dataStore.markMounted() }
                    invalidateInputPaths()
                }
            }

            override fun remove(child: DslChild) {
                checkOpen("unmounting a screen")
                val group = childGroup()
                val screen = child.currentComponent() as? DslScreen
                    ?: error("DslRoot.children only contains screen mount handles")
                afterRouting {
                    val previous = snapshotInput()
                    group.remove(child)
                    mountedScreens.remove(screen)
                    invalidateInputPaths()
                    withPreviousInput(previous) {
                        val failures = CleanupFailures()
                        failures.run { pointerRouter.remove(screen, previous) }
                        if (compositionTarget?.let { previous[it]?.component?.dataStore?.dslScreen } === screen)
                            failures.run { endComposition(previous) }
                        failures.run { reconcileFocus() }
                        failures.throwIfAny()
                    }
                }
            }
        }
    }

    /**
     * This root's mounted screens, starting empty.
     *
     * The root is a generic tree container: it does not know about entries or their overlay layer.
     * A backend that wants the framework's entry overlays calls
     * [io.github.u2894638479.kotlinmcui.entry.installEntryOverlays] once after creating the root and
     * before mounting ordinary pages. A root with a `null` [screenFactory] can still expose its
     * (empty) children; it just cannot create a screen to mount.
     *
     * A root child is a [DslScreen] belonging to this root. Mounting is only visibility: the same
     * screen may be unmounted, hidden and mounted again while it is open, but it cannot move to another
     * root or appear twice at once. The returned [DslChild] is a mount handle; [DslChild.change] is
     * rejected so it cannot become a way to insert a component that never went through this check.
     *
     * The viewport is not stored here. The owner writes [rect] every frame, and that single write is
     * the truth for the rect - a second write at mounting time would be a second truth.
     */
    val children: DslChild.Group
        get() {
            checkOpen("accessing screens")
            return childrenView
        }

    private fun DslComponent.asRootScreen(): DslScreen =
        this as? DslScreen ?: error("DslRoot.children accepts only DslScreen, was ${this::class.simpleName}")

    private fun checkMountable(screen: DslScreen, seen: MutableSet<DslScreen> = mutableSetOf()) {
        checkOpen("mounting a screen")
        check(screen.dataStore.root === this) {
            "a screen belongs to the root in its DslDataStore and cannot be mounted on another root"
        }
        screen.checkOpen("mounting a screen")
        check(!mountedScreens.contains(screen)) {
            "this screen is already mounted on this root; unmount it before mounting it again"
        }
        check(seen.add(screen)) { "this screen appears twice in one mount list" }
    }

    private fun mount(group: DslChild.Group, screen: DslScreen): DslChild {
        checkMountable(screen)
        val child = DslChild(screen) {
            error("DslRoot.children rows are mount handles: unmount the current screen instead of replacing it")
        }
        mountedScreens += screen
        afterRouting {
            group.collectPrepared(child)
            screen.dataStore.markMounted()
            invalidateInputPaths()
        }
        return child
    }

    /**
     * Move the focus of this root to [id], or clear it with `null`.
     *
     * This is the entry for code that has to put the cursor somewhere as a page opens - the mouse and
     * the keyboard drive the same function internally. [state] stays internal; hover, preedit and
     * frame counters are maintained by the tree's event and render paths.
     *
     * It does not filter by `focusable`: a target that cannot take focus is still recorded, and its
     * `isFocused` stays `false` - "the root knows the focus" and "the component reports it" are two
     * different facts.
     */
    fun setFocus(id: DslId?, source: FocusSource = FocusSource.CODE) {
        checkOpen("setting the focus")
        focusRevision++
        state.setFocus(id, source)
    }
}
