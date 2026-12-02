package io.github.ezn24.droidcar.iap2

import java.io.IOException

enum class MfiVerificationResult {
    VERIFIED,
    REJECTED,
    UNAVAILABLE,
}

fun interface MfiAccessoryVerifier {
    @Throws(IOException::class)
    fun verify(
        certificate: ByteArray,
        challenge: ByteArray,
        signature: ByteArray,
    ): MfiVerificationResult
}
