package com.tml.pockethoster.ui.model

import java.util.Locale

/** The colouring rules the file viewer and editor use for a file. */
enum class SyntaxLanguage {
    /** `key=value` lines: .properties, .cfg, .ini, .conf, .toml and Terraria's serverconfig.txt. */
    KeyValue,

    /** JSON: keys, strings, numbers and literals. */
    Json,

    /** Anything else: shown without colouring. */
    Plain,
}

/** What a coloured span of text is. */
enum class TokenKind { Key, Value, Section, Comment, Punctuation, String, Number, Literal }

/** A coloured span: [start] inclusive, [end] exclusive, as offsets into the text. */
data class SyntaxToken(val start: Int, val end: Int, val kind: TokenKind)

/**
 * A small, linear-time tokenizer for the config files that sit next to servers. It never
 * changes the text, only describes spans of it, so the same tokens colour the read-only viewer
 * and the editor. Text that does not parse cleanly is simply left uncoloured.
 */
object SyntaxHighlighter {
    /** Above this many characters nothing is coloured; very large files stay fast to scroll. */
    const val MAX_HIGHLIGHT_CHARS = 512 * 1024

    private val KEY_VALUE_EXTENSIONS = setOf("properties", "cfg", "ini", "conf", "toml", "env")
    private val KEY_VALUE_NAMES = setOf("serverconfig.txt")

    /** Picks the colouring rules for a file by its name. */
    fun languageFor(fileName: String): SyntaxLanguage {
        val lower = fileName.lowercase(Locale.US)
        if (lower in KEY_VALUE_NAMES) return SyntaxLanguage.KeyValue
        val dot = lower.lastIndexOf('.')
        val extension = if (dot <= 0 || dot == lower.length - 1) "" else lower.substring(dot + 1)
        return when (extension) {
            in KEY_VALUE_EXTENSIONS -> SyntaxLanguage.KeyValue
            "json" -> SyntaxLanguage.Json
            else -> SyntaxLanguage.Plain
        }
    }

    /** Tokens for [text], sorted by start and never overlapping. */
    fun tokenize(text: String, language: SyntaxLanguage): List<SyntaxToken> {
        if (text.length > MAX_HIGHLIGHT_CHARS) return emptyList()
        return when (language) {
            SyntaxLanguage.KeyValue -> tokenizeKeyValue(text)
            SyntaxLanguage.Json -> tokenizeJson(text)
            SyntaxLanguage.Plain -> emptyList()
        }
    }

    /**
     * The tokens that fall inside `[lineStart, lineEnd)`, clipped to it and shifted so offsets
     * are relative to [lineStart]. [tokens] must be sorted by start, as [tokenize] returns them.
     */
    fun tokensInRange(tokens: List<SyntaxToken>, lineStart: Int, lineEnd: Int): List<SyntaxToken> {
        if (tokens.isEmpty() || lineEnd <= lineStart) return emptyList()
        // First token that ends after lineStart (tokens are sorted and disjoint, so ends are too).
        var lo = 0
        var hi = tokens.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (tokens[mid].end <= lineStart) lo = mid + 1 else hi = mid
        }
        val result = ArrayList<SyntaxToken>()
        var i = lo
        while (i < tokens.size && tokens[i].start < lineEnd) {
            val token = tokens[i]
            val start = maxOf(token.start, lineStart)
            val end = minOf(token.end, lineEnd)
            if (end > start) result += SyntaxToken(start - lineStart, end - lineStart, token.kind)
            i++
        }
        return result
    }

    // --- key=value -----------------------------------------------------------------------------

    private fun tokenizeKeyValue(text: String): List<SyntaxToken> {
        val tokens = ArrayList<SyntaxToken>()
        var lineStart = 0
        while (lineStart <= text.length) {
            var lineEnd = text.indexOf('\n', lineStart)
            if (lineEnd < 0) lineEnd = text.length
            keyValueLine(text, lineStart, lineEnd, tokens)
            lineStart = lineEnd + 1
        }
        return tokens
    }

    private fun keyValueLine(text: String, start: Int, end: Int, out: MutableList<SyntaxToken>) {
        var first = start
        while (first < end && text[first].isWhitespace()) first++
        if (first >= end) return
        var last = end - 1
        while (last > first && text[last].isWhitespace()) last--
        val c = text[first]
        when {
            c == '#' || c == ';' || c == '!' || (c == '/' && first + 1 <= last && text[first + 1] == '/') ->
                out += SyntaxToken(first, last + 1, TokenKind.Comment)
            c == '[' && text[last] == ']' -> out += SyntaxToken(first, last + 1, TokenKind.Section)
            else -> {
                var separator = -1
                var colon = -1
                for (i in first..last) {
                    val ch = text[i]
                    if (ch == '=') {
                        separator = i
                        break
                    }
                    if (ch == ':' && colon < 0) colon = i
                }
                if (separator < 0) separator = colon
                if (separator < 0) return
                var keyEnd = separator
                while (keyEnd > first && text[keyEnd - 1].isWhitespace()) keyEnd--
                if (keyEnd > first) out += SyntaxToken(first, keyEnd, TokenKind.Key)
                out += SyntaxToken(separator, separator + 1, TokenKind.Punctuation)
                var valueStart = separator + 1
                while (valueStart <= last && text[valueStart].isWhitespace()) valueStart++
                if (valueStart <= last) out += SyntaxToken(valueStart, last + 1, TokenKind.Value)
            }
        }
    }

    // --- JSON ----------------------------------------------------------------------------------

    private fun tokenizeJson(text: String): List<SyntaxToken> {
        val tokens = ArrayList<SyntaxToken>()
        val n = text.length
        var i = 0
        while (i < n) {
            val c = text[i]
            when {
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        val ch = text[j]
                        if (ch == '\\') {
                            j += 2
                            continue
                        }
                        if (ch == '"' || ch == '\n') break
                        j++
                    }
                    val end = if (j < n && text[j] == '"') j + 1 else minOf(j, n)
                    var k = end
                    while (k < n && (text[k] == ' ' || text[k] == '\t' || text[k] == '\r' || text[k] == '\n')) k++
                    val kind = if (k < n && text[k] == ':') TokenKind.Key else TokenKind.String
                    tokens += SyntaxToken(i, end, kind)
                    i = end
                }
                c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    var j = text.indexOf('\n', i)
                    if (j < 0) j = n
                    tokens += SyntaxToken(i, j, TokenKind.Comment)
                    i = j
                }
                c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val close = text.indexOf("*/", i + 2)
                    val j = if (close < 0) n else close + 2
                    tokens += SyntaxToken(i, j, TokenKind.Comment)
                    i = j
                }
                c == '-' || c.isDigit() -> {
                    var j = i + 1
                    while (j < n && (text[j].isDigit() || text[j] in ".eE+-")) j++
                    if (c == '-' && j == i + 1) {
                        i++
                    } else {
                        tokens += SyntaxToken(i, j, TokenKind.Number)
                        i = j
                    }
                }
                c.isLetter() -> {
                    var j = i + 1
                    while (j < n && text[j].isLetterOrDigit()) j++
                    val word = text.substring(i, j)
                    if (word == "true" || word == "false" || word == "null") {
                        tokens += SyntaxToken(i, j, TokenKind.Literal)
                    }
                    i = j
                }
                c in "{}[],:" -> {
                    tokens += SyntaxToken(i, i + 1, TokenKind.Punctuation)
                    i++
                }
                else -> i++
            }
        }
        return tokens
    }
}
