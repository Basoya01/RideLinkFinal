# RideLink

RideLink is a native Kotlin Android application that starts Google Navigation on one phone and mirrors the clean navigation display to a second Android phone acting as an instrument-cluster screen.

The application is a **single APK with two roles**:

- **Presenter** — searches for a destination, previews a route, runs turn-by-turn guidance, and streams the navigation display.
- **Viewer** — creates the local display endpoint, approves pairing, and renders the mirrored navigation frames.

Navigation and mirroring are deliberately isolated. A Viewer, wireless link, capture service, or encoder failure stops mirroring only; navigation on the Presenter remains available.

## Current implementation

- Google Navigation SDK `8.1.0` with a `NavigationFragment` on the Presenter.
- Google Places API (New) autocomplete through Retrofit, OkHttp, and an explicit `X-Goog-FieldMask`.
- **Direct Wireless** bootstrap using BLE GATT discovery and Wi-Fi Direct. No router, QR scanner, CameraX, NSD/mDNS, or cloud pairing service is required.
- Ephemeral Wi-Fi Direct group credentials delivered over a BLE GATT characteristic.
- Persistent EC P-256 device identity in Android Keystore.
- Two independent pinned mutual-TLS 1.3 sockets:
  - Control: pairing, session state, heartbeats, stop, revocation, and peer-offline signaling.
  - Media: authenticated navigation frames.
- Offscreen `VirtualDisplay` hosting a dedicated Google `NavigationView`, with screen-off wake and Wi-Fi locks while streaming.
- Latest-frame-wins capture pipeline using a capacity-one channel, WebP/JPEG encoding, sequence validation, bitmap reuse, and stale-frame detection.
- Compose Material 3 automotive UI with light/dark navigation-map synchronization, saved displays, direct-wireless diagnostics, and frame telemetry.

## Architecture

```mermaid
flowchart TB
    Role["RoleSelectionScreen"] --> Presenter["PresenterScreen"]
    Role --> Viewer["ViewerScreen"]
    Presenter --> PVM["PresenterViewModel"]
    Viewer --> VVM["ViewerViewModel"]

    PVM --> Nav["NavigationRepository"]
    PVM --> Places["PlacesRepository"]
    PVM --> Sender["MirrorSenderTransport"]
    PVM --> DirectClient["DirectLinkClientRepository"]
    VVM --> Receiver["MirrorReceiverTransport"]
    VVM --> DirectHost["DirectLinkHostRepository"]

    DirectHost --> BLEHost["BLE GATT + Wi-Fi Direct group"]
    DirectClient --> BLEClient["BLE scan + Wi-Fi Direct join"]
    Sender --> Control["Control mTLS 1.3"]
    Sender --> Media["Media mTLS 1.3"]
    Receiver --> Control
    Receiver --> Media

    Nav --> GoogleNav["Google Navigation SDK"]
    Places --> PlacesApi["Places API (New)"]
    Media --> Capture["ProjectionCaptureService"]
    Capture --> VirtualDisplay["Offscreen VirtualDisplay + NavigationView"]
```

### Package responsibilities

| Package | Responsibility |
| --- | --- |
| `com.ridelink.core.common` | Logging, wireless permission checks, and radio/network readiness. |
| `com.ridelink.core.error` | Typed navigation, API, pairing, network, TLS, and capture errors. |
| `com.ridelink.core.model` | Immutable navigation, mirror, trusted-peer, metrics, and direct-wireless UI models. |
| `com.ridelink.core.protocol` | Versioned control/media framing and BLE bootstrap payload codec. |
| `com.ridelink.core.security` | Keystore identity, certificate pinning, pairing validation, nonce handling, and trusted-peer storage. |
| `com.ridelink.domain.navigation` | Navigation and Places repository contracts. |
| `com.ridelink.domain.pairing` | Direct-link, identity, trust-store, and wireless-readiness contracts. |
| `com.ridelink.domain.session` | Sender/receiver contracts, frame validation, latency tracking, and reconnect policy. |
| `com.ridelink.data.navigation` | Google Navigation lifecycle and Places autocomplete implementation. |
| `com.ridelink.data.network` | Retrofit service, DTOs, API headers, and HTTP client configuration. |
| `com.ridelink.data.pairing` | BLE GATT host/client and Wi-Fi Direct group/join implementation. |
| `com.ridelink.data.mirroring` | Capture foreground service, encoder/decoder, and mutual-TLS transports. |
| `com.ridelink.di` | Compile-time Dagger graph and ViewModel multibinding. |
| `com.ridelink.presentation` | Compose screens, ViewModels, automotive components, theme, and diagnostics. |

## Technology stack

| Component | Version / choice |
| --- | --- |
| Language | Kotlin `2.5.0` |
| Android Gradle Plugin / Gradle | AGP `9.5.3` / Gradle `9.9.3` |
| Android SDK | `minSdk = 29`, `targetSdk = 36`, `compileSdk = 37` |
| UI | Jetpack Compose BOM `2026.12.00`, Material 3, Navigation Compose `2.10.2` |
| Navigation | Google Navigation SDK `8.1.0` |
| Places | Retrofit `2.11.0`, OkHttp `4.12.0`, Kotlin serialization `1.13.0` |
| Concurrency | Kotlin Coroutines `1.11.0` |
| Security | Android Keystore EC P-256, TLS 1.3, SHA-256 certificate pinning |
| Dependency injection | Dagger `2.61`, KSP `2.3.13` |
| Tests | JUnit `4.13.2`, `kotlinx-coroutines-test`, Android Lint |

The app intentionally does not depend on the Google Places Android SDK, CameraX, ZXing, or a standalone Maps SDK artifact. The Navigation SDK supplies the map/navigation classes; standalone `play-services-maps` is excluded to avoid duplicate classes.

## Presenter and Viewer workflow

### Viewer

1. Open RideLink and choose **Connect as Viewer**.
2. Grant Bluetooth and Nearby Wi-Fi permissions when requested.
3. Start **Direct Wireless**. The Viewer creates an ephemeral Wi-Fi Direct group and advertises a RideLink BLE GATT service.
4. Keep the Viewer open while the Presenter discovers it. The Viewer starts its control and media mutual-TLS server sockets and waits for a connection.
5. Review the Presenter name and certificate ID in the approval dialog, then choose **Approve & Trust**.

### Presenter

1. Open RideLink and choose **Start Presenter**.
2. Grant location access and accept the Google Navigation terms.
3. Grant Bluetooth/Nearby Wi-Fi access, then choose **Connect Display** and scan nearby clusters over BLE.
4. The Presenter reads fresh, single-use Wi-Fi Direct credentials and the Viewer certificate fingerprint over BLE, joins the P2P network, and connects over pinned mutual TLS.
5. Approve the pairing request on the Viewer. Trusted displays can be located and reconnected with one tap.
6. Search for a destination, select a prediction, review the route, and choose **Start Navigation**.
7. The Presenter sends `SESSION_START`; the capture service attaches an offscreen `NavigationView` and streams frames to the Viewer.
8. **Stop Navigation**, disconnect the display, revoke the peer, or close the Viewer to stop mirroring. Navigation failures on the secondary link do not terminate primary guidance.

The Presenter binds its sockets to the Wi-Fi Direct `Network` while retaining cellular internet for Google Maps and Places traffic.

## Direct Wireless bootstrap

The Viewer creates a router-less Wi-Fi Direct group, normally using the group-owner address `192.168.49.1`, with fresh WPA2 credentials. Its BLE advertiser exposes:

- a short sanitized display name,
- a four-byte certificate-fingerprint prefix for discovery,
- a GATT characteristic containing a bounded JSON `BleBootstrapPayload`.

The payload includes the Wi-Fi Direct SSID/passphrase, private host address, control port, full certificate fingerprint, and a 60-second single-use nonce. The Presenter validates all fields before joining. BLE carries discovery and bootstrap only; control and media continue exclusively over mutual TLS.

The BLE bootstrap codec enforces protocol version, payload size, private IPv4 address, port range, credential lengths, SHA-256 fingerprint format, nonce format, expiry, and sanitized device names.

## Transport protocol

`RideLinkProtocol.PROTOCOL_VERSION` is currently `1`.

### Control socket

Control messages use:

```text
[4-byte big-endian length][UTF-8 JSON ControlEnvelope]
```

The maximum control payload is 64 KiB and `TCP_NODELAY` is enabled. Current message types are:

`PAIR_REQUEST`, `PAIR_APPROVED`, `PAIR_REJECTED`, `AUTH_TRUSTED_REQUEST`, `SESSION_START`, `SESSION_STOP`, `HEARTBEAT`, `HEARTBEAT_ACK`, `FORGET_PEER`, and `PEER_OFFLINE`.

The Viewer prefers control port `44771` and falls back to an ephemeral port when needed. Server pre-auth accepts at most four concurrent handshakes. The Viewer uses a 6-second pre-auth timeout and 10-second active control timeout; the Presenter uses an 8-second active control timeout. Heartbeats are sent every 500 ms by the Presenter.

### Media socket

The media bind handshake is length-prefixed JSON. Frames use:

```text
[4-byte payload length]
[8-byte sequence]
[8-byte captured elapsed time]
[2-byte width][2-byte height]
[encoded WebP or JPEG bytes]
```

Media payloads are capped at 2 MiB. The Viewer authorizes the media socket only when the peer certificate matches the active control session and the single-use 128-bit media bind token is valid.

Disconnect recovery uses five attempts with approximately 500 ms, 1 s, 2 s, 4 s, and 4 s exponential delays plus ±20% jitter. A deliberate peer revocation or `PEER_OFFLINE` stops retrying.

## Capture and rendering pipeline

```mermaid
flowchart LR
    NavView["Offscreen NavigationView"] --> VD["VirtualDisplay"]
    VD --> IR["ImageReader · RGBA_8888 · maxImages=3"]
    IR --> Channel["Channel(1) · DROP_OLDEST"]
    Channel --> Encode["WebP API 30+ / JPEG API 29"]
    Encode --> Media["Media mTLS socket"]
    Media --> Validate["Sequence + freshness validation"]
    Validate --> Pool["BitmapPoolDecoder"]
    Pool --> Viewer["ViewerActiveMirrorView"]
```

The target capture interval is about 66 ms (15 FPS). Frames older than 450 ms are discarded before encoding. A reusable stride-aware bitmap reduces allocation when an OEM reports padded `ImageReader` rows. The Viewer rejects duplicate/out-of-order sequences, tracks p95 freshness over a 60-frame window, and marks the stream stale after 1 second without an accepted frame.

When streaming, `ProjectionCaptureService`:

- starts an Android foreground service and posts the required visible notification;
- creates a private `VirtualDisplay` with `OWN_CONTENT_ONLY | PRESENTATION`;
- hosts a dedicated `NavigationView` in a display-bound overlay context;
- uses the shared navigation repository/Navigator state;
- applies the selected day/night theme to both the navigation view and Google map;
- holds a four-hour `PARTIAL_WAKE_LOCK` and low-latency `WifiLock`;
- releases capture, sockets, locks, and service resources on stop or failure.

## Security model

- Device identity is a persistent non-exportable EC P-256 key in Android Keystore.
- Both sockets require mutual TLS 1.3; cleartext and TLS 1.2 fallback are not used.
- Certificate fingerprints are SHA-256 values compared with constant-time equality.
- Pairing nonces are generated with `SecureRandom`, expire after 60 seconds, and are consumed atomically.
- First-time Viewer pairing always requires explicit approval; subsequent connections require a trusted certificate.
- Media authorization is bound to the authenticated control peer, session ID, and one-time bind token.
- Private/link-local IPv4 validation prevents public or loopback bootstrap endpoints.
- Control and media payload sizes are bounded; device names are sanitized.
- `FORGET_PEER` immediately removes the trusted fingerprint and notifies the active peer.
- `allowBackup` and `fullBackupContent` are disabled, and `data_extraction_rules.xml` is configured for local trust-state protection.
- Release logging rules strip debug/info logs and redact sensitive Google API headers.

## Permissions

Permissions are declared in the single APK, but runtime requests are role- and action-scoped.

| Permission | Used for |
| --- | --- |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Presenter navigation and Android 10–12 BLE/Wi-Fi Direct permission path. |
| `BLUETOOTH_SCAN` | Presenter discovery on Android 12+. |
| `BLUETOOTH_ADVERTISE` | Viewer BLE advertising on Android 12+. |
| `BLUETOOTH_CONNECT` | BLE GATT operations on Android 12+. |
| `NEARBY_WIFI_DEVICES` | Wi-Fi Direct operations on Android 13+. |
| `INTERNET` | Google APIs and local TLS sockets. |
| `ACCESS_NETWORK_STATE` / `CHANGE_NETWORK_STATE` | Direct-network binding and connectivity monitoring. |
| `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE` | Wi-Fi and Wi-Fi Direct operations. |
| `WAKE_LOCK` | Screen-off capture and low-latency transport. |
| `SYSTEM_ALERT_WINDOW` | Display-bound offscreen `NavigationView`. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | OEM background execution reliability. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_LOCATION` | Android 14–16 capture foreground service. |
| `POST_NOTIFICATIONS` | Foreground-service notification on Android 13+. |

Bluetooth LE and Wi-Fi Direct hardware are optional features. Devices without the required radios can still install the APK, but Direct Wireless pairing is unavailable.

## Configuration

Create a git-ignored `secrets.properties` in the project root:

```properties
MAPS_API_KEY=YOUR_RESTRICTED_ANDROID_MAPS_API_KEY
```

Enable billing and these Google Cloud APIs:

- Maps SDK for Android (used by Navigation SDK)
- Navigation SDK for Android
- Places API (New)

Restrict the key to package `com.ridelink` and the SHA-1 certificates used by the installed build. A missing, unauthorized, or incorrectly restricted key causes navigation or Places requests to fail.

For an optional signed release build, create a git-ignored `keystore.properties`:

```properties
storeFile=release-keystore.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=ridelink
keyPassword=YOUR_KEY_PASSWORD
```

If no release keystore is configured, the release variant falls back to the debug signing key. Release builds use R8 minification, resource shrinking, ARM-only native ABI filters (`arm64-v8a`, `armeabi-v7a`), and the project ProGuard rules.

## Build and test

Prerequisites: JDK 17+, Android SDK Platform 37, and the Android build tools required by AGP `9.5.3`.

```bash
# JVM unit tests
./gradlew testDebugUnitTest

# Android Lint
./gradlew lintDebug

# Debug APK
./gradlew assembleDebug

# R8 release APK
./gradlew assembleRelease
```

The JVM test suite covers protocol framing, BLE bootstrap validation, pairing security, reconnect timing, frame sequencing, Places error mapping, navigation lifecycle behavior, Dagger ViewModel creation, Presenter behavior, and duration formatting.

## Known limitations

1. Direct Wireless requires Bluetooth and Wi-Fi Direct support on both devices and the Android system Wi-Fi Direct confirmation flow.
2. The two phones must remain within a usable BLE/Wi-Fi Direct range; cross-NAT or internet relay is not supported.
3. WebP/JPEG encoding is CPU-based and less efficient than a hardware H.264/HEVC pipeline.
4. Google Navigation and Places require a correctly billed and SHA-1-restricted API key.
5. The screen-off capture path depends on OEM support for overlay windows, VirtualDisplay rendering, foreground services, wake locks, and battery-optimization settings.
6. `LocationCompat.isMock()` identifies framework-marked mock locations; it is not a cryptographic anti-spoofing control.

## Future work

- Hardware H.264/HEVC capture and surface decoding behind the existing encoder/transport contracts.
- Structured maneuver metadata over the control channel for native cluster rendering.
- Production product flavors or split APKs for stricter presenter/viewer permission separation.
- Instrumentation tests for two-device BLE, Wi-Fi Direct, mutual-TLS, and screen-off capture behavior.
- Baseline profiles and macrobenchmarks for the Compose and capture pipelines.

## Related design documents

- [Technical design](docs/TECHNICAL_DESIGN.md)
- [Engineering write-ups](docs/ENGINEERING_WRITEUPS.md)
