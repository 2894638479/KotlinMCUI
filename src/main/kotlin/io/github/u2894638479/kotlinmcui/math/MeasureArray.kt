package io.github.u2894638479.kotlinmcui.math

import kotlin.experimental.ExperimentalTypeInference

/**
 * A compact array of [Measure] values backed by a `DoubleArray`.
 *
 * Use it for geometry that changes every frame: a [size][size] constructor creates the storage once,
 * and typed indexing avoids a temporary `FloatArray` or an `Array<Measure>` for each draw. The raw
 * storage is intentionally not public.
 *
 * Arrays passed to the renderer are borrowed only for the duration of that call.
 */
@JvmInline
public value class MeasureArray private constructor(internal val raw: DoubleArray) {
    /** Allocates [size] zero measures. */
    public constructor(size: Int) : this(DoubleArray(size))

    /** Allocates [size] measures, taking each element from [init]. */
    public constructor(size: Int, init: (Int) -> Measure) : this(DoubleArray(size) { init(it).raw })

    /** The number of measures. */
    public val size: Int get() = raw.size

    public operator fun get(index: Int): Measure = Measure.ofRaw(raw[index])
    public operator fun set(index: Int, value: Measure) {
        raw[index] = value.raw
    }

    @JvmInline
    internal value class Iterator(private val doubleIterator: DoubleIterator) : kotlin.collections.Iterator<Measure> {
        override fun next() = doubleIterator.next().px
        override fun hasNext() = doubleIterator.hasNext()
    }
    internal operator fun iterator(): kotlin.collections.Iterator<Measure> = Iterator(raw.iterator())
    internal fun isEmpty() = raw.isEmpty()
    internal fun isNotEmpty() = raw.isNotEmpty()
    internal fun clone() = MeasureArray(raw.clone())
    internal fun sum() = raw.sum().px
    internal fun average() = raw.average().px
    internal fun first() = raw.first().px
    internal fun last() = raw.last().px
    internal fun firstOrNull() = raw.firstOrNull()?.px
    internal fun lastOrNull() = raw.lastOrNull()?.px
    internal inline fun first(predicate:(Measure) -> Boolean) = raw.first { predicate(Measure.ofRaw(it)) }.px
    internal inline fun last(predicate:(Measure) -> Boolean) = raw.last { predicate(Measure.ofRaw(it)) }.px
    internal inline fun firstOrNull(predicate: (Measure) -> Boolean) = raw.firstOrNull { predicate(Measure.ofRaw(it)) }?.px
    internal inline fun lastOrNull(predicate: (Measure) -> Boolean) = raw.lastOrNull { predicate(Measure.ofRaw(it)) }?.px
    internal inline fun <R> map(transform: (Measure) -> R) = raw.map { transform(Measure.ofRaw(it)) }
    internal inline fun forEach(action:(Measure) -> Unit) = raw.forEach { action(it.px) }
    internal fun getOrNull(index:Int) = raw.getOrNull(index)?.px
    internal fun getOrElse(index:Int,defaultValue:(Int)-> Measure) = raw.getOrElse(index) { defaultValue(it).raw }
    internal val lastIndex get() = raw.lastIndex
    internal val indices get() = raw.indices
    internal fun fill(element: Measure, fromIndex: Int = 0, toIndex: Int = size) = raw.fill(element.raw,fromIndex,toIndex)
    internal fun asSequence() = if(isEmpty()) emptySequence() else Sequence { iterator() }
    internal fun any(predicate: (Measure) -> Boolean) = raw.any { predicate(Measure.ofRaw(it)) }
    internal fun asList(): List<Measure> = object : AbstractList<Measure>(), RandomAccess {
        override val size get() = this@MeasureArray.size
        override fun get(index: Int) = this@MeasureArray[index]
        override fun isEmpty() = this@MeasureArray.isEmpty()
    }

    internal fun toList(): List<Measure> = raw.map { it.px }

    internal inline fun indexOfFirst(predicate: (Measure) -> Boolean): Int = raw.indexOfFirst { predicate(Measure.ofRaw(it)) }

    internal inline fun indexOfLast(predicate: (Measure) -> Boolean): Int = raw.indexOfLast { predicate(Measure.ofRaw(it)) }

    internal fun filter(predicate: (Measure) -> Boolean): MeasureArray {
        val list = raw.filter { predicate(Measure.ofRaw(it)) }
        return MeasureArray(list.size) { i -> list[i].px }
    }

    internal fun contains(element: Measure): Boolean = raw.any { it == element.raw }
}

@OptIn(ExperimentalTypeInference::class)
@OverloadResolutionByLambdaReturnType
@JvmName("sumOfDouble")
internal inline fun MeasureArray.sumOf(selector: (Measure) -> Double) = raw.sumOf { selector(it.px) }
@OptIn(ExperimentalTypeInference::class)
@OverloadResolutionByLambdaReturnType
@JvmName("sumOfInt")
internal inline fun MeasureArray.sumOf(selector: (Measure) -> Int) = raw.sumOf { selector(it.px) }
@OptIn(ExperimentalTypeInference::class)
@OverloadResolutionByLambdaReturnType
@JvmName("sumOfUInt")
internal inline fun MeasureArray.sumOf(selector: (Measure) -> UInt) = raw.sumOf { selector(it.px) }
@OptIn(ExperimentalTypeInference::class)
@OverloadResolutionByLambdaReturnType
@JvmName("sumOfLong")
internal inline fun MeasureArray.sumOf(selector: (Measure) -> Long) = raw.sumOf { selector(it.px) }
