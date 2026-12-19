# Skyfall Local API

Enable **Developer Mode** on the Skyfall home screen before using these controls. It is off by default. Turning it off disconnects clients and rotates the local bearer token.

Skyfall exposes three local control surfaces on-device:

1. **HTTP/1.1 Server** (default port `8080`, bound to `127.0.0.1`)
2. **WebSocket JSON-RPC Server** (default port `8081`, bound to `127.0.0.1`)
3. **ADB ContentProvider** (`content://dev.skyfall.portal/`)

## Authentication

All HTTP and WebSocket endpoints (except `GET /ping`) require the Skyfall Bearer token. Retrieve it from the main dashboard or via ADB:

```bash
adb shell content query --uri content://dev.skyfall.portal/auth_token
```

ContentProvider queries and inserts are restricted to Skyfall, the Android shell and root. Other installed apps cannot use the provider to read the token or perform actions.

## Overlay controls

The HUD passes taps through to the app underneath. Each numbered element uses its primary role, in order of precedence from editable to checkable, scrollable, clickable (including long-clickable) and focusable. Hiding a role only changes the drawing. Visible numbers can skip values, so the same number still addresses the same element in the current accessibility snapshot. Numbers can change when the screen changes.

## HTTP Endpoints

Send `Authorization: Bearer <TOKEN>` on authenticated requests.

- `GET /ping` (public)
- `GET /version`, `GET /time`, `GET /timezone/get`, `GET /packages`
- `GET /phone_state`, `GET /a11y_tree`, `GET /a11y_tree_full?filter=false`, `GET /state`, `GET /state_full?filter=false`
- `GET /clipboard/get`, `GET /screenshot?hideOverlay=true`
- `POST /tap` (`x`, `y` or `index`), `POST /swipe` (`startX`, `startY`, `endX`, `endY`, `duration`), `POST /global` (`action`)
- `POST /app`, `POST /app/stop`, `POST /app/deep-link`, `POST /app/deep-links`, `POST /app/deep-link/resolve`
- `POST /keyboard/input` (`base64_text` or `text`, `clear`), `POST /keyboard/clear`, `POST /keyboard/key` (`key_code`)
- `POST /clipboard/set`, `POST /overlay_offset`, `POST /overlay_visible`, `POST /socket_port`
- `POST /files/list`, `POST /files/download`, `POST /files/upload`, `POST /files/delete`, `POST /files/fetch`, `POST /files/push`
- `POST /sms/capabilities`, `POST /sms/send`, `POST /sms/status`, `POST /sms/messages/list`, `POST /sms/messages/get`

Limits: `1 MiB` default request body limit (`24 MiB` for `/files/upload`); returns HTTP `413` when exceeded and `400` on malformed or `null` bodies.

## WebSocket JSON-RPC (`ws://127.0.0.1:8081/?token=TOKEN`)

- Pass `&eventFormat=rpc` to receive live events wrapped in `{"method":"events/device","params":...}` instead of raw `{"type":...,"timestamp":...,"payload":...}` frames.
- Send `{"type":"PING","timestamp":123}` for raw `PONG` keepalives, or standard JSON-RPC frames:

```json
{"id": "1", "method": "tap", "params": {"x": 240, "y": 520}}
```

Binary response frames (e.g. `files/download`) prepend the 36-byte UTF-8 request ID followed by raw file bytes.

## APK installation

The `install` method accepts a `params.urls` array over authenticated local WebSocket or the configured reverse uplink. Use one URL for a standalone APK, or include the base APK and all required splits for the device in the same array. The files are written to one Android PackageInstaller session. Android validates that they belong together.

Grant Skyfall **Install unknown apps** on the phone first. Supply HTTP or HTTPS URLs without embedded credentials. Prefer HTTPS because cleartext downloads can be modified in transit. Skyfall rejects redirects between protocols.

**Auto-accept eligible APK installs** requests automatic handling on Android 12 or later only if every URL uses HTTPS. Android decides eligibility, typically for updates managed by the same installer. New apps and other ineligible requests still require the Android confirmation screen. Skyfall never taps that prompt.

A result with `installed: true` indicates success. A result with `pendingUserAction: true` and `installed: false` means confirmation is still required. Check the package list after confirmation. A timeout means the outcome is unknown.
