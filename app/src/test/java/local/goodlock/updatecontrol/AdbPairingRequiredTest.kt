package local.goodlock.updatecontrol

import local.goodlock.updatecontrol.adb.AdbPairingRequiredException
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class AdbPairingRequiredTest {
    @Test
    fun peerCertificateRejectionRequiresPairingAgain() {
        val failure = SSLHandshakeException("OPENSSL_internal:SSLV3_ALERT_CERTIFICATE_UNKNOWN")
        val mapped = AdbPairingRequiredException.fromTlsFailure(failure)
        assertTrue(mapped is AdbPairingRequiredException)
        assertSame(failure, mapped.cause)
    }

    @Test
    fun recognizesCertificateAlertInsideTlsFailure() {
        val failure = SSLException("Handshake failed", SSLException("TLSV1_ALERT_UNKNOWN_CA"))
        assertTrue(AdbPairingRequiredException.fromTlsFailure(failure) is AdbPairingRequiredException)
    }

    @Test
    fun unrelatedTlsFailureDoesNotInvalidatePairing() {
        val failure = SSLException("Read error: connection reset")
        assertSame(failure, AdbPairingRequiredException.fromTlsFailure(failure))
    }
}
