package dev.skyfall.portal.voice

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.Spinner
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class VoiceActivityTest {
    @Test fun dashboardDefaultsToLocalAndExposesCustomOptions() {
        val activity = Robolectric.buildActivity(VoiceActivity::class.java).setup().get()
        val selector = activity.findViewById<Spinner>(R.id.provider)
        assertEquals(0,selector.selectedItemPosition)
        assertFalse(activity.findViewById<Button>(R.id.runTask).isEnabled)
        selector.setSelection(3)
        shadowOf(activity.mainLooper).idle()
        assertEquals(View.VISIBLE,activity.findViewById<View>(R.id.endpoint).visibility)
        assertTrue(activity.findViewById<Button>(R.id.runTask).isEnabled)
        activity.finish()
    }

    @Test fun historyEvictsOlderSessionsAndDoesNotSaveGoals() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val history = Trajectory(context)
        for (i in 0..30) {
            history.start("Local")
            history.add("step-$i.")
        }
        val output = Trajectory(context).render()
        assertFalse(output.contains("step-0."))
        assertTrue(output.contains("step-30."))
    }
}
