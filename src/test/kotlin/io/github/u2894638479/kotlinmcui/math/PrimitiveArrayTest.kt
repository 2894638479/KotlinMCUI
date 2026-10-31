package io.github.u2894638479.kotlinmcui.math

import kotlin.test.*

class PrimitiveArrayTest {

    @Test
    fun `MeasureArray preserves raw sentinel and finite bit patterns`() {
        val bits = longArrayOf(
            Measure.AUTO.bits,
            Measure.AUTO_MIN.bits,
            0x7FF8000000000123L,
            0x7FF0000000000001L,
            Double.POSITIVE_INFINITY.toRawBits(),
            (-0.0).toRawBits(),
            42.5.toRawBits(),
        )
        val array = MeasureArray(bits.size) { Measure.ofBits(bits[it]) }

        bits.forEachIndexed { index, expected ->
            assertEquals(expected, array[index].bits, "element $index")
        }
    }

    @Test
    fun `MeasureArray setters mutate the reused storage and keep bits`() {
        val array = MeasureArray(3)
        val raw = array.raw

        array[0] = Measure.AUTO
        array[1] = Measure.ofBits(0x7FF8000000000007L)
        array[2] = 12.25.px

        assertSame(raw, array.raw)
        assertEquals(Measure.AUTO.bits, array[0].bits)
        assertEquals(0x7FF8000000000007L, array[1].bits)
        assertEquals(12.25.px, array[2])
    }

    @Test
    fun `MeasureArray supports size and initialiser constructors`() {
        val empty = MeasureArray(0)
        val initialised = MeasureArray(3) { (it * 10).px }

        assertEquals(0, empty.size)
        assertEquals(3, initialised.size)
        assertContentEquals(doubleArrayOf(0.0, 10.0, 20.0), initialised.raw)
    }

    @Test
    fun `ColorArray preserves packed RGBA values`() {
        val packed = intArrayOf(
            Color.RED.rgbaInt,
            Color(1, 2, 3, 4).rgbaInt,
            0xDEADBEEF.toInt(),
            Int.MIN_VALUE,
        )
        val array = ColorArray(packed.size) { Color.ofRGBA(packed[it]) }

        packed.forEachIndexed { index, expected ->
            assertEquals(expected, array[index].rgbaInt, "element $index")
        }
    }

    @Test
    fun `ColorArray setters mutate the reused storage`() {
        val array = ColorArray(2)
        val raw = array.raw

        array[0] = Color(255, 128, 0, 7)
        array[1] = Color.ofRGBA(0xDEADBEEF.toInt())

        assertSame(raw, array.raw)
        assertEquals(0xFF800007.toInt(), array[0].rgbaInt)
        assertEquals(0xDEADBEEF.toInt(), array[1].rgbaInt)
    }

    @Test
    fun `the typed arrays support construction and typed indexing`() {
        val measures = MeasureArray(2)
        val colours = ColorArray(2)
        measures[0] = 1.px
        colours[0] = Color.RED

        assertEquals(2, measures.size)
        assertEquals(2, colours.size)
        assertEquals(1.px, measures[0])
        assertEquals(Color.RED, colours[0])
    }
}
