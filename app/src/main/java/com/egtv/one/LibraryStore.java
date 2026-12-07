package com.egtv.one;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class LibraryStore {
    static final int NO_TOP = Integer.MIN_VALUE;
    private static final int RECENT_LIMIT = 36;
    private static final String FAVORITES = "favorites";
    private static final String RECENT = "recent";
    private static final Object FAVORITES_LOCK = new Object();
    private final SharedPreferences preferences;

    LibraryStore(Context context, SourceAccount account) {
        preferences = context.getSharedPreferences("library_" + account.key(), Context.MODE_PRIVATE);
    }

    List<MediaItem> favorites() {
        Map<String, MediaItem> unique = new LinkedHashMap<>();
        for (MediaItem item : load(FAVORITES)) {
            if (item.kind == MediaItem.Kind.EPISODE && item.seriesId.isEmpty()) continue;
            String key = item.favoriteKey();
            MediaItem previous = unique.get(key);
            if (previous == null || (previous.kind == MediaItem.Kind.EPISODE && item.kind != MediaItem.Kind.EPISODE)) {
                unique.put(key, item);
            }
        }
        List<MediaItem> favorites = new ArrayList<>(unique.size());
        for (MediaItem item : unique.values()) {
            if (item.kind == MediaItem.Kind.EPISODE) {
                item = new MediaItem(MediaItem.Kind.SERIES, item.seriesId, "Series " + item.seriesId,
                        item.image, "", "", "", "", item.added);
            }
            favorites.add(item);
        }
        return favorites;
    }

    List<MediaItem> recent() {
        return load(RECENT);
    }

    boolean setFavorite(MediaItem item, boolean enabled) {
        if (item.kind == MediaItem.Kind.EPISODE) return false;
        synchronized (FAVORITES_LOCK) {
            List<MediaItem> entries = load(FAVORITES);
            boolean present = false;
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (item.key().equals(entries.get(i).favoriteKey())) {
                    entries.remove(i);
                    present = true;
                }
            }
            if (enabled == present) return false;
            if (enabled) entries.add(0, item);
            preferences.edit().putString(FAVORITES, encode(entries)).apply();
            return true;
        }
    }

    long position(MediaItem item) {
        return preferences.getLong("position." + item.key(), 0L);
    }

    long duration(MediaItem item) {
        return preferences.getLong("duration." + item.key(), 0L);
    }

    void record(MediaItem item, long position, long duration) {
        if (item.kind == MediaItem.Kind.LIVE || position < 2500L || duration < position) return;
        List<MediaItem> history = recent();
        remove(history, item.key());
        if (item.kind == MediaItem.Kind.EPISODE && !item.seriesId.isEmpty()) {
            for (int i = history.size() - 1; i >= 0; i--) {
                MediaItem saved = history.get(i);
                if (saved.kind == MediaItem.Kind.EPISODE && item.seriesId.equals(saved.seriesId)) {
                    history.remove(i);
                }
            }
        }
        history.add(0, item);
        while (history.size() > RECENT_LIMIT) {
            history.remove(history.size() - 1);
        }
        preferences.edit()
                .putLong("position." + item.key(), position)
                .putLong("duration." + item.key(), duration)
                .putString(RECENT, encode(history))
                .apply();
    }

    void completed(MediaItem item) {
        List<MediaItem> history = recent();
        remove(history, item.key());
        preferences.edit()
                .remove("position." + item.key())
                .remove("duration." + item.key())
                .putString(RECENT, encode(history))
                .apply();
    }

    String group(String location) {
        return preferences.getString("group." + location, "");
    }

    void rememberGroup(String location, String group) {
        preferences.edit().putString("group." + location, group).apply();
    }

    String cursor(String location, String group) {
        return preferences.getString("cursor." + location + "/" + group, "");
    }

    int cursorTop(String location, String group, String key) {
        if (key.isEmpty() || !key.equals(cursor(location, group))) return NO_TOP;
        return preferences.getInt("cursorTop." + location + "/" + group, NO_TOP);
    }

    void rememberCursor(String location, String group, String key, int top) {
        if (!group.isEmpty() && !key.isEmpty()) {
            String path = location + "/" + group;
            SharedPreferences.Editor editor = preferences.edit().putString("cursor." + path, key);
            if (top != NO_TOP) editor.putInt("cursorTop." + path, top);
            else if (!key.equals(cursor(location, group))) editor.remove("cursorTop." + path);
            editor.apply();
        }
    }

    private List<MediaItem> load(String key) {
        List<MediaItem> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString(key, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object != null) {
                    MediaItem item = MediaItem.fromJson(object);
                    if (item != null) result.add(item);
                }
            }
        } catch (JSONException ignored) {
        }
        return result;
    }

    private static boolean remove(List<MediaItem> items, String key) {
        for (int i = 0; i < items.size(); i++) {
            if (key.equals(items.get(i).key())) {
                items.remove(i);
                return true;
            }
        }
        return false;
    }

    private static String encode(List<MediaItem> items) {
        JSONArray array = new JSONArray();
        for (MediaItem item : items) array.put(item.toJson());
        return array.toString();
    }
}
