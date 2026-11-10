package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.context.closeScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.executeContext
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.decorator.tooltip
import io.github.u2894638479.kotlinmcui.dsl.ui.Overlay
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.integration.TestInput
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRenderer
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.align.OverlayAlign
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.prop.value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A failed frame keeps the last complete tree and does not sweep local entries the frame did not reach.
 *
 * These cases mount through a real root and enter through [DslScreen.render], so construction, layout,
 * overlay materialisation and cleanup all run in their production order.
 */
class FailedFrameRecoveryTest {

    private fun screenOn(root: DslRoot, body: DslFunction): DslScreen =
        DslDataStore(TestPlatform, root, "failure", {}, body).dslScreen

    private fun mount(root: DslRoot, screen: DslScreen) {
        root.rect.apply {
            left = 0.px; top = 0.px
            right = 800.px; bottom = 600.px
        }
        root.children.collect(screen)
    }

    private fun render(root: DslRoot) {
        kotlin.context(TestRenderer, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
    }

    private fun snapshot(screen: DslScreen) = screen.children.toList()

    private fun assertSameTree(expected: List<DslComponent>, screen: DslScreen) {
        assertEquals(expected.size, screen.children.size)
        expected.forEachIndexed { index, component ->
            assertSame(component, screen.children[index], "tree entry $index was not restored")
        }
    }

    private fun assertQueryable(screen: DslScreen, component: DslComponent) {
        val found = screen.testHit { it.takeIf { candidate -> candidate.identity == component.identity } }
        assertSame(component, found, "a restored component must stay reachable by identity")
    }

    @Test
    fun `a failed build keeps the last complete frames local state`() {
        val root = TestRoot.newRoot()
        var fail = false
        var inits = 0
        val values = mutableListOf<Int>()
        val marker = IllegalStateException("body failed")

        val body: DslFunction = {
            val counter = local("counter") { inits++; 0 }
            if(fail) throw marker
            values += counter.value
            counter.value += 1
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })
            fail = false
            render(root)

            assertEquals(1, inits, "the failed frame must not dispose an entry it did not replace")
            assertEquals(listOf(0, 1), values)
        } finally {
            root.close()
        }
    }

    @Test
    fun `a body failure restores the previous complete tree`() {
        val root = TestRoot.newRoot()
        var fail = false
        val marker = IllegalStateException("body failed")
        val body: DslFunction = {
            Spacer(Modifier.size(10.px, 10.px), "stable")
            if(fail) throw marker
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            val previous = snapshot(screen)

            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertSameTree(previous, screen)
            assertQueryable(screen, previous.single())
        } finally {
            root.close()
        }
    }

    @Test
    fun `a layout failure restores the previous complete tree`() {
        val root = TestRoot.newRoot()
        var fail = false
        val marker = IllegalStateException("layout failed")
        val body: DslFunction = {
            Spacer(Modifier.size(10.px, 10.px), "stable").change {
                object : DslComponent by it {
                    override fun layoutVertical() {
                        if(fail) throw marker
                        it.layoutVertical()
                    }
                }
            }
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            val previous = snapshot(screen)

            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertSameTree(previous, screen)
            assertQueryable(screen, previous.single())
        } finally {
            root.close()
        }
    }

    @Test
    fun `an overlay failure restores the previous complete tree`() {
        val root = TestRoot.newRoot()
        var fail = false
        val marker = IllegalStateException("overlay failed")
        val body: DslFunction = {
            Spacer(Modifier.size(10.px, 10.px), "stable")
            Overlay(Modifier, OverlayAlign.FixRect(Rect(0.px, 0.px, 20.px, 20.px))) {
                if(fail) throw marker
                Spacer(Modifier.size(10.px, 10.px), "overlay")
            }
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            val previous = snapshot(screen)
            assertEquals(2, previous.size, "the successful frame owns the main tree and its overlay")

            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertSameTree(previous, screen)
            previous.forEach { assertQueryable(screen, it) }
        } finally {
            root.close()
        }
    }

    @Test
    fun `a tooltip materialisation failure restores the previous complete tree`() {
        val root = TestRoot.newRoot()
        var fail = false
        val marker = IllegalStateException("tooltip failed")
        val body: DslFunction = {
            Spacer(Modifier.size(20.px, 20.px), "stable").change { inner -> object : DslComponent by inner { override val focusable get() = true } }.tooltip {
                if(fail) throw marker
                Spacer(Modifier.size(5.px, 5.px), "tip")
            }
        }
        val screen = screenOn(root, body)
        try {
            TestInput._mouse = Position(500.px, 500.px)
            mount(root, screen)
            render(root)
            val target = screen.children.single()
            root.setFocus(target.identity)
            render(root)
            val previous = snapshot(screen)
            assertEquals(2, previous.size, "the successful frame owns the main tree and its tooltip overlay")

            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertSameTree(previous, screen)
            previous.forEach { assertQueryable(screen, it) }
        } finally {
            TestInput._mouse = Position(0.px, 0.px)
            root.close()
        }
    }

    @Test
    fun `a first failed build leaves an empty tree and keeps the failure`() {
        val root = TestRoot.newRoot()
        var fail = true
        val marker = IllegalStateException("first build failed")
        val body: DslFunction = {
            if(fail) throw marker
            Spacer(Modifier.size(10.px, 10.px), "later")
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })
            assertTrue(screen.children.isEmpty())

            fail = false
            render(root)
            assertEquals(1, screen.children.size, "a later successful build publishes its tree")
        } finally {
            root.close()
        }
    }

    @Test
    fun `a render failure after a successful build keeps old and failed-frame locals until the next success`() {
        val root = TestRoot.newRoot()
        var fail = false
        var inits = 0
        var failedOnlyCleanups = 0
        val marker = IllegalStateException("render failed")
        val values = mutableListOf<Int>()

        val body: DslFunction = {
            val counter = local("counter") { inits++; 0 }
            if(fail) local.dispose("failed-only") { failedOnlyCleanups++ }
            values += counter.value
            counter.value += 1
            Spacer(Modifier.size(10.px, 10.px), "stable").change {
                object : DslComponent by it {
                    context(backend: DslRootRenderer<RP>, renderParam: RP)
                    override fun <RP> render() {
                        if(fail) throw marker
                        it.render()
                    }
                }
            }
        }
        val store = DslDataStore(TestPlatform, root, "failure", {}, body)
        val screen = store.dslScreen
        try {
            mount(root, screen)
            render(root)
            assertEquals(1, store.localLifeScope.size)

            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })
            assertEquals(2, store.localLifeScope.size, "a failed frame does not sweep its own or older entries")

            fail = false
            render(root)

            assertEquals(1, inits, "the old local entry is reused, not re-initialised")
            assertEquals(1, failedOnlyCleanups, "the failed-frame-only entry is reclaimed exactly once")
            assertEquals(1, store.localLifeScope.size)
            assertEquals(listOf(0, 1, 2), values)
        } finally {
            root.close()
        }
    }

    @Test
    fun `a failed frame-only entry is also bounded by screen close`() {
        val root = TestRoot.newRoot()
        var fail = false
        var cleanups = 0
        val marker = IllegalStateException("body failed")
        val body: DslFunction = {
            if(fail) local.dispose("failed-only") { cleanups++ }
            Spacer(Modifier.size(10.px, 10.px), "stable")
            if(fail) throw marker
        }
        val store = DslDataStore(TestPlatform, root, "failure", {}, body)
        val screen = store.dslScreen
        try {
            mount(root, screen)
            render(root)
            fail = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })
            assertEquals(1, store.localLifeScope.size)

            screen.close()

            assertEquals(1, cleanups, "close is the other bound on state created by a failed frame")
            assertEquals(0, store.localLifeScope.size)
        } finally {
            root.close()
        }
    }

    @Test
    fun `a sweep cleanup failure drains and does not undo the completed build`() {
        val root = TestRoot.newRoot()
        var declare = true
        var otherCleanups = 0
        val marker = IllegalStateException("sweep failed")
        lateinit var latest: DslComponent

        val body: DslFunction = {
            if(declare) {
                local.dispose("bad") { throw marker }
                local.dispose("other") { otherCleanups++ }
            }
            latest = Spacer(Modifier.size(10.px, 10.px), "stable").currentComponent()
        }
        val store = DslDataStore(TestPlatform, root, "failure", {}, body)
        val screen = store.dslScreen
        try {
            mount(root, screen)
            render(root)

            declare = false
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertSame(latest, screen.children.single(), "cleanup runs after the successful build is published")
            assertEquals(0, store.localLifeScope.size, "every outdated entry is drained even when one throws")
            assertEquals(1, otherCleanups)
        } finally {
            root.close()
        }
    }

    @Test
    fun `a screen closed from inside a failed build is not resurrected`() {
        val root = TestRoot.newRoot()
        var closeInBuild = false
        val marker = IllegalStateException("closed mid-build")
        val body: DslFunction = {
            Spacer(Modifier.size(10.px, 10.px), "stable")
            if(closeInBuild) {
                val ctx = executeContext
                kotlin.context(ctx) { closeScreen() }
                throw marker
            }
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            assertTrue(screen.children.isNotEmpty())

            closeInBuild = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertTrue(screen.isClosed)
            assertTrue(screen.children.isEmpty(), "a dead screen publishes neither the old tree nor its candidates")
            assertFailsWith<IllegalStateException> { render(root) }
        } finally {
            root.close()
        }
    }

    @Test
    fun `a root closed from inside a failed build does not restore the old tree`() {
        val root = TestRoot.newRoot()
        var closeInBuild = false
        val marker = IllegalStateException("root closed mid-build")
        val body: DslFunction = {
            Spacer(Modifier.size(10.px, 10.px), "stable")
            if(closeInBuild) {
                root.close()
                throw marker
            }
        }
        val screen = screenOn(root, body)
        try {
            mount(root, screen)
            render(root)
            assertTrue(screen.children.isNotEmpty())

            closeInBuild = true
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })

            assertTrue(root.isClosed)
            assertTrue(screen.isClosed)
            assertTrue(screen.children.isEmpty(), "closing the owner must not revive its previous tree")
            assertEquals(0, root.ownedScreenCount)
        } finally {
            root.close()
        }
    }
}
