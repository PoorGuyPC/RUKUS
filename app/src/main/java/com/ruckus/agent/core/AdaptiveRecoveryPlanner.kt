package com.ruckus.agent.core

data class AdaptiveRecoveryPlan(
    val alternate: AgentAction?,
    val reason: String,
    val confidence: Float = 0f
)

/**
 * Bounded, deterministic replanning from the latest visible screen state.
 * Never invents privileged actions and returns at most one safe alternate.
 */
object AdaptiveRecoveryPlanner {
    fun replan(action: AgentAction, screen: String?, failure: String): AdaptiveRecoveryPlan = when (action) {
        // Exact-label taps never fall back to a different, merely similar label (issue #7 G1):
        // "tap allow" must not become "Don't allow". The user re-asks with the exact label.
        is AgentAction.TapLabel -> AdaptiveRecoveryPlan(null, "Exact-label tap '${action.label}' has no alternate-label fallback: $failure")
        is AgentAction.Scroll -> AdaptiveRecoveryPlan(
            alternate = if (action.direction == AgentAction.Direction.DOWN)
                AgentAction.Swipe(500f, 1500f, 500f, 500f, 400)
            else AgentAction.Swipe(500f, 500f, 500f, 1500f, 400),
            reason = "Semantic scroll failed; use one bounded gesture fallback",
            confidence = .80f
        )
        is AgentAction.Swipe -> {
            val direction = if (action.y2 < action.y1) AgentAction.Direction.DOWN else AgentAction.Direction.UP
            AdaptiveRecoveryPlan(AgentAction.Scroll(direction), "Raw gesture failed; try semantic scroll", .76f)
        }
        AgentAction.Back -> AdaptiveRecoveryPlan(AgentAction.Home, "Back navigation failed; return to a known safe home state", .70f)
        else -> AdaptiveRecoveryPlan(null, "No safe alternate action for ${action::class.simpleName}: $failure")
    }
}
