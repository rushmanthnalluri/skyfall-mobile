# Reverse Uplink & WebRTC Streaming

Enable **Reverse Uplink** on Skyfall's dashboard or Settings screen to keep devices reachable behind NAT or cellular networks.

## Headers Sent on Outbound Handshake

- `Authorization: Bearer <token>` (if configured)
- `X-Device-ID`: persistent Skyfall device UUID
- `X-Device-Name`: manufacturer + model
- `X-Device-Country`: device locale country code
- `X-Remote-Device-Key`: optional remote pairing key

The URL supports `{deviceId}` template expansion (for example `ws://10.0.2.2:8765/ws/{deviceId}`).

## Reconnect & Headless Behavior

- Exponential backoff retries from `1s` up to `30s` with generation gating so stale sockets cannot tear down a new connection.
- Enable **Reconnect After Boot / Update** in Settings (requires saved credentials) to resume automatically after reboot or APK replacement.
- Headless-safe methods (`ping`, `version`, `time`, `timezone/get`, `packages`, `phone_state`, `triggers/*`, `app/deep-links`, `app/deep-link/resolve`, `sms/*`, `files/*`, `install`, `screen/keepAwake/*`) continue working even when Accessibility is turned off.

## WebRTC Streaming Signaling

Available exclusively over Reverse Uplink:

- Host -> Device: `stream/start` (`sessionId`, `width`, `height`, `maxWidth`, `maxHeight`, `fps`, `waitForOffer`, `iceServers`), `stream/stop`, `webrtc/offer`, `webrtc/answer`, `webrtc/ice`
- Device -> Host: `webrtc/offer`, `webrtc/answer`, `webrtc/ice`, `stream/ready`, `stream/error`, `stream/stopped`
- WebRTC `skyfall-control` DataChannel accepts low-latency `{"type":"tap","x":...,"y":...}`, `{"type":"swipe",...}`, and `{"type":"global","action":...}` messages directly.
