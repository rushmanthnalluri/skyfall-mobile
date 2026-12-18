package dev.skyfall.portal.events

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject

/**
 * Listens for device notification lifecycle events and publishes structured payloads to DeviceEventBus.
 */
class SkyfallNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val extras = sbn.notification?.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val payload = JSONObject().apply {
            put("package", sbn.packageName.orEmpty())
            put("title", title)
            put("text", text)
            put("id", sbn.id)
            put("tag", sbn.tag.orEmpty())
            put("is_ongoing", sbn.isOngoing)
            put("post_time", sbn.postTime)
            put("key", sbn.key.orEmpty())
        }
        val ts = System.currentTimeMillis()
        DeviceEventBus.publish(DeviceEvent(DeviceEventType.NOTIFICATION_POSTED, ts, payload))
        DeviceEventBus.publish(DeviceEvent(DeviceEventType.NOTIFICATION, ts, JSONObject(payload.toString())))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val payload = JSONObject().apply {
            put("package", sbn.packageName.orEmpty())
            put("id", sbn.id)
            put("key", sbn.key.orEmpty())
            put("removed", true)
        }
        val ts = System.currentTimeMillis()
        DeviceEventBus.publish(DeviceEvent(DeviceEventType.NOTIFICATION_REMOVED, ts, payload))
        DeviceEventBus.publish(DeviceEvent(DeviceEventType.NOTIFICATION, ts, JSONObject(payload.toString())))
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
