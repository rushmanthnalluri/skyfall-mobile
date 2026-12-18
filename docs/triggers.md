# Triggers & Live Event Stream

Skyfall evaluates local automation rules against live device events and scheduled alarms. All `triggers/*` methods are headless-safe and exposed over WebSocket JSON-RPC, Reverse Uplink, HTTP POST, and ADB ContentProvider.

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
