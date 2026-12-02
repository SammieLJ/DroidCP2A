package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Test

class Iap2ConnectionRolePolicyTest {
    @Test
    fun nativeHeadUnitUsesOutboundPhoneSourceClient() {
        assertEquals(
            Iap2ConnectionRole.PHONE_SOURCE_CLIENT,
            Iap2ConnectionRolePolicy.select(adapterMode = false, singleAttempt = false),
        )
    }

    @Test
    fun adapterRoleTakesPriorityAndOutboundProbeMustBeExplicit() {
        assertEquals(
            Iap2ConnectionRole.ADAPTER_LISTENER,
            Iap2ConnectionRolePolicy.select(adapterMode = true, singleAttempt = true),
        )
        assertEquals(
            Iap2ConnectionRole.OUTBOUND_DIAGNOSTIC,
            Iap2ConnectionRolePolicy.select(adapterMode = false, singleAttempt = true),
        )
    }
}
