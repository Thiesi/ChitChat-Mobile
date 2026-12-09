package io.github.thiesi.chitchat.core.licences

import android.content.res.AssetManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One entry of the in-app open-source licences list (`assets/licenses/oss_licenses.json`). [covers] lists
 * the `group:artifact` rules (with `*`) that `:app:checkLicenceCoverage` matches against the release
 * runtime classpath, so a shipped artifact can't go uncredited.
 */
@Serializable
data class OssLicence(
    val name: String,
    val version: String,
    val license: String,
    val source: String,
    val copyright: String? = null,
    val texts: List<String>,
    val covers: List<String>,
)

object OssLicences {
    const val LIST = "licenses/oss_licenses.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): List<OssLicence> = json.decodeFromString(text)

    fun load(assets: AssetManager): List<OssLicence> =
        assets.open(LIST).bufferedReader().use { parse(it.readText()) }

    /**
     * Reflows a plain-text licence for a phone screen without changing a word: blank lines separate
     * paragraphs, single line breaks inside a paragraph become spaces, and indentation is trimmed. A
     * centred heading (indented by [HEADING_INDENT] or more) stays a paragraph of its own.
     *
     * Plain-text decoration isn't shown; the bundled file stays byte-exact (#451). A box line
     * ("*  text  *", or an empty "*    *") shows only its inner text, and a rule line (3 or more of one
     * of '-', '=' or '*', tested after the box border is stripped) ends the paragraph instead, so a
     * heading it underlines reads on its own. No other line loses a character.
     */
    fun paragraphs(text: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() { if (current.isNotEmpty()) { result += current.toString(); current.clear() } }
        for (source in text.replace("\r\n", "\n").replace('\u000C', '\n').lines()) {
            val raw = boxInner(source) ?: source
            val line = raw.trim()
            when {
                line.isEmpty() || RULE.matches(line) -> flush()
                raw.length - raw.trimStart().length >= HEADING_INDENT -> { flush(); result += line }
                else -> { if (current.isNotEmpty()) current.append(' '); current.append(line) }
            }
        }
        flush()
        return result
    }

    /** The inside of a box line, or null when [line] isn't one. */
    private fun boxInner(line: String): String? =
        BOX.matchEntire(line)?.let { it.groups[1]?.value ?: it.groups[2]?.value.orEmpty() }

    private const val HEADING_INDENT = 10
    private val RULE = Regex("""-{3,}|={3,}|\*{3,}""")
    private val BOX = Regex("""\*(\s.*\s)\*|\*(\s*)\*""")

    /** A licence text bundled next to the list, by its file name in [OssLicence.texts]. */
    fun text(assets: AssetManager, file: String): String =
        assets.open("licenses/$file").bufferedReader().use { it.readText() }
}
