package io.github.thiesi.chitchat.core.account

import org.junit.Assert.assertEquals
import org.junit.Test

/** With the real list of public suffixes, as a phone has it: a server may ask for its own site's passkeys alone. */
class PasskeySiteTest {
    @Test fun aServerCannotAskForASiteNobodyCanOwn() {
        val refused = listOf("chat.example.co.uk" to "chat.example.co.uk", "example.co.uk" to "chat.example.co.uk", "localhost" to "localhost",
            "co.uk" to "chat.example.co.uk", "uk" to "chat.example.co.uk", "github.io" to "chat.github.io", "other.co.uk" to "chat.example.co.uk")
            .filter { (site, host) -> runCatching {
                passkeyOptions("""{"public_key":{"challenge":"abc","rpId":"$site"}}""", PasskeyStep.SIGN_IN, host)
            }.isFailure }.map { it.first }
        assertEquals(listOf("co.uk", "uk", "github.io", "other.co.uk"), refused)
    }
}
