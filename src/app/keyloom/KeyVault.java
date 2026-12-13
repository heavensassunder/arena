package app.keyloom;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Only ciphertext and non-secret settings go to preferences. */
final class KeyVault {
    static final int SLOT_COUNT = 3;
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String ALIAS = "app.keyloom.keys.v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private final SharedPreferences prefs;

    KeyVault(Context context) {
        prefs = context.getSharedPreferences("gemini", Context.MODE_PRIVATE);
    }

    int active() { return prefs.getInt("slot", 0); }
    boolean has(int slot) { return prefs.contains("secret" + slot); }
    String model() { return prefs.getString("model", GeminiClient.DEFAULT_MODEL); }

    void forget(int slot) {
        prefs.edit().remove("secret" + slot).apply();
    }

    void save(int slot, String key, String model) throws GeneralSecurityException, IOException {
        SharedPreferences.Editor edit = prefs.edit();
        if (!key.isEmpty()) {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey());
            cipher.updateAAD(new byte[] {(byte) slot});
            byte[] encrypted = cipher.doFinal(key.getBytes(StandardCharsets.UTF_8));
            String payload = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(encrypted, Base64.NO_WRAP);
            edit.putString("secret" + slot, payload);
        }
        edit.putInt("slot", slot).putString("model", model).apply();
    }

    String unlock(int slot) throws GeneralSecurityException, IOException {
        String[] parts = prefs.getString("secret" + slot, "").split(":", 2);
        if (parts.length != 2) throw new GeneralSecurityException();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), new GCMParameterSpec(128, iv));
        cipher.updateAAD(new byte[] {(byte) slot});
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    private static SecretKey masterKey() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }
}
