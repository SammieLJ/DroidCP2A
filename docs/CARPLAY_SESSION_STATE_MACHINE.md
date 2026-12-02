# DroidCP2A CarPlay Session State Machine

> Describes the end-to-end Wireless CarPlay sender state machine implemented in `SessionController.kt`, `bt/`, `iap2/`, `net/`, `airplay/`, `video/`, `audio/`, and `input/`.

---

## 1. High-Level Session Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Idle

    Idle --> PermissionsAndShizukuCheck: User taps Connect / ACL_CONNECTED auto-start
    PermissionsAndShizukuCheck --> Idle: Missing permissions / BT off
    PermissionsAndShizukuCheck --> BootstrapWaiting: Start CarPlayService + CtrlAdvertiser + BT Bootstrap

    state BootstrapWaiting {
        [*] --> RoleDispatch
        RoleDispatch --> OutboundClient: PHONE_SOURCE_CLIENT / OUTBOUND_DIAGNOSTIC
        RoleDispatch --> InboundServer: ADAPTER_LISTENER (or Dual-Mode in HEAD)
        OutboundClient --> RfcommConnected: RFCOMM ...decacaff
        InboundServer --> RfcommConnected: Accept ...decacafe
    }

    BootstrapWaiting --> Iap2LinkNegotiation: RFCOMM Socket Connected
    Iap2LinkNegotiation --> Iap2ControlSession: Engine State == NORMAL
    Iap2LinkNegotiation --> BootstrapWaiting: Timeout / EOF -> Retry with backoff

    state Iap2ControlSession {
        [*] --> Identification: 0x1D00 -> 0x1D01 -> 0x1D02
        Identification --> MfiAuth: 0xAA00 -> 0xAA01 -> 0xAA02 -> 0xAA03
        MfiAuth --> MfiFailedClosed: Working Tree mfiVerifier == null
        MfiAuth --> GreetingsAndEA: Verified (or HEAD permissive) -> 0xAA05 + 0x4E09..0x4E0C + 0xEA00
        GreetingsAndEA --> WifiExchange: Optional 0x6800->0x6801 + 0x5702->0x5703
        WifiExchange --> CarPlayStartWait: 0x4300 -> wait 0x4301 (or mDNS/known-SSID fallback)
        CarPlayStartWait --> KeepAlivePump: 0x4E0E -> Emit CarPlayEndpoint
    }

    MfiFailedClosed --> BootstrapWaiting: Session fails & retries (current WT blocker)

    Iap2ControlSession --> WifiHandoff: onWifiCredentials (0x5703) / onCarPlayEndpoint
    WifiHandoff --> MdnsAndInvite: Bind Process Network + Re-register _carplay-ctrl._tcp
    MdnsAndInvite --> AirPlayPairing: GET /ctrl-int/1/connect OR _airplay._tcp OR Gateway:7000

    state AirPlayPairing {
        [*] --> CheckFeatures
        CheckFeatures --> PlaintextSetup: bit38 HK_PAIRING_AND_ENCRYPT == false
        CheckFeatures --> HomeKitPairSetup: Unknown or bit38 == true
        HomeKitPairSetup --> HomeKitPairVerify: M1..M6 OK
        HomeKitPairSetup --> HomeKitPairVerify: 403 -> Paired Fast-Path
        HomeKitPairSetup --> PlaintextSetup: 404/405/455/501 -> et=NONE
        HomeKitPairVerify --> ControlEncrypted: M1..M4 OK (ChaCha20-Poly1305)
        HomeKitPairVerify --> HomeKitPairSetup: 403 -> Backoff 5s & retry (or DiPlay BT-retire hack)
    }

    AirPlayPairing --> RtspSessionSetup: Control Keys or et=NONE
    RtspSessionSetup --> StreamingActive: /info + /setup + modesChanged + hidSetInputMode + Screen SETUP(110) + openDataPort + RECORD

    state StreamingActive {
        [*] --> MediaRunning
        MediaRunning --> MediaRunning: VideoSender + AudioSender + TimingServer + KeepAlive(5s) + Feedback(1s) + EventChannel + VirtualIap2Link + ModesReclaim
    }

    StreamingActive --> SessionEnded: VideoSender.onEnded(byPeer) / User Disconnect
    SessionEnded --> BootstrapWaiting: waitForReconnect == true
    SessionEnded --> Idle: User Disconnect or waitForReconnect == false
```

---

## 2. Sub-State Machines & Transitions

### 2.1 Bluetooth Bootstrap & Role Selection (`SessionController.startConnection`)
- **Inputs**: `TargetDevicePrefs.get(context)`, `AdapterMode.looksLikeAdapter(target?.name)`, `DisplayPrefs.iap2SingleAttempt(context)`.
- **Current Working Tree (`Iap2ConnectionRolePolicy.select`)**:
  - `ADAPTER_LISTENER`: Stops `Iap2BluetoothClient`, starts `Iap2BluetoothServer` (`"Wireless iAP"`, `...decacafe`).
  - `OUTBOUND_DIAGNOSTIC`: Stops `Iap2BluetoothServer`, runs `Iap2BluetoothClient(singleAttempt = true)` (`...decacaff`, bypasses SDP filter for explicit target).
  - `PHONE_SOURCE_CLIENT`: **Stops `Iap2BluetoothServer`**, runs `Iap2BluetoothClient(singleAttempt = false)` (`...decacaff`). *(Note: `HEAD` ran both `Iap2BluetoothClient` and `Iap2BluetoothServer` concurrently via `BtSessionGate`.)*
- **Concurrency Gate (`BtSessionGate`)**:
  - Only one session may hold `inboundActive`, `outboundActive`, or `sessionActive` at a time.
  - Once AirPlay pairing/streaming starts (`sessionActive = true`), outbound BT probing pauses until `retireSession()` or `VideoSender.onEnded`.

### 2.2 iAP2 Link Engine (`Iap2LinkEngine`)
- **States**: `IDLE` → `NEGOTIATING` → `NORMAL` → `DEAD`.
- **Modes**:
  1. `start()` (initiator): sends `FF 55 02 00 EE 10` marker + `FF 5A` `SYN` (`control=0x80`).
  2. `startCarLinkProbe()` (used by `Iap2LinkChannel` when `carLink=true && !adapterMode` in working tree): enters `NEGOTIATING`, sends `DETECT` marker every 200 ms, waits for peer marker/SYN before sending our `SYN`.
  3. `startResponder()` / `adapterResponder`: waits for peer's first bytes, echoes marker, echoes peer's `SYN` payload in `SYN|ACK`.
- **Special Rules**:
  - Pure `SYN` (`control & ACK == 0`) always receives `SYN|ACK` with a fresh own sequence number (`sendSynchronizationEcho`); identical `SYN` retransmissions replay the exact previous echo byte-for-byte.
  - Adopts peer's control session ID (e.g., `1` on Audi MIB3 vs `10` on DiPlay/catplay).
  - `renegotiateOnPeerMarker`: 2 consecutive peer markers within 3 s during `NORMAL` triggers marker + new `SYN` renegotiation (Cadillac CT5).

### 2.3 iAP2 Control Session (`Iap2SenderSession`)
1. **Identification**: `0x1D00` → `0x1D01` (extracts identity, send/recv lists, EA protocols, `ReceiverProfile.classify` + `linkGenerationOf`) → `0x1D02`.
2. **MFi Authentication**:
   - `0xAA00` → `0xAA01` (certificate).
   - Challenge loop (`runMfiChallenge`): ordered by `MfiLengthMemory` and `LEGACY_RECEIVER_MARKERS` (`20B/32B/16B` vs `32B/20B/16B`).
   - Working tree gate (`requireMfiVerification`): checks `mfiVerifier != null` and `MfiVerificationResult.VERIFIED` before sending `0xAA05`.
   - `0xAA05` (`MFI_AUTHENTICATION_SUCCEEDED`).
3. **Greetings & EA**: `0x4E0D`, `0x4E0A`, `0x4E09`, `0x4E0B`, `0x4E0C` sent immediately after `0xAA05` (required by BMW iD8.5); `0xEA00` (with string param 1) + 500 ms probe for `0xEA03`; optional 2 s wait for `0x6800` → `0x6801`.
4. **Wi-Fi Handoff**:
   - If `wifiGen != NEW`: `0x5702` → staged wait (`1.5 s` + force greetings `1.3 s` + resend `0x5702`) for `0x5703` → fires `onWifiCredentials` immediately.
   - Sends `0x4300` (`CarPlayAvailability`, fire-and-forget); waits for `0x4301` (`3 s` or `8 s` if `wifiFromExchange == null`, skipped if not in send list).
   - Fallback when `0x4301` missing: uses `wifiFromExchange`, else `knownCarSsid`, else empty endpoint if `0x4301` declared (waits in keep-alive for late `0x4301`), else throws `IOException`.
   - Sends `0x4E0E` (`DeviceTransportIdentifier`, fire-and-forget).
5. **Keep-Alive Pump (`pumpIncomingForever`)**:
   - Keeps RFCOMM alive for `0x5702` resends, late `0x4301` (`onEndpointUpdate`), `0x5000`/`0x5002` (NowPlaying), `0x5200`/`0x5203` (RouteGuidance).

### 2.4 Wi-Fi & AirPlay Phase (`SessionController.onCarPlayEndpoint` + `AirPlayClient`)
1. **Wi-Fi Join (`autoJoinCarWifi` / `joinCarWifi`)**:
   - Preferred: Shizuku `cmd wifi connect-network` + `bindCurrentWifi()` (`bindProcessToNetwork`).
   - Fallback: `WifiNetworkSpecifier` (5 s window → quick fallback → 20 s resend → deep fallback `connect-network`) → manual WLAN prompt.
2. **mDNS & Ctrl Invite**:
   - `ctrlAdvertiser.ensureForNetwork(ssid, force=true, network)` registers `_carplay-ctrl._tcp` (`name=sender`, `srcvers=950.7.1`, `id=<real BT MAC>`).
   - `endpointBrowser.start()` discovers `_airplay._tcp` filtered by local subnet.
   - `awaitCtrlInvite()` waits for `GET /ctrl-int/1/connect` or `_airplay._tcp` (unless `0x4301` already gave usable IP + port).
   - Host resolution order (`EndpointHosts`): IPv4 → Global IPv6 → Link-local IPv6 (with `%iface` scope) → Gateway fallback (`:7000`).
3. **Pairing (`runPairingLoop`, 120 s window)**:
   - `PairSetupClient` (`X-Apple-HKP: 2`) → `PairVerifyClient` (`X-Apple-PD: 1`).
   - `403` sets `pairingForbidden=true`, switches to paired fast-path `PairVerify`, and uses 5 s backoff (never drops BT, never downgrades to `et=NONE`).
   - `404/405/455/501` sets `pairingUnsupported=true` → switches to `et=NONE` plaintext + AES-128-CTR stream.
   - Non-403 failure on bench (`attemptedPairing && pairSetupRejected` without `pairingForbidden`) triggers DiPlay BT-retire hack once.
4. **RTSP Bring-up & Streaming**:
   - `GET /info` (with side-connection retry at +25 s if refused in-session) → `TimingServer.start()` → `SETUP /setup` (session) → `connectEventChannel()` → `assertModes()` (`modesChanged`) → `sendHidSetInputMode()` → `runScreenStream(110)` → `startKeepAlive()` + `startFeedbackLoop()` → `runIapTunnel(130)` / `armMib3VirtualLink()` → `VideoSender.openDataPort()` → `RECORD` → `VideoSender.start()` → `startAudioChannel()` + `startAltScreen()` → second `RECORD` if audio/alt added.
5. **Teardown (`VideoSender.onEnded(byPeer)` / `retireSession` / `disconnect`)**:
   - Stops `AltScreen`, `VideoSender`, `AudioSender`, `CarMicController`, `HiddenDisplaySource`, `AirPlayClient` (`TEARDOWN` + `release()`), restores orientation overrides, forgets app-saved hotspot, restores phone screen, and if `byPeer && !waitForReconnect`, shuts down Bluetooth and hotspot cleanly.
