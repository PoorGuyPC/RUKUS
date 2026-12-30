package com.ruckus.agent.control

import com.ruckus.agent.core.SafetyGate
import java.util.IdentityHashMap

/**
 * Minimal view of an accessibility node, so exact-label resolution can be unit tested on plain
 * JVM fake trees. [AccessibilitySelectors] adapts the real AccessibilityNodeInfo tree.
 */
interface SemanticNode {
    val text: CharSequence?
    val contentDescription: CharSequence?
    val isClickable: Boolean
    val isEnabled: Boolean
    val isVisibleToUser: Boolean
    fun children(): List<SemanticNode>
    fun performClick(): Boolean
}

sealed interface LabelTapResolution {
    /** Exactly one enabled clickable control carries the requested label. */
    data class Resolved(
        val target: SemanticNode,
        /** Normalized label of the matched node (equals the normalized requested label). */
        val matchedLabel: String,
        /** Normalized text of the control actually clicked: its own label plus visible descendants. */
        val effectiveLabel: String,
    ) : LabelTapResolution

    data class Refused(val reason: String) : LabelTapResolution
}

/**
 * Resolves `tap <label>` to exactly one control (issue #7 audit gap G1).
 *
 * - Match: the whole normalized text or content description equals the normalized label
 *   (NFKC, invisible format characters removed, case-insensitive, whitespace-collapsed; see
 *   [SafetyGate.normalizedSemanticLabel]). No substring, prefix or fuzzy matching.
 * - Target: the matched node when it is enabled and clickable, else its nearest enabled clickable
 *   ancestor within [MAX_ANCESTOR_HOPS] (text inside a clickable row/button). Such an ancestor is
 *   refused when it also contains other clickable controls (a card or row with its own buttons).
 * - Uniqueness: zero or more than one distinct target refuses; nothing is clicked.
 * - Safety: the high-impact check runs on the resolved control's actual label. A control whose real
 *   label is high-impact is refused unless the requested label carries the same high-impact verbs
 *   (and so went through the executor's action-bound approval for them).
 */
object ExactLabelTargetResolver {
    const val MAX_ANCESTOR_HOPS = 3
    const val MAX_NODES = 4000
    const val MAX_DEPTH = 64
    const val MAX_EFFECTIVE_LABEL_CHARS = 512

    fun normalize(label: CharSequence?): String =
        if (label == null) "" else SafetyGate.normalizedSemanticLabel(label.toString())

    fun resolve(root: SemanticNode?, requestedLabel: String): LabelTapResolution {
        val target = normalize(requestedLabel)
        val shown = requestedLabel.trim()
        if (target.isEmpty()) return LabelTapResolution.Refused("Tap label is empty")
        if (root == null) return LabelTapResolution.Refused("No active window to search for '$shown'")

        // Keyed by identity: two distinct controls must never collapse into one "unique" target
        // because a SemanticNode implementation happens to define value equality. The value records
        // whether the control carries the label itself (true) or was only reached as an ancestor.
        val targets = IdentityHashMap<SemanticNode, Boolean>()
        var matchesWithoutClickable = 0
        var visited = 0
        var truncated = false

        fun walk(node: SemanticNode, ancestors: MutableList<SemanticNode>, depth: Int) {
            if (truncated) return
            if (visited >= MAX_NODES || depth > MAX_DEPTH) { truncated = true; return }
            visited++
            if (node.isVisibleToUser && (normalize(node.text) == target || normalize(node.contentDescription) == target)) {
                val clickTarget = clickTarget(node, ancestors)
                if (clickTarget == null) matchesWithoutClickable++
                else targets[clickTarget] = (targets[clickTarget] == true) || clickTarget === node
            }
            ancestors.add(node)
            for (child in node.children()) {
                if (truncated) break
                walk(child, ancestors, depth + 1)
            }
            ancestors.removeAt(ancestors.lastIndex)
        }
        walk(root, mutableListOf(), 0)

        if (truncated) {
            return LabelTapResolution.Refused("Screen is too large to prove '$shown' is unique; refusing to tap")
        }
        if (targets.isEmpty()) {
            return if (matchesWithoutClickable > 0) {
                LabelTapResolution.Refused("'$shown' is visible but not on an enabled, clickable control")
            } else {
                LabelTapResolution.Refused("No visible control is labelled exactly '$shown'; RUKUS does not guess partial matches")
            }
        }
        if (targets.size > 1) {
            return LabelTapResolution.Refused("${targets.size} visible controls are labelled exactly '$shown'; refusing to guess which one to tap")
        }

        val (clicked, carriesLabelItself) = targets.entries.single().let { it.key to it.value }
        if (!carriesLabelItself) {
            // The label is plain text inside a larger clickable container. If that container also
            // holds other controls, clicking it is not "the control labelled X"; it may do something
            // else entirely (open a card, select a row). Refuse instead of guessing.
            when (otherTappableDescendants(clicked)) {
                null -> return LabelTapResolution.Refused("Control around '$shown' is too large to check safely; refusing to tap")
                0 -> Unit
                else -> return LabelTapResolution.Refused(
                    "'$shown' is text inside a larger control that has its own buttons; refusing to guess what tapping it does"
                )
            }
        }
        val effective = effectiveLabel(clicked)
            ?: return LabelTapResolution.Refused("Control labelled '$shown' carries too much text to check safely; refusing to tap")

        val requestedHighImpact = SafetyGate.requiresSemanticConfirmation(target)
        val effectiveHighImpact = SafetyGate.requiresSemanticConfirmation(effective)
        if (effectiveHighImpact && !requestedHighImpact) {
            return LabelTapResolution.Refused(
                "'$shown' resolves to a high-impact control ('$effective'); ask for it by its exact label so RUKUS can request approval"
            )
        }
        if (effectiveHighImpact && !SafetyGate.highImpactPatterns(target).containsAll(SafetyGate.highImpactPatterns(effective))) {
            return LabelTapResolution.Refused(
                "Approval for '$shown' does not cover the resolved control, whose actual label is '$effective'"
            )
        }
        return LabelTapResolution.Resolved(clicked, target, effective)
    }

    /** Resolves and, only when exactly one safe target exists, clicks it. */
    fun tap(root: SemanticNode?, requestedLabel: String): LabelTapResolution {
        val resolution = resolve(root, requestedLabel)
        if (resolution is LabelTapResolution.Resolved && !resolution.target.performClick()) {
            return LabelTapResolution.Refused("Control labelled '${requestedLabel.trim()}' rejected the click")
        }
        return resolution
    }

    /**
     * The nearest clickable node owns the label. If that node is disabled (a greyed-out "Send"
     * inside a clickable card), the label is not tappable: never climb past it to a bigger
     * container, whose click would do something else and still look like a verified tap.
     */
    private fun clickTarget(node: SemanticNode, ancestors: List<SemanticNode>): SemanticNode? {
        if (node.isClickable) return node.takeIf(::isTappable)
        for (hop in 1..MAX_ANCESTOR_HOPS) {
            val ancestor = ancestors.getOrNull(ancestors.size - hop) ?: return null
            if (ancestor.isClickable) return ancestor.takeIf(::isTappable)
        }
        return null
    }

    private fun isTappable(node: SemanticNode) = node.isClickable && node.isEnabled && node.isVisibleToUser

    /**
     * Count of visible clickable descendants of [container] (excluding itself), enabled or not: a
     * disabled button still marks the container as a card with its own controls. Null when over
     * the bound.
     */
    private fun otherTappableDescendants(container: SemanticNode): Int? {
        var count = 0
        var visited = 0
        fun walk(current: SemanticNode, depth: Int): Boolean {
            if (++visited > MAX_NODES || depth > MAX_DEPTH) return false
            if (current !== container && current.isClickable && current.isVisibleToUser) count++
            return current.children().all { walk(it, depth + 1) }
        }
        return if (walk(container, 0)) count else null
    }

    /** Own label plus visible descendant labels, normalized; null when over the bound. */
    private fun effectiveLabel(node: SemanticNode): String? {
        val parts = mutableListOf<String>()
        var length = 0
        var visited = 0
        fun add(value: CharSequence?): Boolean {
            val n = normalize(value)
            if (n.isEmpty() || n in parts) return true
            parts += n
            length += n.length + 1
            return length <= MAX_EFFECTIVE_LABEL_CHARS
        }
        fun walk(current: SemanticNode, depth: Int): Boolean {
            if (++visited > MAX_NODES || depth > MAX_DEPTH) return false
            if (current !== node && !current.isVisibleToUser) return true
            if (!add(current.text) || !add(current.contentDescription)) return false
            return current.children().all { walk(it, depth + 1) }
        }
        if (!walk(node, 0)) return null
        return parts.joinToString(" ")
    }
}
