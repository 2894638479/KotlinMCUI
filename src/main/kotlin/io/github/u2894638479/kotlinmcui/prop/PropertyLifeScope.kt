package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.container.CleanupFailures
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.context.DslExecuteContext
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.dsl.identity
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import io.github.u2894638479.kotlinmcui.math.animate.Interpolatable
import io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble
import io.github.u2894638479.kotlinmcui.math.animate.Interpolator
import io.github.u2894638479.kotlinmcui.math.animate.interpolate
import io.github.u2894638479.kotlinmcui.math.animate.toInterpolatable
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A source of frame or process time for animation values.
 *
 * A shared animation must not capture the screen that first created it. It therefore captures this
 * small clock instead: `local`/`stable` use their screen's clock, `session` the root's, and `static`
 * the process monotonic clock.
 */
internal fun interface PropertyClock {
    fun nowNano(): Long
}

internal class PropertyFrameClock : PropertyClock {
    @Volatile
    var frameBeginNano: Long = 0L
        internal set

    /**
     * Non-zero only while the owning root's real render frame is running.
     *
     * A root frame drives several screens; they must all read the one timestamp taken at the root
     * frame's start instead of each screen starting a new frame time. Direct screen frames outside a
     * root frame still advance the clock, which keeps headless/test rendering meaningful.
     */
    private var rootFrames = 0

    internal fun beginRootFrame() {
        frameBeginNano = System.nanoTime()
        rootFrames++
    }

    internal fun endRootFrame() {
        rootFrames--
    }

    /** Start one screen frame, reusing the root frame's time when this screen is inside one. */
    internal fun beginScreenFrame(): Long {
        if(rootFrames == 0) frameBeginNano = System.nanoTime()
        return frameBeginNano
    }

    override fun nowNano() = frameBeginNano
}

/** Process time is independent of any root or frame; a static animation may advance with no UI at all. */
private object ProcessPropertyClock : PropertyClock {
    override fun nowNano() = System.nanoTime()
}

class PropertyLifeScope internal constructor(
    internal val dataStore: DslDataStore,
    internal val isStatic: Boolean = false,
    private val map: MutableMap<DslId, TimedProperty<*>> = Object2ObjectOpenHashMap<DslId, TimedProperty<*>>(),
    /**
     * session: keyed by the bare key, bounded by the root instead of the process, so its entries
     * launch in the root's own session scope.
     */
    internal val isSession: Boolean = false,
    /**
     * Whether every entry owns a scope of its own instead of running in this life scope's one.
     *
     * This is decided by how entries die, not by the life scope's name. `local` is the only one whose
     * entries are cleared **one by one** (the frame's end clears the entries that were not read), so
     * there an entry's coroutines must end with that entry: the entry owns its own scope and cancels
     * it. The other life scopes are released **as a whole**, so their entries run in one scope held by
     * the life cycle (for `session`, by the root), never by an entry.
     */
    internal val scopePerEntry: Boolean = false,
) {
    companion object {
        /**
         * One process scope for `static` entries. It deliberately has no parent root and no UI
         * dispatcher: process state must not inherit the lifetime or thread of the first screen that
         * happened to create it.
         */
        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /**
         * The initializer currently running on this thread, per storage map.
         *
         * The guard is keyed by **map identity plus key**, not by the view: `session`/`static` views
         * share one map, so a recursive access through another view is the same slot and must be
         * rejected; two roots (or the process vs. a root) have different maps, so the same bare key
         * there is independent and must not conflict. The entry exists only while the initializer
         * runs and the whole ThreadLocal is removed with its last entry, so it cannot pin a screen or
         * a map to a worker thread.
         */
        private class Initialization(val owner: Any, val key: DslId)
        private val initializing = ThreadLocal.withInitial { mutableListOf<Initialization>() }
    }

    internal val size get() = map.size

    private val declaredSites = Object2ObjectOpenHashMap<Any, Any>()

    /**
     * The one scope a together-released life cycle's entries launch in, `null` until one is needed.
     *
     * This field is why such an entry never holds a scope itself: the scope belongs to the life cycle
     * and [clear] cancels it. `session` does not use it - its lifetime already has an owner, the root,
     * whose session scope `root.close()` cancels.
     */
    private var sharedScope: CoroutineScope? = null

    /**
     * Keys this scope saw declared by **two different declaration sites** in the same screen.
     *
     * A site repeating its own key is normal (a page declares it every frame); two sites reusing one
     * key is the mistake this records. The value type is not part of the key either, so the two sites
     * end up sharing one slot and the second reads the first one's value.
     */
    internal val reusedKeys = mutableListOf<ReusedKey>()

    /** One recorded reuse: the key and the two declaration sites that claimed it. */
    internal data class ReusedKey(val key: DslId, val firstSite: Any, val laterSite: Any)

    internal open class TimedProperty<T>(
        /**
         * A single reference read/write is visible across roots and threads.
         *
         * This makes publishing and replacing the value safe; it does not make a mutable value's
         * compound updates atomic. Those remain the user's responsibility.
         */
        @Volatile private var _value:T,
        var frameStamp: ULong = 0uL,
    ) : StableRW<T> {
        /**
         * The scope this entry's initialiser started its coroutines in, or `null` when it owns none.
         *
         * **Invariant: a non-null scope means this entry owns it, so [onClear] cancels it.** Only an
         * entry of a per-entry life cycle (`local`, see [PropertyLifeScope.scopePerEntry]) owns one,
         * because only there is an entry cleared on its own and must take its coroutines with it. An
         * entry of a together-released life cycle launches in the scope that life cycle holds (which
         * its whole release cancels), so this stays `null` and [onClear] is a no-op.
         */
        internal var scope: CoroutineScope? = null

        private val released = AtomicBoolean(false)

        override fun getValue() = _value
        override fun setValue(value: T) { this._value = value }

        /**
         * Release this entry exactly once. A close that races a cached replacement therefore cannot run
         * the same cleanup callback twice; later calls are no-ops.
         */
        fun onClear() {
            if(!released.compareAndSet(false,true)) return
            release()
        }

        protected open fun release() { scope?.cancel(); scope = null }

        /**
         * Discard an entry that was created but never published (its initialiser failed, or its owner
         * closed while it ran). The entry's own coroutines are cancelled, but the user cleanup hook is
         * not run: this is not a committed declaration.
         */
        internal fun discardUnpublished() {
            if(!released.compareAndSet(false,true)) return
            scope?.cancel(); scope = null
        }
    }

    /**
     * Storage key of one declaration site.
     *
     * The declaring lambda's class is part of the key in the per-screen scopes, so two
     * different call sites that pass the same explicit [key] — possibly with different
     * value types — get separate slots instead of silently sharing (and corrupting) one.
     * Static keys stay the bare key: that scope is process global and is meant to be
     * reachable across mods by key alone.
     */
    context(_: DslIdContext)
    private fun getKey(key: Any?, site: Any) = when {
        // The bare key is what makes a static slot reachable across mods - and a session slot
        // reachable from another screen on the same root.
        isStatic || isSession -> DslId(key ?: site)
        // Without an explicit key the declaring site alone already is the key, and this
        // is the per-frame path: do not grow the identity chain for nothing.
        key == null -> identity + site
        else -> identity + key + site
    }

    /**
     * Record a key claimed by more than one declaration site in this screen.
     *
     * Static scopes are skipped on purpose: their key *is* the bare id (that is how they stay reachable
     * across mods), so "two sites, one key" is their documented usage, not a mistake. With no explicit
     * key the site itself is the slot, so there is nothing to compare.
     */
    private fun noteDeclaration(userKey: Any?, site: Any) {
        if(isStatic || isSession || userKey == null) return
        // Keyed by the raw key: no DslId is built on the normal path.
        val first = declaredSites[userKey]
        if(first == null) {
            declaredSites[userKey] = site
            return
        }
        if(first === site) return
        // Only the recorded path builds the DslId: it is the rare one.
        val key = DslId(userKey)
        if(reusedKeys.none { it.key == key && it.laterSite === site }) {
            reusedKeys += ReusedKey(key, first, site)
            dslLogger.warn(
                "the property key '$key' is declared by two different sites in one screen. The key of " +
                    "`local`/`stable` is only a sub-key of its declaration site and is never shared across " +
                    "sites; to share by name use `session(\"…\")` (per root) or `static(\"…\")` (per process).",
            )
        }
    }

    /**
     * This erased cast is safe **only where the declaration site is part of the key** - the per-screen
     * scopes. A static key is the bare id (that is what makes it reachable across mods), so two
     * declaration sites that use the same id with different value types share one slot, and reading it
     * as the wrong type throws ClassCastException. The contract is therefore per scope:
     * **inside one process, the same id must always carry the same type**.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T> TimedProperty<*>.stable(): StableRW<T> = this as StableRW<T>

    private class Animator<T: Interpolatable<T>> (
        beginValue: T,
        private val durationNano: Long,
        private val interpolator: Interpolator,
        private val clock: PropertyClock,
        /** Shared animators are read/written by several roots; local/stable stay on one screen. */
        private val shared: Boolean,
    ): StableRW<T> {
        var beginValue = beginValue
            private set
        private var beginTimeNano = 0L
        var targetValue = beginValue
            private set

        private var lastResult = beginValue
        private var lastResultNano = 0L

        /**
         * Run one coherent operation over the animator's several mutable fields.
         *
         * A `static`/`session` animator is process/root state that another screen may touch while
         * this one reads. Locking that one animator keeps its fields consistent without serialising
         * local/stable animation or every root. This is not a lock over user values.
         */
        private inline fun <R> coherent(block: () -> R): R =
            if(shared) synchronized(this, block) else block()

        fun setWithTime(value:T,timeNano: Long) = coherent {
            if(targetValue == value) return@coherent
            // Read the current (possibly interpolated) value first, then drop the
            // frame memo: a later read in the same frame must see the new segment,
            // not the result that was cached before the target changed.
            beginValue = getValue()
            targetValue = value
            beginTimeNano = timeNano
            lastResultNano = Long.MIN_VALUE
        }

        override fun getValue():T = coherent {
            val frameTimeNano = clock.nowNano()
            if(frameTimeNano == lastResultNano) return@coherent lastResult
            when {
                // A zero-length animation must land on its target immediately;
                // interpolating would divide by zero and yield NaN.
                durationNano <= 0L -> targetValue
                frameTimeNano >= beginTimeNano + durationNano -> targetValue
                frameTimeNano < beginTimeNano -> beginValue
                else -> interpolator.interpolate(beginValue,targetValue,(frameTimeNano - beginTimeNano)/durationNano.toDouble())
            }.also {
                lastResult = it
                lastResultNano = frameTimeNano
            }
        }
        override fun setValue(value: T) = setWithTime(value, clock.nowNano())
    }

    private class CachedProperty<K,V>(val key: K,value:V,frameStamp: ULong = 0uL): TimedProperty<V>(value,frameStamp)
    /**
     * Give this entry the current frame stamp, which is what keeps it alive for the frame.
     *
     * The refresh is a primitive of its own because not every access path inserts: cached keeps its
     * entry when the cache key is unchanged. Every path that inserts goes through [entry], and every path
     * that only touches an existing entry goes through this - there is no third way to write the stamp.
     */
    private fun <T : TimedProperty<*>> T.refreshed(): T {
        frameStamp = dataStore.frameIndex
        return this
    }

    /** One freshly created entry plus the only cleanup it needs if it cannot be published. */
    private class ScopedEntry<T : TimedProperty<*>>(
        val entry: T,
        private val onDiscard: () -> Unit,
    ) {
        fun discard() = onDiscard()
    }

    /** The scope claim of one entry, kept only while its initialiser runs or until it is published. */
    private class EntryScope(
        val scope: CoroutineScope,
        val owned: Boolean,
        val freshShared: Boolean,
    ) {
        fun discard(owner: PropertyLifeScope) {
            if(owned) {
                // A local entry's scope belongs to that entry alone, so an unpublished one is always
                // cancelled; published siblings have their own scopes.
                scope.cancel()
            } else if(freshShared && owner.sharedScope === scope) {
                // A failed first stable initialiser may have published a nested sibling into this
                // fresh scope. Only cancel when the table is still empty; otherwise the scope keeps
                // serving those siblings and is released with the screen.
                if(owner.map.isEmpty()) {
                    owner.sharedScope = null
                    scope.cancel()
                }
            }
        }
    }

    /**
     * Reject a same-key access from inside that key's own initializer before touching the shared map.
     *
     * The check is per storage map and thread, so it also covers a second view over the same shared
     * map; two maps that happen to use the same bare key are independent.
     * Detecting it here keeps the error explicit and keyed; `ConcurrentHashMap` would instead report its
     * own recursive-update failure (or wait) before the protocol below could explain the mistake.
     */
    private fun rejectRecursive(identity: DslId) {
        val owner = map
        if(initializing.get().any { it.owner === owner && it.key == identity }) {
            error("recursive initialization of property '$identity': its initializer accessed the same key again")
        }
    }

    /** Claim the map/key pair only for the duration of one initializer. */
    private fun enterInitialization(identity: DslId) {
        rejectRecursive(identity)
        initializing.get().add(Initialization(map, identity))
    }

    /** Remove exactly this initializer's claim; drop the ThreadLocal together with its last entry. */
    private fun exitInitialization(identity: DslId) {
        val stack = initializing.get()
        val last = stack.lastOrNull()
        if(last != null && last.owner === map && last.key == identity) {
            stack.removeAt(stack.lastIndex)
        } else {
            stack.removeAll { it.owner === map && it.key == identity }
        }
        if(stack.isEmpty()) initializing.remove()
    }

    /**
     * The root-wide clock for `session` animations. It belongs to the root, not to any screen.
     */
    private val rootClock get() = dataStore.root.propertyClock

    private fun animationClock(): PropertyClock = when {
        isStatic -> ProcessPropertyClock
        isSession -> rootClock
        else -> dataStore.propertyClock
    }

    private fun checkAvailable(what: String) {
        dataStore.root.checkOpen(what)
        dataStore.dslScreen.checkOpen(what)
    }

    /**
     * The scope one entry of this life cycle should launch in.
     *
     * `local` entries own a fresh scope, `session` uses the root's, `static` the one process scope, and
     * `stable` a lazily created scope held by the screen. Entry scopes are children of the screen's job,
     * which is itself a child of the root's session job: closing either boundary reaches them, while
     * `local` entries still cancel independently of their siblings.
     */
    private fun claimScope(dispatcher: CoroutineDispatcher): EntryScope = when {
        scopePerEntry -> {
            val fresh = CoroutineScope(SupervisorJob(dataStore.screenJob) + dispatcher)
            EntryScope(fresh, owned = true, freshShared = false)
        }
        isSession -> EntryScope(dataStore.root.sessionScope, owned = false, freshShared = false)
        isStatic -> EntryScope(processScope, owned = false, freshShared = false)
        else -> {
            val existing = sharedScope
            if(existing != null) EntryScope(existing, owned = false, freshShared = false)
            else {
                val fresh = CoroutineScope(SupervisorJob(dataStore.screenJob) + dispatcher)
                sharedScope = fresh
                EntryScope(fresh, owned = false, freshShared = true)
            }
        }
    }

    private fun <T : TimedProperty<*>> scoped(
        dispatcher: CoroutineDispatcher = dataStore.root.rootUtils.sessionDispatcher,
        make: (CoroutineScope) -> T,
    ): ScopedEntry<T> {
        val claim = claimScope(dispatcher)
        try {
            val entry = make(claim.scope)
            if(claim.owned) entry.scope = claim.scope
            return ScopedEntry(entry) {
                entry.discardUnpublished()
                claim.discard(this)
            }
        } catch(failure: Throwable) {
            claim.discard(this)
            throw failure
        }
    }

    private fun <T : TimedProperty<*>> unscoped(entry: T): ScopedEntry<T> =
        ScopedEntry(entry) { entry.discardUnpublished() }

    /**
     * Run one initializer, rejecting reentrant access to the same key and rechecking the owner after it
     * returns. A close during the initializer therefore cannot publish the entry.
     */
    private fun <T : TimedProperty<*>> createChecked(identity: DslId, what: String, create: () -> ScopedEntry<T>): ScopedEntry<T> {
        enterInitialization(identity)
        try {
            checkAvailable(what)
            val created = create()
            try {
                checkAvailable(what)
            } catch(failure: Throwable) {
                created.discard()
                throw failure
            }
            return created
        } finally {
            exitInitialization(identity)
        }
    }

    /**
     * Commit point of a shared slot: the insertion into its concurrent map.
     *
     * Before that point the creator is still provisional and a closed screen/root discards the work.
     * After it, `static` belongs to the process and `session` to the root; another caller may already
     * hold that exact slot. A creator screen (or, for `static`, its root) closing must therefore not
     * remove it. Only the session root, the actual owner, still invalidates a just-published slot;
     * that path removes and discards it so a close racing the publication cannot leave a slot in a
     * closed root's map.
     */
    private fun checkCommittedOwner(what: String) {
        if(isSession) dataStore.root.checkOpen(what)
    }

    /**
     * Insert a new entry, or return the existing slot.
     *
     * Shared scopes (`session`, `static`) use the concurrent map's per-key compute, so concurrent
     * callers run exactly one initializer and all receive that stored slot. A failed initializer leaves
     * no mapping (retryable). Local/stable are screen-confined and keep an unsynchronized fast path;
     * they still reject same-key recursion and recheck their owner after the initializer.
     */
    private fun <T : TimedProperty<*>> entry(identity: DslId, what: String, create: () -> ScopedEntry<T>): T {
        rejectRecursive(identity)
        checkAvailable(what)
        if(isStatic || isSession) {
            val shared = sharedMap()
            var created: ScopedEntry<T>? = null
            val stored = shared.computeIfAbsent(identity) {
                createChecked(identity, what, create).also { fresh ->
                    created = fresh
                    fresh.entry.frameStamp = dataStore.frameIndex
                }.entry
            }
            try {
                checkCommittedOwner(what)
            } catch(failure: Throwable) {
                created?.let { fresh ->
                    shared.remove(identity, fresh.entry)
                    fresh.discard()
                }
                throw failure
            }
            @Suppress("UNCHECKED_CAST")
            return (stored as T).refreshed()
        }

        val existing = map[identity]
        if(existing != null) {
            @Suppress("UNCHECKED_CAST")
            return (existing as T).refreshed()
        }
        val created = createChecked(identity, what, create)
        val raced = map[identity]
        if(raced != null) {
            created.discard()
            @Suppress("UNCHECKED_CAST")
            return (raced as T).refreshed()
        }
        map[identity] = created.entry
        created.entry.frameStamp = dataStore.frameIndex
        return created.entry
    }

    @Suppress("UNCHECKED_CAST")
    private fun sharedMap(): ConcurrentHashMap<DslId, TimedProperty<*>> =
        map as ConcurrentHashMap<DslId, TimedProperty<*>>

    internal fun clearOutdated() {
        val frameIndex = dataStore.frameIndex
        val outdated = map.entries
            .filter { it.value.frameStamp != frameIndex }
            .map { it.key to it.value }
        val failures = CleanupFailures()
        outdated.forEach { (key, property) ->
            // Detach before the callback: a reentrant access may create a new entry under the same key,
            // and it must not be removed by this frame's sweep.
            if(map[key] === property) map.remove(key)
            failures.run { property.onClear() }
        }
        failures.throwIfAny()
    }

    /**
     * Drop every entry, running [TimedProperty.onClear] on each, then cancel the scope they shared.
     *
     * The entries are detached before any callback runs, every callback runs even when one throws, and
     * the shared scope is cancelled afterwards. The first failure is rethrown after the drain.
     */
    internal fun clear() {
        val entries = map.values.toList()
        map.clear()
        val scope = sharedScope
        sharedScope = null
        val failures = CleanupFailures()
        entries.forEach { property -> failures.run { property.onClear() } }
        // Of the entries above only a per-entry life cycle owns a scope; the ones released together
        // launch in this one (or, for `session`, in the root's), so this cancel ends their coroutines.
        failures.run { scope?.cancel() }
        failures.throwIfAny()
    }

    /**
     * The stand-alone scope entry of this declaration site (`local.coroutineScope`, `stable.coroutineScope`).
     *
     * It is an entry like any other, so it follows the same death mode as the life cycle's properties:
     * a per-entry life cycle (`local`) gives it a scope it owns and cancels when the entry is cleared;
     * a together-released one hands out the scope the life cycle holds (for `session`, the root's own),
     * so the entry only carries the frame stamp and owns no scope. Kept as a separate accessor because
     * a component that needs a scope outside an initialiser has nowhere else to put it.
     */
    private fun coroutineScope(
        identity:DslId,
        dispatcher: CoroutineDispatcher = dataStore.root.rootUtils.sessionDispatcher
    ): CoroutineScope = when {
        // These scopes already have an owner: the process or the root. Asking for the accessor must
        // not address them through the declaring screen, or a shared map would accumulate one entry
        // per screen/root that merely asked for the same scope.
        isStatic -> {
            checkAvailable("creating a coroutine scope")
            processScope
        }
        isSession -> {
            checkAvailable("creating a coroutine scope")
            dataStore.root.sessionScope
        }
        else -> entry(identity, "creating a coroutine scope") {
            scoped(dispatcher) { scope -> TimedProperty(scope) }
        }.value
    }

    /**
     * Returns a [CoroutineScope] for launching coroutines. `static` uses [Dispatchers.Default]; other
     * lifetimes use the root's session dispatcher.
     *
     * If the scope is not accessed every frame, it may be disposed depending on the lifecycle type.
     *
     * Like a property, the scope **owns its coroutines**, and when it ends follows the life cycle's
     * death mode: a scope in `local` dies with the frame that stopped reading it (it is the only life
     * cycle whose entries are cleared one by one); a scope in `stable`/`session`/`static` is the one
     * scope that life cycle holds, cancelled when the whole life cycle is released - with the screen,
     * with the root, or never for `static`.
     * For a coroutine that must survive that, take a bigger scope (the root's) instead of this one.
     *
     * ### Correct usage 1: use the built-in scope
     * ```
     * Button{}.clickable {
     *     launch { /* ... */ }
     * }
     * ```
     * The scope provided to [clickable] is automatically managed.
     *
     * ### Correct usage 2: keep a reference accessed every frame
     * ```
     * val coroutineScope = local.coroutineScope
     * Button{}.clickable {
     *     coroutineScope.launch { /* ... */ }
     * }
     * ```
     *
     * ### Incorrect: accessing only in event handler
     * ```
     * Button{}.clickable {
     *     local.coroutineScope.launch { /* destroyed next frame! */ }
     * }
     * ```
     */
    context(ctx: DslIdContext)
    val coroutineScope get() = coroutineScope(identity, dataStore.root.rootUtils.sessionDispatcher)

    /**
     * Returns a reactive property with automatic lifecycle management.
     *
     * The declaration site is part of the storage key, so two call sites may pass the same [key] and
     * still get separate slots. `session` and `static` use bare keys, shared within their root or
     * process respectively; one shared key must always carry the same type.
     *
     * **The coroutines an initialiser starts follow this property's death mode.** A `local` entry is
     * cleared on its own, so it owns the scope its initialiser ran in and clearing it cancels its
     * coroutines; a `stable` / `session` / `static` entry dies with the whole life cycle, which holds
     * the scope - the entry itself owns none - so the life cycle's release cancels them. A coroutine
     * that must outlive the property needs a bigger scope explicitly (the root's, the process's) - the
     * ownership of a coroutine is the author's choice, never a silent default.
     *
     * @param key Sub-key inside this declaration site.
     * @param init The initial value. Only called when the property does not yet exist.
     *
     * When the property's lifecycle ends and it is accessed again, [init] is
     * called again to recreate the property.
     */
    context(ctx: DslIdContext)
    fun <T> property(key:Any? = null, init:context(DslExecuteContext) CoroutineScope.() -> T): StableRW<T> {
        val identity = getKey(key, init::class)
        return entry(identity, "creating a property") {
            // Only a brand-new entry can carry new information about key reuse: the diagnostic is a
            // creation-time check, never a per-frame one.
            noteDeclaration(key, init::class)
            scoped { scope ->
                TimedProperty(context(DslExecuteContext(dataStore)) { scope.init() })
            }
        }.stable()
    }

    /**
     * Syntactic sugar for [property]. Can be used for both declaration and initialisation.
     * @see property
     *
     * ### Usage
     * ```
     * var a by static { 1 }
     * var b by local { "alice" }
     *
     * static {
     *     initMyGui()
     *     launch { loadMyData() }
     * }
     *
     * local { startEnterAnimation() }
     * ```
     */
    context(ctx: DslIdContext)
    operator fun <T> invoke(key:Any? = null, init:context(DslExecuteContext) CoroutineScope.() -> T) = property(key,init)

    /**
     * Cache a value with an expensive computation (e.g. [String.format]).
     * For lightweight calculations, caching is not recommended.
     *
     * A changed [cacheKey] replaces the entry. The replaced entry is cleared on its own through
     * [TimedProperty.onClear]: in a per-entry life cycle that cancels its scope; in a together-released
     * one the entry owns no scope, so its coroutines end with the life cycle rather than with the entry -
     * cancelling them would cancel the siblings that share the scope.
     *
     * @param cacheKey The cache key — when this changes, the value is recomputed.
     * @param key Storage key; uses the declaration site when `null`.
     * @param init Called on first access and whenever [cacheKey] changes, to compute the cached value.
     */
    context(ctx: DslIdContext)
    fun <K,V> cached(cacheKey: K, key: Any? = null, init:context(DslExecuteContext) CoroutineScope.(K)->V) : StableRW<V> {
        val identity = getKey(key, init::class)
        val what = "creating a cached property"
        rejectRecursive(identity)
        checkAvailable(what)

        if(isStatic || isSession) {
            val shared = sharedMap()
            var fresh: ScopedEntry<CachedProperty<K, V>>? = null
            var replaced: TimedProperty<*>? = null
            val stored = shared.compute(identity) { _, previous ->
                if(previous is CachedProperty<*,*> && previous.key == cacheKey) {
                    previous
                } else {
                    // The old slot stays in the map while the replacement is computed, so a throwing
                    // initializer leaves it reachable and its cleanup has not run.
                    val created = createChecked(identity, what) {
                        noteDeclaration(key, init::class)
                        scoped { scope ->
                            CachedProperty(cacheKey, context(DslExecuteContext(dataStore)) { scope.init(cacheKey) })
                        }
                    }
                    fresh = created
                    replaced = previous
                    created.entry
                }
            }
            try {
                checkCommittedOwner(what)
            } catch(failure: Throwable) {
                fresh?.let { created ->
                    shared.remove(identity, created.entry)
                    created.discard()
                }
                try {
                    replaced?.onClear()
                } catch(cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
            // Clear the replaced entry only after the map has the new slot: outside the map's compute
            // and outside any iteration, and exactly once even if a close raced the replacement.
            replaced?.onClear()
            @Suppress("UNCHECKED_CAST")
            return (stored as CachedProperty<K, V>).refreshed().stable()
        }

        val previous = map[identity]
        if(previous is CachedProperty<*,*> && previous.key == cacheKey) {
            @Suppress("UNCHECKED_CAST")
            return (previous as CachedProperty<K, V>).refreshed().stable()
        }
        val fresh = createChecked(identity, what) {
            noteDeclaration(key, init::class)
            scoped { scope ->
                CachedProperty(cacheKey, context(DslExecuteContext(dataStore)) { scope.init(cacheKey) })
            }
        }
        map[identity] = fresh.entry
        fresh.entry.frameStamp = dataStore.frameIndex
        try {
            checkAvailable(what)
        } catch(failure: Throwable) {
            if(map[identity] === fresh.entry) map.remove(identity)
            fresh.discard()
            throw failure
        }
        previous?.onClear()
        return fresh.entry.refreshed().stable()
    }

    /**
     * An animatable property with the same lifecycle as [property].
     * When assigned, the value gradually interpolates to the target instead of
     * changing immediately. Animation starts from the moment of assignment.
     *
     * @param duration Animation duration.
     * @param interpolator The easing function.
     */
    context(ctx: DslIdContext)
    fun <T : Interpolatable<T>> animatable(
        duration: Duration = 0.5.seconds,
        interpolator: Interpolator = Interpolator.default,
        key:Any? = null,
        init:context(DslExecuteContext)() -> T
    ) : StableRW<T> {
        val id = key ?: init::class
        val clock = animationClock()
        val animator by property(id) {
            Animator(init(), duration.inWholeNanoseconds, interpolator, clock, isStatic || isSession)
        }
        return animator
    }

    @JvmName("animatableD")
    context(ctx: DslIdContext)
    fun animatable(
        duration: Duration = 0.5.seconds,
        interpolator: Interpolator = Interpolator.default,
        key:Any? = null,
        value:context(DslExecuteContext)() -> Double
    ) = animatable<InterpolatableDouble>(duration, interpolator, key ?: value::class) {
        InterpolatableDouble(value())
    }.remap({it.toDouble()},{InterpolatableDouble(it)})

    /**
     * Automatically animates to follow the [value] expression each frame.
     * Cannot be assigned manually. Animation starts from the beginning of the frame.
     *
     * @param duration Animation duration.
     * @param interpolator The easing function.
     * @param value Evaluated every frame to determine the animation target.
     *
     * ### Example
     * ```
     * val height by autoAnimate {
     *     if (unfold) 60.scaled else 20.scaled
     * }
     * ```
     */
    context(ctx: DslIdContext)
    fun <T : Interpolatable<T>> autoAnimate(
        init: T? = null,
        duration: Duration = 0.5.seconds,
        interpolator: Interpolator = Interpolator.default,
        key:Any? = null,
        value:context(DslExecuteContext)() -> T
    ) : StableRO<T> {
        val id = key ?: value::class
        val value = context(DslExecuteContext(dataStore), value)
        val clock = animationClock()
        val animator by property(id) {
            Animator(init ?: value, duration.inWholeNanoseconds, interpolator, clock, isStatic || isSession)
        }
        return animator.also { it.value = value }
    }

    @JvmName("autoAnimateD")
    context(ctx: DslIdContext)
    fun autoAnimate(
        init: Double? = null,
        duration: Duration = 0.5.seconds,
        interpolator: Interpolator = Interpolator.default,
        key:Any? = null,
        value:context(DslExecuteContext)() -> Double
    ) = autoAnimate(init?.toInterpolatable(), duration, interpolator, key ?: value::class) {
        value().toInterpolatable()
    }.remap { it.toDouble() }

    /**
     * Register an [action] to be executed when this property is cleared from the lifecycle.
     * Useful for cleanup (e.g. cancelling coroutines, releasing resources).
     */
    context(ctx: DslIdContext)
    fun dispose(key:Any? = null, action: () -> Unit) {
        val identity = getKey(key, action::class)
        entry(identity, "creating a dispose entry") {
            unscoped(object : TimedProperty<Unit>(Unit) {
                override fun release() { action() }
            })
        }
    }
}
