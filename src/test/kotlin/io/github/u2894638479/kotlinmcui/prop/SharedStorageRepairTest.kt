package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Function
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Publication, recursion and visibility of the process/root shared maps.
 *
 * These cases use the public property API and a map whose publication point is observable, so the
 * ordering "stored, another caller received it, creator went away" is forced instead of timed.
 */
class SharedStorageRepairTest {

    private val keyPrefix = "shared-repair-"

    @AfterTest
    fun removeStaticKeys() {
        DslDataStore.staticPropertyMap.keys.removeIf { it.toString().contains(keyPrefix) }
    }

    private fun key(name: String) = keyPrefix + name

    private fun storeOn(root: DslRoot, tag: String): DslDataStore =
        DslDataStore(TestPlatform, root, tag, {}, {})

    private inline fun <T> at(
        id: DslId = DslId("shared-repair-site"),
        block: context(DslIdContext) () -> T,
    ): T = kotlin.context(DslIdContext(id), block)

    /**
     * A map that lets the test observe exactly the interval after `compute*` stored the slot but before
     * the creating caller returned from it. The first operation signals and waits; later operations
     * pass through immediately, so the second caller really receives the published slot.
     */
    private class PublishingMap : ConcurrentHashMap<DslId, PropertyLifeScope.TimedProperty<*>>() {
        val published = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile private var first = true

        private fun publicationPoint() {
            if(!first) return
            first = false
            published.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "the test did not release the publisher" }
        }

        override fun computeIfAbsent(
            key: DslId,
            mappingFunction: Function<in DslId, out PropertyLifeScope.TimedProperty<*>>,
        ): PropertyLifeScope.TimedProperty<*> =
            super.computeIfAbsent(key, mappingFunction).also { publicationPoint() }

        override fun compute(
            key: DslId,
            remappingFunction: java.util.function.BiFunction<in DslId, in PropertyLifeScope.TimedProperty<*>?, out PropertyLifeScope.TimedProperty<*>?>,
        ): PropertyLifeScope.TimedProperty<*>? =
            super.compute(key, remappingFunction).also { publicationPoint() }
    }

    private fun creatorPublishesAndWaits(
        map: PublishingMap,
        scope: PropertyLifeScope,
        key: String,
        initializations: AtomicInteger,
        result: AtomicReference<StableRW<String>>,
        failure: AtomicReference<Throwable>,
    ): Thread = Thread {
        try {
            result.set(at { scope.property(key) { initializations.incrementAndGet(); "published" } })
        } catch(caught: Throwable) {
            failure.set(caught)
        }
    }

    @Test
    fun `a published static slot survives the creator screen and remains one stored slot`() {
        val map = PublishingMap()
        val creatorRoot = TestRoot.newRoot()
        val creatorStore = storeOn(creatorRoot, "creator")
        val creatorScope = PropertyLifeScope(creatorStore, isStatic = true, map = map)
        val otherRoot = TestRoot.newRoot()
        val otherScope = PropertyLifeScope(storeOn(otherRoot, "other"), isStatic = true, map = map)
        val key = key("static-published")
        val initializations = AtomicInteger()
        val result = AtomicReference<StableRW<String>>()
        val failure = AtomicReference<Throwable>()

        val creator = creatorPublishesAndWaits(map, creatorScope, key, initializations, result, failure)
        creator.start()
        assertTrue(map.published.await(5, TimeUnit.SECONDS), "the creator must publish the slot")

        val receivedByOther = at { otherScope.property(key) { initializations.incrementAndGet(); "other" } }
        assertEquals("published", receivedByOther.value)
        assertEquals(1, initializations.get())

        creatorRoot.close()
        map.release.countDown()
        creator.join(5_000)
        assertFalse(creator.isAlive)
        assertNull(failure.get(), "the creator returns its published slot even though its root closed")

        val later = at { otherScope.property(key) { initializations.incrementAndGet(); "later" } }
        assertSame(receivedByOther, result.get(), "the creator and the other caller must share one slot")
        assertSame(receivedByOther, later, "future callers must keep seeing the committed slot")
        assertEquals(1, initializations.get(), "the published slot must never be initialised again")

        otherRoot.close()
        map.clear()
    }

    @Test
    fun `a published session slot survives the creator screen while its root lives`() {
        val map = PublishingMap()
        val root = TestRoot.newRoot()
        val creatorStore = storeOn(root, "creator")
        val creatorScope = PropertyLifeScope(creatorStore, map = map, isSession = true)
        val otherScope = PropertyLifeScope(storeOn(root, "other"), map = map, isSession = true)
        val key = key("session-published")
        val initializations = AtomicInteger()
        val result = AtomicReference<StableRW<String>>()
        val failure = AtomicReference<Throwable>()

        val creator = creatorPublishesAndWaits(map, creatorScope, key, initializations, result, failure)
        creator.start()
        assertTrue(map.published.await(5, TimeUnit.SECONDS), "the creator must publish the slot")

        val receivedByOther = at { otherScope.property(key) { initializations.incrementAndGet(); "other" } }
        creatorStore.dslScreen.close()
        map.release.countDown()
        creator.join(5_000)
        assertFalse(creator.isAlive)
        assertNull(failure.get(), "the root still owns the session slot, so the creator returns it")

        val later = at { otherScope.property(key) { initializations.incrementAndGet(); "later" } }
        assertSame(receivedByOther, result.get())
        assertSame(receivedByOther, later)
        assertEquals(1, initializations.get())

        root.close()
        map.clear()
    }

    @Test
    fun `a session root closing at publication removes the just-published slot`() {
        val map = PublishingMap()
        val root = TestRoot.newRoot()
        val store = storeOn(root, "creator")
        val scope = PropertyLifeScope(store, map = map, isSession = true)
        val key = key("session-root-close")
        val initializations = AtomicInteger()
        val result = AtomicReference<StableRW<String>>()
        val failure = AtomicReference<Throwable>()

        val creator = creatorPublishesAndWaits(map, scope, key, initializations, result, failure)
        creator.start()
        assertTrue(map.published.await(5, TimeUnit.SECONDS), "the creator must publish the slot")

        root.close()
        map.release.countDown()
        creator.join(5_000)
        assertFalse(creator.isAlive)
        assertTrue(failure.get() is IllegalStateException, "the closed root must reject the publication")
        assertNull(map[DslId(key)], "the closed root must not retain work published during its close")
        assertEquals(1, initializations.get())
        map.clear()
    }

    @Test
    fun `a published cached static slot survives its creator screen`() {
        val map = PublishingMap()
        val creatorRoot = TestRoot.newRoot()
        val creatorStore = storeOn(creatorRoot, "creator")
        val creatorScope = PropertyLifeScope(creatorStore, isStatic = true, map = map)
        val otherRoot = TestRoot.newRoot()
        val otherScope = PropertyLifeScope(storeOn(otherRoot, "other"), isStatic = true, map = map)
        val key = key("cached-published")
        val initializations = AtomicInteger()
        val creatorResult = AtomicReference<StableRW<String>>()
        val failure = AtomicReference<Throwable>()

        val creator = Thread {
            try {
                creatorResult.set(at { creatorScope.cached(1, key) { initializations.incrementAndGet(); "cached" } })
            } catch(caught: Throwable) {
                failure.set(caught)
            }
        }
        creator.start()
        assertTrue(map.published.await(5, TimeUnit.SECONDS), "the cached entry must be published")

        val other = at { otherScope.cached(1, key) { initializations.incrementAndGet(); "other" } }
        creatorRoot.close()
        map.release.countDown()
        creator.join(5_000)
        assertNull(failure.get(), "the creator returns the committed cached slot")

        val later = at { otherScope.cached(1, key) { initializations.incrementAndGet(); "later" } }
        assertSame(other, creatorResult.get())
        assertSame(other, later)
        assertEquals(1, initializations.get())

        otherRoot.close()
        map.clear()
    }

    @Test
    fun `same-key recursion is rejected across views of one shared map and stays retryable`() {
        val map = ConcurrentHashMap<DslId, PropertyLifeScope.TimedProperty<*>>()
        val root = TestRoot.newRoot()
        val first = PropertyLifeScope(storeOn(root, "first"), isStatic = true, map = map)
        val second = PropertyLifeScope(storeOn(root, "second"), isStatic = true, map = map)
        val key = key("cross-view-recursive")
        val id = DslId(key)

        val failure = assertFailsWith<IllegalStateException> {
            at(id) {
                first.property(key) {
                    at(id) { second.property(key) { "nested" } }
                }
            }
        }
        assertTrue(
            failure.message.orEmpty().contains("recursive", ignoreCase = true),
            "cross-view recursion must be reported as recursion: ${failure.message}",
        )
        assertTrue(failure.message.orEmpty().contains(id.toString()), "the error must name the key: ${failure.message}")
        assertNull(map[id], "a rejected recursive creation must not publish")

        val retry = at { second.property(key) { "after" } }
        assertEquals("after", retry.value)
        root.close()
        map.clear()
    }

    @Test
    fun `the same bare key in different roots is not a recursive conflict`() {
        val firstRoot = TestRoot.newRoot()
        val secondRoot = TestRoot.newRoot()
        val first = PropertyLifeScope(
            storeOn(firstRoot, "first"),
            map = ConcurrentHashMap(),
            isSession = true,
        )
        val second = PropertyLifeScope(
            storeOn(secondRoot, "second"),
            map = ConcurrentHashMap(),
            isSession = true,
        )
        val key = key("different-roots")

        val outer = at {
            first.property(key) {
                val inner = at { second.property(key) { "second root" } }
                assertEquals("second root", inner.value, "a different root owns an independent slot")
                "first root"
            }
        }
        assertEquals("first root", outer.value)
        firstRoot.close()
        secondRoot.close()
    }

    @Test
    fun `static coroutine scope is process owned and adds no static slots`() {
        val firstRoot = TestRoot.newRoot()
        val firstStore = storeOn(firstRoot, "first")
        val secondRoot = TestRoot.newRoot()
        val secondStore = storeOn(secondRoot, "second")
        val before = DslDataStore.staticPropertyMap.size

        val first = at { firstStore.staticLifeScope.coroutineScope }
        val second = at { secondStore.staticLifeScope.coroutineScope }
        assertSame(first, second, "both screens must get the one process scope")
        assertEquals(before, DslDataStore.staticPropertyMap.size, "a scope accessor must not create a slot")

        firstRoot.close()
        val afterCreatorRoot = at { secondStore.staticLifeScope.coroutineScope }
        assertSame(first, afterCreatorRoot, "the process scope does not belong to the creator's root")
        assertFalse(first.coroutineContext[kotlinx.coroutines.Job]!!.isCancelled)
        secondRoot.close()
    }

    @Test
    fun `session coroutine scope is root owned across screens and adds no session slots`() {
        val root = TestRoot.newRoot()
        val firstStore = storeOn(root, "first")
        val secondStore = storeOn(root, "second")
        val before = root.sessionPropertyMap.size

        val first = at { firstStore.sessionLifeScope.coroutineScope }
        assertSame(root.sessionScope, first, "the session scope is the root's own")
        val second = at { secondStore.sessionLifeScope.coroutineScope }
        assertSame(first, second, "a second screen gets the same root scope")
        assertEquals(before, root.sessionPropertyMap.size, "a scope accessor must not create a map entry")

        firstStore.dslScreen.close()
        val afterCreatorScreen = at { secondStore.sessionLifeScope.coroutineScope }
        assertSame(first, afterCreatorScreen, "the root still owns the scope after a creator screen closes")
        assertFalse(first.coroutineContext[kotlinx.coroutines.Job]!!.isCancelled)
        root.close()
    }

    @Test
    fun `the stored reference is volatile and a cross-thread write is visible`() {
        val field = PropertyLifeScope.TimedProperty::class.java.getDeclaredField("_value")
        assertTrue(
            Modifier.isVolatile(field.modifiers),
            "the single stored reference must be published across roots/threads",
        )

        val root = TestRoot.newRoot()
        val store = storeOn(root, "visibility")
        val key = key("visibility")
        val slot = at { store.staticLifeScope.property(key) { 0 } }
        val written = CountDownLatch(1)

        val writer = Thread {
            slot.value = 42
            written.countDown()
        }
        writer.start()
        assertTrue(written.await(5, TimeUnit.SECONDS), "the writer must finish its assignment")
        writer.join(5_000)

        assertEquals(42, slot.value, "a completed write must be visible to a later read on another thread")
        root.close()
        DslDataStore.staticPropertyMap.remove(DslId(key))
    }

    @Test
    fun `a static animator is coherent when two roots read and assign concurrently`() {
        val firstRoot = TestRoot.newRoot()
        val secondRoot = TestRoot.newRoot()
        val first = PropertyLifeScope(
            storeOn(firstRoot, "first"),
            isStatic = true,
            map = DslDataStore.staticPropertyMap,
        )
        val second = PropertyLifeScope(
            storeOn(secondRoot, "second"),
            isStatic = true,
            map = DslDataStore.staticPropertyMap,
        )
        val key = key("animator")
        val animation = at {
            first.animatable<io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble>(
                0.milliseconds,
                key = key,
            ) { io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble(0.0) }
        }
        val sameAnimation = at {
            second.animatable<io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble>(
                0.milliseconds,
                key = key,
            ) { io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble(0.0) }
        }
        assertSame(animation, sameAnimation, "both roots must address the one static animator")

        val start = CountDownLatch(1)
        val failures = AtomicReference<Throwable>()
        val observed = ConcurrentHashMap.newKeySet<Double>()
        val readers = listOf(0.0, 1.0).map { target ->
            Thread {
                try {
                    start.await()
                    repeat(500) {
                        animation.value =
                            io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble(target)
                        observed += animation.value.toDouble()
                    }
                } catch(caught: Throwable) {
                    failures.compareAndSet(null, caught)
                }
            }
        }
        readers.forEach { it.start() }
        start.countDown()
        readers.forEach { it.join(5_000) }

        assertNull(failures.get(), "concurrent reads and assignments must not corrupt the animator")
        assertTrue(observed.isNotEmpty())
        assertTrue(
            observed.all { it == 0.0 || it == 1.0 },
            "a zero-duration shared animator must only expose complete targets, was $observed",
        )
        animation.value = io.github.u2894638479.kotlinmcui.math.animate.InterpolatableDouble(7.0)
        assertEquals(7.0, sameAnimation.value.toDouble(), "the final target is visible through the shared slot")

        firstRoot.close()
        secondRoot.close()
        DslDataStore.staticPropertyMap.remove(DslId(key))
    }
}
