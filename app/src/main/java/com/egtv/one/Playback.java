package com.egtv.one;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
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
        void onWaitingForConnection(long position, long duration);
        void onUnavailable();
    }

    private static final long ANDROID_START_TIMEOUT = 10000L;
    private static final long VLC_START_TIMEOUT = 17000L;
    private static final long BUFFER_TIMEOUT = 18000L;
    private static final long VLC_SEEK_TIMEOUT = 3000L;
    private static final long END_MARGIN = 1000L;
    private FrameLayout host;
    private boolean preview;
    private Listener listener;
    private final Handler ui = new Handler();
    private final Runnable checkStartup = this::startupTimedOut;
    private final Runnable checkBuffering = this::failed;
    private final Context context;
    private final ConnectivityManager connectivity;
    private final BroadcastReceiver connectionChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context receiverContext, Intent intent) {
            connectionChanged();
        }
    };
    private AndroidPlayback system;
    private LibVLC engine;
    private MediaPlayer player;
    private VLCVideoLayout video;
    private String[] urls = new String[0];
    private String itemKey = "";
    private int nextAttempt;
    private boolean live;
    private boolean running;
    private boolean playing;
    private boolean fill;
    private boolean waitingForBuffer;
    private boolean observingConnection;
    private boolean waitingForConnection;
    private boolean pausedByUser;
    private boolean decodeVideoInSoftware;
    private long lastPosition;
    private long lastDuration;
    private long vlcResume;
    private long vlcSeekDeadline;

    Playback(FrameLayout host, boolean preview, Listener listener) {
        this.host = host;
        this.preview = preview;
        this.listener = listener;
        context = host.getContext().getApplicationContext();
        connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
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
        release();
        itemKey = item.key();
        live = item.kind == MediaItem.Kind.LIVE;
        String primary = source.stream(item, false);
        urls = live ? new String[]{primary, source.stream(item, true)} : new String[]{primary};
        nextAttempt = 0;
        decodeVideoInSoftware = false;
        pausedByUser = false;
        lastPosition = live ? 0L : Math.max(0L, resume);
        lastDuration = 0L;
        running = true;
        observeConnection();
        attemptNext();
    }

    @SuppressWarnings("deprecation")
    private void observeConnection() {
        if (connectivity == null) return;
        try {
            context.registerReceiver(connectionChanges, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
            observingConnection = true;
        } catch (SecurityException unavailable) {
            Log.w("EGTVOne", "Could not monitor the playback connection.");
        }
    }

    private void stopObservingConnection() {
        if (!observingConnection) return;
        observingConnection = false;
        context.unregisterReceiver(connectionChanges);
    }

    @SuppressWarnings("deprecation")
    private boolean networkIsOffline() {
        if (!observingConnection) return false;
        NetworkInfo network = connectivity.getActiveNetworkInfo();
        return network == null || !network.isConnected();
    }

    private void waitForConnection() {
        if (waitingForConnection) return;
        captureProgress();
        waitingForConnection = true;
        clearAttempt();
        releaseVlcEngine();
        if (listener != null) listener.onWaitingForConnection(lastPosition, lastDuration);
    }

    private void connectionChanged() {
        if (!running || !observingConnection) return;
        if (networkIsOffline()) {
            waitForConnection();
        } else if (waitingForConnection && !pausedByUser && listener != null) {
            waitingForConnection = false;
            nextAttempt = 0;
            attemptNext();
        }
    }

    private void attemptNext() {
        if (networkIsOffline()) {
            waitForConnection();
            return;
        }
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
        if (networkIsOffline()) {
            captureProgress();
            if (lastDuration <= 0L || lastDuration - lastPosition > END_MARGIN) {
                waitForConnection();
                return;
            }
        }
        running = false;
        stopObservingConnection();
        lastPosition = 0L;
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
        captureProgress();
        attemptNext();
    }

    void captureProgress() {
        if (live || !playing) return;
        safely(() -> {
            if (canSeek()) {
                position();
                duration();
            }
        });
    }

    long resumePosition(MediaItem item, long saved) {
        return itemKey.equals(item.key()) ? lastPosition : saved;
    }

    long position() {
        long current = system != null ? system.position() : vlcPosition();
        if (!live && playing && current > 0L) lastPosition = current;
        return current;
    }

    private long vlcPosition() {
        if (player == null) return 0L;
        if (vlcResume > 0L) return vlcResume;
        long current = Math.max(0L, player.getTime());
        if (vlcSeekDeadline != 0L) {
            if (SystemClock.elapsedRealtime() < vlcSeekDeadline
                    && Math.abs(current - lastPosition) > END_MARGIN) return lastPosition;
            vlcSeekDeadline = 0L;
        }
        return current;
    }

    long duration() {
        long length = system != null ? system.duration() : player == null ? 0 : Math.max(0L, player.getLength());
        if (!live && length > 0L) lastDuration = length;
        return length;
    }

    boolean canSeek() {
        return system != null ? system.canSeek() : player != null && player.isSeekable();
    }

    boolean isPlayingOrReconnecting() {
        if (waitingForConnection) return !pausedByUser;
        return isPlaying();
    }

    boolean isPlaying() {
        return system != null ? system.isPlaying() : player != null && player.isPlaying();
    }

    void seek(long position) {
        if (!canSeek()) return;
        long length = duration();
        long bounded = length > 0 ? Math.min(position, Math.max(0L, length - 500L)) : position;
        lastPosition = Math.max(0L, bounded);
        if (system != null) {
            system.seek(lastPosition);
        } else {
            vlcResume = 0L;
            vlcSeekDeadline = SystemClock.elapsedRealtime() + VLC_SEEK_TIMEOUT;
            player.setTime(lastPosition);
        }
    }

    void pause() {
        if (!running || pausedByUser) return;
        if (waitingForConnection) {
            pausedByUser = true;
        } else if (system != null) {
            if (system.pause()) pausedByUser = true;
        } else if (player != null) {
            player.pause();
            pausedByUser = true;
        }
    }

    void toggle() {
        if (waitingForConnection) {
            pausedByUser = !pausedByUser;
            connectionChanged();
        } else if (system != null) {
            if (system.toggle()) pausedByUser = !pausedByUser;
        } else if (player != null) {
            pausedByUser = player.isPlaying();
            if (pausedByUser) player.pause();
            else player.play();
        }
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
        waitingForConnection = false;
        stopObservingConnection();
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
        vlcResume = 0L;
        vlcSeekDeadline = 0L;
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
