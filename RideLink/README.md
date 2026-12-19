# RideLink

**RideLink** is a native Kotlin Android application that integrates **Google Maps Navigation SDK** and securely mirrors live turn-by-turn navigation to a secondary Android device over local Wi-Fi or mobile hotspot—simulating a connected vehicle instrument cluster or infotainment display.

> **Core Architectural Principle:** Navigation is the primary system; mirroring is an isolated secondary capability. Even if the secondary display disconnects, Wi-Fi drops, or screen capture is revoked, active GPS turn-by-turn guidance continues uninterrupted on the primary device.

---

## Features

- **Single APK, Dual Operating Modes**
  - **Presenter (Primary Device):** Live Google Maps turn-by-turn navigation (`NavigationFragment`), Retrofit-backed Google Places API (New) destination search, route/ETA preview, Bajaj-style offscreen `VirtualDisplay` + `NavigationView` foreground capture, and mTLS 1.3 streaming.
  - **Viewer (Secondary Cluster Display):** Local mTLS 1.3 server, 60-second single-use QR pairing, explicit first-time pairing approval dialog, aspect-ratio-preserving live mirrored Google Navigation display, and a 1-second stale-frame safety warning.
- **Hardened Dual-Channel Transport**
  - Separate **Control** (`TCP_NODELAY`) and **Media** Mutual-TLS 1.3 TCP sockets eliminate TCP head-of-line blocking so `SESSION_STOP`, `PEER_OFFLINE`, heartbeats, and `FORGET_PEER` revocation never queue behind video frames.
- **Offline QR Pairing & Mutual Authentication**
  - In-app CameraX + ZXing QR scanner works on isolated vehicle hotspots with zero cloud dependency.
  - Persistent EC P-256 device identity inside Android Keystore with SHA-256 X.509 certificate pinning and explicit Viewer consent.
- **Screen-Off Real-Time Navigation Mirroring**
  - Dedicated offscreen `VirtualDisplay` (`VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | VIRTUAL_DISPLAY_FLAG_PRESENTATION`) renders a clean `NavigationView` backed by Google's shared `Navigator` singleton—zero system bars, zero private notifications or dialogs—and keeps mirroring live even when the physical phone screen is turned off (`PARTIAL_WAKE_LOCK` + low-latency `WifiLock` + battery optimization exemption).
  - Bounded `Channel(capacity = 1, DROP_OLDEST)`, monotonic frame sequence validation, 3-slot `inBitmap` decoder pool, and a 1-second stale-frame safety guard guarantee latest-frame-wins freshness.
- **Adaptive Light/Dark Automotive UI & Release Hardening**
  - Clean industrial design system synchronized with Android system Light/Dark mode (including Google Navigation map night mode) with tabular telemetry numerals (`FPS`, `Latency`, `Duration`) and a separate Link Diagnostics sheet.
  - R8 full-mode obfuscation, resource shrinking, log stripping, and `data_extraction_rules.xml` blocking cloud/device-transfer extraction.

---

## Architecture Diagram

```mermaid
flowchart TB
    subgraph Presentation["Presentation Layer (Jetpack Compose + MVVM)"]
        Home["RoleSelectionScreen"]
        PresenterUI["PresenterScreen / SearchBar / ControlDeck"]
        ViewerUI["ViewerScreen / PairingView / ActiveMirrorView"]
        PVM["PresenterViewModel"]
        VVM["ViewerViewModel"]
        Home --> PresenterUI
        Home --> ViewerUI
        PresenterUI --> PVM
        ViewerUI --> VVM
    end

    subgraph Domain["Domain Layer (Contracts & Pure Logic)"]
        NavRepo["NavigationRepository & PlacesRepository"]
        PairRepo["TrustedPeerRepository & DeviceDiscoveryRepository"]
        TransRepo["MirrorSenderTransport & MirrorReceiverTransport"]
        SeqVal["FrameSequenceValidator"]
        ReconPol["ReconnectPolicy & LatencyTracker"]
    end

    subgraph Data["Data & Platform Layer (Isolated SupervisorJobs)"]
        NavMgr["GoogleNavigationManager (Navigation SDK 8.1)"]
        PlacesDS["PlacesSearchDataSource (Retrofit + OkHttp)"]
        CaptureSvc["ProjectionCaptureService (Offscreen VirtualDisplay FGS)"]
        SenderTx["DualSocketMtlsSenderTransport"]
        ReceiverTx["DualSocketMtlsReceiverTransport"]
        NSD["NsdDiscoveryManager (mDNS)"]
        Encoder["WebpFrameEncoder"]
        Decoder["BitmapPoolDecoder (3-slot ring)"]
    end

    subgraph Core["Core Infrastructure"]
        Protocol["RideLinkProtocol (Framing & DTOs)"]
        Security["KeystoreIdentityManager / PinnedTlsFactory / QrPairingCodec / PairingNonceManager"]
        Errors["RideLinkError & RideLinkLogger"]
        NetMon["NetworkConnectivityObserver"]
    end

    PVM --> NavRepo
    PVM --> PairRepo
    PVM --> TransRepo
    VVM --> PairRepo
    VVM --> TransRepo

    NavRepo -.-> NavMgr
    NavRepo -.-> PlacesDS
    PairRepo -.-> NSD
    TransRepo -.-> SenderTx
    TransRepo -.-> ReceiverTx

    CaptureSvc --> Encoder
    CaptureSvc --> SenderTx
    SenderTx --> Protocol
    SenderTx --> Security
    SenderTx --> ReconPol
    ReceiverTx --> Protocol
    ReceiverTx --> Security
    ReceiverTx --> SeqVal
    ReceiverTx --> Decoder
    PlacesDS --> Errors
```

---

## Package & Layer Responsibilities

| Package | Responsibility |
| --- | --- |
| `com.ridelink.core.common` | Privacy-safe `RideLinkLogger`, `NetworkUtils`, and live `NetworkConnectivityObserver`. |
| `com.ridelink.core.error` | Unified typed `RideLinkError` sealed hierarchy across REST, Navigation, QR, mTLS, and capture. |
| `com.ridelink.core.model` | Immutable domain/UI state models (`NavigationUiState`, `MirrorSessionUiState`, `StreamMetrics`, `TrustedPeer`). |
| `com.ridelink.core.protocol` | Versioned binary/JSON wire framing (`RideLinkProtocol`), length validation, and `kotlinx.serialization` DTOs. |
| `com.ridelink.core.security` | Android Keystore EC P-256 identity, strict TLS 1.3 pinned socket factory, 60s single-use nonce manager, RFC 1918 QR codec, and trusted peer store. |
| `com.ridelink.domain.navigation` | Repository contracts (`NavigationRepository`, `PlacesRepository`). |
| `com.ridelink.domain.pairing` | Repository contracts (`TrustedPeerRepository`, `DeviceDiscoveryRepository`, `DeviceIdentityProvider`, `LocalNetworkMonitor`). |
| `com.ridelink.domain.session` | Transport/encoder/capture contracts (`MirrorSenderTransport`, `MirrorReceiverTransport`, `FrameEncoder`, `CaptureServiceController`), `FrameSequenceValidator`, `ReconnectPolicy`, and `LatencyTracker`. |
| `com.ridelink.data.navigation` | `GoogleNavigationManager` (Navigation SDK lifecycle) and `PlacesSearchDataSource` (Retrofit Places API New). |
| `com.ridelink.data.network` | `RetrofitClient`, `PlacesApiService`, `GoogleApiHeaderInterceptor`, and REST DTOs. |
| `com.ridelink.data.pairing` | `NsdDiscoveryManager` (`_ridelink._tcp.` LAN advertising & resolution). |
| `com.ridelink.data.mirroring` | `ProjectionCaptureService`, `AndroidCaptureServiceController`, `WebpFrameEncoder`, `BitmapPoolDecoder`, `DualSocketMtlsSenderTransport`, `DualSocketMtlsReceiverTransport`. |
| `com.ridelink.di` | Compile-time Dagger 2 graph (`AppComponent`, `CoreModule`, `NetworkNavigationModule`, `MirroringModule`, `ViewModelModule`, `DaggerViewModelFactory`, qualifiers). |
| `com.ridelink.navigation` | Type-safe `@Serializable` Compose Navigation routes. |
| `com.ridelink.presentation` | Centralized `theme/` design tokens, `components/` reusable automotive primitives + `DiagnosticsSheet`, `splash/`, `role/`, `presenter/`, and `viewer/` screens & ViewModels. |

---

## Technology Stack

| Component | Version / Choice |
| --- | --- |
| Language | Kotlin `2.5.0` |
| Android Gradle Plugin / Gradle | AGP `9.5.3` / Gradle `9.9.3` |
| Android SDK | `minSdk = 29` (Android 10), `targetSdk = 36` (Android 16), `compileSdk = 37` |
| UI | Jetpack Compose (BOM `2026.12.00`), Material 3, Compose Navigation `2.10.2` |
| Navigation | Google Maps Navigation SDK `8.1.0` (`NavigationFragment`) |
| Places Search | Retrofit `2.11.0` + OkHttp `4.12.0` + `kotlinx.serialization` `1.13.0` (Places API New) |
| QR Scanning & Rendering | AndroidX CameraX `1.7.0` + ZXing Core `3.5.4` (100% offline) |
| Concurrency | Kotlin Coroutines `1.11.0` (`StateFlow`, `Channel(1, DROP_OLDEST)`, isolated `SupervisorJob`s) |
| Cryptography & Transport | Android Keystore (`secp256r1`), Mutual-TLS `1.3` (`javax.net.ssl`), SHA-256 cert pinning |
| Dependency Injection | Dagger `2.61` + KSP `2.3.13` (`@Singleton`, `@Binds`, `@Provides`, `@IntoMap` ViewModel multibinding) |
| Testing | JUnit 4 (`4.13.2`), `kotlinx-coroutines-test` (`1.11.0`), Android Lint |

---

## Presenter / Viewer Workflow

1. Connect both Android devices to the **same Wi-Fi network or mobile hotspot**.
2. Launch **RideLink** on Device 2 and select **Connect as Viewer**.
   - Viewer binds two local Mutual-TLS 1.3 server sockets (Control + Media), advertises `_ridelink._tcp.` via NSD, and renders a 60-second single-use QR code.
3. Launch **RideLink** on Device 1 and select **Start Presenter**.
   - Grant location permission and accept Google Navigation SDK terms on first run.
4. Search for a destination in the top search bar, select a result, and review the calculated route and ETA.
5. Tap **Connect Display** — if *Display over other apps* or *Unrestricted battery* is not yet granted, RideLink prompts to enable both required permissions first — then tap **Scan Viewer QR Code** (or tap a previously saved display for one-tap reconnection).
6. Approve the pairing request on the Viewer after verifying the Peer Name and Certificate ID. Once paired, `ProjectionCaptureService` automatically arms in standby.
7. Tap **Start Navigation**.
   - Turn-by-turn guidance begins on Device 1; `SESSION_START` is sent over the Control channel; `ProjectionCaptureService` attaches a dedicated offscreen `NavigationView` onto a private `VirtualDisplay` backed by `ImageReader` and streams live navigation map frames continuously to Device 2—even if the phone screen is turned off.
8. Tap **Stop Navigation** (or arrive at the destination) to end guidance and close mirroring cleanly on both displays. If the Viewer exits or closes the app, it sends `PEER_OFFLINE` (`bye`) so Presenter stops capture immediately without attempting to reconnect.

---

## Pairing & Authentication Sequence

```mermaid
sequenceDiagram
    autonumber
    participant V as Viewer (Mobile 2)
    participant P as Presenter (Mobile 1)

    V->>V: Generate EC P-256 Keystore identity & 60s single-use nonce
    V->>V: Bind mTLS 1.3 Control & Media ServerSockets
    V-->>P: Display QR (RIDELINK1: JSON with LAN IPs, port, SHA-256 fp, nonce, exp)
    P->>P: Decode QR, validate RFC 1918 LAN IPs, hex fp, & expiry
    P->>V: Control TCP connect + Mutual-TLS 1.3 handshake (pin Viewer SHA-256 fp)
    P->>V: PAIR_REQUEST (deviceName, oneTimeNonce)
    V->>V: Consume single-use nonce (blocks replay) & check expiry
    V->>V: Show explicit Approval Dialog (Peer Name, IP, Client Cert ID)
    V->>V: User taps Approve & Trust -> persist Presenter SHA-256 fp
    V->>P: PAIR_APPROVED (sessionId, mediaPort, 128-bit single-use mediaBindToken)
    P->>P: Persist Viewer SHA-256 fp in TrustedPeerStore
    P->>V: Media TCP connect + Mutual-TLS 1.3 handshake (strict pinned client & server fp)
    P->>V: MediaBindHello (sessionId, mediaBindToken)
    V->>V: Atomic compareAndSet consume mediaBindToken -> authorize frame stream
```

---

## Network Architecture

- **Dual-Socket mTLS 1.3 Design:**
  - **Control Socket (`TCP_NODELAY = true`):** Framed as `[4B length][UTF-8 JSON ControlEnvelope]` capped at `64 KB`. Handles `PAIR_REQUEST`, `PAIR_APPROVED`, `PAIR_REJECTED`, `AUTH_TRUSTED_REQUEST`, `SESSION_START`, `SESSION_STOP`, `HEARTBEAT` (`350 ms`), `HEARTBEAT_ACK` (RTT + clock offset estimation), `FORGET_PEER`, and `PEER_OFFLINE`.
  - **Media Socket (Independent TCP stream):** Framed as `[4B payloadLen][8B seq][8B capturedElapsedMs][2B width][2B height][WebP/JPEG bytes]` capped at `2 MB`. Because control and media travel on separate kernel TCP buffers, Wi-Fi congestion on large frames never delays `SESSION_STOP` or heartbeats.
- **Discovery & Reconnection:**
  - Viewer advertises `_ridelink._tcp.` over NSD/mDNS; Presenter discovers nearby Viewers while retaining last-known RFC 1918 IP fallback in `TrustedPeerStore`.
  - Unexpected disconnects trigger bounded exponential backoff with jitter (`ReconnectPolicy`: 5 attempts, `500 ms` base, `4000 ms` cap, `±20%` jitter) inside a `Mutex`-guarded connection attempt flow that prevents duplicate racing sockets.
- **Timeouts:** `4s` connect/handshake timeout, `5s` pre-auth server timeout, `2.5s` Presenter / `3s` Viewer active control read timeout to detect half-open Wi-Fi drops deterministically.

---

## Security Architecture

| Control | Implementation |
| --- | --- |
| Device Identity | Persistent EC P-256 (`secp256r1`) keypair generated inside `AndroidKeyStore`; private key material is non-exportable. Key security level (`StrongBox`, `TEE`, or `Software`) is surfaced in Diagnostics. |
| Transport Encryption | Strict `TLSv1.3` only (`PinnedTlsFactory`) with `needClientAuth = true` on both Control and Media server sockets. Zero TLS 1.2 downgrade or cleartext fallback (`cleartextTrafficPermitted="false"`). |
| Mutual Pinning | Constant-time SHA-256 X.509 certificate fingerprint verification on both Presenter and Viewer during TLS handshake. |
| Pairing & Anti-Replay | 128-bit `SecureRandom` nonce valid for 60s and atomically single-use (`PairingNonceManager`). |
| Media Socket Authorization | Media server accepts TLS handshakes strictly from the active Control-authenticated peer certificate and verifies a single-use 128-bit `mediaBindToken` (`AtomicBoolean`). |
| Anti-DoS & SSRF | Bounded concurrent pre-auth handshakes (`Semaphore(4)`), RFC 1918 + link-local IPv4 whitelist in `QrPairingCodec`, payload size caps (`64 KB` / `2 MB`), device name sanitization. |
| Revocation & Backup Protection | `FORGET_PEER` notifies active peer and deletes trusted fingerprint immediately. `data_extraction_rules.xml` blocks cloud backup and device transfer of local trust state. |
| Release Hardening | R8 full mode (preserving Navigation SDK package locality for reflective internal constructors), debug/info log stripping (`-assumenosideeffects`), and redacted OkHttp headers (`X-Goog-Api-Key`, `X-Android-Cert`). |

---

## Frame Transmission Pipeline

```mermaid
flowchart LR
    VD["Offscreen VirtualDisplay + NavigationView"] -->|"RGBA_8888 surface"| IR["ImageReader (RGBA_8888, maxImages=3)"]
    IR -->|"66ms throttle (~15 FPS) + reusable stride scratch bitmap"| CH["Channel(1, DROP_OLDEST)"]
    CH -->|"Drop frames aged > 200ms"| ENC["WebpFrameEncoder (WebP Lossy / JPEG)"]
    ENC -->|"Length-prefixed binary frame + monotonic seq"| TLS["Media mTLS 1.3 Socket"]
    TLS -->|"readFully + 2MB guard"| VAL["FrameSequenceValidator (Reject out-of-order / dupes)"]
    VAL -->|"inBitmap reuse"| POOL["BitmapPoolDecoder (3-slot ring)"]
    POOL -->|"StateFlow<Bitmap?>"| UI["ViewerActiveMirrorView (ContentScale.Fit + 1s Stale Watchdog)"]
```

- **Screen-Off Offscreen Capture:** Foreground service (`FOREGROUND_SERVICE_TYPE_LOCATION`) creates a private `VirtualDisplay` (`VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | VIRTUAL_DISPLAY_FLAG_PRESENTATION`) backed by `ImageReader` and hosts a dedicated `NavigationView` sharing Google's `Navigator` singleton. No notifications, dialogs, or system bars are ever captured, and `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY` keep streaming active while the phone screen is turned off.
- **Memory Discipline:** Reusable `scratchPaddedBitmap` eliminates double-allocation when OEM `rowStride > width`; `onUndeliveredElement` recycles every dropped frame; Viewer's 3-slot `BitmapPoolDecoder` prevents GC churn and UI read/write tearing.

---

## Build Instructions

### Prerequisites
- **JDK 17+ / Android Studio JBR** with `jlink` (e.g., `/Applications/Android Studio.app/Contents/jbr/Contents/Home`).
- **Android SDK** with Platform 37 (`compileSdk = 37`) and Build-Tools installed.
- A **Google Cloud Project** with billing enabled and the following APIs enabled:
  - **Maps SDK for Android**
  - **Navigation SDK for Android**
  - **Places API (New)**

### 1. Configure `secrets.properties`
Create `secrets.properties` in the repository root (git-ignored):
```properties
MAPS_API_KEY=YOUR_RESTRICTED_ANDROID_MAPS_API_KEY
```
Restrict the key in Google Cloud Console by **Android apps** (`com.ridelink` + your Debug and/or Release signing certificate SHA-1) and **API restrictions** (Maps SDK for Android, Navigation SDK for Android, Places API New).

> **Note on HTTP 400 (`clients4.google.com/glm/mmap`):** Google Maps & Navigation SDK return HTTP 400 on vector tiles if the API key is missing billing, lacks **Maps SDK for Android** / **Navigation SDK for Android** enablement, or does not match the APK's `(packageName, SHA-1)` restriction.

### 2. Optional Release Signing (`keystore.properties`)
For signed release builds, create `keystore.properties` in the repository root (git-ignored):
```properties
storeFile=release-keystore.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=ridelink
keyPassword=YOUR_KEY_PASSWORD
```

### 3. Build & Verify
```bash
# Run all JVM unit tests
./gradlew testDebugUnitTest

# Run Android Lint static analysis
./gradlew lintDebug

# Build Debug APK
./gradlew assembleDebug

# Build R8-hardened Release APK
./gradlew assembleRelease
```

---

## Permissions

| Permission | Role | Purpose |
| --- | --- | --- |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Presenter | GPS positioning and Google Navigation SDK turn-by-turn guidance (runtime). |
| `CAMERA` | Presenter | Offline QR pairing code scanning (requested only when user taps Scan QR). |
| `POST_NOTIFICATIONS` | Presenter | Foreground service notification on Android 13+ (runtime). |
| `SYSTEM_ALERT_WINDOW` | Presenter | Required before connecting; enables Bajaj-style private offscreen `VirtualDisplay` + `NavigationView` mirroring while phone screen is OFF. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Presenter | Required before connecting; prevents aggressive OEM battery managers (Xiaomi/HyperOS, Motorola, Samsung) from killing background mirroring when screen is off. |
| `WAKE_LOCK` | Presenter | Holds `PARTIAL_WAKE_LOCK` (with 4-hour safety cap, released on stop) so screen-off mirroring and mTLS heartbeats stay responsive in pocket. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_LOCATION` | Presenter | Android 14–16 compliant foreground service type for the Offscreen Navigation Cluster capture service. |
| `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` / `CHANGE_WIFI_MULTICAST_STATE` | Both | Google Maps/Places APIs, local LAN mTLS sockets, and NSD/mDNS discovery. |

---

## Known Limitations

1. **Same LAN / Hotspot Required:** Devices must be reachable over a private RFC 1918 / link-local IPv4 network (shared Wi-Fi router or phone mobile hotspot). Cross-NAT cellular mirroring is intentionally out of scope.
2. **CPU WebP/JPEG Encoding:** At 720p / 15 FPS, lossy WebP provides independent frames and simple latest-frame-wins backpressure, but consumes more CPU and LAN bandwidth than hardware `MediaCodec` H.264/HEVC encoding.
3. **Google Navigation SDK Authorization:** Live map rendering and turn-by-turn routing require a properly billed and authorized Google Cloud Navigation SDK API key matching the APK's signing SHA-1.
4. **Merged Single-APK Manifest:** Because both Presenter and Viewer ship in one APK for straightforward two-phone evaluation, the manifest declares permissions for both roles (runtime prompts are strictly scoped to Presenter actions).
5. **Mock GPS Detection:** `LocationCompat.isMock()` detects framework-flagged mock providers; it is not a cryptographic anti-spoofing guarantee against rooted/kernel-level GPS spoofing.

---

## Future Production Improvements

- **Hardware H.264/HEVC Video Pipeline:** Swap `WebpFrameEncoder` with a `MediaCodec` hardware encoder feeding `Surface` directly from `VirtualDisplay` (behind `FrameEncoder`) with keyframe-on-recovery (`PARAMETER_KEY_REQUEST_SYNC_FRAME`) and hardware `MediaCodec` decoding to a `SurfaceView` on the Viewer.
- **Native Turn-by-Turn Metadata Channel:** Optionally stream structured maneuver data (next turn icon, distance, street name, ETA) over the Control socket alongside video so instrument clusters can render native vector HUDs even under heavy RF interference.
- **Product Flavors / Split Modules:** Split `presenter` and `viewer` into dedicated Android product flavors or separate APKs to enforce package-level permission separation on production head units.
- **Wi-Fi Direct / BLE Bootstrap:** Add BLE GATT + Wi-Fi P2P Group Owner negotiation so phones can pair automatically inside a vehicle without manually configuring a hotspot.
- **Automated Instrumentation & Macrobenchmarks:** Add on-device two-phone mTLS loop tests, Compose recomposition benchmarks, and Baseline Profiles.

---

## Architecture Decision Records (ADRs)

### ADR-001: Single APK with Presenter / Viewer Role Selection
- **Decision:** Package both Presenter and Viewer roles in one APK (`com.ridelink`).
- **Rationale:** Simplifies installation and two-phone demonstrations while sharing `core.protocol` and `core.security` verbatim across both ends. Runtime permissions are requested lazily only in Presenter mode.

### ADR-002: Dual-Socket Mutual-TLS 1.3 TCP vs. WebRTC
- **Decision:** Use two independent Mutual-TLS 1.3 TCP sockets (Control + Media) instead of WebRTC.
- **Rationale:** Local LAN/hotspot mirroring has negligible packet loss and single-hop routing. Dual TCP sockets eliminate control-plane head-of-line blocking with full mutual X.509 certificate pinning, deterministic framing, and zero ICE/STUN/DTLS signaling complexity. Transport interfaces (`MirrorSenderTransport` / `MirrorReceiverTransport`) allow future migration if cross-network congestion control is required.

### ADR-003: Lossy WebP/JPEG behind `FrameEncoder` before Hardware H.264
- **Decision:** Implement 720p ~15 FPS lossy WebP (API 30+) / JPEG (API 29) behind the `FrameEncoder` interface.
- **Rationale:** Every frame is self-contained (I-frame equivalent), making `Channel(1, DROP_OLDEST)` backpressure immediately artifact-free without reference-frame corruption or SPS/PPS state management.

### ADR-004: Compile-Time Dagger 2 + KSP2 Dependency Injection
- **Decision:** Use Dagger `2.61` with KSP2 (`2.3.13`), modular `@Binds`/`@Provides` modules (`CoreModule`, `NetworkNavigationModule`, `MirroringModule`, `ViewModelModule`), `@Component.Factory`, member injection for `MainActivity` and Services, and `@IntoMap` `@ViewModelKey` multibinding via `DaggerViewModelFactory`.
- **Rationale:** Validates the entire dependency graph at compile time with zero runtime reflection, cleanly enforces `@Singleton` scopes across shared transports/repositories, eliminates service-locator calls inside Android `Service`s, and keeps every ViewModel and data source 100% pure-JVM testable via `@Inject constructor`.

### ADR-005: Single Retrofit Data Source for Places API (New)
- **Decision:** Remove the Google Places Android SDK (`com.google.android.libraries.places:places`) and route all autocomplete queries through Retrofit + OkHttp + `GoogleApiHeaderInterceptor`.
- **Rationale:** Eliminates duplicate networking stacks, trims APK dependencies, enforces explicit field masks (`X-Goog-FieldMask`), redacts sensitive headers in logs, and provides deterministic HTTP 400/401/403/429/5xx mapping into `RideLinkError`.

### ADR-006: Strict Isolation of Navigation and Mirroring Lifecycles
- **Decision:** Run Navigation SDK state and mTLS mirroring under independent `SupervisorJob` coroutine scopes.
- **Rationale:** Ensures automotive safety: any network drop, socket failure, encoder exception, or Viewer crash degrades gracefully to an error banner while primary GPS guidance continues uninterrupted.

### ADR-007: Bajaj-Style Offscreen `VirtualDisplay` + `NavigationView` for Screen-Off Mirroring
- **Decision:** Require both `SYSTEM_ALERT_WINDOW` and `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` before allowing Presenter display connection, and run a unified `ProjectionCaptureService` that creates a private offscreen `VirtualDisplay` (`VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | VIRTUAL_DISPLAY_FLAG_PRESENTATION`) backed by `ImageReader`, hosts a dedicated `NavigationView` (driven by Google's shared `Navigator` singleton) via a Display-bound `WindowContext` (`TYPE_APPLICATION_OVERLAY`), and holds `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY`.
- **Rationale:** Matches production automotive companion systems (such as Bajaj Ride Connect TFT clusters): mirrors strictly the clean Google Navigation map with zero system bars, zero private notifications/dialogs, no `MediaProjection` fallback popups, and keeps live map mirroring running even while the phone screen is turned off in a pocket.
