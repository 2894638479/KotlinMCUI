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
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * The explicit installer mounts the entry overlay through the root's public child path, before pages.
 *
 * The root itself starts empty; this case fails if the installer stops using the guarded path or if
 * pages are allowed to be mounted before it.
 */
class DslMountPathTest {

    private fun page(root: DslRoot) =
        TestRoot.screen(root, "page") { Spacer(Modifier.size(10.px, 10.px), "spacer") }

    @Test
    fun `the installed overlay is the root's first child`() {
        val root = TestRoot.newRoot()
        try {
            val handle = installEntryOverlays(root)
            val overlay = assertIs<DslScreen>(root.children.first())
            assertEquals("Dsl Overlay", overlay.dataStore.title)
            assertSame(root.state, overlay.dataStore.rootState)
            assertSame(handle.currentComponent(), overlay)

            // The debug overlay reads the page at the fixed position after this layer.
            root.children.collect(page(root))
            assertEquals(
                listOf("Dsl Overlay", "page"),
                root.children.map { (it as DslScreen).dataStore.title },
                "the installer is called before ordinary pages",
            )
        } finally {
            root.close()
        }
    }
}
