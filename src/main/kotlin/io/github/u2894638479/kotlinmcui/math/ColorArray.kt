package io.github.u2894638479.kotlinmcui.math

/**
 * A compact array of [Color] values backed by an `IntArray`.
 *
 * Use it for per-vertex colours that change every frame: a [size][size] constructor creates the
 * storage once, typed indexing keeps the packed RGBA value intact, and no object is created per
 * element. The raw storage is intentionally not public.
 *
 * Arrays passed to the renderer are borrowed only for the duration of that call.
 */
@JvmInline
public value class ColorArray private constructor(internal val raw: IntArray) {
    /** Allocates [size] transparent black colours. */
    public constructor(size: Int) : this(IntArray(size))

    /** Allocates [size] colours, taking each element from [init]. */
    public constructor(size: Int, init: (Int) -> Color) : this(IntArray(size) { init(it).rgbaInt })

    /** The number of colours. */
    public val size: Int get() = raw.size

    public operator fun get(index: Int): Color = Color(raw[index])
    public operator fun set(index: Int, value: Color) {
        raw[index] = value.rgbaInt
    }
}
