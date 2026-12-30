package com.ruckus.agent.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExactLabelTargetResolverTest {
    private class FakeNode(
        override val text: CharSequence? = null,
        override val contentDescription: CharSequence? = null,
        override val isClickable: Boolean = false,
        override val isEnabled: Boolean = true,
        override val isVisibleToUser: Boolean = true,
        private val kids: List<FakeNode> = emptyList(),
        private val clickResult: Boolean = true,
    ) : SemanticNode {
        var clicks = 0
        override fun children(): List<SemanticNode> = kids
        override fun performClick(): Boolean { clicks++; return clickResult }
    }

    private fun button(label: String, enabled: Boolean = true) = FakeNode(text = label, isClickable = true, isEnabled = enabled)
    private fun screen(vararg nodes: FakeNode) = FakeNode(kids = nodes.toList())

    private fun refused(result: LabelTapResolution): String {
        assertTrue("expected refusal but got $result", result is LabelTapResolution.Refused)
        return (result as LabelTapResolution.Refused).reason
    }

    @Test
    fun `prefix of a high-impact label is refused and nothing is clicked`() {
        val send = button("Send")
        val reason = refused(ExactLabelTargetResolver.tap(screen(send, button("Cancel")), "sen"))
        assertEquals(0, send.clicks)
        assertTrue(reason.contains("exactly"))
    }

    @Test
    fun `allow does not match dont allow`() {
        val dontAllow = button("Don't allow")
        val allow = button("Allow")
        val result = ExactLabelTargetResolver.tap(screen(dontAllow, allow), "allow")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals(1, allow.clicks)
        assertEquals(0, dontAllow.clicks)
    }

    @Test
    fun `only substring match is refused`() {
        val dontAllow = button("Don't allow")
        refused(ExactLabelTargetResolver.tap(screen(dontAllow), "allow"))
        assertEquals(0, dontAllow.clicks)
    }

    @Test
    fun `match is case-insensitive and whitespace-normalized on the whole string`() {
        val target = button("Continue  Now")
        val result = ExactLabelTargetResolver.tap(screen(target), "  continue now ")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals("continue now", (result as LabelTapResolution.Resolved).matchedLabel)
        assertEquals(1, target.clicks)
    }

    @Test
    fun `content description matches exactly`() {
        val icon = FakeNode(contentDescription = "Settings", isClickable = true)
        val result = ExactLabelTargetResolver.tap(screen(icon), "settings")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals(1, icon.clicks)
    }

    @Test
    fun `two controls with the same label are refused as ambiguous`() {
        val first = button("OK")
        val second = button("OK")
        val reason = refused(ExactLabelTargetResolver.tap(screen(first, second), "ok"))
        assertEquals(0, first.clicks)
        assertEquals(0, second.clicks)
        assertTrue(reason.contains("2 visible controls"))
    }

    @Test
    fun `text and description on the same control count once`() {
        val both = FakeNode(text = "Next", contentDescription = "Next", isClickable = true)
        assertTrue(ExactLabelTargetResolver.tap(screen(both), "next") is LabelTapResolution.Resolved)
        assertEquals(1, both.clicks)
    }

    @Test
    fun `label inside a clickable row clicks the row`() {
        val title = FakeNode(text = "Wi-Fi")
        val summary = FakeNode(text = "Connected")
        val row = FakeNode(isClickable = true, kids = listOf(title, summary))
        val result = ExactLabelTargetResolver.tap(screen(row), "wi-fi")
        assertTrue(result is LabelTapResolution.Resolved)
        assertSame(row, (result as LabelTapResolution.Resolved).target)
        assertEquals("wi-fi connected", result.effectiveLabel)
        assertEquals(1, row.clicks)
    }

    @Test
    fun `routine label inside a high-impact row is refused`() {
        // The typed label looks safe, but the control actually clicked says Delete.
        val row = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Photos"), FakeNode(text = "Delete all")))
        val reason = refused(ExactLabelTargetResolver.tap(screen(row), "photos"))
        assertEquals(0, row.clicks)
        assertTrue(reason.contains("high-impact"))
    }

    @Test
    fun `approved high-impact label resolves when the control says the same thing`() {
        val send = FakeNode(text = "Send", contentDescription = "Send message", isClickable = true)
        val result = ExactLabelTargetResolver.tap(screen(send), "send")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals(1, send.clicks)
    }

    @Test
    fun `approval for one high-impact verb does not cover a control with another`() {
        val row = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Send"), FakeNode(text = "Delete draft")))
        val reason = refused(ExactLabelTargetResolver.tap(screen(row), "send"))
        assertEquals(0, row.clicks)
        assertTrue(reason.contains("does not cover"))
    }

    @Test
    fun `disabled or non-clickable match is refused`() {
        val disabled = button("Continue", enabled = false)
        val reason = refused(ExactLabelTargetResolver.tap(screen(disabled), "continue"))
        assertEquals(0, disabled.clicks)
        assertTrue(reason.contains("not on an enabled, clickable control"))
        refused(ExactLabelTargetResolver.tap(screen(FakeNode(text = "Continue")), "continue"))
    }

    @Test
    fun `invisible match is ignored`() {
        val hidden = FakeNode(text = "Continue", isClickable = true, isVisibleToUser = false)
        refused(ExactLabelTargetResolver.tap(screen(hidden), "continue"))
        assertEquals(0, hidden.clicks)
    }

    @Test
    fun `clickable ancestor beyond the hop bound is not used`() {
        var node = FakeNode(text = "Deep")
        repeat(ExactLabelTargetResolver.MAX_ANCESTOR_HOPS) { node = FakeNode(kids = listOf(node)) }
        val farContainer = FakeNode(isClickable = true, kids = listOf(node))
        refused(ExactLabelTargetResolver.tap(screen(farContainer), "deep"))
        assertEquals(0, farContainer.clicks)
    }

    @Test
    fun `rejected click is reported as refused`() {
        val stuck = FakeNode(text = "Continue", isClickable = true, clickResult = false)
        val reason = refused(ExactLabelTargetResolver.tap(screen(stuck), "continue"))
        assertTrue(reason.contains("rejected the click"))
    }

    @Test
    fun `empty label and missing window are refused`() {
        refused(ExactLabelTargetResolver.tap(screen(button("OK")), "   "))
        refused(ExactLabelTargetResolver.tap(null, "ok"))
    }

    @Test
    fun `zero-width characters in a control label cannot hide a high-impact verb`() {
        // Renders as "Photos  Delete all"; the zero-width space must not evade the delete check.
        val row = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Photos"), FakeNode(text = "De\u200Blete all")))
        val reason = refused(ExactLabelTargetResolver.tap(screen(row), "photos"))
        assertEquals(0, row.clicks)
        assertTrue(reason.contains("high-impact"))
    }

    @Test
    fun `hidden characters in the requested label are treated as the visible text`() {
        // A label copied from the screen with a zero-width space still means "Send": it matches the
        // Send button and keeps its high-impact verb, so the resolver does not see it as routine.
        val send = button("Send")
        val result = ExactLabelTargetResolver.tap(screen(send), "Se\u200Bnd")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals("send", (result as LabelTapResolution.Resolved).matchedLabel)
        assertEquals(1, send.clicks)
    }

    @Test
    fun `nbsp fullwidth and bidi marks in a control label match the visible text`() {
        val nbsp = button("Continue\u00A0Now")
        assertTrue(ExactLabelTargetResolver.tap(screen(nbsp), "continue now") is LabelTapResolution.Resolved)
        val fullwidth = button("\uFF2F\uFF2B")
        assertTrue(ExactLabelTargetResolver.tap(screen(fullwidth), "ok") is LabelTapResolution.Resolved)
        val marked = button("\u200FNext\u200E")
        assertTrue(ExactLabelTargetResolver.tap(screen(marked), "next") is LabelTapResolution.Resolved)
    }

    @Test
    fun `label text inside a container that has its own buttons is refused`() {
        // Plain "Snooze" text inside a clickable card that also has a Dismiss button: clicking the
        // card is not "tap Snooze" and may open the app instead.
        val dismiss = button("Dismiss")
        val card = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Alarm"), FakeNode(text = "Snooze"), dismiss))
        val reason = refused(ExactLabelTargetResolver.tap(screen(card), "snooze"))
        assertEquals(0, card.clicks)
        assertEquals(0, dismiss.clicks)
        assertTrue(reason.contains("its own buttons"))
    }

    @Test
    fun `a control that carries the label itself may contain other buttons`() {
        val inner = button("Details")
        val tile = FakeNode(contentDescription = "Album", isClickable = true, kids = listOf(inner))
        val result = ExactLabelTargetResolver.tap(screen(tile), "album")
        assertTrue(result is LabelTapResolution.Resolved)
        assertEquals(1, tile.clicks)
        assertEquals(0, inner.clicks)
    }

    @Test
    fun `screen over the node bound is refused as unprovable`() {
        val nodes = List(ExactLabelTargetResolver.MAX_NODES) { FakeNode(text = "Item $it") } + button("OK")
        val ok = nodes.last()
        val reason = refused(ExactLabelTargetResolver.tap(FakeNode(kids = nodes), "ok"))
        assertEquals(0, ok.clicks)
        assertTrue(reason.contains("too large"))
    }

    @Test
    fun `tree deeper than the depth bound is refused as unprovable`() {
        val ok = button("OK")
        var node: FakeNode = FakeNode(kids = listOf(ok))
        repeat(ExactLabelTargetResolver.MAX_DEPTH) { node = FakeNode(kids = listOf(node)) }
        refused(ExactLabelTargetResolver.tap(node, "ok"))
        assertEquals(0, ok.clicks)
    }

    @Test
    fun `disabled button inside a clickable card does not escalate to the card`() {
        // The greyed-out Send owns the label; clicking the card instead would open something else
        // and still pass verification as a UI change.
        val send = button("Send", enabled = false)
        val card = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Draft"), send))
        val reason = refused(ExactLabelTargetResolver.tap(screen(card), "send"))
        assertEquals(0, card.clicks)
        assertEquals(0, send.clicks)
        assertTrue(reason.contains("not on an enabled, clickable control"))
    }

    @Test
    fun `text inside a disabled button inside a clickable card is refused`() {
        val disabledButton = FakeNode(isClickable = true, isEnabled = false, kids = listOf(FakeNode(text = "Continue")))
        val card = FakeNode(isClickable = true, kids = listOf(disabledButton))
        refused(ExactLabelTargetResolver.tap(screen(card), "continue"))
        assertEquals(0, card.clicks)
    }

    @Test
    fun `container with a disabled button of its own is still a card with buttons`() {
        val card = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Snooze"), button("Dismiss", enabled = false)))
        val reason = refused(ExactLabelTargetResolver.tap(screen(card), "snooze"))
        assertEquals(0, card.clicks)
        assertTrue(reason.contains("its own buttons"))
    }

    @Test
    fun `routine label inside a row that says remove is refused`() {
        val row = FakeNode(isClickable = true, kids = listOf(FakeNode(text = "Work account"), FakeNode(text = "Remove")))
        val reason = refused(ExactLabelTargetResolver.tap(screen(row), "work account"))
        assertEquals(0, row.clicks)
        assertTrue(reason.contains("high-impact"))
    }

    @Test
    fun `resolve does not click`() {
        val ok = button("OK")
        assertTrue(ExactLabelTargetResolver.resolve(screen(ok), "ok") is LabelTapResolution.Resolved)
        assertFalse(ok.clicks > 0)
    }
}
