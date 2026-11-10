package io.github.u2894638479.kotlinmcui.component

import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.contains
import io.github.u2894638479.kotlinmcui.math.transform.Transform

/** Reports materialized logical nodes, with decorators contributing geometry around the same node. */
interface InputTraversal {
    fun node(component: DslComponent, children: List<DslComponent>)
    fun withTransform(transform: Transform, block: () -> Unit)
    fun withClip(rect: Rect, block: () -> Unit)
}

internal data class InputNode(
    val component: DslComponent,
    val parent: InputNode?,
    val transform: Transform,
    val inverse: Transform?,
    val clips: List<Pair<Rect, Transform?>>,
    val address: List<Int>,
) {
    val id: DslId get() = component.identity
    fun local(position: Position): Position? = inverse?.mapFinite(position)
    fun admits(position: Position): Boolean = local(position)?.let { it in component.rect } == true &&
        clips.all { (rect, inverse) -> inverse?.mapFinite(position)?.let { it in rect } == true }
    fun path(): List<InputNode> = generateSequence(this) { it.parent }.toList()
}

/** An event-local query, sharing only identity-to-child-index hints across events. */
internal class InputTree private constructor(
    private val roots: List<DslComponent>,
    private val paths: MutableMap<DslId, List<Int>>,
    private val saved: Map<DslId, InputNode>? = null,
) {
    constructor(
        root: DslComponent,
        virtualRoot: Boolean = false,
        includeClosedScreens: Boolean = false,
        paths: MutableMap<DslId, List<Int>> = mutableMapOf(),
    ) : this(
        if (virtualRoot) root.children.filter {
            includeClosedScreens || it !is io.github.u2894638479.kotlinmcui.container.DslScreen || !it.isClosed
        } else listOf(root), paths,
    )

    private class Branch(val node: InputNode, val children: List<DslComponent>)
    private val branches = HashMap<List<Int>, Branch>()
    private val resolved = HashMap<DslId, InputNode>()

    private fun branch(component: DslComponent, parent: InputNode?, address: List<Int>): Branch =
        branches.getOrPut(address) {
            var currentTransform = parent?.transform ?: Transform.empty
            var clips = parent?.clips.orEmpty()
            var result: Branch? = null
            val visitor = object : InputTraversal {
                override fun node(component: DslComponent, children: List<DslComponent>) {
                    check(result == null) { "visitInput must report one logical node" }
                    val node = InputNode(component, parent, currentTransform, currentTransform.inverseOrNull(), clips, address)
                    result = Branch(node, children)
                    resolved[node.id] = node
                }
                override fun withTransform(transform: Transform, block: () -> Unit) {
                    val previous = currentTransform
                    currentTransform = previous * transform
                    try { block() } finally { currentTransform = previous }
                }
                override fun withClip(rect: Rect, block: () -> Unit) {
                    val previous = clips
                    clips = clips + (rect to currentTransform.inverseOrNull())
                    try { block() } finally { clips = previous }
                }
            }
            component.visitInput(visitor)
            checkNotNull(result) { "visitInput must report one logical node" }
        }

    private fun descendants(current: Branch, position: Position?, postorder: Boolean): Sequence<InputNode> = sequence {
        val node = current.node
        if (position != null && node.clips.any { (rect, inverse) ->
            inverse?.mapFinite(position)?.let { it in rect } != true
        }) return@sequence
        if (!postorder) yield(node)
        current.children.forEachIndexed { index, child ->
            yieldAll(descendants(branch(child, node, node.address + index), position, postorder))
        }
        if (postorder) yield(node)
    }

    private fun traverse(position: Position? = null, postorder: Boolean = true): Sequence<InputNode> = sequence {
        roots.forEachIndexed { index, component ->
            yieldAll(descendants(branch(component, null, listOf(index)), position, postorder))
        }
    }

    val nodes: Sequence<InputNode> get() = saved?.values?.asSequence() ?: traverse()
    fun hits(position: Position): Sequence<InputNode> = traverse(position).filter { it.admits(position) }

    operator fun get(id: DslId): InputNode? {
        saved?.let { return it[id] }
        resolved[id]?.let { return it }
        val address = paths[id]
        if (address != null) {
            var parent: InputNode? = null
            var children = roots
            for (depth in address.indices) {
                val component = children.getOrNull(address[depth]) ?: break
                val branch = branch(component, parent, address.take(depth + 1))
                parent = branch.node
                children = branch.children
                if (depth == address.lastIndex && parent.id == id) return parent
            }
            paths.remove(id)
        }
        return traverse(postorder = false).firstOrNull { it.id == id }?.also { remember(it) }
    }

    fun remember(node: InputNode) { paths[node.id] = node.address }

    /** Keep only old targets needed by the imminent commit/cancellation boundary. */
    fun snapshot(ids: Iterable<DslId>): InputTree {
        val targets = LinkedHashMap<DslId, InputNode>()
        ids.forEach { id -> get(id)?.path()?.forEach { targets[it.id] = it } }
        return InputTree(emptyList(), mutableMapOf(), targets)
    }

    /** Validate a candidate without materializing geometry or a second node index. */
    fun validate() {
        val ids = HashSet<DslId>()
        val visitor = object : InputTraversal {
            override fun node(component: DslComponent, children: List<DslComponent>) {
                check(ids.add(component.identity)) { "duplicate materialized input identity: ${component.identity}" }
                children.forEach { it.visitInput(this) }
            }
            override fun withTransform(transform: Transform, block: () -> Unit) = block()
            override fun withClip(rect: Rect, block: () -> Unit) = block()
        }
        roots.forEach { it.visitInput(visitor) }
    }
}

internal fun Transform.mapFinite(position: Position): Position? = (this * position).takeIf {
    it.x.raw.isFinite() && it.y.raw.isFinite()
}
