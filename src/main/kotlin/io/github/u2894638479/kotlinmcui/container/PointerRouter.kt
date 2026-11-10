package io.github.u2894638479.kotlinmcui.container

import io.github.u2894638479.kotlinmcui.component.*
import io.github.u2894638479.kotlinmcui.identity.DslId
import io.github.u2894638479.kotlinmcui.input.*
import io.github.u2894638479.kotlinmcui.math.Position

/** Routes retain identities only. Old objects are held by a commit snapshot until cancellation ends. */
internal class PointerRouter(private val root: DslRoot) {
    private sealed interface Route {
        data object Free : Route
        data class Waiting(val candidates: List<DslId>) : Route
        data class Captured(val owner: DslId) : Route
        data object Draining : Route
    }
    private class Pointer(var sample: PointerEvent.Move) {
        var route: Route = Route.Free
        var pointing = true
        var order = 0L
    }
    private val pointers = LinkedHashMap<PointerId, Pointer>()
    private var sequence = 0L
    private var failedTarget: DslId? = null
    private var eventFocusRevision = 0L
    val pointingPosition: Position? get() = pointers.values.filter { it.pointing && it.sample.canHover }.maxByOrNull { it.order }?.sample?.position
    val pointingId: DslId? get() = pointers.entries.filter { it.value.pointing }.maxByOrNull { it.value.order }?.key?.let { root.state.hovered(it) }
    fun tree(includeClosedScreens: Boolean = false): InputTree =
        root.routingQuery?.takeUnless { includeClosedScreens }
            ?: InputTree(root.component, virtualRoot = true, includeClosedScreens = includeClosedScreens,
                paths = if (includeClosedScreens) mutableMapOf() else root.inputPaths)
    fun activeTargets(): List<DslId> = pointers.flatMap { (id, pointer) ->
        pointer.route.ids() + listOfNotNull(root.state.hovered(id))
    }
    private fun Route.ids(): List<DslId> = when (this) {
        is Route.Waiting -> candidates
        is Route.Captured -> listOf(owner)
        else -> emptyList()
    }
    private fun cancel(id: PointerId, ids: List<DslId>, tree: InputTree) {
        val failures = CleanupFailures()
        ids.distinct().forEach { target ->
            failures.run { tree[target]?.component?.onPointer(PointerEvent.Cancel(id)) }
        }
        failures.throwIfAny()
    }
    private fun detach(pointer: Pointer): List<DslId> = pointer.route.ids().also {
        pointer.route = if (pointer.sample.buttons.isEmpty()) Route.Free else Route.Draining
    }

    fun dispatch(incoming: PointerEvent): Boolean {
        failedTarget = null
        eventFocusRevision = root.focusRevision
        val tree = tree()
        val pointer = pointers[incoming.id]
        if (incoming is PointerEvent.Cancel) {
            pointers.remove(incoming.id)
            val failures = CleanupFailures()
            failures.run { pointer?.let { cancel(incoming.id, detach(it), tree) } }
            failures.run { root.state.setHovered(incoming.id, null) }
            failures.throwIfAny()
            return pointer?.route != Route.Free && pointer != null
        }
        if (incoming is PointerEvent.Leave) {
            if (pointer == null || !pointer.pointing) return false
            pointer.pointing = false
            val targets = pointer.route.ids().ifEmpty { listOfNotNull(root.state.hovered(incoming.id)) }
            val failures = CleanupFailures()
            failures.run { root.state.setHovered(incoming.id, null) }
            targets.distinct().forEach { id -> failures.run { tree[id]?.component?.onPointer(incoming) } }
            try { failures.throwIfAny() } catch (failure: Throwable) {
                try { cancel(incoming.id, detach(pointer), tree) } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
                throw failure
            }
            return targets.isNotEmpty()
        }
        val sample = when (incoming) {
            is PointerEvent.Down -> PointerEvent.Move(incoming.id, incoming.kind, incoming.position, incoming.buttons.toSet(), incoming.canHover, incoming.modifiers, incoming.pressure)
            is PointerEvent.Up -> PointerEvent.Move(incoming.id, incoming.kind, incoming.position, incoming.buttons.toSet(), incoming.canHover, incoming.modifiers, incoming.pressure)
            is PointerEvent.Move -> incoming.copy(buttons = incoming.buttons.toSet())
        }
        val event = when (incoming) {
            is PointerEvent.Down -> incoming.copy(buttons = sample.buttons)
            is PointerEvent.Up -> incoming.copy(buttons = sample.buttons)
            else -> sample
        }
        val oldButtons = pointer?.sample?.buttons.orEmpty()
        val buttonsValid = when (event) {
            is PointerEvent.Down -> event.button !in oldButtons && sample.buttons == oldButtons + event.button
            is PointerEvent.Up -> event.button in oldButtons && sample.buttons == oldButtons - event.button
            else -> sample.buttons == oldButtons
        }
        val valid = sample.position.x.raw.isFinite() && sample.position.y.raw.isFinite() &&
            sample.pressure.isFinite() && sample.pressure in 0f..1f &&
            (sample.buttons.isNotEmpty() || sample.pressure == 0f) &&
            (pointer == null || (pointer.sample.kind == sample.kind && pointer.sample.canHover == sample.canHover)) &&
            buttonsValid
        // A release from an already ended native sequence is harmless and cannot acquire a target.
        if (event is PointerEvent.Up && (pointer == null || oldButtons.isEmpty() && event.buttons.isEmpty())) return false
        if (!valid) {
            val failure = IllegalArgumentException("invalid pointer sample: $event")
            pointer?.let {
                if (buttonsValid) it.sample = it.sample.copy(buttons = sample.buttons)
                it.pointing = false
                try { cancel(event.id, detach(it), tree) } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
                try { root.state.setHovered(event.id, null) } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            }
            throw failure
        }
        val current = pointer ?: Pointer(sample).also { pointers[event.id] = it }
        current.sample = sample
        current.pointing = true
        current.order = ++sequence
        val ended = HashSet<DslId>()
        var terminalCandidates = emptyList<DslId>()
        var dispatchFailure: Throwable? = null
        try {
            updateHover(event.id, current, tree)
            val consumed = if (root.inputInterrupted) true else when (val route = current.route) {
                Route.Draining -> true
                Route.Free -> when (event) {
                    is PointerEvent.Down -> begin(current, event, tree)
                    is PointerEvent.Move -> spatialMove(event, tree)
                    else -> false
                }
                is Route.Captured -> {
                    val node = tree[route.owner]
                    if (event is PointerEvent.Up && sample.buttons.isEmpty()) {
                        current.route = Route.Free
                    }
                    if (node?.local(sample.position) == null) {
                        current.route = if (sample.buttons.isEmpty()) Route.Free else Route.Draining
                        ended.add(route.owner)
                        cancel(event.id, listOf(route.owner), tree)
                    } else {
                        if (event is PointerEvent.Up && sample.buttons.isEmpty()) ended.add(route.owner)
                        val result = deliver(node, event)
                        requireResult(result, event, captured = true)
                    }
                    true
                }
                is Route.Waiting -> {
                    if (event is PointerEvent.Up && sample.buttons.isEmpty()) {
                        terminalCandidates = route.candidates
                        current.route = Route.Free
                        for (id in route.candidates) {
                            val node = tree[id]
                            ended.add(id)
                            if (node == null || !node.admits(sample.position)) {
                                cancel(event.id, listOf(id), tree)
                                if (root.inputInterrupted) break
                                continue
                            }
                            val result = deliver(node, event)
                            requireResult(result, event)
                            if (result == PointerResult.HANDLED) {
                                focus(node, event)
                                break
                            }
                            if (root.inputInterrupted) break
                        }
                        val remaining = route.candidates.filterNot { it in ended }
                        ended.addAll(remaining)
                        cancel(event.id, remaining, tree)
                    } else {
                        for (id in route.candidates) {
                            val node = tree[id] ?: continue
                            if (node.local(sample.position) == null) {
                                val exiting = detach(current)
                                ended.addAll(exiting)
                                cancel(event.id, exiting, tree)
                                break
                            }
                            val result = deliver(node, event)
                            requireResult(result, event)
                            if (root.inputInterrupted) break
                            if (result == PointerResult.CAPTURE) {
                                current.route = Route.Captured(id)
                                focus(node, event)
                                cancel(event.id, route.candidates.filter { it != id }, tree)
                                break
                            }
                            if (result == PointerResult.HANDLED) break
                        }
                    }
                    true
                }
            }
            if (root.inputInterrupted) {
                val exiting = detach(current).filterNot { it in ended }
                ended.addAll(exiting)
                cancel(event.id, exiting, tree)
            }
            return consumed
        } catch (failure: Throwable) {
            dispatchFailure = failure
            try { cancel(event.id, (detach(current) + terminalCandidates + listOfNotNull(failedTarget)).distinct().filterNot { it in ended }, tree) }
            catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        } finally {
            if (sample.buttons.isEmpty()) {
                current.route = Route.Free
                if (!sample.canHover) {
                    pointers.remove(event.id)
                    try { root.state.setHovered(event.id, null) } catch (cleanup: Throwable) {
                        if (dispatchFailure == null) throw cleanup else dispatchFailure.addSuppressed(cleanup)
                    }
                }
            }
        }
    }

    private fun deliver(node: InputNode, event: PointerEvent): PointerResult {
        val local = event.position?.let { node.local(it) ?: return PointerResult.IGNORED }
        tree().remember(node)
        failedTarget = node.id
        return node.component.onPointer(local?.let { event.at(it) } ?: event)
    }

    private fun requireResult(result: PointerResult, event: PointerEvent, captured: Boolean = false) {
        check(result != PointerResult.TRACK || event is PointerEvent.Down && !captured) { "TRACK requires an unclaimed Down" }
        check(result != PointerResult.CAPTURE || event is PointerEvent.Down || event is PointerEvent.Move) {
            "CAPTURE requires Down or pending Move"
        }
    }

    private fun begin(pointer: Pointer, event: PointerEvent.Down, tree: InputTree): Boolean {
        val candidates = mutableListOf<DslId>()
        // Search children in declaration order until one accepts; TRACK fixes the ancestor path.
        var pending = tree.hits(event.position).iterator()
        var tracking = false
        while (pending.hasNext()) {
            val node = pending.next()
            val result = deliver(node, event)
            requireResult(result, event)
            if (root.inputInterrupted) {
                val exiting = if (result == PointerResult.IGNORED) candidates.toList() else (candidates + listOf(node.id)).distinct()
                pointer.route = if (exiting.isEmpty()) Route.Draining else Route.Waiting(exiting)
                return true
            }
            when (result) {
                PointerResult.IGNORED -> Unit
                PointerResult.TRACK -> {
                    candidates.add(node.id)
                    pointer.route = Route.Waiting(candidates.toList())
                    if (!tracking) {
                        pending = node.path().drop(1).filter { it.admits(event.position) }.iterator()
                        tracking = true
                    }
                }
                PointerResult.HANDLED -> {
                    pointer.route = Route.Free
                    focus(node, event)
                    cancel(event.id, candidates, tree)
                    return true
                }
                PointerResult.CAPTURE -> {
                    pointer.route = Route.Captured(node.id)
                    focus(node, event, captured = true)
                    cancel(event.id, candidates, tree)
                    return true
                }
            }
        }
        return candidates.isNotEmpty()
    }

    private fun spatialMove(event: PointerEvent.Move, tree: InputTree): Boolean {
        for (node in tree.hits(event.position)) {
            val result = deliver(node, event)
            check(result == PointerResult.IGNORED || result == PointerResult.HANDLED) { "untracked Move cannot subscribe" }
            if (root.inputInterrupted || result == PointerResult.HANDLED) return true
        }
        return false
    }

    private fun focus(node: InputNode, event: PointerEvent, captured: Boolean = false) {
        if (root.focusRevision != eventFocusRevision) return
        val kind = when (event) {
            is PointerEvent.Down -> if (event.button == PointerButton.PRIMARY) event.kind else return
            is PointerEvent.Move -> return
            is PointerEvent.Up -> if (event.button == PointerButton.PRIMARY) event.kind else return
            else -> return
        }
        if (kind == PointerKind.TOUCH && event is PointerEvent.Down && (!captured || !node.component.focusable)) return
        val target = node.path().firstOrNull { it.component.focusable } ?: return
        if (!root.inputInterrupted && tree()[target.id]?.component?.focusable == true)
            root.setFocus(target.id, FocusSource.POINTER)
    }

    private fun updateHover(id: PointerId, pointer: Pointer, tree: InputTree) {
        val anchor = if (pointer.pointing) tree.hits(pointer.sample.position).firstOrNull {
            it.component.run { highlightable || tooltip != null || narratable }
        } else null
        anchor?.let { tree.remember(it) }
        root.state.setHovered(id, anchor?.id)
    }

    fun refreshHover(tree: InputTree = tree()) {
        val failures = CleanupFailures()
        pointers.forEach { (id, pointer) -> failures.run { updateHover(id, pointer, tree) } }
        val recent = pointers.entries.filter { it.value.pointing && it.value.sample.canHover }
            .sortedWith(compareByDescending<Map.Entry<PointerId, Pointer>> { it.value.order }.thenBy { it.key.value })
        val anchor = recent.firstNotNullOfOrNull { (id, _) -> root.state.hovered(id)?.let { tree[it] } }
        root.state.noteMouseNarration(anchor?.path()?.firstNotNullOfOrNull { it.component.narration })
        failures.throwIfAny()
    }

    fun tooltipAnchor(tree: InputTree): Pair<InputNode, Position>? = pointers.entries
        .filter { it.value.pointing && it.value.sample.canHover }
        .sortedWith(compareByDescending<Map.Entry<PointerId, Pointer>> { it.value.order }.thenBy { it.key.value })
        .firstNotNullOfOrNull { (id, pointer) ->
            val anchor = root.state.hovered(id)?.let { tree[it] } ?: return@firstNotNullOfOrNull null
            anchor to pointer.sample.position
        }

    fun reconcile(previous: InputTree, current: InputTree) {
        val cancellations = mutableListOf<Pair<PointerId, List<DslId>>>()
        pointers.forEach { (id, pointer) ->
            val ids = pointer.route.ids()
            if (ids.isEmpty()) return@forEach
            val anchor = current[ids.first()]
            if (anchor?.local(pointer.sample.position) == null) cancellations += id to detach(pointer)
            else if (pointer.route is Route.Waiting) {
                val retained = anchor.path().filter { it.id in ids && it.local(pointer.sample.position) != null }.map { it.id }
                pointer.route = Route.Waiting(retained)
                cancellations += id to ids.filterNot { it in retained }
            }
        }
        val failures = CleanupFailures()
        cancellations.forEach { (id, targets) -> failures.run { cancel(id, targets, previous) } }
        failures.run { refreshHover(current) }
        failures.throwIfAny()
    }

    fun remove(screen: DslScreen?, previous: InputTree = tree()) {
        val cancellations = mutableListOf<Pair<PointerId, List<DslId>>>()
        pointers.forEach { (id, pointer) ->
            val ids = pointer.route.ids()
            if (screen == null || ids.any { previous[it]?.component?.dataStore?.dslScreen === screen })
                cancellations += id to detach(pointer)
        }
        val failures = CleanupFailures()
        cancellations.forEach { (id, targets) -> failures.run { cancel(id, targets, previous) } }
        pointers.keys.toList().forEach { id ->
            val hovered = root.state.hovered(id)?.let { previous[it] }
            if (screen == null || hovered?.component?.dataStore?.dslScreen === screen)
                failures.run { root.state.setHovered(id, null) }
        }
        if (screen == null) pointers.clear()
        failures.throwIfAny()
    }
}
