package dev.skyfall.portal.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import dev.skyfall.portal.BuildConfig;
import java.net.URI;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public record Profile(int provider, String model, String endpoint, String key, int steps, boolean vision) {
    static final String[] NAMES = {"Commands without an AI provider","OpenAI","Gemini","Compatible / Studio"};
    static final String[] MODELS = {"","gpt-4.1-mini","gemini-2.5-flash",""};
    private static final String ALIAS = "skyfall.provider.v1";
    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("voice",Context.MODE_PRIVATE);
    }

    static Profile load(Context c) throws Exception {
        if (BuildConfig.VOICE_ONLY) return new Profile(0, "", "", "", 8, false);
        SharedPreferences p = prefs(c);
        String secret = p.getString("key","");
        return new Profile(p.getInt("provider",0),p.getString("model",""),p.getString("endpoint",""),
            secret.isEmpty() ? "" : decrypt(secret),p.getInt("steps",8),p.getBoolean("vision",false));
    }
    void save(Context c) throws Exception {
        if (BuildConfig.VOICE_ONLY && (provider != 0 || !key.isEmpty() || vision)) {
            throw new IllegalArgumentException("AI tasks are not available in this edition.");
        }
        if (steps<1 || steps>25) throw new IllegalArgumentException("Use 1 to 25 steps.");
        if (provider!=0) {
            if (!model.matches("[a-zA-Z0-9._:/-]{1,150}")) throw new IllegalArgumentException("Enter a model ID.");
            if (provider!=3 && key.isEmpty()) throw new IllegalArgumentException("Enter your provider API key.");
            if (provider==2 && !model.matches("[a-zA-Z0-9._-]+")) throw new IllegalArgumentException("Enter a Gemini model name.");
            if (provider==3) requireEndpoint(endpoint);
        }
        prefs(c).edit().putInt("provider",provider).putString("model",model).putString("endpoint",endpoint)
            .putString("key",key.isEmpty()?"":encrypt(key)).putInt("steps",steps)
            .putBoolean("vision",vision && provider!=0).putBoolean("configured",true).apply();
    }
    static void requireEndpoint(String value) {
        try {
            URI uri = new URI(value);
            if (uri.getHost()!=null && uri.getUserInfo()==null && uri.getFragment()==null && uri.getQuery()==null &&
                ("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme()) &&
                ("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()))))) return;
        } catch (Exception ignored) {}
        throw new IllegalArgumentException("Use a full HTTPS chat endpoint or HTTP on localhost, without credentials or query parameters.");
    }
    private static SecretKey secret() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS,null);
        KeyGenerator generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    private static String encrypt(String raw) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,secret());
        return Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+
            Base64.encodeToString(cipher.doFinal(raw.getBytes("UTF-8")),Base64.NO_WRAP);
    }
    private static String decrypt(String stored) throws Exception {
        String[] parts=stored.split("\\.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,secret(),new GCMParameterSpec(128,Base64.decode(parts[0],0)));
        return new String(cipher.doFinal(Base64.decode(parts[1],0)),"UTF-8");
    }
}
