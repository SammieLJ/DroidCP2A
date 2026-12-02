package io.github.ezn24.droidcar.util

object CarPlayPermissionPolicy {
    private const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    private const val BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    private const val NEARBY_WIFI_DEVICES = "android.permission.NEARBY_WIFI_DEVICES"
    private const val ACCESS_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"

    fun bluetooth(sdkInt: Int): List<String> =
        if (sdkInt >= 31) {
            listOf(BLUETOOTH_CONNECT, BLUETOOTH_SCAN)
        } else {
            emptyList()
        }

    fun wifi(sdkInt: Int): List<String> =
        if (sdkInt >= 33) {
            listOf(NEARBY_WIFI_DEVICES)
        } else {
            listOf(ACCESS_FINE_LOCATION, "android.permission.ACCESS_COARSE_LOCATION")
        }

    fun connection(sdkInt: Int): List<String> = bluetooth(sdkInt) + wifi(sdkInt)
}
