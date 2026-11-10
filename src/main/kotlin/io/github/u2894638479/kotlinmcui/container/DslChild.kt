package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.util.mapView
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.DslIdContext
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.dsl.DslFunction

/**
 * A mutable wrapper around a [DslComponent] in the child list.
 *
 * Supports the decorator pattern via [change] — wrapping a component's behaviour
 * without changing its identity. The [Group] interface is the managed collection
 * of children used throughout the tree.
 */
class DslChild internal constructor(
    private var component: DslComponent,
    /** Rejects replacing the component; a root's child wrapper is a mount handle, not a tree slot. */
    private val changeGuard: ((DslComponent) -> Unit)? = null,
) {
    fun currentComponent() = component
    fun change(component: DslComponent) = apply {
        changeGuard?.invoke(component)
        this.component = component
    }
    inline fun change(action: (DslComponent)-> DslComponent) = change(action(currentComponent()))

    interface Group: List<DslComponent> {
        fun collect(child: DslComponent): DslChild
        fun collectAll(list: List<DslComponent>)
        fun remove(child: DslChild)
        companion object {
            val empty: Group get() = GroupImpl.empty
        }
    }

    companion object {
        fun Group(): Group = GroupImpl()
        internal fun Group(changeGuard: (DslComponent) -> Unit): Group = GroupImpl(changeGuard)
        fun Group.reverseRead(): Group = object : Group, List<DslComponent> by asReversed() {
            override fun collect(child: DslComponent) = this@reverseRead.collect(child)
            override fun collectAll(list: List<DslComponent>) {
               this@reverseRead.collectAll(list)
            }
            override fun remove(child: DslChild) = this@reverseRead.remove(child)
        }

        internal fun Group.collectPrepared(child: DslChild) {
            (this as GroupImpl).mutList.add(child)
        }

        context(idCtx: DslIdContext, scaleCtx: DslScaleContext)
        inline fun Group.buildThis(ctx:DslContext, function: DslFunction) = context(ctx) {
            ctx.withIdentity(idCtx.identity) {
                ctx.withScale(scaleCtx.scale) {
                    ctx.withChildren(this) {
                        function()
                    }
                }
            }
        }
    }

    private class GroupImpl private constructor(
        val mutList: MutableList<DslChild>,
        private val changeGuard: ((DslComponent) -> Unit)? = null,
    ): Group, List<DslComponent> by mutList.mapView({it.component}){
        constructor():this(mutableListOf())
        constructor(changeGuard: (DslComponent) -> Unit):this(mutableListOf(), changeGuard)
        companion object {
            val empty = GroupImpl(object : AbstractMutableList<DslChild>() {
                override fun set(index: Int, element: DslChild): DslChild { error("empty DslChild.Group") }
                override fun removeAt(index: Int): DslChild { error("empty DslChild.Group") }
                override fun add(index: Int, element: DslChild) {
                    error("empty DslChild.Group: this component takes no children")
                }
                override val size get() = 0
                override fun get(index: Int): DslChild { error("empty DslChild.Group") }
            })
        }

        override fun collect(child: DslComponent) = DslChild(child, changeGuard).also { mutList += it }

        override fun collectAll(list: List<DslComponent>) {
            mutList.addAll(list.map { DslChild(it, changeGuard) })
        }

        override fun remove(child: DslChild) {
            if(!mutList.remove(child)) error("DslChild.Group.remove: cannot find this element")
        }
    }
}