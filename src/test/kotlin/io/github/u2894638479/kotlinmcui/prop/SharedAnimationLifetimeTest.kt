package io.github.u2894638479.kotlinmcui.prop

import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.session
import io.github.u2894638479.kotlinmcui.dsl.static
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.integration.TestBackend
import io.github.u2894638479.kotlinmcui.integration.TestPlatform
import io.github.u2894638479.kotlinmcui.integration.TestRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Shared animations own a clock, never the screen that first created them.
 *
 * A `session` slot lives on the root, so a screen that renders after the creator closed must still
 * advance it. A `static` slot lives for the process, so a different root must do the same. The root
 * clock is taken once at the root frame's start and reused by every screen mounted there.
 */
class SharedAnimationLifetimeTest {

    private val keyPrefix = "shared-animation-"

    private fun screenOn(root: io.github.u2894638479.kotlinmcui.container.DslRoot, tag: String, body: DslFunction): DslScreen =
        DslDataStore(TestPlatform, root, tag, {}, body).dslScreen

    private fun render(screen: DslScreen) =
        kotlin.context(TestBackend, Unit, Position(0.px, 0.px)) { screen.render<Unit>() }


    @Test
    fun `a root frame advances the root clock once and every screen reuses it`() {
        val root = TestRoot.newRoot()
        val first = TestRoot.screen(root, "first") {}
        val second = TestRoot.screen(root, "second") {}
        var atRoot = 0L
        var atFirst = 0L
        var atSecond = 0L

        root.renderFrame {
            atRoot = root.propertyClock.nowNano()
            first.dataStore.frame { _ -> atFirst = root.propertyClock.nowNano() }
            second.dataStore.frame { _ -> atSecond = root.propertyClock.nowNano() }
        }

        assertTrue(atRoot > 0L)
        assertEquals(atRoot, atFirst, "the first screen must not start a new session frame")
        assertEquals(atRoot, atSecond, "the second screen on the same root frame must see the same instant")
    }

    @Test
    fun `screen timing starts at its own frame while session time stays at the root start`() {
        val root = TestRoot.newRoot()
        val first = TestRoot.screen(root, "first") {}
        val second = TestRoot.screen(root, "second") {}
        try {
            root.renderFrame {
                val rootTime = root.propertyClock.nowNano()
                first.dataStore.frame { finish -> finish() }
                val beforeSecond = System.nanoTime()
                second.dataStore.frame { finish ->
                    val store = second.dataStore
                    assertTrue(store.frameBeginNano >= beforeSecond, "screen metrics must exclude earlier screens")
                    assertTrue(store.frameBeginNano <= System.nanoTime())
                    assertEquals(store.frameBeginNano, store.propertyClock.nowNano(), "local animations use screen time")
                    assertEquals(rootTime, root.propertyClock.nowNano(), "session animations keep one root snapshot")
                    finish()
                }
            }
        } finally {
            root.close()
        }
    }

    @Test
    fun `a direct screen frame advances the root clock when no root frame is running`() {
        val root = TestRoot.newRoot()
        val screen = TestRoot.screen(root, "direct") {}
        val initial = root.propertyClock.nowNano()
        var firstFrame = 0L
        var secondFrame = 0L

        screen.dataStore.frame { _ -> firstFrame = root.propertyClock.nowNano() }
        Thread.sleep(2)
        screen.dataStore.frame { _ -> secondFrame = root.propertyClock.nowNano() }

        assertTrue(firstFrame > initial, "a screen frame outside a root frame starts the root clock")
        assertTrue(secondFrame > firstFrame, "a later direct frame advances it again")
    }

    @Test
    fun `a session animation advances on another screen after its creator closes`() {
        val root = TestRoot.newRoot()
        val key = keyPrefix + "session"
        val writer = screenOn(root, "writer") {
            val animation = session.animatable(60.milliseconds, key = key) { 0.0 }
            animation.value = 100.0
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(writer)
        render(writer)
        writer.close()

        Thread.sleep(120)
        var observed = -1.0
        val reader = screenOn(root, "reader") {
            observed = session.animatable(60.milliseconds, key = key) { 0.0 }.value
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        root.children.collect(reader)
        render(reader)

        assertEquals(100.0, observed, "the session animation follows the root's clock, not the closed screen's")
        root.close()
    }

    @Test
    fun `a static animation advances from another root after the first root closes`() {
        val key = keyPrefix + "static"
        val firstRoot = TestRoot.newRoot()
        val writer = screenOn(firstRoot, "writer") {
            val animation = static.animatable(60.milliseconds, key = key) { 0.0 }
            animation.value = 100.0
            Spacer(Modifier.size(10.px, 10.px), "spacer")
        }
        firstRoot.children.collect(writer)
        render(writer)
        firstRoot.close()

        try {
            Thread.sleep(120)
            val secondRoot = TestRoot.newRoot()
            var observed = -1.0
            val reader = screenOn(secondRoot, "reader") {
                observed = static.animatable(60.milliseconds, key = key) { 0.0 }.value
                Spacer(Modifier.size(10.px, 10.px), "spacer")
            }
            secondRoot.children.collect(reader)
            render(reader)

            assertEquals(100.0, observed, "a static animation uses process time, independent of the first root")
            secondRoot.close()
        } finally {
            DslDataStore.staticPropertyMap.remove(DslId(key))
        }
    }
}
