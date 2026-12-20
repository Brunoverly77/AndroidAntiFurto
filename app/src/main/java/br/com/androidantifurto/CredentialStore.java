package br.com.androidantifurto;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class CredentialStore {
    private static final String ALIAS = "telegram_credentials_v1";
    private final SharedPreferences preferences;

    CredentialStore(Context context) {
        preferences = context.getSharedPreferences("telegram", Context.MODE_PRIVATE);
    }

    boolean configured() {
        return preferences.contains("ciphertext");
    }

    private KeyStore keyStore() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    void save(TelegramConfig config) throws Exception {
        KeyStore store = keyStore();
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] encrypted = cipher.doFinal((config.token() + "\n" + config.chat())
                .getBytes(StandardCharsets.UTF_8));
        if (!preferences.edit()
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit()) {
            throw new IllegalStateException();
        }
    }

    TelegramConfig load() throws Exception {
        SecretKey key = (SecretKey) keyStore().getKey(ALIAS, null);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128,
                Base64.decode(preferences.getString("iv", ""), Base64.NO_WRAP)));
        byte[] plaintext = cipher.doFinal(
                Base64.decode(preferences.getString("ciphertext", ""), Base64.NO_WRAP));
        String[] fields = new String(plaintext, StandardCharsets.UTF_8).split("\n", -1);
        if (fields.length != 2 || !TelegramConfig.valid(fields[0], fields[1])) {
            throw new IllegalStateException();
        }
        return new TelegramConfig(fields[0], fields[1]);
    }

    void clear() throws Exception {
        if (!preferences.edit().clear().commit()) {
            throw new IllegalStateException();
        }
        keyStore().deleteEntry(ALIAS);
    }
}