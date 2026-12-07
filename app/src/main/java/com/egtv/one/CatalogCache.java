package com.egtv.one;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class CatalogCache {
    private static final Object DISK = new Object();
    private static final int MAX_LISTS = 6;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_ROWS = 10_000;
    private final File directory;

    CatalogCache(Context context, SourceAccount account) {
        String scope = SourceAccount.digest(account.key() + "\n" + account.password);
        directory = new File(context.getCacheDir(), "catalog-" + scope);
    }

    List<XtreamCatalog.Group> groups(MediaItem.Kind kind) {
        return read(new File(directory, "groups-" + kind.name()), row ->
                new XtreamCatalog.Group(row.getString("id"), row.getString("title")));
    }

    void saveGroups(MediaItem.Kind kind, List<XtreamCatalog.Group> groups) {
        write(new File(directory, "groups-" + kind.name()), groups,
                group -> new JSONObject().put("id", group.id).put("title", group.title));
    }

    List<MediaItem> titles(MediaItem.Kind kind, String group) {
        return read(titleFile(kind, group), MediaItem::fromJson);
    }

    void saveTitles(MediaItem.Kind kind, String group, List<MediaItem> items) {
        write(titleFile(kind, group), items, MediaItem::toJson);
        synchronized (DISK) {
            File[] lists = directory.listFiles((dir, name) -> name.startsWith("titles-") && name.endsWith(".jsonl"));
            if (lists == null || lists.length <= MAX_LISTS) return;
            Arrays.sort(lists, (first, second) -> Long.compare(second.lastModified(), first.lastModified()));
            for (int i = MAX_LISTS; i < lists.length; i++) new AtomicFile(lists[i]).delete();
        }
    }

    private File titleFile(MediaItem.Kind kind, String group) {
        return new File(directory, "titles-" + kind.name() + "-" + SourceAccount.digest(group) + ".jsonl");
    }

    private <T> List<T> read(File path, Decode<T> decode) {
        synchronized (DISK) {
            AtomicFile file = new AtomicFile(path);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8))) {
                if (path.length() > MAX_BYTES) return null;
                List<T> items = new ArrayList<>();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (Thread.currentThread().isInterrupted() || items.size() == MAX_ROWS) return null;
                    T item = decode.read(new JSONObject(line));
                    if (item == null) return null;
                    items.add(item);
                }
                path.setLastModified(System.currentTimeMillis());
                return items;
            } catch (IOException | JSONException ignored) {
                return null;
            }
        }
    }

    private <T> void write(File path, List<T> items, Encode<T> encode) {
        if (items.size() > MAX_ROWS || Thread.currentThread().isInterrupted()) return;
        synchronized (DISK) {
            if (!directory.isDirectory() && !directory.mkdirs()) return;
            AtomicFile file = new AtomicFile(path);
            FileOutputStream stream = null;
            try {
                stream = file.startWrite();
                BufferedOutputStream output = new BufferedOutputStream(stream);
                int size = 0;
                for (T item : items) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException();
                    byte[] row = encode.write(item).toString().getBytes(StandardCharsets.UTF_8);
                    size += row.length + 1;
                    if (size > MAX_BYTES) throw new IOException();
                    output.write(row);
                    output.write('\n');
                }
                output.flush();
                file.finishWrite(stream);
            } catch (IOException | JSONException ignored) {
                if (stream != null) file.failWrite(stream);
            }
        }
    }

    private interface Decode<T> { T read(JSONObject row) throws JSONException; }
    private interface Encode<T> { JSONObject write(T value) throws JSONException; }
}
