package dev.skyfall.portal.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.switchmaterial.SwitchMaterial
import dev.skyfall.portal.R
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.databinding.ActivitySettingsBinding
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.overlay.colorForCategory
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.streaming.KeepAwakeManager
import dev.skyfall.portal.transport.ReverseUplinkService

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val roles = mutableMapOf<NodeCategory, Chip>()
    private val roleLabels = mapOf(
        NodeCategory.CLICKABLE to R.string.hud_clickable,
        NodeCategory.CHECKABLE to R.string.hud_checkable,
        NodeCategory.EDITABLE to R.string.hud_editable,
        NodeCategory.SCROLLABLE to R.string.hud_scrollable,
        NodeCategory.FOCUSABLE to R.string.hud_focusable,
    )
    private val eventSwitches = mutableMapOf<DeviceEventType, SwitchMaterial>()
    private val eventLabels = mapOf(
        DeviceEventType.NOTIFICATION_POSTED to R.string.event_notification_posted,
        DeviceEventType.NOTIFICATION_REMOVED to R.string.event_notification_removed,
        DeviceEventType.NOTIFICATION to R.string.event_notification,
        DeviceEventType.APP_ENTERED to R.string.event_app_entered,
        DeviceEventType.APP_EXITED to R.string.event_app_exited,
        DeviceEventType.BATTERY_LEVEL_CHANGED to R.string.event_battery_level_changed,
        DeviceEventType.BATTERY_LOW to R.string.event_battery_low,
        DeviceEventType.BATTERY_OKAY to R.string.event_battery_okay,
        DeviceEventType.POWER_CONNECTED to R.string.event_power_connected,
        DeviceEventType.POWER_DISCONNECTED to R.string.event_power_disconnected,
        DeviceEventType.USER_PRESENT to R.string.event_user_present,
        DeviceEventType.NETWORK_CONNECTED to R.string.event_network_connected,
        DeviceEventType.NETWORK_TYPE_CHANGED to R.string.event_network_type_changed,
        DeviceEventType.SMS_RECEIVED to R.string.event_sms_received,
        DeviceEventType.SMS_SEND_STATE_CHANGED to R.string.event_sms_send_state_changed,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConfigStore.init(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        val hidden = ConfigStore.hiddenHudRoles
        for ((role, label) in roleLabels) {
            val chip = Chip(this).apply {
                tag = role.name
                setText(label)
                isCheckable = true
                chipIcon = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorForCategory(role))
                }
                chipIconSize = 14f * resources.displayMetrics.density
                isChipIconVisible = true
                isChecked = savedInstanceState?.getBoolean(role.name, role !in hidden) ?: (role !in hidden)
            }
            binding.hudCategories.addView(chip)
            roles[role] = chip
        }
        for ((event, label) in eventLabels) {
            val toggle = SwitchMaterial(this).apply {
                tag = event.name
                setText(label)
                setTextColor(getColor(R.color.skyfall_text_primary))
                isChecked = savedInstanceState?.getBoolean(event.name, ConfigStore.isEventEnabled(event))
                    ?: ConfigStore.isEventEnabled(event)
            }
            binding.eventSwitches.addView(toggle)
            eventSwitches[event] = toggle
        }
        loadValues()
        wireControls()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        roles.forEach { (role, chip) -> outState.putBoolean(role.name, chip.isChecked) }
        eventSwitches.forEach { (event, toggle) -> outState.putBoolean(event.name, toggle.isChecked) }
        super.onSaveInstanceState(outState)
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
                    roles.values.forEach { it.isChecked = true }
                    eventSwitches.forEach { (event, toggle) -> toggle.isChecked = ConfigStore.isEventEnabled(event) }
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
        ConfigStore.hiddenHudRoles = roles.filterValues { !it.isChecked }.keys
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

        ConfigStore.setEventPreferences(eventSwitches.mapValues { it.value.isChecked })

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
