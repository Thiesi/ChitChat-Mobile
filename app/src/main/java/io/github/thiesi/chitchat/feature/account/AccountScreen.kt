package io.github.thiesi.chitchat.feature.account

import io.github.thiesi.chitchat.core.session.isUploadTrustRefusal
import io.github.thiesi.chitchat.core.session.LocalRefusal
import io.github.thiesi.chitchat.core.session.needsSessionRefresh
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.passkeyProblem
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import kotlinx.coroutines.delay

@Composable
fun AccountScreen(model: AccountViewModel, session: SessionState, onRefresh: () -> Unit, installation: String = "",
    onRecoveryKey: (() -> Unit)? = null, onPassword: (() -> Unit)? = null, twoStep: TwoStepViewModel? = null, onTwoStep: () -> Unit = {},
    onPlaces: (() -> Unit)? = null, onMethods: (() -> Unit)? = null, focusExport: Boolean = false, onExportFocused: () -> Unit = {}) {
    // The sign-in group: password, two-step sign-in, recovery key, where you're signed in. Nothing new starts under the update state. Only an
    // account with a password has a known recovery-key status (password-recovery.md), so the password row needs it too.
    if (!session.updateRequired) {
        if (onMethods != null && session.public?.providers.orEmpty().isNotEmpty())
            AccountRow(stringResource(R.string.methods_title), stringResource(R.string.methods_row), "methods_row", onMethods)
        if (onPassword != null && session.recoveryKey is io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known)
            AccountRow(stringResource(R.string.password_change), null, "password_row", onPassword)
        if (twoStep != null) TwoStepRow(twoStep, session, onTwoStep)
        if (onRecoveryKey != null) RecoveryKeyRow(session, installation, onRecoveryKey)
        if (onPlaces != null && session.signInPlacesOffered)
            AccountRow(stringResource(R.string.places_title), stringResource(R.string.places_row), "places_row", onPlaces)
    }
    // Retire the system picker registration too, not only its network action, on account changes.
    key(session.generation, session.user?.id, session.user?.sessionVersion) { AccountContent(model, session, onRefresh, focusExport, onExportFocused) }
}

@Composable
private fun AccountContent(model: AccountViewModel, session: SessionState, onRefresh: () -> Unit, focusExport: Boolean = false,
    onExportFocused: () -> Unit = {}) {
    // Export my data first (PL, D2): this screen brings Export personal data into view; nothing runs on its own.
    val exportInView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(focusExport) { if (focusExport) { exportInView.bringIntoView(); onExportFocused() } }
    val state by model.state.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.applicationContext.contentResolver
    val activity = LocalActivity.current
    var pickerMissing by remember { mutableStateOf(false) }
    val pickerGeneration = remember { session.generation }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        model.destinationSelected(uri?.let { DocumentExportDestination(resolver, it) }, pickerGeneration)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        // Requests belong to the surviving ViewModel; rotation is not leaving the app.
        if (activity?.isChangingConfigurations != true) model.background()
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.retryAtMillis) {
        do { now = System.currentTimeMillis(); if (now < session.retryAtMillis) delay(1000) }
        while (now < session.retryAtMillis)
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.personal_data_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.export_scope))
        Text(stringResource(R.string.export_privacy))
        Text(stringResource(R.string.export_partial_warning))
        if (pickerMissing) InlineError(stringResource(R.string.export_picker_missing))
        if (state.stage != ExportStage.VERIFYING) state.error?.let { InlineError(exportError(it)) }
        if (state.recoveryMayBeSpent) Text(stringResource(R.string.recovery_may_be_spent))
        if (session.refreshRequired || session.storageWarning) {
            // #426 (PL): no failed action here, so the state itself, beside its button.
            Text(stringResource(if (session.refreshRequired) R.string.status_refresh_title else R.string.session_storage_warning))
            TextButton(onClick = onRefresh, enabled = !session.busy && now >= session.retryAtMillis) {
                Text(stringResource(R.string.refresh_session))
            }
        }
        if (now < session.retryAtMillis) Text(stringResource(R.string.rate_limited))
        when (state.stage) {
            ExportStage.CHOOSING -> Text(stringResource(R.string.export_choosing))
            ExportStage.RUNNING -> { CircularProgressIndicator(); Text(stringResource(R.string.export_preparing)) }
            ExportStage.SAVED -> Text(stringResource(R.string.export_saved))
            ExportStage.CANCELLED -> Text(stringResource(R.string.export_cancelled))
            else -> Unit
        }
        state.remainingCodes?.let { Text(stringResource(R.string.recovery_remaining, it)) }
        PrimaryButton(onClick = {
            pickerMissing = false
            if (model.chooseDestination()) {
                try { picker.launch("chitchat-personal-data.json") }
                catch (_: ActivityNotFoundException) { model.cancel(); pickerMissing = true }
            }
        }, enabled = session.phase == SessionPhase.AUTHENTICATED && !session.busy && !session.refreshRequired && !session.storageWarning && now >= session.retryAtMillis &&
            state.stage !in setOf(ExportStage.CHOOSING, ExportStage.RUNNING, ExportStage.VERIFYING),
            modifier = Modifier.fillMaxWidth().testTag("export_personal_data").bringIntoViewRequester(exportInView)) {
            Text(stringResource(R.string.export_personal_data))
        }
        if (state.stage in setOf(ExportStage.CHOOSING, ExportStage.RUNNING)) TextButton(onClick = model::cancel) {
            Text(stringResource(R.string.cancel))
        }
    }
    val methods = state.methods
    if (state.stage == ExportStage.VERIFYING && methods != null) StepUpDialog(
        title = stringResource(R.string.step_up_title_export), methods = methods, busy = state.verificationBusy,
        errorMessage = state.error?.let { exportError(it) }, onVerify = model::verify, onCancel = model::cancel,
        failure = state.error, installation = io.github.thiesi.chitchat.feature.auth.installationOf(session))
}

/** The export's errors: its own file and network wording, then the shared account errors. */
@Composable
internal fun exportError(failure: ApiFailure): String = stringResource(exportErrorRes(failure))

/** #442: the export's string as a plain id (JVM tests). */
internal fun exportErrorRes(failure: ApiFailure): Int = when {
    // #442 (PL): the file was chosen before any request, so it may be empty (inline and in the export's StepUpDialog).
    failure.code == LocalRefusal.SESSION_NOT_READY -> R.string.export_not_ready
    // #428: the session's own storage refusal before any request, not the chosen file failing.
    failure.kind == FailureKind.STORAGE -> if (failure.code == LocalRefusal.SESSION_STORAGE_UNAVAILABLE)
        R.string.session_storage_failed else R.string.export_save_failed
    failure.kind == FailureKind.TOO_LARGE -> R.string.export_too_large
    failure.kind == FailureKind.NETWORK || failure.kind == FailureKind.TIMEOUT -> R.string.export_network_failed
    else -> accountErrorRes(failure)
}

/** Account actions other than the export (Replace or Create key, and later Delete account): no export wording. */
@Composable
internal fun accountError(failure: ApiFailure, refreshShown: Boolean = true): String = stringResource(accountErrorRes(failure, refreshShown))

/** #442: the string the mapper shows, as a plain id so JVM tests can read every row. */
internal fun accountErrorRes(failure: ApiFailure, refreshShown: Boolean = true): Int = when {
    // #442 (PL): every caller is a POST or its step-up (Replace or Create key, Delete account); nothing was sent.
    failure.code == LocalRefusal.SESSION_NOT_READY -> R.string.session_not_ready
    failure.passkeyProblem() != null -> io.github.thiesi.chitchat.feature.auth.passkeyText(failure.passkeyProblem()!!)
    failure.kind == FailureKind.EXPIRED || failure.status == 401 -> R.string.session_not_available
    failure.kind == FailureKind.TLS -> R.string.tls_error
    failure.kind == FailureKind.REDIRECT -> R.string.redirect_error
    failure.kind == FailureKind.INCOMPATIBLE -> R.string.incompatible_server
    failure.kind == FailureKind.NETWORK || failure.kind == FailureKind.TIMEOUT -> R.string.network_error
    failure.status == 429 -> R.string.rate_limited
    failure.status == 503 -> R.string.server_unavailable
    failure.code == "step_up_invalid_credentials" -> R.string.step_up_wrong_password
    failure.code == "invalid_recovery_code" -> R.string.invalid_recovery_code
    failure.code == "invalid_totp" -> R.string.invalid_totp // #436
    failure.code == "step_up_required" -> R.string.step_up_retry_rejected
    failure.isUploadTrustRefusal() -> R.string.picture_not_allowed // #496: only the picture upload gets it
    // #426: the short line where Refresh session isn't on screen (a dialog, an ended session).
    failure.needsSessionRefresh() -> if (refreshShown) R.string.session_refresh_needed else R.string.session_refresh_needed_short
    failure.code == LocalRefusal.SESSION_STORAGE_UNAVAILABLE -> R.string.session_storage_failed // #428: before any request
    else -> R.string.request_rejected
}
