package io.github.ezn24.droidcar.iap2

internal val acceptingTestMfiVerifier =
    MfiAccessoryVerifier { certificate, challenge, signature ->
        if (certificate.isNotEmpty() && challenge.isNotEmpty() && signature.isNotEmpty()) {
            MfiVerificationResult.VERIFIED
        } else {
            MfiVerificationResult.REJECTED
        }
    }
