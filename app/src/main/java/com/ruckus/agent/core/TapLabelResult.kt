package com.ruckus.agent.core

/**
 * Structured acknowledgment for an exact-label tap. The device adapter reports the normalized
 * label of the control it actually resolved and clicked, so verification can check the clicked
 * node itself instead of trusting the label the user typed.
 */
object TapLabelResult {
    private const val MARKER = " | resolved="

    fun format(resolvedNormalizedLabel: String): String = "Tapped exact control$MARKER$resolvedNormalizedLabel"

    /** Returns the resolved normalized label, or null when the acknowledgment is not structured. */
    fun resolvedLabel(result: String?): String? {
        if (result == null) return null
        val start = result.indexOf(MARKER)
        if (start < 0) return null
        return result.substring(start + MARKER.length).takeIf { it.isNotBlank() }
    }
}
