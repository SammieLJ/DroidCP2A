package io.github.ezn24.droidcar.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.iap2.Iap2SenderSession
import io.github.ezn24.droidcar.iap2.ReceiverProfile
import io.github.ezn24.droidcar.transport.Iap2LinkChannel
import io.github.ezn24.droidcar.transport.StreamDuplexStream
import io.github.ezn24.droidcar.util.CarPlayPermissionPolicy
import io.github.ezn24.droidcar.util.Iap2Diagnostics
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Outbound iAP2 RFCOMM compatibility client for probing the head-unit accessory service (...caff).
 * Normal phone-source mode instead listens on the phone-side service (...cafe); the outbound probe is opt-in because
 * receiver implementations can initiate their own RFCOMM connection.
 */
class Iap2BluetoothClient(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onEndpoint: (Iap2SenderSession.CarPlayEndpoint) -> Unit = {},
    /** Fires as soon as 0x5703 arrives (bind WiFi + advertise _carplay-ctrl), the precondition of 0x4301 on real cars. */
    private val onWifiCredentials: (Iap2SenderSession.WifiConfiguration) -> Unit = {},
    /** Hands the endpoint to the controller for a hot update when the head unit sends 0x4301 after Phase 1 (CarPlay window opened late). */
    private val onEndpointUpdate: (Iap2SenderSession.CarPlayEndpoint) -> Unit = {},
    /**
     * Notifies the controller when the sender link drops (keep-alive pump exited) so it releases the zombie round (see
     * SessionController.onSenderLinkClosed).
     */
    private val onLinkClosed: () -> Unit = {},
    /** Car hotspot SSID known to this process (reused when this round has no new credentials, avoids an 8s link teardown every round). */
    private val knownCarSsid: () -> String? = { null },
    /** Link generation decided from the 0x1D01 profile (called back after Phase 1, used for dispatch in the AirPlay stage). */
    private val onGeneration: (ReceiverProfile.LinkGeneration) -> Unit = {},
    /** Target head unit (read dynamically: no link restart needed after selection, it takes effect on the next attempt). */
    private val targetProvider: () -> TargetDevicePrefs.Target? = { null },
) {
    companion object {
        /**
         * Accessory-side (head unit) wireless iAP2 service UUID.
         * The phone-side UUID is ...cafe (xcertplay IAP2_IPHONE_UUID), the accessory side is ...caff.
         */
        val ACCESSORY_IAP2_UUID: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacaff")

        private const val SESSION_TIMEOUT_MILLIS = 90_000L
        private const val RETRY_DELAY_MILLIS = 3_000L
        private const val FAILURE_LOG_THROTTLE_MILLIS = 15_000L

        /** Throttle for the "Bluetooth connected -> disconnected" log (the head unit may auto-reconnect repeatedly, avoids log spam). */
        private const val PROFILE_LOG_THROTTLE_MILLIS = 15_000L

        /** Wait window for the SDP service probe (fetchUuidsWithSdp -> ACTION_UUID broadcast). */
        private const val SDP_PROBE_TIMEOUT_MILLIS = 2_500L
        private const val SDP_UNKNOWN_RETRY_MILLIS = 5_000L
    }

    private data class ConnectionAttempt(
        val id: Int,
        val startedElapsedMs: Long,
    )

    private class ActiveConnection(
        val attempt: ConnectionAttempt,
        val socket: BluetoothSocket,
    ) {
        val closed = AtomicBoolean(false)

        @Volatile var connectedAtEpochMs: Long = 0L
    }

    private var thread: Thread? = null
    private val currentConnection = AtomicReference<ActiveConnection?>(null)
    private val connectLock = Any()

    /**
     * Client thread generation: both start() and stop() increment it. A thread stuck in a blocking connect()
     * that stop() unblocks (by closing the connecting socket) exits at once on generation mismatch,
     * preventing "a thread survives stop and the old and new generations both connect to the head unit on the next start"
     * (measured 2026-10-11: several zombie threads doing RFCOMM concurrently make the head unit tear the link down repeatedly).
     */
    private val generation =
        java.util.concurrent.atomic
            .AtomicLong(0)

    @Volatile
    private var activeChannel: Iap2LinkChannel? = null

    @Volatile
    private var running = false

    @Volatile
    private var runningSingleAttempt = false

    /** Throttle for the "target device not in the paired list" notice (avoids log spam every 3 seconds). */
    private var lastTargetMissingLogAt = 0L
    private var consecutiveConnectFailures = 0

    private enum class SdpStatus { FOUND, ABSENT, UNKNOWN }

    private data class SdpProbeResult(
        val status: SdpStatus,
        val reason: String,
        val discoveredUuids: List<UUID>,
    )

    /** Definitive SDP results are cached for this run; unknown results are retried after a short cooldown. */
    private val iap2ServiceCache = java.util.concurrent.ConcurrentHashMap<String, SdpProbeResult>()
    private val sdpUnknownRetryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastSdpSkipLogAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Run SDP explicitly: a timeout/permission failure is UNKNOWN, never misreported or cached as "service absent". */
    @SuppressLint("MissingPermission")
    private fun awaitIap2Service(device: BluetoothDevice): SdpProbeResult {
        iap2ServiceCache[device.address]?.let { cached ->
            if (cached.status != SdpStatus.UNKNOWN ||
                (sdpUnknownRetryAt[device.address] ?: 0L) > android.os.SystemClock.uptimeMillis()
            ) {
                return cached
            }
        }

        val cachedUuids =
            try {
                device.uuids?.map { it.uuid }.orEmpty()
            } catch (error: SecurityException) {
                return rememberSdpResult(
                    device,
                    SdpProbeResult(SdpStatus.UNKNOWN, "uuid_cache_permission_denied", emptyList()),
                )
            }
        if (ACCESSORY_IAP2_UUID in cachedUuids) {
            return rememberSdpResult(device, SdpProbeResult(SdpStatus.FOUND, "cached_uuid", cachedUuids))
        }

        val latch = java.util.concurrent.CountDownLatch(1)
        var receiverRegistered = false
        val uuidReceiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(
                    receiverContext: Context,
                    intent: android.content.Intent,
                ) {
                    @Suppress("DEPRECATION")
                    val hit = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (hit?.address == device.address) latch.countDown()
                }
            }
        val requested =
            try {
                ContextCompat.registerReceiver(
                    context,
                    uuidReceiver,
                    android.content.IntentFilter(BluetoothDevice.ACTION_UUID),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                receiverRegistered = true
                device.fetchUuidsWithSdp()
            } catch (error: SecurityException) {
                log("IAP2-DIAG event=sdp_probe outcome=unknown reason=permission_denied serviceUuid=$ACCESSORY_IAP2_UUID")
                false
            } catch (error: IllegalArgumentException) {
                log(
                    "IAP2-DIAG event=sdp_probe outcome=unknown reason=receiver_registration_failed " +
                        "exception=${error.javaClass.name} message=${error.message ?: "(none)"}",
                )
                false
            }
        if (!requested) {
            if (receiverRegistered) {
                try {
                    context.unregisterReceiver(uuidReceiver)
                } catch (_: IllegalArgumentException) {
                    log("IAP2-DIAG event=sdp_probe_cleanup outcome=receiver_already_unregistered")
                }
            }
            return rememberSdpResult(
                device,
                SdpProbeResult(SdpStatus.UNKNOWN, "fetch_uuids_rejected_or_permission_denied", cachedUuids),
            )
        }
        val completed =
            try {
                latch.await(SDP_PROBE_TIMEOUT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            } finally {
                if (receiverRegistered) {
                    try {
                        context.unregisterReceiver(uuidReceiver)
                    } catch (_: IllegalArgumentException) {
                        log("IAP2-DIAG event=sdp_probe_cleanup outcome=receiver_already_unregistered")
                    }
                }
            }
        if (!completed) {
            return rememberSdpResult(
                device,
                SdpProbeResult(
                    SdpStatus.UNKNOWN,
                    if (Thread.currentThread().isInterrupted) "interrupted" else "action_uuid_timeout",
                    cachedUuids,
                ),
            )
        }
        val discovered =
            try {
                device.uuids?.map { it.uuid }.orEmpty()
            } catch (error: SecurityException) {
                return rememberSdpResult(
                    device,
                    SdpProbeResult(SdpStatus.UNKNOWN, "uuid_result_permission_denied", emptyList()),
                )
            }
        return rememberSdpResult(
            device,
            if (ACCESSORY_IAP2_UUID in discovered) {
                SdpProbeResult(SdpStatus.FOUND, "sdp_service_found", discovered)
            } else {
                SdpProbeResult(SdpStatus.ABSENT, "sdp_completed_without_iap2_service", discovered)
            },
        )
    }

    private fun rememberSdpResult(
        device: BluetoothDevice,
        result: SdpProbeResult,
    ): SdpProbeResult {
        iap2ServiceCache[device.address] = result
        if (result.status == SdpStatus.UNKNOWN) {
            sdpUnknownRetryAt[device.address] =
                android.os.SystemClock.uptimeMillis() + SDP_UNKNOWN_RETRY_MILLIS
        } else {
            sdpUnknownRetryAt.remove(device.address)
        }
        log(
            "IAP2-DIAG event=sdp_probe outcome=${result.status.name.lowercase()} reason=${result.reason} " +
                "serviceUuid=$ACCESSORY_IAP2_UUID discoveredUuids=${result.discoveredUuids.joinToString(",").ifEmpty { "none" }}",
        )
        return result
    }

    /** Timestamp for the "Bluetooth connected -> disconnected" log throttle. */
    private var lastProfileLogAt = 0L

    val isRunning: Boolean get() = running

    fun hasPermission(): Boolean = missingBluetoothPermissions().isEmpty()

    private fun missingBluetoothPermissions(): List<String> =
        CarPlayPermissionPolicy
            .bluetooth(Build.VERSION.SDK_INT)
            .filter { permission ->
                ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
            }

    @Synchronized
    fun start(singleAttempt: Boolean = false): Boolean {
        if (running) {
            if (!singleAttempt || runningSingleAttempt) return true
            if (activeChannel != null) {
                log("IAP2-DIAG event=single_attempt_rejected reason=disconnect_active_session_first")
                return false
            }
            stop()
        }
        val missingPermissions = missingBluetoothPermissions()
        if (missingPermissions.isNotEmpty()) {
            log("IAP2-DIAG event=permission_blocked subsystem=outbound_iap2 missing=${missingPermissions.joinToString(",")}")
            if (singleAttempt) log("IAP2-DIAG event=single_attempt_rejected reason=missing_bluetooth_permissions")
            return false
        }
        val adapter =
            try {
                context.getSystemService(BluetoothManager::class.java)?.adapter
            } catch (_: Exception) {
                null
            }
        if (adapter == null || !adapter.isEnabled) {
            log("BT-C: Bluetooth unavailable or off")
            if (singleAttempt) log("IAP2-DIAG event=single_attempt_rejected reason=bluetooth_unavailable")
            return false
        }
        // Reset all SDP results every round (re-probe after a new pairing / firmware change).
        iap2ServiceCache.clear()
        sdpUnknownRetryAt.clear()
        lastSdpSkipLogAt.clear()
        running = true
        runningSingleAttempt = singleAttempt
        val myGeneration = generation.incrementAndGet()
        val target = targetProvider()
        if (singleAttempt && target == null) {
            running = false
            log("IAP2-DIAG event=single_attempt_rejected reason=select_a_target_device")
            return false
        }
        log(
            "BT-C: started; will connect to the head unit wireless iAP2 service (...caff)" +
                if (target != null) {
                    ", target selected (only this device)"
                } else {
                    " (no target set: trying all candidate devices in turn, one can be chosen in Connection Setup)"
                },
        )
        if (singleAttempt) log("IAP2-DIAG event=single_attempt_started retries=disabled")
        Thread({ connectLoop(myGeneration, singleAttempt, if (singleAttempt) target else null) }, "iap2-bt-client").apply {
            isDaemon = true
            thread = this
            start()
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun connectLoop(
        myGeneration: Long,
        singleAttempt: Boolean,
        selectedTarget: TargetDevicePrefs.Target?,
    ) {
        val adapter =
            try {
                context.getSystemService(BluetoothManager::class.java)?.adapter
            } catch (_: Exception) {
                null
            } ?: run {
                running = false
                return
            }
        var lastFailureLogAt = 0L
        while (running && generation.get() == myGeneration) {
            // Quiet mode (enabled after the 2026-10-10 user test): fully silent during a session, no connection attempts/logs at all:
            //  - inboundActive: a receiver is connecting to us (two RFCOMM links step on each other; Audi measured a messy double session)
            //  - sessionActive: a CarPlay session is established (endpoint obtained); all connection attempts to other receivers pause.
            //    Typical case: while connected to Redmi/DiPlay we no longer blindly probe the Audi (removes log noise and Bluetooth churn);
            //    resumes automatically when the session ends (either BT session ends / manual disconnect).
            if (singleAttempt && (BtSessionGate.inboundActive || BtSessionGate.sessionActive)) {
                log("IAP2-DIAG event=single_attempt_finished stage=preflight result=another_session_active")
                running = false
                break
            }
            if (BtSessionGate.inboundActive || BtSessionGate.sessionActive) {
                sleepQuietly(2_000)
                continue
            }
            val attemptTarget = if (singleAttempt) selectedTarget else targetProvider()
            val candidates = candidateDevices(adapter, attemptTarget)
            if (candidates.isEmpty()) {
                log("BT-C: no paired Bluetooth devices; pair with the head unit in system settings first")
                if (singleAttempt) {
                    log("IAP2-DIAG event=single_attempt_finished stage=target_lookup result=no_paired_target")
                    running = false
                    break
                }
                sleepQuietly(RETRY_DELAY_MILLIS * 3)
                continue
            }
            var connected: ActiveConnection? = null
            var lastConnectAttempt: ConnectionAttempt? = null
            var sessionGateBusy = false
            for (device in candidates) {
                if (!running || generation.get() != myGeneration) return
                runCatching { adapter.cancelDiscovery() }
                // Automatic mode probes every paired candidate before disrupting profiles. An explicit target remains a deliberate
                // compatibility probe, because Android's SDP cache may be stale or unavailable.
                if (attemptTarget == null) {
                    val sdp = awaitIap2Service(device)
                    if (sdp.status != SdpStatus.FOUND) {
                        val now = android.os.SystemClock.uptimeMillis()
                        val previous = lastSdpSkipLogAt[device.address] ?: 0L
                        if (now - previous >= FAILURE_LOG_THROTTLE_MILLIS) {
                            lastSdpSkipLogAt[device.address] = now
                            log(
                                "BT-C: skipping paired candidate reason=${sdp.reason} sdp=${sdp.status.name.lowercase()} " +
                                    "serviceUuid=$ACCESSORY_IAP2_UUID discoveredUuids=${sdp.discoveredUuids.joinToString(
                                        ",",
                                    ).ifEmpty { "none" }}; " +
                                    "Bluetooth profiles left untouched",
                            )
                        }
                        continue
                    }
                } else {
                    log(
                        "IAP2-DIAG event=target_selection outcome=explicit_target " +
                            "sdpFilter=bypassed serviceUuid=$ACCESSORY_IAP2_UUID remoteRfcommChannel=OS_RESOLVED",
                    )
                }
                // "Pair only, do not connect": Audi MIB3 measured that while the phone and head unit are connected over Bluetooth
                // (HFP/A2DP online) the head unit does not open its wireless CarPlay iAP2 service window,
                // which shows up as a connect failure every 3s. iAP2 is an independent direct SDP service unrelated to these
                // profiles, and disconnecting them does not affect CarPlay itself (audio goes over AirPlay on WiFi).
                run {
                    val dropped = BtProfiles.disconnect(context, device)
                    if (dropped.isNotEmpty()) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastProfileLogAt > PROFILE_LOG_THROTTLE_MILLIS) {
                            lastProfileLogAt = now
                            val left = BtProfiles.stillConnected(context, device.address)
                            log(
                                "BT-C: target has Bluetooth profiles (${dropped.joinToString("/")}); disconnected" +
                                    if (left.isEmpty()) "" else " (${left.joinToString("/")} still online)",
                            )
                            log("BT-C: head unit does not accept CarPlay while Bluetooth-connected; keeping pair-only")
                        }
                    }
                }
                if (!BtSessionGate.tryAcquireOutbound()) {
                    sessionGateBusy = true
                    if (singleAttempt) {
                        log("IAP2-DIAG event=single_attempt_finished stage=session_gate result=another_session_active")
                        running = false
                    }
                    break
                }
                val attempt = ConnectionAttempt(Iap2Diagnostics.beginAttempt(), System.nanoTime() / 1_000_000L)
                lastConnectAttempt = attempt
                Iap2Diagnostics.record(
                    log,
                    attempt.id,
                    attempt.startedElapsedMs,
                    "event=state state=RFCOMM_CONNECTING uuid=$ACCESSORY_IAP2_UUID remoteRfcommChannel=OS_RESOLVED",
                )
                val connection =
                    try {
                        tryConnect(device, attempt, myGeneration)
                    } catch (error: RuntimeException) {
                        Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "rfcomm_connect", error)
                        null
                    }
                if (connection != null) {
                    Iap2Diagnostics.record(
                        log,
                        attempt.id,
                        attempt.startedElapsedMs,
                        "event=state state=RFCOMM_CONNECTED connectedAtEpochMs=${connection.connectedAtEpochMs} " +
                            "socketConnected=${connection.socket.isConnected}",
                    )
                    log("BT-C: connected to the selected wireless iAP2 service (RFCOMM established)")
                    BtSessionGate.lastPeerAddress = device.address
                    connected = connection
                    break
                } else {
                    BtSessionGate.releaseOutbound()
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastFailureLogAt > FAILURE_LOG_THROTTLE_MILLIS) {
                        lastFailureLogAt = now
                        log("BT-C: RFCOMM connection failed (head unit not ready or not in wireless pairing window)")
                    }
                    if (singleAttempt) break
                }
            }
            if (connected == null) {
                if (singleAttempt) {
                    if (!sessionGateBusy) {
                        log("IAP2-DIAG event=single_attempt_finished stage=RFCOMM_CONNECT result=failed retries=disabled")
                    }
                    running = false
                    break
                }
                if (sessionGateBusy) {
                    log("IAP2-DIAG event=retry stage=session_gate waitMs=2000")
                    sleepQuietly(2_000L)
                    continue
                }
                consecutiveConnectFailures = (consecutiveConnectFailures + 1).coerceAtMost(5)
                val delayMillis = Iap2RetryPolicy.backoffMillis(consecutiveConnectFailures)
                lastConnectAttempt?.let {
                    Iap2Diagnostics.record(
                        log,
                        it.id,
                        it.startedElapsedMs,
                        "event=retry stage=RFCOMM_CONNECT retry=$consecutiveConnectFailures backoffMs=$delayMillis",
                    )
                }
                sleepQuietly(delayMillis)
                continue
            }
            if (generation.get() != myGeneration) {
                // stop() raced with a successful connect(): this thread is stale, do not build a session
                closeConnection(connected, "stale_generation_before_session")
                BtSessionGate.releaseOutbound()
                return
            }
            val established =
                try {
                    runSession(connected, myGeneration)
                } finally {
                    BtSessionGate.releaseOutbound()
                }
            if (singleAttempt) {
                log(
                    "IAP2-DIAG event=single_attempt_finished stage=session result=${if (established) "session_ended" else "failed"} retries=disabled",
                )
                running = false
                break
            }
            if (established) {
                consecutiveConnectFailures = 0
                sleepQuietly(RETRY_DELAY_MILLIS)
            } else {
                consecutiveConnectFailures = (consecutiveConnectFailures + 1).coerceAtMost(5)
                val delayMillis = Iap2RetryPolicy.backoffMillis(consecutiveConnectFailures)
                log("IAP2-DIAG event=retry stage=iAP2_SESSION retry=$consecutiveConnectFailures backoffMs=$delayMillis")
                sleepQuietly(delayMillis)
            }
        }
        if (singleAttempt) runningSingleAttempt = false
        log("BT-C: client stopped")
    }

    /** Return all paired devices, placing cached iAP2 services first; every other candidate gets an explicit SDP outcome. */
    @SuppressLint("MissingPermission")
    private fun candidateDevices(
        adapter: android.bluetooth.BluetoothAdapter,
        target: TargetDevicePrefs.Target? = targetProvider(),
    ): List<BluetoothDevice> {
        val bonded =
            try {
                adapter.bondedDevices?.toList().orEmpty()
            } catch (error: SecurityException) {
                log(
                    "IAP2-DIAG event=target_lookup outcome=failed reason=paired_devices_permission_denied message=${error.message ?: "(none)"}",
                )
                emptyList()
            }
        target?.let { target ->
            // Target policy: an address match is the only candidate and is not filtered by the SDP cache (the cache may be missing,
            // and an explicit user choice should be tried); when the target is not in the paired list, notify once and idle-wait.
            val hit = bonded.filter { TargetDevicePrefs.matches(target, it.address) }
            if (hit.isEmpty()) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastTargetMissingLogAt > FAILURE_LOG_THROTTLE_MILLIS) {
                    lastTargetMissingLogAt = now
                    log(
                        "BT-C: selected target is not in the paired list" +
                            "; pair it in system Bluetooth settings, or pick another target in Connection Setup",
                    )
                }
                return emptyList()
            }
            return hit
        }
        return bonded.sortedBy { device ->
            val cached =
                iap2ServiceCache[device.address]?.status == SdpStatus.FOUND ||
                    try {
                        device.uuids?.any { it.uuid == ACCESSORY_IAP2_UUID } == true
                    } catch (error: SecurityException) {
                        log("IAP2-DIAG event=sdp_probe outcome=unknown reason=uuid_cache_permission_denied")
                        false
                    }
            if (cached) 0 else 1
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryConnect(
        device: BluetoothDevice,
        attempt: ConnectionAttempt,
        expectedGeneration: Long,
    ): ActiveConnection? =
        synchronized(connectLock) {
            if (!isCurrentGeneration(expectedGeneration)) {
                Iap2Diagnostics.record(
                    log,
                    attempt.id,
                    attempt.startedElapsedMs,
                    "event=connection_cancelled stage=before_socket_create",
                )
                return null
            }
            val socket =
                try {
                    device.createRfcommSocketToServiceRecord(ACCESSORY_IAP2_UUID)
                } catch (error: IOException) {
                    Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "socket_create", error)
                    return null
                } catch (error: SecurityException) {
                    Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "socket_create_permission", error)
                    return null
                }
            val connection = ActiveConnection(attempt, socket)
            // Register before connect(): stop() must be able to close a socket while Android is blocked in connect().
            val registered =
                synchronized(this) {
                    isCurrentGeneration(expectedGeneration) && currentConnection.compareAndSet(null, connection)
                }
            if (!registered) {
                closeConnection(connection, "cancelled_or_connection_already_active")
                return null
            }
            Iap2Diagnostics.record(
                log,
                attempt.id,
                attempt.startedElapsedMs,
                "event=socket_created connected=${socketConnected(socket)}",
            )
            try {
                if (!isCurrentGeneration(expectedGeneration)) {
                    closeConnection(connection, "stale_before_rfcomm_connect")
                    return null
                }
                socket.connect()
                if (!isCurrentGeneration(expectedGeneration) || connection.closed.get()) {
                    closeConnection(connection, "stale_after_rfcomm_connect")
                    return null
                }
                consecutiveConnectFailures = 0
                connection.connectedAtEpochMs = System.currentTimeMillis()
                connection
            } catch (error: IOException) {
                Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "rfcomm_connect", error)
                closeConnection(connection, "rfcomm_connect_failure")
                null
            } catch (error: SecurityException) {
                Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "rfcomm_connect_permission", error)
                closeConnection(connection, "rfcomm_connect_permission_failure")
                null
            } catch (error: RuntimeException) {
                Iap2Diagnostics.recordFailure(log, attempt.id, attempt.startedElapsedMs, "rfcomm_connect_runtime", error)
                closeConnection(connection, "rfcomm_connect_runtime_failure")
                null
            }
        }

    private fun isCurrentGeneration(expectedGeneration: Long): Boolean = running && generation.get() == expectedGeneration

    private fun runSession(
        connection: ActiveConnection,
        myGeneration: Long,
    ): Boolean {
        val socket = connection.socket
        var channel: Iap2LinkChannel? = null
        var established = false
        try {
            val stream =
                StreamDuplexStream(socket.inputStream, socket.outputStream) {
                    closeConnection(connection, "link_stream_closed")
                }
            synchronized(this) {
                if (!running || generation.get() != myGeneration || connection.closed.get()) {
                    closeConnection(connection, "cancelled_before_channel")
                    return false
                }
                channel =
                    Iap2LinkChannel(
                        stream,
                        name = "iap2-bt-car",
                        adapterMode = false,
                        carLink = true,
                        log = log,
                        attemptId = connection.attempt.id,
                        attemptStartedElapsedMs = connection.attempt.startedElapsedMs,
                    )
                activeChannel = channel
            }
            Iap2Diagnostics.record(
                log,
                connection.attempt.id,
                connection.attempt.startedElapsedMs,
                "event=state state=LINK_INITIALIZATION connectedAtEpochMs=${connection.connectedAtEpochMs} " +
                    "initializationStartedEpochMs=${System.currentTimeMillis()} socketConnected=${socketConnected(socket)}",
            )
            val active = channel ?: throw IOException("iAP2 channel initialization failed")
            active.runSenderSession(
                context,
                SESSION_TIMEOUT_MILLIS,
                log,
                onEndpoint,
                onWifiCredentials,
                onEndpointUpdate,
                onLinkClosed,
                knownCarSsid,
                onGeneration,
            )
            established = true
        } catch (error: IOException) {
            log("BT-C: SESSION failed - ${error.message}")
            Iap2Diagnostics.recordFailure(
                log,
                connection.attempt.id,
                connection.attempt.startedElapsedMs,
                if (channel == null) "socket_stream_setup" else "sender_session",
                error,
            )
        } catch (error: RuntimeException) {
            Iap2Diagnostics.recordFailure(
                log,
                connection.attempt.id,
                connection.attempt.startedElapsedMs,
                "session_processing",
                error,
            )
        } finally {
            channel?.close() ?: closeConnection(connection, "session_ended_without_channel")
            synchronized(this) {
                if (activeChannel === channel) activeChannel = null
                currentConnection.compareAndSet(connection, null)
            }
            Iap2Diagnostics.record(
                log,
                connection.attempt.id,
                connection.attempt.startedElapsedMs,
                "event=state state=SESSION_CLOSED result=${if (established) "session_ended" else "failed"}",
            )
            log("BT-C: session round ended")
        }
        return established
    }

    private fun socketConnected(socket: BluetoothSocket): String =
        try {
            socket.isConnected.toString()
        } catch (_: SecurityException) {
            "permission_denied"
        }

    private fun closeConnection(
        connection: ActiveConnection,
        origin: String,
    ) {
        if (!connection.closed.compareAndSet(false, true)) return
        currentConnection.compareAndSet(connection, null)
        Iap2Diagnostics.record(
            log,
            connection.attempt.id,
            connection.attempt.startedElapsedMs,
            "event=socket_close origin=$origin socketConnected=${socketConnected(connection.socket)}",
        )
        try {
            connection.socket.close()
        } catch (error: IOException) {
            Iap2Diagnostics.recordFailure(log, connection.attempt.id, connection.attempt.startedElapsedMs, "socket_close", error)
        }
    }

    /**
     * Actively end the current BT control session (the reconnect loop is unaffected). Used to reproduce the retired control channel
     * state before AirPlay pairing.
     */
    fun detachCurrentSession() {
        val channel = activeChannel
        if (channel != null) {
            activeChannel = null
            channel.close()
            log("BT-C: current control session actively disconnected")
        } else {
            currentConnection.get()?.let { closeConnection(it, "detach_without_channel") }
        }
    }

    @Synchronized
    fun stop() {
        running = false
        runningSingleAttempt = false
        // Increment the generation: even if a thread is stuck in connect() it will later kill itself on generation mismatch and not
        // revive on the next start
        generation.incrementAndGet()
        val channel = activeChannel
        if (channel != null) {
            channel.close()
        } else {
            currentConnection.get()?.let { closeConnection(it, "client_stop_before_channel") }
        }
        thread?.interrupt()
        thread = null
        log("BT-C: stopped")
    }

    private fun sleepQuietly(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (_: InterruptedException) {
        }
    }
}

internal object Iap2RetryPolicy {
    fun backoffMillis(failureCount: Int): Long {
        val exponent = (failureCount.coerceAtLeast(1) - 1).coerceAtMost(4)
        return (3_000L * (1 shl exponent)).coerceAtMost(30_000L)
    }
}

/**
 * Inbound session gate: while an iAP2 session initiated by the head unit is active, the outbound client pauses connection attempts.
 * Reason: a head unit usually has a single wireless iAP2 context, and links opened in both directions interfere with each other.
 */
object BtSessionGate {
    /**
     * Bluetooth address of the last iAP2 peer (the car), outbound or inbound. The lock-screen virtual device is
     * associated with it; with target "Auto" the actual peer is the only reliable source.
     */
    @Volatile
    var lastPeerAddress: String? = null

    /** An inbound (head unit initiated) iAP2 session is active: outbound pauses so two RFCOMM links do not step on each other. */
    @Volatile
    var inboundActive: Boolean = false
        private set

    @Volatile
    private var outboundActive: Boolean = false

    fun tryAcquireInbound(): Boolean =
        synchronized(this) {
            if (inboundActive || outboundActive || sessionActive) {
                false
            } else {
                inboundActive = true
                true
            }
        }

    fun releaseInbound() {
        synchronized(this) { inboundActive = false }
    }

    fun tryAcquireOutbound(): Boolean =
        synchronized(this) {
            if (inboundActive || outboundActive || sessionActive) {
                false
            } else {
                outboundActive = true
                true
            }
        }

    fun releaseOutbound() {
        synchronized(this) { outboundActive = false }
    }

    /**
     * A CarPlay session is established (set after any path obtains an endpoint, maintained by SessionController):
     * suspends all outbound connection attempts (quiet mode); typically it stops probing the Audi while connected to DiPlay.
     * Cleared by SessionController when the session ends / on manual disconnect.
     */
    @Volatile
    var sessionActive: Boolean = false
}
