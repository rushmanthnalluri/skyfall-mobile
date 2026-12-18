# Skyfall

**Autonomous Android Device Portal, Real-Time Accessibility HUD & Remote Control Plane**

Skyfall is an original Kotlin Android automation portal paired with a zero-dependency Python SDK, CLI, and live **Skyfall Studio** web control deck. It exposes local, ADB, and outbound reverse-WebSocket interfaces for inspecting live UI hierarchies, rendering color-coded interactive bounding-box overlays, injecting touch gestures and UTF-8 keyboard input, streaming screens over WebRTC, inspecting deep links, and running event-driven automation triggers.

## Voice control and on-device task runner

Open **Run task** to enable the accessibility bridge and configure voice. Local commands such as “open Clock”, “show numbers”, “tap five” and “read screen” need no AI key. Use the voice grid for controls without accessible labels. Say “stop” to close the session when listening.

For hands-free use, enable the optional **Skyfall Voice** launcher entry and ask a compatible Android assistant to open it. Say “Skyfall wake up”, then try “call Alex”, “dictate” or “show grid” followed by “drag seven to nine”. Calls and SMS have separate opt-ins and spoken confirmations.

Say “order food” or “stock quote” for guided preparation and lookup. For longer tasks, connect Gemini, OpenAI, an OpenAI-compatible endpoint or the optional Studio relay. The phone plans one step at a time with the selected provider and asks for confirmation before AI taps and text changes. See the [voice setup, command reference and privacy guide](docs/voice.md) before enabling screenshots or sharing screen data.

---

## Architecture

```text
+-------------------------------------------------------------------+
|                      Skyfall Android Portal                       |
|                        (dev.skyfall.portal)                       |
|                                                                   |
|  [SkyfallAccessibilityService]  [ElementOverlayManager (HUD)]     |
|  [SkyfallImeService (UTF-8)]    [SkyfallNotificationListener]     |
|  [DeepLinkInspector (AXML)]     [TriggerEngine & Scheduler]       |
|  [WebRtcStreamManager]          [DeviceFileBridge / ApkInstaller] |
|  [SmsBridge (Opt-In)]           [PortalDaemonService (No-A11y)]   |
|                                                                   |
|  Transports:                                                      |
|   ├── Local HTTP/1.1 (:8080)      -> Bearer Auth + JSON API       |
|   ├── Local WebSocket (:8081)     -> JSON-RPC + Live Event Stream |
|   ├── ADB ContentProvider         -> content://dev.skyfall.portal |
|   └── Reverse Uplink (WSS/WS)     -> Outbound Cloud / Studio Hub  |
+---------------------------------+---------------------------------+
                                  |
              adb forward / LAN / Outbound Reverse WebSocket
                                  v
+-------------------------------------------------------------------+
|                  Skyfall Companion & Web Studio                   |
|    Python SDK (`skyfall_sdk`)  |  CLI (`skyfall_cli.py`)          |
|    Skyfall Studio (`http://127.0.0.1:8899`, Hub `ws://:8765`)     |
+-------------------------------------------------------------------+
```

---

## Key Capabilities

- **Live Accessibility Tree & HUD Overlay**: Extracts bounded multi-window UI hierarchies (`NodeTreeExtractor` with cycle/depth/timeout guards) and renders translucent color-coded boxes (`clickable`, `editable`, `scrollable`, `checkable`, `focusable`) with sequential `[0]`, `[1]`, ... index badges.
- **Four-Way Transport Plane**:
  - **Local HTTP (`8080`)**: RESTful GET inspection and POST action endpoints with Bearer token protection and payload bounds (`1 MiB` default, `24 MiB` uploads).
  - **Local WebSocket (`8081`)**: Bidirectional JSON-RPC, binary `files/download` frames, raw `PING`/`PONG` keepalive, and live event streaming (`raw` or `?eventFormat=rpc`).
  - **ADB ContentProvider**: Headless `content query` and `content insert` control via `content://dev.skyfall.portal/`.
  - **Reverse Cloud Uplink**: Outbound WebSocket service with `{deviceId}` template support, exponential reconnect backoff, generation gating, and boot/update auto-reconnect.
- **Custom UTF-8 Input Method (`Skyfall Keyboard`)**: Reliable Unicode/Base64 text commit, input clearing, hardware keycode dispatch, and clipboard read/write proxy.
- **Screenshots & WebRTC Screen Streaming**: Dual-path PNG capture (`AccessibilityService.takeScreenshot` on API 30+ and `MediaProjection` fallback) plus multi-viewer WebRTC screen streaming (`1..5` concurrent viewers, aspect-fit `maxWidth`/`maxHeight`, and DataChannel touch/swipe input).
- **Deep-Link Manifest Lab**: Pure-Kotlin binary `AndroidManifest.xml` (`AXML`) parser inspecting base + split APK `ACTION_VIEW` declarations and resolving candidate URIs via `PackageManager` without launching target apps.
- **Trigger Automation Engine**: Time-based (`TIME_DELAY`, `TIME_ABSOLUTE`, `TIME_DAILY`, `TIME_WEEKLY`) and event-based (`NOTIFICATION_POSTED`, `APP_ENTERED`, `BATTERY_LEVEL_CHANGED`, `SMS_RECEIVED`, etc.) rules with template rendering (`{{package}}`, `{{title}}`, `{{text}}`), cooldowns, max-run caps, and run history.
- **File Bridge, Split-APK Installer & Policy-Gated SMS Gateway**: Remote storage browsing/upload/download/fetch/push, multi-split `PackageInstaller` deployment, and an explicitly opt-in SMS gateway.
- **Skyfall Studio & Python SDK**: Zero-dependency Python 3.10+ SDK, CLI, and browser-based device control deck with interactive SVG element boxes, click-to-tap, drag-to-swipe, live event feed, and deep-link inspection.

---

## Transport Capability Matrix

| Capability | ADB ContentProvider | Local HTTP (`8080`) | Local WebSocket (`8081`) | Reverse WebSocket |
| --- | :---: | :---: | :---: | :---: |
| Tree / State / Version / Packages | Yes | Yes | Yes | Yes (headless subset when A11y off) |
| Gestures (`tap`, `swipe`, `global`) | Via `insert` | POST | Yes | Yes |
| Keyboard & Overlay Config | Yes | Yes | Yes | Yes |
| Clipboard Get / Set | Yes | Yes | Yes | Yes |
| Screenshot (`PNG` Base64) | — | GET/POST | Yes | Yes |
| Deep-Link Discovery & Resolution | Query | POST | Yes | Yes (headless-safe) |
| Triggers CRUD & Run History | Query / Insert | POST | Yes | Yes (headless-safe) |
| File Operations (`files/*`, API 30+) | — | POST | Yes (binary download) | Yes |
| Split-APK Install (`install`) | — | — | Yes | Yes |
| WebRTC Live Streaming & Signaling | — | — | — | Yes |
| SMS Gateway (`sms/*`, opt-in) | Query / Insert | POST | Yes | Yes (headless-safe) |

---

## Quick Start

### 1. Build & Install the Android App

Requirements: **JDK 17**, **Android SDK Platform 35**, **Build Tools 35.0.0**, Android 8.0+ (`minSdk 26`).

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.skyfall.portal/.ui.MainActivity
```

Enable **Skyfall Portal Bridge** in **Settings -> Accessibility**, and optionally grant **Display over other apps**, **Notification Access**, and **Skyfall Keyboard**.

### 2. Choose what Skyfall can show and share

| Feature | Setup on the phone |
| --- | --- |
| Interactive overlay | Open **Settings → Overlay HUD**. Choose clickable, checkable, editable, scrollable and focusable highlights. Use the numbers with voice commands such as “tap five”. |
| Local control | Enable HTTP and WebSocket under **Local Control Servers**. Use the [local API guide](docs/local-api.md) for bearer authentication and ADB ContentProvider access. |
| Cloud control | Connect **Reverse Uplink** to a trusted WebSocket host. Use authenticated WSS outside a private development network. |
| WebRTC | Approve the Android prompt when a viewer requests access. For [pre-approved viewers](docs/reverse-connection.md#sharing-from-the-phone), opt in and tap **Prepare screen sharing**. |
| APK installation | Grant **Install unknown apps** to Skyfall for [single or split APKs](docs/local-api.md#apk-installation). Automatic approval is optional and subject to Android policy. |
| Notification stream | Grant notification access, then use **Event Stream & Safety Gates** to [choose events](docs/triggers.md#event-privacy) for clients and local triggers. |

Both auto-accept settings default to off. Apply changes at the bottom of Settings.

### 3. Control via ADB ContentProvider

```bash
# Retrieve your Bearer token
adb shell content query --uri content://dev.skyfall.portal/auth_token

# Inspect combined UI tree + phone telemetry
adb shell content query --uri content://dev.skyfall.portal/state

# Type UTF-8 text via Skyfall Keyboard
adb shell content insert --uri content://dev.skyfall.portal/keyboard/input --bind base64_text:s:"SGVsbG8gU2t5ZmFsbA=="
```

### 4. Control via Python CLI & Skyfall Studio

```bash
# Forward local ports & test connection (token auto-fetched via ADB)
python -m companion.skyfall_cli ping
python -m companion.skyfall_cli state
python -m companion.skyfall_cli screenshot -o screen.png

# Launch Skyfall Studio (Web UI on :8899, Reverse WebSocket Hub on :8765)
python -m companion.skyfall_cli studio
```

Open `http://127.0.0.1:8899` in your browser, then click **Attach ADB Device** or point **Reverse Uplink** on the phone to `ws://<your-pc-ip>:8765/ws/{deviceId}` on a trusted private network. For live video, select the reverse-connected device and click **Live screen**. Approve sharing on the phone if prompted.

---

## Documentation

- [Local API Reference (HTTP, WebSocket, ContentProvider)](docs/local-api.md)
- [Reverse Uplink & WebRTC Streaming Protocol](docs/reverse-connection.md)
- [Trigger Rules & Live Event Contracts](docs/triggers.md)
- [Deep-Link Manifest Inspection & URI Resolution](docs/deep-links.md)

---

## Verification

```bash
# Android unit & Robolectric tests + lint + debug APK
./gradlew testDebugUnitTest lintDebug assembleDebug

# Python SDK, RFC-6455 transport, and Reverse Hub tests
python -m unittest discover -s tests -v

# Studio viewer negotiation and cancellation with a simulated peer (Node 20+)
node --test tests/studio_viewer.test.js
```
