package io.github.ezn24.droidcar.bt

internal enum class Iap2ConnectionRole {
    /**
     * Default for head units whose RFCOMM direction is not known: dial the head unit's ...caff service
     * AND keep the phone's ...cafe listener published, so a unit that dials the phone also gets through.
     * [BtSessionGate] guarantees that only one of the two links becomes the iAP2 session.
     */
    NATIVE_DUAL_ROLE,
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
            else -> Iap2ConnectionRole.NATIVE_DUAL_ROLE
        }

    /** Whether the phone-side ...cafe listener must run for [role]. Only the explicit outbound probe turns it off. */
    fun listensForInbound(role: Iap2ConnectionRole): Boolean = role != Iap2ConnectionRole.OUTBOUND_DIAGNOSTIC

    /** Whether the outbound ...caff client must run for [role]. Adapters dial the phone, so they never need it. */
    fun dialsOutbound(role: Iap2ConnectionRole): Boolean = role != Iap2ConnectionRole.ADAPTER_LISTENER
}
