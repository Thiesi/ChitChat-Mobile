package io.github.thiesi.chitchat.core.session

import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Any app or page can open the app's own address, so only a complete, well-formed return gets past the door. */
class BrowserReturnTest {
    private val scheme = "de.networkxxiii.chitchat"
    private val code = "fixture-return-code-0001"
    private val transaction = "fixture-transaction-000001"
    private val state = "s".repeat(43)
    private fun from(uri: String?) = BrowserReturn.from(uri, scheme)
    private fun good(query: String = "code=$code&transaction_id=$transaction&state=$state") = "$scheme:/native-auth/callback?$query"

    @Test fun aCompleteReturnIsReadWhateverItsOrder() {
        val back = from(good())!!
        assertEquals(listOf(code, transaction, state), listOf(back.code, back.transaction, back.state))
        assertEquals(code, from(good("state=$state&code=$code&transaction_id=$transaction"))!!.code)
        assertFalse("Never printed", back.toString().contains(code))
    }

    @Test fun anythingElseIsRefused() {
        val refused = listOf(null, "", "not a uri ::", good().replace(scheme, "other.app"), good().replace(":/native", "://host/native"),
            good().replace("callback", "other"), good() + "#part", good("code=$code&transaction_id=$transaction"), good("code=$code&state=$state"),
            good("transaction_id=$transaction&state=$state"), good("code=$code&code=$code&transaction_id=$transaction&state=$state"),
            good("code=short&transaction_id=$transaction&state=$state"), good("code=${"c".repeat(300)}&transaction_id=$transaction&state=$state"),
            good("code=bad%20code%20here%20x&transaction_id=$transaction&state=$state"), good() + "&pad=" + "x".repeat(3_000))
        for (uri in refused) assertNull(uri, from(uri))
    }

    @Test fun aReturnIsTakenOnce() {
        val pending = PendingBrowserReturn(); val back = from(good())!!
        pending.offer(null); assertNull(pending.state.value)
        pending.offer(back); assertNotNull(pending.state.value)
        assertTrue(pending.take(back)); assertFalse(pending.take(back)); assertNull(pending.state.value)
    }

    /** Java's own address type finds no host in a name with an underscore, so two of those would look alike to it. */
    @Test fun onlyTheChosenServersPageIsOpened() {
        for (host in listOf("chat.example.test", "chat.example.test:8443", "my_chat.example.test", "my_chat.example.test:8443")) {
            val server = (ServerAddress.parse("https://$host") as AddressResult.Valid).address
            val page = "https://$host/native-auth.php?transaction_id=$transaction&entry=fixture"
            assertEquals(page, browserPage(server, page)?.url)
            for (url in listOf("https://other_chat.example.test/native-auth.php", "https://elsewhere.example/native-auth.php",
                "https://$host.elsewhere.example/native-auth.php", "https://$host@elsewhere.example/native-auth.php",
                "https://me@$host/native-auth.php", "http://$host/native-auth.php", "https://${host.substringBefore(':')}:1/native-auth.php",
                "https://$host/other.php", "https://$host/native-auth.php/more", "https://$host/native-auth.php#part", "https:///native-auth.php", "native-auth.php"))
                assertNull("$host: $url", browserPage(server, url))
        }
    }

    @Test fun aSignUpNeedsANameToShow() {
        assertEquals("Google", pendingSignUp("""{"pending_sign_up":{"id":"google","label":"Google"}}""")?.label)
        for (body in listOf("{}", """{"pending_sign_up":null}""", """{"pending_sign_up":{"id":"google"}}""", """{"pending_sign_up":{"id":1,"label":"x"}}""",
            """{"pending_sign_up":{"id":"google","label":" "}}""", "nonsense")) assertNull(body, pendingSignUp(body))
    }
}
