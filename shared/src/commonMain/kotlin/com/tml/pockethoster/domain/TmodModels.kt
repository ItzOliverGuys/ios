package com.tml.pockethoster.domain

// Platform-free .tmod models. The binary reader (TmodReader) stays in the Android app because it
// needs java.io random access and java.util.zip; these types are shared with iOS.

enum class ModSide(val code: Int) {
    BOTH(0),
    CLIENT(1),
    SERVER(2),
    NO_SYNC(3);

    val isServerRelevant: Boolean
        get() = this != CLIENT

    companion object {
        fun fromCode(code: Int): ModSide = entries.firstOrNull { it.code == code } ?: BOTH
    }
}

/**
 * Metadata extracted directly from a `.tmod` archive's binary header and `Info` entry.
 * Never loads or executes any managed assembly.
 */
data class TmodMetadata(
    val name: String,
    val version: String,
    val loaderVersion: String,
    val title: String,
    val author: String,
    val description: String,
    val dependencies: List<String>,
    val side: ModSide,
    val sizeBytes: Long,
    val optionalDependencies: List<String> = emptyList(),
) {
    val cleanTitle: String
        get() = TerrariaTextCleaner.stripTags(title).ifBlank { name }

    val cleanDescription: String
        get() = TerrariaTextCleaner.stripTags(description)

    /**
     * True when this `.tmod` was built against a pre-1.4.4 tModLoader release (e.g. 0.11.x,
     * 2022.x, or early 2023.01-2023.05), which will fail to load on current 1.4.4 servers.
     */
    val isLegacyLoaderVersion: Boolean
        get() {
            val parts = loaderVersion.trim().split('.')
            val major = parts.getOrNull(0)?.toIntOrNull() ?: return false
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            return when {
                major < 2023 -> true
                major == 2023 && minor < 6 -> true
                else -> false
            }
        }
}

object TerrariaTextCleaner {
    private val colorTagRegex = Regex("""\[c/[0-9a-fA-F]{1,8}:([^\]]*)\]""")
    private val itemTagRegex = Regex("""\[(?:i|a|g|n)(?:/[^:\]]+)?:[^\]]*\]""")
    private val imgBlockRegex = Regex("""\[img\][^\[]*\[/img\]""", RegexOption.IGNORE_CASE)
    private val listBulletRegex = Regex("""\[\*\]\s*""")
    private val bbCodeRegex = Regex(
        """\[(?:/?(?:b|i|u|s|strike|h1|h2|h3|quote|code|list|olist|spoiler|noparse|hr|table|tr|td|th|url|img|color|size)(?:=[^\]]*)?)\]""",
        RegexOption.IGNORE_CASE,
    )
    private val excessBlankLinesRegex = Regex("""\n{3,}""")

    fun stripTags(raw: String): String {
        if (raw.isEmpty()) return ""
        var text = raw.replace("\r\n", "\n")
        repeat(3) {
            val next = colorTagRegex.replace(text, "$1")
            if (next == text) return@repeat
            text = next
        }
        text = itemTagRegex.replace(text, "")
        text = imgBlockRegex.replace(text, "")
        text = listBulletRegex.replace(text, "\u2022 ")
        text = bbCodeRegex.replace(text, "")
        text = excessBlankLinesRegex.replace(text, "\n\n")
        return text.trim()
    }
}
