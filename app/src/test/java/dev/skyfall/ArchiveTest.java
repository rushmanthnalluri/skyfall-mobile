package dev.skyfall;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ArchiveTest {
    @Test public void evictionKeepsNewestTwenty() throws Exception {
        JSONArray data = new JSONArray();
        for (int i = 0; i < 22; i++) {
            data = Archive.merge(data, new JSONObject().put("id", String.valueOf(i)), null);
        }
        assertEquals(20, data.length());
        assertEquals("21", data.getJSONObject(0).getString("id"));
        assertEquals("2", data.getJSONObject(19).getString("id"));
    }

    @Test public void deletionIsIdempotentAndPreservesOthers() throws Exception {
        JSONArray data = new JSONArray("[{\"id\":\"a\"},{\"id\":\"b\"}]");
        for (int i = 0; i < 2; i++) data = Archive.merge(data, null, "a");
        assertEquals(1, data.length());
        assertEquals("b", data.getJSONObject(0).getString("id"));
    }
}
