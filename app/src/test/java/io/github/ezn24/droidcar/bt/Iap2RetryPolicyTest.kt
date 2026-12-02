package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Test

class Iap2RetryPolicyTest {
    @Test
    fun retryBackoffIsBounded() {
        assertEquals(3_000L, Iap2RetryPolicy.backoffMillis(1))
        assertEquals(6_000L, Iap2RetryPolicy.backoffMillis(2))
        assertEquals(30_000L, Iap2RetryPolicy.backoffMillis(5))
        assertEquals(30_000L, Iap2RetryPolicy.backoffMillis(20))
    }
}
