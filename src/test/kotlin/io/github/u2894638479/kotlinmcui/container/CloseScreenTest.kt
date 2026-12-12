package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.context.closeScreen
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.MouseButton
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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CloseScreenTest {
    @Test
    fun `a close click preserves the screen until the host accepts its request`() {
        val root = TestRoot.newRoot()
        root.rect.right = 100.px
        root.rect.bottom = 100.px
        var cleanups = 0
        var accept = false
        var acceptedPage: DslScreen? = null
        val requests = mutableListOf<DslScreen>()
        var job: Job? = null
        val screen = DslDataStore(TestPlatform, root, "close", { page ->
            requests += page
            if(accept) acceptedPage = page
        }) {
            stable.dispose("cleanup") { cleanups++ }
            stable { job = launch { awaitCancellation() } }
            Spacer(Modifier.size(10.px, 10.px), "close").clickable { closeScreen() }
        }.dslScreen
        val mount = root.children.collect(screen)
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
        val rect = screen.children.single().rect
        val mouse = Position(rect.left + 1.px, rect.top + 1.px)
        fun click() = kotlin.context(KeyModifiers(), mouse) {
            assertTrue(root.component.mouseDown(MouseButton.LEFT))
        }

        val running = assertNotNull(job)
        click()
        assertEquals(listOf(screen), requests)
        assertFalse(screen.isClosed)
        assertTrue(screen in root.children)
        assertTrue(running.isActive)
        assertFailsWith<IllegalStateException> { screen.close() }
        assertEquals(0, cleanups)

        accept = true
        click()
        val accepted = assertNotNull(acceptedPage)
        assertSame(screen, accepted)
        root.children.remove(mount)
        accepted.close()

        assertTrue(screen.isClosed)
        assertEquals(1, cleanups)
        assertFalse(running.isActive)
        assertEquals(listOf(screen, screen), requests)
        assertFailsWith<IllegalStateException> { screen.close() }
        assertFailsWith<IllegalStateException> { screen.requestClose() }
        assertFailsWith<IllegalStateException> { screen.build() }
        assertFailsWith<IllegalStateException> {
            kotlin.context(TestBackend, Unit, mouse) { screen.render<Unit>() }
        }
        assertFailsWith<IllegalStateException> { root.children.collect(screen) }
        assertFailsWith<IllegalStateException> { root.children.collectAll(listOf(screen)) }
    }
}
