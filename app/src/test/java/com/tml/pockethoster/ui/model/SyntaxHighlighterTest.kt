package com.tml.pockethoster.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlighterTest {
    private fun spans(text: String, language: SyntaxLanguage): List<Pair<String, TokenKind>> =
        SyntaxHighlighter.tokenize(text, language).map { text.substring(it.start, it.end) to it.kind }

    @Test
    fun picksLanguageByName() {
        assertEquals(SyntaxLanguage.KeyValue, SyntaxHighlighter.languageFor("server.properties"))
        assertEquals(SyntaxLanguage.KeyValue, SyntaxHighlighter.languageFor("serverconfig.txt"))
        assertEquals(SyntaxLanguage.KeyValue, SyntaxHighlighter.languageFor("ServerConfig.TXT"))
        assertEquals(SyntaxLanguage.KeyValue, SyntaxHighlighter.languageFor("settings.ini"))
        assertEquals(SyntaxLanguage.KeyValue, SyntaxHighlighter.languageFor("mod.cfg"))
        assertEquals(SyntaxLanguage.Json, SyntaxHighlighter.languageFor("enabled.json"))
        assertEquals(SyntaxLanguage.Plain, SyntaxHighlighter.languageFor("notes.txt"))
        assertEquals(SyntaxLanguage.Plain, SyntaxHighlighter.languageFor("README"))
        assertEquals(SyntaxLanguage.Plain, SyntaxHighlighter.languageFor(".properties"))
    }

    @Test
    fun keyValueLinesSplitIntoKeySeparatorAndValue() {
        val text = "# world settings\nworldname = My World\nmaxplayers=8\n\n[mods]\nport: 7777\nnoseparator\n"
        assertEquals(
            listOf(
                "# world settings" to TokenKind.Comment,
                "worldname" to TokenKind.Key,
                "=" to TokenKind.Punctuation,
                "My World" to TokenKind.Value,
                "maxplayers" to TokenKind.Key,
                "=" to TokenKind.Punctuation,
                "8" to TokenKind.Value,
                "[mods]" to TokenKind.Section,
                "port" to TokenKind.Key,
                ":" to TokenKind.Punctuation,
                "7777" to TokenKind.Value,
            ),
            spans(text, SyntaxLanguage.KeyValue),
        )
    }

    @Test
    fun keyValuePrefersEqualsOverColonAndKeepsHashInValues() {
        assertEquals(
            listOf(
                "motd" to TokenKind.Key,
                "=" to TokenKind.Punctuation,
                "Hi: #1 server" to TokenKind.Value,
            ),
            spans("  motd = Hi: #1 server  ", SyntaxLanguage.KeyValue),
        )
        assertEquals(
            listOf("; semicolon comment" to TokenKind.Comment),
            spans("   ; semicolon comment", SyntaxLanguage.KeyValue),
        )
        assertEquals(
            listOf("password" to TokenKind.Key, "=" to TokenKind.Punctuation),
            spans("password=", SyntaxLanguage.KeyValue),
        )
    }

    @Test
    fun jsonDistinguishesKeysStringsNumbersAndLiterals() {
        val text = "{\n  \"name\": \"Calamity\",\n  \"version\" : -1.5e3,\n  \"on\": true, \"x\": null\n}"
        val result = spans(text, SyntaxLanguage.Json)
        assertEquals(
            listOf(
                "{" to TokenKind.Punctuation,
                "\"name\"" to TokenKind.Key,
                ":" to TokenKind.Punctuation,
                "\"Calamity\"" to TokenKind.String,
                "," to TokenKind.Punctuation,
                "\"version\"" to TokenKind.Key,
                ":" to TokenKind.Punctuation,
                "-1.5e3" to TokenKind.Number,
                "," to TokenKind.Punctuation,
                "\"on\"" to TokenKind.Key,
                ":" to TokenKind.Punctuation,
                "true" to TokenKind.Literal,
                "," to TokenKind.Punctuation,
                "\"x\"" to TokenKind.Key,
                ":" to TokenKind.Punctuation,
                "null" to TokenKind.Literal,
                "}" to TokenKind.Punctuation,
            ),
            result,
        )
    }

    @Test
    fun jsonHandlesEscapesCommentsAndUnterminatedStrings() {
        assertEquals(
            listOf(
                "[" to TokenKind.Punctuation,
                "\"a\\\"b\"" to TokenKind.String,
                "," to TokenKind.Punctuation,
                "// note" to TokenKind.Comment,
            ),
            spans("[\"a\\\"b\", // note", SyntaxLanguage.Json),
        )
        // An unterminated string stops at the end of its line instead of swallowing the file.
        val broken = spans("\"open\n\"k\": 1", SyntaxLanguage.Json)
        assertEquals("\"open" to TokenKind.String, broken.first())
        assertTrue(broken.contains("\"k\"" to TokenKind.Key))
    }

    @Test
    fun tokensAreSortedAndDisjoint() {
        val text = "{\"a\": [1, 2, {\"b\": \"c\"}], /* x */ \"d\": false}\nkey=value"
        for (language in SyntaxLanguage.entries) {
            val tokens = SyntaxHighlighter.tokenize(text, language)
            for (i in 1 until tokens.size) {
                assertTrue(tokens[i - 1].end <= tokens[i].start)
            }
            tokens.forEach { assertTrue(it.start < it.end && it.end <= text.length) }
        }
    }

    @Test
    fun plainAndHugeFilesAreNotColoured() {
        assertEquals(emptyList<SyntaxToken>(), SyntaxHighlighter.tokenize("a=b", SyntaxLanguage.Plain))
        val huge = "k=v\n".repeat(SyntaxHighlighter.MAX_HIGHLIGHT_CHARS / 4 + 1)
        assertEquals(emptyList<SyntaxToken>(), SyntaxHighlighter.tokenize(huge, SyntaxLanguage.KeyValue))
    }

    @Test
    fun tokensInRangeClipsAndShiftsToTheLine() {
        val text = "a=1\nlong=value\n/* multi\nline */"
        val tokens = SyntaxHighlighter.tokenize(text, SyntaxLanguage.KeyValue)
        val starts = TextScreenModes.lineStarts(text)
        val second = SyntaxHighlighter.tokensInRange(tokens, starts[1], starts[2] - 1)
        assertEquals(
            listOf(
                SyntaxToken(0, 4, TokenKind.Key),
                SyntaxToken(4, 5, TokenKind.Punctuation),
                SyntaxToken(5, 10, TokenKind.Value),
            ),
            second,
        )
        val json = SyntaxHighlighter.tokenize(text, SyntaxLanguage.Json)
        val jsonStarts = TextScreenModes.lineStarts(text)
        // The block comment spans two lines; each line gets its own clipped part.
        val third = SyntaxHighlighter.tokensInRange(json, jsonStarts[2], jsonStarts[3] - 1)
        assertEquals(listOf(SyntaxToken(0, 8, TokenKind.Comment)), third)
        val fourth = SyntaxHighlighter.tokensInRange(json, jsonStarts[3], text.length)
        assertEquals(listOf(SyntaxToken(0, 7, TokenKind.Comment)), fourth)
        assertEquals(emptyList<SyntaxToken>(), SyntaxHighlighter.tokensInRange(tokens, 5, 5))
    }
}
