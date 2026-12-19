package dev.skyfall.portal.service

import android.content.Context
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.transport.LocalHttpServer
import dev.skyfall.portal.transport.LocalWebSocketServer

/**
 * Coordinates lifecycle ownership of LocalHttpServer and LocalWebSocketServer across
 * AccessibilityService mode and explicit No-Accessibility daemon mode.
 */
object ServerLifecycleManager {

    private var httpServer: LocalHttpServer? = null
    private var wsServer: LocalWebSocketServer? = null

    @Synchronized
    fun syncLocalServers(context: Context) {
        if (BuildConfig.VOICE_ONLY) return
        val shouldHostServers = StateHub.isAccessibilityReady() || ConfigStore.noAccessibilityMode

        if (ConfigStore.noAccessibilityMode && !StateHub.isAccessibilityReady() &&
            (ConfigStore.httpServerEnabled || ConfigStore.wsServerEnabled)
        ) {
            PortalDaemonService.start(context)
        } else if (!ConfigStore.noAccessibilityMode) {
            PortalDaemonService.stop(context)
        }

        if (!shouldHostServers) {
            stopHttp()
            stopWs()
            return
        }

        if (ConfigStore.httpServerEnabled) {
            val port = ConfigStore.httpPort
            if (httpServer == null || httpServer?.port != port || httpServer?.isRunning() != true) {
                stopHttp()
                runCatching {
                    LocalHttpServer(context.applicationContext, port).also {
                        it.start()
                        httpServer = it
                    }
                }
            }
        } else {
            stopHttp()
        }

        if (ConfigStore.wsServerEnabled) {
            val port = ConfigStore.wsPort
            if (wsServer == null || wsServer?.port != port) {
                stopWs()
                runCatching {
                    LocalWebSocketServer(context.applicationContext, port).also {
                        it.start()
                        wsServer = it
                    }
                }
            }
        } else {
            stopWs()
        }
    }

    @Synchronized
    fun stopAll() {
        stopHttp()
        stopWs()
    }

    fun isHttpRunning(): Boolean = httpServer?.isRunning() == true
    fun isWsRunning(): Boolean = wsServer != null

    private fun stopHttp() {
        runCatching { httpServer?.stop() }
        httpServer = null
    }

    private fun stopWs() {
        runCatching { wsServer?.stop(500) }
        wsServer = null
    }
}
