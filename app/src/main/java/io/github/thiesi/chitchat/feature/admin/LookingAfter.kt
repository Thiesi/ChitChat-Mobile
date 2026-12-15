package io.github.thiesi.chitchat.feature.admin

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.admin.mayAdminister
import io.github.thiesi.chitchat.core.admin.mayLockDown
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.AccountRow
import io.github.thiesi.chitchat.feature.auth.installationOf
import io.github.thiesi.chitchat.feature.moderation.OpenReports

/** Where the You tab's rows for looking after the server lead. */
class StewardRoutes(val reports: () -> Unit = {}, val people: () -> Unit = {}, val status: () -> Unit = {}, val lockdown: () -> Unit = {})

/**
 * The You tab's section for whoever looks after this server, with only the rows their role can use; nothing at all for
 * everyone else. [open] is null until the server has said that this account looks after reports.
 */
@Composable
internal fun LookingAfter(open: OpenReports?, session: SessionState, to: StewardRoutes) {
    val administers = mayAdminister(session.user)
    if (open == null && !administers) return
    Column(Modifier.testTag("you_looking_after")) {
        Text(stringResource(R.string.cases_looking_after, installationOf(session)), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium, color = ChitChatTheme.colors.steward)
        if (open != null) AccountRow(stringResource(R.string.cases_title), when {
            open.more -> stringResource(R.string.cases_open_more, open.count)
            open.count == 0 -> stringResource(R.string.cases_none_open)
            else -> pluralStringResource(R.plurals.cases_open, open.count, open.count)
        }, "you_reports", to.reports)
        if (administers) {
            AccountRow(stringResource(R.string.people_title), stringResource(R.string.people_entry), "you_people", to.people)
            AccountRow(stringResource(R.string.server_status_title), stringResource(R.string.server_status_entry), "you_server_status", to.status)
        }
        if (mayLockDown(session.user)) AccountRow(stringResource(R.string.lockdown_title), stringResource(R.string.lockdown_entry), "you_lockdown", to.lockdown)
        if (administers) AdminWebsite(session, "you_admin_website") { choose ->
            AccountRow(stringResource(R.string.admin_website), stringResource(R.string.admin_website_entry), "you_admin_website", choose)
        }
    }
}
