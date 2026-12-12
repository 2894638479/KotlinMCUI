package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.context.DslExecuteContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Overlay
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.integration.TestBackend
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A property and the coroutines its initialiser starts share one lifetime.
 *
 * The scope belongs to the property entry (it is cancelled from `onClear`), so what keeps a coroutine
 * alive is the entry being read - and a coroutine that must outlive the property needs a bigger scope,
 * chosen by the author.
 */
class PropertyScopeCancellationTest {

    private fun screenOn(root: DslRoot, tag: String, body: DslFunction): DslScreen =
        DslDataStore(TestPlatform, root, tag, {}, body).dslScreen

    private fun render(screen: DslScreen) =
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { screen.render<Unit>() }

    @Test
    fun `expiring locals leaves the frame failure primary and never retries their cleanup`() {
        val root = TestRoot.newRoot()
        val frameFailure = IllegalStateException("draw")
        val cleanupFailure = IllegalArgumentException("cleanup")
        var frame = 0
        var cleanups = 0
        lateinit var job: Job
        val screen = screenOn(root, "cleanup") {
            if(frame == 0) {
                local.dispose { cleanups++; throw frameFailure }
                val locals = local
                local.dispose {
                    assertEquals(0, locals.size)
                    cleanups++
                    throw cleanupFailure
                }
                job = local { launch { awaitCancellation() } }.value
            }
            if(frame == 1) Spacer(Modifier, "throwing renderer").change {
                object : DslComponent by it {
                    context(backend: DslRootRenderer<RP>, renderParam: RP, mouse: Position)
                    override fun <RP> render() { throw frameFailure }
                }
            }
        }
        render(screen)
        assertTrue(job.isActive)

        frame = 1
        assertSame(frameFailure, assertFailsWith<IllegalStateException> { render(screen) })
        assertEquals(listOf(cleanupFailure), frameFailure.suppressed.toList())
        assertFalse(job.isActive)

        frame = 2
        render(screen)
        assertEquals(2, cleanups)
        screen.close()
    }

    @Test
    fun `a failed overlay build keeps previous locals and pauses input until a successful render`() {
        val root = TestRoot.newRoot()
        root.rect.right = 100.px
        root.rect.bottom = 100.px
        val failure = IllegalStateException("overlay build")
        val clicks = mutableListOf<String>()
        var fails = false
        var oldCleanups = 0
        var discarded = 0
        lateinit var button: DslComponent
        lateinit var oldJob: Job
        lateinit var newJob: Job
        fun click() {
            val rect = button.rect
            val point = Position(rect.left + 1.px, rect.top + 1.px)
            kotlin.context(KeyModifiers(), point) { assertTrue(root.component.mouseDown(MouseButton.LEFT)) }
        }
        fun frame() = kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
        val page = screenOn(root, "page") {
            if(fails) {
                newJob = local { launch { awaitCancellation() } }.value
                local.dispose { discarded++; click() }
            } else {
                oldJob = local { launch { awaitCancellation() } }.value
                local.dispose { oldCleanups++ }
            }
            val label = if(fails) "B" else "A"
            val child = Spacer(Modifier.size(10.px, 10.px), label).clickable { clicks += label }
            button = child.currentComponent()
            if(fails) child.Overlay { throw failure }
        }
        val lower = screenOn(root, "lower") {
            Spacer(Modifier.size(10.px, 10.px), "lower").clickable { clicks += "lower" }
        }
        root.children.collectAll(listOf(page, lower))
        frame()
        click()
        val retained = oldJob

        fails = true
        repeat(2) {
            assertSame(failure, assertFailsWith<IllegalStateException> { frame() })
            click()
            assertFalse(newJob.isActive)
            assertTrue(retained.isActive)
        }
        kotlin.context(KeyModifiers()) { assertFalse(root.component.keyDown(Key.ESCAPE, 0)) }
        assertEquals(listOf("A"), clicks)
        assertEquals(0, oldCleanups)
        assertEquals(2, discarded)

        fails = false
        page.build()
        assertTrue(root.inputPaused, "building alone must not resume input")
        frame()
        click()
        assertEquals(listOf("A", "A"), clicks)
        assertSame(retained, oldJob)
        root.close()
    }

    @Test
    fun `a local property cancels the coroutine it started when it stops being declared`() {
        val root = TestRoot.newRoot()
        var declared = true
        var job: Job? = null

        val screen = screenOn(root, "local") {
            if(declared) { val slot = local { launch { awaitCancellation() } }; job = slot.value }
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(screen)
        render(screen)

        assertNotNull(job, "the initialiser must have run")
        assertTrue(job.isActive, "the coroutine runs while the property is declared")

        declared = false
        render(screen) // frame ends -> the entry is cleared

        assertFalse(job.isActive, "the property's scope is cancelled with it")
    }

    @Test
    fun `failed cache replacement keeps the previous entry and cancels the new local scope`() {
        val root = TestRoot.newRoot()
        var cacheKey = 0
        var cached: StableRW<Job>? = null
        var failedJob: Job? = null
        val initialize: context(DslExecuteContext) CoroutineScope.(Int) -> Job = { key ->
            val job = launch { awaitCancellation() }
            if(key == 1) {
                failedJob = job
                error("cache initialization failed")
            }
            job
        }
        val screen = screenOn(root, "cached") {
            if(cacheKey == 1) {
                assertFailsWith<IllegalStateException> { local.cached(1, init = initialize) }
                cached = local.cached(0, init = initialize)
            } else {
                cached = local.cached(cacheKey, init = initialize)
            }
        }
        val mount = root.children.collect(screen)
        render(screen)
        val original = assertNotNull(cached)
        assertTrue(original.value.isActive)

        cacheKey = 1
        render(screen)
        assertSame(original, cached)
        assertTrue(original.value.isActive)
        assertFalse(assertNotNull(failedJob).isActive)

        cacheKey = 2
        render(screen)
        assertFalse(original.value.isActive)
        root.children.remove(mount)
        screen.close()
    }

    @Test
    fun `a stable property keeps one scope across frames`() {
        val root = TestRoot.newRoot()
        var job: Job? = null

        val screen = screenOn(root, "stable") {
            val slot = stable { launch { awaitCancellation() } }; job = slot.value
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(screen)
        render(screen)
        val first = job
        render(screen)
        val second = job

        assertNotNull(first)
        assertSame(first, second, "an initialiser runs once; re-declaring the property must not restart it")
        assertTrue(first.isActive, "and the coroutine is not cancelled on a frame that still declares it")
    }

    /**
     * `dispose` used to forget the frame stamp every other insertion point writes, so on the second frame
     * its entry looked stale and a cleanup ran under a live screen. Two frames are what exposes it: the
     * first frame's stamp is 0 by coincidence of the frame counter starting at `ULong.MAX_VALUE`.
     */
    @Test
    fun `a local cleanup does not run while the screen still declares it`() {
        val root = TestRoot.newRoot()
        var cleanups = 0

        val screen = screenOn(root, "dispose") {
            local.dispose("cleanup") { cleanups++ }
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(screen)
        render(screen)
        render(screen)

        assertEquals(0, cleanups, "cleanup must not run while the screen is alive and still declaring it")
    }

    @Test
    fun `the stand-alone local coroutine scope is cancelled when its entry is not read`() {
        val root = TestRoot.newRoot()
        var declared = true
        var job: Job? = null

        val screen = screenOn(root, "accessor") {
            if(declared) job = local.coroutineScope.launch { awaitCancellation() }
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(screen)
        render(screen)

        assertNotNull(job)
        assertTrue(job.isActive)

        declared = false
        render(screen)

        assertFalse(job.isActive, "an unread scope entry is cleared, and clearing cancels it")
    }
}
