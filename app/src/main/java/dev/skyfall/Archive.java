package dev.skyfall;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** One private atomic journal. Newest first, bounded even if the user never cleans up. */
final class Archive {
    private static final int LIMIT = 20;
    private final AtomicFile file;

    Archive(Context context) {
        file = new AtomicFile(new File(context.getFilesDir(), "captures.json"));
    }

    JSONArray read() throws IOException, JSONException {
        if (!file.getBaseFile().exists()) return new JSONArray();
        return new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
    }

    void update(JSONObject insert, String removeId) throws IOException, JSONException {
        synchronized (Archive.class) {
            JSONArray next = merge(read(), insert, removeId);
            FileOutputStream out = file.startWrite();
            try {
                out.write(next.toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(out);
            } catch (IOException e) {
                file.failWrite(out);
                throw e;
            }
        }
    }

    static JSONArray merge(JSONArray old, JSONObject insert, String removeId) throws JSONException {
        JSONArray next = new JSONArray();
        if (insert != null) next.put(insert);
        for (int i = 0; i < old.length() && next.length() < LIMIT; i++) {
            JSONObject item = old.getJSONObject(i);
            if (!item.getString("id").equals(removeId)) next.put(item);
        }
        return next;
    }
}
