package dev.skyfall;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import org.json.JSONArray;
import java.lang.ref.WeakReference;
import org.json.JSONObject;

public final class InspectorService extends AccessibilityService {
    // Main-thread only. Enabling the service does not arm the inspector.
    private static WeakReference<InspectorService> instance = new WeakReference<>(null);
    static InspectorService connected() { return instance.get(); }
    private final Handler timer = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private LinearLayout toolbar;
    private View outlines;
    private Button action;
    private final Runnable timeout = this::stop;

    @Override protected void onServiceConnected() {
        instance = new WeakReference<>(this);
        windows = getSystemService(WindowManager.class);
    }

    private WindowManager.LayoutParams params(int size) {
        return new WindowManager.LayoutParams(size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
    }

    void arm() {
        stop();
        toolbar = new LinearLayout(this);
        GradientDrawable backdrop = new GradientDrawable();
        backdrop.setColor(0xff241e3c);
        backdrop.setCornerRadius(28);
        toolbar.setBackground(backdrop);
        action = button("Capture", v -> capture());
        WindowManager.LayoutParams pos = params(WindowManager.LayoutParams.WRAP_CONTENT);
        pos.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        button("Move", v -> {
            pos.gravity = (pos.gravity == (Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
            windows.updateViewLayout(toolbar, pos);
        });
        button("Close", v -> stop());
        windows.addView(toolbar, pos);
        timer.postDelayed(timeout, 120000);
    }

    private Button button(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setBackgroundColor(0);
        b.setTextColor(0xffe5ddff);
        b.setOnClickListener(listener);
        toolbar.addView(b);
        return b;
    }

    private void capture() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            message("No accessible screen. Switch apps and retry.");
            return;
        }
        try {
            DisplayMetrics metrics = new DisplayMetrics();
            windows.getDefaultDisplay().getRealMetrics(metrics);
            JSONObject data = new ScreenReader(metrics.widthPixels, metrics.heightPixels,
                metrics.density).snapshot(root);
            JSONArray nodes = data.getJSONArray("nodes");
            if (nodes.length() == 0) {
                message("No visible controls found. Try another screen.");
                return;
            }
            new Archive(this).update(data, null);
            action.setText(R.string.review);
            action.setOnClickListener(v -> {
                stop();
                startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            });
            showBounds(nodes, metrics.density);
        } catch (Exception e) {
            message("Inspection interrupted. Check Skyfall history or try again.");
        } finally {
            root.recycle();
        }
    }

    private void showBounds(JSONArray nodes, float density) {
        outlines = new View(this) {
            private final int[] origin = new int[2];
            private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {

                getLocationOnScreen(origin);
                canvas.translate(-origin[0], -origin[1]);
                canvas.scale(density, density);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(2);
                for (int i = 0; i < nodes.length(); i++) {
                    JSONObject n = nodes.optJSONObject(i);
                    int x = n.optInt("x"), y = n.optInt("y"), w = n.optInt("w"), h = n.optInt("h");
                    if ("Scroll area".equals(n.optString("role"))) continue;
                    pen.setColor(!n.optBoolean("named") ? 0xffff617e
                        : Math.min(w,h) < 48 ? 0xffffb454 : 0xff51dfcc);
                    canvas.drawRoundRect(x, y, x+w, y+h, 4, 4, pen);
                }
            }
        };
        WindowManager.LayoutParams layout = params(WindowManager.LayoutParams.MATCH_PARENT);
        layout.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        windows.addView(outlines, layout);
        timer.postDelayed(this::hideBounds, 8000);
    }

    private void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
    private void hideBounds() {
        if (outlines != null && outlines.isAttachedToWindow()) windows.removeView(outlines);
        outlines = null;
    }
    private void stop() {
        timer.removeCallbacksAndMessages(null);
        hideBounds();
        if (toolbar != null && toolbar.isAttachedToWindow()) windows.removeView(toolbar);
        toolbar = null;
        action = null;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { hideBounds(); }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        hideBounds();
    }
    @Override public void onInterrupt() { stop(); }
    @Override public void onDestroy() {
        stop();
        if (connected() == this) instance.clear();
        super.onDestroy();
    }
}
