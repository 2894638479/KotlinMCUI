package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.input.PreeditInfo
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.text.CodePoints
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.assertNull

/**
 * A terminal screen leaves its root's ownership set, and retained root handles stay terminal doors.
 *
 * These cases use stores created directly for a fresh root so they observe the registry itself rather
 * than a second close callback that idempotence would hide anyway.
 */
class OwnedLifecycleRegressionTest {

    private val page: DslFunction = { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    private fun screenOn(
        root: DslRoot,
        title: String,
        onClose: () -> Unit = {},
        body: DslFunction = page,
    ): DslScreen = DslDataStore(TestPlatform, root, title, onClose, body).dslScreen

    @Test
    fun `a closed screen leaves the ownership set but hidden open screens stay owned`() {
        val root = TestRoot.newRoot()
        val closed = screenOn(root, "closed")
        val hidden = screenOn(root, "hidden")
        assertEquals(2, root.ownedScreenCount)

        closed.close()

        assertTrue(closed.isClosed)
        assertFalse(hidden.isClosed)
        assertEquals(1, root.ownedScreenCount, "only the still-open hidden screen remains owned")

        root.close()

        assertEquals(0, root.ownedScreenCount)
        assertTrue(hidden.isClosed, "a hidden open screen is still released at root close")
    }

    @Test
    fun `a failed cleanup or navigation callback still releases the store`() {
        val root = TestRoot.newRoot()
        val cleanupMarker = IllegalStateException("cleanup")
        val failedCleanup = screenOn(root, "cleanup") {
            stable.dispose("bad") { throw cleanupMarker }
        }
        failedCleanup.build()

        assertSame(cleanupMarker, assertFails { failedCleanup.close() })

        assertTrue(failedCleanup.isClosed)
        assertEquals(0, root.ownedScreenCount, "a failed cleanup is still terminal")

        val navigationMarker = IllegalStateException("navigation")
        val failedNavigation = screenOn(root, "navigation", onClose = { throw navigationMarker })
        failedNavigation.build()

        assertSame(navigationMarker, assertFails { failedNavigation.close() })

        assertTrue(failedNavigation.isClosed)
        assertEquals(0, root.ownedScreenCount, "a failed navigation callback is still terminal")
        root.close()
    }

    @Test
    fun `root close cancels the session after a screen cleanup failure`() {
        val root = TestRoot.newRoot()
        val marker = IllegalStateException("screen cleanup")
        val screen = screenOn(root, "bad") {
            stable.dispose("bad") { throw marker }
        }
        screen.build()
        val sessionJob = root.sessionScope.launch { awaitCancellation() }

        assertSame(marker, assertFails { root.close() })

        assertTrue(sessionJob.isCancelled, "the root session is cancelled despite the screen failure")
        assertTrue(root.isClosed)
        assertEquals(0, root.ownedScreenCount)
    }

    @Test
    fun `isClosed is true during cleanup and a reentrant close is idempotent`() {
        val root = TestRoot.newRoot()
        var cleanups = 0
        var backendCloses = 0
        var closedDuringCleanup = false
        lateinit var screen: DslScreen
        screen = screenOn(root, "terminal", onClose = { backendCloses++ }) {
            stable.dispose("cleanup") {
                cleanups++
                closedDuringCleanup = screen.isClosed
                screen.close()
            }
            page()
        }
        screen.build()

        screen.close()

        assertTrue(closedDuringCleanup, "a screen being cleaned up already reports terminal")
        assertEquals(1, cleanups)
        assertEquals(1, backendCloses, "the reentrant close does not navigate twice")
        assertTrue(screen.isClosed)
        assertEquals(0, root.ownedScreenCount)
        root.close()
    }

    @Test
    fun `a retained root component rejects events after close before mutating state`() {
        val root = TestRoot.newRoot()
        root.rect.apply {
            left = 0.px; top = 0.px
            right = 800.px; bottom = 600.px
        }
        val before = DslId("before")
        root.setFocus(before)
        val component = root.component
        root.close()

        val composing = PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2)
        assertFailsWith<IllegalStateException>("IME preedit") { root.dispatchPreedit(composing) }
        assertTrue(root.state.preedit.isEmpty, "a rejected preedit changed no state")

        assertFailsWith<IllegalStateException>("keyboard") {
            context(KeyModifiers()) { root.dispatchKeyDown(Key.DOWN, 0, KeyModifiers()) }
        }
        assertNull(root.state.focused, "a rejected key changed no focus")

        assertFailsWith<IllegalStateException>("pointer") {
            root.dispatchPointer(PointerEvent.Down(PointerId(1), PointerKind.MOUSE, Position(1.px, 1.px), PointerButton.PRIMARY, setOf(PointerButton.PRIMARY), true))
        }
        assertNull(root.state.focused, "a rejected press changed no focus")
    }
}
