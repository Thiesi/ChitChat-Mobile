package io.github.thiesi.chitchat.feature.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.DATE_LOCALES
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.ChoiceSheet
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.SheetEdge
import io.github.thiesi.chitchat.core.ui.displayLocale
import io.github.thiesi.chitchat.core.ui.messageTimeText
import io.github.thiesi.chitchat.core.ui.messageClockText
import io.github.thiesi.chitchat.core.ui.twentyFourHours
import java.time.ZonedDateTime
import java.util.Locale

/** "Deutsch (Deutschland)": a format's name in its own language, so people recognise theirs whatever the phone speaks. */
internal fun formatName(tag: String): String = Locale.forLanguageTag(tag).let { locale ->
    locale.getDisplayName(locale).replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() } }

/**
 * Date and time, in Appearance (date-format.md): which way round a date goes, and a 12- or 24-hour clock. Kept with the
 * account, so it's there on the website and on another phone. Each option shows this moment in its own format.
 */
@Composable
fun DateFormatSection(model: DateFormatViewModel, session: SessionState, now: ZonedDateTime = remember { ZonedDateTime.now() }) {
    val chosen = session.chatPolicy?.display?.takeIf { session.phase == SessionPhase.AUTHENTICATED && session.user?.guest == false } ?: return
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.opened() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val enabled = !state.saving && !session.busy
    val muted = ChitChatTheme.colors.textMuted
    @Composable fun example(value: DisplayPreferences) = messageTimeText(now, displayLocale(value), twentyFourHours(value))
    @Composable fun clock(value: DisplayPreferences) = messageClockText(now, displayLocale(value), twentyFourHours(value))
    Column(Modifier.fillMaxWidth().testTag("date_format"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.date_format_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Setting(stringResource(R.string.date_format_format), chosen.dateLocale?.let(::formatName) ?: stringResource(R.string.date_format_automatic),
            "date_format_format", enabled) { open = FORMAT }
        Setting(stringResource(R.string.date_format_clock), clockName(chosen.hourCycle), "date_format_clock", enabled) { open = CLOCK }
        Text(stringResource(R.string.date_format_example, example(chosen)), Modifier.testTag("date_format_example"))
        Text(stringResource(R.string.date_format_scope), style = MaterialTheme.typography.bodySmall, color = muted)
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            state.failure?.let { InlineError(accountError(it, refreshShown = false)) }
            if (state.unconfirmed) InlineError(stringResource(R.string.date_format_unconfirmed))
        }
    }
    when (open) {
        FORMAT -> ChoiceSheet(stringResource(R.string.date_format_format), "date_format_sheet", { open = null }) {
            Column(Modifier.selectableGroup()) {
                // A format this app doesn't know yet, chosen on a newer website, stays visible as the current one.
                val offered = listOf(null) + DATE_LOCALES + listOfNotNull(chosen.dateLocale?.takeIf { it !in DATE_LOCALES })
                offered.forEach { tag ->
                    Option(tag?.let(::formatName) ?: stringResource(R.string.date_format_automatic), example(chosen.copy(dateLocale = tag)),
                        chosen.dateLocale == tag, enabled, "date_format:${tag ?: "auto"}") { open = null; model.chooseFormat(tag) }
                }
            }
        }
        CLOCK -> ChoiceSheet(stringResource(R.string.date_format_clock), "date_clock_sheet", { open = null }) {
            Column(Modifier.selectableGroup()) {
                listOf(null, "h23", "h12").forEach { cycle ->
                    Option(clockName(cycle), clock(chosen.copy(hourCycle = cycle)), chosen.hourCycle == cycle, enabled,
                        "date_clock:${cycle ?: "auto"}") { open = null; model.chooseClock(cycle) }
                }
            }
        }
    }
}

private const val FORMAT = "format"
private const val CLOCK = "clock"

@Composable
private fun clockName(cycle: String?) = stringResource(when (cycle) {
    "h23" -> R.string.date_format_24; "h12" -> R.string.date_format_12; else -> R.string.date_format_automatic })

/** A setting and its current value; a tap offers the others. */
@Composable
private fun Setting(label: String, value: String, tag: String, enabled: Boolean, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        Text(label)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
    }

@Composable
private fun Option(label: String, example: String, selected: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().testTag(tag).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = SheetEdge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(example, style = MaterialTheme.typography.bodyMedium, color = ChitChatTheme.colors.textMuted)
        }
    }
