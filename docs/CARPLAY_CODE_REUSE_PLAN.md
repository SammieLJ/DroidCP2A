# CarPlay Code Reuse Plan for DroidCP2A

> **Constraint**: Prefer small, independently testable modules and clean-room Kotlin implementations over importing entire receiver codebases. Respect license compatibility (DroidCP2A is **GPL-3.0**) and avoid copying code from repositories without an explicit OSI-approved license.

---

## 1. License & Role Eligibility Summary

| Repository | Role | License | Code Reuse Policy |
|---|---|---|---|
| `shilapi/xcertplay` | Receiver (Kotlin) | **GPL-3.0** | License-compatible; **opposite role**. Reuse only protocol constants, endpoint definitions, or symmetric codecs/parsers if needed (most already rewritten in DroidCP2A). |
| `shihabal3amri/DiPlay` | Receiver (Kotlin) | **GPL-3.0** (UI AGPL-3.0) | License-compatible; **opposite role**. Reuse protocol observations (e.g., MFi 32B EC behavior, type-130 tunnel framing, HID descriptors) — already incorporated into DroidCP2A. |
| `r58Playz/carplayd` | Sender (Rust) | **GPL-3.0** | License-compatible, same role (sender), **wired USB only**. Useful as design reference for sender-side MFi/iAP2 state decoupling and pluggable media providers. |
| `UnmetDecade/AllPlay` | Receiver | **GPL-3.0** | License-compatible; **opposite role**. Useful only for multi-protocol receiver comparison. |
| `catplay-labs/catplay` | Dual (Rust) | **None stated** (default copyright) | **Do not copy source code.** Use strictly for documented protocol facts (`carplay_tx` message schemas, frame headers, MTU, keepAlive cadence) already noted in `docs/PROTOCOL-NOTES.md` and reimplemented cleanly in Kotlin. |
| `wiomoc/iap2` | Accessory (Python) | **None stated** | **Do not copy source code.** Use only for iAP2 wire-format cross-checking. |
| `rayphee/carplay-client` | AutoBox Dongle Client (Rust) | **None stated** | **Not applicable** (proprietary dongle USB protocol, not CarPlay). |

---

## 2. Candidate Reusable / Reference Components

### 2.1 Apple MFi Certificate Chain & Challenge Signature Verifier (Critical Gap)
- **Target in DroidCP2A**: `app/src/main/java/io/github/ezn24/droidcar/iap2/MfiAccessoryVerifier.kt` (currently only an interface; no implementation is wired, causing `Iap2SenderSession` and `VirtualIap2Link` in the working tree to fail closed).
- **Reference Sources**:
  - `shilapi/xcertplay` — `mfi/` (receiver-side MFi certificate/signing structure, GPL-3.0, Kotlin; shows certificate format, RSA/ECDSA challenge signing).
  - `shihabal3amri/DiPlay` — local AuthV3 EC MFi identity handling (GPL-3.0, Kotlin; explains 32-byte ECDSA challenge vs 20-byte RSA challenge).
  - `r58Playz/carplayd` — sender-side MFi handling (GPL-3.0, Rust; demonstrates sender-side policy when no Apple MFi chip is present).
- **Protocol Direction**: Sender verifies Receiver (`0xAA01` cert, `0xAA02` challenge, `0xAA03` signature -> `0xAA05`).
- **Dependencies**: Standard `java.security` / BouncyCastle `bcprov-jdk18on:1.78.1` (already in `app/build.gradle.kts`).
- **Android/Kotlin Compatibility**: 100% pure JVM/Android compatible.
- **Porting Effort**: **Low–Medium** (1–2 days for X.509 DER chain parsing + PKCS#1/ECDSA signature verification + configurable strict vs bench/compatibility mode).
- **Expected Benefit**: **Unblocks all CarPlay connections in the current working tree** and enables real diagnostic visibility into whether Geely CityRay uses RSA (20 B) or EC (32 B) MFi authentication.

### 2.2 Bluetooth Dual-Role RFCOMM & SDP Inspection Diagnostics
- **Target in DroidCP2A**: `bt/Iap2BluetoothClient.kt`, `bt/Iap2BluetoothServer.kt`, `bt/Iap2ConnectionRolePolicy.kt`, `SessionController.kt`.
- **Reference Sources**:
  - `shilapi/xcertplay` — `shared/src/main/java/com/shilapi/xcertplay/orchestration/CarPlayController.kt` (GPL-3.0, Kotlin): shows how a receiver scans `bondedDevices` (`PHONE_SMART`) and connects outbound to `00000000-deca-fade-deca-deafdecacafe` (`IAP2_IPHONE_UUID`).
  - `shihabal3amri/DiPlay` — receiver Bluetooth initiation logic (GPL-3.0, Kotlin).
  - `catplay-labs/catplay` — `catplay_carplay` Bluetooth/iAP2 bootstrap (protocol facts only: both `...decacafe` and `...decacaff` roles, `"Wireless iAP"` SDP name).
- **Protocol Direction**: Bidirectional (Android sender supports both outbound `...decacaff` and inbound `...decacafe`).
- **Dependencies**: Android `BluetoothAdapter`, `BluetoothDevice`, `BluetoothServerSocket` (`BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`).
- **Android/Kotlin Compatibility**: Native Android APIs.
- **Porting Effort**: **Low** (< 1 day).
- **Expected Benefit**: Fixes Geely CityRay Bluetooth discovery failure by restoring dual-direction listening (`...decacafe`) alongside outbound `...decacaff` probing and running `BtProfiles.disconnect()` properly when probing a target.

### 2.3 iAP2 Endpoint Message Catalog & Parameter Layouts
- **Target in DroidCP2A**: `iap2/Iap2MessageIds.kt`, `iap2/Iap2SenderSession.kt`, `airplay/VirtualIap2Link.kt`.
- **Reference Sources**:
  - `shilapi/xcertplay` — `Iap2Endpoint.kt` (931 lines of iAP2 message & parameter layouts), `Iap2IdentificationClient.kt`, `Iap2WirelessControlClient.kt` (GPL-3.0, Kotlin).
  - `catplay-labs/catplay` — `catplay_carplay_rx_gadget/src/iap2_session.rs`, `carplay_tx` (protocol facts only).
  - `wiomoc/iap2` — `iap2/__main__.py` (protocol facts only).
- **Protocol Direction**: Both (especially useful for unknown CSM message IDs Geely CityRay might send in `0x1D01` or keep-alive, such as location/vehicle-state/telephony/power messages).
- **Dependencies**: Pure Kotlin (`Iap2Csm`).
- **Porting Effort**: **Low** (incremental constants/parsers as new Geely message IDs appear in logs).
- **Expected Benefit**: Prevents unhandled iAP2 messages from stalling or dropping Geely's control session.

### 2.4 Telephony Call Audio (`audioType=telephony`) & Telephony HID
- **Target in DroidCP2A**: `audio/AudioSender.kt`, `airplay/AirPlayClient.kt`, `input/ConsumerKeys.kt`, `call/`.
- **Reference Sources**:
  - `catplay-labs/catplay` — `msg/streams.rs` / `rtp` (protocol facts only: `type=100 audioType=telephony` bidirectional stream, PCM mono / Opus).
  - `shilapi/xcertplay` / `shihabal3amri/DiPlay` — receiver-side `telephony` stream handling and `modesChanged` `appStateID=2` (`entity=1`) (GPL-3.0, Kotlin).
  - `AGENTS.md` §11 — local S24 `AudioPolicy` findings (`AUDIO_DEVICE_OUT_TELEPHONY_TX` / `AUDIO_DEVICE_IN_TELEPHONY_RX`, `USAGE_VOICE_COMMUNICATION` loopback).
- **Protocol Direction**: Bidirectional RTP/UDP (`type=100 audioType=telephony`) + HID Telephony page (`0x0B`: Hook Switch `0x20`, Drop `0x26`, Phone Mute `0x2F`).
- **Dependencies**: Android `AudioRecord`/`AudioTrack`/Shizuku `AudioPolicy` reflection + `AirPlayCrypto` + `ConsumerKeys`.
- **Porting Effort**: **High** (1–2 weeks, device/ROM-dependent for PSTN call audio interception).
- **Expected Benefit**: Enables real in-car call audio and steering-wheel answer/hang-up buttons (not required for initial Geely video/map/music MVP, so scheduled as P3).

### 2.5 AirPlay Pairing & Strict Receiver Verification
- **Target in DroidCP2A**: `airplay/PairingClients.kt` (`PairVerifyClient`).
- **Reference Sources**:
  - `shilapi/xcertplay` — `airplay/PairSetup.kt`, `airplay/PairVerify.kt`, `airplay/Srp6a.kt` (GPL-3.0, Kotlin).
- **Protocol Direction**: Symmetric HomeKit TLV8.
- **Dependencies**: `AirPlayCrypto` (BouncyCastle).
- **Porting Effort**: **Low** (already implemented in `PairingClients.kt`; only enforce signature check failure policy if desired).
- **Expected Benefit**: Clean error attribution if receiver `pk` mismatches.

---

## 3. Components Explicitly NOT Recommended for Reuse

| Component | Repository | Why Excluded |
|---|---|---|
| AutoBox USB protocol (`link/`, `mpv`, `libinput`) | `rayphee/carplay-client` | Proprietary Carlinkit dongle protocol; completely unrelated to phone-as-iPhone wireless CarPlay. |
| USB Gadget / NCM / Kernel Role-Switch | `r58Playz/carplayd` | Requires Linux kernel USB gadget + OTG host-role switch; impossible on non-rooted Android phones and unnecessary for wireless CarPlay. |
| Receiver Media Decoders / Head-Unit UI | `xcertplay`, `DiPlay`, `AllPlay` | Opposite role (DroidCP2A encodes & sends video/audio; it never decodes receiver video). |
| Direct Rust Code Copy | `catplay-labs/catplay` | Unlicensed in repo root + Rust/BlueZ architecture; only clean-room protocol specs should be referenced (already done in DroidCP2A). |
