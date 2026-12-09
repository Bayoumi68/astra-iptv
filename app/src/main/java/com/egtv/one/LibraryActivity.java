package com.egtv.one;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.egtv.one.XtreamCatalog.Group;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class LibraryActivity extends Activity {
    private static final Section[] TABS = {
            Section.LIVE, Section.MOVIES, Section.SERIES, Section.SEARCH, Section.FAVORITES, Section.CONTINUE
    };
    private static final MediaItem.Kind[] SEARCH_KINDS = {
            MediaItem.Kind.LIVE, MediaItem.Kind.MOVIE, MediaItem.Kind.SERIES
    };
    private static final String ALL = "@all";
    private static final String RETRY = "@retry";
    private static final String FAVORITES_GROUP = "@favorites";
    private static final String CONTINUE_GROUP = "@continue";
    private static final int WATCH = 12;
    private static final int WATCH_SERIES = 13;
    private static final int SEARCH_LIMIT = 150;

    private final Handler ui = new Handler();
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final ExecutorService detailIo = Executors.newSingleThreadExecutor();
    private final ExecutorService filterIo = Executors.newSingleThreadExecutor();
    private final List<Future<?>> searchJobs = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private final List<MediaItem> items = new ArrayList<>();
    private List<MediaItem> groupItems = Collections.emptyList();
    private List<MediaItem> sourceOrder = Collections.emptyList();
    private List<MediaItem> watchHistory = Collections.emptyList();
    private List<Group> serverGroups;
    private final Set<String> favorites = new HashSet<>();
    private final Map<MediaItem.Kind, List<MediaItem>> results = new EnumMap<>(MediaItem.Kind.class);
    private final Set<MediaItem.Kind> limitedResults = EnumSet.noneOf(MediaItem.Kind.class);
    private final LruCache<String, MediaItem.Facts> facts = new LruCache<>(32);
    private final Map<String, List<MediaItem>> categoryCache = new LinkedHashMap<String, List<MediaItem>>(5, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<MediaItem>> eldest) {
            return size() > 3;
        }
    };
    private final Runnable visibleImages = this::loadVisibleImages;
    private final Runnable filterTitles = this::filterInline;
    private boolean imagesScheduled;
    private SourceAccount account;
    private LibraryStore store;
    private CatalogCache disk;
    private XtreamCatalog catalog;
    private Section section;
    private MediaItem series;
    private XtreamCatalog.Show show;
    private Artwork artwork;
    private Playback preview;
    private boolean openingWatch;
    private String previewHandoff;
    private LinearLayout content;
    private TextView tab, find, header, status, sortButton, detailType, detailTitle, detailMeta, detailText;
    private TextView action, favorite, fullScreen, previewState;
    private TextView detailResume, resumeEpisode;
    private ProgressBar detailProgress;
    private ListView sidebar, titles;
    private FrameLayout portraitPanels;
    private LinearLayout portraitGroups, portraitDetails;
    private View focusBeforePanel;
    private ScrollView detailScroll;
    private GroupAdapter groupAdapter;
    private TitleAdapter titleAdapter;
    private ImageView detailImage;
    private FrameLayout videoSurface;
    private SearchKeys keyboard;
    private Future<?> groupJob, pageJob, detailJob, indexJob, filterJob;
    private Runnable detailLoad;
    private MediaItem selected;
    private String previewKey = "";
    private String location;
    private String groupId = "";
    private String query = "";
    private String returnKey = "";
    private String returnSeason = "";
    private int returnTop = LibraryStore.NO_TOP;
    private String inlineQuery = "";
    private String beforeFilterKey = "";
    private int beforeFilterTop = LibraryStore.NO_TOP;
    private List<MediaItem> inlineIndex;
    private int groupVersion, pageVersion, searchVersion, filterVersion, remaining, errors, sorting;
    private boolean stopped, closed, failed, restoreTitles, userMoved, loadingTitles, indexFailed;

    static void open(Context context, Section section) {
        context.startActivity(new Intent(context, LibraryActivity.class).putExtra("section", section.name()));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Views.keepTvLandscape(this);
        account = SourceAccount.load(this);
        section = Section.read(getIntent().getStringExtra("section"));
        series = MediaItem.fromJsonString(getIntent().getStringExtra("series"));
        if (account == null || (section == Section.SEASONS && series == null)) {
            finish();
            return;
        }
        store = new LibraryStore(this, account);
        watchHistory = store.recent();
        disk = new CatalogCache(this, account);
        catalog = new XtreamCatalog(account);
        artwork = new Artwork();
        location = section == Section.SEASONS ? "series/" + series.id : section.name();
        if (state != null) {
            query = state.getString("query", "");
            inlineQuery = state.getString("inlineQuery", "");
            beforeFilterKey = state.getString("beforeFilterKey", "");
            beforeFilterTop = state.getInt("beforeFilterTop", LibraryStore.NO_TOP);
            restoreTitles = state.getBoolean("titleFocus");
        }
        build();
        loadGroups();
        if (state != null && state.containsKey("keyboardDraft")) {
            String draft = state.getString("keyboardDraft", "");
            ui.post(() -> showKeyboard(draft));
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        saveCursor();
        out.putString("query", query);
        out.putString("inlineQuery", inlineQuery);
        out.putString("beforeFilterKey", beforeFilterKey);
        out.putInt("beforeFilterTop", beforeFilterTop);
        out.putBoolean("titleFocus", titles != null && (titles.hasFocus() || !returnKey.isEmpty()));
        if (keyboard != null && keyboard.getVisibility() == View.VISIBLE) {
            out.putString("keyboardDraft", keyboard.text());
        }
        super.onSaveInstanceState(out);
    }

    @Override protected void onStart() {
        super.onStart();
        stopped = false;
        scheduleImages();
    }

    @Override protected void onResume() {
        super.onResume();
        discardPreviewHandoff();
        if (openingWatch) {
            openingWatch = false;
            videoSurface.setVisibility(View.GONE);
            closePortraitPanel();
        }
        if (store == null) return;
        watchHistory = store.recent();
        refreshFavoriteKeys();
        rebuildServerGroups();
        if (!returnKey.isEmpty() && !groups.isEmpty()) {
            String key = returnKey;
            int top = returnTop;
            int season = groupIndex(returnSeason);
            returnKey = "";
            returnSeason = "";
            returnTop = LibraryStore.NO_TOP;
            if (section == Section.SEASONS && season >= 0 && !groupId.equals(groups.get(season).id)) {
                Group group = groups.get(season);
                store.rememberCursor(location, group.id, key, top);
                selectGroup(group, true);
            } else if (section == Section.CONTINUE || CONTINUE_GROUP.equals(groupId)) {
                display(localItems(), key, true, top);
            } else if (!items.isEmpty()) {
                titleAdapter.notifyDataSetChanged();
                moveToTitle(key, true, top);
            }
        }
        updateDetail();
        scheduleDetails();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode != WATCH && requestCode != WATCH_SERIES) || resultCode != RESULT_OK || data == null) return;
        MediaItem played = MediaItem.fromJsonString(data.getStringExtra(WatchActivity.EXTRA_PLAYED_ITEM));
        if (played == null) return;
        returnKey = requestCode == WATCH_SERIES && !played.seriesId.isEmpty()
                ? MediaItem.key(MediaItem.Kind.SERIES, played.seriesId) : played.key();
        if (section == Section.SEASONS && played.seriesId.equals(series.id)) returnSeason = played.season;
        if (inlineQuery.isEmpty()) {
            String group = groupId.isEmpty() ? store.group(location) : groupId;
            if (!returnSeason.isEmpty()) {
                group = returnSeason;
                store.rememberGroup(location, group);
            }
            store.rememberCursor(location, group, returnKey, returnTop);
        }
    }

    @Override protected void onPause() {
        saveCursor();
        clearPreview();
        super.onPause();
    }

    @Override protected void onStop() {
        stopped = true;
        discardPreviewHandoff();
        if (artwork != null) artwork.clearQueue();
        ui.removeCallbacks(visibleImages);
        imagesScheduled = false;
        cancelDetails();
        super.onStop();
    }

    @Override protected void onDestroy() {
        closed = true;
        discardPreviewHandoff();
        if (groupJob != null) groupJob.cancel(true);
        cancelPage();
        cancelSearch();
        cancelDetails();
        cancelFilter();
        if (indexJob != null) indexJob.cancel(true);
        if (artwork != null) artwork.close();
        io.shutdownNow();
        detailIo.shutdownNow();
        filterIo.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void build() {
        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(Views.gradient(this, 0xff14223e, Views.BACKGROUND, 0));
        boolean portrait = Views.portrait(this);
        boolean compact = Views.handheld(this) && getResources().getConfiguration().screenWidthDp < 920;
        int inset = compact ? 8 : 16;
        content = Views.column(this);
        Views.pad(content, inset, compact ? 8 : 12);
        stage.addView(content, new FrameLayout.LayoutParams(-1, -1));
        buildTabs(portrait);

        LinearLayout.LayoutParams bodySize = new LinearLayout.LayoutParams(-1, 0, 1);
        bodySize.topMargin = dp(11);
        int screen = getResources().getDisplayMetrics().widthPixels;
        int leftWidth = Math.max(dp(compact ? 96 : 132), Math.min(dp(compact ? 170 : 232), screen * 23 / 100));
        int rightWidth = Math.max(dp(compact ? 128 : 170), Math.min(dp(compact ? 240 : 360), screen * 32 / 100));
        LinearLayout left = pane();
        LinearLayout center = pane();
        LinearLayout right = pane();
        if (portrait) {
            content.addView(center, bodySize);
            buildPortraitPanels(stage, left, right, inset);
        } else {
            LinearLayout body = Views.row(this);
            content.addView(body, bodySize);
            addPane(body, left, leftWidth, 0);
            addPane(body, center, 0, 1);
            addPane(body, right, rightWidth, 0);
            left.addView(Views.title(this, groupHeading(), 17));
        }

        sidebar = Views.list(this, false);
        groupAdapter = new GroupAdapter();
        sidebar.setAdapter(groupAdapter);
        LinearLayout.LayoutParams groupSize = new LinearLayout.LayoutParams(-1, 0, 1);
        groupSize.topMargin = dp(10);
        left.addView(sidebar, groupSize);
        sidebar.setOnItemClickListener((p, v, position, id) -> commit(position));

        LinearLayout heading = Views.row(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        if (portrait) {
            header = Views.button(this, "▾  " + groupHeading(), false);
            header.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            header.setSingleLine(true);
            header.setOnClickListener(v -> showPortraitGroups());
        } else {
            header = Views.title(this, section.label, 19);
            header.setMaxLines(2);
        }
        header.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(header, new LinearLayout.LayoutParams(0, -2, 1));
        if (section != Section.SEARCH || portrait) {
            boolean global = section == Section.SEARCH;
            find = Views.button(this, global ? "Search" : "Find", false);
            find.setContentDescription(global ? "Search everything" : "Find in this section");
            find.setOnClickListener(v -> showKeyboard());
            LinearLayout.LayoutParams findSize = new LinearLayout.LayoutParams(-2, -2);
            if (portrait) findSize.leftMargin = dp(6);
            heading.addView(find, findSize);
        }
        sortButton = Views.button(this, "Sort", false);
        sortButton.setOnClickListener(v -> cycleSort());
        sortButton.setVisibility(section == Section.CONTINUE || section == Section.SEASONS ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams sortSize = new LinearLayout.LayoutParams(-2, -2);
        if (portrait) sortSize.leftMargin = dp(6);
        heading.addView(sortButton, sortSize);
        center.addView(heading);
        status = Views.text(this, "", 13, Views.MUTED);
        status.setMaxLines(2);
        if (portrait) status.setVisibility(View.GONE);
        Views.add(center, status, 6);

        titles = Views.list(this, true);
        titleAdapter = new TitleAdapter();
        titles.setAdapter(titleAdapter);
        LinearLayout.LayoutParams listSize = new LinearLayout.LayoutParams(-1, 0, 1);
        listSize.topMargin = dp(8);
        center.addView(titles, listSize);
        titles.setOnItemClickListener((p, v, position, id) -> openSelected(position));
        titles.setOnItemLongClickListener((p, v, position, id) -> {
            if (position >= 0 && position < items.size()) toggleFavorite(items.get(position));
            return true;
        });
        titles.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int position, long id) {
                // Keep the detail actions tied to the active title when a list layout changes selection in the background.
                if (titles.hasFocus() && position >= 0 && position < items.size() && items.get(position) != selected) {
                    choose(items.get(position));
                }
            }

            @Override public void onNothingSelected(AdapterView<?> p) {
                if (items.isEmpty()) choose(null);
            }
        });
        titles.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView list, int state) { scheduleImages(); }

            @Override public void onScroll(AbsListView list, int first, int visible, int total) { scheduleImages(); }
        });
        buildDetail(right, portrait ? screen - dp(inset * 2) : rightWidth);
        if (!portrait) {
            sidebar.setNextFocusRightId(titles.getId());
            titles.setNextFocusLeftId(sidebar.getId());
            titles.setNextFocusRightId(action.getId());
            action.setNextFocusLeftId(titles.getId());
            resumeEpisode.setNextFocusLeftId(titles.getId());
            favorite.setNextFocusLeftId(titles.getId());
            fullScreen.setNextFocusLeftId(titles.getId());
        }
        if (find != null) {
            find.setNextFocusDownId(titles.getId());
            titles.setNextFocusUpId(find.getId());
        }
        if (tab != null) {
            sidebar.setNextFocusUpId(tab.getId());
            if (find == null) titles.setNextFocusUpId(tab.getId());
            else find.setNextFocusUpId(tab.getId());
            tab.setNextFocusDownId(sidebar.getId());
        }
        keyboard = new SearchKeys(this, this::search, this::hideKeyboard, this::editInline);
        stage.addView(keyboard, new FrameLayout.LayoutParams(-1, -1));
        setContentView(stage);
    }

    private String groupHeading() {
        if (section == Section.SEASONS) return "Seasons";
        return section.kind != null ? "Categories" : "Filter";
    }

    private void updateGroupHeading(String title) {
        if (portraitGroups == null) {
            header.setText(section == Section.SEASONS ? title : section.label + " / " + title);
        } else {
            header.setText("▾  " + title);
            header.setContentDescription(groupHeading() + ", " + title);
        }
    }

    private void buildTabs(boolean portrait) {
        LinearLayout tabs = Views.row(this);
        TextView back = Views.button(this, "‹", false);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> onBackPressed());
        tabs.addView(back, new LinearLayout.LayoutParams(dp(Views.handheld(this) ? 48 : 40), -2));
        if (section == Section.SEASONS || portrait) {
            TextView title = Views.title(this, section == Section.SEASONS ? series.title : section.label, portrait ? 20 : 22);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setPadding(dp(12), 0, portrait ? dp(8) : 0, 0);
            tabs.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
            if (!portrait) tab = back;
            if (portrait && section != Section.SEASONS) {
                TextView sections = Views.button(this, "Sections", false);
                sections.setOnClickListener(this::showSections);
                tabs.addView(sections, new LinearLayout.LayoutParams(-2, -2));
            }
        } else {
            for (Section entry : TABS) {
                String label = entry == Section.CONTINUE ? "Continue" : entry.label;
                TextView button = Views.button(this, label, entry == section);
                button.setContentDescription(entry.label);
                button.setOnClickListener(v -> switchSection(entry));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
                size.leftMargin = dp(5);
                tabs.addView(button, size);
                if (entry == section) tab = button;
            }
        }
        content.addView(tabs, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showSections(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        for (Section entry : TABS) {
            menu.getMenu().add(entry.label).setOnMenuItemClickListener(item -> {
                switchSection(entry);
                return true;
            });
        }
        menu.show();
    }

    private void buildPortraitPanels(FrameLayout stage, LinearLayout left, LinearLayout right, int inset) {
        portraitPanels = new FrameLayout(this);
        portraitPanels.setBackgroundColor(0xcc080e19);
        portraitPanels.setVisibility(View.GONE);
        portraitPanels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        portraitPanels.setOnClickListener(v -> closePortraitPanel());
        stage.addView(portraitPanels, new FrameLayout.LayoutParams(-1, -1));
        portraitGroups = left;
        portraitDetails = right;
        int height = getResources().getDisplayMetrics().heightPixels;
        addPortraitPanel(left, groupHeading(), Math.min(dp(448), height * 3 / 5), inset);
        addPortraitPanel(right, "Details", Math.min(dp(640), height * 3 / 4), inset);
    }

    private void addPortraitPanel(LinearLayout panel, String label, int height, int inset) {
        panel.setClickable(true);
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout bar = Views.row(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(Views.title(this, label, 17), new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = Views.button(this, "Close", false);
        close.setOnClickListener(v -> closePortraitPanel());
        bar.addView(close, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM);
        size.setMargins(dp(inset), 0, dp(inset), dp(inset));
        portraitPanels.addView(panel, size);
        panel.setVisibility(View.GONE);
    }

    private void showPortraitGroups() {
        showPortraitPanel(portraitGroups);
        focusGroup();
    }

    private void showPortraitPanel(LinearLayout panel) {
        if (portraitPanels.getVisibility() != View.VISIBLE) focusBeforePanel = getCurrentFocus();
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        portraitGroups.setVisibility(panel == portraitGroups ? View.VISIBLE : View.GONE);
        portraitDetails.setVisibility(panel == portraitDetails ? View.VISIBLE : View.GONE);
        portraitPanels.setVisibility(View.VISIBLE);
    }

    private void closePortraitPanel() {
        if (portraitPanels == null || portraitPanels.getVisibility() != View.VISIBLE) return;
        portraitPanels.setVisibility(View.GONE);
        if (!previewKey.isEmpty()) {
            clearPreview();
            updateDetail();
        }
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        content.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (focusBeforePanel != null) focusBeforePanel.requestFocus();
        focusBeforePanel = null;
    }

    private LinearLayout pane() {
        LinearLayout pane = Views.column(this);
        pane.setBackground(Views.rounded(this, Views.PANEL, 12, Views.EDGE));
        Views.pad(pane, 10, 10);
        return pane;
    }

    private void addPane(LinearLayout body, LinearLayout pane, int dimension, float weight) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dimension, -1, weight);
        if (body.getChildCount() > 0) size.leftMargin = dp(9);
        body.addView(pane, size);
    }

    private void buildDetail(LinearLayout pane, int width) {
        detailScroll = new ScrollView(this);
        detailScroll.setFillViewport(false);
        detailScroll.setFocusable(false);
        detailScroll.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams scrollSize = new LinearLayout.LayoutParams(-1, 0, 1);
        if (portraitDetails != null) scrollSize.topMargin = dp(8);
        pane.addView(detailScroll, scrollSize);
        LinearLayout detail = Views.column(this);
        detailScroll.addView(detail, new ScrollView.LayoutParams(-1, -2));
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(Views.gradient(this, 0xff253e64, 0xff161e34, 8));
        int imageHeight = Math.max(dp(95), (width - dp(20)) * 9 / 16);
        if (portraitDetails != null) imageHeight = Math.min(imageHeight, dp(224));
        detail.addView(hero, new LinearLayout.LayoutParams(-1, imageHeight));
        detailImage = new ImageView(this);
        detailImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hero.addView(detailImage, new FrameLayout.LayoutParams(-1, -1));
        videoSurface = new FrameLayout(this);
        videoSurface.setBackgroundColor(0xff000000);
        videoSurface.setVisibility(View.GONE);
        hero.addView(videoSurface, new FrameLayout.LayoutParams(-1, -1));
        previewState = Views.text(this, "", 13, Views.WHITE);
        previewState.setGravity(Gravity.CENTER);
        previewState.setVisibility(View.GONE);
        Views.pad(previewState, 6, 6);
        hero.addView(previewState, new FrameLayout.LayoutParams(-1, -1));
        detailType = Views.text(this, "", 13, Views.GOLD);
        Views.add(detail, detailType, 9);
        detailTitle = Views.title(this, "Select a title", 21);
        Views.add(detail, detailTitle, 6);
        detailMeta = Views.text(this, "", 13, Views.GOLD);
        Views.add(detail, detailMeta, 6);
        detailResume = Views.text(this, "", 13, Views.GOLD);
        Views.add(detail, detailResume, 9);
        detailProgress = Views.addWatchProgress(detail, 6);
        resumeEpisode = Views.button(this, "Resume episode", true);
        resumeEpisode.setOnClickListener(v -> {
            if (selected == null || selected.kind != MediaItem.Kind.SERIES) return;
            MediaItem episode = watchedEpisode(selected);
            if (episode != null && store.position(episode) > 0L) play(episode, selected.key(), WATCH_SERIES);
        });
        Views.add(detail, resumeEpisode, 10);
        action = Views.button(this, "Play", true);
        action.setOnClickListener(v -> {
            if (selected != null) activate(selected);
        });
        Views.add(detail, action, 10);
        fullScreen = Views.button(this, "Full screen", false);
        fullScreen.setOnClickListener(v -> {
            if (selected != null) play(selected);
        });
        Views.add(detail, fullScreen, 6);
        favorite = Views.button(this, "Add to favorites", false);
        favorite.setOnClickListener(v -> {
            if (selected != null) toggleFavorite(selected);
        });
        Views.add(detail, favorite, 6);
        detailText = Views.text(this, "", 14, Views.MUTED);
        Views.add(detail, detailText, 10);
        updateDetail();
    }

    private void loadGroups() {
        if (groupJob != null) groupJob.cancel(true);
        int token = ++groupVersion;
        if (section.kind != null || section == Section.SEASONS) {
            if (groups.isEmpty()) setStatusText(section == Section.SEASONS ? "Loading seasons…" : "Loading categories…");
            groupJob = io.submit(() -> {
                if (section.kind != null) {
                    List<Group> saved = disk.groups(section.kind);
                    if (saved != null) ui.post(() -> acceptServerGroups(token, saved));
                }
                if (Thread.currentThread().isInterrupted()) return;
                try {
                    if (section == Section.SEASONS) {
                        XtreamCatalog.Show loaded = catalog.series(series.id);
                        List<Group> seasons = new ArrayList<>();
                        for (XtreamCatalog.Season season : loaded.seasons) {
                            seasons.add(new Group(season.number, season.title));
                        }
                        ui.post(() -> {
                            if (!closed && token == groupVersion) {
                                show = loaded;
                                setGroups(seasons);
                            }
                        });
                    } else {
                        List<Group> loaded = catalog.groups(section.kind);
                        ui.post(() -> acceptServerGroups(token, loaded));
                        disk.saveGroups(section.kind, loaded);
                    }
                } catch (Exception error) {
                    ui.post(() -> {
                        if (!closed && token == groupVersion && serverGroups == null) {
                            setGroups(Collections.singletonList(new Group(RETRY, "Retry")));
                            setStatusText(portraitGroups == null ? "Couldn't load the library. Press OK to retry."
                                    : "Couldn't load the library. Select Retry in " + groupHeading() + ".");
                        }
                    });
                }
            });
            return;
        }
        List<Group> filters = new ArrayList<>();
        filters.add(new Group(ALL, "All"));
        if (section != Section.CONTINUE) filters.add(new Group(MediaItem.Kind.LIVE.name(), "Live TV"));
        filters.add(new Group(MediaItem.Kind.MOVIE.name(), "Movies"));
        filters.add(section == Section.CONTINUE
                ? new Group(MediaItem.Kind.EPISODE.name(), "Episodes")
                : new Group(MediaItem.Kind.SERIES.name(), "Series"));
        setGroups(filters);
        if (section == Section.SEARCH) {
            if (query.isEmpty()) ui.post(this::showKeyboard);
            else search(query);
        }
    }

    private void acceptServerGroups(int token, List<Group> loaded) {
        if (closed || token != groupVersion) return;
        serverGroups = loaded.isEmpty()
                ? Collections.singletonList(new Group(ALL, "All " + section.label)) : loaded;
        rebuildServerGroups();
    }

    private void rebuildServerGroups() {
        if (serverGroups == null) return;
        List<Group> available = new ArrayList<>();
        if (FAVORITES_GROUP.equals(groupId) || !sectionItems(store.favorites(), false).isEmpty()) {
            available.add(new Group(FAVORITES_GROUP, "Favorites"));
        }
        if (CONTINUE_GROUP.equals(groupId) || !sectionItems(watchHistory, true).isEmpty()) {
            available.add(new Group(CONTINUE_GROUP, "Continue watching"));
        }
        available.addAll(serverGroups);
        setGroups(available);
    }

    private void setGroups(List<Group> incoming) {
        int hovered = sidebar.getSelectedItemPosition();
        String hoveredId = hovered >= 0 && hovered < groups.size() ? groups.get(hovered).id : groupId;
        boolean same = groups.size() == incoming.size();
        for (int i = 0; same && i < groups.size(); i++) {
            Group a = groups.get(i);
            Group b = incoming.get(i);
            same = a.id.equals(b.id) && a.title.equals(b.title);
        }
        if (same && !groups.isEmpty()) return;
        groups.clear();
        groups.addAll(incoming);
        groupAdapter.notifyDataSetChanged();
        if (groups.isEmpty()) {
            setStatusText(section == Section.SEASONS ? "No episodes are available for this series." : "No groups available.");
            return;
        }
        int current = groupIndex(groupId);
        if (current >= 0) {
            int focus = groupIndex(hoveredId);
            sidebar.setSelection(focus >= 0 ? focus : current);
            return;
        }
        int restore = groupIndex(store.group(location));
        if (restore < 0) restore = serverGroups == null ? 0 : groupIndex(serverGroups.get(0).id);
        if (!userMoved || getCurrentFocus() == null) sidebar.requestFocus();
        sidebar.setSelection(restore);
        Group group = groups.get(restore);
        if (!RETRY.equals(group.id)) selectGroup(group, restoreTitles && !userMoved);
        restoreTitles = false;
    }

    private int groupIndex(String id) {
        for (int i = 0; i < groups.size(); i++) {
            if (id.equals(groups.get(i).id)) return i;
        }
        return -1;
    }

    private void commit(int position) {
        if (position < 0 || position >= groups.size()) return;
        Group group = groups.get(position);
        closePortraitPanel();
        if (RETRY.equals(group.id)) {
            loadGroups();
        } else if (group.id.equals(groupId) && !items.isEmpty() && !failed) {
            if (portraitGroups != null) return;
            if (!inlineQuery.isEmpty()) moveToTitle(currentKey(), true, LibraryStore.NO_TOP);
            else {
                String key = store.cursor(location, groupId);
                moveToTitle(key, true, store.cursorTop(location, groupId, key));
            }
        } else {
            selectGroup(group, true);
        }
    }

    private void selectGroup(Group group, boolean enter) {
        String oldKey = currentKey();
        boolean changed = !group.id.equals(groupId);
        if (changed) {
            saveCursor();
            if (!groupId.isEmpty()) dropInline();
        }
        clearPreview();
        cancelPage();
        groupId = group.id;
        store.rememberGroup(location, groupId);
        groupAdapter.notifyDataSetChanged();
        updateGroupHeading(group.title);
        String cursor = store.cursor(location, groupId);
        if (cursor.isEmpty() && groupId.equals(ALL) && section == Section.SEARCH) cursor = oldKey;
        int top = store.cursorTop(location, groupId, cursor);
        if (section.kind == null || isShortcut()) {
            display(localItems(), cursor, enter, top);
            return;
        }
        String requested = groupId;
        String restore = cursor;
        loadingTitles = true;
        List<MediaItem> cached = categoryCache.get(requested);
        boolean alreadyShown = !changed && !groupItems.isEmpty();
        if (!alreadyShown) {
            display(cached == null ? Collections.emptyList() : cached, restore, enter && cached != null, top);
        } else if (enter) {
            moveToTitle(currentKey(), true, titleTop(currentKey()));
        }
        updateStatus();
        int token = pageVersion;
        pageJob = io.submit(() -> {
            if (cached == null && !alreadyShown) {
                List<MediaItem> saved = disk.titles(section.kind, requested);
                if (saved != null) ui.post(() -> acceptTitles(token, requested, saved, restore, top, enter, false));
            }
            if (Thread.currentThread().isInterrupted()) return;
            try {
                List<MediaItem> loaded = catalog.items(section.kind, ALL.equals(requested) ? null : requested);
                ui.post(() -> acceptTitles(token, requested, loaded, restore, top, enter, true));
                disk.saveTitles(section.kind, requested, loaded);
            } catch (Exception error) {
                ui.post(() -> {
                    if (closed || token != pageVersion) return;
                    loadingTitles = false;
                    failed = true;
                    updateStatus();
                });
            }
        });
    }

    private void acceptTitles(int token, String requested, List<MediaItem> loaded, String restore,
                              int savedTop, boolean enter, boolean refreshed) {
        if (closed || token != pageVersion) return;
        loadingTitles = !refreshed;
        if (loaded.size() <= 2500) categoryCache.put(requested, loaded);
        if (refreshed && groupItems.equals(loaded)) {
            updateStatus();
            return;
        }
        String key = groupItems.isEmpty() ? restore : currentKey();
        int top = groupItems.isEmpty() ? savedTop : titleTop(key);
        boolean focus = titles.hasFocus() || (groupItems.isEmpty() && enter && sidebarAt(requested));
        display(loaded, key, focus, top);
    }

    private boolean isShortcut() {
        return FAVORITES_GROUP.equals(groupId) || CONTINUE_GROUP.equals(groupId);
    }

    private void cancelPage() {
        ++pageVersion;
        if (pageJob != null) pageJob.cancel(true);
        pageJob = null;
        loadingTitles = false;
        failed = false;
    }

    private List<MediaItem> sectionItems(List<MediaItem> stored, boolean continueWatching) {
        List<MediaItem> scoped = new ArrayList<>();
        MediaItem.Kind expected = continueWatching && section.kind == MediaItem.Kind.SERIES
                ? MediaItem.Kind.EPISODE : section.kind;
        for (MediaItem item : stored) {
            if (item.kind == expected) scoped.add(item);
        }
        return scoped;
    }

    private List<MediaItem> localItems() {
        List<MediaItem> matches = new ArrayList<>();
        if (section == Section.SEASONS && show != null) {
            for (XtreamCatalog.Season season : show.seasons) {
                if (groupId.equals(season.number)) return season.episodes;
            }
        } else if (section == Section.SEARCH) {
            for (MediaItem.Kind kind : SEARCH_KINDS) {
                if (results.containsKey(kind) && (ALL.equals(groupId) || kind.name().equals(groupId))) {
                    matches.addAll(results.get(kind));
                }
            }
        } else if (isShortcut()) {
            boolean recent = CONTINUE_GROUP.equals(groupId);
            return sectionItems(recent ? watchHistory : store.favorites(), recent);
        } else {
            List<MediaItem> stored = section == Section.FAVORITES ? store.favorites() : watchHistory;
            for (MediaItem item : stored) {
                if (ALL.equals(groupId) || item.kind.name().equals(groupId)) matches.add(item);
            }
        }
        return matches;
    }

    private void display(List<MediaItem> list, String key, boolean focus) {
        display(list, key, focus, LibraryStore.NO_TOP);
    }

    private void display(List<MediaItem> list, String key, boolean focus, int top) {
        groupItems = list;
        if (inlineQuery.isEmpty()) render(list, key, focus, top);
        else {
            loadInlineIndex();
            scheduleFilter();
        }
    }

    private void render(List<MediaItem> list, String key, boolean focus, int top) {
        sourceOrder = list;
        artwork.clearQueue();
        items.clear();
        items.addAll(sourceOrder);
        orderTitles();
        titleAdapter.notifyDataSetChanged();
        if (items.isEmpty()) choose(null);
        else moveToTitle(key, focus, top);
        updateStatus();
        scheduleImages();
    }

    private void updateStatus() {
        if (!inlineQuery.isEmpty()) {
            String more = indexJob != null ? "  ·  Reading section titles…"
                    : indexFailed ? "  ·  Saved group only" : "";
            setStatusText(items.size() + " matches  ·  " + inlineQuery + more);
        } else if (section == Section.SEARCH) {
            if (query.isEmpty()) setStatusText("Search titles across Live TV, Movies and Series.");
            else if (remaining > 0) setStatusText("Searching…  " + items.size() + " found");
            else if (errors == SEARCH_KINDS.length) setStatusText("Search unavailable. Open Search to retry.");
            else setStatusText(items.size() + (resultsWereLimited() ? "+" : "") + " found  ·  " + query
                    + (errors > 0 ? "  ·  Some sections unavailable" : ""));
        } else if (loadingTitles) {
            setStatusText(items.isEmpty() ? "Loading titles…" : items.size() + " titles  ·  Refreshing…");
        } else if (failed) {
            if (!items.isEmpty()) setStatusText(items.size() + " saved titles  ·  Refresh unavailable");
            else setStatusText(portraitGroups == null ? "Couldn't load this group. Press OK to retry."
                    : "Couldn't load this group. Select it again to retry.");
        } else if (items.isEmpty()) {
            if (section == Section.FAVORITES || FAVORITES_GROUP.equals(groupId)) {
                setStatusText(portraitGroups == null ? "Hold OK on a title to add it here."
                        : "Touch and hold a title to add it here.");
            } else setStatusText(section == Section.CONTINUE || CONTINUE_GROUP.equals(groupId)
                    ? "Movies and episodes you've started appear here." : "No titles in this group.");
        } else {
            setStatusText(portraitGroups == null ? items.size() + " titles" : "");
        }
    }

    private void setStatusText(String message) {
        status.setText(message);
        if (portraitGroups != null) status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private int titleIndex(String key) {
        if (!key.isEmpty()) {
            for (int i = 0; i < items.size(); i++) {
                if (key.equals(items.get(i).key())) return i;
            }
        }
        return -1;
    }

    private int titleTop(String key) {
        int index = titleIndex(key);
        int child = index - titles.getFirstVisiblePosition();
        if (index < 0 || child < 0 || child >= titles.getChildCount()) return LibraryStore.NO_TOP;
        return titles.getChildAt(child).getTop() - titles.getListPaddingTop();
    }

    private void moveToTitle(String key, boolean focus) {
        moveToTitle(key, focus, LibraryStore.NO_TOP);
    }

    private void moveToTitle(String key, boolean focus, int top) {
        if (items.isEmpty()) return;
        int index = titleIndex(key);
        if (focus && keyboard.getVisibility() != View.VISIBLE) titles.requestFocus();
        if (index >= 0 && top != LibraryStore.NO_TOP) titles.setSelectionFromTop(index, top);
        else titles.setSelection(Math.max(0, index));
        choose(items.get(Math.max(0, index)));
    }

    private boolean resultsWereLimited() {
        if (ALL.equals(groupId)) return !limitedResults.isEmpty();
        for (MediaItem.Kind kind : limitedResults) {
            if (kind.name().equals(groupId)) return true;
        }
        return false;
    }

    private void cycleSort() {
        String key = currentKey();
        sorting = (sorting + 1) % 3;
        sortButton.setText(sorting == 1 ? "A–Z" : sorting == 2 ? "Newest" : "Sort");
        items.clear();
        items.addAll(sourceOrder);
        orderTitles();
        titleAdapter.notifyDataSetChanged();
        moveToTitle(key, false);
    }

    private void orderTitles() {
        if (sorting == 1) {
            Collections.sort(items, (first, second) -> first.title.compareToIgnoreCase(second.title));
        } else if (sorting == 2) {
            Collections.sort(items, (first, second) -> Long.compare(second.added, first.added));
        }
    }

    private void switchSection(Section next) {
        if (section == next) {
            if (next == Section.SEARCH) showKeyboard();
            else if (portraitGroups != null) showPortraitGroups();
            else sidebar.requestFocus();
            return;
        }
        saveCursor();
        clearPreview();
        open(this, next);
        if (next != Section.SEARCH) finish();
    }

    private void showKeyboard() {
        showKeyboard(section == Section.SEARCH ? query : inlineQuery);
    }

    private void showKeyboard(String text) {
        if (closed) return;
        closePortraitPanel();
        clearPreview();
        boolean inline = section != Section.SEARCH;
        if (inline && inlineQuery.isEmpty()) {
            beforeFilterKey = currentKey();
            beforeFilterTop = titleTop(beforeFilterKey);
            indexFailed = false;
        }
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        keyboard.open(text, inline);
    }

    private void hideKeyboard() {
        keyboard.dismiss();
        content.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (!items.isEmpty()) {
            String selectedKey = currentKey();
            moveToTitle(selectedKey, true, titleTop(selectedKey));
        } else if (find != null) find.requestFocus();
        else sidebar.requestFocus();
    }

    private void editInline(String value) {
        inlineQuery = value.trim();
        if (inlineQuery.isEmpty()) {
            cancelFilter();
            render(groupItems, beforeFilterKey, false, beforeFilterTop);
        } else {
            loadInlineIndex();
            scheduleFilter();
        }
    }

    private void loadInlineIndex() {
        if (section.kind == null || isShortcut() || ALL.equals(groupId)
                || inlineIndex != null || indexJob != null || indexFailed) return;
        indexJob = io.submit(() -> {
            List<MediaItem> loaded;
            try {
                loaded = catalog.items(section.kind, null);
            } catch (Exception ignored) {
                loaded = null;
            }
            List<MediaItem> index = loaded;
            ui.post(() -> {
                if (closed) return;
                indexJob = null;
                inlineIndex = index;
                indexFailed = index == null;
                if (!inlineQuery.isEmpty()) scheduleFilter();
            });
        });
    }

    private void scheduleFilter() {
        cancelFilter();
        ui.postDelayed(filterTitles, 90L);
    }

    private void filterInline() {
        if (closed || inlineQuery.isEmpty()) return;
        String normalized = XtreamCatalog.normalize(inlineQuery);
        String[] tokens = normalized.isEmpty() ? new String[0] : normalized.split(" ");
        List<MediaItem> source = inlineIndex != null && !isShortcut() ? inlineIndex : groupItems;
        int token = filterVersion;
        filterJob = filterIo.submit(() -> {
            List<MediaItem> matches = new ArrayList<>();
            for (MediaItem item : source) {
                if (Thread.currentThread().isInterrupted()) return;
                if (XtreamCatalog.containsTokens(item.normalizedTitle(), tokens)) matches.add(item);
            }
            ui.post(() -> {
                if (closed || token != filterVersion) return;
                String key = currentKey();
                render(matches, key, titles.hasFocus(), titleTop(key));
            });
        });
    }

    private void cancelFilter() {
        ++filterVersion;
        ui.removeCallbacks(filterTitles);
        if (filterJob != null) filterJob.cancel(true);
        filterJob = null;
    }

    private void dropInline() {
        cancelFilter();
        inlineQuery = "";
    }

    private void search(String text) {
        cancelSearch();
        query = text;
        remaining = SEARCH_KINDS.length;
        errors = 0;
        limitedResults.clear();
        results.clear();
        groupId = ALL;
        sidebar.setSelection(0);
        groupAdapter.notifyDataSetChanged();
        if (portraitGroups == null) header.setText("Search everything");
        else updateGroupHeading("All");
        display(Collections.emptyList(), "", false);
        hideKeyboard();
        int token = searchVersion;
        for (MediaItem.Kind kind : SEARCH_KINDS) {
            Future<?> job = io.submit(() -> {
                try {
                    List<MediaItem> found = catalog.search(kind, text, SEARCH_LIMIT + 1);
                    ui.post(() -> acceptSearch(token, kind, found));
                } catch (Exception error) {
                    ui.post(() -> acceptSearch(token, kind, null));
                }
            });
            searchJobs.add(job);
        }
    }

    private void acceptSearch(int token, MediaItem.Kind kind, List<MediaItem> found) {
        if (closed || token != searchVersion) return;
        --remaining;
        if (found == null) {
            ++errors;
        } else {
            if (found.size() > SEARCH_LIMIT) limitedResults.add(kind);
            results.put(kind, found.subList(0, Math.min(found.size(), SEARCH_LIMIT)));
        }
        String key = currentKey();
        boolean enter = remaining == 0 && sidebar.hasFocus() && ALL.equals(groupId);
        display(localItems(), key, enter || titles.hasFocus());
    }

    private void cancelSearch() {
        ++searchVersion;
        for (Future<?> job : searchJobs) job.cancel(true);
        searchJobs.clear();
    }

    private void refreshFavoriteKeys() {
        favorites.clear();
        for (MediaItem item : store.favorites()) favorites.add(item.key());
    }

    private MediaItem favoriteTarget(MediaItem item) {
        return item.kind == MediaItem.Kind.EPISODE ? series : item;
    }

    private void toggleFavorite(MediaItem item) {
        MediaItem target = favoriteTarget(item);
        if (target == null) return;
        boolean added = !favorites.contains(target.key());
        boolean changed = store.setFavorite(target, added);
        refreshFavoriteKeys();
        rebuildServerGroups();
        if (changed) {
            Toast.makeText(this, added ? "Added to favorites" : "Removed from favorites", Toast.LENGTH_SHORT).show();
        }
        if (section == Section.FAVORITES || FAVORITES_GROUP.equals(groupId)) {
            if (changed && !added) closePortraitPanel();
            display(localItems(), item.key(), titles.hasFocus(), titleTop(item.key()));
        } else titleAdapter.notifyDataSetChanged();
        updateDetail();
    }

    private void choose(MediaItem item) {
        String previous = currentKey();
        if (previous.equals(item == null ? "" : item.key())) {
            selected = item;
            updateDetail();
            return;
        }
        clearPreview();
        cancelDetails();
        selected = item;
        updateDetail();
        scheduleDetails();
    }

    private void updateDetail() {
        if (detailTitle == null) return;
        if (selected == null) {
            detailType.setText("");
            detailMeta.setVisibility(View.GONE);
            updateWatchProgress(null);
            detailTitle.setText(section == Section.SEASONS && series != null ? series.title : "Select a title");
            detailText.setText(show == null ? "" : show.description);
            detailText.setTag(null);
            artwork.setTarget(detailImage, show == null ? "" : show.image);
            scheduleImages();
            action.setVisibility(View.GONE);
            favorite.setVisibility(View.GONE);
            fullScreen.setVisibility(View.GONE);
            return;
        }
        MediaItem item = selected;
        detailType.setText(item.kind == MediaItem.Kind.EPISODE
                ? "Season " + item.season + "  ·  Episode " + item.number : Section.label(item.kind));
        detailTitle.setText(item.title);
        long position = updateWatchProgress(item);
        if (item.kind == MediaItem.Kind.LIVE) {
            detailMeta.setVisibility(View.GONE);
            if (!item.key().equals(detailText.getTag())) {
                detailText.setText(portraitDetails == null ? "OK to preview. Press OK again for full screen." : "");
                detailText.setTag(null);
            }
        } else {
            MediaItem.Facts info = item.facts;
            MediaItem.Facts fetched = facts.get(item.key());
            if (fetched != null) info = fetched.withFallback(info);
            if (item.kind == MediaItem.Kind.EPISODE && show != null) info = info.withFallback(show.facts);
            String summary = info.label();
            detailMeta.setText(summary);
            detailMeta.setVisibility(summary.isEmpty() ? View.GONE : View.VISIBLE);
            String story = info.plot;
            if (!info.cast.isEmpty()) story += (story.isEmpty() ? "" : "\n\n") + "Cast  " + info.cast;
            detailText.setText(story);
            detailText.setTag(null);
        }
        artwork.setTarget(detailImage, item.image);
        scheduleImages();
        action.setVisibility(View.VISIBLE);
        action.setText(item.kind == MediaItem.Kind.LIVE
                ? (previewKey.equals(item.key()) ? "Full screen" : "Preview")
                : item.kind == MediaItem.Kind.SERIES ? "Open seasons" : position > 0 ? "Resume" : "Play");
        fullScreen.setVisibility(item.kind == MediaItem.Kind.LIVE && !previewKey.equals(item.key()) ? View.VISIBLE : View.GONE);
        MediaItem target = favoriteTarget(item);
        favorite.setVisibility(target != null ? View.VISIBLE : View.GONE);
        if (target != null) favorite.setText(favorites.contains(target.key()) ? "Remove favorite"
                : item.kind == MediaItem.Kind.EPISODE ? "Favorite series" : "Add to favorites");
    }

    private long updateWatchProgress(MediaItem item) {
        boolean isSeries = item != null && item.kind == MediaItem.Kind.SERIES;
        MediaItem target = isSeries ? watchedEpisode(item) : item;
        long position = target == null || target.kind == MediaItem.Kind.LIVE ? 0L : store.position(target);
        long duration = position > 0L ? store.duration(target) : 0L;
        if (position > 0L) {
            String prefix = isSeries ? target.episodeLabel() + "  ·  " : "";
            detailResume.setText(prefix + "Resume at " + Views.time(position)
                    + (duration > 0L ? " / " + Views.time(duration) : ""));
        }
        detailResume.setVisibility(position > 0L ? View.VISIBLE : View.GONE);
        Views.showWatchProgress(detailProgress, position, duration);
        boolean resumeSeries = isSeries && position > 0L;
        resumeEpisode.setVisibility(resumeSeries ? View.VISIBLE : View.GONE);
        resumeEpisode.setNextFocusDownId(action.getId());
        action.setNextFocusUpId(resumeSeries ? resumeEpisode.getId() : View.NO_ID);
        if (portraitDetails == null) titles.setNextFocusRightId(item == null ? View.NO_ID : detailAction().getId());
        return position;
    }

    private MediaItem watchedEpisode(MediaItem series) {
        for (MediaItem item : watchHistory) {
            if (item.kind == MediaItem.Kind.EPISODE && series.id.equals(item.seriesId) && store.position(item) > 0L) {
                return item;
            }
        }
        return null;
    }

    private TextView detailAction() {
        return resumeEpisode.getVisibility() == View.VISIBLE ? resumeEpisode : action;
    }

    private void scheduleDetails() {
        if (closed || stopped || selected == null || detailLoad != null || detailJob != null) return;
        MediaItem item = selected;
        boolean live = item.kind == MediaItem.Kind.LIVE;
        if (live && item.key().equals(detailText.getTag())) return;
        if (!live && (item.kind == MediaItem.Kind.EPISODE || facts.get(item.key()) != null
                || (!item.facts.plot.isEmpty() && !item.facts.cast.isEmpty() && !item.facts.year.isEmpty()))) return;
        detailLoad = () -> {
            detailLoad = null;
            detailJob = detailIo.submit(() -> {
                try {
                    if (live) {
                        List<XtreamCatalog.Programme> guide = catalog.guide(item.id);
                        ui.post(() -> acceptGuide(item, guide));
                    } else {
                        MediaItem.Facts loaded = catalog.details(item);
                        ui.post(() -> {
                            if (closed || stopped || !item.key().equals(currentKey())) return;
                            facts.put(item.key(), loaded);
                            updateDetail();
                        });
                    }
                } catch (Exception ignored) {
                }
            });
        };
        ui.postDelayed(detailLoad, 410L);
    }

    private void acceptGuide(MediaItem item, List<XtreamCatalog.Programme> guide) {
        if (closed || stopped || !item.key().equals(currentKey()) || guide.isEmpty()) return;
        StringBuilder programme = new StringBuilder();
        for (int i = 0; i < guide.size(); i++) {
            XtreamCatalog.Programme entry = guide.get(i);
            if (i > 0) programme.append("\n");
            programme.append(i == 0 ? "Now  " : "Next  ").append(entry.time).append("  ").append(entry.title);
        }
        detailText.setText(programme);
        detailText.setTag(item.key());
    }

    private void cancelDetails() {
        if (detailLoad != null) ui.removeCallbacks(detailLoad);
        if (detailJob != null) detailJob.cancel(true);
        detailLoad = null;
        detailJob = null;
    }

    private void openSelected(int position) {
        if (openingWatch || position < 0 || position >= items.size()) return;
        MediaItem item = items.get(position);
        if (portraitDetails != null && item.kind == MediaItem.Kind.LIVE) showPortraitDetails(item);
        else choose(item);
        activate(item);
    }

    private void showPortraitDetails(MediaItem item) {
        choose(item);
        showPortraitPanel(portraitDetails);
        detailScroll.scrollTo(0, 0);
        detailAction().requestFocus();
    }

    private void activate(MediaItem item) {
        if (openingWatch) return;
        if (item.kind == MediaItem.Kind.LIVE && !previewKey.equals(item.key())) {
            if (preview == null) {
                preview = new Playback(videoSurface, true, new Playback.Listener() {
                    @Override public void onPlaying() { previewState.setVisibility(View.GONE); }
                    @Override public void onFinished() { previewUnavailable(); }
                    @Override public void onWaitingForConnection(long position, long duration) {
                        previewState.setText("Waiting for connection…");
                        previewState.setVisibility(View.VISIBLE);
                    }
                    @Override public void onUnavailable() { previewUnavailable(); }
                });
            }
            previewKey = item.key();
            videoSurface.setVisibility(View.VISIBLE);
            previewState.setText("Tuning preview…");
            previewState.setVisibility(View.VISIBLE);
            preview.start(account, item, 0L);
            updateDetail();
        } else if (item.kind == MediaItem.Kind.SERIES) {
            returnKey = item.key();
            returnTop = titleTop(returnKey);
            saveCursor();
            closePortraitPanel();
            startActivity(new Intent(this, LibraryActivity.class)
                    .putExtra("section", Section.SEASONS.name())
                    .putExtra("series", item.toJson().toString()));
        } else {
            play(item);
        }
    }

    private void play(MediaItem item) {
        play(item, item.key(), WATCH);
    }

    private void play(MediaItem item, String titleKey, int request) {
        if (openingWatch) return;
        openingWatch = true;
        returnKey = titleKey;
        returnTop = titleTop(returnKey);
        saveCursor();
        Playback pendingPreview = null;
        if (previewKey.equals(item.key()) && preview != null && preview.hasLivePreview()) {
            pendingPreview = preview;
            pendingPreview.relinquishPreviewListener();
            preview = null;
            previewKey = "";
            previewState.setVisibility(View.GONE);
        } else {
            clearPreview();
            closePortraitPanel();
        }
        List<MediaItem> queue = new ArrayList<>();
        if (section == Section.SEASONS && show != null && item.kind == MediaItem.Kind.EPISODE) {
            for (XtreamCatalog.Season season : show.seasons) queue.addAll(season.episodes);
        } else if (item.kind == MediaItem.Kind.EPISODE) {
            queue.add(item);
        } else {
            for (MediaItem candidate : items) {
                if (candidate.kind == item.kind) queue.add(candidate);
            }
        }
        String token = WatchActivity.open(this, account, item, queue, request, pendingPreview);
        if (pendingPreview != null) previewHandoff = token;
    }

    private void clearPreview() {
        if (!previewKey.isEmpty()) {
            previewKey = "";
            if (preview != null) preview.release();
            videoSurface.setVisibility(View.GONE);
            previewState.setVisibility(View.GONE);
        }
    }

    private void discardPreviewHandoff() {
        if (previewHandoff == null) return;
        WatchActivity.discardPreview(previewHandoff);
        previewHandoff = null;
    }

    private void previewUnavailable() {
        previewState.setText(portraitDetails == null
                ? "Preview unavailable. OK opens full screen." : "Preview unavailable");
        previewState.setVisibility(View.VISIBLE);
    }

    private String currentKey() {
        return selected == null ? "" : selected.key();
    }

    private void saveCursor() {
        if (store == null || !inlineQuery.isEmpty()) return;
        String key = currentKey();
        store.rememberCursor(location, groupId, key, titleTop(key));
    }

    private void focusGroup() {
        sidebar.requestFocus();
        for (int i = 0; i < groups.size(); i++) {
            if (groupId.equals(groups.get(i).id)) {
                sidebar.setSelection(i);
                break;
            }
        }
    }

    private boolean sidebarAt(String id) {
        int position = sidebar.getSelectedItemPosition();
        return sidebar.hasFocus() && position >= 0 && position < groups.size()
                && id.equals(groups.get(position).id);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (keyboard != null && keyboard.getVisibility() == View.VISIBLE) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                // Android 4.4 treats Enter and D-pad center as confirm keys.
                event = new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(),
                        KeyEvent.KEYCODE_ENTER, event.getRepeatCount(), event.getMetaState(),
                        event.getDeviceId(), event.getScanCode(), event.getFlags(), event.getSource());
            }
            if (keyboard.handleKey(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN || keyboard == null) {
            return super.dispatchKeyEvent(event);
        }
        int key = event.getKeyCode();
        if (key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_RIGHT) userMoved = true;
        if (key == KeyEvent.KEYCODE_SEARCH) {
            showKeyboard();
            return true;
        }
        if (sidebar.hasFocus() && key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            commit(sidebar.getSelectedItemPosition());
            return true;
        }
        if (titles.hasFocus()) {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT) {
                saveCursor();
                if (portraitGroups != null) showPortraitGroups();
                else focusGroup();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && selected != null) {
                if (portraitDetails != null) showPortraitDetails(selected);
                else detailAction().requestFocus();
                return true;
            }
            if (key == KeyEvent.KEYCODE_MENU && selected != null) {
                if (event.getRepeatCount() == 0) toggleFavorite(selected);
                return true;
            }
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP && tab != null) {
            if (titles.hasFocus() && titles.getSelectedItemPosition() == 0) {
                (find == null ? tab : find).requestFocus();
                return true;
            }
            if (sidebar.hasFocus() && sidebar.getSelectedItemPosition() == 0) {
                tab.requestFocus();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (keyboard != null && keyboard.getVisibility() == View.VISIBLE) {
            hideKeyboard();
        } else if (portraitPanels != null && portraitPanels.getVisibility() == View.VISIBLE) {
            closePortraitPanel();
        } else if (!previewKey.isEmpty()) {
            clearPreview();
            updateDetail();
            titles.requestFocus();
        } else if (!inlineQuery.isEmpty()) {
            dropInline();
            render(groupItems, beforeFilterKey, true, beforeFilterTop);
        } else if (portraitGroups == null && titles != null && titles.hasFocus()) {
            saveCursor();
            focusGroup();
        } else {
            saveCursor();
            super.onBackPressed();
        }
    }

    private void scheduleImages() {
        if (closed || stopped || artwork == null || imagesScheduled) return;
        imagesScheduled = true;
        ui.postDelayed(visibleImages, 100L);
    }

    private void loadVisibleImages() {
        imagesScheduled = false;
        if (closed || stopped || titles == null) return;
        artwork.load(detailImage);
        for (int i = 0; i < titles.getChildCount(); i++) {
            Object tag = titles.getChildAt(i).getTag();
            if (tag instanceof TitleHolder) artwork.load(((TitleHolder) tag).image);
        }
    }

    private int dp(int value) {
        return Views.dp(this, value);
    }


    private final class GroupAdapter extends BaseAdapter {
        @Override public int getCount() { return groups.size(); }
        @Override public Object getItem(int position) { return groups.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convert, ViewGroup parent) {
            TextView text = convert instanceof TextView ? (TextView) convert : Views.text(LibraryActivity.this, "", 15, Views.WHITE);
            Group group = groups.get(position);
            boolean active = group.id.equals(groupId);
            text.setText(group.title);
            text.setMaxLines(2);
            text.setGravity(Gravity.CENTER_VERTICAL);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setTextColor(active ? Views.GOLD : Views.MUTED);
            text.setBackground(Views.rounded(LibraryActivity.this, active ? Views.TILE : 0, 8, 0));
            Views.pad(text, 8, 10);
            text.setMinimumHeight(dp(Views.handheld(LibraryActivity.this) ? 48 : 39));
            return text;
        }
    }

    private static final class TitleHolder {
        final ImageView image;
        final TextView title, metadata, details;
        TitleHolder(ImageView image, TextView title, TextView metadata, TextView details) {
            this.image = image;
            this.title = title;
            this.metadata = metadata;
            this.details = details;
        }
    }

    private final class TitleAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convert, ViewGroup parent) {
            if (convert == null) convert = titleRow();
            TitleHolder holder = (TitleHolder) convert.getTag();
            MediaItem item = items.get(position);
            holder.title.setText(item.title);
            holder.image.setScaleType(item.kind == MediaItem.Kind.LIVE
                    ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            artwork.setTarget(holder.image, item.image);
            long at = store.position(item);
            String meta = Section.label(item.kind);
            String summary = item.facts.label();
            if (!summary.isEmpty()) meta += "  ·  " + summary;
            if (at > 0) meta += "  ·  " + Views.time(at);
            if (favorites.contains(item.favoriteKey())) meta += "  ·  ★";
            holder.metadata.setText(meta);
            if (holder.details != null) {
                holder.details.setVisibility(item.kind == MediaItem.Kind.LIVE ? View.GONE : View.VISIBLE);
                holder.details.setContentDescription("Details for " + item.title);
                holder.details.setTag(item);
            }
            return convert;
        }

        private View titleRow() {
            LinearLayout row = Views.row(LibraryActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            Views.pad(row, 7, 5);
            row.setBackground(Views.rounded(LibraryActivity.this, Views.TILE, 8, 0));
            ImageView image = new ImageView(LibraryActivity.this);
            image.setBackground(Views.gradient(LibraryActivity.this, 0xff2a3d60, 0xff141f33, 5));
            row.addView(image, new LinearLayout.LayoutParams(dp(43), dp(55)));
            LinearLayout text = Views.column(LibraryActivity.this);
            text.setPadding(dp(9), 0, 0, 0);
            TextView name = Views.title(LibraryActivity.this, "", 16);
            text.addView(name);
            TextView metadata = Views.text(LibraryActivity.this, "", 12, Views.MUTED);
            Views.add(text, metadata, 5);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView details = null;
            if (portraitDetails != null) {
                details = Views.button(LibraryActivity.this, "⋯", false);
                details.setTextSize(22);
                details.setOnClickListener(v -> showPortraitDetails((MediaItem) v.getTag()));
                details.setFocusable(false);
                details.setMinimumHeight(dp(48));
                LinearLayout.LayoutParams detailsSize = new LinearLayout.LayoutParams(dp(48), dp(48));
                detailsSize.leftMargin = dp(6);
                row.addView(details, detailsSize);
            }
            row.setTag(new TitleHolder(image, name, metadata, details));
            return row;
        }
    }
}
