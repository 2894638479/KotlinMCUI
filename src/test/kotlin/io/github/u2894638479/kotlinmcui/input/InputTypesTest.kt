package io.github.u2894638479.kotlinmcui.input

import io.github.u2894638479.kotlinmcui.backend.DslRootInput
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import kotlin.test.*

class InputTypesTest {

    @Test
    fun `custom keys must use the extension range`() {
        assertEquals(Key.CUSTOM_RANGE_START, Key.custom(Key.CUSTOM_RANGE_START).code)
        assertFailsWith<IllegalArgumentException> { Key.custom(1) }
    }

    @Test
    fun `standard key codes stay in their documented ranges`() {
        assertTrue(Key.ENTER.code in 1..19)
        assertTrue(Key.LEFT_SHIFT.code in 20..29)
        assertTrue(Key.A.code in 30..55)
        assertTrue(Key.Z.code in 30..55)
        assertTrue(Key.N0.code in 60..69)
        assertTrue(Key.F25.code in 70..94)
    }

    @Test
    fun `pointer button names are platform neutral`() {
        assertEquals(7, PointerButton.entries.size)
        assertEquals(PointerButton.PRIMARY, PointerButton.entries[0])
        assertEquals(PointerButton.BUTTON7, PointerButton.entries[6])
    }

    @Test
    fun `pressure defaults follow the button snapshot`() {
        val position = Position(0.px, 0.px)
        val down = PointerEvent.Down(PointerId(1), PointerKind.PEN, position, PointerButton.PRIMARY, setOf(PointerButton.PRIMARY), true)
        assertEquals(0.5f, down.pressure)
        assertEquals(0f, PointerEvent.Up(down.id, down.kind, position, down.button, emptySet(), true).pressure)
    }
}
