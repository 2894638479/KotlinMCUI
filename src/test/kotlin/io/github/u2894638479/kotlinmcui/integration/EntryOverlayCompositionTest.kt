package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.entry.installEntryOverlays
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Composition of the optional entry overlay layer.
 *
 * The generic root starts empty; a backend opts into entry overlays by installing them before pages.
 * Validation must run before the factory creates anything, so a rejected duplicate, misordered or
 * factory-less installation leaves ownership and the child list unchanged.
 */
class EntryOverlayCompositionTest {

    private fun page(root: DslRoot, title: String = "page") =
        TestRoot.screen(root, title) { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    @Test
    fun `a generic root stays empty and has no entry dependency`() {
        val root = DslRoot(input = TestInput, renderer = null, screenFactory = null, rootUtils = TestUtils)
        try {
            root.scale = 1.0
            assertTrue(root.children.isEmpty(), "a root is just its own tree until composition installs layers")
            assertTrue(root.children.isEmpty(), "exposing children does not lazily create an overlay")
            assertFailsWith<IllegalStateException>("entry overlays need a screen factory") {
                installEntryOverlays(root)
            }
            assertEquals(0, root.ownedScreenCount, "the failed install did not create a screen")
        } finally {
            root.close()
        }
    }

    @Test
    fun `installed overlay is mounted through the public root path and reads the root state`() {
        val root = TestRoot.newRoot()
        try {
            assertTrue(root.children.isEmpty())
            val handle = installEntryOverlays(root)

            val overlay = assertIs<DslScreen>(root.children.first())
            assertEquals("Dsl Overlay", overlay.dataStore.title)
            assertSame(root, overlay.dataStore.root)
            assertSame(root.state, overlay.dataStore.rootState, "the public mount stamp binds the overlay to this root")
            assertEquals(1, root.ownedScreenCount)

            val mounted = page(root)
            root.children.collect(mounted)
            assertEquals(
                listOf("Dsl Overlay", "page"),
                root.children.map { (it as DslScreen).dataStore.title },
                "the overlay is installed before the page it must precede",
            )
            assertSame(handle.currentComponent(), root.children.first())
        } finally {
            root.close()
        }
    }

    @Test
    fun `duplicate install is rejected before creating another screen`() {
        val root = TestRoot.newRoot()
        try {
            installEntryOverlays(root)
            val owned = root.ownedScreenCount

            assertFailsWith<IllegalStateException> { installEntryOverlays(root) }

            assertEquals(1, root.children.size)
            assertEquals(owned, root.ownedScreenCount, "the guard runs before the factory creates a screen")
        } finally {
            root.close()
        }
    }

    @Test
    fun `install after a page is rejected without reordering or creating a screen`() {
        val root = TestRoot.newRoot()
        try {
            val mounted = page(root)
            root.children.collect(mounted)

            assertFailsWith<IllegalStateException> { installEntryOverlays(root) }

            assertEquals(listOf("page"), root.children.map { (it as DslScreen).dataStore.title })
            assertEquals(1, root.ownedScreenCount, "no overlay screen was created by the rejected install")
        } finally {
            root.close()
        }
    }

    @Test
    fun `unmounting a handle allows an explicit reinstall while the old screen stays owned`() {
        val root = TestRoot.newRoot()
        try {
            val firstHandle = installEntryOverlays(root)
            val first = assertIs<DslScreen>(firstHandle.currentComponent())

            root.children.remove(firstHandle)
            assertTrue(root.children.isEmpty(), "remove only unmounts the overlay")

            val secondHandle = installEntryOverlays(root)
            assertNotSame(firstHandle, secondHandle)
            assertEquals(2, root.ownedScreenCount, "the previous hidden overlay stays owned until close")
            assertFalse(first.isClosed, "unmounting does not close the screen")
            assertEquals(listOf("Dsl Overlay"), root.children.map { (it as DslScreen).dataStore.title })
        } finally {
            root.close()
        }
    }

    @Test
    fun `install after root close is rejected`() {
        val root = TestRoot.newRoot()
        root.close()

        assertFailsWith<IllegalStateException> { installEntryOverlays(root) }
        assertEquals(0, root.ownedScreenCount)
    }
}
