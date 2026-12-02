package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2ConnectionRolePolicyTest {
    @Test
    fun unknownHeadUnitRunsBothDirections() {
        val role = Iap2ConnectionRolePolicy.select(adapterMode = false, singleAttempt = false)
        assertEquals(Iap2ConnectionRole.NATIVE_DUAL_ROLE, role)
        assertTrue("phone ...cafe listener must stay up", Iap2ConnectionRolePolicy.listensForInbound(role))
        assertTrue("outbound ...caff client must run", Iap2ConnectionRolePolicy.dialsOutbound(role))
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

    @Test
    fun adapterNeverDialsOutAndDiagnosticNeverListens() {
        assertFalse(Iap2ConnectionRolePolicy.dialsOutbound(Iap2ConnectionRole.ADAPTER_LISTENER))
        assertTrue(Iap2ConnectionRolePolicy.listensForInbound(Iap2ConnectionRole.ADAPTER_LISTENER))
        assertFalse(Iap2ConnectionRolePolicy.listensForInbound(Iap2ConnectionRole.OUTBOUND_DIAGNOSTIC))
        assertTrue(Iap2ConnectionRolePolicy.dialsOutbound(Iap2ConnectionRole.OUTBOUND_DIAGNOSTIC))
    }
}
