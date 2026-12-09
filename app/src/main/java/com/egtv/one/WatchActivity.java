package com.egtv.one;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class WatchActivity extends Activity implements Playback.Listener {
    static final String EXTRA_PLAYED_ITEM = "played_item";
    private static final String ITEM = "item";
    private static final String QUEUE = "queue";
    private static final String ACCOUNT_KEY = "account_key";
    private static final String RESUME_POSITION = "resume_position";
    private static final LruCache<String, QueueHandoff> HANDOFFS = new LruCache<String, QueueHandoff>(4) {
        @Override protected void entryRemoved(boolean evicted, String key, QueueHandoff oldValue,
                                              QueueHandoff newValue) {
            oldValue.discardPreview();
        }
    };
    private static final long SAVE_INTERVAL = 15000L;
    private static final int TIMELINE_SCALE = 10_000;
    private static final long SCRUB_STEP_MS = 10_000L;
    private static final long SCRUB_IDLE_MS = 800L;
    private final Handler ui = new Handler();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (started && controls.getVisibility() != View.VISIBLE) playback.captureProgress();
            refresh();
            if (SystemClock.elapsedRealtime() - lastSave > SAVE_INTERVAL) checkpoint();
            ui.postDelayed(this, 750L);
        }
    };
    private final Runnable hideControls = this::hideIfPlaying;
    private final Runnable commitScrub = this::applyScrub;
    private SourceAccount account;
    private LibraryStore store;
    private MediaItem item;
    private List<MediaItem> queue = Collections.emptyList();
    private int queueIndex;
    private boolean mixedQueue;
    private String queueToken;
    private ExecutorService seriesIo;
    private Future<?> seriesJob;
    private int lookupVersion;
    private boolean seriesChecked;
    private Playback playback;
    private FrameLayout videoHost;
    private LinearLayout controls, navigation;
    private TextView status, title, pauseButton, clock, retry, rewind, forward, restart, fitButton;
    private TextView previousButton, queueButton, nextButton, queueHeading;
    private SeekBar timeline;
    private FrameLayout queueOverlay;
    private ListView queueList;
    private QueueAdapter queueAdapter;
    private boolean finishedVideo;
    private boolean started;
    private boolean fill;
    private boolean touchingTimeline;
    private long scrubPosition = -1L;
    private long shownSeekPosition = -1L;
    private long showSeekUntil;
    private long lastSave;
    private long restoredPosition = -1L;
    private int handledConfirmKey = KeyEvent.KEYCODE_UNKNOWN;

    static void open(Activity origin, MediaItem item, List<MediaItem> queue, int requestCode) {
        open(origin, SourceAccount.load(origin), item, queue, requestCode, null);
    }

    static String open(Activity origin, SourceAccount account, MediaItem item, List<MediaItem> queue,
                       int requestCode, Playback preview) {
        Intent intent = new Intent(origin, WatchActivity.class);
        intent.putExtra(ITEM, item.toJson().toString());
        String accountKey = account == null ? "" : account.key();
        intent.putExtra(ACCOUNT_KEY, accountKey);
        String token = null;
        if (!accountKey.isEmpty() && (preview != null || (queue != null && queue.size() > 1))) {
            token = UUID.randomUUID().toString();
            List<MediaItem> titles = queue == null ? Collections.singletonList(item) : new ArrayList<>(queue);
            HANDOFFS.put(token, new QueueHandoff(accountKey, titles, item.key(), preview));
            intent.putExtra(QUEUE, token);
        } else if (preview != null) {
            preview.release();
        }
        try {
            if (requestCode < 0) origin.startActivity(intent);
            else origin.startActivityForResult(intent, requestCode);
        } catch (RuntimeException failure) {
            if (token != null) HANDOFFS.remove(token);
            throw failure;
        }
        return token;
    }

    static void discardPreview(String token) {
        QueueHandoff handoff = token == null ? null : HANDOFFS.get(token);
        if (handoff != null) handoff.discardPreview();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Views.keepTvLandscape(this);
        account = SourceAccount.load(this);
        item = saved == null ? null : read(saved.getString(ITEM));
        if (item == null) item = read(getIntent().getStringExtra(ITEM));
        queueToken = getIntent().getStringExtra(QUEUE);
        String launchedFor = getIntent().getStringExtra(ACCOUNT_KEY);
        if (account == null || item == null || item.kind == MediaItem.Kind.SERIES
                || (launchedFor != null && !launchedFor.equals(account.key()))) {
            discardPreview(queueToken);
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        store = new LibraryStore(this, account);
        if (saved != null) restoredPosition = saved.getLong(RESUME_POSITION, -1L);
        QueueHandoff handoff = (QueueHandoff) getLastNonConfigurationInstance();
        if (handoff == null && queueToken != null) handoff = HANDOFFS.get(queueToken);
        if (handoff != null && handoff.accountKey.equals(account.key())) {
            setQueue(handoff.items);
        } else {
            queue = Collections.singletonList(item);
        }
        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(0xff000000);
        stage.setFocusableInTouchMode(true);
        videoHost = new FrameLayout(this);
        stage.addView(videoHost, new FrameLayout.LayoutParams(-1, -1));
        playback = new Playback(videoHost, false, this);
        // Keep the tap target above either player surface and behind the playback controls.
        View videoTap = new View(this);
        videoTap.setContentDescription("Pause playback");
        videoTap.setOnClickListener(v -> pauseFromVideo());
        videoTap.setFocusable(false);
        stage.addView(videoTap, new FrameLayout.LayoutParams(-1, -1));

        status = Views.text(this, "Opening video…", 17, Views.WHITE);
        status.setGravity(Gravity.CENTER);
        Views.pad(status, 18, 12);
        status.setBackground(Views.rounded(this, 0xe6192438, 10, 0));
        stage.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        boolean portrait = Views.portrait(this);
        boolean handheld = Views.handheld(this);
        controls = Views.column(this);
        controls.setClickable(true);
        controls.setBackground(Views.gradient(this, 0xe618253b, 0xf6090e1c, 14));
        Views.pad(controls, portrait ? 10 : 18, 11);
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        int edge = portrait ? 10 : 20;
        panel.setMargins(dp(edge), 0, dp(edge), dp(portrait ? 10 : 18));
        stage.addView(controls, panel);
        title = Views.title(this, item.title, 21);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(title);
        clock = Views.text(this, "", 13, Views.MUTED);
        Views.add(controls, clock, 7);
        timeline = buildTimeline();
        Views.add(controls, timeline, 4);
        if (handheld) timeline.getLayoutParams().height = dp(48);
        LinearLayout actions = Views.row(this);
        LinearLayout secondary = portrait ? Views.row(this) : actions;
        rewind = addButton(actions, "−10s", () -> seekBy(-10000));
        pauseButton = addButton(actions, "Pause / Play", this::toggle);
        pauseButton.setFocusableInTouchMode(true);
        forward = addButton(actions, "+30s", () -> seekBy(30000));
        restart = addButton(secondary, "Restart", this::restart);
        fitButton = addButton(secondary, "Fit", this::toggleFit);
        retry = addButton(secondary, "Retry", this::start);
        retry.setVisibility(View.GONE);
        addButton(secondary, "Back", this::onBackPressed);
        Views.add(controls, actions, 8);
        if (portrait) Views.add(controls, secondary, 5);
        navigation = Views.row(this);
        previousButton = addButton(navigation, "Previous", () -> switchTo(queueIndex - 1));
        queueButton = addButton(navigation, "Titles", this::openQueue);
        nextButton = addButton(navigation, "Next", () -> switchTo(queueIndex + 1));
        Views.add(controls, navigation, 5);
        timeline.setNextFocusDownId(pauseButton.getId());
        pauseButton.setNextFocusUpId(timeline.getId());
        if (!portrait) pauseButton.setNextFocusDownId(queueButton.getId());
        previousButton.setNextFocusUpId(pauseButton.getId());
        queueButton.setNextFocusUpId(pauseButton.getId());
        nextButton.setNextFocusUpId(pauseButton.getId());
        buildQueue(stage);
        setContentView(stage);
        updateItemControls();
        fill = saved != null && saved.getBoolean("fill");
        updateFitLabel();
        updateResult();
        pauseButton.requestFocus();
        if (saved != null && saved.getBoolean("queue_open")) openQueue();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (item != null) state.putString(ITEM, item.toJson().toString());
        if (playback != null && !finishedVideo) {
            playback.captureProgress();
            state.putLong(RESUME_POSITION, playback.resumePosition(item, store.position(item)));
        }
        state.putBoolean("queue_open", queueOverlay != null && queueOverlay.getVisibility() == View.VISIBLE);
        state.putBoolean("fill", fill);
        super.onSaveInstanceState(state);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return account == null ? null : new QueueHandoff(account.key(), queue, "", null);
    }

    @Override protected void onStart() {
        super.onStart();
        if (playback == null) return;
        if (!finishedVideo) start(continuePreview());
        lookupSeriesQueue();
        ui.post(tick);
    }

    @Override protected void onPause() {
        cancelScrub();
        checkpoint();
        if (isFinishing() && playback != null) playback.release();
        super.onPause();
    }

    @Override protected void onStop() {
        cancelScrub();
        lookupVersion++;
        if (seriesJob != null) seriesJob.cancel(true);
        seriesJob = null;
        if (seriesIo != null) seriesIo.shutdownNow();
        seriesIo = null;
        ui.removeCallbacks(tick);
        ui.removeCallbacks(hideControls);
        if (playback != null) playback.release();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (isFinishing() && queueToken != null) HANDOFFS.remove(queueToken);
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private boolean continuePreview() {
        QueueHandoff handoff = queueToken == null ? null : HANDOFFS.get(queueToken);
        if (handoff == null) return false;
        Playback candidate = handoff.takePreview(account.key(), item.key());
        if (candidate == null) return false;
        if (candidate.movePreviewTo(videoHost, this)) {
            playback = candidate;
            return true;
        }
        candidate.release();
        return false;
    }

    private void start() {
        start(false);
    }

    private void start(boolean continuedPreview) {
        cancelScrub();
        finishedVideo = false;
        started = false;
        lastSave = SystemClock.elapsedRealtime();
        status.setText(item.kind == MediaItem.Kind.LIVE ? "Tuning channel…" : "Opening video…");
        status.setVisibility(View.VISIBLE);
        if (retry.hasFocus()) pauseButton.requestFocus();
        retry.setVisibility(View.GONE);
        pauseButton.setText("Pause / Play");
        playback.setFill(fill);
        if (continuedPreview) {
            if (playback.hasStarted()) onPlaying();
        } else {
            long savedPosition = restoredPosition >= 0L ? restoredPosition : store.position(item);
            restoredPosition = -1L;
            playback.start(account, item, playback.resumePosition(item, savedPosition));
        }
        refresh();
    }

    @Override public void onPlaying() {
        if (isFinishing()) return;
        boolean firstPlaying = !started;
        started = true;
        status.setVisibility(View.GONE);
        if (firstPlaying) showControls();
        else refresh();
    }

    @Override public void onFinished() {
        finishedVideo = true;
        started = false;
        cancelScrub();
        store.completed(item);
        status.setText(item.kind == MediaItem.Kind.EPISODE ? "Episode finished" : "Playback finished");
        status.setVisibility(View.VISIBLE);
        retry.setText("Play again");
        retry.setVisibility(View.VISIBLE);
        showControls();
        if (queueOverlay.getVisibility() != View.VISIBLE) retry.requestFocus();
    }

    @Override public void onWaitingForConnection(long position, long duration) {
        cancelScrub();
        store.record(item, position, duration);
        status.setText("Waiting for connection…");
        status.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        refresh();
    }

    @Override public void onUnavailable() {
        started = false;
        cancelScrub();
        status.setText("Stream unavailable");
        status.setVisibility(View.VISIBLE);
        retry.setText("Retry");
        retry.setVisibility(View.VISIBLE);
        showControls();
        if (queueOverlay.getVisibility() != View.VISIBLE) retry.requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (handlePlaybackConfirmKey(event)) return true;
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN && playback != null) {
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                    || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        || (code == KeyEvent.KEYCODE_MEDIA_PLAY) != playback.isPlayingOrReconnecting()) toggle();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekBy(code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ? 30000L : -10000L);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                switchTo(queueIndex + (code == KeyEvent.KEYCODE_MEDIA_NEXT ? 1 : -1));
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU && queue.size() > 1) {
                if (event.getRepeatCount() == 0) {
                    if (queueOverlay.getVisibility() == View.VISIBLE) closeQueue();
                    else openQueue();
                }
                return true;
            }
            if (queueOverlay.getVisibility() == View.VISIBLE) return super.dispatchKeyEvent(event);
            if (isDpad(code) && controls.getVisibility() != View.VISIBLE) {
                showControls();
                if (code == KeyEvent.KEYCODE_DPAD_UP && timeline.isEnabled()) timeline.requestFocus();
                else pauseButton.requestFocus();
                return true;
            }
            if (isDpad(code)) scheduleHide();
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handlePlaybackConfirmKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER
                && code != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) {
            if (code != handledConfirmKey) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) handledConfirmKey = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        handledConfirmKey = KeyEvent.KEYCODE_UNKNOWN;
        if (playback == null || queueOverlay.getVisibility() == View.VISIBLE) return false;
        if (controls.getVisibility() == View.VISIBLE && controls.hasFocus()
                && !pauseButton.hasFocus() && !timeline.hasFocus()) return false;

        handledConfirmKey = code;
        if (controls.getVisibility() == View.VISIBLE && pauseButton.hasFocus()) pauseButton.performClick();
        else pauseFromVideo();
        return true;
    }

    private static boolean isDpad(int code) {
        return code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_CENTER;
    }

    private SeekBar buildTimeline() {
        SeekBar bar = new SeekBar(this);
        bar.setId(View.generateViewId());
        bar.setMax(TIMELINE_SCALE);
        bar.setContentDescription("Playback position. Use Left and Right to seek.");
        bar.setBackground(Views.focus(this, 0, Views.TILE, 8));
        bar.setOnKeyListener((view, code, event) -> scrubWithRemote(code, event));
        bar.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) cancelScrub();
            return false;
        });
        bar.setOnFocusChangeListener((view, focused) -> {
            if (!focused && scrubPosition >= 0 && !touchingTimeline) cancelScrub();
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || !canScrub()) return;
                scrubPosition = playback.duration() * progress / TIMELINE_SCALE;
                refresh();
                scheduleHide();
                if (!touchingTimeline) scheduleScrub();
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {
                cancelScrub();
                touchingTimeline = true;
            }

            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                touchingTimeline = false;
                applyScrub();
            }
        });
        return bar;
    }

    private boolean scrubWithRemote(int code, KeyEvent event) {
        if ((code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT)
                || !canScrub()) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            long base = scrubPosition >= 0 ? scrubPosition : displayedPosition();
            long step = code == KeyEvent.KEYCODE_DPAD_LEFT ? -SCRUB_STEP_MS : SCRUB_STEP_MS;
            scrubPosition = Math.max(0L, Math.min(playback.duration(), base + step));
            refresh();
            scheduleScrub();
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (event.isCanceled()) cancelScrub();
            else applyScrub();
            refresh();
        }
        return true;
    }

    private void scheduleScrub() {
        ui.removeCallbacks(commitScrub);
        ui.postDelayed(commitScrub, SCRUB_IDLE_MS);
    }

    private void applyScrub() {
        ui.removeCallbacks(commitScrub);
        long target = scrubPosition;
        scrubPosition = -1L;
        if (target >= 0 && !isFinishing() && canScrub()) commitSeek(target);
        refresh();
    }

    private void cancelScrub() {
        ui.removeCallbacks(commitScrub);
        scrubPosition = -1L;
        shownSeekPosition = -1L;
        touchingTimeline = false;
    }

    private boolean canScrub() {
        return started && item.kind != MediaItem.Kind.LIVE && playback.canSeek() && playback.duration() > 0;
    }

    private void commitSeek(long target) {
        shownSeekPosition = Math.max(0L, Math.min(target, playback.duration() - 500L));
        showSeekUntil = SystemClock.elapsedRealtime() + 1000L;
        playback.seek(shownSeekPosition);
    }

    private long displayedPosition() {
        return shownSeekPosition >= 0 && SystemClock.elapsedRealtime() < showSeekUntil
                ? shownSeekPosition : playback.position();
    }

    private void toggle() {
        if (started) playback.toggle();
        showControls();
    }

    private void seekBy(long delta) {
        long target = displayedPosition() + delta;
        cancelScrub();
        if (canScrub()) commitSeek(target);
        showControls();
    }

    private void restart() {
        cancelScrub();
        if (canScrub()) {
            commitSeek(0L);
            store.completed(item);
        }
        showControls();
    }

    private void toggleFit() {
        fill = !fill;
        playback.setFill(fill);
        updateFitLabel();
        showControls();
    }

    private void updateFitLabel() {
        fitButton.setText(fill ? "Fill" : "Fit");
        fitButton.setContentDescription(fill ? "Picture fills screen. Switch to Fit."
                : "Picture fits screen. Switch to Fill.");
    }

    private void setQueue(List<MediaItem> candidates) {
        List<MediaItem> ordered = new ArrayList<>(candidates.size());
        Set<String> keys = new HashSet<>();
        int selected = -1;
        String current = item.key();
        mixedQueue = false;
        for (MediaItem candidate : candidates) {
            if (candidate == null || candidate.kind == MediaItem.Kind.SERIES
                    || !keys.add(candidate.key())) continue;
            if (candidate.kind != item.kind) mixedQueue = true;
            if (current.equals(candidate.key())) selected = ordered.size();
            ordered.add(candidate);
        }
        if (selected < 0) {
            ordered.add(0, item);
            selected = 0;
        }
        queue = ordered;
        queueIndex = selected;
    }

    private void lookupSeriesQueue() {
        if (item.kind != MediaItem.Kind.EPISODE || item.seriesId.isEmpty()
                || queue.size() > 1 || seriesChecked || seriesJob != null) return;
        String seriesId = item.seriesId;
        String current = item.key();
        int version = ++lookupVersion;
        seriesIo = Executors.newSingleThreadExecutor();
        seriesJob = seriesIo.submit(() -> {
            List<MediaItem> episodes = new ArrayList<>();
            try {
                XtreamCatalog.Show show = new XtreamCatalog(account).series(seriesId);
                for (XtreamCatalog.Season season : show.seasons) {
                    if (Thread.currentThread().isInterrupted()) return;
                    List<MediaItem> sorted = new ArrayList<>(season.episodes);
                    Collections.sort(sorted, (first, second) ->
                            Long.compare(episodeNumber(first.number), episodeNumber(second.number)));
                    episodes.addAll(sorted);
                }
            } catch (Exception ignored) {
                episodes.clear();
            }
            ui.post(() -> {
                if (version != lookupVersion || isFinishing()) return;
                seriesJob = null;
                seriesIo.shutdown();
                seriesIo = null;
                seriesChecked = true;
                if (!current.equals(item.key())) return;
                for (MediaItem episode : episodes) {
                    if (current.equals(episode.key())) {
                        if (item.image.isEmpty() && !episode.image.isEmpty()) item = item.withImage(episode.image);
                        setQueue(episodes);
                        updateItemControls();
                        return;
                    }
                }
            });
        });
    }

    private static long episodeNumber(String number) {
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException ignored) {
            return Long.MAX_VALUE;
        }
    }

    private void buildQueue(FrameLayout stage) {
        queueOverlay = new FrameLayout(this);
        queueOverlay.setBackgroundColor(0xbb090e1c);
        queueOverlay.setClickable(true);
        queueOverlay.setVisibility(View.GONE);
        stage.addView(queueOverlay, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = Views.column(this);
        panel.setBackground(Views.rounded(this, Views.PANEL, 12, Views.EDGE));
        Views.pad(panel, 12, 10);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(
                Math.min(dp(500), screenWidth - dp(32)), -1, Gravity.END | Gravity.CENTER_VERTICAL);
        bounds.setMargins(dp(12), dp(12), dp(12), dp(12));
        queueOverlay.addView(panel, bounds);
        LinearLayout heading = Views.row(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        queueHeading = Views.title(this, "Titles", 21);
        heading.addView(queueHeading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView dismiss = Views.button(this, "Close", false);
        dismiss.setOnClickListener(v -> closeQueue());
        heading.addView(dismiss);
        panel.addView(heading);
        queueList = Views.list(this, true);
        queueAdapter = new QueueAdapter();
        queueList.setAdapter(queueAdapter);
        queueList.setOnItemClickListener((parent, view, position, id) -> switchTo(position));
        queueList.setNextFocusUpId(dismiss.getId());
        dismiss.setNextFocusDownId(queueList.getId());
        LinearLayout.LayoutParams listSize = new LinearLayout.LayoutParams(-1, 0, 1);
        listSize.topMargin = dp(8);
        panel.addView(queueList, listSize);
    }

    private void openQueue() {
        if (queue.size() < 2) return;
        closeControls();
        queueOverlay.setVisibility(View.VISIBLE);
        queueList.requestFocus();
        queueList.setSelection(queueIndex);
    }

    private void closeQueue() {
        queueOverlay.setVisibility(View.GONE);
        showControls();
        queueButton.requestFocus();
    }

    @Override public void onBackPressed() {
        if (queueOverlay != null && queueOverlay.getVisibility() == View.VISIBLE) closeQueue();
        else if (controls != null && controls.getVisibility() == View.VISIBLE) closeControls();
        else {
            cancelScrub();
            super.onBackPressed();
        }
    }

    private void updateItemControls() {
        title.setText(item.title);
        boolean live = item.kind == MediaItem.Kind.LIVE;
        int vodVisibility = live ? View.GONE : View.VISIBLE;
        clock.setVisibility(vodVisibility);
        timeline.setVisibility(vodVisibility);
        rewind.setVisibility(vodVisibility);
        forward.setVisibility(vodVisibility);
        restart.setVisibility(vodVisibility);
        navigation.setVisibility(queue.size() > 1 ? View.VISIBLE : View.GONE);
        boolean previous = queueIndex > 0;
        boolean next = queueIndex + 1 < queue.size();
        if ((!previous && previousButton.hasFocus()) || (!next && nextButton.hasFocus())) {
            queueButton.requestFocus();
        }
        previousButton.setEnabled(previous);
        previousButton.setFocusable(previous);
        previousButton.setAlpha(previous ? 1f : .45f);
        nextButton.setEnabled(next);
        nextButton.setFocusable(next);
        nextButton.setAlpha(next ? 1f : .45f);
        String label = mixedQueue ? "Queue" : live ? "Channels"
                : item.kind == MediaItem.Kind.EPISODE ? "Episodes" : "Titles";
        queueButton.setText(label);
        queueHeading.setText(label + "  " + (queueIndex + 1) + " / " + queue.size());
        queueAdapter.notifyDataSetChanged();
    }

    private void updateResult() {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_PLAYED_ITEM, item.toJson().toString()));
    }

    private void switchTo(int index) {
        if (index < 0 || index >= queue.size()) return;
        boolean wasOpen = queueOverlay.getVisibility() == View.VISIBLE;
        if (wasOpen) closeQueue();
        if (index == queueIndex) return;
        cancelScrub();
        checkpoint();
        queueIndex = index;
        item = queue.get(index);
        updateItemControls();
        updateResult();
        showControls();
        if (getCurrentFocus() == null) queueButton.requestFocus();
        start();
    }

    private void checkpoint() {
        lastSave = SystemClock.elapsedRealtime();
        if (started && !finishedVideo && store != null && playback != null && playback.canSeek()) {
            store.record(item, playback.position(), playback.duration());
        }
    }

    private void refresh() {
        if (playback == null || controls.getVisibility() != View.VISIBLE) return;
        if (started) pauseButton.setText(playback.isPlayingOrReconnecting() ? "Pause" : "Play");
        boolean seekable = canScrub();
        if (timeline.isEnabled() != seekable) {
            if (!seekable) {
                cancelScrub();
                if (timeline.hasFocus()) pauseButton.requestFocus();
            }
            timeline.setEnabled(seekable);
            timeline.setFocusable(seekable);
            rewind.setEnabled(seekable);
            rewind.setFocusable(seekable);
            forward.setEnabled(seekable);
            forward.setFocusable(seekable);
            restart.setEnabled(seekable);
            restart.setFocusable(seekable);
            rewind.setAlpha(seekable ? 1f : .45f);
            forward.setAlpha(seekable ? 1f : .45f);
            restart.setAlpha(seekable ? 1f : .45f);
        }
        if (item.kind != MediaItem.Kind.LIVE) {
            long now = scrubPosition >= 0 ? scrubPosition : displayedPosition();
            long duration = playback.duration();
            clock.setText(Views.time(now) + (duration > 0 ? " / " + Views.time(duration) : ""));
            if (!touchingTimeline) {
                timeline.setProgress(duration > 0
                        ? (int) Math.min(TIMELINE_SCALE, now * TIMELINE_SCALE / duration) : 0);
            }
        }
    }

    private void showControls() {
        if (queueOverlay.getVisibility() == View.VISIBLE) return;
        controls.setVisibility(View.VISIBLE);
        refresh();
        scheduleHide();
    }

    private void pauseFromVideo() {
        if (started) playback.pause();
        showControls();
        pauseButton.requestFocus();
    }

    private void closeControls() {
        cancelScrub();
        ui.removeCallbacks(hideControls);
        controls.setVisibility(View.GONE);
    }

    private void scheduleHide() {
        ui.removeCallbacks(hideControls);
        ui.postDelayed(hideControls, 5500L);
    }

    private void hideIfPlaying() {
        if (scrubPosition >= 0 || touchingTimeline) {
            scheduleHide();
            return;
        }
        if (playback != null && playback.isPlaying() && !finishedVideo) closeControls();
    }

    private TextView addButton(LinearLayout actions, String text, Runnable action) {
        TextView button = Views.button(this, text, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(0, 0, dp(5), 0);
        actions.addView(button, lp);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private final class QueueAdapter extends BaseAdapter {
        @Override public int getCount() { return queue.size(); }
        @Override public MediaItem getItem(int position) { return queue.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            TextView row = recycled instanceof TextView ? (TextView) recycled
                    : Views.text(WatchActivity.this, "", 16, Views.WHITE);
            MediaItem entry = getItem(position);
            boolean current = position == queueIndex;
            String name = entry.kind == MediaItem.Kind.EPISODE
                    ? "S" + entry.season + " E" + entry.number + "   " + entry.title : entry.title;
            row.setText(current ? "▶  " + name : name);
            row.setContentDescription(current ? "Current title, " + name : name);
            row.setTextColor(current ? Views.GOLD : Views.WHITE);
            row.setMaxLines(2);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setMinHeight(dp(42));
            Views.pad(row, 9, 7);
            return row;
        }
    }

    private static final class QueueHandoff {
        final String accountKey;
        final List<MediaItem> items;
        final String channelKey;
        private Playback preview;

        QueueHandoff(String accountKey, List<MediaItem> items, String channelKey, Playback preview) {
            this.accountKey = accountKey;
            this.items = items;
            this.channelKey = channelKey;
            this.preview = preview;
        }

        Playback takePreview(String currentAccount, String currentChannel) {
            if (!accountKey.equals(currentAccount) || !channelKey.equals(currentChannel)) {
                discardPreview();
                return null;
            }
            Playback taken = preview;
            preview = null;
            return taken;
        }

        void discardPreview() {
            Playback abandoned = preview;
            preview = null;
            if (abandoned != null) abandoned.release();
        }
    }

    private static MediaItem read(String text) {
        if (text == null) return null;
        try {
            return MediaItem.fromJson(new JSONObject(text));
        } catch (JSONException ignored) {
            return null;
        }
    }

    private int dp(int value) {
        return Views.dp(this, value);
    }
}
