package io.github.ezn24.droidcar.bt

internal enum class Iap2ConnectionRole {
    PHONE_SOURCE_CLIENT,
    ADAPTER_LISTENER,
    OUTBOUND_DIAGNOSTIC,
}

internal object Iap2ConnectionRolePolicy {
    fun select(
        adapterMode: Boolean,
        singleAttempt: Boolean,
    ): Iap2ConnectionRole =
        when {
            adapterMode -> Iap2ConnectionRole.ADAPTER_LISTENER
            singleAttempt -> Iap2ConnectionRole.OUTBOUND_DIAGNOSTIC
            else -> Iap2ConnectionRole.PHONE_SOURCE_CLIENT
        }
}
