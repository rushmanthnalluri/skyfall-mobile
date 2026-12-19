# Reverse Uplink & WebRTC Streaming

Enable **Developer Mode** on the Skyfall home screen before using these controls. It is off by default. Turning it off disconnects clients and rotates the local bearer token.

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

## Sharing from the phone

Only use a trusted host. The connection supports device control as well as video. Use WSS with authentication for a cloud host.

1. Connect the reverse uplink. By default, a viewer request requires Android screen capture consent on the phone. A second viewer is refused.
2. To approve a session in advance, enable **Auto-accept viewers during approved screen sharing** in Settings, apply the change and wait for reconnection. Tap **Prepare screen sharing** on the dashboard and approve the Android prompt. This also works when Android would prevent a background app from opening the prompt.
3. Connect the first viewer within 60 seconds. The prepared session starts capture immediately using the default video settings. All viewers share that capture. With auto-accept enabled, additional viewers may join up to the configured limit (three by default, one to five supported).
4. Tap **Stop sharing** on the dashboard or capture notification to end the session. A lost uplink, Android revocation or the last viewer leaving ends the share. A new session requires fresh consent.

## Viewing in Skyfall Studio

Run `python -m companion.skyfall_cli studio` on a trusted private network. The development hub accepts unauthenticated device connections on port 8765. Keep it off the public internet. The control page listens on loopback.

Open `http://127.0.0.1:8899`, select the device marked `reverse_ws` and click **Live screen**. Choose **Stop viewing** or press Escape to close only that viewer. Use **Stop sharing** on the phone to close every viewer. The ADB connection supports snapshots, while video uses the reverse uplink.

The built-in viewer uses direct WebRTC with STUN. Networks that block peer-to-peer connections may require a separate client with TURN relay configuration. Android may hide protected content.

## WebRTC Streaming Signaling

Available exclusively over Reverse Uplink:

- Host -> Device: `stream/start` (`sessionId`, `width`, `height`, `maxWidth`, `maxHeight`, `fps`, `waitForOffer`, `iceServers`), `stream/stop`, `webrtc/offer`, `webrtc/answer`, `webrtc/ice`
- Device -> Host: `webrtc/offer`, `webrtc/answer`, `webrtc/ice`, `stream/ready`, `stream/error`, `stream/stopped`
- WebRTC `skyfall-control` DataChannel accepts low-latency `{"type":"tap","x":...,"y":...}`, `{"type":"swipe",...}`, and `{"type":"global","action":...}` messages directly.
