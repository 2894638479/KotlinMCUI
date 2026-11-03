package io.github.u2894638479.kotlinmcui.container

/**
 * Runs every step of one cleanup and then reports the first failure.
 *
 * Cleanup must not stop at the first throwing callback: later entries, scope cancellation and the
 * backend's close notification must still happen. The first failure stays primary and later ones are
 * attached as suppressed, so the original business exception is what callers see.
 */
internal class CleanupFailures {
    private var primary: Throwable? = null

    fun run(step: () -> Unit) {
        try {
            step()
        } catch(failure: Throwable) {
            val first = primary
            if(first == null) {
                primary = failure
            } else if(failure !== first) {
                first.addSuppressed(failure)
            }
        }
    }

    fun throwIfAny() {
        primary?.let { throw it }
    }
}
