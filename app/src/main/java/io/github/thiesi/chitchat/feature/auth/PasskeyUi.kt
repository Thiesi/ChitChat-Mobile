package io.github.thiesi.chitchat.feature.auth

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.PASSKEY_CANCELLED
import io.github.thiesi.chitchat.core.account.PASSKEY_EXISTS_HERE
import io.github.thiesi.chitchat.core.account.PASSKEY_FAILED
import io.github.thiesi.chitchat.core.account.PASSKEY_NONE_HERE
import io.github.thiesi.chitchat.core.account.PasskeyProblem
import io.github.thiesi.chitchat.core.account.PasskeyPrompts
import io.github.thiesi.chitchat.core.account.PasskeyRequest
import io.github.thiesi.chitchat.core.account.passkeyRefusal
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONException

/**
 * Asks the phone what [prompts] is waiting for, while the app is in front. One for the whole app. The phone draws its own
 * window; the app sees only what comes back. A rotation closes that window and asks again.
 */
@Composable
internal fun PasskeyWindow(prompts: PasskeyPrompts) {
    val activity = LocalActivity.current ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(prompts, activity, lifecycle) {
        // Collected here, not as Compose state: the phone's window covers the app, and a screen that's stopped doesn't
        // recompose, so an abandoned question would keep its window open.
        prompts.request.collectLatest { request ->
            if (request != null) {
                lifecycle.withResumed { }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) askPhone(activity, request)
                else request.answer.completeExceptionally(passkeyRefusal(PASSKEY_FAILED))
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private suspend fun askPhone(activity: Activity, request: PasskeyRequest) {
    val refusal = try {
        val phone = CredentialManager.create(activity)
        val reply = if (request.creating)
            (phone.createCredential(activity, CreatePublicKeyCredentialRequest(request.options)) as? CreatePublicKeyCredentialResponse)
                ?.registrationResponseJson
        else (phone.getCredential(activity, GetCredentialRequest(listOf(GetPublicKeyCredentialOption(request.options))))
            .credential as? PublicKeyCredential)?.authenticationResponseJson
        if (reply != null) { request.answer.complete(reply); return }
        PASSKEY_FAILED
    }
    catch (_: NoCredentialException) { PASSKEY_NONE_HERE }
    catch (failure: GetCredentialException) { passkeyCode(failure) }
    catch (failure: CreateCredentialException) { passkeyCode(failure) }
    // Options the library itself can't read.
    catch (_: JSONException) { PASSKEY_FAILED }
    catch (_: IllegalArgumentException) { PASSKEY_FAILED }
    request.answer.completeExceptionally(passkeyRefusal(refusal))
}

/** The phone's reason, as the app's own code. "Not allowed" is what a closed or timed-out window is called. */
internal fun passkeyCode(failure: GetCredentialException): String = when {
    failure is NoCredentialException -> PASSKEY_NONE_HERE
    failure is GetCredentialCancellationException || failure is GetCredentialInterruptedException ||
        failure is GetPublicKeyCredentialDomException && failure.domError is NotAllowedError -> PASSKEY_CANCELLED
    else -> PASSKEY_FAILED
}

internal fun passkeyCode(failure: CreateCredentialException): String = when {
    failure is CreatePublicKeyCredentialDomException && failure.domError is InvalidStateError -> PASSKEY_EXISTS_HERE
    failure is CreateCredentialCancellationException || failure is CreateCredentialInterruptedException ||
        failure is CreatePublicKeyCredentialDomException && failure.domError is NotAllowedError -> PASSKEY_CANCELLED
    else -> PASSKEY_FAILED
}

/** Beside another way in: "Use your passkey instead". It opens the phone's window right away. */
@Composable
internal fun PasskeyInstead(enabled: Boolean, onClick: () -> Unit) {
    LanternTextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("passkey_instead")) {
        Text(stringResource(R.string.passkey_use_instead))
    }
}

/** What became of a passkey that was asked for while signing in or confirming. */
internal fun passkeyText(problem: PasskeyProblem): Int = when (problem) {
    PasskeyProblem.CANCELLED -> R.string.passkey_cancelled
    PasskeyProblem.NONE_HERE -> R.string.passkey_none_here
    PasskeyProblem.NOT_SET_UP -> R.string.passkey_not_set_up
    PasskeyProblem.UNAVAILABLE -> R.string.passkey_server_refuses
    PasskeyProblem.OTHER_ACCOUNT -> R.string.passkey_other_account
    PasskeyProblem.EXISTS, PasskeyProblem.FAILED -> R.string.passkey_failed
}

/** What became of one that was to be added. */
internal fun passkeyNotAddedText(problem: PasskeyProblem): Int = when (problem) {
    PasskeyProblem.CANCELLED -> R.string.passkey_add_cancelled
    PasskeyProblem.EXISTS -> R.string.passkey_add_exists
    PasskeyProblem.UNAVAILABLE, PasskeyProblem.NOT_SET_UP -> R.string.passkey_add_server_refuses
    PasskeyProblem.NONE_HERE, PasskeyProblem.OTHER_ACCOUNT, PasskeyProblem.FAILED -> R.string.passkey_add_failed
}
