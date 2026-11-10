package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.container.*
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.*
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.*
import io.github.u2894638479.kotlinmcui.math.rect.center
import io.github.u2894638479.kotlinmcui.modifier.*
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.text.CodePoints
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.nio.file.Path
import kotlin.test.*

class MultiPointerRegressionTest {
    private var previous: (() -> DslPlatformUtils)? = null
    private val roots = mutableListOf<DslRoot>()
    @BeforeEach fun before() { previous = TestRuntime.publish() }
    @AfterEach fun after() {
        try { roots.forEach { it.close() } } finally { TestRuntime.restore(previous) }
    }

    private inner class Surface(body: DslFunction) {
        val root = TestRoot.newRoot().also { roots += it }
        val screen = TestRoot.screen(root, "review", body)
        val handle = root.children.collect(screen)
        init {
            root.rect.apply { left = 0.px; top = 0.px; right = 100.px; bottom = 100.px }
            frame()
        }
        fun frame() = context(TestRenderer, Unit) { root.component.render<Unit>() }
        fun down(kind: PointerKind = PointerKind.TOUCH) = root.dispatchPointer(
            PointerEvent.Down(PointerId(1), kind, at(10, 10), PointerButton.PRIMARY,
                setOf(PointerButton.PRIMARY), kind != PointerKind.TOUCH))
        fun up(x: Int = 10, y: Int = 10) = root.dispatchPointer(
            PointerEvent.Up(PointerId(1), PointerKind.TOUCH, at(x, y), PointerButton.PRIMARY, emptySet(), false))
    }

    private fun DslChild.pointer(block: (PointerEvent) -> PointerResult) = change { inner ->
        object : DslComponent by inner { override fun onPointer(event: PointerEvent) = block(event) }
    }

    private fun at(x: Int, y: Int) = Position(x.px, y.px)
    private class Value<T>(var v: T) : StableRW<T> {
        override fun getValue() = v
        override fun setValue(value: T) { v = value }
    }
    private fun DslChild.acceptPointer(label: String, seen: MutableList<String>) = change { inner ->
        object : DslComponent by inner {
            override fun onPointer(event: PointerEvent): PointerResult {
                if (event is PointerEvent.Down) { seen += label; return PointerResult.HANDLED }
                return PointerResult.IGNORED
            }
        }
    }
    private fun DslChild.acceptScroll(label: String, seen: MutableList<String>) = change { inner ->
        object : DslComponent by inner {
            context(mouse: Position)
            override fun mouseScrollVertical(amount: Double): Double { seen += label; return 0.0 }
        }
    }
    private fun DslChild.acceptDrop(label: String, seen: MutableList<String>) = change { inner ->
        object : DslComponent by inner {
            context(mouse: Position)
            override fun dropFiles(files: Array<Path>): Boolean { seen += label; return true }
        }
    }

    @Test fun `ignored child does not let parent skip later pointer target`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "decoration")
                Spacer(Modifier.size(100.px, 100.px), "target").acceptPointer("target", seen)
            }.acceptPointer("parent", seen)
        }
        h.down()
        assertEquals(listOf("target"), seen)
    }

    @Test fun `ignored child does not let parent skip later scroll target`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "decoration")
                Spacer(Modifier.size(100.px, 100.px), "target").acceptScroll("target", seen)
            }.acceptScroll("parent", seen)
        }
        h.root.dispatchScrollVertical(at(10, 10), 1.0)
        assertEquals(listOf("target"), seen)
    }

    @Test fun `ignored child does not let parent skip later file target`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "decoration")
                Spacer(Modifier.size(100.px, 100.px), "target").acceptDrop("target", seen)
            }.acceptDrop("parent", seen)
        }
        h.root.dispatchDropFiles(at(10, 10), arrayOf(java.nio.file.Paths.get("review.txt")))
        assertEquals(listOf("target"), seen)
    }

    @Test fun `final touch up displacement prevents click without intermediate move`() {
        var clicks = 0
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").clickable { clicks++ } }
        h.down()
        h.up(90, 90)
        assertEquals(0, clicks)
    }

    @Test fun `touch capture focuses a focusable control`() {
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
                override fun onPointer(event: PointerEvent) =
                    if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            } }
        }
        val wanted = h.screen.children.single().identity
        h.down()
        h.up()
        assertEquals(wanted, h.root.state.focused)
    }

    @Test fun `unmount ends preedit on original live component`() {
        val seen = mutableListOf<Boolean>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
                override val preeditArea get() = instance.rect
                override fun preedit(info: PreeditInfo) { seen += info.isEmpty }
            } }
        }
        h.root.setFocus(h.screen.children.single().identity)
        h.root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
        h.root.children.remove(h.handle)
        assertEquals(listOf(false, true), seen)
        assertTrue(h.root.state.preedit.isEmpty)
    }

    @Test fun `close during hover notification stops following down delivery`() {
        lateinit var root: DslRoot
        var downs = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override val highlightable get() = true
                override fun globalHoverChanged(pointerId: PointerId, newHover: DslId?) {
                    if (newHover != null) root.close()
                }
                override fun onPointer(event: PointerEvent): PointerResult {
                    if (event is PointerEvent.Down) downs++
                    return PointerResult.IGNORED
                }
            } }
        }
        root = h.root
        h.down(PointerKind.MOUSE)
        assertTrue(root.isClosed)
        assertEquals(0, downs)
    }

    @Test fun `native editable text accepts typing after touch tap`() {
        val value = Value("")
        val h = Surface { EditableText(Modifier.size(100.px, 100.px), value, id = "edit") }
        h.down()
        h.up()
        h.root.dispatchCharTyped('x')
        assertEquals("x", value.v)
    }

    @Test fun `native editable text discards composition when hidden`() {
        val value = Value("")
        val h = Surface { EditableText(Modifier.size(100.px, 100.px), value, id = "edit") }
        h.root.setFocus(h.screen.children.single().identity)
        h.root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
        assertEquals("ni", value.v)
        h.root.children.remove(h.handle)
        assertEquals("", value.v)
    }

    @Test fun `control mouse focus and typing and small touch click work`() {
        val value = Value("")
        val text = Surface { EditableText(Modifier.size(100.px, 100.px), value, id = "edit") }
        text.down(PointerKind.MOUSE)
        text.root.dispatchCharTyped('x')
        assertEquals("x", value.v)
        var clicks = 0
        val click = Surface { Spacer(Modifier.size(100.px, 100.px), "button").clickable { clicks++ } }
        click.down()
        click.up(11, 11)
        assertEquals(1, clicks)
    }

    @Test fun `tracking stops sibling search and only visits original ancestors`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "decoration")
                Spacer(Modifier.size(100.px, 100.px), "target").pointer {
                    seen += "target:${it::class.simpleName}"
                    when (it) {
                        is PointerEvent.Down -> PointerResult.TRACK
                        is PointerEvent.Up -> PointerResult.HANDLED
                        else -> PointerResult.IGNORED
                    }
                }
                Spacer(Modifier.size(100.px, 100.px), "sibling").acceptPointer("sibling", seen)
            }.pointer {
                seen += "parent:${it::class.simpleName}"
                if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED
            }
            Spacer(Modifier.size(100.px, 100.px), "background").acceptPointer("background", seen)
        }
        h.down()
        assertEquals(listOf("target:Down", "parent:Down"), seen)
        h.up()
        assertEquals(listOf("target:Down", "parent:Down", "target:Up", "parent:Cancel"), seen)
    }

    @Test fun `partially consumed wheel remainder only reaches original ancestors`() {
        for (vertical in listOf(true, false)) {
            val seen = mutableListOf<Pair<String, Double>>()
            fun DslChild.consume(label: String, used: Double) = change { inner -> object : DslComponent by inner {
                private fun consume(amount: Double): Double { seen += label to amount; return amount - used }
                context(mouse: Position)
                override fun mouseScrollVertical(amount: Double) = consume(amount)
                context(mouse: Position)
                override fun mouseScrollHorizontal(amount: Double) = consume(amount)
            } }
            val h = Surface {
                Box(Modifier.size(100.px, 100.px)) {
                    Spacer(Modifier.size(100.px, 100.px), "decoration")
                    Spacer(Modifier.size(100.px, 100.px), "target").consume("target", 3.0)
                    Spacer(Modifier.size(100.px, 100.px), "sibling").consume("sibling", 1.0)
                }.consume("parent", 2.0)
                Spacer(Modifier.size(100.px, 100.px), "background").consume("background", 1.0)
            }
            val remaining = if (vertical) h.root.dispatchScrollVertical(at(10, 10), 10.0)
                else h.root.dispatchScrollHorizontal(at(10, 10), 10.0)
            assertEquals(5.0, remaining)
            assertEquals(listOf("target" to 10.0, "parent" to 7.0), seen)
        }
    }

    @Test fun `touch capture respects focus selected inside the callback`() {
        lateinit var root: DslRoot
        lateinit var wanted: DslId
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
                override fun onPointer(event: PointerEvent): PointerResult {
                    if (event is PointerEvent.Down) { root.setFocus(wanted); return PointerResult.CAPTURE }
                    return PointerResult.IGNORED
                }
            } }
            wanted = Spacer(Modifier.size(100.px, 100.px), "wanted").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
            } }.currentComponent().identity
        }
        root = h.root
        h.down(); h.up()
        assertEquals(wanted, root.state.focused)
    }

    @Test fun `touch scroll does not focus the child button or a focusable ancestor`() {
        lateinit var scroll: StableRW<Scroller>
        lateinit var wanted: DslId
        var clicks = 0
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                scroll = local { Scroller.empty }
                ScrollableColumn(Modifier.size(100.px, 80.px), scroll) {
                    Spacer(Modifier.size(100.px, 40.px), "button").clickable { clicks++ }
                    Spacer(Modifier.size(100.px, 200.px), "tail")
                }
            }.change { inner -> object : DslComponent by inner { override val focusable get() = true } }
            wanted = Spacer(Modifier.size(100.px, 100.px), "wanted").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
            } }.currentComponent().identity
        }
        h.root.setFocus(wanted)
        h.down()
        assertEquals(wanted, h.root.state.focused)
        h.root.dispatchPointer(PointerEvent.Move(PointerId(1), PointerKind.TOUCH, at(10, -20), setOf(PointerButton.PRIMARY), false))
        assertTrue(scroll.getValue().rawScroll > 0)
        h.up(10, -20)
        assertEquals(0, clicks)
        assertEquals(wanted, h.root.state.focused)
    }

    @Test fun `unmount drains pointer composition and focus even when cleanup callbacks throw`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override val focusable get() = true
                override val preeditArea get() = instance.rect
                override fun preedit(info: PreeditInfo) {
                    if (info.isEmpty) { seen += "preedit"; error("preedit") }
                }
                override fun onPointer(event: PointerEvent): PointerResult {
                    if (event is PointerEvent.Cancel) { seen += "cancel"; error("cancel") }
                    return if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                }
            } }
        }
        h.down()
        h.root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
        val failure = assertFailsWith<IllegalStateException> { h.root.children.remove(h.handle) }
        assertEquals("cancel", failure.message)
        assertEquals(listOf("preedit"), failure.suppressed.map { it.message })
        assertEquals(listOf("cancel", "preedit"), seen)
        assertTrue(h.root.children.isEmpty())
        assertNull(h.root.state.focused)
        assertTrue(h.root.state.preedit.isEmpty)
        assertTrue(h.up())
        assertEquals(listOf("cancel", "preedit"), seen)
    }

    @Test fun `final touch tolerance uses root scale`() {
        var clicks = 0
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").clickable { clicks++ } }
        h.root.scale = 2.0
        h.down(); h.up(25, 10)
        assertEquals(1, clicks)
        h.down(); h.up(27, 10)
        assertEquals(1, clicks)
    }

    @Test fun `layout movement does not count as finger movement but final root displacement does`() {
        var offset = 0
        var clicks = 0
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").clickable { clicks++ }.move(offset.px, 0.px) }
        h.root.dispatchPointer(PointerEvent.Down(PointerId(1), PointerKind.TOUCH, at(60, 10), PointerButton.PRIMARY,
            setOf(PointerButton.PRIMARY), false))
        offset = 50; h.frame(); h.up(60, 10)
        assertEquals(1, clicks)
        offset = 0; h.frame(); h.down()
        offset = 50; h.frame(); h.up(60, 10)
        assertEquals(1, clicks)
    }

    @Test fun `hover interruption cancels waiting and captured routes before move or final up`() {
        for (capture in listOf(false, true)) for (final in listOf(false, true)) for (mount in listOf(false, true)) {
            var armed = false
            lateinit var trigger: DslId
            lateinit var interrupt: () -> Unit
            val seen = mutableListOf<String>()
            val h = Surface {
                Spacer(Modifier.size(50.px, 100.px), "trigger").move(50.px, 0.px).change { inner -> object : DslComponent by inner {
                    override val highlightable get() = true
                    override fun globalHoverChanged(pointerId: PointerId, newHover: DslId?) {
                        if (armed && newHover == trigger) { armed = false; interrupt() }
                    }
                } }.also { trigger = it.currentComponent().identity }
                Spacer(Modifier.size(100.px, 100.px), "owner").pointer {
                    seen += it::class.simpleName!!
                    if (it is PointerEvent.Down) {
                        if (capture) PointerResult.CAPTURE else PointerResult.TRACK
                    } else PointerResult.IGNORED
                }.change { inner -> object : DslComponent by inner { override val highlightable get() = true } }
            }
            interrupt = if (mount) ({ h.root.children.collect(TestRoot.screen(h.root, "new") {}) })
                else ({ h.root.children.remove(h.handle) })
            h.down(); armed = true
            if (final) h.up(75, 10) else h.root.dispatchPointer(
                PointerEvent.Move(PointerId(1), PointerKind.TOUCH, at(75, 10), setOf(PointerButton.PRIMARY), false))
            assertEquals(listOf("Down", "Cancel"), seen, "capture=$capture final=$final mount=$mount")
            if (!final) assertTrue(h.up(75, 10))
            assertFalse(h.up(75, 10))
            assertEquals(listOf("Down", "Cancel"), seen)
        }
    }

    @Test fun `directed text and key events resolve only the cached current path`() {
        val visits = IntArray(128)
        val seen = mutableListOf<Char>()
        val h = Surface {
            repeat(visits.size) { index ->
                Spacer(Modifier.size(100.px, 100.px), index).change { inner -> object : DslComponent by inner {
                    override fun visitInput(visitor: InputTraversal) { visits[index]++; inner.visitInput(visitor) }
                    override val focusable get() = index == 100
                    override val preeditArea get() = if (focusable) instance.rect else null
                    override fun charTyped(c: Char): Boolean { seen += c; return true }
                    context(eventModifier: KeyModifiers)
                    override fun keyDown(key: Key, scanCode: Int) = true
                    context(eventModifier: KeyModifiers)
                    override fun keyUp(key: Key, scanCode: Int) = true
                } }
            }
        }
        h.root.setFocus(h.screen.children[100].identity)
        visits.fill(0)
        assertTrue(h.root.dispatchCharTyped('a'))
        assertTrue(h.root.dispatchCharTyped('b'))
        assertTrue(h.root.dispatchKeyDown(Key.ENTER, 0, KeyModifiers()))
        assertTrue(h.root.dispatchKeyUp(Key.ENTER, 0, KeyModifiers()))
        assertTrue(h.root.preeditUsing)
        assertEquals(listOf('a', 'b'), seen)
        assertEquals(5, visits[100])
        assertEquals(5, visits.sum())
    }

    @Test fun `stable capture moves and hit queries short circuit unvisited siblings`() {
        var ownerVisits = 0
        var siblingVisits = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "owner").change { inner -> object : DslComponent by inner {
                override val highlightable get() = true
                override fun visitInput(visitor: InputTraversal) { ownerVisits++; inner.visitInput(visitor) }
                override fun onPointer(event: PointerEvent) = if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            } }
            repeat(128) { index ->
                Spacer(Modifier.size(100.px, 100.px), index).change { inner -> object : DslComponent by inner {
                    override fun visitInput(visitor: InputTraversal) { siblingVisits++; inner.visitInput(visitor) }
                } }
            }
        }
        h.down()
        ownerVisits = 0; siblingVisits = 0
        repeat(20) { h.root.dispatchPointer(PointerEvent.Move(PointerId(1), PointerKind.TOUCH, at(10, 10), setOf(PointerButton.PRIMARY), false)) }
        assertEquals(20, ownerVisits)
        assertEquals(0, siblingVisits)
        val owner = h.screen.children[0]
        assertSame(owner, h.root.component.testHit(at(10, 10)) { it })
        assertEquals(21, ownerVisits)
        assertEquals(0, siblingVisits)
        h.up()
    }

    @Test fun `interrupted claim drains all candidates once when cancel throws`() {
        val seen = mutableListOf<String>()
        lateinit var root: DslRoot
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "child").pointer {
                    when (it) {
                        is PointerEvent.Down -> PointerResult.TRACK
                        is PointerEvent.Move -> {
                            root.children.collect(TestRoot.screen(root, "new") {})
                            PointerResult.CAPTURE
                        }
                        is PointerEvent.Cancel -> { seen += "child"; error("cancel") }
                        else -> PointerResult.IGNORED
                    }
                }
            }.pointer {
                if (it is PointerEvent.Cancel) seen += "parent"
                if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED
            }
        }
        root = h.root
        h.down()
        assertFailsWith<IllegalStateException> { root.dispatchPointer(
            PointerEvent.Move(PointerId(1), PointerKind.TOUCH, at(20, 20), setOf(PointerButton.PRIMARY), false)) }
        assertEquals(listOf("child", "parent"), seen)
        assertEquals(2, root.children.size)
        assertTrue(h.up())
        assertEquals(listOf("child", "parent"), seen)
    }

    @Test fun `cached owner paths follow reordered children and current geometry after commit`() {
        var changed = false
        val samples = mutableListOf<Triple<Boolean, String, Position?>>()
        val h = Surface {
            val generation = changed
            for (key in if (changed) listOf("other", "target") else listOf("target", "other")) {
                val child = Spacer(Modifier.size(100.px, 100.px), key)
                if (key == "target") child.move(if (changed) 50.px else 0.px, 0.px).pointer {
                    samples += Triple(generation, it::class.simpleName!!, it.position)
                    if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                }
            }
        }
        h.down()
        changed = true; h.frame()
        h.root.dispatchPointer(PointerEvent.Move(PointerId(1), PointerKind.TOUCH, at(60, 10), setOf(PointerButton.PRIMARY), false))
        h.up(61, 10)
        assertEquals<List<Triple<Boolean, String, Position?>>>(listOf(Triple(false, "Down", at(10, 10)), Triple(true, "Move", at(10, 10)), Triple(true, "Up", at(11, 10))), samples)
    }

    @Test fun `an explicit clip prunes the child branch but a parent rect does not`() {
        for (clipped in listOf(false, true)) {
            var childVisits = 0
            val h = Surface {
                val parent = Box(Modifier.size(20.px, 20.px)) {
                    Spacer(Modifier.size(100.px, 100.px), "child").change { inner -> object : DslComponent by inner {
                        override fun visitInput(visitor: InputTraversal) { childVisits++; inner.visitInput(visitor) }
                    } }
                }
                if (clipped) parent.scissor()
            }
            childVisits = 0
            val found = h.root.component.testHit(at(50, 10)) { it.takeIf { it === h.screen.children[0].children[0] } }
            if (clipped) { assertNull(found); assertEquals(0, childVisits) }
            else { assertNotNull(found); assertEquals(1, childVisits) }
        }
    }

    @Test fun `cancel callback focus change ends composition on the removed old target`() {
        for (unmount in listOf(false, true)) {
            var show = true
            lateinit var root: DslRoot
            lateinit var wanted: DslId
            val preedits = mutableListOf<Boolean>()
            val h = Surface {
                if (show) Spacer(Modifier.size(100.px, 100.px), "edit").change { inner -> object : DslComponent by inner {
                    override val focusable get() = true
                    override val preeditArea get() = instance.rect
                    override fun preedit(info: PreeditInfo) { preedits += info.isEmpty }
                    override fun onPointer(event: PointerEvent): PointerResult {
                        if (event is PointerEvent.Cancel) root.setFocus(wanted)
                        return if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                    }
                } }
            }
            root = h.root
            root.children.collect(TestRoot.screen(root, "other") {
                wanted = Spacer(Modifier.size(100.px, 100.px), "wanted").change { inner -> object : DslComponent by inner {
                    override val focusable get() = true
                } }.currentComponent().identity
            })
            h.frame(); h.down()
            root.dispatchPreedit(PreeditInfo(listOf(CodePoints.Const("ni")), 0, 2))
            if (unmount) root.children.remove(h.handle) else { show = false; h.frame() }
            assertEquals(listOf(false, true), preedits)
            assertTrue(root.state.preedit.isEmpty)
            assertEquals(wanted, root.state.focused)
            assertTrue(h.up())
        }
    }

    @Test fun `failing final touch up still removes pointing and route state`() {
        var cancellations = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").pointer {
                when (it) {
                    is PointerEvent.Down -> PointerResult.TRACK
                    is PointerEvent.Up -> error("up")
                    is PointerEvent.Cancel -> { cancellations++; PointerResult.IGNORED }
                    else -> PointerResult.IGNORED
                }
            }.change { inner -> object : DslComponent by inner { override val highlightable get() = true } }
        }
        h.down()
        assertTrue(h.screen.children[0].isHovered)
        assertFailsWith<IllegalStateException> { h.up() }
        assertFalse(h.screen.children[0].isHovered)
        assertTrue(h.root.pointerRouter.activeTargets().isEmpty())
        assertFalse(h.up())
        assertEquals(0, cancellations)
    }

    @Test fun `a rejected final candidate can interrupt the remaining ordinary Up callbacks`() {
        lateinit var root: DslRoot
        val seen = mutableListOf<String>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(20.px, 20.px), "child").pointer {
                    when (it) {
                        is PointerEvent.Down -> PointerResult.TRACK
                        is PointerEvent.Cancel -> {
                            seen += "child:Cancel"
                            root.children.collect(TestRoot.screen(root, "new") {})
                            PointerResult.IGNORED
                        }
                        else -> PointerResult.IGNORED
                    }
                }
            }.pointer {
                seen += "parent:${it::class.simpleName}"
                if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED
            }
        }
        root = h.root
        val start = h.screen.children[0].children[0].rect.center
        root.dispatchPointer(PointerEvent.Down(PointerId(1), PointerKind.TOUCH, start, PointerButton.PRIMARY,
            setOf(PointerButton.PRIMARY), false))
        h.up(75, start.y.raw.toInt())
        assertEquals(listOf("parent:Down", "child:Cancel", "parent:Cancel"), seen)
        assertTrue(root.pointerRouter.activeTargets().isEmpty())
    }
}
