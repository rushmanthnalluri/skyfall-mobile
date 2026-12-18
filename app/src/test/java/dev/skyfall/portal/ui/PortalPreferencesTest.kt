package dev.skyfall.portal.ui

import android.content.Context
import android.view.View
import android.widget.CompoundButton
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.chip.ChipGroup
import dev.skyfall.portal.R
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.model.NodeCategory
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortalPreferencesTest {
    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ConfigStore.initForTesting(context.getSharedPreferences("settings_test", 0))
        ConfigStore.resetToDefaults()
    }

    @Test fun overlayAndEventChoicesSurviveReopening() {
        assertFalse(ConfigStore.autoAcceptInstall)
        assertFalse(ConfigStore.autoAcceptScreenShare)
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val roles = activity.findViewById<ChipGroup>(R.id.hudCategories)
        assertEquals(5, roles.childCount)
        roles.findViewWithTag<CompoundButton>("SCROLLABLE").performClick()
        val toggles = activity.findViewById<LinearLayout>(R.id.eventSwitches)
        assertEquals(15, toggles.childCount)
        toggles.findViewWithTag<CompoundButton>("NOTIFICATION_REMOVED").performClick()
        toggles.findViewWithTag<CompoundButton>("BATTERY_LOW").performClick()
        activity.findViewById<View>(R.id.btnSaveSettings).performClick()
        assertEquals(setOf(NodeCategory.SCROLLABLE), ConfigStore.hiddenHudRoles)
        assertTrue(ConfigStore.isEventEnabled(DeviceEventType.NOTIFICATION_POSTED))
        assertFalse(ConfigStore.isEventEnabled(DeviceEventType.NOTIFICATION_REMOVED))
        assertTrue(ConfigStore.isEventEnabled(DeviceEventType.POWER_CONNECTED))
        assertFalse(ConfigStore.isEventEnabled(DeviceEventType.BATTERY_LOW))
        val next = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertFalse(next.findViewById<ChipGroup>(R.id.hudCategories)
            .findViewWithTag<CompoundButton>("SCROLLABLE").isChecked)
        assertFalse(next.findViewById<LinearLayout>(R.id.eventSwitches)
            .findViewWithTag<CompoundButton>("NOTIFICATION_REMOVED").isChecked)
        next.finish()
    }
}
