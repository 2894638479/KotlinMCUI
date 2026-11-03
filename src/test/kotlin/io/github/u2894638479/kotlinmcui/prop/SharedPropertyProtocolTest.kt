package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The creation protocol of shared (`static`/`session`) slots through the public property API.
 *
 * A concurrent map only makes single operations safe. These cases drive the property and cached
 * protocols, where "look, initialise, put" used to run twice, lost a slot, or removed the old slot
 * before the replacement had succeeded.
 */
class SharedPropertyProtocolTest {

    private val staticKeyPrefix = "shared-protocol-"

    @AfterTest
    fun removeStaticKeys() {
        DslDataStore.staticPropertyMap.keys.removeIf { it.toString().contains(staticKeyPrefix) }
    }

    private fun key(name: String) = staticKeyPrefix + name

    private fun screen() = TestRoot.screen(TestRoot.newRoot(), "protocol") {}

    private fun screenOn(root: DslRoot) = TestRoot.screen(root, "protocol") {}

    private inline fun <T> context(
        id: DslId = DslId("shared-protocol-site"),
        block: context(DslIdContext) () -> T,
    ): T = kotlin.context(DslIdContext(id), block)

    /**
     * Call [call] on two threads at once and collect the results.
     *
     * Both threads pass [bothCalling] before entering the property protocol, so the winner's
     * initializer can wait in [entered] until the loser has actually reached the same key. The
     * initializer must never wait on both callers: a correct implementation serialises them.
     */
    private fun <T> parallelCalls(
        entered: CountDownLatch,
        release: CountDownLatch,
        call: () -> T,
    ): Pair<T, T> {
        val start = CountDownLatch(1)
        val bothCalling = CountDownLatch(2)
        val results = arrayOfNulls<Any?>(2)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val threads = listOf(0, 1).map { index ->
            Thread {
                try {
                    start.await()
                    bothCalling.countDown()
                    bothCalling.await(5, TimeUnit.SECONDS)
                    results[index] = call()
                } catch(failure: Throwable) {
                    failures += failure
                }
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "one initializer must start")
        assertTrue(bothCalling.await(5, TimeUnit.SECONDS), "both callers must reach the property call")
        release.countDown()
        threads.forEach { it.join(5_000) }
        assertTrue(failures.isEmpty(), "no caller may fail: ${failures.firstOrNull()}")
        @Suppress("UNCHECKED_CAST")
        return results[0] as T to results[1] as T
    }

    @Test
    fun `parallel calls with one static key initialise once and share the slot`() {
        val scope = screen().dataStore.staticLifeScope
        val key = key("parallel-property")
        val initializations = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)

        fun call(): StableRW<String> = context {
            scope.property(key) {
                initializations.incrementAndGet()
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                "value"
            }
        }

        val (first, second) = parallelCalls(entered, release, ::call)

        assertEquals(1, initializations.get(), "one key must have exactly one initializer")
        assertSame(first, second, "both callers must receive the same stored slot")
        assertEquals("value", first.value)
    }

    @Test
    fun `parallel calls with one static cached key initialise once and share the slot`() {
        val scope = screen().dataStore.staticLifeScope
        val key = key("parallel-cached")
        val initializations = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)

        fun call(): StableRW<String> = context {
            scope.cached(7, key) {
                initializations.incrementAndGet()
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                "cached"
            }
        }

        val (first, second) = parallelCalls(entered, release, ::call)

        assertEquals(1, initializations.get(), "one cached key must have exactly one initializer")
        assertSame(first, second, "both callers must receive the same cached slot")
        assertEquals("cached", first.value)
    }

    @Test
    fun `parallel session calls on two screens initialise once and share the slot`() {
        val root = TestRoot.newRoot()
        val scopeA = screenOn(root).dataStore.sessionLifeScope
        val scopeB = screenOn(root).dataStore.sessionLifeScope
        val key = key("parallel-session")
        val initializations = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)

        // Whichever screen wins the shared key must hold it here, so the loser is guaranteed to wait;
        // two mutually waiting initializers would make a correct serialising implementation deadlock.
        fun call(scope: PropertyLifeScope): StableRW<String> = context {
            scope.property(key) {
                initializations.incrementAndGet()
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                "session"
            }
        }

        val start = CountDownLatch(1)
        val bothCalling = CountDownLatch(2)
        val results = arrayOfNulls<StableRW<String>>(2)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val threads = listOf(
            Thread {
                try {
                    start.await(); bothCalling.countDown(); bothCalling.await(5, TimeUnit.SECONDS)
                    results[0] = call(scopeA)
                } catch(failure: Throwable) { failures += failure }
            },
            Thread {
                try {
                    start.await(); bothCalling.countDown(); bothCalling.await(5, TimeUnit.SECONDS)
                    results[1] = call(scopeB)
                } catch(failure: Throwable) { failures += failure }
            },
        )
        threads.forEach { it.start() }
        start.countDown()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the session initializer must start")
        assertTrue(bothCalling.await(5, TimeUnit.SECONDS), "both screens must reach the shared key")
        release.countDown()
        threads.forEach { it.join(5_000) }

        assertTrue(failures.isEmpty(), "no caller may fail: ${failures.firstOrNull()}")
        assertEquals(1, initializations.get(), "one session key must have exactly one initializer")
        assertSame(results[0], results[1], "both screens must receive the same root-owned slot")
        root.close()
    }

    @Test
    fun `a throwing initializer leaves the key retryable`() {
        val scope = screen().dataStore.staticLifeScope
        val key = key("retry")
        var attempts = 0

        context {
            assertFailsWith<IllegalStateException> {
                scope.property(key) {
                    attempts++
                    error("first attempt fails")
                }
            }
            val value = scope.property(key) {
                attempts++
                "second attempt"
            }
            assertEquals("second attempt", value.value)
        }
        assertEquals(2, attempts, "a failed creation must not publish, so the next access retries")
    }

    @Test
    fun `same-key recursion fails clearly and stays retryable`() {
        val scope = screen().dataStore.staticLifeScope
        val key = key("recursive")
        val id = DslId("shared-protocol-recursive")

        val failure = context(id) {
            assertFailsWith<IllegalStateException> {
                scope.property(key) {
                    context(id) { scope.property(key) { "nested" } }
                }
            }
        }
        assertTrue(
            failure.message.orEmpty().contains("recursive", ignoreCase = true),
            "recursion must report the key instead of hanging or surfacing a container failure: ${failure.message}",
        )

        val retry = context(id) { scope.property(key) { "after recursion" } }
        assertEquals("after recursion", retry.value, "the failed recursive key must remain usable")
    }

    @Test
    fun `a failed cached replacement keeps the old slot reachable`() {
        val scope = screen().dataStore.staticLifeScope
        val key = key("cached-replace")

        context {
            val old = scope.cached(1, key) { "old" }
            assertFailsWith<IllegalStateException> {
                scope.cached(2, key) { error("replacement fails") }
            }
            val after = scope.cached(1, key) { "new" }

            assertSame(old, after, "the failed replacement must leave the old slot in the map")
            assertEquals("old", after.value, "and the old value must still be readable")
        }
    }
}
