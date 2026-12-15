package io.github.thiesi.chitchat.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** The installation's own words (session.md, "Sign-in description"): plain text, in the website's paragraphs. */
class InstallationAboutTest {
    private fun about(text: String, language: String? = "en") = installationAbout(JsonPrimitive(text), language?.let(::JsonPrimitive))

    @Test fun paragraphsEndAtBlankLinesAndALineBreakStaysOne() {
        assertEquals(listOf("One\ntwo", "Three"), about("One\ntwo\n \t\n\n  Three  ")!!.paragraphs)
        assertEquals("As a browser form sends it", listOf("One\ntwo", "Three"), about("One\r\ntwo\r\n\r\nThree")!!.paragraphs)
        assertEquals("en", about("Hello")!!.language)
    }

    @Test fun markupAndAddressesStayAsTyped() =
        assertEquals(listOf("**Hi** <b>you</b> https://example.org"), about("**Hi** <b>you</b> https://example.org")!!.paragraphs)

    @Test fun anythingElseIsNoText() {
        assertNull(installationAbout(null, null)); assertNull(installationAbout(Json.parseToJsonElement("null"), null))
        assertNull(installationAbout(JsonPrimitive(7), null)); assertNull(installationAbout(Json.parseToJsonElement("{}"), null))
        assertNull(about(" \n\t\n ")); assertNull(about("a".repeat(1001)))
        assertNotNull("Characters, not UTF-16 units", about("\uD83D\uDE42".repeat(1000)))
        assertNull("Only a language the server names", about("Hello", "fr")!!.language); assertNull(about("Hello", null)!!.language)
    }

    @Test fun theBootstrapCarriesItAndOlderServersHaveNone() {
        fun reply(extra: String) = apiJson.decodeFromString<SessionReply>("""{"csrf_token":"${"a".repeat(64)}","user":null,
            "registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}$extra}""").let { installationAbout(it.about, it.aboutLanguage) }
        assertNull(reply(""))
        assertNull(reply(""","sign_in_description":null,"sign_in_description_lang":null"""))
        assertEquals(InstallationAbout(listOf("Willkommen"), "de"), reply(""","sign_in_description":"Willkommen","sign_in_description_lang":"de""""))
        assertNull("Malformed never fails the bootstrap", reply(""","sign_in_description":["odd"],"sign_in_description_lang":3"""))
    }
}
