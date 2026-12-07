package com.egtv.one;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Artwork {
    private static final int PIXEL_LIMIT = 480;
    private static final int WORKERS = 2;
    private static final int QUEUE_LIMIT = 18;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(7 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };
    private final LruCache<String, Long> unavailable = new LruCache<>(96);
    private final ExecutorService io = Executors.newFixedThreadPool(WORKERS);
    // Requests and their view bindings are owned by the main thread.
    private final Map<String, Request> requests = new HashMap<>();
    private final ArrayDeque<Request> waiting = new ArrayDeque<>();
    private int running;
    private boolean closed;

    void setTarget(ImageView view, String url) {
        Object previous = view.getTag();
        if (url.equals(previous)) return;
        Request oldRequest = requests.get(previous);
        if (oldRequest != null) oldRequest.targets.remove(view);
        view.setTag(url);
        Bitmap ready = url.isEmpty() ? null : cache.get(url);
        if (ready == null) view.setImageDrawable(null);
        else view.setImageBitmap(ready);
    }

    void load(ImageView view) {
        if (closed || !(view.getTag() instanceof String)) return;
        String url = (String) view.getTag();
        if (url.isEmpty() || view.getDrawable() != null) return;
        Bitmap ready = cache.get(url);
        if (ready != null) {
            view.setImageBitmap(ready);
            return;
        }
        Long failedAt = unavailable.get(url);
        if (failedAt != null && SystemClock.elapsedRealtime() - failedAt < 120_000L) return;
        Request request = requests.get(url);
        if (request == null) {
            if (waiting.size() == QUEUE_LIMIT) requests.remove(waiting.removeFirst().url);
            request = new Request(url);
            requests.put(url, request);
            waiting.addLast(request);
        } else if (waiting.remove(request)) {
            waiting.addLast(request);
        }
        request.targets.put(view, Boolean.TRUE);
        startWaiting();
    }

    private void startWaiting() {
        while (running < WORKERS && !waiting.isEmpty()) {
            Request request = waiting.removeFirst();
            if (request.targets.isEmpty()) {
                requests.remove(request.url);
                continue;
            }
            running++;
            io.execute(() -> {
                Bitmap bitmap = download(request.url);
                ui.post(() -> finish(request, bitmap));
            });
        }
    }

    private static Bitmap download(String url) {
        try {
            return decode(XtreamCatalog.fetchArtwork(url));
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    private void finish(Request request, Bitmap bitmap) {
        if (closed) return;
        running--;
        requests.remove(request.url);
        if (bitmap == null) {
            unavailable.put(request.url, SystemClock.elapsedRealtime());
        } else {
            cache.put(request.url, bitmap);
            for (ImageView view : request.targets.keySet()) {
                if (view != null && request.url.equals(view.getTag())) view.setImageBitmap(bitmap);
            }
        }
        startWaiting();
    }

    void clearQueue() {
        for (Request request : waiting) requests.remove(request.url);
        waiting.clear();
    }

    void close() {
        closed = true;
        waiting.clear();
        requests.clear();
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        cache.evictAll();
    }

    private static final class Request {
        final String url;
        final Map<ImageView, Boolean> targets = new WeakHashMap<>();

        Request(String url) {
            this.url = url;
        }
    }

    private static Bitmap decode(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int edge = Math.max(bounds.outWidth, bounds.outHeight);
        if (edge < 1) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (edge / options.inSampleSize > PIXEL_LIMIT) options.inSampleSize *= 2;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }
}
