package br.com.androidantifurto;

import android.content.Context;
import android.location.Location;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class AlertQueue {
    private static final String ALIAS = "pin_alert_queue_v1";
    private static final int IV_LENGTH = 12;
    private static final long EVIDENCE_WINDOW_MS = 45_000;
    private static final Object LOCK = new Object();
    private final File directory;

    AlertQueue(Context context) {
        directory = new File(context.getNoBackupFilesDir(), "pin_alerts");
    }

    String add(String chat, boolean photo, boolean location, boolean remote) throws Exception {
        synchronized (LOCK) {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException();
            String id = System.currentTimeMillis() + "-" + UUID.randomUUID();
            write(id, new JSONObject().put("chat", chat).put("time", System.currentTimeMillis())
                    .put("photoPending", photo).put("locationPending", location).put("remote", remote));
            return id;
        }
    }

    List<String> ids() {
        synchronized (LOCK) {
            String[] filenames = directory.list((dir, name) ->
                    name.matches("[0-9]+-[0-9a-f-]{36}(\\.bak)?"));
            if (filenames == null) return List.of();
            return Arrays.stream(filenames).map(name -> name.split("\\.", 2)[0])
                    .distinct().sorted().collect(Collectors.toList());
        }
    }

    JSONObject get(String id) throws Exception {
        synchronized (LOCK) {
            AtomicFile file = file(id);
            byte[] bytes;
            try {
                bytes = file.readFully();
            } catch (FileNotFoundException ignored) {
                return null;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, bytes, 0, IV_LENGTH));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return new JSONObject(new String(cipher.doFinal(bytes, IV_LENGTH, bytes.length - IV_LENGTH),
                    StandardCharsets.UTF_8));
        }
    }

    static boolean evidenceExpired(JSONObject alert) {
        long age = System.currentTimeMillis() - alert.optLong("time");
        return age >= EVIDENCE_WINDOW_MS || age < 0;
    }

    void awaitEvidence(String id, long deadline) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            long remaining = deadline - SystemClock.elapsedRealtime();
            while (alert != null && !evidenceExpired(alert)
                    && (alert.optBoolean("photoPending") || alert.optBoolean("locationPending"))
                    && remaining > 0) {
                LOCK.wait(remaining);
                alert = get(id);
                remaining = deadline - SystemClock.elapsedRealtime();
            }
        }
    }

    boolean photo(String id, byte[] jpeg) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null || !alert.optBoolean("photoPending")) return false;
            alert.put("photoPending", false);
            boolean saved = jpeg != null && !evidenceExpired(alert);
            if (saved) {
                alert.put("photo", Base64.encodeToString(jpeg, Base64.NO_WRAP));
            }
            write(id, alert);
            return saved;
        }
    }

    boolean location(String id, Location position, boolean lastKnown) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null || !alert.optBoolean("locationPending")) return false;
            alert.put("locationPending", false);
            boolean saved = position != null && !evidenceExpired(alert)
                    && Math.abs(position.getTime() - alert.optLong("time"))
                    <= (lastKnown ? 120_000 : EVIDENCE_WINDOW_MS);
            if (saved) {
                alert.put("latitude", position.getLatitude()).put("longitude", position.getLongitude())
                        .put("accuracy", position.getAccuracy());
                if (lastKnown) alert.put("lastKnownTime", position.getTime());
            }
            write(id, alert);
            return saved;
        }
    }

    void delivered(String id, String part) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null) return;
            switch (part) {
                case "photo" -> alert.remove("photo");
                case "location" -> {
                    alert.remove("latitude");
                    alert.remove("longitude");
                    alert.remove("accuracy");
                    alert.remove("lastKnownTime");
                    alert.remove("locationMessageId");
                }
            }
            write(id, alert);
        }
    }

    void labelLastKnownLocation(String id, long messageId) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null || !alert.has("lastKnownTime")) return;
            write(id, alert.put("locationMessageId", messageId));
        }
    }

    void deliveredText(String id, long messageId) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null) return;
            alert.put("textSent", true).put("messageId", messageId);
            write(id, alert);
        }
    }

    boolean finish(String id) throws Exception {
        synchronized (LOCK) {
            JSONObject alert = get(id);
            if (alert == null) return true;
            if (!alert.optBoolean("textSent") || alert.has("photo") || alert.has("latitude")
                    || ((alert.optBoolean("photoPending") || alert.optBoolean("locationPending"))
                    && !evidenceExpired(alert))) return false;
            file(id).delete();
            return true;
        }
    }

    private AtomicFile file(String id) {
        return new AtomicFile(new File(directory, id));
    }

    private void write(String id, JSONObject alert) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        byte[] payload = cipher.doFinal(alert.toString().getBytes(StandardCharsets.UTF_8));
        AtomicFile file = file(id);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(cipher.getIV());
            stream.write(payload);
            file.finishWrite(stream);
            LOCK.notifyAll();
        } catch (Exception failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key != null) return key;
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
