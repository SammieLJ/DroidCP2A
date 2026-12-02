# CarPlay Implementation Comparison (DroidCP2A Audit)

> **Scope & Architectural Rule**: DroidCP2A (`io.github.ezn24.droidcar`) is an Android **CarPlay SENDER (iPhone role)** targeting wireless CarPlay receivers such as the **Geely CityRay** head unit. This comparison strictly distinguishes the **Sender (iPhone)**, **Receiver (Head Unit / Accessory)**, and **AutoBox USB Dongle Client** roles.
>
> **Status Note**: No production source files were modified for this audit. All findings for DroidCP2A are verified directly against the local repository (`HEAD` baseline and current working tree). Reference repository details are compiled from `docs/PROTOCOL-NOTES.md` (existing codebase research) and public repository documentation/code metadata.

---

## 1. Architectural Roles

| Role | Who Plays It | Key Responsibilities |
|---|---|---|
| **CarPlay Sender (iPhone)** | **DroidCP2A**, `r58Playz/carplayd`, `catplay` (`carplay_tx`) | Emulates an iPhone: Bluetooth iAP2 session, verifies receiver MFi proof (`0xAA00`–`0xAA05`), requests/receives Wi-Fi credentials (`0x5702`/`0x5703` or `0x4301`), advertises `_carplay-ctrl._tcp`, pairs via HomeKit SRP/X25519/Ed25519, streams H.264/HEVC video + PCM/AAC audio, receives HID touch/knob/media events, sends clock/keepalive/feedback. |
| **CarPlay Receiver (Head Unit / Accessory)** | **Geely CityRay**, `shilapi/xcertplay`, `shihabal3amri/DiPlay`, `UnmetDecade/AllPlay`, `catplay` (`carplay_rx`), `wiomoc/iap2` (iAP2 accessory) | Emulates the car head unit: holds Apple MFi coprocessor/cert, provides Wi-Fi AP credentials, advertises `_airplay._tcp`, connects to `_carplay-ctrl._tcp`, verifies/accepts AirPlay pairing, decodes video/audio, sends HID touch/knob/steering-wheel reports. |
| **AutoBox USB Dongle Client** | `rayphee/carplay-client` | Talks a proprietary USB protocol to an external Carlinkit/AutoBox dongle; the dongle itself handles MFi/iAP2/AirPlay/HomeKit internally. Not a native CarPlay protocol stack. |

---

## 2. Repository-by-Repository Analysis

### 2.1 `rayphee/carplay-client`
- **Role**: AutoBox USB Dongle Client (Linux head-unit viewer for Carlinkit/AutoBox USB adapters).
- **Language & Build**: Rust (`Cargo.toml`).
- **Key Dependencies**: `libusb` (USB dongle transport), `libmpv` (media decoding/playback), `libinput` (touch/input capture).
- **Protocols & Stages**: Implements the proprietary Carlinkit/AutoBox USB framing protocol (derived from `electric-monk/pycarplay` and `harrylepotter/carplay-receiver`). Does **not** implement raw iAP2, MFi, Bonjour/mDNS, HomeKit pairing, or AirPlay RTSP.
- **License**: No explicit `LICENSE` file in repository root (all-rights-reserved default unless clarified by author; downstream forks such as `FastCarPlay` use GPL-3.0).
- **Relevance to DroidCP2A**: **Not reusable for CarPlay sender protocol.** Useful only as reference if DroidCP2A ever wanted to act as a receiver for USB AutoBox dongles (outside scope).

### 2.2 `r58Playz/carplayd`
- **Role**: **CarPlay Sender (iPhone role)** — wired CarPlay over USB for embedded Linux (e.g., Raspberry Pi Zero 2 W).
- **Language & Build**: Rust (`Cargo.toml`).
- **Key Dependencies**: Linux USB gadget / NCM (`80-carplay-ncm.rules`), USB host role-switching, pluggable Rust traits for video/audio/input providers.
- **Protocols & Stages**:
  - Transport: Wired USB (starts as USB device/gadget, performs Apple USB role-switch to USB host / NCM). **No Bluetooth / Wireless Wi-Fi / Bonjour bootstrap.**
  - iAP2 & MFi: Implements iPhone-side iAP2 identification and bypasses physical MFi chip (acts as verifier side, not needing an Apple-signed iPhone MFi chip).
  - AirPlay/Streaming: Pluggable video, audio, and touch/input forwarding over USB NCM IP link.
- **License**: **GPL-3.0** (license-compatible with DroidCP2A).
- **Limitations**: Wired USB only (requires Linux USB gadget + role-switch kernel support, not applicable to non-rooted Android phones over wireless CarPlay). No wireless Bluetooth/iAP2 SDP, no Wi-Fi hotspot handoff, no wireless mDNS.

### 2.3 `UnmetDecade/AllPlay`
- **Role**: **CarPlay Receiver (head-unit role)**, multi-protocol projection core (CarPlay wired + wireless complete, wired Android Auto in progress, CarLife/HiCar interfaces reserved).
- **Language & Build**: Multi-platform / HarmonyOS NEXT ecosystem receiver core.
- **Protocols & Stages**: Implements receiver-side wired/wireless CarPlay (`_airplay._tcp` server, pairing responder, RTSP/stream receiver, HID sender).
- **License**: **GPL-3.0** (license-compatible).
- **Limitations**: Opposite architectural role (receiver, not sender). Useful only for observing receiver-side expectations and multi-protocol abstraction patterns.

### 2.4 `catplay-labs/catplay`
- **Role**: **Dual-role CarPlay stack** — contains both **Sender (`carplay_tx`, `catplay_carplay_tx_gadget`)** and **Receiver (`carplay_rx`)**, designed as open firmware for Carplay2Air/Carlinkit wireless dongles and embedded Linux.
- **Language & Build**: Rust Cargo workspace (multiple crates: `catplay_carplay`, `catplay_carplay_tx_gadget`, `catplay_carplay_rx_gadget`, `iap2`, etc.).
- **Key Dependencies**: `fdk-aac-sys`, Rust crypto/network crates, Linux USB/Wi-Fi/BlueZ.
- **Protocols & Stages**:
  - **Bluetooth & iAP2**: Clean-room iAP2 link layer (`DETECT`, `SYN`/`SYN|ACK`, `verify_neg_seq_ack`, `NegotiationTx::SynAck`), CSM framing, `0x1D00..0x1D02`, MFi `0xAA00..0xAA05`, Wi-Fi `0x5702`/`0x5703`, `0x4300`/`0x4301`, `0x4E09..0x4E0E`.
  - **Bonjour / mDNS**: Advertises `_carplay-ctrl._tcp` (`force_announce` every 1 s, reacts to `GET /ctrl-int/1/connect` invite), resolves `_airplay._tcp`, parses `features` bit 38 (`HK_PAIRING_AND_ENCRYPT`) to classify receiver eras (pre-HomeKit `210.81` vs `280` optional pairing vs modern mandatory pairing).
  - **AirPlay / Crypto**: HomeKit `PairSetup` (`X-Apple-HKP: 2`) / `PairVerify` (`X-Apple-PD: 1`), `AirPlayCipherCodec` (1440-byte cipher MTU / 1422-byte max plaintext), `et=NONE` AES-128-CTR continuous keystream fallback, `StreamFrameCodec` (128-byte header with `ScreenFlag::Encrypted`, float32 width/height, keepAlive opcode 2 / opcode 5 with bplist stats).
  - **Video / Audio / Clock**: H.264/H.265 AVCC/Annex-B handling, RTP over UDP (352 SPF PCM, AAC-LC, modern AAD bytes 4..12, `ssrc=0`, `spf` field, `audioLatencyMs >= 250`), `TimingServer` (32-byte RTCP NTP `0xD2`/`0xD3`), `KeepAliveClient` UDP ping, `POST /feedback`, `modesChanged` resource arbitration, HID `hidSetInputMode`.
- **License**: **No explicit `LICENSE` file in repository root** (all-rights-reserved default; DroidCar's `docs/PROTOCOL-NOTES.md` documents protocol facts extracted from it, and DroidCar's Kotlin implementations are clean-room rewrites).
- **Limitations**: Rust/Linux BlueZ/JmDNS target (not Android Java/Kotlin); `carplay_tx` relies on Linux networking and uses `10 s` UDP keepAlive and `srcvers=566.25.21` on ctrl mDNS (DroidCar proved real Audi MIB3 needs `5 s` UDP keepAlive and `950.7.1` on ctrl TXT).

### 2.5 `shilapi/xcertplay`
- **Role**: **CarPlay Receiver (head-unit role)** for Android & Android Automotive OS.
- **Language & Build**: Kotlin / Android Gradle (`shared/src/main/java/com/shilapi/xcertplay/...`).
- **Key Dependencies**: Android `BluetoothAdapter`, `NsdManager`/Bonjour, BouncyCastle/Java crypto, MediaCodec, AudioTrack, optional I2C/CH341 MFi chip or local/remote MFi auth.
- **Protocols & Stages**:
  - **Bluetooth**: Receiver scans bonded `PHONE_SMART` devices and initiates outbound RFCOMM to iPhone UUID `00000000-deca-fade-deca-deafdecacafe` (`CarPlayController.IAP2_IPHONE_UUID`).
  - **iAP2**: `Iap2LinkEngine.kt`, `Iap2CsmFramer.kt`, `Iap2WireCodec.kt`, `Iap2WirelessControlClient.kt`, `Iap2IdentificationClient.kt` (declares `0x4e0d, 0x4e0e, 0x5702` in `WIRELESS_PHONE_MESSAGES`), `Iap2Endpoint.kt` (931-line message catalog).
  - **Bonjour / AirPlay**: `CarPlayBonjour.kt` (advertises `_airplay._tcp`, probes phone's `_carplay-ctrl._tcp` via `GET /ctrl-int/1/connect`, prefers link-local IPv6), `AirPlaySession.kt`, `PairSetup.kt`, `PairVerify.kt`, `Srp6a.kt`.
  - **Media / Input / Cluster**: Multi-channel audio output, dynamic display resizing, main & cluster web/native display decoding, HID touch & knob/map-zoom commands (`changeMapZoomLevel`).
- **License**: **GPL-3.0** (license-compatible with DroidCP2A).
- **Limitations**: Opposite role (receiver), though its iAP2 link/CSM codecs, endpoint catalog, and Android NSD/Bluetooth diagnostics are directly in Kotlin.

### 2.6 `shihabal3amri/DiPlay`
- **Role**: **CarPlay Receiver (head-unit role)** for Android head units (especially BYD DiLink), derived from `xcertplay`.
- **Language & Build**: Kotlin / Android Gradle (`:mobile` and shared modules).
- **Key Dependencies**: Android SDK, FFmpeg/libusb (LGPL-2.1-or-later for third-party libs), MediaCodec, AudioTrack.
- **Protocols & Stages**:
  - Shares `xcertplay` core (`Iap2LinkEngine`, `PairSetup`, `PairVerify`, `Srp6a`, `CarPlayController` scanning `PHONE_SMART` -> dialing `...decacafe`).
  - Adds BYD DiLink-specific receiver features: local MFi Carlinkit AuthV3 EC identity (strictly requires **32-byte** MFi challenge), type-130 encrypted `IapTunnel` (`E9459FD0-BCAD-4C45-820F-1E72447EF2F2`, `APTransportPackage` `"comm"`), 12-byte multi-slot HID touch, audio buffering, HUD nav arrows, diagnostic reports.
- **License**: **GPL-3.0** (with UI parts from DiAuto under **AGPL-3.0**, and FFmpeg/libusb LGPL).
- **Limitations**: Opposite role (receiver); strict/quirky bench behavior (tears down wireless stack if BT RFCOMM drops before Wi-Fi tunnel is ready; ignores `VideoConfig` header fields).

### 2.7 `wiomoc/iap2`
- **Role**: **iAP2 Accessory / Receiver research prototype** (`iap2/__main__.py`).
- **Language & Build**: Python.
- **Protocols & Stages**: Implements iAP2 link layer framing (`FF 55` / `FF 5A`, checksums, SYN/ACK), CSM TLV framing (`0x4040`), identification (`msgs_recv` includes `RequestAccessoryWiFiConfigurationInformation` `0x5702`), MFi handshake over USB/Bluetooth RFCOMM. No AirPlay/video/audio stack.
- **License**: No explicit `LICENSE` file in repository root.
- **Limitations**: Incomplete accessory-side research script; useful only for cross-checking iAP2 wire constants and `0x5702` declarations.

---

## 3. Protocol Comparison Matrix

| Feature / Stage | **DroidCP2A (`HEAD` / Working Tree)** | **`catplay` (`carplay_tx`)** | **`r58Playz/carplayd`** | **`xcertplay` / `DiPlay`** | **`UnmetDecade/AllPlay`** | **`wiomoc/iap2`** | **`rayphee/carplay-client`** |
|---|---|---|---|---|---|---|---|
| **Architectural Role** | **Sender (iPhone)** | **Dual (Sender + Receiver)** | **Sender (iPhone)** | **Receiver (Head Unit)** | **Receiver (Head Unit)** | **Accessory (iAP2 only)** | **Dongle Client (AutoBox)** |
| **Language** | Kotlin (Android) | Rust | Rust | Kotlin (Android) | Multi-platform | Python | Rust |
| **License** | GPL-3.0 | Unstated (All rights reserved) | GPL-3.0 | GPL-3.0 (DiPlay UI AGPL-3.0) | GPL-3.0 | Unstated | Unstated |
| **Transports** | BT RFCOMM + Wi-Fi (also experimental USB/Wi-Fi AA, CarLife, ICCOA) | USB, Wi-Fi, BT | Wired USB NCM (role switch) | USB, Wi-Fi, BT | Wired USB, Wireless Wi-Fi/BT | USB, BT RFCOMM | USB (AutoBox dongle) |
| **BT Discovery & Direction** | `HEAD`: Outbound `...caff` + Inbound `...cafe`<br>WT: Policy splits outbound vs inbound | Dual (`...caff` / `...cafe`) | N/A (USB only) | Scans `PHONE_SMART`, dials `...cafe` | Receiver-side BT/Wi-Fi | Accessory-side BT/USB | Handled by dongle |
| **iAP2 Link & CSM** | Full (`Iap2LinkEngine`, `Iap2Csm`, `Iap2SenderSession`, `VirtualIap2Link`) | Full (`carplay_tx`, `iap2`) | Partial (USB iAP2) | Full (`Iap2LinkEngine`, `Iap2WirelessControlClient`) | Full (receiver side) | Link + CSM (`__main__.py`) | None (dongle internal) |
| **MFi Auth** | `HEAD`: Permissive (accepts & sends `0xAA05`)<br>WT: **Fails closed** (`mfiVerifier = null`) | Sender verifies / accepts | Bypasses MFi chip (sender side) | Receiver auth (I2C/CH341/local/remote) | Receiver auth | Accessory MFi demo | Handled by dongle |
| **Wi-Fi Handoff (`0x5702/0x5703`, `0x4301`)** | Full (`0x5702/0x5703` + `0x4300/0x4301` + Shizuku/Specifier join) | Full | N/A (USB NCM) | Full (provides AP creds) | Full (receiver side) | `0x5702` only | Handled by dongle |
| **mDNS / Bonjour** | `_carplay-ctrl._tcp` server + `_airplay._tcp` browser (`NsdManager`) | `_carplay-ctrl._tcp` (`JmDNS`/mDNS) + `_airplay._tcp` browse | USB NCM discovery | `_airplay._tcp` server + `_carplay-ctrl._tcp` probe | `_airplay._tcp` server | None | None |
| **AirPlay Pairing & Crypto** | SRP-6a (`3939`), X25519, Ed25519, ChaCha20-Poly1305 (1422B MTU), AES-128-CTR (`et=NONE`) | Full HomeKit + `et=NONE` AES-CTR | AirPlay session over USB | Full HomeKit receiver + `et=NONE` | Full receiver | None | None |
| **Video Stream** | H.264 / HEVC (`MediaCodec`), 128B header, opcode 0/1/2/5, AltScreen (111) | H.264 / H.265 sender | Pluggable video provider | H.264/H.265 decoder | H.264/H.265 decoder | None | `libmpv` dongle stream |
| **Audio Stream** | PCM (100, 352 SPF) & AAC-LC (102, 1024 SPF) + `AudioSyncPacket` + Mic uplink; **No telephony call audio** | PCM / AAC-LC + Mic + Telephony | Pluggable audio provider | Multi-channel AudioTrack + Mic | AudioTrack | None | `libmpv` dongle audio |
| **Control & HID Input** | Touch (single & multi-slot), HID Consumer media keys, Knob/DPAD focus, `modesChanged`, `requestUI`, NowPlaying, RouteGuidance | Full HID, `modesChanged`, `requestUI`, NowPlaying | Pluggable input provider | Touch + Knob + Media keys + MapZoom | Receiver input | None | `libinput` -> dongle |

---

## 4. Key Architectural Takeaways for DroidCP2A

1. **DroidCP2A already contains ~90% of a complete CarPlay sender stack**, originally built as a clean-room Kotlin implementation informed by `catplay` (sender), `xcertplay`/`DiPlay` (Android receiver bench), `WinPlay` (Windows receiver bench), `AADisplay` (MIB3 Wi-Fi tunnel), and real-car captures (Audi MIB3, BMW, Ford, GM).
2. **Do not import receiver-side implementations (`xcertplay`, `DiPlay`, `AllPlay`) directly**: they play the opposite role. Their value is purely as **protocol behavior references** (e.g., how receivers expect `GET /ctrl-int/1/connect`, `PairVerify`, `SETUP`, `hidSetInputMode`, and RFCOMM `...decacafe` vs `...decacaff`).
3. **`carplay-client` and `carplayd` do not solve Geely Wireless CarPlay**: `carplay-client` is an AutoBox USB dongle viewer; `carplayd` is wired-only Linux USB NCM.
4. **The main blockers to Geely CityRay functionality are NOT missing AirPlay/video/audio stacks**, but rather:
   - **Bluetooth/iAP2 discovery & role policy** (why Geely was skipped and why working-tree edits disabled the inbound `...decacafe` listener).
   - **Working-tree MFi fail-closed gate** (`Iap2SenderSession` / `VirtualIap2Link` currently block `0xAA05` when `mfiVerifier == null`, halting all sessions before Wi-Fi handoff!).
   - **Unverified Geely CityRay-specific protocol quirks** (SDP UUID/role direction, MFi challenge length/response, Wi-Fi band/security, `0x4301` vs `0x5703`, AirPlay `/info` & `SETUP` fields, HID descriptors).
