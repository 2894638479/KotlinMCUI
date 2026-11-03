package io.github.u2894638479.kotlinmcui.entry

import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslRoot

/**
 * Mounts the framework's entry overlay screen as a normal child of [root].
 *
 * Call this once immediately after creating the root and before mounting ordinary pages, so the
 * overlay keeps the first position in the child list. The root itself no longer installs this layer:
 * a backend that omits this call keeps a working, empty generic tree but loses entry overlays,
 * including the debug overlay. This is an alpha runtime integration step, not an automatic migration.
 *
 * The call validates the root before creating a screen: the root must be open, `children` must be
 * empty (so a page mounted first is rejected rather than reordered), and [DslRoot.screenFactory] must
 * exist. A duplicate call on a non-empty root therefore creates no screen and changes nothing.
 *
 * @return the mount handle owned by the caller. Removing it through `root.children.remove(handle)`
 * hides the overlay screen without closing it; the screen remains owned by the root. Installing again
 * is allowed once `children` is empty and creates a fresh overlay screen; the previous hidden screen
 * stays owned until it is closed explicitly or the root closes.
 */
fun installEntryOverlays(root: DslRoot): DslChild {
    val children = root.children
    check(children.isEmpty()) {
        "entry overlays must be installed on an empty root, before pages are mounted"
    }
    val factory = root.screenFactory
        ?: error("entry overlays need a root with a screen factory")
    val overlay = factory.create("Dsl Overlay") { DslEntryLoader.overlays() }.dslScreen
    return children.collect(overlay)
}
