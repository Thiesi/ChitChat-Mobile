package io.github.thiesi.chitchat.app

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #459 (P-222): TopBarContractTest renders the bar of every route in [BAR_ROUTES]. This keeps that list equal to the nav
 * graph, read from ChitChatApp.kt's own composable() calls, so a new destination can't skip the contract test.
 */
class BarRoutesTest {
    private val source = File("src/main/java/io/github/thiesi/chitchat/app/ChitChatApp.kt").readText()
    private val holders = listOf("ChitChatAppKt", "NavShellKt", "DirectNavigationKt", "NotificationNavigationKt", "SearchNavigationKt")

    /** A route constant's value, from whichever file declares it. */
    private fun constant(name: String): String = holders.firstNotNullOf { holder ->
        runCatching { Class.forName("io.github.thiesi.chitchat.app.$holder").getDeclaredField(name) }.getOrNull()
    }.let { it.isAccessible = true; it.get(null) as String }

    @Test fun barRoutesAreExactlyTheNavGraphsDestinationsInOrder() {
        val graph = Regex("""composable\(\s*("[^"]*"|policyRoute\(name, shell = (?:true|false)\)|[A-Z_]+)""").findAll(source).flatMap { match ->
            val token = match.groupValues[1]
            when {
                token.startsWith("\"") -> sequenceOf(token.trim('"'))
                token.startsWith("policyRoute(") ->
                    PolicyDocumentName.entries.asSequence().map { constant(policyConstant(it, shell = token.contains("true"))) }
                else -> sequenceOf(constant(token))
            }
        }.toList()
        assertEquals(graph, BAR_ROUTES)
    }

    private fun policyConstant(name: PolicyDocumentName, shell: Boolean) = (if (shell) "SHELL_POLICY_" else "POLICY_") + name.name + "_ROUTE"

    @Test fun tabRootsUseTheirTabsNameAndPushedScreensKeepTheirOwn() {
        assertEquals(R.string.nav_direct, barTitleFor(DIRECT_INBOX_ROUTE, tabRoot = true))
        assertEquals(R.string.dm_title, barTitleFor(DIRECT_INBOX_ROUTE, tabRoot = false))
        assertEquals(R.string.dm_title, barTitleFor(DIRECT_THREAD_ROUTE, tabRoot = false))
        assertEquals(R.string.nav_activity, barTitleFor(NOTIFICATIONS_ROUTE, tabRoot = true))
        assertEquals(R.string.notifications_title, barTitleFor(NOTIFICATIONS_ROUTE, tabRoot = false))
        assertEquals(R.string.rooms_title, barTitleFor(ROOMS_ROUTE, tabRoot = true))
        assertEquals(R.string.nav_you, barTitleFor(YOU_ROUTE, tabRoot = true))
        assertEquals(R.string.message_search_title, barTitleFor(SEARCH_ROUTE, tabRoot = false))
        assertEquals(R.string.app_name, barTitleFor(HOME_ROUTE, tabRoot = false))
    }
}
