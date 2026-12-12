package local.goodlock.updatecontrol.adb

import java.io.IOException
import javax.net.ssl.SSLException

internal class AdbPairingRequiredException private constructor(cause: SSLException) :
    IOException("무선 디버깅을 다시 페어링해 주세요.", cause) {

    companion object {
        private val certificateAlert = Regex(
            "ALERT_(?:BAD_CERTIFICATE|CERTIFICATE_(?:UNKNOWN|REQUIRED|EXPIRED|REVOKED)|UNKNOWN_CA)\\b",
            RegexOption.IGNORE_CASE
        )

        fun fromTlsFailure(failure: SSLException): IOException {
            val peerRejectedCertificate = generateSequence<Throwable>(failure) { it.cause }.any {
                certificateAlert.containsMatchIn(it.message.orEmpty())
            }
            return if (peerRejectedCertificate) AdbPairingRequiredException(failure) else failure
        }
    }
}
