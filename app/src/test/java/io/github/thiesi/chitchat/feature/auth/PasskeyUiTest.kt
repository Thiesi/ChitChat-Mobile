package io.github.thiesi.chitchat.feature.auth

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import io.github.thiesi.chitchat.core.account.PASSKEY_CANCELLED
import io.github.thiesi.chitchat.core.account.PASSKEY_EXISTS_HERE
import io.github.thiesi.chitchat.core.account.PASSKEY_FAILED
import io.github.thiesi.chitchat.core.account.PASSKEY_NONE_HERE
import org.junit.Assert.assertEquals
import org.junit.Test

class PasskeyUiTest {
    @Test fun thePhonesReasonsAreTold() {
        assertEquals(PASSKEY_NONE_HERE, passkeyCode(NoCredentialException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(GetCredentialCancellationException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(GetPublicKeyCredentialDomException(NotAllowedError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(GetPublicKeyCredentialDomException(InvalidStateError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(GetCredentialUnknownException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(CreateCredentialCancellationException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(CreatePublicKeyCredentialDomException(NotAllowedError())))
        assertEquals(PASSKEY_EXISTS_HERE, passkeyCode(CreatePublicKeyCredentialDomException(InvalidStateError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(CreateCredentialUnknownException()))
    }
}
