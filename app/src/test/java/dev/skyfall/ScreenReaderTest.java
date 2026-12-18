package dev.skyfall;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
public class ScreenReaderTest {
    private AccessibilityNodeInfo control() {
        AccessibilityNodeInfo n = AccessibilityNodeInfo.obtain();
        n.setPackageName("dev.example");
        n.setViewIdResourceName("dev.example:id/privateKey");
        n.setVisibleToUser(true);
        n.setEnabled(true);
        n.setClickable(true);
        n.setBoundsInScreen(new Rect(-10, 40, 120, 140));
        return n;
    }

    @Test public void snapshotClipsConvertsAndRedacts() throws Exception {
        AccessibilityNodeInfo n = control();
        n.setContentDescription("privateName");
        n.setText("privateValue");
        JSONObject snapshot = new ScreenReader(800, 1600, 2).snapshot(n);
        JSONObject result = snapshot.getJSONArray("nodes").getJSONObject(0);
        assertEquals(60, result.getInt("w"));
        assertEquals(50, result.getInt("h"));
        assertEquals(20, result.getInt("y"));
        assertTrue(result.getBoolean("named"));
        assertFalse(snapshot.toString().contains("private"));
    }

    @Test public void enteredValuesDoNotCountAsLabels() throws Exception {
        AccessibilityNodeInfo n = control();
        n.setEditable(true);
        n.setText("privateValue");
        JSONObject snapshot = new ScreenReader(800, 1600, 2).snapshot(n);
        JSONObject result = snapshot.getJSONArray("nodes").getJSONObject(0);
        assertEquals("Input", result.getString("role"));
        assertFalse(result.getBoolean("named"));
        assertFalse(snapshot.toString().contains("private"));
    }

    @Test public void invisibleControlsAreExcluded() throws Exception {
        AccessibilityNodeInfo n = control();
        n.setVisibleToUser(false);
        assertEquals(0, new ScreenReader(800, 1600, 2).snapshot(n).getJSONArray("nodes").length());
    }
}
