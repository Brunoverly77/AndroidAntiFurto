package br.com.androidantifurto;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.location.Location;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.EnumSet;

final class TestResults {
    enum Part { MESSAGE, PHOTO, LOCATION }
    enum State { NONE, RUNNING, SUCCESS, FAILURE }
    record Result(State state, String detail) {}

    private static final EnumSet<Part> running = EnumSet.noneOf(Part.class);
    private static Bitmap photoPreview;
    private static Location locationPreview;
    private final SharedPreferences store;

    TestResults(Context context) {
        store = context.getSharedPreferences("test_results", Context.MODE_PRIVATE);
    }

    void listen(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        store.registerOnSharedPreferenceChangeListener(listener);
    }

    void unlisten(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        store.unregisterOnSharedPreferenceChangeListener(listener);
    }

    boolean isRunning(Part part) {
        return running.contains(part);
    }

    void begin(Part part, String detail) {
        running.add(part);
        save(part, State.RUNNING, detail);
    }

    void beginPhoto() {
        photoPreview = null;
        begin(Part.PHOTO, "Capturando foto frontal…");
    }

    void showCapturedPhoto(byte[] jpeg) {
        try {
            photoPreview = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg)));
        } catch (IOException ignored) {
            photoPreview = null;
        }
        begin(Part.PHOTO, "Foto capturada. Enviando ao Telegram…");
    }

    Bitmap photoPreview() {
        return photoPreview;
    }

    void beginLocation() {
        locationPreview = null;
        begin(Part.LOCATION, "Buscando localização…");
    }

    void showLocation(Location position) {
        locationPreview = new Location(position);
        begin(Part.LOCATION, "Enviando localização…");
    }

    Location locationPreview() {
        return locationPreview;
    }

    void finish(Part part, boolean success, String detail) {
        running.remove(part);
        save(part, success ? State.SUCCESS : State.FAILURE, detail);
    }

    Result get(Part part) {
        String key = part.name();
        State state = State.valueOf(store.getString(key, State.NONE.name()));
        if (state == State.RUNNING && !isRunning(part)) {
            return new Result(State.FAILURE, "Teste interrompido. Tente novamente.");
        }
        return new Result(state, store.getString(key + "_detail", "Aguardando teste"));
    }

    private void save(Part part, State state, String detail) {
        String key = part.name();
        store.edit().putString(key, state.name()).putString(key + "_detail", detail).apply();
    }
}
