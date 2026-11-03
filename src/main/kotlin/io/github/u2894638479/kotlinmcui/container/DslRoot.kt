package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootInput
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.DslRootScreenFactory
import io.github.u2894638479.kotlinmcui.backend.DslRootUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.component.FocusSource
import io.github.u2894638479.kotlinmcui.context.checkedScale
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.prop.PropertyFrameClock
import io.github.u2894638479.kotlinmcui.prop.PropertyLifeScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** One captured pointer interaction: the stable target, the old object used only to cancel it, and its screen. */
internal class PointerOwner(
    val identity: DslId,
    val component: DslComponent,
    val screen: DslScreen,
    val button: MouseButton,
)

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
        onFocusChanged = { focus, source -> rootComponent.globalFocusChanged(focus, source) },
        onHoverChanged = { hovered -> rootComponent.globalHoverChanged(hovered) },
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
        try {
            block()
        } finally {
            propertyClock.endRootFrame()
            rendering = false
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
     * claims the closed transition once under [lifecycleLock], but cleanup runs on the caller's thread
     * and does not wait for a frame. Calling it twice is fine.
     */
    fun close() {
        val screens: List<DslDataStore>
        val pointers: List<PointerOwner>
        synchronized(lifecycleLock) {
            if(closed) return
            closed = true
            screens = createdScreens.toList()
            createdScreens.clear()
            mountedScreens.clear()
            rootChildGroup = null
            pointers = takeAllPointers()
        }
        val failures = CleanupFailures()
        // Before any screen state is disposed: pointerCancel may still read the state it clears.
        failures.run { cancelOwners(pointers) }
        screens.forEach { screen -> failures.run { screen.dslScreen.closeFromRoot() } }
        val sessionEntries = sessionPropertyMap.values.toList()
        sessionPropertyMap.clear()
        sessionEntries.forEach { property -> failures.run { property.onClear() } }
        failures.run { sessionScope.cancel() }
        failures.throwIfAny()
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

    /**
     * The component that owns each mouse button's current press, once that component decided to
     * consume it. One slot per button: a press belongs to exactly one component, and buttons are
     * independent.
     */
    private val pointerOwners = arrayOfNulls<PointerOwner>(MouseButton.entries.size)

    /**
     * Record that [owner] consumed the press of [mouseButton] and keeps the interaction until the
     * matching release (or an explicit cancel).
     *
     * Controls call this only after they have actually decided to take the press. A press nobody
     * consumed leaves no owner, so ordinary clicks stay press-only events.
     *
     * [owner] must be the component instance in this root's tree (the decorative wrappers' `instance`).
     * A different root, or a component that has no store, fails loudly: that is a programming error,
     * not a gesture. A call from a closed or currently unmounted screen is ignored, because there is
     * no live tree the release could be routed through.
     */
    fun capturePointer(mouseButton: MouseButton, owner: DslComponent) {
        checkOpen("capturing a pointer interaction")
        val store = requireNotNull(owner.dataStore) {
            "capturePointer needs a component mounted in this root, but ${owner::class.simpleName} has no data store"
        }
        require(store.root === this) {
            "capturePointer needs a component of this root; the component belongs to another root"
        }
        val screen = store.dslScreen
        val identity = owner.identity
        val replaced = synchronized(lifecycleLock) {
            if(closed || screen.isClosed || !mountedScreens.contains(screen)) return
            val index = mouseButton.ordinal
            pointerOwners[index].also {
                pointerOwners[index] = PointerOwner(identity, owner, screen, mouseButton)
            }
        }
        replaced?.let { cancelOwner(it) }
    }

    /**
     * Cancel every captured interaction, without activating anything, changing a value or playing a
     * sound.
     *
     * The core does not receive native focus-loss events; a backend must call this from its existing
     * window/screen focus hook, and when it stops rendering a screen that is still open. It is also
     * the final cleanup door: calling it after [close] is a no-op.
     */
    fun cancelPointers() {
        cancelOwners(takeAllPointers())
    }

    /** End one button's captured interaction, used before dispatching a new press of that button. */
    internal fun cancelPointer(mouseButton: MouseButton) {
        val owner = synchronized(lifecycleLock) {
            pointerOwners[mouseButton.ordinal].also { pointerOwners[mouseButton.ordinal] = null }
        }
        owner?.let { cancelOwner(it) }
    }

    /**
     * Cancel only the interactions owned by [screen], before its state is disposed.
     *
     * Every matching slot is detached first and every callback runs even when an earlier one throws,
     * so one broken cleanup cannot leave another screen's gesture attached.
     */
    internal fun cancelPointers(screen: DslScreen) {
        val owners = synchronized(lifecycleLock) {
            pointerOwners.indices.mapNotNull { index ->
                val owner = pointerOwners[index] ?: return@mapNotNull null
                if(owner.screen !== screen) null else {
                    pointerOwners[index] = null
                    owner
                }
            }
        }
        cancelOwners(owners)
    }

    /** Remove the release target before it is delivered, so one release can never be delivered twice. */
    internal fun takePointer(mouseButton: MouseButton): PointerOwner? = synchronized(lifecycleLock) {
        pointerOwners[mouseButton.ordinal].also { pointerOwners[mouseButton.ordinal] = null }
    }

    /**
     * Cancel this screen's owners whose identity is no longer in its freshly built tree.
     *
     * A screen calls this after a successful build and before it renders: a removed or virtualized
     * owner is told to cancel while its screen state still exists, and a failed build - which leaves
     * the previous complete tree in place - never reaches this sweep. Only materialized children count:
     * an item that was never built cannot keep a gesture alive. Same-id reuse across frames is the same
     * logical owner by contract, so a present identity is not canceled.
     */
    internal fun reconcilePointers(screen: DslScreen) {
        if(synchronized(lifecycleLock) { pointerOwners.none { it?.screen === screen } }) return
        val identities = HashSet<DslId>()
        screen.testHit { component -> identities.add(component.identity); null }
        val missing = synchronized(lifecycleLock) {
            pointerOwners.indices.mapNotNull { index ->
                val owner = pointerOwners[index] ?: return@mapNotNull null
                if(owner.screen !== screen || owner.identity in identities) null else {
                    pointerOwners[index] = null
                    owner
                }
            }
        }
        cancelOwners(missing)
    }

    private fun takeAllPointers(): List<PointerOwner> = synchronized(lifecycleLock) {
        val owners = pointerOwners.filterNotNull()
        pointerOwners.fill(null)
        owners
    }

    private fun cancelOwner(owner: PointerOwner) {
        owner.component.pointerCancel(owner.button)
    }

    private fun cancelOwners(owners: List<PointerOwner>) {
        val failures = CleanupFailures()
        owners.forEach { owner -> failures.run { cancelOwner(owner) } }
        failures.throwIfAny()
    }

    /** How many stores this root still owns; exposed internally so lifecycle tests need no reflection. */
    internal val ownedScreenCount: Int get() = synchronized(lifecycleLock) { createdScreens.size }

    private var rootChildGroup: DslChild.Group? = null
    private fun childGroup(): DslChild.Group = rootChildGroup ?: DslChild.Group {
        error("DslRoot.children rows are mount handles: unmount the current screen instead of replacing it")
    }.also { rootChildGroup = it }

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
                group.collectAll(screens)
                screens.forEach {
                    mountedScreens += it
                    it.dataStore.markMounted()
                }
            }

            override fun remove(child: DslChild) {
                checkOpen("unmounting a screen")
                val group = childGroup()
                val screen = child.currentComponent() as? DslScreen
                    ?: error("DslRoot.children only contains screen mount handles")
                group.remove(child)
                mountedScreens.remove(screen)
                // Hiding a screen ends the gestures it owns; cancel while its state is still alive.
                cancelPointers(screen)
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
        val child = group.collect(screen)
        mountedScreens += screen
        screen.dataStore.markMounted()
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
        state.setFocus(id, source)
    }
}
