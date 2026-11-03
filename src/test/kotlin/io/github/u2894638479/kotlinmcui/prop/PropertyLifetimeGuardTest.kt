package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Terminal checks and job ownership for declarations that outlive the code that made them.
 *
 * A retained [PropertyLifeScope] (or the DSL context that carries it) must fail once its screen or
 * root is closed; it must not allocate a fresh slot or run another cleanup action. An initializer may
 * itself close the owner, so the protocol checks again after it returns.
 */
class PropertyLifetimeGuardTest {

    private fun screenOn(root: DslRoot, tag: String = "lifetime"): DslDataStore =
        DslDataStore(TestPlatform, root, tag, {}, {})

    private inline fun <T> at(
        id: DslId = DslId("lifetime-site"),
        block: context(DslIdContext) () -> T,
    ): T = kotlin.context(DslIdContext(id), block)

    @Test
    fun `every declaration path from a scope retained after screen close is rejected`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        val screen = store.dslScreen
        val scopes = listOf(
            store.localLifeScope,
            store.stableLifeScope,
            store.sessionLifeScope,
            store.staticLifeScope,
        )
        var cleanupRan = false

        at { store.stableLifeScope.cached(1, "cached-fast") { "old" } }
        screen.close()

        scopes.forEachIndexed { index, scope ->
            assertFailsWithClosed("property on scope $index") {
                at { scope.property("closed-property-$index") { index } }
            }
            assertFailsWithClosed("cached on scope $index") {
                at { scope.cached(1, "closed-cached-$index") { index } }
            }
            assertFailsWithClosed("coroutineScope on scope $index") {
                at { scope.coroutineScope }
            }
            assertFailsWithClosed("dispose on scope $index") {
                at { scope.dispose("closed-dispose-$index") { cleanupRan = true } }
            }
        }

        // The cached key exists, but the fast return is still behind the same terminal check.
        assertFailsWithClosed("cached fast return") {
            at { store.stableLifeScope.cached(1, "cached-fast") { "new" } }
        }
        assertFalse(cleanupRan, "a rejected dispose declaration must not run its action")
        assertEquals(0, store.localLifeScope.size)
        assertEquals(0, store.stableLifeScope.size)
    }

    @Test
    fun `every declaration path from a scope retained after root close is rejected`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)

        at { store.sessionLifeScope.cached(1, "root-cached-fast") { "old" } }
        root.close()

        listOf(store.stableLifeScope, store.sessionLifeScope, store.staticLifeScope).forEach { scope ->
            assertFailsWithClosed("property after root close") {
                at { scope.property("root-closed-property") { 1 } }
            }
            assertFailsWithClosed("cached after root close") {
                at { scope.cached(1, "root-closed-cached") { 1 } }
            }
            assertFailsWithClosed("coroutineScope after root close") {
                at { scope.coroutineScope }
            }
        }
        assertFailsWithClosed("session cached fast return after root close") {
            at { store.sessionLifeScope.cached(1, "root-cached-fast") { "new" } }
        }
    }

    @Test
    fun `an initializer that closes its screen is rejected and cancels fresh work`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        val screen = store.dslScreen
        var job: Job? = null

        assertFailsWithClosed("reentrant screen close") {
            at { store.stableLifeScope.property("reentrant-screen") {
                job = launch { awaitCancellation() }
                screen.close()
                "late"
            } }
        }

        val started = assertNotNull(job, "the initializer must have started before it closed the screen")
        assertFalse(started.isActive, "the unpublished entry's fresh scope must be cancelled")
        assertEquals(0, store.stableLifeScope.size, "a closed owner must not publish the entry")
    }

    @Test
    fun `an initializer that closes its root is rejected and cancels fresh work`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        var job: Job? = null

        assertFailsWithClosed("reentrant root close") {
            at { store.stableLifeScope.property("reentrant-root") {
                job = launch { awaitCancellation() }
                root.close()
                "late"
            } }
        }

        val started = assertNotNull(job)
        assertFalse(started.isActive, "root close reaches the screen scope and the unpublished entry")
        assertEquals(0, store.stableLifeScope.size)
    }

    @Test
    fun `closing the screen cancels a local initializer before its entry is published`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        val screen = store.dslScreen
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val initFailure = AtomicReference<Throwable?>()
        var job: Job? = null

        val worker = Thread {
            try {
                at { store.localLifeScope.property("pending") {
                    job = launch {
                        try { awaitCancellation() } finally { cancelled.countDown() }
                    }
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    "late"
                } }
            } catch(caught: Throwable) {
                initFailure.set(caught)
            }
        }
        worker.start()

        assertTrue(entered.await(5, TimeUnit.SECONDS), "the local initializer must start")
        screen.close()
        assertTrue(
            cancelled.await(2, TimeUnit.SECONDS),
            "screen close must cancel the unpublished local initializer's job, not wait for publication",
        )
        release.countDown()
        worker.join(5_000)

        assertFalse(worker.isAlive)
        assertIs<IllegalStateException>(initFailure.get(), "the initializer's recheck must reject the closed owner")
        assertTrue(assertNotNull(job).isCancelled)
        assertEquals(0, store.localLifeScope.size)
    }

    @Test
    fun `a throwing local initializer cancels the coroutine it started`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        val cancelled = CountDownLatch(1)
        var job: Job? = null

        assertFailsWith<IllegalStateException> {
            at { store.localLifeScope.property("failing") {
                job = launch {
                    try { awaitCancellation() } finally { cancelled.countDown() }
                }
                error("initializer fails")
            } }
        }

        assertTrue(cancelled.await(2, TimeUnit.SECONDS), "the failed entry's own scope must cancel its job")
        assertFalse(assertNotNull(job).isActive)
        assertEquals(0, store.localLifeScope.size, "a failed initializer must not publish an entry")
        store.dslScreen.close()
    }

    @Test
    fun `clearing one local entry still keeps its sibling job alive`() {
        val root = TestRoot.newRoot()
        val store = screenOn(root)
        var keep: Job? = null
        var drop: Job? = null
        var declareDrop = true

        // One declaration site for both frames, otherwise the second frame would create a new slot.
        fun declare(key: String): StableRW<Job> =
            at { store.localLifeScope.property(key) { launch { awaitCancellation() } } }

        store.frame { _ ->
            keep = declare("kept").value
            if(declareDrop) drop = declare("dropped").value
        }
        declareDrop = false
        store.frame { _ ->
            keep = declare("kept").value
        }

        assertFalse(assertNotNull(drop).isActive, "an entry not read this frame is cleared with its own scope")
        assertTrue(assertNotNull(keep).isActive, "local entries do not share a scope, so a sibling survives")
        store.dslScreen.close()
    }

    private fun assertFailsWithClosed(what: String, block: () -> Unit) {
        val failure = kotlin.test.assertFailsWith<IllegalStateException>(what, block)
        assertTrue(
            failure.message.orEmpty().contains("closed", ignoreCase = true),
            "$what must fail for the terminal owner, was: ${failure.message}",
        )
    }
}
