# Geely CityRay Critical Bluetooth / iAP2 Discovery Investigation

> **Scope**: Technical root-cause analysis of why DroidCar / DroidCP2A failed to establish a Bluetooth iAP2 session with the Geely CityRay head unit, based on the supplied runtime log evidence and direct inspection of both `HEAD` (`38d7f55`, original DroidCar) and the current uncommitted working tree.
>
> **Restriction Respected**: No source files were modified. No iAP2 UUID was invented. Successful mDNS registration is **not** treated as CarPlay connectivity.

---

## 1. Supplied Runtime Log Evidence Mapping

| Observed Log Symptom | Exact Code Path Producing It | Meaning |
|---|---|---|
| `BT-C starts and searches for the head unit wireless iAP2 service.` | `Iap2BluetoothClient.start()` (`HEAD`: line 183; WT: lines 306–313) | Outbound client started looking for `...decacaff` across bonded devices. |
| `BT server starts listening on RFCOMM Channel -1.` | `Iap2BluetoothServer.start()` (`HEAD`: line 122; WT: line 122) via `adapter.listenUsingRfcommWithServiceRecord(wantedName, IPHONE_IAP2_UUID)` | Android's `BluetoothServerSocket.toString()` printed `Channel: -1` (see §4). |
| `CTRL server starts on TCP port 42547.` & `mDNS sender registration succeeds.` | `SessionController.startConnection()` (`Bg.run("ctrl-publish") { ctrlAdvertiser?.start() }`) → `CarPlayCtrlAdvertiser.start()` (`ServerSocket(0)` + `nsdManager.registerService`) | Local TCP server and NSD registration started **unconditionally at button press** before any Bluetooth or car Wi-Fi connection. It only proves local Android NSD accepted the call on the phone's current network—**not** that the car can see it or that CarPlay is connected. |
| `BT-C reports: "skipping paired device without an iAP2 service".` | `Iap2BluetoothClient.connectLoop()` → `awaitIap2Service(device)` (`HEAD`: lines 102–147, 250–254; WT: lines 121–231, 374–388) | Auto mode (no pinned target) ran the SDP gate on the paired Geely device, failed to match `ACCESSORY_IAP2_UUID`, and skipped it without calling `createRfcommSocketToServiceRecord` or `BtProfiles.disconnect`. |
| `No iAP2 session is established. No Wi-Fi, AirPlay or RTSP connection follows.` | Downstream of `Iap2BluetoothClient` / `Iap2BluetoothServer` | Because neither outbound nor inbound RFCOMM connected, `Iap2SenderSession` never ran (`0x5703` / `0x4301` never arrived), so Wi-Fi join and AirPlay never started. |

---

## 2. Task-by-Task Technical Findings

### Task 1: Exact Code Responsible for Bluetooth SDP / Service Discovery
1. **`app/src/main/java/io/github/ezn24/droidcar/bt/Iap2BluetoothClient.kt`**:
   - `awaitIap2Service(device: BluetoothDevice)`:
     - In **`HEAD`** (lines 102–147): reads `device.uuids`, registers `BroadcastReceiver` for `BluetoothDevice.ACTION_UUID`, calls `device.fetchUuidsWithSdp()`, waits up to `SDP_PROBE_TIMEOUT_MILLIS` (`2_500L` ms), and caches `Boolean` in `iap2ServiceCache`.
     - In **working tree** (lines 121–231): returns `SdpProbeResult(SdpStatus.FOUND | ABSENT | UNKNOWN, reason, discoveredUuids)`, caches `FOUND`/`ABSENT` and retries `UNKNOWN` after `SDP_UNKNOWN_RETRY_MILLIS` (`5_000L` ms).
   - `candidateDevices(adapter, target)` (`HEAD` lines 470–499; WT lines 518–557): enumerates `adapter.bondedDevices` and sorts/filters by cached `ACCESSORY_IAP2_UUID`.
   - `connectLoop(...)` (`HEAD` lines 236–260; WT lines 324–394): invokes `awaitIap2Service(device)` when no explicit target is set (`targetProvider() == null` in `HEAD`; `attemptTarget == null` in WT).
2. **`app/src/main/java/io/github/ezn24/droidcar/MainActivity.kt`**:
   - `startTargetScan()` (lines 1800–1875): uses `adapter.startDiscovery()` + `BluetoothDevice.ACTION_FOUND` / `ACTION_BOND_STATE_CHANGED` for pairing/selecting devices in UI (not SDP service UUID lookup).

### Task 2: iAP2 UUIDs and Expected Connection Direction
- **Accessory-side iAP2 UUID (`ACCESSORY_IAP2_UUID`)**:
  - Exact constant in `Iap2BluetoothClient.kt:52`:
    `00000000-deca-fade-deca-deafdecacaff`
  - Direction: **Phone (Sender/Client) → Head Unit (Accessory/Server)** via `device.createRfcommSocketToServiceRecord(ACCESSORY_IAP2_UUID)` (`Iap2BluetoothClient.kt:577`).
- **Phone-side iAP2 UUID (`IPHONE_IAP2_UUID`)**:
  - Exact constant in `Iap2BluetoothServer.kt:53`:
    `00000000-deca-fade-deca-deafdecacafe`
  - Direction: **Head Unit / Adapter (Client) → Phone (Sender/Server)** via `adapter.listenUsingRfcommWithServiceRecord(wantedName, IPHONE_IAP2_UUID)` (`Iap2BluetoothServer.kt:116`).
  - Published SDP `serviceName`: `"iAP2"` (`SDP_NAME`) when `AdapterMode.active == false`, or `"Wireless iAP"` (`ADAPTER_SDP_NAME`) when `AdapterMode.active == true` (`Iap2BluetoothServer.kt:54–57, 93`).

### Task 3: Bluetooth Device Enumeration and Filtering
In `Iap2BluetoothClient.kt`:
1. `adapter.bondedDevices` retrieves all system-paired Bluetooth devices (`HEAD` line 471; WT line 524).
2. **If an explicit target is selected** (`TargetDevicePrefs.get(context) != null`):
   - `candidateDevices()` returns only bonded devices matching `target.address` (case-insensitive).
   - `connectLoop()` **bypasses `awaitIap2Service(device)`** and directly disconnects HFP/A2DP profiles (`BtProfiles.disconnect`) and attempts `createRfcommSocketToServiceRecord(ACCESSORY_IAP2_UUID)`.
3. **If no target is selected ("Auto" mode, `target == null`)**:
   - `candidateDevices()` returns all bonded devices sorted with cached `ACCESSORY_IAP2_UUID` first.
   - `connectLoop()` calls `awaitIap2Service(device)` **first**; if not found, it logs `"skipping..."` and `continue`s — **never calling `BtProfiles.disconnect()` and never calling `createRfcommSocketToServiceRecord()`**.
4. In `Iap2BluetoothServer.acceptLoop()` (`Iap2BluetoothServer.kt:171–184`), if `target != null`, connections from non-matching addresses are rejected; if `target == null`, any paired peer is accepted.

### Task 4: Meaning of `RFCOMM Channel: -1`
In `Iap2BluetoothServer.kt:116–122`:
```kotlin
val listener = adapter.listenUsingRfcommWithServiceRecord(wantedName, IPHONE_IAP2_UUID)
log("BT: listening on $wantedName ($listener), waiting for the receiver to connect back...")
```
- Notice `Iap2BluetoothServer.kt:59` explicitly defines `CHANNEL_REGEX = Regex("Channel:\\s*(-?\\d+)")` because `BluetoothServerSocket.toString()` returns `"ServerSocket: Type: TYPE_RFCOMM Channel: -1"`.
- **What it means in Android**: When `BluetoothAdapter.listenUsingRfcommWithServiceRecord(name, uuid)` is called, Android constructs a `BluetoothServerSocket` with `mChannel = -1` (signifying dynamic/UUID-based channel allocation) and delegates RFCOMM channel allocation + SDP record registration to the system Bluetooth service asynchronously/via Binder. In AOSP `BluetoothServerSocket`, the Java wrapper's `mChannel` field often remains `-1` in `toString()`, even when the system service has assigned an RFCOMM SCN (1–30) and published the SDP record.
- **Implication**: `Channel: -1` in the `toString()` log is **normal Android framework wrapper formatting**, not proof that listening failed (if SDP/socket bind fails, `listenUsingRfcommWithServiceRecord` throws `IOException`). However, it also means the app cannot verify from `listener.toString()` which RFCOMM SCN was actually published in SDP.

### Task 5: Does the Implementation Support Both Sender-Initiated and Receiver-Initiated RFCOMM?
- **In `HEAD` (original DroidCar)**: **Yes, both simultaneously** (except in `AdapterMode`, which stops `Iap2BluetoothClient`). `SessionController.startConnection()` started both `bluetoothClient?.start()` (outbound `...caff`) and `bluetoothServer?.start()` (inbound `...cafe`), using `BtSessionGate` (`tryAcquireInbound()` / `tryAcquireOutbound()`) to ensure only one active iAP2 session runs at a time.
- **In the current uncommitted working tree**: **NO — broken regression for receiver-initiated native cars!**
  - `SessionController.kt:840–870` uses `Iap2ConnectionRolePolicy.select(AdapterMode.active, singleIap2Attempt)`.
  - Unless the target name matches `AdapterMode.NAME_PATTERNS` (`smartbox`, `carlink`, `carlinkit`, `autokit`, `cpc200`), `Iap2ConnectionRolePolicy` returns `PHONE_SOURCE_CLIENT` (or `OUTBOUND_DIAGNOSTIC`), and **both branches explicitly call `bluetoothServer?.stop()`**!
  - Therefore, in the current working tree, a Geely CityRay (whose name does not match `AdapterMode`) **cannot** connect inbound to `...decacafe` at all.

### Task 6: Can Geely Head Unit SDP Records Be Inspected via Android APIs?
**Yes**, with caveats:
1. **Cached SDP UUIDs**: `BluetoothDevice.getUuids()` (`Array<ParcelUuid>?`, requires `BLUETOOTH_CONNECT` on API 31+) returns SDP service UUIDs cached by Android from pairing or the most recent SDP query.
2. **Active SDP Query**: `BluetoothDevice.fetchUuidsWithSdp()` triggers a live SDP ServiceSearchAttributeRequest over BR/EDR and delivers results asynchronously via `BluetoothDevice.ACTION_UUID` (`EXTRA_UUID` / updated `device.uuids`).
   - *Working tree improvement*: `Iap2BluetoothClient.rememberSdpResult()` (`Iap2BluetoothClient.kt:244–247`) already logs `discoveredUuids=...` under `IAP2-DIAG event=sdp_probe` (which `HEAD` did not log).
3. **Host-side ADB Inspection**: `adb shell dumpsys bluetooth_manager` prints the full cached SDP UUIDs per bonded device and active RFCOMM server/client sockets.
4. **Limitation**: Android's public `BluetoothDevice` API exposes only the list of `ParcelUuid`s, **not** raw SDP attributes (such as `ServiceName`, `ProtocolDescriptorList` RFCOMM SCN, or vendor-specific attributes). Also, if the head unit disables or hides its iAP2 SDP record while HFP/A2DP are connected or before CarPlay is triggered on the head-unit UI, `fetchUuidsWithSdp()` will not see `...decacaff` until that state changes.

### Task 7: Effect of Missing `BLUETOOTH_SCAN` and `NEARBY_WIFI_DEVICES` Permissions
- **`HEAD` (`DroidCar` original)**:
  - `MainActivity.ensureBluetoothReady()` only checked `BLUETOOTH_CONNECT` (and `ACCESS_FINE_LOCATION` on Android 12). It did **not** request `BLUETOOTH_SCAN` or `NEARBY_WIFI_DEVICES` before `startConnection()`.
  - `Iap2BluetoothClient.hasPermission()` only checked `BLUETOOTH_CONNECT`.
  - **Impact on SDP**: `bondedDevices`, `device.uuids`, `device.fetchUuidsWithSdp()`, and `createRfcommSocketToServiceRecord()` are gated on **`BLUETOOTH_CONNECT`**, *not* `BLUETOOTH_SCAN` or `NEARBY_WIFI_DEVICES`. Thus, missing `BLUETOOTH_SCAN` / `NEARBY_WIFI_DEVICES` was **not** the direct cause of `fetchUuidsWithSdp()` failing to see `...decacaff`.
  - Note: `adapter.cancelDiscovery()` (`Iap2BluetoothClient.kt:371`) requires `BLUETOOTH_SCAN` on Android 12+, and was wrapped in `runCatching { ... }`. `MainActivity.startTargetScan()` (`adapter.startDiscovery()`) explicitly checks/requests `BLUETOOTH_SCAN`.
- **Current Working Tree (`CarPlayPermissionPolicy`)**:
  - `CarPlayPermissionPolicy.connection(sdkInt)` now requests `BLUETOOTH_CONNECT` + `BLUETOOTH_SCAN` (API 31+) and `NEARBY_WIFI_DEVICES` (API 33+) up front in `MainActivity.ensureBluetoothReady()`.
  - `Iap2BluetoothClient.hasPermission()` now checks `CarPlayPermissionPolicy.bluetooth(sdkInt)` (both `BLUETOOTH_CONNECT` AND `BLUETOOTH_SCAN`), so missing `BLUETOOTH_SCAN` now **blocks `Iap2BluetoothClient.start()`** with `IAP2-DIAG event=permission_blocked`.

### Task 8: Comparison with `carplayd`, `catplay`, and `xcertplay`
- **`r58Playz/carplayd`**: Wired USB only (USB NCM + host role-switch); has no Bluetooth SDP or RFCOMM wireless CarPlay bootstrap.
- **`catplay-labs/catplay`**: Dual-role wireless stack; models both iPhone (`...decacafe`, `"Wireless iAP"`) and accessory (`...decacaff`) wireless iAP2 roles, separating `DETECT` (`FF 55 02 00 EE 10`) from `SYN` negotiation.
- **`shilapi/xcertplay` (and `DiPlay`)**: Receiver/head-unit role on Android. `CarPlayController` scans bonded `PHONE_SMART` devices and initiates RFCOMM **outbound from the head unit to the iPhone's `00000000-deca-fade-deca-deafdecacafe` (`IAP2_IPHONE_UUID`)** — it does **not** require the phone to initiate to `...decacaff`. Some real head units (and Carlinkit-style adapters) follow this same **head-unit-initiated** pattern toward `...decacafe` (and look for `"Wireless iAP"` in SDP)!

### Task 9: Exact Reasons Why the Paired Geely Device Was Skipped

1. **CRITICAL BUG IN `HEAD` (`Iap2BluetoothClient.kt:110` in commit `38d7f55`) — `ParcelUuid` compared to `UUID`**:
   ```kotlin
   // HEAD (BROKEN):
   fun cachedHas(): Boolean =
       runCatching {
           device.uuids?.any { it == ACCESSORY_IAP2_UUID } == true
       }.getOrDefault(false)
   ```
   `BluetoothDevice.getUuids()` returns `Array<ParcelUuid>?`, whereas `ACCESSORY_IAP2_UUID` is `java.util.UUID`. In Java/Kotlin, `ParcelUuid.equals(UUID)` **always returns `false`**!
   - Even if Geely CityRay **did** advertise `00000000-deca-fade-deca-deafdecacaff` in SDP, `cachedHas()` in `HEAD` **always evaluated to `false`**, cached `false` in `iap2ServiceCache`, and skipped the device with `"no iAP2 service found"`!
   - *(Note: The current working tree already fixed this line to `device.uuids?.map { it.uuid }.orEmpty()` at lines 132 & 216.)*

2. **Why Geely CityRay May Still Not Expose `...decacaff` in Auto Mode (Even After the `.uuid` Fix)**:
   - **Reason A — HFP/A2DP Connected Suppresses CarPlay Service (`BtProfiles` ordering bug)**: `Iap2BluetoothClient.connectLoop()` checks `awaitIap2Service(device)` **before** calling `BtProfiles.disconnect(context, device)`. On cars like Audi MIB3 (and likely Geely GKUI/Flyme/ECARX units), CarPlay iAP2 does not become active/discoverable while HFP/A2DP is connected. Skipping on SDP prevents `BtProfiles.disconnect` from ever executing.
   - **Reason B — Geely CityRay May Be RFCOMM Initiator (`...decacafe`), Not Server (`...decacaff`)**: If Geely dials the phone's `...decacafe` service (like `xcertplay`, `DiPlay`, and wireless adapters), Geely will never expose `...decacaff` in its own SDP! Meanwhile:
     - In the **current working tree**, `Iap2ConnectionRolePolicy` stops `Iap2BluetoothServer` (`...decacafe`) whenever the device name doesn't match `AdapterMode` (`smartbox`/`carlink`...), blocking Geely from dialing in!
     - On `Iap2BluetoothServer`, `SDP_NAME` is `"iAP2"` instead of `"Wireless iAP"` (real iPhones publish `"Wireless iAP"` for `...decacafe`; strict head units that check the SDP service name or `BluetoothClass` may ignore `"iAP2"`).
   - **Reason C — Target Not Pinned + SDP Timing/Cache**: Android's cached `device.uuids` from initial Bluetooth pairing may not include `...decacaff` if CarPlay wasn't enabled yet, or `fetchUuidsWithSdp()` may exceed the `2.5 s` `SDP_PROBE_TIMEOUT_MILLIS` (in `HEAD`, a timeout permanently cached `false` for that run).
   - **Reason D — Working Tree MFi Gate Blocker**: Even once Bluetooth RFCOMM connects, the working tree's `Iap2SenderSession` has `mfiVerifier = null` and fails closed before `0xAA05`, preventing Wi-Fi/AirPlay from ever starting.

---

## 3. Recommended Minimal Code Changes (For Next Implementation Step — Not Applied Yet)

1. **Preserve the `.uuid` fix in `Iap2BluetoothClient.awaitIap2Service`** (`it.uuid == ACCESSORY_IAP2_UUID`), and **keep `Iap2BluetoothServer` (`...decacafe`) running concurrently** in `SessionController.startConnection()` when `Iap2ConnectionRolePolicy` is in normal native/auto mode (revert the `bluetoothServer?.stop()` in `PHONE_SOURCE_CLIENT`, keeping `BtSessionGate` arbitration as in `HEAD`).
2. **Test `"Wireless iAP"` as `Iap2BluetoothServer` SDP service name** (or configurable/default `"Wireless iAP"`, matching real iPhones, rather than only in `AdapterMode`), so head units checking the SDP ServiceName recognize the phone as an iPhone.
3. **Select Geely CityRay as Explicit Target & Fix Profile-Disconnect / SDP Retry**:
   - In Auto mode, if `sdp.status == SdpStatus.ABSENT` or `UNKNOWN` and the device currently has HFP/A2DP connected (`BtProfiles.connectedNames`), avoid permanently caching `ABSENT` across profile state changes (or allow an explicit target / user toggle to disconnect HFP/A2DP and re-probe SDP).
   - Increase `SDP_PROBE_TIMEOUT_MILLIS` from `2_500L` ms to `5_000L` ms for cold SDP queries.
4. **Log Full Raw SDP Diagnostics on Geely**:
   - Keep the working tree's `IAP2-DIAG event=sdp_probe ... discoveredUuids=...` logging so we immediately see every UUID Geely CityRay actually advertises.
5. **Unblock MFi Verification (`MfiAccessoryVerifier`)**:
   - Implement and inject a concrete `MfiAccessoryVerifier` in `SessionController` / `BtSession` (with real MFi cert-chain + signature verification and/or an explicit user-configurable compatibility/bench override), otherwise `0xAA03` will abort every session in the working tree before `0x5703` / Wi-Fi handoff.
