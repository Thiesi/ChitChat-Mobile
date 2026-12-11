package io.github.thiesi.chitchat.feature.invite

import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class InviteTest {
    /** P-40: whatever was typed, what's shared is the origin alone. */
    @Test fun theSharedLinkIsTheNormalizedOrigin() {
        for ((typed, link) in listOf("chat.example.org" to "https://chat.example.org/", "https://Chat.Example.org" to "https://chat.example.org/",
            "chat.example.org:8443" to "https://chat.example.org:8443/"))
            assertEquals(link, (ServerAddress.parse(typed) as AddressResult.Valid).address.value)
    }
}
