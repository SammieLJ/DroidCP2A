# DroidCP2A Protocol Gap Analysis

> **Audit Basis**: Verified directly against `c:\Users\User\Source_code\GitHub_repos\DroidCar` (`HEAD` commit `38d7f55` and current uncommitted working tree), unit test results (`111` suites / `545` unit tests passing, `0` failures), and `.\gradlew.bat assembleStandardDebug` build output (`app-standard-debug.apk`).
>
> **Important Distinction**: The workspace contains **uncommitted local changes** (`37` modified files + `8` new files) on top of `HEAD`. Several critical regressions/blocks in the working tree (`MfiAccessoryVerifier`, `Iap2ConnectionRolePolicy`) directly prevent end-to-end CarPlay sessions unless understood and resolved.

---

## 1. Overall Readiness Estimate

| Subsystem | Estimated Completion | Status Summary |
|---|---|---|
| **CarPlay Core Protocol Stack (iAP2 + Wi-Fi + mDNS + AirPlay + Video + Audio + HID)** | **~85–90%** | Implemented in clean-room Kotlin; verified on bench receivers (DiPlay, ChairPlay, WinPlay) and some cars (Audi MIB3 6318/3315/9310, BMW), **unverified on Geely CityRay**, and **currently blocked in the uncommitted working tree** by `mfiVerifier = null` and `Iap2ConnectionRolePolicy` disabling inbound `...decacafe`. |
| **Virtual Display Launcher, Compositor, Touch, Knob, Nav/Media Integration** | **~90–95%** | `HiddenDisplaySource`, `DualDisplayComposer`, `TouchRouter`, `KnobFocus`, `CarNowPlaying`, `CarRouteGuidance`, `CarInputServiceImpl` (Shizuku) are complete and unit-tested. |
| **Telephony Call Audio Routing (PSTN / VoIP over CarPlay Telephony Channel)** | **~15–20%** | Call UI/notification card exists (`call/`), mic uplink works (`CarMicController`), but CarPlay `audioType=telephony` stream (`type=100` bidirectional) and HID telephony hook/drop keys are not implemented (`AGENTS.md` §11). |
| **Multi-Protocol Support (CarLife, ICCOA, Android Auto)** | **~40–60%** | Experimental implementations exist (`carlife/`, `iccoa/`, `aa/` + `:aap`), unit-tested, mostly unverified on real cars. |
| **Overall Project (for functional Wireless CarPlay on Geely CityRay)** | **~70–75% code complete / ~50% real-car verified** | The user's intuition of "~50%" matches **real-world end-to-end readiness** once factoring in Geely BT/iAP2 bring-up, MFi verifier policy, and real-car testing/tuning. |

---

## 2. Stage-by-Stage Protocol Audit

Classification legend:
- **IMPLEMENTED AND VERIFIED**: Implemented in code and verified via unit/replay tests AND bench/real-car logs recorded in repo docs.
- **IMPLEMENTED BUT NOT VERIFIED**: Implemented in code (and/or unit-tested), but not yet verified on real cars or specifically unverified on Geely CityRay.
- **PARTIALLY IMPLEMENTED**: Core path exists, but key edge cases, fallbacks, or sub-features are incomplete.
- **MISSING**: Not implemented.
- **INCORRECT IMPLEMENTATION**: Current code (in `HEAD` or uncommitted working tree) has a concrete bug or architectural mismatch that breaks expected behavior.

| # | Protocol Stage | Source Files (`app/src/main/java/io/github/ezn24/droidcar/...`) | Classification | Findings & Gaps |
|---|---|---|---|---|
| **1** | **Bluetooth Discovery, SDP & Connection Direction** | `bt/Iap2BluetoothClient.kt`<br>`bt/Iap2BluetoothServer.kt`<br>`bt/Iap2ConnectionRolePolicy.kt`<br>`bt/BtProfiles.kt`<br>`bt/TargetDevicePrefs.kt`<br>`SessionController.kt` | **INCORRECT IMPLEMENTATION** (in both `HEAD` and working tree, for different reasons) | **1) `HEAD` bug**: `Iap2BluetoothClient.awaitIap2Service()` compares `ParcelUuid == UUID`, which is always `false`, causing every paired device in Auto mode to be skipped.<br>**2) Working-tree regression**: `Iap2ConnectionRolePolicy.select()` stops `Iap2BluetoothServer` (`...decacafe`) in `PHONE_SOURCE_CLIENT` mode, breaking any head unit that initiates RFCOMM to the phone.<br>**3) Profile-gate ordering**: `awaitIap2Service` runs *before* `BtProfiles.disconnect()`, so head units that hide `...decacaff` while HFP/A2DP are connected are skipped before profiles are dropped. |
| **2** | **iAP2 Link Layer** | `iap2/Iap2LinkEngine.kt`<br>`iap2/Iap2LinkPacket.kt`<br>`transport/Iap2LinkChannel.kt` | **IMPLEMENTED AND VERIFIED** (Audi/BMW/Bench)<br>**IMPLEMENTED BUT NOT VERIFIED** (working tree `carLink` probe + Geely) | Checksums, fragmenting, windowing, random initial sequence (`carLink`), fresh-sequence `SYN|ACK` per `SYN`, consecutive marker renegotiation, and `BtLinkReplayTest` pass. **Watch out**: working tree `Iap2LinkChannel` changed `carLink` from `engine.start()` (immediate marker+SYN) to `engine.startCarLinkProbe()` (sends `DETECT` marker first and waits for peer before `SYN`); verify Geely responds to `DETECT`-only probe! |
| **3** | **iAP2 Identification (`0x1D00`–`0x1D02`) & EA (`0xEA00`–`0xEA03`)** | `iap2/Iap2SenderSession.kt`<br>`iap2/Iap2Csm.kt`<br>`iap2/ReceiverProfile.kt` | **IMPLEMENTED AND VERIFIED** | Full CSM TLV codec, `0x1D01` parsing (identity + send/recv lists + EA protocols), `ReceiverProfile` (`WifiGen`, `LinkGeneration`), `0xEA00` string param 1 fix. |
| **4** | **MFi Authentication (`0xAA00`–`0xAA05`)** | `iap2/Iap2SenderSession.kt`<br>`iap2/MfiAccessoryVerifier.kt`<br>`iap2/MfiLengthMemory.kt`<br>`airplay/VirtualIap2Link.kt` | **INCORRECT IMPLEMENTATION** (Working Tree blocker)<br>**PARTIALLY IMPLEMENTED** (Verifier) | In `HEAD`, sender accepted `0xAA03` without verifying signature (allowed benches & real cars to proceed). In the **working tree**, `requireMfiVerification()` was added and **fails closed** when `mfiVerifier == null` — and **no `MfiAccessoryVerifier` implementation is wired in production** (`SessionController` / `BtSession` / `AirPlayClient` leave `mfiVerifier = null`). **Every CarPlay connection in the current working tree will abort at `0xAA03` before Wi-Fi handoff!** Meanwhile, `MfiLengthMemory` + `32B/20B/16B` challenge probing is implemented and verified. |
| **5** | **Wi-Fi Credential Exchange (`0x5702`/`0x5703`, `0x4300`/`0x4301`)** | `iap2/Iap2SenderSession.kt`<br>`iap2/CarPlayAvailability.kt` | **IMPLEMENTED AND VERIFIED** (Audi/Bench)<br>**PARTIALLY IMPLEMENTED** (New-protocol edge cases like Cadillac CT5) | Staged `0x5702`->`0x5703` with greeting rescue, `ReceiverProfile.WifiGen` dispatch, `0x4300` dual-group option, `0x4301` parsing (both 0-based and 1-based wireless params), late `0x4301` hot-update (`onEndpointUpdate`), credentialless known-SSID fallback. |
| **6** | **Wi-Fi Hotspot Association & Network Binding** | `net/WifiCarPlayConnector.kt`<br>`net/WifiConnectCommand.kt`<br>`net/WifiSavedNetworks.kt`<br>`net/CarNetwork.kt`<br>`SessionController.kt` | **IMPLEMENTED AND VERIFIED** (Audi/Honor/Samsung) | Shizuku silent `cmd wifi connect-network` + `bindCurrentWifi`, fallback to `WifiNetworkSpecifier` (5 s + 20 s resend + quick/deep fallbacks), `bindProcessToNetwork`, VPN bypass (`CarNetwork`), end-of-session forget cleanup. Unverified on Geely CityRay hotspot (e.g. WEP/WPA3/hidden SSID/band quirks). |
| **7** | **Bonjour / mDNS Discovery & Ctrl Server** | `net/CarPlayCtrlAdvertiser.kt`<br>`net/CarPlayServiceBrowser.kt`<br>`net/EndpointHosts.kt`<br>`net/AirPlayFeatures.kt` | **IMPLEMENTED AND VERIFIED** (Audi/Bench) | Advertises `_carplay-ctrl._tcp` (`name=sender`, `srcvers=950.7.1`, real BT MAC via Shizuku), handles `GET /ctrl-int/1/connect`, browses `_airplay._tcp`, filters by IPv4 `/24` or IPv6 link-local/global `/64`, gateway fallback. Note: `CarPlayCtrlAdvertiser` starts *at `startConnection()`* before Wi-Fi join, so early `mDNS registration succeeded` in logs does not prove car reachability. |
| **8** | **AirPlay Pairing & Control Encryption** | `airplay/AirPlayClient.kt`<br>`airplay/PairingClients.kt`<br>`airplay/Srp6aClient.kt`<br>`airplay/AirPlayCrypto.kt`<br>`airplay/ControlCipher.kt`<br>`airplay/Tlv8.kt` | **IMPLEMENTED AND VERIFIED** (Audi/DiPlay/WinPlay)<br>**PARTIALLY IMPLEMENTED** (Strict `pk` check & `et=NONE` caveats) | Full SRP-6a (`"Pair-Setup"` / `"3939"`), Ed25519/X25519, HKDF-SHA512, `X-Apple-HKP: 2`, `X-Apple-PD: 1`, `403` paired fast-path + 20 s backoff, `et=NONE` AES-128-CTR fallback, `ControlCipher` 1422 B MTU. Gap: `PairVerifyClient.run()` logs `receiver signature check (against pk)=$valid` without rejecting invalid signatures if `valid == false`. |
| **9** | **AirPlay RTSP Session, Timing & Keepalives** | `airplay/AirPlayClient.kt`<br>`airplay/BinaryPlist.kt`<br>`airplay/TimingServer.kt`<br>`net/TcpLiveness.kt` | **IMPLEMENTED AND VERIFIED** (Audi/Bench)<br>**IMPLEMENTED BUT NOT VERIFIED** (GM/Geely) | `/info` + side-probe fallback, `/setup` with `CONTROLLER_FEATURES` + real BT MAC `deviceID`, `BinaryPlist` root-at-byte-8 + signed int widths, `TimingServer` (RTCP NTP `0xD2`/`0xD3`), `modesChanged` + `scheduleModesReclaim`, `RECORD` + second `RECORD` for late streams, 5 s UDP `keepAlive`, 1 s `POST /feedback`, `TEARDOWN`, `TcpLiveness`. |
| **10** | **Video Stream (H.264 / HEVC / AltScreen)** | `video/VideoSender.kt`<br>`video/HevcConfig.kt`<br>`video/RePrimeGate.kt`<br>`render/DualDisplayComposer.kt`<br>`render/AltScreenOutput.kt` | **IMPLEMENTED AND VERIFIED** (H.264 on Audi/Bench)<br>**IMPLEMENTED BUT NOT VERIFIED** (HEVC, VW CBR/QP, idle 1 fps, 30 s I-frame, AltScreen on real car) | `MediaCodec` Surface encode, 128 B header (`ScreenFlag::Encrypted`, float32 dims), ChaCha20 & AES-128-CTR continuous keystream, keepAlive opcode 2/5, `forceKeyFrame`, `AltScreenOutput` (type 111). |
| **11** | **Audio Stream (Downlink & Mic Uplink)** | `audio/AudioSender.kt`<br>`audio/AacLcEncoder.kt`<br>`audio/SystemAudioTap.kt`<br>`audio/AudioSyncPacket.kt`<br>`audio/CarMicController.kt`<br>`airplay/CarMic.kt` | **IMPLEMENTED AND VERIFIED** (PCM/AAC downlink on Audi/Bench)<br>**IMPLEMENTED BUT NOT VERIFIED** (Mic uplink & `REMOTE_SUBMIX` on real car)<br>**MISSING** (Telephony call audio) | PCM (type 100, 352 SPF) & AAC-LC (type 102, 1024 SPF), pacer + silence fill, `AudioSyncPacket`, `GET_PARAMETER`/`SET_PARAMETER volume`, `AudioProfileMemory`. Mic uplink (`speechRecognition`) verified only on WinPlay. **Missing**: `audioType=telephony` bidirectional stream for phone/VoIP calls (`AGENTS.md` §11). |
| **12** | **Control Channel, Wi-Fi iAP2 Tunnel & HID Input** | `airplay/VirtualIap2Link.kt`<br>`airplay/AdapterIapLink.kt`<br>`input/TouchRouter.kt`<br>`input/TouchReports.kt`<br>`input/HidNavigation.kt`<br>`input/ConsumerKeys.kt`<br>`input/KnobFocus.kt` | **IMPLEMENTED AND VERIFIED** (Single touch, media keys, MIB3 tunnel)<br>**IMPLEMENTED BUT NOT VERIFIED** (Multi-touch, KnobFocus, Cluster Nav/NowPlaying on real car)<br>**MISSING** (Telephony HID Hook Switch/Drop/Mute) | Bi-directional event channel (`hidSetInputMode`, `hidSendReport`, `requestSiri`, `forceKeyFrame`, `changeModes`, `requestUI`, `changeMapZoomLevel`, `showUI`/`updateViewArea`, `iAPSendMessage`), type-130 `IapTunnelClient`, descriptor-driven touch & knob parsing. Gap: `VirtualIap2Link` also gates on `mfiVerifier == null`, which blocks MIB3 tunnel completion in the working tree! |

---

## 3. Prioritized Implementation & Verification Roadmap

### Priority 0 — Unblock Connection Bring-up (Immediate)
1. **Fix Bluetooth/iAP2 Dual-Direction & SDP Gate (`docs/GEELY_BLUETOOTH_IAP2_ANALYSIS.md`)**:
   - Restore `Iap2BluetoothServer` (`...decacafe`) listening alongside `Iap2BluetoothClient` (`...decacaff`) when role is unknown/native (remove the `bluetoothServer?.stop()` regression in `SessionController.kt` `PHONE_SOURCE_CLIENT`, or add an explicit "Auto / Dual-direction" role).
   - Ensure `ParcelUuid.uuid` fix from working tree is kept, and **do not skip** `BtProfiles.disconnect()` before SDP check on a selected target (or allow SDP retry after disconnecting HFP/A2DP, since cars like Audi/Geely may suppress CarPlay SDP while HFP/A2DP is active).
   - Log all discovered SDP UUIDs of the Geely head unit (and check `"Wireless iAP"` vs `"iAP2"` service name on `Iap2BluetoothServer`).
2. **Resolve MFi Verifier Blocker in Working Tree**:
   - Decide and wire an `MfiAccessoryVerifier` strategy in `SessionController` / `BtSession` / `AirPlayClient`:
     - Either implement real Apple MFi X.509 certificate chain + RSA/ECDSA challenge-signature verification (if Apple MFi Root CA + intermediate certs are bundled/trusted), OR provide an explicit debug/user-acknowledged compatibility fallback (like `HEAD` / `carplayd`) for uncertified/bench receivers (DiPlay uses Carlinkit EC identity; CarPlayStation uses self-signed P-256). Without one of these, **zero** CarPlay sessions can pass `0xAA03` in the current working tree.
3. **Verify `Iap2LinkChannel` `carLink` Handshake Mode**:
   - Confirm whether `startCarLinkProbe()` (waiting after `DETECT` before sending `SYN`) works on Geely CityRay and previously verified cars (Audi/BMW), vs `engine.start()` in `HEAD`.

### Priority 1 — Geely CityRay Bring-Up & Protocol Verification
4. **Capture Real Geely CityRay Logs**:
   - Run Diagnostics single-attempt / normal connect against Geely CityRay, inspect `IAP2-DIAG` logs (`discoveredUuids`, `RFCOMM_CONNECTED` direction, `0x1D01` send/recv lists, `0xAA01` cert size, `0x5703`/`0x4301`, `_airplay._tcp` TXT).
5. **Verify Geely Wi-Fi, Pairing & Stream Negotiation**:
   - Test Geely hotspot join (`cmd wifi connect-network` vs specifier), `_carplay-ctrl._tcp` invite, `/info`, `pair-setup`/`pair-verify` (403 fast path vs SRP vs `et=NONE`), screen `SETUP`, `modesChanged`, `hidSetInputMode`, `RECORD`, and Virtual iAP2 tunnel behavior.

### Priority 2 — Bench / Real-Car Verification of Existing Features
6. **Verify Bench-Only Features on Real Cars**:
   - `CarMicController` (`speechRecognition` uplink), `AltScreenOutput` (cluster video), `CarNowPlaying` + `ArtworkTransfer` + `CarRouteGuidance` (cluster metadata), `HevcConfig` (HEVC), multi-touch (`TouchReports`), `KnobFocus`, and lock-screen `VirtualDeviceSession`.
7. **Security / Crypto Hardening**:
   - Enforce `PairVerifyClient` static `pk` signature verification when `pk` is present and valid (currently only logged).

### Priority 3 — Missing Features
8. **CarPlay Telephony Audio & HID (`AGENTS.md` §11)**:
   - Implement bidirectional `type=100 audioType=telephony` stream (PCM mono / Opus), `modesChanged` `appStateID=2 entity=1`, and HID Telephony page (`0x0B`: Hook Switch `0x20`, Drop `0x26`, Phone Mute `0x2F`).
9. **Polish & String Resources**:
   - Migrate remaining hard-coded Chinese dialog strings in `SessionController.kt` (e.g., lines 1804–1812, 1847–1850, 1902–1909, 1982–1988, 2676–2682) to `strings.xml` (`values/`, `values-en/`, `values-b+zh+Hant/`).
