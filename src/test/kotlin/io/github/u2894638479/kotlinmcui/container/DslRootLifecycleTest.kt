package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.session
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.integration.TestBackend
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Root and screen ownership share one terminal path.
 *
 * A root owns every store it created, including screens that are currently hidden. Root bulk release
 * does not request per-screen navigation, while an explicit screen close notifies the backend once.
 * One throwing cleanup callback cannot skip the remaining entries, cancel scopes, or the close callback.
 */
class DslRootLifecycleTest {

    private fun render(screen: DslScreen) =
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { screen.render<Unit>() }

    private val page: DslFunction = { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    private fun screenOn(
        root: DslRoot,
        title: String,
        onClose: () -> Unit = {},
        body: DslFunction,
    ): DslScreen = DslDataStore(TestPlatform, root, title, onClose, body).dslScreen

    @Test
    fun `root close releases hidden and mounted screens without navigation callbacks`() {
        val root = TestRoot.newRoot()
        var stableCleanups = 0
        var localCleanups = 0
        var backendCloses = 0
        val stableJobs = mutableListOf<Job>()
        val localJobs = mutableListOf<Job>()

        val body: DslFunction = {
            val stableValue = stable {
                stableJobs += launch { awaitCancellation() }
                1
            }
            local {
                localJobs += launch { awaitCancellation() }
                1
            }
            stable.dispose("stable cleanup") { stableCleanups++ }
            local.dispose("local cleanup") { localCleanups++ }
            Spacer(Modifier.size(stableValue.getValue().px, 10.px), "spacer")
        }

        val mounted = screenOn(root, "mounted", { backendCloses++ }, body)
        val hidden = screenOn(root, "hidden", { backendCloses++ }, body)
        root.children.collect(mounted)
        render(mounted)
        hidden.build()

        assertTrue(stableJobs.all { it.isActive })
        assertTrue(localJobs.all { it.isActive })

        root.close()

        assertEquals(2, stableCleanups, "both screens' stable entries are released")
        assertEquals(2, localCleanups, "both screens' local entries are released")
        assertEquals(0, backendCloses, "root bulk release does not navigate away from each screen")
        assertTrue(stableJobs.none { it.isActive }, "stable coroutines before the first frame are cancelled")
        assertTrue(localJobs.none { it.isActive }, "local coroutines are cancelled")
        assertTrue(mounted.isClosed)
        assertTrue(hidden.isClosed)

        mounted.close()
        hidden.close()
        assertEquals(0, backendCloses, "a later explicit close does not navigate after the root is gone")
    }

    @Test
    fun `explicit screen close is idempotent and still runs onClose after a cleanup failure`() {
        val root = TestRoot.newRoot()
        var stableCleanups = 0
        var localCleanups = 0
        var backendCloses = 0
        var job: Job? = null
        val marker = IllegalStateException("stable cleanup")
        val screen = screenOn(root, "close", { backendCloses++ }) {
            stable.dispose("first") {
                stableCleanups++
                throw marker
            }
            stable.dispose("second") { stableCleanups++ }
            local.dispose("local") { localCleanups++ }
            val ticker = stable {
                job = launch { awaitCancellation() }
                1
            }
            Spacer(Modifier.size(ticker.getValue().px, 10.px), "spacer")
        }
        render(screen)

        val thrown = assertFails { screen.close() }

        assertSame(marker, thrown, "the cleanup's business exception stays primary")
        assertEquals(2, stableCleanups, "later stable entries still run")
        assertEquals(1, localCleanups, "local cleanup still runs after stable cleanup failed")
        assertEquals(1, backendCloses, "onClose still runs once")
        assertNotNull(job)
        assertFalse(job.isActive, "the stable scope is cancelled despite the failure")
        assertTrue(screen.isClosed)

        screen.close()
        assertEquals(1, backendCloses, "a second close is a no-op")
        assertFails { screen.build() }
        assertFails { render(screen) }

        root.close()
    }

    @Test
    fun `a cleanup callback can close its screen without a second close callback`() {
        val root = TestRoot.newRoot()
        var cleanups = 0
        var backendCloses = 0
        lateinit var screen: DslScreen
        screen = screenOn(root, "reentrant", { backendCloses++ }) {
            stable.dispose("cleanup") {
                cleanups++
                screen.close()
            }
            page()
        }
        render(screen)

        screen.close()

        assertEquals(1, cleanups)
        assertEquals(1, backendCloses, "the reentrant close does not notify the backend again")
        assertTrue(screen.isClosed)

        root.close()
    }

    @Test
    fun `root close still drains every screen and the session when one cleanup throws`() {
        val root = TestRoot.newRoot()
        var goodCleanups = 0
        var sessionCleanups = 0
        var backendCloses = 0
        val marker = IllegalStateException("screen cleanup")
        val bad = screenOn(root, "bad", { backendCloses++ }) {
            stable.dispose("bad") { throw marker }
            page()
        }
        val good = screenOn(root, "good", { backendCloses++ }) {
            stable.dispose("good") { goodCleanups++ }
            page()
        }
        val sessionScreen = screenOn(root, "session", { backendCloses++ }) {
            session.dispose("session") { sessionCleanups++ }
            page()
        }
        bad.build()
        good.build()
        sessionScreen.build()

        val thrown = assertFails { root.close() }

        assertSame(marker, thrown, "the first cleanup failure remains primary")
        assertEquals(1, goodCleanups, "the other screen is still released")
        assertEquals(1, sessionCleanups, "root session slots are still released")
        assertTrue(root.sessionPropertyMap.isEmpty())
        assertTrue(bad.isClosed)
        assertTrue(good.isClosed)
        assertTrue(sessionScreen.isClosed)
        assertEquals(0, backendCloses, "bulk disposal does not send navigation callbacks")

        root.close()
        assertTrue(root.isClosed, "a failed first close still leaves a terminal root")
    }

    @Test
    fun `a local cleanup failure still drains and cancels every stale entry`() {
        val root = TestRoot.newRoot()
        var declared = true
        var cleanups = 0
        var jobs = mutableListOf<Job>()
        val marker = IllegalStateException("local cleanup")
        val screen = screenOn(root, "local failure") {
            if(declared) {
                local.dispose("bad") { throw marker }
                local.dispose("good") { cleanups++ }
                local { jobs += launch { awaitCancellation() }; 1 }
                local { jobs += launch { awaitCancellation() }; 1 }
            }
            page()
        }
        render(screen)

        declared = false
        val thrown = assertFails { render(screen) }

        assertSame(marker, thrown)
        assertEquals(1, cleanups, "the later stale entry is still cleaned")
        assertEquals(2, jobs.size)
        assertTrue(jobs.none { it.isActive }, "every stale entry's scope is cancelled")
        assertEquals(0, screen.dataStore.localLifeScope.size)

        root.close()
    }
}
