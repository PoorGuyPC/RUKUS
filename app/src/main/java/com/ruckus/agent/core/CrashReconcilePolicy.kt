package com.ruckus.agent.core

/**
 * Decides what happens to the step that was EXECUTING when the process died (issue #7 audit gap G2).
 *
 * After a restart the visible screen is normally RUKUS itself, so "the screen differs from the
 * checkpointed screen" proves nothing about Back, Home, taps, swipes, scrolls or text entry. Only
 * actions whose verifier checks an absolute post-state (foreground package, brightness, media
 * volume) or that are read-only may be reconciled as VERIFIED from the post-restart observation.
 *
 * Otherwise a bounded, idempotent action may be replayed (consuming recovery budget). Anything else
 * is UNKNOWN_NEEDS_REVIEW: the task stops as not proven and can never auto-reach COMPLETE.
 */
object CrashReconcilePolicy {
    enum class Outcome { VERIFIED, REPLAY, UNKNOWN_NEEDS_REVIEW }

    data class Decision(
        val outcome: Outcome,
        val nextRecoveryAttempts: Int,
        val reason: String,
    )

    fun decide(
        action: AgentAction,
        checkpointScreen: String?,
        currentScreen: String?,
        recoveryAttempts: Int,
    ): Decision {
        if (provableFromPostRestartState(action)) {
            val verify = ActionVerifier.verify(action, checkpointScreen, currentScreen, null)
            if (verify.ok) {
                return Decision(Outcome.VERIFIED, recoveryAttempts, "Outcome proven from post-restart state: ${verify.reason}")
            }
        }

        val replay = CrashReplayAdmissionPolicy.decide(action, recoveryAttempts)
        if (replay.replayAllowed) {
            return Decision(Outcome.REPLAY, replay.nextRecoveryAttempts, replay.reason)
        }

        return Decision(
            Outcome.UNKNOWN_NEEDS_REVIEW,
            recoveryAttempts,
            "Outcome of the interrupted ${actionName(action)} step is unknown after restart and needs review; ${replay.reason}",
        )
    }

    /**
     * True only for actions whose verification does not depend on a before/after screen diff or on
     * the (lost) adapter acknowledgment.
     */
    internal fun provableFromPostRestartState(action: AgentAction): Boolean = when (action) {
        is AgentAction.OpenApp,
        is AgentAction.SetBrightness,
        is AgentAction.SetMediaVolume,
        AgentAction.InspectScreen -> true

        is AgentAction.OpenAppByName, // needs the lost launch acknowledgment
        AgentAction.Back,
        AgentAction.Home,
        is AgentAction.Tap,
        is AgentAction.TapLabel,
        is AgentAction.Swipe,
        is AgentAction.Scroll,
        is AgentAction.TypeText, // RUKUS's own screen can show the typed text (e.g. the request)
        is AgentAction.RunApprovedShell -> false
    }

    private fun actionName(action: AgentAction): String = action::class.simpleName ?: "action"
}
