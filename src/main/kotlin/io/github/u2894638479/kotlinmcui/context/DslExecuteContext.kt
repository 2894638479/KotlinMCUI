package io.github.u2894638479.kotlinmcui.context

import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.dsl.dataStore

@DslContextMarker
interface DslExecuteContext : DslDataStoreContext {
    companion object {
        operator fun invoke(dataStore: DslDataStore) = object: DslExecuteContext {
            override val dataStore = dataStore
        }
        context(ctx: DslDataStoreContext)
        operator fun invoke() = invoke(ctx.dataStore)
    }
}

/** Ask the host to close this screen. The host can keep the screen open. */
context(ctx: DslExecuteContext)
fun closeScreen() = dataStore.dslScreen.requestClose()
