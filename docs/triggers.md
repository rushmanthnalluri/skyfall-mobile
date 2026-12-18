# Triggers & Live Event Stream

Skyfall evaluates local automation rules against live device events and scheduled alarms. All `triggers/*` methods are headless-safe and exposed over WebSocket JSON-RPC, Reverse Uplink, HTTP POST, and ADB ContentProvider.

## Event privacy

Grant **Notification access** to Skyfall to receive posts, updates and removals. Notification text can contain private messages. Only connect trusted clients.

Open **Settings → Event Stream & Safety Gates** and apply your choices. Each of the 15 event types has a separate switch. These choices affect local WebSocket clients, the reverse connection and local event triggers. They do not change which notifications appear on the phone.

- **Notifications posted or updated** controls `NOTIFICATION_POSTED`, including the package, title and text.
- **Notifications removed** controls `NOTIFICATION_REMOVED`, including the package, ID and notification key.
- **Legacy notification copies** emits `NOTIFICATION` only for enabled notification events. Turn it off for clients that already handle both event types to avoid duplicates.

Local WebSocket clients receive raw events by default. Select `eventFormat=rpc` for the same `events/device` envelope used by the reverse connection.

## Supported Event Types

- Notifications: `NOTIFICATION`, `NOTIFICATION_POSTED`, `NOTIFICATION_REMOVED`
- App lifecycle: `APP_ENTERED`, `APP_EXITED`
- Battery & Power: `BATTERY_LOW`, `BATTERY_OKAY`, `BATTERY_LEVEL_CHANGED`, `POWER_CONNECTED`, `POWER_DISCONNECTED`
- Device & Network: `USER_PRESENT`, `NETWORK_CONNECTED`, `NETWORK_TYPE_CHANGED`
- Messaging: `SMS_RECEIVED`, `SMS_SEND_STATE_CHANGED`

## Trigger Sources

Event-driven: `NOTIFICATION_POSTED`, `NOTIFICATION_REMOVED`, `APP_ENTERED`, `APP_EXITED`, `BATTERY_LOW`, `BATTERY_OKAY`, `BATTERY_LEVEL_CHANGED`, `POWER_CONNECTED`, `POWER_DISCONNECTED`, `USER_PRESENT`, `NETWORK_CONNECTED`, `NETWORK_TYPE_CHANGED`, `SMS_RECEIVED`.

Time-driven: `TIME_DELAY`, `TIME_ABSOLUTE`, `TIME_DAILY`, `TIME_WEEKLY`.

## RPC Methods

- `triggers/catalog`
- `triggers/status`
- `triggers/rules/list`, `triggers/rules/get`, `triggers/rules/save`, `triggers/rules/delete`, `triggers/rules/setEnabled`, `triggers/rules/test`
- `triggers/runs/list`, `triggers/runs/delete`, `triggers/runs/clear`
