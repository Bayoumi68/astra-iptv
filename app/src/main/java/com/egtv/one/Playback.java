package com.egtv.one;

import android.net.Uri;
import android.os.Handler;
import android.util.Log;
import android.widget.FrameLayout;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.util.ArrayList;
import java.util.Arrays;

final class Playback {
    interface Listener {
        void onPlaying();
        void onFinished();
        void onUnavailable();
    }

    private static final long ANDROID_START_TIMEOUT = 10000L;
    private static final long VLC_START_TIMEOUT = 17000L;
    private static final long BUFFER_TIMEOUT = 18000L;
    private FrameLayout host;
    private boolean preview;
    private Listener listener;
    private final Handler ui = new Handler();
    private final Runnable checkStartup = this::startupTimedOut;
    private final Runnable checkBuffering = this::failed;
    private AndroidPlayback system;
    private LibVLC engine;
    private MediaPlayer player;
    private VLCVideoLayout video;
    private String[] urls = new String[0];
    private int nextAttempt;
    private boolean live;
    private boolean running;
    private boolean playing;
    private boolean fill;
    private boolean waitingForBuffer;
    private boolean decodeVideoInSoftware;
    private long lastPosition;
    private long vlcResume;

    Playback(FrameLayout host, boolean preview, Listener listener) {
        this.host = host;
        this.preview = preview;
        this.listener = listener;
    }

    boolean hasLivePreview() {
        return preview && live && running && (player != null || (system != null && system.hasPlayer()));
    }

    boolean hasStarted() {
        return playing;
    }

    void relinquishPreviewListener() {
        listener = null;
    }

    boolean movePreviewTo(FrameLayout newHost, Listener newListener) {
        if (!hasLivePreview()) return false;
        try {
            if (player != null) {
                player.detachViews();
                host.removeView(video);
                video = null;
            }
            host.setKeepScreenOn(false);
            host = newHost;
            preview = false;
            listener = newListener;
            if (system != null) system.moveTo(host);
            else attachVlcViews(player);
            host.setKeepScreenOn(true);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            Log.w("EGTVOne", "Could not move the preview video surface.");
            return false;
        }
    }

    void start(SourceAccount source, MediaItem item, long resume) {
        live = item.kind == MediaItem.Kind.LIVE;
        String primary = source.stream(item, false);
        urls = live ? new String[]{primary, source.stream(item, true)} : new String[]{primary};
        nextAttempt = 0;
        decodeVideoInSoftware = false;
        lastPosition = live ? 0L : Math.max(0L, resume);
        running = true;
        attemptNext();
    }

    private void attemptNext() {
        clearAttempt();
        if (nextAttempt >= urls.length * 2) {
            release();
            if (listener != null) listener.onUnavailable();
            return;
        }
        int attempt = nextAttempt++;
        String url = urls[attempt % urls.length];
        if (attempt < urls.length) {
            releaseVlcEngine();
            startAndroid(url);
        } else {
            startVlc(url);
        }
    }

    private void startAndroid(String url) {
        try {
            system = new AndroidPlayback(host, url, live, lastPosition, fill, new AndroidPlayback.Listener() {
                @Override public void onPlaying(AndroidPlayback active) {
                    ui.post(() -> {
                        if (running && active == system) began();
                    });
                }

                @Override public void onFinished(AndroidPlayback active) {
                    ui.post(() -> {
                        if (running && active == system) finished();
                    });
                }

                @Override public void onUnavailable(AndroidPlayback active) {
                    ui.post(() -> {
                        if (running && active == system) failed();
                    });
                }

                @Override public void onVideoUnavailable(AndroidPlayback active) {
                    ui.post(() -> {
                        if (running && active == system) fallbackToSoftwareVideo();
                    });
                }

                @Override public void onBuffering(AndroidPlayback active, boolean buffering) {
                    ui.post(() -> {
                        if (running && active == system) updateBuffering(buffering);
                    });
                }
            });
            host.setKeepScreenOn(true);
            ui.postDelayed(checkStartup, ANDROID_START_TIMEOUT);
            system.open();
        } catch (RuntimeException | LinkageError problem) {
            failed();
        }
    }

    private void startVlc(String url) {
        try {
            if (url == null || url.isEmpty()) throw new IllegalArgumentException();
            if (engine == null) {
                ArrayList<String> settings = new ArrayList<>(Arrays.asList(
                        "--aout=opensles", "--network-caching=1800", "--no-video-title-show"));
                engine = new LibVLC(host.getContext().getApplicationContext(), settings);
            }
            MediaPlayer active = new MediaPlayer(engine);
            player = active;
            vlcResume = lastPosition;
            attachVlcViews(active);
            active.setEventListener(event -> {
                int type = event.type;
                if (type == MediaPlayer.Event.Playing || type == MediaPlayer.Event.EndReached
                        || type == MediaPlayer.Event.EncounteredError || type == MediaPlayer.Event.SeekableChanged) {
                    ui.post(() -> onEvent(active, type));
                }
            });
            Media media = new Media(engine, Uri.parse(url));
            try {
                media.setHWDecoderEnabled(!decodeVideoInSoftware, false);
                active.setMedia(media);
            } finally {
                media.release();
            }
            host.setKeepScreenOn(true);
            ui.postDelayed(checkStartup, VLC_START_TIMEOUT);
            active.play();
        } catch (RuntimeException | LinkageError problem) {
            failed();
        }
    }

    private void attachVlcViews(MediaPlayer active) {
        video = new VLCVideoLayout(host.getContext());
        host.addView(video, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        active.attachViews(video, null, !preview, false);
        applyScale(active);
    }

    private void onEvent(MediaPlayer active, int type) {
        if (!running || active != player) return;
        if (type == MediaPlayer.Event.Playing) {
            restoreVlcPosition();
            began();
        } else if (type == MediaPlayer.Event.SeekableChanged) {
            if (playing) restoreVlcPosition();
        } else if (type == MediaPlayer.Event.EndReached) {
            finished();
        } else {
            failed();
        }
    }

    private void began() {
        if (playing) return;
        playing = true;
        ui.removeCallbacks(checkStartup);
        if (listener != null) listener.onPlaying();
    }

    private void finished() {
        if (!playing || live) {
            failed();
            return;
        }
        running = false;
        ui.removeCallbacks(checkStartup);
        updateBuffering(false);
        if (listener != null) listener.onFinished();
    }

    private void updateBuffering(boolean buffering) {
        if (!buffering) {
            waitingForBuffer = false;
            ui.removeCallbacks(checkBuffering);
        } else if (playing && !waitingForBuffer) {
            waitingForBuffer = true;
            ui.postDelayed(checkBuffering, BUFFER_TIMEOUT);
        }
    }

    private void restoreVlcPosition() {
        if (vlcResume > 0L && canSeek()) {
            long seek = vlcResume;
            vlcResume = 0L;
            seek(seek);
        }
    }

    private void startupTimedOut() {
        if (system != null && system.awaitingVideoFrame()) fallbackToSoftwareVideo();
        else failed();
    }

    private void fallbackToSoftwareVideo() {
        decodeVideoInSoftware = true;
        nextAttempt = urls.length;
        failed();
    }

    private void failed() {
        if (!running) return;
        if (!live && playing) safely(this::position);
        attemptNext();
    }

    long position() {
        long current = system != null ? system.position() : player == null ? 0 : Math.max(0L, player.getTime());
        if (!live && playing && current > 0L) lastPosition = current;
        return current;
    }

    long duration() {
        return system != null ? system.duration() : player == null ? 0 : Math.max(0L, player.getLength());
    }

    boolean canSeek() {
        return system != null ? system.canSeek() : player != null && player.isSeekable();
    }

    boolean isPlaying() {
        return system != null ? system.isPlaying() : player != null && player.isPlaying();
    }

    void seek(long position) {
        if (!canSeek()) return;
        long length = duration();
        long bounded = length > 0 ? Math.min(position, Math.max(0L, length - 500L)) : position;
        lastPosition = Math.max(0L, bounded);
        if (system != null) system.seek(lastPosition);
        else player.setTime(lastPosition);
    }

    void toggle() {
        if (system != null) {
            system.toggle();
            return;
        }
        if (player == null) return;
        if (player.isPlaying()) player.pause();
        else player.play();
    }

    void setFill(boolean fill) {
        this.fill = fill;
        if (system != null) system.setFill(fill);
        else if (player != null) applyScale(player);
    }

    private void applyScale(MediaPlayer active) {
        safely(() -> active.setVideoScale(fill
                ? MediaPlayer.ScaleType.SURFACE_FIT_SCREEN : MediaPlayer.ScaleType.SURFACE_BEST_FIT));
    }

    void release() {
        running = false;
        clearAttempt();
        releaseVlcEngine();
    }

    private void releaseVlcEngine() {
        LibVLC old = engine;
        engine = null;
        if (old != null) safely(old::release);
    }

    private void clearAttempt() {
        ui.removeCallbacks(checkStartup);
        updateBuffering(false);
        playing = false;
        host.setKeepScreenOn(false);
        AndroidPlayback oldSystem = system;
        system = null;
        if (oldSystem != null) oldSystem.release();
        MediaPlayer old = player;
        player = null;
        if (old != null) {
            safely(() -> old.setEventListener(null));
            safely(old::stop);
            safely(old::detachViews);
            safely(old::release);
        }
        if (video != null) {
            host.removeView(video);
            video = null;
        }
    }

    private static void safely(Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException | LinkageError ignored) {
            Log.w("EGTVOne", "Playback operation did not complete.");
        }
    }
}
