package com.tml.pockethoster.ui.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

enum class SyntaxLanguage { KeyValue, Json, Plain }
enum class TokenKind { Key, Value, Section, Comment, Punctuation, String, Number, Literal }
data class SyntaxToken(val start: Int, val end: Int, val kind: TokenKind)

/** Pure-Kotlin linear-time tokenizer for server & mod config files (100% KMP commonMain). */
object SharedSyntaxHighlighter {
    const val MAX_HIGHLIGHT_CHARS = 512 * 1024

    private val KEY_VALUE_EXTENSIONS = setOf("properties", "cfg", "ini", "conf", "toml", "env")
    private val KEY_VALUE_NAMES = setOf("serverconfig.txt")

    fun languageFor(fileName: String): SyntaxLanguage {
        val lower = fileName.lowercase()
        if (lower in KEY_VALUE_NAMES) return SyntaxLanguage.KeyValue
        val dot = lower.lastIndexOf('.')
        val ext = if (dot <= 0 || dot == lower.length - 1) "" else lower.substring(dot + 1)
        return when (ext) {
            in KEY_VALUE_EXTENSIONS -> SyntaxLanguage.KeyValue
            "json", "hjson" -> SyntaxLanguage.Json
            else -> SyntaxLanguage.Plain
        }
    }

    fun tokenize(text: String, language: SyntaxLanguage): List<SyntaxToken> {
        if (text.length > MAX_HIGHLIGHT_CHARS) return emptyList()
        return when (language) {
            SyntaxLanguage.KeyValue -> tokenizeKeyValue(text)
            SyntaxLanguage.Json -> tokenizeJson(text)
            SyntaxLanguage.Plain -> emptyList()
        }
    }

    private fun tokenizeKeyValue(text: String): List<SyntaxToken> {
        val tokens = mutableListOf<SyntaxToken>()
        var lineStart = 0
        val n = text.length
        while (lineStart < n) {
            var lineEnd = text.indexOf('\n', lineStart)
            if (lineEnd < 0) lineEnd = n
            val contentEnd = if (lineEnd > lineStart && text[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
            var i = lineStart
            while (i < contentEnd && (text[i] == ' ' || text[i] == '\t')) i++
            if (i < contentEnd) {
                val first = text[i]
                when {
                    first == '#' || first == ';' || (first == '/' && i + 1 < contentEnd && text[i + 1] == '/') -> {
                        tokens += SyntaxToken(i, contentEnd, TokenKind.Comment)
                    }
                    first == '[' -> {
                        tokens += SyntaxToken(i, contentEnd, TokenKind.Section)
                    }
                    else -> {
                        var eq = -1
                        for (j in i until contentEnd) {
                            if (text[j] == '=' || text[j] == ':') {
                                eq = j
                                break
                            }
                        }
                        if (eq > i) {
                            tokens += SyntaxToken(i, eq, TokenKind.Key)
                            tokens += SyntaxToken(eq, eq + 1, TokenKind.Punctuation)
                            var vStart = eq + 1
                            while (vStart < contentEnd && (text[vStart] == ' ' || text[vStart] == '\t')) vStart++
                            if (vStart < contentEnd) {
                                val rawVal = text.substring(vStart, contentEnd).trim()
                                val kind = when {
                                    rawVal.equals("true", true) || rawVal.equals("false", true) || rawVal.equals("null", true) -> TokenKind.Literal
                                    rawVal.toDoubleOrNull() != null -> TokenKind.Number
                                    rawVal.startsWith("\"") || rawVal.startsWith("'") -> TokenKind.String
                                    else -> TokenKind.Value
                                }
                                tokens += SyntaxToken(vStart, contentEnd, kind)
                            }
                        }
                    }
                }
            }
            lineStart = lineEnd + 1
        }
        return tokens
    }

    private fun tokenizeJson(text: String): List<SyntaxToken> {
        val tokens = mutableListOf<SyntaxToken>()
        val n = text.length
        var i = 0
        while (i < n) {
            val c = text[i]
            when {
                c.isWhitespace() -> i++
                c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    tokens += SyntaxToken(i, end, TokenKind.Comment)
                    i = end
                }
                c == '#' -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    tokens += SyntaxToken(i, end, TokenKind.Comment)
                    i = end
                }
                c == '"' -> {
                    val start = i
                    i++
                    while (i < n) {
                        if (text[i] == '\\' && i + 1 < n) i += 2
                        else if (text[i] == '"') { i++; break }
                        else i++
                    }
                    var k = i
                    while (k < n && text[k].isWhitespace()) k++
                    val isKey = k < n && text[k] == ':'
                    tokens += SyntaxToken(start, i, if (isKey) TokenKind.Key else TokenKind.String)
                }
                c == '-' || c.isDigit() -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isDigit() || text[i] in ".eE+-")) i++
                    tokens += SyntaxToken(start, i, TokenKind.Number)
                }
                c.isLetter() -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    if (word == "true" || word == "false" || word == "null") {
                        tokens += SyntaxToken(start, i, TokenKind.Literal)
                    }
                }
                c in "{}[]:," -> {
                    tokens += SyntaxToken(i, i + 1, TokenKind.Punctuation)
                    i++
                }
                else -> i++
            }
        }
        return tokens
    }
}

class SyntaxHighlightTransformation(
    private val language: SyntaxLanguage,
    private val dark: Boolean,
    private val highlightQuery: String = "",
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (language == SyntaxLanguage.Plain && highlightQuery.isBlank()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val tokens = SharedSyntaxHighlighter.tokenize(raw, language)
        val styled = buildAnnotatedString {
            append(raw)
            for (tok in tokens) {
                addStyle(
                    SpanStyle(
                        color = tokenColor(tok.kind, dark),
                        fontWeight = if (tok.kind == TokenKind.Key || tok.kind == TokenKind.Section) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    tok.start,
                    tok.end,
                )
            }
            if (highlightQuery.isNotBlank()) {
                val q = highlightQuery.lowercase()
                val lower = raw.lowercase()
                var idx = lower.indexOf(q, 0)
                while (idx >= 0) {
                    addStyle(
                        SpanStyle(
                            background = Color(0x66FBBF24),
                            color = if (dark) Color.White else Color.Black,
                            fontWeight = FontWeight.Bold,
                        ),
                        idx,
                        idx + q.length,
                    )
                    idx = lower.indexOf(q, idx + q.length)
                }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    private fun tokenColor(kind: TokenKind, dark: Boolean): Color = if (dark) {
        when (kind) {
            TokenKind.Key -> Color(0xFF7DD3FC)
            TokenKind.Value -> Color(0xFFE2E8F0)
            TokenKind.Section -> Color(0xFFC084FC)
            TokenKind.Comment -> Color(0xFF7B8794)
            TokenKind.Punctuation -> Color(0xFF94A3B8)
            TokenKind.String -> Color(0xFF86EFAC)
            TokenKind.Number -> Color(0xFFFBBF24)
            TokenKind.Literal -> Color(0xFFF472B6)
        }
    } else {
        when (kind) {
            TokenKind.Key -> Color(0xFF0369A1)
            TokenKind.Value -> Color(0xFF1E293B)
            TokenKind.Section -> Color(0xFF7E22CE)
            TokenKind.Comment -> Color(0xFF64748B)
            TokenKind.Punctuation -> Color(0xFF475569)
            TokenKind.String -> Color(0xFF15803D)
            TokenKind.Number -> Color(0xFFB45309)
            TokenKind.Literal -> Color(0xFFBE185D)
        }
    }
}

class SharedTextEditHistory(
    initial: String,
    private val maxSteps: Int = 100,
    private val maxTotalChars: Long = 4_000_000L,
    private val groupWindowMillis: Long = 1_000L,
) {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var current: String = initial
    private var lastEditAt: Long? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(text: String, nowMillis: Long) {
        if (text == current) return
        val typedLineBreak = text.length == current.length + 1 && text.count { it == '\n' } > current.count { it == '\n' }
        val last = lastEditAt
        val startsNewStep = undoStack.isEmpty() ||
            last == null ||
            nowMillis - last >= groupWindowMillis ||
            typedLineBreak
        if (startsNewStep) {
            undoStack.addLast(current)
            trim()
        }
        redoStack.clear()
        current = text
        lastEditAt = nowMillis
    }

    fun undo(): String? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        current = previous
        lastEditAt = null
        return previous
    }

    fun redo(): String? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        current = next
        lastEditAt = null
        return next
    }

    fun reset(text: String) {
        undoStack.clear()
        redoStack.clear()
        current = text
        lastEditAt = null
    }

    private fun trim() {
        while (undoStack.size > maxSteps) undoStack.removeFirst()
        while (undoStack.size > 1 && undoStack.sumOf { it.length.toLong() } > maxTotalChars) {
            undoStack.removeFirst()
        }
    }
}
