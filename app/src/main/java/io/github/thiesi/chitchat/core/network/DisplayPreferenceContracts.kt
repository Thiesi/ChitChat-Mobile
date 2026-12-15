package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** No defaults, so Automatic is sent as an explicit null. */
@Serializable
internal class DisplayPreferencesRequest(@SerialName("date_locale") val dateLocale: String?,
    @SerialName("hour_cycle") val hourCycle: String?)

@Serializable
internal class DisplayPreferencesReply(val preferences: DisplayPreferences)
