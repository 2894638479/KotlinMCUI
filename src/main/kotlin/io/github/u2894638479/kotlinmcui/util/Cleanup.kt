package io.github.u2894638479.kotlinmcui.util

/** Keep the first failure, giving a directly caught Error priority over ordinary exceptions. */
internal fun Throwable?.withFailure(failure: Throwable): Throwable {
    if(this == null || this === failure) return failure
    if(failure is Error && this !is Error) {
        failure.suppress(this)
        return failure
    }
    suppress(failure)
    return this
}

private fun Throwable.suppress(other: Throwable) {
    if(suppressed.none { it === other } && other.suppressed.none { it === this }) addSuppressed(other)
}

internal inline fun Throwable?.tryCleanup(action: () -> Unit): Throwable? = try {
    action()
    this
} catch(failure: Throwable) {
    withFailure(failure)
}
