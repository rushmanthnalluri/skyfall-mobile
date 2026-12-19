# Skyfall Mobile

Use your Android phone by voice. Open an app, hear its controls, choose a number and dictate or correct a message. Basic commands work without an AI account. **Android speech recognition may send audio online**, even with AI tasks off.

## Skyfall Hands-Free

Build **Skyfall Hands-Free** with `./gradlew :app:assembleVoiceRelease`. It installs separately from the developer app (`dev.skyfall.portal.voice`) and does not migrate its data. It keeps voice navigation, dictation, encrypted local draft recovery and optional saved-contact lookup. Calls open the dialer and messages open an unsent draft. The voice-only APK does not request app internet access, direct call or SMS permissions, location or storage permissions, or package installation. It does not expose developer APIs, screen capture, remote controls or AI tasks. Android’s standard speech service can still process audio online.

[Build verification, distribution and hands-free test checklist](docs/production.md)

For Play testing, use the separate Hands-Free app bundle (`./gradlew :app:bundleVoiceRelease`), not the older developer preview below. The CI bundle is unsigned and not installable; no Play approval or physical-device results are implied by a green build.

## Try the older developer preview

[**Download Skyfall 1.1.0 RC1 for Android**](https://github.com/rushmanthnalluri/skyfall-mobile/releases/download/v1.1.0-rc.1/Skyfall-1.1.0-rc.1-test.apk) · [Release notes](https://github.com/rushmanthnalluri/skyfall-mobile/releases/tag/v1.1.0-rc.1) · [SHA-256 checksum](https://github.com/rushmanthnalluri/skyfall-mobile/releases/download/v1.1.0-rc.1/Skyfall-1.1.0-rc.1-test.apk.sha256)

This signed pre-release is for testing on Android 8.0 or newer. Independent hands-free recovery is still being evaluated. Keep a backup way to control your phone. If an earlier installation uses a different signing certificate, use a separate test device to avoid losing app data.

1. On the first screen, allow **Skyfall Portal Bridge** in Android Accessibility so Skyfall can read and operate controls. Return to Skyfall and allow the microphone. Setup, security prompts and unlocking may require another accessible input or help.
2. When Skyfall is listening, say **“Open Clock”**, then **“Read screen”**. Listen for a safe control such as a Timer tab. Say **“Tap”** followed by the number you heard. Numbers vary by device.
3. Say **“pause”** to keep the mic available for **“Skyfall wake up”**. Say **“stop”** to close.

### Hands-free accessibility upgrades

These changes are in the source and are **not in the RC1 APK linked above**. Device/assistant compatibility and independent use still need physical-device and participant testing.

- **Recovery practice:** Keep a backup way to control the phone ready. Enable the Skyfall Voice shortcut, then say **“practice restart”** for mute, **“practice restart stop”**, **“practice restart idle”**, **“practice restart screen off”**, or **“practice restart microphone”**. The home screen separates the results and labels them as your report, not automatic proof. Use your normal Android unlock method; Skyfall cannot unlock the phone.
- **Contextual help:** Say **“what can I do here?”** for suggestions based on the active screen, such as navigating to a visible control or dictating into a focused field. This uses no AI provider and takes no action.
- **Recoverable drafts:** Opt in under **Voice settings and optional AI tasks**. In dictation, say **“change the second sentence to …”** or **“save this for later.”** After an interruption, focus an editable field and say **“recover saved draft.”** Skyfall keeps one encrypted local draft; recovering it does not paste or send it. Dictation still requires a separate confirmation before writing to a field. If a name was misheard, try **“call spelled A L E X”** or ask **“spell the contact name”** during review.
- **Speech and personal phrases:** Choose US or Indian English, or try experimental Telugu recognition. Built-in commands and prompts remain English. Create phrases for reading the screen, reading text, or getting help, and practise them without taking an action. Optional **On-device recognition only** requires Android 13 or later and an installed, verified language model. If verification fails, it stops instead of switching to network recognition.

The numbered gesture grid is visual. Use your usual screen reader for full screen-reader functionality. Direct calls, SMS, contact lookup and provider-backed tasks remain optional.

[Voice setup, corrections and privacy](docs/voice.md) · [Physical-device and participant test plan](docs/accessibility-testing.md)

## Developer Mode

Desktop inspection and remote tools are off by default. Enable **Developer Mode** on the phone only for trusted tools. This permits ADB control and starts enabled loopback servers when the bridge is active. Turning the mode off disconnects the servers and rotates the local bearer token. No pairing or desktop tools are required for voice.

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

## Developer setup

### 1. Build & Install the Android App

Requirements: **JDK 17**, **Android SDK Platform 35**, **Build Tools 35.0.0**, Android 8.0+ (`minSdk 26`).

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.skyfall.portal/.ui.MainActivity
```

Enable **Developer Mode** on the home screen for the following tools. Grant only the permissions required by the features you plan to test.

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

## License

Skyfall Mobile’s original code is available under the [Apache License 2.0](LICENSE). Third-party components, including the Gradle Wrapper and dependencies, remain under their own license terms.
