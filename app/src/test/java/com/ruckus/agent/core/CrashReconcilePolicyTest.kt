package com.ruckus.agent.core

import com.ruckus.agent.core.CrashReconcilePolicy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #7 audit gap G2: a changed post-restart screen is not evidence for an interrupted step. */
class CrashReconcilePolicyTest {
    private val checkpoint = "pkg=com.example.app | state[brightness=120;media=4;mediaMax=15] • node[text=Inbox;clickable=true;enabled=true]"
    // After a restart the foreground is RUKUS itself, which always differs from the checkpoint.
    private val rukusAfterRestart = "pkg=com.ruckus.agent | state[brightness=120;media=4;mediaMax=15] • node[text=Resume last task;clickable=true;enabled=true]"

    private fun decide(action: AgentAction, current: String? = rukusAfterRestart, attempts: Int = 0) =
        CrashReconcilePolicy.decide(action, checkpoint, current, attempts)

    @Test
    fun `interrupted back with changed screen needs review and is not verified`() {
        val d = decide(AgentAction.Back)
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, d.outcome)
        assertTrue(d.reason.contains("unknown", ignoreCase = true))
        assertEquals(0, d.nextRecoveryAttempts)
    }

    @Test
    fun `interrupted home is replayed, never reconciled as verified`() {
        val d = decide(AgentAction.Home)
        assertEquals(Outcome.REPLAY, d.outcome)
        assertEquals(1, d.nextRecoveryAttempts)
    }

    @Test
    fun `interrupted home with exhausted budget needs review`() {
        val d = decide(AgentAction.Home, attempts = RecoveryBudget.MAX_TOTAL_ATTEMPTS)
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, d.outcome)
    }

    @Test
    fun `interrupted coordinate tap needs review`() {
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.Tap(100f, 200f)).outcome)
    }

    @Test
    fun `interrupted label tap needs review even with a matching ack-shaped screen`() {
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.TapLabel("Send")).outcome)
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.TapLabel("Continue")).outcome)
    }

    @Test
    fun `interrupted scroll and swipe need review`() {
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.Scroll(AgentAction.Direction.DOWN)).outcome)
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.Scroll(AgentAction.Direction.UP)).outcome)
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.Swipe(500f, 1500f, 500f, 500f)).outcome)
    }

    @Test
    fun `interrupted text entry needs review even when RUKUS shows the text`() {
        val rukusShowingRequest = "$rukusAfterRestart • node[text=type hello;clickable=false;enabled=true]"
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.TypeText("hello"), rukusShowingRequest).outcome)
    }

    @Test
    fun `interrupted privileged action needs review`() {
        assertEquals(Outcome.UNKNOWN_NEEDS_REVIEW, decide(AgentAction.RunApprovedShell("wifi.toggle")).outcome)
    }

    @Test
    fun `missing post-restart observation never verifies`() {
        for (action in listOf(AgentAction.Back, AgentAction.Tap(1f, 2f), AgentAction.Scroll(AgentAction.Direction.DOWN))) {
            assertNotEquals(Outcome.VERIFIED, decide(action, current = null).outcome)
        }
    }

    @Test
    fun `no diff-verified action can reconcile as verified`() {
        val diffVerified = listOf(
            AgentAction.Back, AgentAction.Home, AgentAction.Tap(1f, 2f), AgentAction.TapLabel("OK"),
            AgentAction.Swipe(1f, 2f, 3f, 4f), AgentAction.Scroll(AgentAction.Direction.DOWN), AgentAction.TypeText("x"),
        )
        for (action in diffVerified) {
            assertNotEquals("$action", Outcome.VERIFIED, decide(action).outcome)
        }
    }

    @Test
    fun `exact package launch is verified when the target is foreground`() {
        val d = CrashReconcilePolicy.decide(AgentAction.OpenApp("com.example.app"), "pkg=com.android.launcher", checkpoint, 0)
        assertEquals(Outcome.VERIFIED, d.outcome)
    }

    @Test
    fun `exact package launch not in foreground is replayed`() {
        assertEquals(Outcome.REPLAY, decide(AgentAction.OpenApp("com.spotify.music")).outcome)
    }

    @Test
    fun `named app launch is replayed because its ack was lost`() {
        assertEquals(Outcome.REPLAY, decide(AgentAction.OpenAppByName("Spotify")).outcome)
    }

    @Test
    fun `absolute device state is verified from observation`() {
        val brightnessRaw = (40 * 255 / 100).coerceIn(1, 255)
        val current = "pkg=com.ruckus.agent | state[brightness=$brightnessRaw;media=4;mediaMax=15]"
        assertEquals(Outcome.VERIFIED, decide(AgentAction.SetBrightness(40), current).outcome)
        assertEquals(Outcome.REPLAY, decide(AgentAction.SetBrightness(90), current).outcome)
        assertEquals(Outcome.VERIFIED, decide(AgentAction.SetMediaVolume(27), current).outcome) // 15 * 27 / 100 = 4
    }
}
