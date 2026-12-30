package com.ruckus.agent.core

import java.text.Normalizer

enum class Risk { SAFE, CONFIRM, BLOCKED }
data class SafetyDecision(val risk: Risk, val reason: String)

object SafetyGate {
    /**
     * Semantic controls that can create an irreversible or externally visible side effect must
     * never be treated as routine merely because Accessibility reports them as clickable.
     *
     * Match high-impact *verbs* at word boundaries instead of only exact button labels. Real
     * Android controls are frequently parameterized ("Delete photo", "Send $20", "Install
     * update", "Post comment"), so an exact-label allowlist can silently downgrade the same side
     * effect to SAFE when the UI adds an object or amount. Word-boundary matching keeps the rule
     * deterministic while avoiding substring accidents such as matching "payment" as "pay".
     *
     * The whole-plan preflight surfaces confirmation before any remaining actions execute, and
     * adaptive recovery refuses to substitute these controls because recovery accepts SAFE
     * alternates only.
     */
    private val confirmationTapPatterns = listOf(
        Regex("\\bdelete\\b"),
        Regex("\\berase\\b"),
        Regex("\\bfactory\\s+reset\\b"),
        // Any reset discards state the user may not get back ("Reset settings", "Reset network
        // settings", "Reset app"). A benign "Reset filters" only costs one confirmation.
        Regex("\\breset\\b"),
        Regex("\\buninstall\\b"),
        Regex("\\bremove\\b"),
        Regex("\\binstall\\b"),
        Regex("\\bbuy\\b"),
        Regex("\\bpurchase\\b"),
        Regex("\\bpay\\b"),
        Regex("\\bplace\\s+order\\b"),
        Regex("\\bsubmit\\s+order\\b"),
        Regex("\\btransfer\\b"),
        Regex("\\bsend\\b"),
        Regex("\\bresend\\b"),
        Regex("\\bpost\\b"),
        Regex("\\bpublish\\b"),
        Regex("\\bshare\\b"),
        Regex("\\bcall\\b"),
        // Commit/consent controls: the last step of a payment, transfer or deletion is often just
        // "Confirm", and "Accept" agrees to terms or answers a call. Inflected forms ("Confirmation",
        // "Accepted") are status text, not commands, and stay unmatched at the word boundary.
        Regex("\\bconfirm\\b"),
        Regex("\\baccept\\b"),
    )

    /**
     * Canonical form used for every semantic label comparison and high-impact check.
     *
     * Labels come from other apps' UI and from the reasoning model, so hidden characters must not
     * change the meaning: NFKC folds compatibility forms (fullwidth "Ｓｅｎｄ", ligatures, NBSP),
     * invisible format and default-ignorable characters (zero-width space/joiners, soft hyphen,
     * bidi marks and overrides, word joiner, BOM, variation selectors, tag characters) are removed,
     * and every Unicode space or control character counts as one space. Without this, "Se\u200Bnd"
     * renders as "Send" but escapes the `\bsend\b` confirmation pattern.
     */
    internal fun normalizedSemanticLabel(label: String): String {
        val compatible = Normalizer.normalize(label, Normalizer.Form.NFKC)
        val out = StringBuilder(compatible.length)
        var index = 0
        while (index < compatible.length) {
            val cp = compatible.codePointAt(index)
            index += Character.charCount(cp)
            when {
                isInvisibleFormatChar(cp) -> Unit
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp) -> out.append(' ')
                else -> out.appendCodePoint(cp)
            }
        }
        return out.toString().lowercase().replace(WHITESPACE_RUN, " ").trim()
    }

    private val WHITESPACE_RUN = Regex(" +")

    /** General category Cf plus the default-ignorable code points that are not Cf. */
    private fun isInvisibleFormatChar(cp: Int): Boolean =
        Character.getType(cp) == Character.FORMAT.toInt() ||
            cp == 0x034F ||               // combining grapheme joiner
            cp in 0x115F..0x1160 ||       // Hangul choseong/jungseong fillers
            cp in 0x17B4..0x17B5 ||       // Khmer inherent vowels
            cp in 0x180B..0x180F ||       // Mongolian free variation selectors / vowel separator
            cp == 0x3164 ||               // Hangul filler
            cp in 0xFE00..0xFE0F ||       // variation selectors
            cp == 0xFFA0 ||               // halfwidth Hangul filler
            cp in 0x1BCA0..0x1BCA3 ||     // shorthand format controls
            cp in 0xE0000..0xE0FFF        // tag characters, variation selectors supplement

    internal fun requiresSemanticConfirmation(label: String): Boolean = highImpactPatterns(label).isNotEmpty()

    /** The high-impact verb patterns present in [label]; used to compare a requested label with the control actually resolved. */
    internal fun highImpactPatterns(label: String): Set<String> {
        val normalized = normalizedSemanticLabel(label)
        return confirmationTapPatterns.filter { it.containsMatchIn(normalized) }.map { it.pattern }.toSet()
    }

    fun classify(action: AgentAction): SafetyDecision = when (action) {
        is AgentAction.TapLabel -> {
            val normalized = normalizedSemanticLabel(action.label)
            if (requiresSemanticConfirmation(action.label)) {
                SafetyDecision(Risk.CONFIRM, "High-impact semantic action '$normalized' requires approval")
            } else {
                SafetyDecision(Risk.SAFE, "Routine semantic device action")
            }
        }
        is AgentAction.OpenApp, is AgentAction.OpenAppByName,
        AgentAction.Back, AgentAction.Home, AgentAction.InspectScreen,
        is AgentAction.Tap, is AgentAction.Swipe,
        is AgentAction.Scroll, is AgentAction.TypeText,
        is AgentAction.SetBrightness, is AgentAction.SetMediaVolume -> SafetyDecision(Risk.SAFE, "Routine device action")
        is AgentAction.RunApprovedShell -> SafetyDecision(Risk.CONFIRM, "Privileged action requires approval")
    }
}
