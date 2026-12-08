# Melanie Ecosystem

**Melanie Ecosystem** is a local-first, cross-brand Android device ecosystem built with **Kotlin**, **Jetpack Compose**, and **Material Design 3**.

It connects Android phones and tablets across manufacturers (Samsung Galaxy, Xiaomi, Redmi, Google Pixel, AOSP devices) over your local Wi-Fi or mobile hotspot — without mandatory cloud accounts, proprietary vendor lock-in, or external tracking servers.

---

## Implemented Features

1. **Dashboard (`Home`)**
   - Displays real-time local device hardware info (`Build.MANUFACTURER`, `Build.MODEL`, Android OS version, app build version).
   - Live battery percentage, charging state, and power source via Android `BatteryManager` & `ACTION_BATTERY_CHANGED`.
   - Start/stop toggle for the local Ecosystem Foreground Service (`connectedDevice|dataSync`) and quick actions.
   - Live activity log backed by Room (`MelanieDatabase`).

2. **Local Device Discovery (`Devices`)**
   - Advertises and discovers nearby Melanie Ecosystem nodes via Android `NsdManager` (`_melanie._tcp.`, DNS-SD).
   - Uses a bounded 15-second scan window with `MulticastLock` management.
   - Serializes NSD service resolution with a `Mutex` to prevent `FAILURE_ALREADY_ACTIVE` race conditions.
   - Provides manual QR / JSON pairing fallback when a Wi-Fi router blocks multicast mDNS.

3. **Authenticated Device Pairing (`Pairing`)**
   - Generates a time-limited (5-minute) pairing QR code and copyable JSON pairing code containing the node's LAN IPv4 address, TCP port, EC P-256 identity public key, and one-time token.
   - Scans QR codes offline using **CameraX + ZXing Core** (zero Google Play Services / ML Kit dependency) with graceful camera permission denial handling.
   - Performs an **ECDH P-256 + HKDF-SHA256** key exchange signed by each device's **AndroidKeyStore ECDSA (`secp256r1`)** identity key, requiring explicit user confirmation of a **6-digit Short Authentication String (SAS)**.

4. **Encrypted Local File Sharing (`Share`)**
   - Multi-file selection via Android **Storage Access Framework (SAF)**.
   - Streams files in **64 KB AES-256-GCM encrypted chunks** over TCP with 12-byte random IVs (memory-safe on 4 GB RAM devices).
   - Displays live progress, transfer speed, estimated time remaining (ETA), cancellation, retry for failed outgoing transfers, SHA-256 end-to-end file integrity verification, and persistent transfer history.
   - Saves received files safely to `Downloads/MelanieEcosystem` via `MediaStore.Downloads` (Android 10+) or `Downloads/MelanieEcosystem` (Android 8–9) after integrity verification.

5. **Clipboard Synchronization**
   - Respects Android 10+ background clipboard privacy restrictions: pushes clipboard text on explicit user tap (`Push Now`) while the app is open, and applies incoming encrypted clipboard updates from trusted peers with SHA-256 loop prevention.

6. **Bluetooth Accessories (`Accessories`)**
   - Queries paired/connected Bluetooth earbuds, headphones, smartwatches, and peripherals via `BluetoothManager` & `BluetoothAdapter`.
   - Reports battery percentages **only** when genuinely exposed by Android Bluetooth APIs (`0..100%`), clearly distinguishing unavailable status, disconnected devices, and denied permissions from `0%`.

7. **Device Finder**
   - Sends authenticated ring requests to reachable paired devices, playing an audible alarm/ringtone and showing a high-priority notification with a local **Stop Ringing** control.
   - Does **not** perform covert GPS or background location tracking.

8. **Persistent Settings (`Settings`)**
   - Backed by **Jetpack Preferences DataStore**: Light / Dark / System theme, Dynamic Color (Android 12+), custom device name, auto-start listener, NSD discovery toggle, incoming transfer approval mode, clipboard sync toggle, remote ring toggle, runtime permission status, transfer history clearing, open-source licenses, and app info.

---

## Architecture & Security Model

- **Architecture**: Single-module MVVM + Repository (`core/` + `feature/` + `data/` + `di/` + `navigation/`).
- **Hardware-Backed Identity**: Non-exportable EC P-256 (`secp256r1`) signing keypair in `AndroidKeyStore` (`melanie_ecosystem_identity_ec_v1`).
- **Authenticated Key Exchange**: Ephemeral ECDH P-256 + HKDF-SHA256 + ECDSA signatures + 6-digit SAS confirmation + replay nonce cache.
- **Encrypted Transport**: Binary framed TCP protocol (`MEL1` v1) with bounded frame length validation (`<= 4 MB`) and AES-256-GCM encryption.
- **Encrypted Secrets at Rest**: Pairwise shared session keys are encrypted using an `AndroidKeyStore` AES-256-GCM master key (`melanie_ecosystem_storage_aes_v1`) before storage in DataStore.
- **Safe File Handling**: Incoming filenames are sanitized to prevent directory traversal, written to a temporary cache file, verified via SHA-256, and only then finalized to `Downloads/MelanieEcosystem`.

---

## Android Compatibility & Known Limitations

| Android Version | API Level | Notes & Platform Behavior |
| :--- | :--- | :--- |
| Android 8.0 – 9.0 | API 26 – 28 | Uses legacy `BLUETOOTH` / `WRITE_EXTERNAL_STORAGE` permissions; files saved to `Downloads/MelanieEcosystem` with duplicate-safe naming. |
| Android 10 – 11 | API 29 – 30 | Scoped storage via `MediaStore.Downloads` (no storage permission needed). Background clipboard reads restricted by OS. |
| Android 12 – 12L | API 31 – 32 | Dynamic Color (Material You) enabled; granular `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` runtime permissions used. |
| Android 13 – 15 | API 33 – 35 | Uses `NEARBY_WIFI_DEVICES` (`neverForLocation`) instead of Location for LAN discovery; requests `POST_NOTIFICATIONS`; declares `connectedDevice\|dataSync` foreground service types. |

### Known Network & OS Limitations
- **Local Subnet / AP Isolation**: Both devices must be on the same Wi-Fi router or mobile hotspot without *Client/AP Isolation*.
- **mDNS Filtering**: Some routers block multicast DNS (`NSD`). If a device does not appear in Discovery, use **Pair QR** or **Copy/Paste Pairing JSON** directly.
- **Bluetooth Battery**: Many Bluetooth peripherals do not report battery levels over standard Android APIs; those devices show `Battery: Unavailable` rather than a fabricated percentage.
- **Battery Optimization**: On Xiaomi HyperOS/MIUI or Samsung One UI, disable aggressive background restrictions in App Info for uninterrupted background file transfers.

---

## Building the APK via GitHub Actions

1. Extract `Melanie-Ecosystem-Final.zip`.
2. Upload all extracted files and folders (including `.github/workflows/android-build.yml`, `gradlew`, `gradlew.bat`, and `gradle/wrapper/`) to your GitHub repository.
3. Open your repository on GitHub and navigate to **Actions** -> **Android Debug APK Build** -> **Run workflow** (or push to `main`/`master`).
4. The workflow runs `./gradlew --no-daemon clean testDebugUnitTest assembleDebug --stacktrace`.
5. Once finished, download **`Melanie-Ecosystem-debug.apk`** from the workflow run's **Artifacts** section.
