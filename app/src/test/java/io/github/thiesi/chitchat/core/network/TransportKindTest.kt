package io.github.thiesi.chitchat.core.network

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Test

/** #432: only certificate evidence is TLS; any other SSLException is a dropped connection. */
class TransportKindTest {
    private fun handshake(cause: Throwable) = SSLHandshakeException(cause.message).apply { initCause(cause) }

    @Test fun aResetOnATlsSocketIsADroppedConnection() {
        assertEquals(FailureKind.NETWORK, transportKind(SSLException("Read error: Connection reset by peer")))
        assertEquals(FailureKind.NETWORK, transportKind(SSLHandshakeException("SSL handshake aborted: I/O error during system call, Connection reset by peer")))
        assertEquals(FailureKind.NETWORK, transportKind(IOException("route", SSLException("Write error: Broken pipe"))))
    }

    /** Android's shapes: Conscrypt's SSLHandshakeException with the trust manager's CertificateException as its cause. */
    @Test fun certificateEvidenceAnywhereInTheChainIsTls() {
        assertEquals(FailureKind.TLS, transportKind(handshake(CertificateException("Trust anchor for certification path not found.",
            CertPathValidatorException("Trust anchor for certification path not found.")))))
        assertEquals(FailureKind.TLS, transportKind(handshake(CertificateExpiredException("expired"))))
        assertEquals(FailureKind.TLS, transportKind(handshake(CertificateNotYetValidException("not yet valid"))))
        assertEquals(FailureKind.TLS, transportKind(SSLPeerUnverifiedException("Hostname fixture.example not verified")))
        assertEquals(FailureKind.TLS, transportKind(SSLHandshakeException("handshake").apply {
            initCause(IOException("wrapped", CertPathValidatorException("path"))) }))
        assertEquals(FailureKind.TLS, transportKind(IOException("route exhausted", handshake(CertificateException("bad")))))
    }

    @Test fun evidenceOnlyInSuppressedIsTls() {
        assertEquals(FailureKind.TLS, transportKind(IOException("route exhausted").apply {
            addSuppressed(SSLException("first route reset")); addSuppressed(handshake(CertificateExpiredException("expired"))) }))
        assertEquals(FailureKind.NETWORK, transportKind(IOException("route exhausted").apply {
            addSuppressed(SSLException("reset")); addSuppressed(SSLHandshakeException("aborted")) }))
    }

    @Test fun aTimeoutWithoutCertificateEvidenceStaysATimeout() {
        assertEquals(FailureKind.TIMEOUT, transportKind(SSLException("read", SocketTimeoutException("timeout"))))
        assertEquals(FailureKind.TIMEOUT, transportKind(SocketTimeoutException("timeout").apply { addSuppressed(SSLException("reset")) }))
        assertEquals(FailureKind.TLS, transportKind(SocketTimeoutException("timeout").apply {
            addSuppressed(handshake(CertificateException("bad"))) }))
    }
}
