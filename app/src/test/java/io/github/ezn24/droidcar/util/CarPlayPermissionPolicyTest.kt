package io.github.ezn24.droidcar.util

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayPermissionPolicyTest {
    @Test
    fun android12RequiresBluetoothAndLocationPermissions() {
        assertEquals(
            listOf(
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
            ),
            CarPlayPermissionPolicy.connection(31),
        )
        assertEquals(CarPlayPermissionPolicy.connection(31), CarPlayPermissionPolicy.connection(32))
    }

    @Test
    fun android13UsesNearbyWifiInsteadOfLocation() {
        assertEquals(
            listOf(
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.NEARBY_WIFI_DEVICES",
            ),
            CarPlayPermissionPolicy.connection(33),
        )
    }
}
