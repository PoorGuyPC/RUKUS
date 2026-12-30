package com.ruckus.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Labels come from other apps' UI and from the reasoning model. Hidden or compatibility characters
 * must not let a control that renders as a high-impact verb be classified as routine.
 */
class SafetyGateUnicodeNormalizationTest {
    private fun risk(label: String) = SafetyGate.classify(AgentAction.TapLabel(label)).risk

    @Test
    fun `invisible characters inside a high-impact verb still require confirmation`() {
        listOf(
            "Se\u200Bnd",          // zero-width space
            "S\u00ADend",          // soft hyphen
            "De\u2060lete",        // word joiner
            "Pa\u200Dy",           // zero-width joiner
            "In\u200Cstall",       // zero-width non-joiner
            "\uFEFFBuy",           // byte order mark
            "Po\u202Est",          // right-to-left override
            "Sha\u2066re\u2069",   // bidi isolates
            "Ca\u034Fll",          // combining grapheme joiner
            "Er\uFE0Fase",         // variation selector
            "Sen\uDB40\uDC61d",    // tag character U+E0061
        ).forEach { label ->
            assertEquals("'$label' must need confirmation", Risk.CONFIRM, risk(label))
        }
    }

    @Test
    fun `compatibility forms and unicode spaces fold to the plain verb`() {
        assertEquals(Risk.CONFIRM, risk("\uFF33\uFF45\uFF4E\uFF44"))          // fullwidth Send
        assertEquals(Risk.CONFIRM, risk("Factory\u00A0reset"))                 // NBSP
        assertEquals(Risk.CONFIRM, risk("Place\u2007order"))                   // figure space
        assertEquals(Risk.CONFIRM, risk("Submit\u202Forder"))                  // narrow NBSP
        assertEquals(Risk.CONFIRM, risk("reset\u3000phone"))                   // ideographic space
    }

    @Test
    fun `normalized form is what the user sees`() {
        assertEquals("send money", SafetyGate.normalizedSemanticLabel("  Se\u200Bnd\u00A0\u00A0Money\u200F "))
        assertEquals("ok", SafetyGate.normalizedSemanticLabel("\uFF2F\uFF2B"))
        assertEquals("", SafetyGate.normalizedSemanticLabel("\u200B\u200E\u2060"))
    }

    @Test
    fun `word boundaries are unchanged`() {
        assertFalse(SafetyGate.requiresSemanticConfirmation("Payment methods"))
        assertTrue(SafetyGate.requiresSemanticConfirmation("Send code"))
        assertEquals(Risk.SAFE, risk("Continue"))
    }

    @Test
    fun `commit consent and removal verbs require confirmation`() {
        listOf(
            "Resend code", "Remove", "Remove account", "Confirm", "Confirm payment", "Accept",
            "Accept terms", "Buy now", "Pay \$20", "Transfer", "Uninstall", "Reset", "Reset network settings",
            "Erase all data", "Re\u200Bsend", "\uFF23\uFF4F\uFF4E\uFF46\uFF49\uFF52\uFF4D",
        ).forEach { label ->
            assertEquals("'$label' must need confirmation", Risk.CONFIRM, risk(label))
        }
    }

    @Test
    fun `new verbs match whole words only`() {
        listOf(
            "Confirmation number", "Confirmed", "Accepted", "Acceptance policy", "Removed items",
            "Presets", "Resending soon", "Payment methods", "Transferable", "Buyer profile", "Recall",
        ).forEach { label ->
            assertEquals("'$label' must stay routine", Risk.SAFE, risk(label))
        }
    }

    @Test
    fun `approval for send does not cover resend`() {
        assertFalse(SafetyGate.highImpactPatterns("Send").containsAll(SafetyGate.highImpactPatterns("Resend")))
        assertFalse(SafetyGate.highImpactPatterns("Reset").containsAll(SafetyGate.highImpactPatterns("Factory reset")))
    }
}
