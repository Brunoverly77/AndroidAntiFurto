package br.com.androidantifurto;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;

final class EventLog {
    private final SharedPreferences store;
    private static final int LIMIT = 50;

    EventLog(Context context) {
        store = context.getSharedPreferences("events", Context.MODE_PRIVATE);
    }

    void listen(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        store.registerOnSharedPreferenceChangeListener(listener);
    }

    void unlisten(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        store.unregisterOnSharedPreferenceChangeListener(listener);
    }

    private JSONArray read() {
        try {
            return new JSONArray(store.getString("items", "[]"));
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    void add(String event) {
        JSONObject entry = new JSONObject();
        JSONArray previous = read();
        JSONArray updated = new JSONArray();
        try {
            entry.put("time", System.currentTimeMillis()).put("event", event);
            updated.put(entry);
            for (int i = 0; i < Math.min(previous.length(), LIMIT - 1); i++) {
                updated.put(previous.getJSONObject(i));
            }
            store.edit().putString("items", updated.toString()).apply();
        } catch (org.json.JSONException ignored) {
            // The file can be cleared from the history panel if it is corrupted.
        }
    }

    String display() {
        JSONArray events = read();
        StringBuilder result = new StringBuilder();
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        for (int i = 0; i < events.length(); i++) {
            JSONObject entry = events.optJSONObject(i);
            if (entry != null) {
                if (result.length() > 0) result.append("\n\n");
                result.append(entry.optString("event")).append('\n')
                        .append(format.format(new Date(entry.optLong("time"))));
            }
        }
        return result.length() == 0 ? "Nenhum evento registrado." : result.toString();
    }

    void clear() {
        store.edit().clear().apply();
    }
}
