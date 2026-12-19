package dev.skyfall.portal

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.triggers.TriggerEngine

/**
 * Application entry point initializing Skyfall notification channels,
 * configuration state, event bus, and trigger runtime.
 */
class SkyfallApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        ConfigStore.init(this)
        if (BuildConfig.VOICE_ONLY) return
        createNotificationChannels()
        TriggerEngine.init(this)
        DeviceEventBus.registerListener(TriggerEngine.eventListener)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_SERVERS,
                getString(R.string.channel_servers_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Persistent indicator while Skyfall local HTTP/WebSocket servers are active"
            },
            NotificationChannel(
                CHANNEL_REVERSE,
                getString(R.string.channel_reverse_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Maintains outbound reverse WebSocket connection to Skyfall Studio or cloud host"
            },
            NotificationChannel(
                CHANNEL_CAPTURE,
                getString(R.string.channel_capture_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active while MediaProjection screen capture or WebRTC streaming is running"
            },
            NotificationChannel(
                CHANNEL_TRIGGERS,
                getString(R.string.channel_triggers_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifications emitted when Skyfall automation rules fire"
            },
        )
        manager.createNotificationChannels(channels)
    }

    companion object {
        const val CHANNEL_SERVERS = "skyfall_servers"
        const val CHANNEL_REVERSE = "skyfall_reverse"
        const val CHANNEL_CAPTURE = "skyfall_capture"
        const val CHANNEL_TRIGGERS = "skyfall_triggers"

        @Volatile
        lateinit var instance: SkyfallApp
            private set
    }
}
