package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.container.*
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.*
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.*
import io.github.u2894638479.kotlinmcui.math.rect.*
import io.github.u2894638479.kotlinmcui.math.transform.Transform
import io.github.u2894638479.kotlinmcui.modifier.*
import io.github.u2894638479.kotlinmcui.prop.*
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.*

class MultiPointerTest {
    private var previous: (() -> DslPlatformUtils)? = null
    private val roots = mutableListOf<DslRoot>()
    @BeforeEach fun before() { previous = TestRuntime.publish() }
    @AfterEach fun after() {
        try { roots.forEach { it.close() } } finally { TestRuntime.restore(previous) }
    }

    private class Value<T>(var v: T) : StableRW<T> {
        override fun getValue() = v
        override fun setValue(value: T) { v = value }
    }
    private inner class Surface(body: DslFunction) {
        val root = TestRoot.newRoot().also { roots += it }
        val screen = TestRoot.screen(root, "multi", body)
        val handle = root.children.collect(screen)
        init {
            root.rect.apply { left = 0.px; top = 0.px; right = 100.px; bottom = 100.px }
            frame()
        }
        fun frame() = context(TestRenderer, Unit) { root.component.render<Unit>() }
        fun down(id: Long, at: Position, kind: PointerKind = PointerKind.TOUCH, button: PointerButton = PointerButton.PRIMARY,
                 buttons: Set<PointerButton> = setOf(button), pressure: Float = 0.5f) =
            root.dispatchPointer(PointerEvent.Down(PointerId(id), kind, at, button, buttons, kind != PointerKind.TOUCH, pressure = pressure))
        fun move(id: Long, at: Position, kind: PointerKind = PointerKind.TOUCH, buttons: Set<PointerButton> = setOf(PointerButton.PRIMARY), pressure: Float = 0.5f) =
            root.dispatchPointer(PointerEvent.Move(PointerId(id), kind, at, buttons, kind != PointerKind.TOUCH, pressure = pressure))
        fun up(id: Long, at: Position, kind: PointerKind = PointerKind.TOUCH, button: PointerButton = PointerButton.PRIMARY,
               buttons: Set<PointerButton> = emptySet(), pressure: Float = if (buttons.isEmpty()) 0f else 0.5f) =
            root.dispatchPointer(PointerEvent.Up(PointerId(id), kind, at, button, buttons, kind != PointerKind.TOUCH, pressure = pressure))
        fun cancel(id: Long) = root.dispatchPointer(PointerEvent.Cancel(PointerId(id)))
    }
    private fun at(x: Int, y: Int) = Position(x.px, y.px)
    private fun DslChild.observe(events: MutableList<PointerEvent>, result: (PointerEvent) -> PointerResult) = change { inner ->
        object : DslComponent by inner {
            override fun onPointer(event: PointerEvent): PointerResult { events += event; return result(event) }
        }
    }

    @Test fun `two touches drag different sliders and final samples update independently`() {
        val a = Value(0.0); val b = Value(0.0)
        val h = Surface {
            Column {
                Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, a, id = "a") {}
                Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, b, id = "b") {}
            }
        }
        val sliders = h.screen.children[0].children
        val pa = sliders[0].rect.center; val pb = sliders[1].rect.center
        assertTrue(h.down(1, pa)); assertTrue(h.down(2, pb))
        h.move(1, Position(sliders[0].rect.left, pa.y))
        h.move(2, Position(sliders[1].rect.right, pb.y))
        assertEquals(0.0, a.value); assertEquals(1.0, b.value)
        h.up(1, Position(sliders[0].rect.right, pa.y))
        assertEquals(1.0, a.value)
        h.move(2, Position(sliders[1].rect.left, pb.y))
        assertEquals(0.0, b.value)
        h.up(2, pb)
    }

    @Test fun `busy single pointer control blocks a second touch without changing the first`() {
        val value = Value(0.0)
        val h = Surface { Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, value) {} }
        val rect = h.screen.children[0].rect
        h.down(1, rect.center)
        val before = value.value
        assertTrue(h.down(2, Position(rect.right, rect.center.y)))
        assertEquals(before, value.value)
        assertFalse(h.up(2, rect.center))
        h.move(1, Position(rect.left, rect.center.y))
        assertEquals(0.0, value.value)
        h.up(1, rect.center)
    }

    @Test fun `one mouse keeps one owner across additional buttons`() {
        val a = mutableListOf<PointerEvent>(); val b = mutableListOf<PointerEvent>()
        val h = Surface {
            Row {
                Spacer(Modifier.size(100.px, 100.px), "a").observe(a) { if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED }
                Spacer(Modifier.size(100.px, 100.px), "b").observe(b) { PointerResult.CAPTURE }
            }
        }
        val both = setOf(PointerButton.PRIMARY, PointerButton.SECONDARY)
        h.down(1, at(10, 10), PointerKind.MOUSE)
        h.down(1, at(110, 10), PointerKind.MOUSE, PointerButton.SECONDARY, both)
        h.move(1, at(110, 10), PointerKind.MOUSE, both)
        h.up(1, at(110, 10), PointerKind.MOUSE, buttons = setOf(PointerButton.SECONDARY))
        h.move(1, at(120, 10), PointerKind.MOUSE, setOf(PointerButton.SECONDARY))
        h.up(1, at(120, 10), PointerKind.MOUSE, PointerButton.SECONDARY)
        assertEquals(6, a.size)
        assertTrue(b.isEmpty())
    }

    @Test fun `pen pressure moves at the same position survive transforms and side button release`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "pen").observe(events) {
                if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            }.move(20.px, 30.px)
        }
        h.down(4, at(30, 40), PointerKind.PEN, pressure = 0.1f)
        h.move(4, at(30, 40), PointerKind.PEN, pressure = 0.9f)
        h.down(4, at(30, 40), PointerKind.PEN, PointerButton.SECONDARY, setOf(PointerButton.PRIMARY, PointerButton.SECONDARY), 1f)
        h.up(4, at(30, 40), PointerKind.PEN, PointerButton.SECONDARY, setOf(PointerButton.PRIMARY), 0.7f)
        h.up(4, at(30, 40), PointerKind.PEN)
        assertEquals(at(10, 10), (events[1] as PointerEvent.Move).position)
        assertEquals(0.9f, (events[1] as PointerEvent.Move).pressure)
        assertEquals(0.7f, (events[3] as PointerEvent.Up).pressure)
        assertEquals(0f, (events[4] as PointerEvent.Up).pressure)
    }

    @Test fun `touch click waits for Up and loses to a scrolling parent exactly once`() {
        var clicks = 0
        lateinit var scroller: StableRW<Scroller>
        val childEvents = mutableListOf<PointerEvent>()
        val h = Surface {
            scroller = local { Scroller.empty }
            ScrollableColumn(Modifier.size(100.px, 60.px), scroller) {
                Spacer(Modifier.size(100.px, 40.px), "button").clickable { clicks++ }.change { inner ->
                    object : DslComponent by inner {
                        override fun onPointer(event: PointerEvent): PointerResult { childEvents += event; return inner.onPointer(event) }
                    }
                }
                Spacer(Modifier.size(100.px, 200.px), "content")
            }
        }
        h.down(1, at(20, 20)); assertEquals(0, clicks)
        h.up(1, at(20, 20)); assertEquals(1, clicks)
        childEvents.clear()
        h.down(2, at(20, 30))
        h.move(2, at(20, 10))
        assertEquals(1, childEvents.count { it is PointerEvent.Cancel })
        assertTrue(scroller.value.rawScroll > 0)
        h.up(2, at(20, 5))
        assertEquals(1, clicks)
    }

    @Test fun `waiting candidates observe out of bounds movement but clipped final Up cancels`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Box(Modifier.size(50.px, 50.px)) {
                Spacer(Modifier.size(100.px, 100.px), "child").observe(events) {
                    if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED
                }
            }.scissor()
        }
        h.down(1, at(40, 40)); h.move(1, at(90, 90)); h.up(1, at(90, 90))
        assertEquals(1, events.count { it is PointerEvent.Move })
        assertEquals(0, events.count { it is PointerEvent.Up })
        assertEquals(1, events.count { it is PointerEvent.Cancel })
    }

    @Test fun `capture winner receives claiming Move once and losers receive one Cancel`() {
        val child = mutableListOf<PointerEvent>(); val parent = mutableListOf<PointerEvent>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "child").observe(child) { if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED }
            }.observe(parent) { when (it) { is PointerEvent.Down -> PointerResult.TRACK; is PointerEvent.Move -> PointerResult.CAPTURE; else -> PointerResult.IGNORED } }
        }
        h.down(1, at(10, 10)); h.move(1, at(20, 20)); h.up(1, at(30, 30))
        assertEquals(1, parent.count { it is PointerEvent.Move })
        assertEquals(1, parent.count { it is PointerEvent.Up })
        assertEquals(1, child.count { it is PointerEvent.Cancel })
        assertEquals(0, child.count { it is PointerEvent.Up })
    }

    @Test fun `final waiting Up detaches all candidates before a throwing callback`() {
        val child = mutableListOf<PointerEvent>(); val parent = mutableListOf<PointerEvent>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), "child").observe(child) {
                    if (it is PointerEvent.Up) error("up failed")
                    if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED
                }
            }.observe(parent) { if (it is PointerEvent.Down) PointerResult.TRACK else PointerResult.IGNORED }
        }
        h.down(1, at(10, 10))
        assertFailsWith<IllegalStateException> { h.up(1, at(10, 10)) }
        h.cancel(1)
        assertEquals(0, child.count { it is PointerEvent.Cancel })
        assertEquals(1, parent.count { it is PointerEvent.Cancel })
    }

    @Test fun `Leave clears aggregate pointing while a captured drag continues`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
                if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            }.change { inner -> object : DslComponent by inner { override val highlightable get() = true } }
        }
        val target = h.screen.children[0]
        h.down(1, at(10, 10)); h.down(2, at(10, 10))
        assertTrue(target.isHovered)
        h.root.dispatchPointer(PointerEvent.Leave(PointerId(1)))
        assertTrue(target.isHovered)
        h.root.dispatchPointer(PointerEvent.Leave(PointerId(2)))
        assertFalse(target.isHovered)
        h.frame(); assertFalse(target.isHovered)
        h.move(1, at(20, 20)); h.up(1, at(30, 30)); h.up(2, at(30, 30))
        assertEquals(2, events.count { it is PointerEvent.Leave })
        assertEquals(0, events.count { it is PointerEvent.Cancel })
    }

    @Test fun `removed owner drains the remaining physical sequence instead of hitting background`() {
        val events = mutableListOf<PointerEvent>(); var show = true
        val h = Surface {
            if (show) Spacer(Modifier.size(100.px, 100.px), "front").observe(events) {
                if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            }
        }
        h.down(1, at(10, 10)); show = false; h.frame()
        assertEquals(1, events.count { it is PointerEvent.Cancel })
        assertTrue(h.move(1, at(10, 10)))
        assertTrue(h.up(1, at(10, 10)))
        assertFalse(h.up(1, at(10, 10)))
    }

    @Test fun `failed candidate build preserves the old capture and its live locals`() {
        var fail = false; val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
                if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            }
            if (fail) error("candidate failed")
        }
        h.down(1, at(10, 10)); fail = true
        assertFailsWith<IllegalStateException> { h.frame() }
        h.up(1, at(10, 10))
        assertEquals(1, events.count { it is PointerEvent.Up })
        assertEquals(0, events.count { it is PointerEvent.Cancel })
    }

    @Test fun `invalid pressure cancels an owner and rejects the sample`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
            if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
        } }
        h.down(1, at(10, 10), PointerKind.PEN)
        assertFailsWith<IllegalArgumentException> { h.move(1, at(10, 10), PointerKind.PEN, pressure = Float.NaN) }
        assertEquals(1, events.count { it is PointerEvent.Cancel })
        assertTrue(h.up(1, at(10, 10), PointerKind.PEN))
    }

    @Test fun `illegal subscription on Move cancels and reports a component protocol error`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
            when (it) { is PointerEvent.Down, is PointerEvent.Move -> PointerResult.TRACK; else -> PointerResult.IGNORED }
        } }
        h.down(1, at(10, 10))
        assertFailsWith<IllegalStateException> { h.move(1, at(10, 10)) }
        h.cancel(1)
        assertEquals(1, events.count { it is PointerEvent.Cancel })
    }

    @Test fun `platform entry reentrancy shares a single boundary and cancels the active pointer`() {
        val events = mutableListOf<PointerEvent>(); lateinit var root: DslRoot
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
            if (it is PointerEvent.Down) root.dispatchCharTyped('a')
            PointerResult.IGNORED
        } }
        root = h.root
        assertFailsWith<IllegalStateException> { h.down(1, at(10, 10)) }
        assertEquals(1, events.count { it is PointerEvent.Cancel })
    }

    @Test fun `singular transform cannot admit a new pointer`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").observe(events) { PointerResult.HANDLED }.scale(0.0) }
        assertFalse(h.down(1, at(10, 10)))
        assertTrue(events.isEmpty())
        assertNull(h.screen.children[0].relativeTransform(h.root.component))
    }

    @Test fun `root relative transform composes same node decorators exactly once`() {
        val h = Surface { Spacer(Modifier.size(100.px, 100.px), "target").move(10.px, 20.px).move(30.px, 40.px) }
        assertEquals(at(40, 60), assertNotNull(h.screen.children[0].relativeTransform(h.root.component)) * at(0, 0))
    }
    @Test fun `canvas resets the gesture baseline when contacts join and leave`() {
        val gestures = mutableListOf<Triple<Position, Double, Double>>()
        val h = Surface {
            PointerCanvas(Modifier.size(100.px, 100.px), onGesture = { pan, zoom, angle -> gestures += Triple(pan, zoom, angle) }) {}
        }
        h.down(1, at(20, 50)); h.down(2, at(80, 50))
        assertTrue(gestures.isEmpty())
        h.move(2, at(100, 50))
        assertEquals(at(10, 0), gestures.last().first)
        assertEquals(4.0 / 3, gestures.last().second, 1e-9)
        h.up(2, at(100, 50))
        val count = gestures.size
        h.move(1, at(30, 50))
        assertEquals(count + 1, gestures.size)
        assertEquals(at(10, 0), gestures.last().first)
        assertEquals(1.0, gestures.last().second)
        h.cancel(1)
    }

    @Test fun `inner terminal exception still clears the outer clickable state`() {
        var throwOnUp = true
        var clicks = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override fun onPointer(event: PointerEvent): PointerResult {
                    if (event is PointerEvent.Up && throwOnUp) error("inner Up")
                    return PointerResult.IGNORED
                }
            } }.clickable { clicks++ }
        }
        h.down(1, at(10, 10))
        assertFailsWith<IllegalStateException> { h.up(1, at(10, 10)) }
        throwOnUp = false
        h.down(2, at(10, 10))
        assertEquals(0, clicks)
        assertTrue(h.up(2, at(10, 10)))
        assertEquals(1, clicks)
    }

    @Test fun `callback focus changes are respected when pointer acceptance returns`() {
        lateinit var wanted: io.github.u2894638479.kotlinmcui.identity.DslId
        lateinit var root: DslRoot
        val h = Surface {
            Row {
                Spacer(Modifier.size(50.px, 100.px), "pointer").change { inner -> object : DslComponent by inner {
                    override val focusable get() = true
                    override fun onPointer(event: PointerEvent): PointerResult {
                        if (event is PointerEvent.Down) { root.setFocus(wanted); return PointerResult.CAPTURE }
                        return PointerResult.IGNORED
                    }
                } }
                val other = Spacer(Modifier.size(50.px, 100.px), "wanted").change { inner -> object : DslComponent by inner { override val focusable get() = true } }
                wanted = other.currentComponent().identity
            }
        }
        root = h.root
        h.down(1, h.screen.children[0].children[0].rect.center, PointerKind.MOUSE)
        assertEquals(wanted, h.root.state.focused)
    }

    @Test fun `composition ends on the original target before a new focus can receive text`() {
        val seen = mutableListOf<String>()
        val h = Surface {
            Row {
                for (id in listOf("a", "b")) Spacer(Modifier.size(50.px, 100.px), id).change { inner -> object : DslComponent by inner {
                    override val focusable get() = true
                    override val preeditArea get() = instance.rect
                    override fun preedit(info: PreeditInfo) { seen += "$id:${info.isEmpty}" }
                    override fun charTyped(c: Char): Boolean { seen += "$id:$c"; return true }
                } }
            }
        }
        val children = h.screen.children[0].children
        h.root.setFocus(children[0].identity)
        val text = PreeditInfo(listOf(io.github.u2894638479.kotlinmcui.text.CodePoints.Const("ni")), 0, 2)
        h.root.dispatchPreedit(text)
        h.root.setFocus(children[1].identity)
        h.root.dispatchCharTyped('x')
        assertEquals(listOf("a:false", "a:true", "b:x"), seen)
    }

    @Test fun `closing from Down defers disposal and discards its capture result`() {
        var disposed = false
        var duringCallback = false
        val events = mutableListOf<PointerEvent>()
        lateinit var screen: DslScreen
        val h = Surface {
            local.dispose("lifetime") { disposed = true }
            Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
                if (it is PointerEvent.Down) {
                    screen.close()
                    duringCallback = disposed
                    PointerResult.CAPTURE
                } else PointerResult.IGNORED
            }
        }
        screen = h.screen
        assertTrue(h.down(1, at(10, 10)))
        assertFalse(duringCallback)
        assertTrue(disposed)
        assertTrue(h.up(1, at(10, 10)))
        assertEquals(0, events.count { it is PointerEvent.Up })
    }

    @Test fun `a platform event cannot enter a standalone DSL build callback`() {
        val root = TestRoot.newRoot().also { roots += it }
        val screen = TestRoot.screen(root, "build") { root.dispatchCharTyped('x') }
        assertFailsWith<IllegalStateException> { screen.build() }
        assertTrue(screen.children.isEmpty())
    }

    @Test fun `cleanup callbacks cannot reenter platform dispatch`() {
        var rejected = false
        lateinit var root: DslRoot
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override fun onPointer(event: PointerEvent): PointerResult {
                    if (event is PointerEvent.Cancel) {
                        rejected = try { root.dispatchCharTyped('x'); false } catch (_: IllegalStateException) { true }
                    }
                    return if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                }
            } }
        }
        root = h.root
        h.down(1, at(10, 10))
        h.screen.close()
        assertTrue(rejected)
    }

    @Test fun `relative mapping to a transformed parent excludes the parents own decoration`() {
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(20.px, 20.px), "child").move(10.px, 20.px)
            }.move(30.px, 40.px)
        }
        val parent = h.screen.children[0]
        val child = parent.children[0]
        assertEquals(at(10, 20), assertNotNull(child.relativeTransform(parent)) * at(0, 0))
        assertEquals(at(40, 60), assertNotNull(child.relativeTransform(h.root.component)) * at(0, 0))
    }

    @Test fun `relative queries during a callback reuse the event materialization`() {
        var visits = 0
        lateinit var root: DslRoot
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").change { inner -> object : DslComponent by inner {
                override fun visitInput(visitor: InputTraversal) { visits++; inner.visitInput(visitor) }
                override fun onPointer(event: PointerEvent): PointerResult {
                    instance.relativeTransform(root.component)
                    instance.relativeTransform(root.component)
                    return if (event is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                }
            } }
        }
        root = h.root
        visits = 0
        h.down(1, at(10, 10))
        assertEquals(1, visits)
        visits = 0
        h.move(1, at(20, 20))
        assertEquals(1, visits)
    }

    @Test fun `modal barrier blocks background activation and pointing while pure decoration passes through`() {
        var clicks = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "barrier").modalBarrier()
            Spacer(Modifier.size(100.px, 100.px), "background").clickable { clicks++ }
        }
        val barrier = h.screen.children[0]
        h.down(1, at(10, 10), PointerKind.MOUSE)
        assertEquals(0, clicks)
        assertTrue(barrier.isHovered)
        assertFalse(h.screen.children[1].isHovered)
        assertEquals(0.0, h.root.dispatchScrollVertical(at(10, 10), 1.0))
        assertTrue(h.root.dispatchDropFiles(at(10, 10), emptyArray()))
    }

    @Test fun `a geometry anchor without a tooltip masks older pointers and focused background tips`() {
        var tips = 0
        val h = Surface {
            Row {
                Spacer(Modifier.size(50.px, 100.px), "tip").tooltip { tips++ }.change { inner ->
                    object : DslComponent by inner { override val focusable get() = true }
                }
                Spacer(Modifier.size(50.px, 100.px), "barrier").modalBarrier()
            }
        }
        val tip = h.screen.children[0].children[0]
        h.root.setFocus(tip.identity)
        h.move(1, at(10, 10), PointerKind.MOUSE, emptySet(), 0f)
        h.move(2, at(75, 10), PointerKind.PEN, emptySet(), 0f)
        h.frame()
        assertEquals(0, tips)
        h.root.dispatchPointer(PointerEvent.Leave(PointerId(2)))
        h.frame()
        assertEquals(1, tips)
        h.root.dispatchPointer(PointerEvent.Leave(PointerId(1)))
        h.frame()
        assertEquals(2, tips)
    }

    @Test fun `a tooltip is built only by its owning screen`() {
        var tips = 0
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "tip").tooltip { tips++ }.change { inner ->
                object : DslComponent by inner { override val focusable get() = true }
            }
        }
        val tip = h.screen.children[0]
        h.root.children.collect(TestRoot.screen(h.root, "second") {})
        h.root.setFocus(tip.identity)
        h.frame()
        assertEquals(1, tips)
    }

    @Test fun `a throwing Leave detaches capture and cancels once without activation`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Spacer(Modifier.size(100.px, 100.px), "target").observe(events) {
                if (it is PointerEvent.Leave) error("leave")
                if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
            }
        }
        h.down(1, at(10, 10))
        assertFailsWith<IllegalStateException> { h.root.dispatchPointer(PointerEvent.Leave(PointerId(1))) }
        assertEquals(1, events.count { it is PointerEvent.Cancel })
        assertTrue(h.up(1, at(10, 10)))
        assertEquals(0, events.count { it is PointerEvent.Up })
    }

    @Test fun `touch scrolling recognizes its local axis under a rotated surface`() {
        lateinit var scroll: StableRW<Scroller>
        val h = Surface {
            scroll = local { Scroller.empty }
            ScrollableColumn(Modifier.size(100.px, 60.px), scroll) {
                Spacer(Modifier.size(100.px, 200.px), "content")
            }.rotate(kotlin.math.PI / 2)
        }
        val surface = h.screen.children[0]
        val transform = assertNotNull(surface.relativeTransform(h.root.component))
        val center = surface.rect.center
        val start = transform * center
        val end = transform * Position(center.x, center.y - 20.px)
        h.down(1, start)
        h.move(1, end)
        assertTrue(scroll.value.rawScroll > 0)
        h.up(1, end)
    }

    @Test fun `nested touch scroll gives the first movable direction to its ancestor at an inner boundary`() {
        lateinit var inner: StableRW<Scroller>
        lateinit var outer: StableRW<Scroller>
        val trace = mutableListOf<String>()
        val h = Surface {
            inner = local { Scroller.empty }
            outer = local { Scroller.empty }
            ScrollableColumn(Modifier.size(100.px, 80.px), outer) {
                ScrollableColumn(Modifier.size(100.px, 60.px), inner, id = "inner") {
                    Spacer(Modifier.size(100.px, 200.px), "content")
                }.change { target -> object : DslComponent by target {
                    override fun onPointer(event: PointerEvent): PointerResult = target.onPointer(event).also { trace += "inner:${event::class.simpleName}:$it" }
                } }
                Spacer(Modifier.size(100.px, 200.px), "tail")
            }.change { target -> object : DslComponent by target {
                override fun onPointer(event: PointerEvent): PointerResult = target.onPointer(event).also { trace += "outer:${event::class.simpleName}:$it" }
            } }
        }
        inner.value.rawScroll = 140.0
        inner.value.scroll = 140.0
        h.frame()
        val surface = h.screen.children[0].children[0]
        val start = surface.rect.center
        val end = Position(start.x, start.y - 20.px)
        h.down(1, start)
        h.move(1, end)
        assertEquals(140.0, inner.value.rawScroll)
        assertTrue(outer.value.rawScroll > 0, "trace=$trace outerAfter=${outer.value.spaceAfter()} innerRect=${surface.rect} outerRect=${h.screen.children[0].rect}")
        h.up(1, end)
    }

    @Test fun `a single pointer control keeps its identity through partial releases and can restart its primary action`() {
        val value = Value(0.0)
        val h = Surface { Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, value) {} }
        val rect = h.screen.children[0].rect
        val mid = rect.center
        val right = Position(rect.right, mid.y)
        val left = Position(rect.left, mid.y)
        val both = setOf(PointerButton.PRIMARY, PointerButton.SECONDARY)
        val secondary = setOf(PointerButton.SECONDARY)
        h.down(1, mid, PointerKind.MOUSE)
        h.down(1, mid, PointerKind.MOUSE, PointerButton.SECONDARY, both)
        h.up(1, mid, PointerKind.MOUSE, buttons = secondary)
        val stopped = value.value
        h.move(1, right, PointerKind.MOUSE, secondary)
        assertEquals(stopped, value.value)
        assertTrue(h.down(2, right))
        assertEquals(stopped, value.value, "residual buttons still occupy this single-pointer control")
        h.up(2, right)
        h.down(1, left, PointerKind.MOUSE, PointerButton.PRIMARY, both)
        assertEquals(0.0, value.value)
        h.move(1, right, PointerKind.MOUSE, both)
        assertEquals(1.0, value.value)
        h.up(1, right, PointerKind.MOUSE, buttons = secondary)
        h.up(1, right, PointerKind.MOUSE, PointerButton.SECONDARY)
        h.down(3, left)
        assertEquals(0.0, value.value)
        h.up(3, left)
    }

    @Test fun `nested transformed clip rejects external Down but captured samples keep exact local coordinates`() {
        val events = mutableListOf<PointerEvent>()
        val h = Surface {
            Box(Modifier.size(100.px, 100.px)) {
                Spacer(Modifier.size(200.px, 200.px), "target").observe(events) {
                    if (it is PointerEvent.Down) PointerResult.CAPTURE else PointerResult.IGNORED
                }
            }.scissor().rotate(kotlin.math.PI / 4).scale(1.2, 0.8).shear(0.15, 0.1).perspective(0.001, 0.0005)
        }
        val parent = h.screen.children[0]
        val transform = assertNotNull(parent.relativeTransform(h.root.component))
        val inside = parent.rect.center
        val outside = Position(parent.rect.left - 10.px, inside.y)
        assertFalse(h.down(1, transform * outside))
        assertFalse(h.up(1, transform * outside))
        assertTrue(events.isEmpty())
        assertTrue(h.down(2, transform * inside, PointerKind.PEN, pressure = 0.1f))
        h.move(2, transform * outside, PointerKind.PEN, pressure = 0.9f)
        h.up(2, transform * outside, PointerKind.PEN)
        val move = events.filterIsInstance<PointerEvent.Move>().single()
        assertEquals(outside.x.raw, move.position.x.raw, 1e-3)
        assertEquals(outside.y.raw, move.position.y.raw, 1e-3)
        assertEquals(0.9f, move.pressure)
        assertEquals(1, events.count { it is PointerEvent.Up })
    }

}
