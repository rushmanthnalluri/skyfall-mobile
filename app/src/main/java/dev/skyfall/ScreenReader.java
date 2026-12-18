package dev.skyfall;

import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.UUID;

/** Raw strings from the accessibility tree stay on the stack during traversal. */
final class ScreenReader {
    private static final int MAX_VISITS = 1500, MAX_DEPTH = 48, MAX_CONTROLS = 250;
    private final JSONArray nodes = new JSONArray();
    private final float density;
    private final Rect screen;
    private final long deadline = android.os.SystemClock.uptimeMillis() + 1200;
    private int visits;
    private boolean limited;

    ScreenReader(int width, int height, float density) {
        this.density = density;
        screen = new Rect(0, 0, width, height);
    }

    JSONObject snapshot(AccessibilityNodeInfo root) throws JSONException {
        walk(root, "0", 0);
        return new JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("app", String.valueOf(root.getPackageName()))
            .put("time", System.currentTimeMillis())
            .put("width", dp(screen.width())).put("height", dp(screen.height()))
            .put("nodes", nodes).put("partial", limited);
    }

    private int dp(int px) { return Math.round(px / density); }

    // Let a static descendant name its containing button, but don't leak a
    // nested button's name into an independently actionable parent.
    private boolean walk(AccessibilityNodeInfo n, String path, int depth) throws JSONException {
        visits++;
        if (!n.isVisibleToUser()) return false;
        boolean control = n.isEnabled() && (n.isClickable() || n.isLongClickable()
            || n.isCheckable() || n.isEditable() || n.isScrollable());
        boolean named = !TextUtils.isEmpty(n.getContentDescription())
            || !TextUtils.isEmpty(n.getHintText())
            || (!n.isPassword() && !n.isEditable() && !TextUtils.isEmpty(n.getText()));
        int children = n.getChildCount();
        for (int i = 0; i < children; i++) {
            if (android.os.SystemClock.uptimeMillis() >= deadline || visits >= MAX_VISITS || depth >= MAX_DEPTH || i >= MAX_VISITS) {
                limited = true;
                break;
            }
            AccessibilityNodeInfo child = n.getChild(i);
            if (child == null) continue;
            try {
                named |= walk(child, path + "." + i, depth + 1);
            } finally {
                child.recycle();
            }
        }
        if (!control) return named;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        if (!b.intersect(screen)) return false;
        if (nodes.length() >= MAX_CONTROLS) {
            limited = true;
            return false;
        }
        String resource = n.getViewIdResourceName();
        boolean scrollOnly = n.isScrollable() && !n.isClickable() && !n.isCheckable()
            && !n.isLongClickable() && !n.isEditable();
        String role = n.isEditable() ? "Input" : n.isCheckable() ? "Toggle"
            : scrollOnly ? "Scroll area" : "Button";
        nodes.put(new JSONObject()
            .put("key", resource == null ? "p" + path : "r" + Integer.toHexString(resource.hashCode()))
            .put("role", role).put("named", named)
            .put("x", dp(b.left)).put("y", dp(b.top))
            .put("w", Math.max(1, dp(b.width()))).put("h", Math.max(1, dp(b.height()))));
        return false;
    }
}
