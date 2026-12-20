package com.tml.pockethoster.engine

/**
 * Rules for the in-app server console shared by engines: which lines are errors (shown in red),
 * and which lines are progress updates that replace the previous one instead of piling up
 * (Terraria prints a line per percent while it generates or saves a world, hundreds per run, which
 * would push the useful lines out of the console).
 */
object ConsoleLog {
    private val ERROR = Regex(
        """(?i)(exception\b|exception:|\bunhandled\b|server crash|\bfatal\b|\bfailed\b|could not|cannot |can't |""" +
            """\[mono [^\]]*\b(error|critical)\]|\bassert(ion)?\b|\bSIG[A-Z]{3,4}\b|\berror:)""",
    )
    private val NOT_ERROR = Regex("""(?i)^error logging enabled\.?$""")
    private val STACK_FRAME = Regex("""^\s+(at |---|\[bootstrap]\s+at )""")
    private val PERCENT = Regex("""\d+(\.\d+)?%""")
    private val DIGITS = Regex("""\d+""")

    /** True when [text] reads as an error report. [previousWasError] continues a stack trace. */
    fun isError(text: String, previousWasError: Boolean = false): Boolean {
        val body = text.trim().removePrefix("[bootstrap]").trim()
        if (NOT_ERROR.matches(body)) return false
        if (previousWasError && (STACK_FRAME.containsMatchIn(text) || text.contains("   at ") || body.startsWith("at ") || body.startsWith("InnerException") || body.startsWith("file:") || body.startsWith("type:"))) return true
        return ERROR.containsMatchIn(text)
    }

    /**
     * The "shape" of a progress line (digits blanked), or null when [text] is not one. Two consecutive
     * lines with the same shape are the same progress indicator: "Settling liquids 29%" and
     * "Settling liquids 30%", or "12.3% - Generating terrain - 40.0%" and "12.4% - Generating terrain - 41.0%".
     */
    fun progressShape(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !PERCENT.containsMatchIn(trimmed)) return null
        return DIGITS.replace(trimmed, "#")
    }

    /**
     * Appends [line] to [lines], keeping at most [max] lines. A progress line replaces the line before
     * it when both have the same shape and scope.
     */
    fun append(lines: List<EngineConsoleLine>, line: EngineConsoleLine, max: Int): List<EngineConsoleLine> {
        val last = lines.lastOrNull()
        val shape = progressShape(line.text)
        if (last != null && shape != null && last.scope == line.scope && last.isError == line.isError && progressShape(last.text) == shape) {
            return lines.dropLast(1) + line
        }
        val appended = lines + line
        return if (appended.size > max) appended.takeLast(max) else appended
    }
}
