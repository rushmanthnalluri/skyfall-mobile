package dev.skyfall;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private WebView view;
    private Archive archive;
    private String template;
    private String pending;

    // Bundled HTML only. Navigation, network, content and file access are blocked.
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        archive = new Archive(this);
        if (state != null) pending = state.getString("pending");
        try (InputStream in = getAssets().open("index.html")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            template = out.toString("UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        view = new WebView(this);
        view.setBackgroundColor(0xff101116);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setBlockNetworkLoads(true);
        view.getSettings().setJavaScriptEnabled(true);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) { refresh(); }
        });
        view.addJavascriptInterface(new Actions(), "Skyfall");
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(view);
        view.loadDataWithBaseURL("https://skyfall.invalid/", template, "text/html", "UTF-8", null);
    }

    private void refresh() {
        try {
            view.evaluateJavascript("window.syncArchive && window.syncArchive("
                + archive.read() + "," + (InspectorService.connected() != null) + ")", null);
        } catch (Exception e) { message("Could not read the capture archive."); }
    }
    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pending", pending);
    }
    @Override protected void onDestroy() {
        view.destroy();
        super.onDestroy();
    }
    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private final class Actions {
        @JavascriptInterface public void begin() {
            runOnUiThread(() -> {
                InspectorService service = InspectorService.connected();
                if (service == null) {
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Allow screen inspection?")
                        .setMessage(getString(R.string.purpose) +
                            "\n\nEnable Skyfall in Accessibility, return here and choose New capture again.")
                        .setPositiveButton("Accessibility settings", (d, which) ->
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                        .setNegativeButton("Cancel", null).show();
                } else {
                    service.arm();
                    moveTaskToBack(true);
                }
            });
        }
        @JavascriptInterface public void deleteCapture(String id) {
            runOnUiThread(() -> {
                try {
                    archive.update(null, id);
                    refresh();
                } catch (Exception e) { message("Could not remove capture."); }
            });
        }
        @JavascriptInterface public void exportReport(String id) {
            runOnUiThread(() -> {
                pending = id;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("text/html")
                    .putExtra(Intent.EXTRA_TITLE, "Skyfall-" + id.substring(0, Math.min(8,id.length())) + ".html"), 1);
            });
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1 || result != RESULT_OK || data == null || pending == null) return;
        try {
            JSONArray items = archive.read();
            String payload = null;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                if (pending.equals(item.getString("id"))) payload = item.toString();
            }
            if ("demo".equals(pending)) payload = "\"demo\"";
            if ("before".equals(pending)) payload = "\"before\"";
            if (payload == null) throw new IOException();
            String report = template.replace("/*CAPTURE*/null", payload.replace("<", "\\u003c"));
            try (OutputStream out = getContentResolver().openOutputStream(data.getData(), "wt")) {
                if (out == null) throw new IOException();
                out.write(report.getBytes(StandardCharsets.UTF_8));
            }
            message("Saved offline report");
        } catch (Exception e) { message("Could not export this capture."); }
        finally { pending = null; }
    }
}
