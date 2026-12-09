package com.egtv.one;

import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.widget.FrameLayout;

import java.io.IOException;

final class AndroidPlayback implements SurfaceHolder.Callback {
    interface Listener {
        void onPlaying(AndroidPlayback active);
        void onFinished(AndroidPlayback active);
        void onUnavailable(AndroidPlayback active);
        void onVideoUnavailable(AndroidPlayback active);
        void onBuffering(AndroidPlayback active, boolean buffering);
    }

    private FrameLayout host;
    private SurfaceView surface;
    private SurfaceView previousSurface;
    private final boolean live;
    private final String url;
    private final long resumeAt;
    private final Listener listener;
    private final View.OnLayoutChangeListener layout = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> resizeSurface();
    private MediaPlayer player;
    private boolean released;
    private boolean prepared;
    private boolean playRequested;
    private boolean awaitingVideoFrame;
    private boolean seekable = true;
    private boolean fill;
    private long pendingSeek = -1L;
    private int videoWidth, videoHeight;

    AndroidPlayback(FrameLayout host, String url, boolean live, long resumeAt, boolean fill,
                    Listener listener) {
        this.host = host;
        this.url = url;
        this.live = live;
        this.resumeAt = resumeAt;
        this.fill = fill;
        this.listener = listener;
    }

    void open() {
        surface = new SurfaceView(host.getContext());
        SurfaceHolder holder = surface.getHolder();
        holder.addCallback(this);
        host.addOnLayoutChangeListener(layout);
        host.addView(surface, 0, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        Surface target = holder.getSurface();
        if (target != null && target.isValid()) surfaceCreated(holder);
    }

    boolean hasPlayer() {
        return player != null;
    }

    void moveTo(FrameLayout newHost) {
        // Keep the current display connected until Android creates the target surface.
        previousSurface = surface;
        previousSurface.getHolder().removeCallback(this);
        host.removeOnLayoutChangeListener(layout);
        host = newHost;
        open();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (released || surface == null || holder != surface.getHolder()) return;
        try {
            if (player != null) {
                player.setDisplay(holder);
                removePreviousSurface();
                resizeSurface();
                return;
            }
            MediaPlayer active = new MediaPlayer();
            player = active;
            active.setAudioStreamType(AudioManager.STREAM_MUSIC);
            active.setDisplay(holder);
            active.setOnPreparedListener(this::onPrepared);
            active.setOnSeekCompleteListener(seeked -> {
                if (seeked == player) pendingSeek = -1L;
            });
            active.setOnCompletionListener(done -> {
                if (done != player) return;
                playRequested = false;
                listener.onFinished(this);
            });
            active.setOnErrorListener((failed, what, extra) -> {
                if (failed == player) listener.onUnavailable(this);
                return true;
            });
            active.setOnInfoListener(this::onInfo);
            active.setOnVideoSizeChangedListener((changed, width, height) -> {
                if (changed != player) return;
                videoWidth = width;
                videoHeight = height;
                resizeSurface();
            });
            active.setDataSource(host.getContext(), Uri.parse(url));
            active.prepareAsync();
        } catch (IOException | RuntimeException | LinkageError ignored) {
            listener.onUnavailable(this);
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        if (surface == null || holder != surface.getHolder()) return;
        MediaPlayer current = player;
        if (current != null) safely(() -> current.setDisplay(null));
    }

    private void onPrepared(MediaPlayer active) {
        if (active != player) return;
        prepared = true;
        try {
            videoWidth = active.getVideoWidth();
            videoHeight = active.getVideoHeight();
            setFill(fill);
            if (resumeAt > 0L && canSeek()) seek(resumeAt);
            // Android may omit a live TV video track when its transport parser cannot read the codec.
            awaitingVideoFrame = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (live || reportsVideo(active));
            active.start();
            playRequested = true;
            if (!awaitingVideoFrame) listener.onPlaying(this);
        } catch (RuntimeException | LinkageError ignored) {
            listener.onUnavailable(this);
        }
    }

    private boolean onInfo(MediaPlayer active, int what, int extra) {
        if (active != player) return true;
        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
            if (awaitingVideoFrame) {
                awaitingVideoFrame = false;
                listener.onPlaying(this);
            }
            return true;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && what == MediaPlayer.MEDIA_INFO_VIDEO_NOT_PLAYING) {
            listener.onVideoUnavailable(this);
            return true;
        }
        if (what == MediaPlayer.MEDIA_INFO_NOT_SEEKABLE) {
            seekable = false;
            return true;
        }
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START || what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
            listener.onBuffering(this, playRequested && what == MediaPlayer.MEDIA_INFO_BUFFERING_START);
            return true;
        }
        return false;
    }

    private boolean reportsVideo(MediaPlayer active) {
        if (videoWidth > 0 && videoHeight > 0) return true;
        try {
            MediaPlayer.TrackInfo[] tracks = active.getTrackInfo();
            if (tracks != null) {
                for (MediaPlayer.TrackInfo track : tracks) {
                    if (track != null && track.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO) return true;
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Some devices do not provide track information for every stream.
        }
        return false;
    }

    boolean awaitingVideoFrame() {
        return awaitingVideoFrame;
    }

    long position() {
        if (!prepared || player == null) return 0L;
        if (pendingSeek >= 0L) return pendingSeek;
        try {
            return Math.max(0L, player.getCurrentPosition());
        } catch (IllegalStateException ignored) {
            return 0L;
        }
    }

    long duration() {
        if (!prepared || player == null) return 0L;
        try {
            return Math.max(0L, player.getDuration());
        } catch (IllegalStateException ignored) {
            return 0L;
        }
    }

    boolean canSeek() {
        return !live && seekable && duration() > 0L;
    }

    boolean isPlaying() {
        if (!prepared || player == null) return false;
        try {
            return player.isPlaying();
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    void seek(long time) {
        long length = duration();
        if (live || !seekable || length <= 0L) return;
        int target = (int) Math.max(0L, Math.min(time, length - 500L));
        MediaPlayer active = player;
        safely(() -> {
            active.seekTo(target);
            pendingSeek = target;
        });
    }

    boolean pause() {
        return playRequested && toggle();
    }

    boolean toggle() {
        if (!prepared || player == null) return false;
        try {
            if (playRequested) {
                player.pause();
                playRequested = false;
                listener.onBuffering(this, false);
            } else {
                player.start();
                playRequested = true;
            }
            return true;
        } catch (IllegalStateException ignored) {
            listener.onUnavailable(this);
            return false;
        }
    }

    void setFill(boolean fill) {
        this.fill = fill;
        MediaPlayer current = player;
        if (current != null && prepared) {
            safely(() -> current.setVideoScalingMode(fill
                    ? MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    : MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT));
        }
        resizeSurface();
    }

    private void resizeSurface() {
        if (released || surface == null) return;
        int width = host.getWidth(), height = host.getHeight();
        if (width <= 0 || height <= 0) return;
        int targetWidth = LayoutParams.MATCH_PARENT;
        int targetHeight = LayoutParams.MATCH_PARENT;
        if (!fill && videoWidth > 0 && videoHeight > 0) {
            float scale = Math.min((float) width / videoWidth, (float) height / videoHeight);
            targetWidth = Math.max(1, Math.round(videoWidth * scale));
            targetHeight = Math.max(1, Math.round(videoHeight * scale));
        }
        LayoutParams previous = surface.getLayoutParams();
        if (previous != null && previous.width == targetWidth && previous.height == targetHeight) return;
        surface.setLayoutParams(new FrameLayout.LayoutParams(targetWidth, targetHeight, Gravity.CENTER));
    }

    void release() {
        released = true;
        prepared = false;
        playRequested = false;
        awaitingVideoFrame = false;
        MediaPlayer old = player;
        player = null;
        if (old != null) safely(old::release);
        detachSurface();
        removePreviousSurface();
    }

    private void detachSurface() {
        if (surface == null) return;
        surface.getHolder().removeCallback(this);
        host.removeOnLayoutChangeListener(layout);
        host.removeView(surface);
        surface = null;
    }

    private void removePreviousSurface() {
        SurfaceView previous = previousSurface;
        previousSurface = null;
        if (previous != null && previous.getParent() instanceof FrameLayout) {
            ((FrameLayout) previous.getParent()).removeView(previous);
        }
    }

    private static void safely(Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException | LinkageError ignored) {
        }
    }
}
