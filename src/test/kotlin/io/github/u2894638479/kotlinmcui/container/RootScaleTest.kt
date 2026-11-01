package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.backend.DslRootScreenFactory
import io.github.u2894638479.kotlinmcui.backend.DslScreenHolder
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.withScale
import io.github.u2894638479.kotlinmcui.integration.TestInput
import io.github.u2894638479.kotlinmcui.integration.TestRenderer
import io.github.u2894638479.kotlinmcui.integration.TestRuntime
import io.github.u2894638479.kotlinmcui.integration.TestUtils
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class RootScaleTest {
    private fun newRoot(): DslRoot {
        lateinit var root: DslRoot
        val factory = DslRootScreenFactory<Unit> { title, body ->
            val store = DslDataStore(TestUtils, root, title, {}, body)
            object : DslScreenHolder<Unit> {
                override val screen = Unit
                override val dslScreen = store.dslScreen
                override fun show() { root.children.collect(dslScreen) }
            }
        }
        root = DslRoot(TestInput, TestRenderer, factory, TestUtils)
        return root
    }

    private fun store(root: DslRoot, body: DslFunction = {}) =
        DslDataStore(TestUtils, root, "scale", {}, body)

    private fun render(root: DslRoot) {
        root.rect.apply { left = 0.px; top = 0.px; right = 800.px; bottom = 600.px }
        kotlin.context(TestRenderer, Unit, Position(0.px, 0.px)) { root.component.render<Unit>() }
    }

    @Test
    fun `a screen can be created before scale but cannot build without explicit initialization`() {
        val root = newRoot()
        var builds = 0
        val store = store(root) { builds++ }
        assertFailsWith<IllegalStateException> { root.scale }
        assertFailsWith<IllegalStateException> { store.scale }
        assertFailsWith<IllegalStateException> { store.dslScreen.build() }
        assertFailsWith<IllegalStateException> { render(root) }
        assertEquals(0, builds)
        root.scale = 1.0
        store.dslScreen.build()
        assertEquals(1, builds)
        assertEquals(1.0, root.component.scale)
        root.close()
    }

    @Test
    fun `invalid scales are rejected without changing an initialized or unset scale`() {
        val root = newRoot()
        val ctx = DslContext(store(root))
        val invalid = doubleArrayOf(0.0, -0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
        for(value in invalid) {
            assertFailsWith<IllegalArgumentException> { root.scale = value }
            assertFailsWith<IllegalStateException> { root.scale }
            assertFailsWith<IllegalArgumentException> { DslScaleContext(value) }
        }
        root.scale = 2.0
        ctx.withScale(2.0) {
            for(value in invalid) {
                assertFailsWith<IllegalArgumentException> { root.scale = value }
                assertFailsWith<IllegalArgumentException> { ctx.withScale(value) { error("invalid block ran") } }
                assertEquals(2.0, ctx.scale)
                assertEquals(2.0, root.scale)
            }
        }
        root.close()
    }

    @Test
    fun `rendererless roots still require independent explicit scales`() {
        val a = DslRoot(TestInput, null, null, TestUtils)
        val b = DslRoot(TestInput, null, null, TestUtils)
        assertFailsWith<IllegalStateException> { store(a).scale }
        a.scale = 1.25
        b.scale = 2.5
        assertEquals(1.25, store(a).scale)
        assertEquals(2.5, store(b).scale)
        a.scale = 3.0
        assertEquals(2.5, store(b).scale)
        a.close()
        b.close()
    }

    @Test
    fun `frames inherit root scale while deferred local scopes capture replacement scale`() {
        val previous = TestRuntime.publish()
        val root = newRoot()
        try {
            val values = mutableListOf<Double>()
            val deferred = mutableListOf<Double>()
            val store = store(root) {
                values += 10.scaled.raw
                withScale(3.0) {
                    values += 10.scaled.raw
                    Box { deferred += 10.scaled.raw }
                }
                values += 10.scaled.raw
                assertEquals(10.0, 10.px.raw)
            }
            root.children.collect(store.dslScreen)
            root.scale = 2.0
            render(root)
            assertEquals(listOf(20.0, 30.0, 20.0), values)
            assertEquals(listOf(30.0), deferred)
            assertEquals(2.0, store.dslScreen.scale)
            values.clear()
            deferred.clear()
            root.scale = 4.0
            render(root)
            assertEquals(listOf(40.0, 30.0, 40.0), values)
            assertEquals(listOf(30.0), deferred)
            assertEquals(4.0, store.dslScreen.scale)
        } finally {
            root.close()
            TestRuntime.restore(previous)
        }
    }

    @Test
    fun `frame scale is stable and exceptions release the frame guard`() {
        val previous = TestRuntime.publish()
        val root = newRoot()
        try {
            root.scale = 2.0
            var fail = true
            val marker = IllegalStateException("frame failure")
            val store = store(root) {
                assertFailsWith<IllegalStateException> { root.scale = 7.0 }
                if(fail) throw marker
            }
            root.children.collect(store.dslScreen)
            assertSame(marker, assertFailsWith<IllegalStateException> { render(root) })
            assertEquals(2.0, root.scale)
            fail = false
            root.scale = 4.0
            render(root)
            assertEquals(4.0, root.scale)
        } finally {
            root.close()
            TestRuntime.restore(previous)
        }
    }

    @Test
    fun `two roots build with their own scale on successive frames`() {
        val previous = TestRuntime.publish()
        val a = newRoot()
        val b = newRoot()
        try {
            val sizesA = mutableListOf<Double>()
            val sizesB = mutableListOf<Double>()
            a.children.collect(store(a) { sizesA += 10.scaled.raw }.dslScreen)
            b.children.collect(store(b) { sizesB += 10.scaled.raw }.dslScreen)
            a.scale = 1.25
            b.scale = 2.5
            render(a)
            render(b)
            a.scale = 3.0
            render(a)
            render(b)
            assertEquals(listOf(12.5, 30.0), sizesA)
            assertEquals(listOf(25.0, 25.0), sizesB)
        } finally {
            a.close()
            b.close()
            TestRuntime.restore(previous)
        }
    }

    @Test
    fun `local scale is restored after an exception`() {
        val root = newRoot()
        val ctx = DslContext(store(root))
        val marker = IllegalStateException("local failure")
        ctx.withScale(2.0) {
            assertSame(marker, assertFailsWith<IllegalStateException> {
                ctx.withScale(3.0) { assertEquals(3.0, ctx.scale); throw marker }
            })
            assertEquals(2.0, ctx.scale)
        }
        assertEquals(0.5, DslScaleContext(0.5).scale)
        root.close()
    }
}
