package dev.skyfall.portal.ui

import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.databinding.ActivitySettingsBinding
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.streaming.KeepAwakeManager
import dev.skyfall.portal.transport.ReverseUplinkService

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConfigStore.init(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        loadValues()
        wireControls()
    }

    private fun loadValues() {
        binding.switchOverlayEnabled.isChecked = ConfigStore.overlayEnabled
        binding.switchOverlayBadges.isChecked = ConfigStore.overlayShowBadges
        binding.switchFilterSmall.isChecked = ConfigStore.overlayFilterSmall

        val offset = ConfigStore.overlayOffsetPx
        binding.seekOverlayOffset.progress = offset + 250
        binding.txtOffsetLabel.text = "Vertical Offset: $offset px"

        binding.switchHttpServer.isChecked = ConfigStore.httpServerEnabled
        binding.editHttpPort.setText(ConfigStore.httpPort.toString())
        binding.switchWsServer.isChecked = ConfigStore.wsServerEnabled
        binding.editWsPort.setText(ConfigStore.wsPort.toString())
        binding.switchNoA11yMode.isChecked = ConfigStore.noAccessibilityMode

        binding.editReverseUrl.setText(ConfigStore.reverseUrl)
        binding.editReverseToken.setText(ConfigStore.reverseToken)
        binding.switchReverseEnabled.isChecked = ConfigStore.reverseEnabled
        binding.switchReconnectAfterRestart.isChecked = ConfigStore.reconnectAfterRestart
        binding.switchKeepAwake.isChecked = ConfigStore.keepScreenAwake
        binding.switchDeviceAudio.isChecked = ConfigStore.deviceAudioEnabled
        binding.switchAutoAcceptScreenShare.isChecked = ConfigStore.autoAcceptScreenShare
        binding.switchAutoAcceptInstall.isChecked = ConfigStore.autoAcceptInstall

        binding.switchEventNotifications.isChecked = ConfigStore.isEventEnabled(DeviceEventType.NOTIFICATION_POSTED)
        binding.switchEventApps.isChecked = ConfigStore.isEventEnabled(DeviceEventType.APP_ENTERED)
        binding.switchEventBattery.isChecked = ConfigStore.isEventEnabled(DeviceEventType.BATTERY_LEVEL_CHANGED)
        binding.switchSmsGateway.isChecked = ConfigStore.smsGatewayEnabled
        binding.switchLocationSharing.isChecked = ConfigStore.locationSharingEnabled
    }

    private fun wireControls() {
        binding.seekOverlayOffset.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val offset = progress - 250
                binding.txtOffsetLabel.text = "Vertical Offset: $offset px"
                if (fromUser) {
                    ConfigStore.overlayOffsetPx = offset
                    StateHub.refreshOverlay(this@SettingsActivity)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.btnSaveSettings.setOnClickListener {
            applyAndSave()
        }

        binding.btnResetDefaults.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Skyfall Settings")
                .setMessage("Restore default server ports, disable reverse uplink, and reset capability flags?")
                .setPositiveButton("Reset") { _, _ ->
                    ConfigStore.resetToDefaults()
                    ReverseUplinkService.stop(this)
                    KeepAwakeManager.release()
                    ServerLifecycleManager.syncLocalServers(this)
                    loadValues()
                    Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun applyAndSave() {
        ConfigStore.overlayEnabled = binding.switchOverlayEnabled.isChecked
        ConfigStore.overlayShowBadges = binding.switchOverlayBadges.isChecked
        ConfigStore.overlayFilterSmall = binding.switchFilterSmall.isChecked

        ConfigStore.httpServerEnabled = binding.switchHttpServer.isChecked
        ConfigStore.httpPort = binding.editHttpPort.text.toString().toIntOrNull() ?: ConfigStore.DEFAULT_HTTP_PORT
        ConfigStore.wsServerEnabled = binding.switchWsServer.isChecked
        ConfigStore.wsPort = binding.editWsPort.text.toString().toIntOrNull() ?: ConfigStore.DEFAULT_WS_PORT
        ConfigStore.noAccessibilityMode = binding.switchNoA11yMode.isChecked

        ConfigStore.reverseUrl = binding.editReverseUrl.text.toString()
        ConfigStore.reverseToken = binding.editReverseToken.text.toString()
        ConfigStore.reverseEnabled = binding.switchReverseEnabled.isChecked
        ConfigStore.reconnectAfterRestart = binding.switchReconnectAfterRestart.isChecked && ConfigStore.hasReverseCredentials()
        ConfigStore.deviceAudioEnabled = binding.switchDeviceAudio.isChecked
        ConfigStore.autoAcceptScreenShare = binding.switchAutoAcceptScreenShare.isChecked
        ConfigStore.autoAcceptInstall = binding.switchAutoAcceptInstall.isChecked

        val notifOn = binding.switchEventNotifications.isChecked
        ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION, notifOn)
        ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION_POSTED, notifOn)
        ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION_REMOVED, notifOn)

        val appsOn = binding.switchEventApps.isChecked
        ConfigStore.setEventEnabled(DeviceEventType.APP_ENTERED, appsOn)
        ConfigStore.setEventEnabled(DeviceEventType.APP_EXITED, appsOn)

        val battOn = binding.switchEventBattery.isChecked
        ConfigStore.setEventEnabled(DeviceEventType.BATTERY_LEVEL_CHANGED, battOn)
        ConfigStore.setEventEnabled(DeviceEventType.BATTERY_LOW, battOn)
        ConfigStore.setEventEnabled(DeviceEventType.BATTERY_OKAY, battOn)
        ConfigStore.setEventEnabled(DeviceEventType.POWER_CONNECTED, battOn)
        ConfigStore.setEventEnabled(DeviceEventType.POWER_DISCONNECTED, battOn)

        ConfigStore.smsGatewayEnabled = binding.switchSmsGateway.isChecked
        ConfigStore.locationSharingEnabled = binding.switchLocationSharing.isChecked

        KeepAwakeManager.setEnabled(this, binding.switchKeepAwake.isChecked)
        ServerLifecycleManager.syncLocalServers(this)
        StateHub.refreshOverlay(this)

        if (ConfigStore.reverseEnabled) {
            ReverseUplinkService.start(this)
        } else {
            ReverseUplinkService.stop(this)
        }

        Toast.makeText(this, "Settings applied", Toast.LENGTH_SHORT).show()
        finish()
    }
}
