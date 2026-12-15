package io.github.thiesi.chitchat.core.account

import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.flow.StateFlow

/** The account's date format and clock, the same on the website (date-format.md). */
interface DisplayPreferenceOperations {
    val session: StateFlow<SessionState>
    /** One request; the session then holds what the server stored. */
    suspend fun change(expected: SessionState, value: DisplayPreferences)
}

internal class SessionDisplayPreferences(private val sessions: SessionRepository) : DisplayPreferenceOperations {
    override val session = sessions.state
    override suspend fun change(expected: SessionState, value: DisplayPreferences) { sessions.setDisplayPreferences(value, expected) }
}

/** The formats the server accepts, in its own order (`DisplayPreferenceService::DATE_LOCALES`, v3.10.0). */
internal val DATE_LOCALES = listOf("en-US", "en-GB", "en-AU", "de-DE", "de-AT", "de-CH", "fr-FR", "es-ES", "it-IT", "nl-NL",
    "pl-PL", "pt-BR", "sv-SE", "ja-JP")
