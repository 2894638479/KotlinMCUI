package io.github.u2894638479.kotlinmcui.integration

import io.github.u2894638479.kotlinmcui.backend.DslPlatformUtils
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.dsl.local
import io.github.u2894638479.kotlinmcui.dsl.stable
import io.github.u2894638479.kotlinmcui.dsl.decorator.clickable
import io.github.u2894638479.kotlinmcui.dsl.decorator.move
import io.github.u2894638479.kotlinmcui.dsl.decorator.scissor
import io.github.u2894638479.kotlinmcui.dsl.ui.Box
import io.github.u2894638479.kotlinmcui.dsl.ui.EditableText
import io.github.u2894638479.kotlinmcui.dsl.ui.LazyColumn
import io.github.u2894638479.kotlinmcui.dsl.ui.LazyRow
import io.github.u2894638479.kotlinmcui.dsl.ui.LateBox
import io.github.u2894638479.kotlinmcui.dsl.ui.Row
import io.github.u2894638479.kotlinmcui.dsl.ui.ScrollBarVertical
import io.github.u2894638479.kotlinmcui.dsl.ui.Slider
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.input.KeyModifiers
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.math.Axis
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.contains
import io.github.u2894638479.kotlinmcui.math.rect.height
import io.github.u2894638479.kotlinmcui.math.rect.width
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.modifier.width
import io.github.u2894638479.kotlinmcui.prop.StableRW
import io.github.u2894638479.kotlinmcui.prop.value
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.scroll.scroll
import io.github.u2894638479.kotlinmcui.widget.Colors
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/**
 * Pointer capture is opt-in and routed by stable identity through the current tree.
 *
 * The tree is rebuilt every frame, so a release cannot be found by walking consumers in declaration
 * order: an earlier sibling may consume it, and a decorated control is a different object after the
 * rebuild. The root therefore records the component that actually took the press and delivers the
 * release to that identity through the current ancestor path.
 */
class DslPointerCaptureTest {

    private var previousBackendProvider: (() -> DslPlatformUtils)? = null

    @BeforeEach
    fun setUp() {
        previousBackendProvider = TestRuntime.publish()
        TestUtils.buttonSounds = 0
    }

    @AfterEach
    fun tearDown() { TestRuntime.restore(previousBackendProvider) }

    /** A root-bound screen that stays mounted while the test drives input and frames. */
    private class Harness(body: DslFunction) : AutoCloseable {
        val root: DslRoot = TestRoot.newRoot()
        val screen: DslScreen
        val handle: DslChild

        init {
            root.rect.apply {
                left = 0.px; top = 0.px
                right = 800.px; bottom = 600.px
            }
            TestInput._mouse = Position(0.px, 0.px)
            screen = TestRoot.screen(root, "pointer", body)
            handle = root.children.collect(screen)
            render()
        }

        fun render(mouse: Position = TestInput._mouse) {
            TestInput._mouse = mouse
            context(TestRenderer, Unit, mouse) { root.component.render<Unit>() }
        }

        fun down(button: MouseButton, at: Position): Boolean {
            TestInput._mouse = at
            return context(KeyModifiers(), at) { root.component.mouseDown(button) }
        }

        fun up(button: MouseButton, at: Position): Boolean {
            TestInput._mouse = at
            return context(KeyModifiers(), at) { root.component.mouseUp(button) }
        }

        fun move(at: Position) {
            TestInput._mouse = at
            context(at) { root.component.mouseMove() }
        }

        fun unmount() = root.children.remove(handle)

        override fun close() { if(!root.isClosed) root.close() }
    }

    private class Value(var v: Double) : StableRW<Double> {
        override fun getValue() = v
        override fun setValue(value: Double) { v = value }
    }

    private class ProbeState {
        var down = false
        var cancellations = 0
        var releases = 0
        var onCancel: () -> Unit = {}
    }

    /** A control-shaped component that takes one button and records the coordinates it receives. */
    private fun DslChild.pointerProbe(
        state: ProbeState,
        accepts: MouseButton = MouseButton.LEFT,
        releaseHandled: Boolean = true,
        throwingCancel: Boolean = false,
        onRelease: (Position) -> Unit = {},
    ) = change { inner ->
        object : DslComponent by inner {
            context(eventModifier: KeyModifiers, mouse: Position)
            override fun mouseDown(mouseButton: MouseButton): Boolean {
                if(mouseButton != accepts || mouse !in instance.rect) return inner.mouseDown(mouseButton)
                state.down = true
                instance.dataStore?.root?.capturePointer(mouseButton, instance)
                return true
            }

            context(eventModifier: KeyModifiers, mouse: Position)
            override fun mouseUp(mouseButton: MouseButton): Boolean {
                if(mouseButton != accepts || !state.down) return inner.mouseUp(mouseButton)
                state.down = false
                state.releases++
                onRelease(mouse)
                return releaseHandled
            }

            override fun pointerCancel(mouseButton: MouseButton) {
                inner.pointerCancel(mouseButton)
                if(mouseButton == accepts && state.down) {
                    state.down = false
                    state.cancellations++
                    state.onCancel()
                    if(throwingCancel) error("pointerCancel failed on purpose")
                }
            }
        }
    }

    private fun centerOf(component: DslComponent) = Position(
        component.rect.left + component.rect.width / 2,
        component.rect.top + component.rect.height / 2,
    )

    private fun dragSlider(h: Harness, prop: Value): DslComponent {
        val slider = h.screen.children[0]
        val center = centerOf(slider)
        assertTrue(h.down(MouseButton.LEFT, center), "the slider must take the press that starts its drag")
        return slider
    }

    @Test
    fun `a release after a rebuild reaches the original slider even when an earlier sibling consumes`() {
        val prop = Value(0.25)
        var blocker = false
        var blockerReleases = 0
        val h = Harness {
            if(blocker) {
                Spacer(Modifier.size(100.px, 20.px), id = "blocker").change { inner ->
                    object : DslComponent by inner {
                        context(eventModifier: KeyModifiers, mouse: Position)
                        override fun mouseUp(mouseButton: MouseButton): Boolean {
                            blockerReleases++
                            return true
                        }
                    }
                }
            }
            Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, prop, id = "slider") {}
        }
        val slider = h.screen.children[0]
        val center = centerOf(slider)
        assertTrue(h.down(MouseButton.LEFT, center))

        blocker = true
        h.render(center)
        assertEquals(2, h.screen.children.size, "the new first child is the release-stealing sibling")

        assertTrue(h.up(MouseButton.LEFT, center), "the captured release is still consumed")
        assertEquals(0, blockerReleases, "declaration order must not decide who ends the gesture")
        val released = prop.v
        h.move(Position(slider.rect.right + 400.px, center.y))
        assertEquals(released, prop.v, "the slider's drag ended with the routed release")
    }

    @Test
    fun `failed frame keeps capture attached to the restored tree`() {
        val state = ProbeState()
        var failBuild = false
        val h = Harness {
            if(failBuild) error("failed candidate build")
            Spacer(Modifier.size(80.px, 40.px), id = "target").pointerProbe(state)
        }
        val target = h.screen.children.single()
        val center = centerOf(target)
        assertTrue(h.down(MouseButton.LEFT, center))
        failBuild = true
        assertFailsWith<IllegalStateException> { h.render(center) }
        assertEquals(0, state.cancellations)
        failBuild = false
        assertTrue(h.up(MouseButton.LEFT, center))
        assertEquals(1, state.releases, "the retained old component receives the release")
        assertEquals(0, state.cancellations)
    }

    @Test
    fun `a release outside nested transform and scissor reaches the exact local coordinates`() {
        var releasedAt: Position? = null
        val state = ProbeState()
        val h = Harness {
            Box(Modifier.size(100.px, 60.px)) {
                Spacer(Modifier.size(80.px, 40.px), id = "target").pointerProbe(state) { releasedAt = it }
            }.scissor().move(200.px, 100.px)
        }
        val target = h.screen.children[0].children[0]
        assertTrue(h.down(MouseButton.LEFT, Position(target.rect.left + 10.px + 200.px, target.rect.top + 10.px + 100.px)))

        h.render()
        // Outside the clip (world y is below it) and after a rebuild: transform inversion happens once.
        assertTrue(h.up(MouseButton.LEFT, Position(230.px, 300.px)))
        val local = assertNotNull(releasedAt, "the directed release reached the rebuilt target")
        assertEquals(30.0, local.x.raw, 1e-9, "the translation must be inverted exactly once")
        assertEquals(200.0, local.y.raw, 1e-9)
    }

    @Test
    fun `a right press does not start or end the slider's left drag`() {
        val prop = Value(0.25)
        val h = Harness { Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, prop, id = "slider") {} }
        val slider = dragSlider(h, prop)
        val center = centerOf(slider)

        assertFalse(h.down(MouseButton.RIGHT, center), "a right press is not a slider interaction")
        assertFalse(h.up(MouseButton.RIGHT, center), "a right release is not the slider's release")
        h.move(Position(slider.rect.right - 1.px, center.y))
        assertEquals(1.0, prop.v, "the left drag must still be following the pointer")
        assertTrue(h.up(MouseButton.LEFT, center), "the left release is still captured")
    }

    @Test
    fun `a right release does not end an editable text selection drag`() {
        val h = Harness { EditableText(Modifier.size(100.px, 20.px), id = "editable") }
        val field = h.screen.children[0]
        val center = centerOf(field)
        assertTrue(h.down(MouseButton.LEFT, center))
        assertFalse(h.down(MouseButton.RIGHT, center))
        assertFalse(h.up(MouseButton.RIGHT, center))
        assertTrue(h.up(MouseButton.LEFT, center), "the left selection drag survived the right button")
    }

    @Test
    fun `lazy list key dispatch ignores declared but unmaterialized items`() {
        val keyEvents = IntArray(20)
        val h = Harness {
            LazyColumn(Modifier.size(100.px, 60.px)) {
                for(index in keyEvents.indices) {
                    Spacer(Modifier.size(100.px, 30.px), id = index).change { inner ->
                        object : DslComponent by inner {
                            context(eventModifier: KeyModifiers)
                            override fun keyDown(key: Key, scanCode: Int): Boolean {
                                keyEvents[index]++
                                return index == keyEvents.lastIndex
                            }
                        }
                    }
                }
            }
        }
        val consumed = context(KeyModifiers()) { h.screen.keyDown(Key.A, 0) }
        assertFalse(consumed, "an unbuilt offscreen declaration cannot consume a key")
        assertEquals(0, keyEvents.last(), "offscreen declarations receive no key events")
        assertTrue(keyEvents.take(3).any { it > 0 }, "materialized items remain in the input path")
    }

    @Test
    fun `pointer reconciliation avoids tree traversal without captures`() {
        val state = ProbeState()
        var noPositionVisits = 0
        val h = Harness {
            Spacer(Modifier.size(80.px, 40.px), id = "tracked").pointerProbe(state).change { inner ->
                object : DslComponent by inner {
                    override fun <T> testHit(get: (DslComponent) -> T?): T? {
                        noPositionVisits++
                        return inner.testHit(get)
                    }
                }
            }
        }
        assertEquals(0, noPositionVisits, "a frame without capture does not walk the tree to reconcile owners")
        val target = h.screen.children.single()
        assertTrue(h.down(MouseButton.LEFT, centerOf(target)))
        h.render()
        assertTrue(noPositionVisits > 0, "a captured frame reconciles through the real screen render path")
    }

    @Test
    fun `virtualized LazyColumn cancels a captured owner before release`() {
        val state = ProbeState()
        val events = mutableListOf<String>()
        var firstBodyBuilds = 0
        state.onCancel = { events += "cancel" }
        lateinit var scroller: StableRW<Scroller>
        lateinit var scrollProp: StableRW<Double>
        val h = Harness {
            scroller = local { Scroller.empty }
            scrollProp = local { 0.0 }
            LazyColumn(Modifier.size(100.px, 60.px), scroller, scrollProp) {
                for(index in 0..20) {
                    LateBox(Modifier.size(100.px, 30.px), id = index) {
                        if(index == 0) {
                            firstBodyBuilds++
                            local.dispose(key = index) { events += "dispose" }
                            Spacer(Modifier.size(100.px, 30.px), id = "owner").pointerProbe(state)
                        } else Spacer(Modifier.size(100.px, 30.px), id = "item")
                    }
                }
            }
        }
        val firstItem = h.screen.children.single().children.first()
        val owner = firstItem.children.first()
        val itemIdentity = firstItem.identity
        val ownerIdentity = owner.identity
        assertEquals(1, firstBodyBuilds)
        assertTrue(h.down(MouseButton.LEFT, centerOf(owner)))
        scroller.value.scroll(500.0)
        h.render()
        assertNotNull(h.screen.children.single().children.firstOrNull { it.identity == itemIdentity }, "the item declaration remains in the list")
        assertNull(h.screen.testHit { it.takeIf { component -> component.identity == ownerIdentity } }, "the evicted owner is absent from the materialized tree")
        assertEquals(1, firstBodyBuilds, "lookup must not build the offscreen LateBox again")
        assertEquals(listOf("cancel", "dispose"), events, "capture cancellation precedes local frame cleanup")
        assertEquals(1, state.cancellations)
        assertFalse(h.up(MouseButton.LEFT, centerOf(owner)), "an evicted capture was already canceled")
        assertEquals(0, state.releases)
        assertEquals(1, state.cancellations)
    }

    @Test
    fun `virtualized LazyRow cancels a captured owner before release`() {
        val state = ProbeState()
        lateinit var scroller: StableRW<Scroller>
        lateinit var scrollProp: StableRW<Double>
        val h = Harness {
            scroller = local { Scroller.empty }
            scrollProp = local { 0.0 }
            LazyRow(Modifier.size(60.px, 100.px), scroller, scrollProp) {
                for(index in 0..20) {
                    val item = Spacer(Modifier.size(30.px, 100.px), id = index)
                    if(index == 0) item.pointerProbe(state)
                }
            }
        }
        val first = h.screen.children.single().children.first()
        val identity = first.identity
        assertTrue(h.down(MouseButton.LEFT, centerOf(first)))
        scroller.value.scroll(500.0)
        h.render()
        assertNotNull(h.screen.children.single().children.firstOrNull { it.identity == identity }, "the declaration remains in the list")
        assertNull(h.screen.testHit { it.takeIf { component -> component.identity == identity } }, "the evicted item is absent from the materialized tree")
        assertEquals(1, state.cancellations)
        assertFalse(h.up(MouseButton.LEFT, centerOf(first)), "an evicted capture was already canceled")
        assertEquals(0, state.releases)
        assertEquals(1, state.cancellations)
    }

    @Test
    fun `a right release does not end a scroll bar drag`() {
        lateinit var scrollerProp: StableRW<Scroller>
        val h = Harness {
            Row(Modifier.size(300.px, 100.px)) {
                scrollerProp = local { Scroller.empty }
                LazyColumn(Modifier.size(200.px, 100.px), scrollerProp) {
                    for(i in 1..20) Spacer(Modifier.size(200.px, 30.px), id = i)
                }
                ScrollBarVertical(Modifier.width(10.px), scrollerProp) {}
            }
        }
        h.render()
        val track = h.screen.children[0].children[1].children[0]
        val start = Position(track.rect.left + 1.px, track.rect.top + 1.px)
        assertTrue(h.down(MouseButton.LEFT, start))
        h.down(MouseButton.RIGHT, start)
        h.up(MouseButton.RIGHT, start)
        h.move(Position(start.x, start.y + track.rect.height / 2))
        assertTrue(scrollerProp.value.rawScroll > 0.0, "the left drag must still scroll after a right release")
        assertTrue(h.up(MouseButton.LEFT, start))
    }

    @Test
    fun `cancelPointers clears a slider without value change or sound`() {
        val prop = Value(0.25)
        val h = Harness { Slider(Modifier.size(100.px, 20.px), Axis.Horizontal, prop, id = "slider") {} }
        val slider = dragSlider(h, prop)
        val afterPress = prop.v
        val soundsAfterPress = TestUtils.buttonSounds
        assertTrue(soundsAfterPress > 0, "the press itself played its activation sound")

        h.root.cancelPointers()

        assertEquals(afterPress, prop.v, "canceling must not change the value")
        assertEquals(soundsAfterPress, TestUtils.buttonSounds, "canceling must not play a sound")
        h.move(Position(slider.rect.right - 1.px, centerOf(slider).y))
        assertEquals(afterPress, prop.v, "the canceled drag no longer follows the pointer")
        assertFalse(h.up(MouseButton.LEFT, centerOf(slider)), "a canceled gesture has no release to consume")
    }

    @Test
    fun `a canceled palette does not keep dragging`() {
        lateinit var prop: StableRW<Color>
        val h = Harness {
            val p = local { Color.WHITE }
            prop = p
            Colors.ColorSquare(p, Modifier.size(100.px, 100.px), "square")
        }
        val square = h.screen.children[0]
        val topRight = Position(square.rect.right - 1.px, square.rect.top + 1.px)
        assertTrue(h.down(MouseButton.LEFT, topRight))
        val picked = prop.value

        h.root.cancelPointers()
        h.move(Position(square.rect.left + 1.px, square.rect.bottom - 1.px))

        assertEquals(picked, prop.value, "an explicitly canceled palette keeps the colour it had")
        assertFalse(h.up(MouseButton.LEFT, topRight), "a canceled palette has no release to consume")
    }

    @Test
    fun `an owner removed by a successful rebuild is canceled once before render`() {
        val state = ProbeState()
        var visible = true
        val h = Harness {
            if(visible) Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state)
        }
        val target = h.screen.children[0]
        assertTrue(h.down(MouseButton.LEFT, centerOf(target)))

        visible = false
        h.render()
        assertEquals(1, state.cancellations, "the disappeared owner was told exactly once")
        h.render()
        assertEquals(1, state.cancellations, "the cleared slot is not canceled on every later frame")
        assertEquals(0, state.releases, "no release was invented for the removed owner")
        assertFalse(h.up(MouseButton.LEFT, centerOf(target)))
    }

    @Test
    fun `a repeated press cancels the old interaction before taking the new one`() {
        val state = ProbeState()
        val h = Harness { Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state) }
        val target = h.screen.children[0]
        val center = centerOf(target)

        assertTrue(h.down(MouseButton.LEFT, center))
        assertTrue(h.down(MouseButton.LEFT, center))
        assertEquals(1, state.cancellations, "the first interaction ended when the second press arrived")
        assertTrue(state.down, "the new press is captured")
        assertTrue(h.up(MouseButton.LEFT, center))
        assertEquals(1, state.releases)
        assertFalse(h.up(MouseButton.LEFT, center), "a second release is not delivered again")
        assertEquals(1, state.releases)
    }

    @Test
    fun `a transformed owner receives the release in its own local coordinates`() {
        val state = ProbeState()
        var releasedAt: Position? = null
        val h = Harness {
            Spacer(Modifier.size(80.px, 40.px), id = "drag")
                .pointerProbe(state) { releasedAt = it }
                .move(200.px, 100.px)
        }
        val owner = h.screen.children[0]
        val localPress = Position(owner.rect.left + 10.px, owner.rect.top + 10.px)
        val localRelease = Position(owner.rect.left + 30.px, owner.rect.top + 20.px)
        assertTrue(h.down(MouseButton.LEFT, Position(localPress.x + 200.px, localPress.y + 100.px)))

        assertTrue(h.up(MouseButton.LEFT, Position(localRelease.x + 200.px, localRelease.y + 100.px)))

        val received = assertNotNull(releasedAt, "the transformed owner received its release")
        assertEquals(localRelease.x.raw, received.x.raw, 1e-9, "the owner's own transform is inverted exactly once")
        assertEquals(localRelease.y.raw, received.y.raw, 1e-9)
    }

    @Test
    fun `a found owner that does not handle mouseUp is still not canceled`() {
        val state = ProbeState()
        val h = Harness {
            Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state, releaseHandled = false)
        }
        val target = h.screen.children[0]
        val center = centerOf(target)
        assertTrue(h.down(MouseButton.LEFT, center))

        assertTrue(h.up(MouseButton.LEFT, center), "a captured release is consumed even when the owner returns false")
        assertEquals(1, state.releases, "the release was delivered")
        assertEquals(0, state.cancellations, "returning false means handled-but-unconsumed, not a missing owner")
        assertFalse(h.up(MouseButton.LEFT, center), "the captured release cannot be delivered twice")
    }

    @Test
    fun `an invalid capture leaves the existing owner attached`() {
        val state = ProbeState()
        val h = Harness { Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state) }
        val target = h.screen.children[0]
        val center = centerOf(target)
        assertTrue(h.down(MouseButton.LEFT, center))

        val otherRoot = TestRoot.newRoot()
        val foreign = TestRoot.screen(otherRoot, "foreign") {}
        try {
            assertFailsWith<IllegalArgumentException> {
                h.root.capturePointer(MouseButton.LEFT, foreign)
            }
            assertTrue(h.up(MouseButton.LEFT, center), "the original capture survived the rejected replacement")
            assertEquals(1, state.releases)
            assertEquals(0, state.cancellations)
        } finally {
            otherRoot.close()
        }
    }

    @Test
    fun `cancelPointers drains every owner even when one callback throws`() {
        val throwing = ProbeState()
        val surviving = ProbeState()
        val h = Harness {
            Row(Modifier.size(300.px, 100.px)) {
                Spacer(Modifier.size(100.px, 100.px), id = "throwing")
                    .pointerProbe(throwing, MouseButton.LEFT, throwingCancel = true)
                Spacer(Modifier.size(100.px, 100.px), id = "surviving")
                    .pointerProbe(surviving, MouseButton.RIGHT)
            }
        }
        val row = h.screen.children[0]
        assertTrue(h.down(MouseButton.LEFT, centerOf(row.children[0])))
        assertTrue(h.down(MouseButton.RIGHT, centerOf(row.children[1])))

        assertFailsWith<IllegalStateException> { h.root.cancelPointers() }

        assertEquals(1, throwing.cancellations, "the throwing owner was still detached and canceled")
        assertEquals(1, surviving.cancellations, "a later owner is drained despite an earlier failure")
        assertFalse(throwing.down)
        assertFalse(surviving.down)
        assertFalse(h.up(MouseButton.LEFT, centerOf(row.children[0])))

        h.root.cancelPointers()
        assertEquals(1, throwing.cancellations, "a second cancel does not notify a cleared owner again")
        assertEquals(1, surviving.cancellations)
    }

    @Test
    fun `a palette release after a rebuild is routed to the palette, not a new sibling`() {
        lateinit var prop: StableRW<Color>
        var blocker = false
        val h = Harness {
            if(blocker) {
                Spacer(Modifier.size(100.px, 100.px), id = "blocker").change { inner ->
                    object : DslComponent by inner {
                        context(eventModifier: KeyModifiers, mouse: Position)
                        override fun mouseUp(mouseButton: MouseButton): Boolean = true
                    }
                }
            }
            val p = local { Color.WHITE }
            prop = p
            Colors.ColorSquare(p, Modifier.size(100.px, 100.px), "square")
        }
        val square = h.screen.children[0]
        val press = Position(square.rect.right - 1.px, square.rect.top + 1.px)
        assertTrue(h.down(MouseButton.LEFT, press))
        val picked = prop.value

        blocker = true
        h.render(press)
        assertEquals(2, h.screen.children.size)

        assertTrue(h.up(MouseButton.LEFT, press), "the palette owns the release across the rebuild")
        h.move(centerOf(h.screen.children[1]))
        assertEquals(picked, prop.value, "the palette stopped dragging at the routed release")
    }

    @Test
    fun `screen close cancels before the screen state is disposed`() {
        val state = ProbeState()
        var disposedAfterCancel: Boolean? = null
        val h = Harness {
            Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state)
            stable.dispose("order") { disposedAfterCancel = state.cancellations > 0 }
        }
        val target = h.screen.children[0]
        assertTrue(h.down(MouseButton.LEFT, centerOf(target)))

        h.screen.close()

        assertEquals(1, state.cancellations, "closing the screen ends its captured gesture")
        assertEquals(true, disposedAfterCancel, "pointerCancel ran before the screen's stable state was disposed")
    }

    @Test
    fun `unmounting a screen cancels its captured gesture`() {
        val state = ProbeState()
        val h = Harness { Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state) }
        assertTrue(h.down(MouseButton.LEFT, centerOf(h.screen.children[0])))

        h.unmount()

        assertEquals(1, state.cancellations, "hiding a screen does not leave its gesture in the root")
    }

    @Test
    fun `root close cancels before the screen state is disposed`() {
        val state = ProbeState()
        var disposedAfterCancel: Boolean? = null
        val h = Harness {
            Spacer(Modifier.size(100.px, 100.px), id = "drag").pointerProbe(state)
            stable.dispose("order") { disposedAfterCancel = state.cancellations > 0 }
        }
        assertTrue(h.down(MouseButton.LEFT, centerOf(h.screen.children[0])))

        h.root.close()

        assertEquals(1, state.cancellations)
        assertEquals(true, disposedAfterCancel, "root teardown canceled the gesture before releasing the screen")
    }

    @Test
    fun `closing one screen leaves another screen's captured button alone`() {
        val leftState = ProbeState()
        val rightState = ProbeState()
        val root = TestRoot.newRoot()
        root.rect.apply { left = 0.px; top = 0.px; right = 800.px; bottom = 600.px }
        val first = TestRoot.screen(root, "first") {
            Spacer(Modifier.size(100.px, 100.px), id = "left").pointerProbe(leftState)
        }
        val second = TestRoot.screen(root, "second") {
            Spacer(Modifier.size(100.px, 100.px), id = "right").pointerProbe(rightState, MouseButton.RIGHT)
        }
        val firstHandle = root.children.collect(first)
        root.children.collect(second)
        TestInput._mouse = Position(0.px, 0.px)
        context(TestRenderer, Unit, TestInput._mouse) { root.component.render<Unit>() }

        val target = centerOf(first.children[0])
        assertTrue(context(KeyModifiers(), target) { root.component.mouseDown(MouseButton.LEFT) })
        assertTrue(context(KeyModifiers(), target) { root.component.mouseDown(MouseButton.RIGHT) })
        assertTrue(leftState.down)
        assertTrue(rightState.down)

        first.close()
        root.children.remove(firstHandle)

        assertEquals(1, leftState.cancellations, "only the closing screen's left capture ended")
        assertEquals(0, rightState.cancellations, "the other screen's right capture is independent")
        assertTrue(context(KeyModifiers(), target) { root.component.mouseUp(MouseButton.RIGHT) })
        assertEquals(1, rightState.releases, "the surviving right drag still receives its release")
        root.close()
    }

    @Test
    fun `a clickable still activates on press without owning the release`() {
        var clicks = 0
        val h = Harness {
            Spacer(Modifier.size(100.px, 100.px), id = "click").clickable { clicks++ }
        }
        val button = h.screen.children[0]
        val center = centerOf(button)

        assertTrue(h.down(MouseButton.LEFT, center))
        assertFalse(h.up(MouseButton.LEFT, center), "a press-only click leaves no capture to release")
        assertEquals(1, clicks, "the click fired exactly once on press")
        h.move(Position(center.x + 200.px, center.y))
        assertEquals(1, clicks)
    }
}
