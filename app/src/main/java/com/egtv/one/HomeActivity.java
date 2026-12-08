package com.egtv.one;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HomeActivity extends Activity {
    private static final int PICK_ACCOUNT = 4;
    private static final int WATCH_RECENT = 5;
    private static final String STATE_LOGIN = "account_form";
    private static final String STATE_DOCUMENT = "account_document";
    private static final String STATE_RECENT_FOCUS = "recent_focus";
    private static final String TXT_FORMAT =
            "Use one line per field\nserver=SERVER_URL\nusername=USERNAME\npassword=PASSWORD";
    private static final int HOME_EDGE = 0xff334363;
    private static final int HOME_ACCENT = 0xffb6c3ff;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler();
    private Artwork artwork;
    private SourceAccount account;
    private LinearLayout recentPanel;
    private LinearLayout shortcuts;
    private TextView fileButton, connectButton, message;
    private EditText server, username, password;
    private boolean dashboard;
    private boolean closed;
    private boolean busy;
    private boolean importing;
    private AccountDocument.Selection selectedDocument;
    private String resumeFocus = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Views.keepTvLandscape(this);
        artwork = new Artwork();
        account = SourceAccount.load(this);
        FormDraft draft = (FormDraft) getLastNonConfigurationInstance();
        AccountDocument.Selection document = state == null
                ? AccountDocument.fromFileManager(getIntent())
                : AccountDocument.restore((Uri) state.getParcelable(STATE_DOCUMENT));
        boolean restoreLogin = state != null && state.getBoolean(STATE_LOGIN);
        if (account != null && document == null && draft == null && !restoreLogin) {
            if (state != null) resumeFocus = state.getString(STATE_RECENT_FOCUS, "");
            showHome();
        } else {
            showLogin();
            if (draft != null) {
                server.setText(draft.server);
                username.setText(draft.username);
                password.setText(draft.password);
                message.setText(draft.message);
                selectedDocument = draft.document;
                if (draft.importing) readAccount(draft.document);
            } else if (document != null) {
                readAccount(document);
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean(STATE_LOGIN, !dashboard);
        if (dashboard) {
            state.putString(STATE_RECENT_FOCUS, resumeFocus.isEmpty() ? recentKey(recentPanel.findFocus()) : resumeFocus);
        }
        if (!dashboard && selectedDocument != null && selectedDocument.uri != null) {
            state.putParcelable(STATE_DOCUMENT, selectedDocument.uri);
        }
        super.onSaveInstanceState(state);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        if (dashboard || server == null) return null;
        return new FormDraft(server.getText().toString(), username.getText().toString(),
                password.getText().toString(), message.getText().toString(), selectedDocument, importing);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        AccountDocument.Selection file = AccountDocument.fromFileManager(intent);
        if (file != null && !busy) {
            if (dashboard) showLogin();
            readAccount(file);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (dashboard) refreshRecent();
    }

    @Override protected void onDestroy() {
        closed = true;
        io.shutdownNow();
        artwork.close();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (!dashboard && account != null && !busy) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    private LinearLayout screen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(Views.gradient(this, 0xff0e172e, 0xff080d1b, 0));
        LinearLayout content = Views.column(this);
        Views.pad(content, homeInset(), 24);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        return content;
    }

    private void showHome() {
        dashboard = true;
        selectedDocument = null;
        LinearLayout content = screen();
        TextView settings = addHomeBanner(content);

        LinearLayout features = Views.portrait(this) ? Views.column(this) : Views.row(this);
        View liveTile = addFeature(features, Section.LIVE, "Channels and programme guide", 0xff213153, 0xff9fe8ff, 0);
        View movies = addFeature(features, Section.MOVIES, "Films and saved progress", 0xff302b54, 0xffcdc2ff, 1);
        View series = addFeature(features, Section.SERIES, "Seasons and episodes", 0xff1b3650, 0xffa7e7ea, 2);
        Views.add(content, features, 16);

        shortcuts = Views.row(this);
        TextView search = addShortcut(shortcuts, Section.SEARCH, "Search everything");
        TextView favorites = addShortcut(shortcuts, Section.FAVORITES, "Favorites");
        TextView watch = addShortcut(shortcuts, Section.CONTINUE, "All in progress");
        Views.add(content, shortcuts, 12);

        linkVertically(liveTile, search);
        linkVertically(movies, favorites);
        linkVertically(series, watch);
        linkVertically(settings, series);

        recentPanel = Views.column(this);
        Views.add(content, recentPanel, 20);
        liveTile.requestFocus();
        refreshRecent();
    }

    private TextView addHomeBanner(LinearLayout content) {
        FrameLayout banner = new FrameLayout(this);
        banner.setBackgroundColor(0xff080d20);
        ImageView sky = new ImageView(this);
        sky.setImageResource(R.drawable.astra_cosmos);
        sky.setScaleType(ImageView.ScaleType.CENTER_CROP);
        sky.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.addView(sky, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams identity = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        identity.leftMargin = dp(compactWidth() ? 14 : 30);
        int brandEndMargin = Views.portrait(this) ? 14 : 90;
        identity.rightMargin = dp(brandEndMargin);
        banner.addView(brand(true, 90 - brandEndMargin), identity);

        TextView settings = Views.button(this, "Account", false);
        settings.setBackground(Views.focus(this, 0xff1b2743, Views.GOLD, 10));
        settings.setOnClickListener(v -> showLogin());
        FrameLayout.LayoutParams accountSize = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.RIGHT);
        accountSize.rightMargin = dp(14);
        accountSize.topMargin = dp(13);
        banner.addView(settings, accountSize);

        int screenHeight = getResources().getConfiguration().screenHeightDp;
        int height = screenHeight < 480 ? 146 : screenHeight < 600 ? 176 : 220;
        content.addView(banner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)));
        return settings;
    }

    private LinearLayout brand(boolean large, int accountInset) {
        boolean compact = compactWidth();
        boolean portrait = Views.portrait(this);
        boolean narrowBanner = large && portrait && getResources().getConfiguration().screenWidthDp < 360;
        LinearLayout identity = Views.row(this);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.astra_mark);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int markSize = narrowBanner ? 58 : large ? (compact ? 78 : 116) : 62;
        identity.addView(mark, new LinearLayout.LayoutParams(dp(markSize), dp(markSize)));

        LinearLayout details = Views.column(this);
        LinearLayout.LayoutParams detailsSize = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        detailsSize.leftMargin = dp(large && !narrowBanner ? 15 : 10);
        identity.addView(details, detailsSize);

        int nameSize = narrowBanner ? 40 : large ? (compact ? 46 : 62) : 36;
        TextView name = Views.title(this, getString(R.string.app_name), nameSize);
        name.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        name.setPadding(0, 0, dp(accountInset), 0);
        details.addView(name);
        LinearLayout metadata = Views.row(this);
        metadata.setGravity(Gravity.CENTER_VERTICAL);
        metadata.setPadding(0, 0, dp(accountInset), 0);
        String version = getString(R.string.app_version, getString(R.string.astras_version_name));
        TextView release = Views.text(this, version, large && !narrowBanner ? 15 : 13, HOME_ACCENT);
        release.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        Views.pad(release, 9, 5);
        release.setBackground(Views.rounded(this, 0xff172443, 7, HOME_EDGE));
        metadata.addView(release);
        Views.add(details, metadata, 11);
        TextView credit = Views.text(this, getString(R.string.app_credit), large ? (portrait ? 14 : 15) : 13, Views.MUTED);
        if (portrait) {
            credit.setSingleLine(true);
            Views.add(details, credit, 6);
        } else {
            LinearLayout.LayoutParams creditSize = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            creditSize.leftMargin = dp(12);
            metadata.addView(credit, creditSize);
        }
        return identity;
    }

    private boolean compactWidth() {
        return getResources().getConfiguration().screenWidthDp < 700;
    }

    private int homeInset() {
        if (Views.portrait(this)) return 16;
        return compactWidth() ? 24 : 40;
    }

    private void linkVertically(View above, View below) {
        above.setNextFocusDownId(below.getId());
        below.setNextFocusUpId(above.getId());
    }

    private View addFeature(LinearLayout features, Section section, String description, int color, int accent, int icon) {
        boolean stacked = features.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout card = stacked ? Views.row(this) : Views.column(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable normal = Views.gradient(this, color, 0xff13203a, 14);
        normal.setStroke(dp(1), HOME_EDGE);
        GradientDrawable selected = Views.gradient(this, color, 0xff213253, 14);
        selected.setStroke(dp(2), Views.GOLD);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, selected);
        states.addState(new int[]{android.R.attr.state_pressed}, selected);
        states.addState(new int[]{}, normal);
        card.setBackground(states);
        card.setId(View.generateViewId());
        card.setFocusable(true);
        Views.pad(card, compactWidth() ? 13 : 20, 14);
        card.setOnClickListener(v -> LibraryActivity.open(this, section));
        Glyph glyph = new Glyph(icon, accent);
        glyph.setBackground(Views.rounded(this, 0xff182744, 10, 0));
        card.addView(glyph, new LinearLayout.LayoutParams(dp(43), dp(43)));
        LinearLayout copy = card;
        if (stacked) {
            copy = Views.column(this);
            LinearLayout.LayoutParams copySize = new LinearLayout.LayoutParams(0, -2, 1);
            copySize.leftMargin = dp(12);
            card.addView(copy, copySize);
        }
        TextView title = Views.title(this, section.label, compactWidth() ? 20 : 26);
        Views.add(copy, title, stacked ? 0 : 10);
        TextView subtitle = Views.text(this, description, 13, Views.MUTED);
        subtitle.setMaxLines(2);
        Views.add(copy, subtitle, 5);
        LinearLayout.LayoutParams lp;
        if (stacked) {
            lp = new LinearLayout.LayoutParams(-1, -2);
            if (icon > 0) lp.topMargin = dp(8);
        } else {
            lp = new LinearLayout.LayoutParams(0, dp(compactWidth() ? 128 : 146), 1);
            lp.rightMargin = icon == 2 ? 0 : dp(12);
        }
        features.addView(card, lp);
        return card;
    }

    private TextView addShortcut(LinearLayout parent, Section section, String text) {
        TextView shortcut = Views.button(this, text, section == Section.SEARCH);
        shortcut.setMinHeight(dp(Views.handheld(this) ? 48 : 46));
        shortcut.setBackground(Views.focus(this, 0xff1a2742, Views.GOLD, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (section != Section.CONTINUE) lp.rightMargin = dp(12);
        parent.addView(shortcut, lp);
        shortcut.setOnClickListener(v -> LibraryActivity.open(this, section));
        return shortcut;
    }

    private void refreshRecent() {
        if (recentPanel == null || account == null) return;
        View focused = recentPanel.findFocus();
        String focusedKey = recentKey(focused);
        String restoreKey = resumeFocus.isEmpty() ? focusedKey : resumeFocus;
        int previousIndex = focusedKey.isEmpty() ? 0 : ((ViewGroup) focused.getParent()).indexOfChild(focused);
        resumeFocus = "";
        artwork.clearQueue();
        recentPanel.removeAllViews();
        recentPanel.addView(Views.title(this, "Continue Watching", 22));

        int available = getResources().getConfiguration().screenWidthDp - 2 * homeInset();
        int columns = Math.max(1, Math.min(4, (available + 12) / 220));
        int cardHeight = getResources().getConfiguration().screenHeightDp < 600 ? 134 : 154;
        LinearLayout row = Views.row(this);
        row.setWeightSum(columns);

        LibraryStore store = new LibraryStore(this, account);
        View restore = null;
        for (MediaItem item : store.recent()) {
            if (row.getChildCount() == columns) break;
            long position = store.position(item);
            if (position <= 0L || (item.kind != MediaItem.Kind.MOVIE && item.kind != MediaItem.Kind.EPISODE)) continue;
            View tile = recentCard(item, position, store.duration(item), cardHeight);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(cardHeight), 1);
            if (row.getChildCount() > 0) size.leftMargin = dp(12);
            row.addView(tile, size);
            if (restoreKey.equals(item.key())) restore = tile;
        }

        int count = row.getChildCount();
        if (count == 0) {
            TextView empty = Views.text(this, "Movies and episodes you start appear here.", 15, Views.MUTED);
            Views.pad(empty, 16, 16);
            empty.setBackground(Views.rounded(this, 0xff132039, 12, HOME_EDGE));
            Views.add(recentPanel, empty, 10);
        } else {
            Views.add(recentPanel, row, 10);
        }
        linkRecentRow(row);
        if (!restoreKey.isEmpty()) {
            if (restore == null) {
                restore = count == 0 ? shortcuts.getChildAt(shortcuts.getChildCount() - 1)
                        : row.getChildAt(Math.max(0, Math.min(previousIndex, count - 1)));
            }
            restore.requestFocus();
        }
    }

    private View recentCard(MediaItem item, long position, long duration, int height) {
        boolean episode = item.kind == MediaItem.Kind.EPISODE;
        LinearLayout tile = Views.row(this);
        tile.setId(View.generateViewId());
        tile.setTag(item);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setFocusable(true);
        tile.setBackground(Views.focus(this, 0xff142139, 0xff263858, 13));
        Views.pad(tile, 10, 9);
        tile.setOnClickListener(v -> {
            resumeFocus = item.key();
            WatchActivity.open(this, item, Collections.singletonList(item), WATCH_RECENT);
        });

        int posterHeight = height - 18;
        FrameLayout cover = new FrameLayout(this);
        cover.setBackground(Views.rounded(this, 0xff1d3153, 7, 0));
        Glyph placeholder = new Glyph(episode ? 2 : 1, HOME_ACCENT);
        cover.addView(placeholder, new FrameLayout.LayoutParams(dp(47), dp(47), Gravity.CENTER));
        ImageView poster = new ImageView(this);
        poster.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        tile.addView(cover, new LinearLayout.LayoutParams(dp(posterHeight * 2 / 3), dp(posterHeight)));
        artwork.setTarget(poster, item.image);
        artwork.load(poster);

        LinearLayout copy = Views.column(this);
        LinearLayout.LayoutParams copySize = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copySize.leftMargin = dp(12);
        tile.addView(copy, copySize);
        String context = episode ? item.episodeLabel() : Section.label(item.kind);
        copy.addView(Views.text(this, context, 12, HOME_ACCENT));
        TextView name = Views.title(this, item.title, compactWidth() ? 16 : 18);
        name.setMaxLines(3);
        name.setEllipsize(TextUtils.TruncateAt.END);
        Views.add(copy, name, 5);
        Views.add(copy, Views.text(this, "Resume at " + Views.time(position), 13, Views.GOLD), 8);
        if (duration > 0L) Views.showWatchProgress(Views.addWatchProgress(copy, 9), position, duration);
        return tile;
    }

    private void linkRecentRow(LinearLayout row) {
        int count = row.getChildCount();
        int actions = shortcuts.getChildCount();
        for (int i = 0; i < actions; i++) {
            View tile = count == 0 ? null : row.getChildAt(Math.min(i, count - 1));
            shortcuts.getChildAt(i).setNextFocusDownId(tile == null ? View.NO_ID : tile.getId());
        }
        for (int i = 0; i < count; i++) {
            View tile = row.getChildAt(i);
            tile.setNextFocusUpId(shortcuts.getChildAt(Math.min(i, actions - 1)).getId());
            if (i > 0) {
                View previous = row.getChildAt(i - 1);
                previous.setNextFocusRightId(tile.getId());
                tile.setNextFocusLeftId(previous.getId());
            }
        }
    }

    private static String recentKey(View view) {
        Object tag = view == null ? null : view.getTag();
        return tag instanceof MediaItem ? ((MediaItem) tag).key() : "";
    }

    private void showLogin() {
        dashboard = false;
        artwork.clearQueue();
        resumeFocus = "";
        busy = false;
        importing = false;
        selectedDocument = null;
        LinearLayout content = screen();
        content.addView(brand(false, 0));
        TextView subtitle = Views.text(this, "Connect to your Xtream server", 17, Views.MUTED);
        Views.add(content, subtitle, 6);

        LinearLayout form = Views.column(this);
        Views.pad(form, 17, 15);
        form.setBackground(Views.rounded(this, Views.PANEL, 14, Views.EDGE));
        LinearLayout.LayoutParams formSize = new LinearLayout.LayoutParams(
                Math.min(dp(540), getResources().getDisplayMetrics().widthPixels - dp(52)),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        formSize.topMargin = dp(16);
        content.addView(form, formSize);
        fileButton = Views.button(this, "Choose account .txt from USB", true);
        form.addView(fileButton);
        fileButton.setOnClickListener(v -> pickFile());
        message = Views.text(this, "", 14, Views.MUTED);
        Views.add(form, message, 9);

        server = field(form, "Server URL", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        username = field(form, "Username", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        password = field(form, "Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (account != null) fill(account.url, account.user, account.password);

        connectButton = Views.button(this, "Connect", false);
        connectButton.setOnClickListener(v -> connect());
        Views.add(form, connectButton, 11);
        fileButton.requestFocus();
    }

    private EditText field(LinearLayout form, String hint, int inputType) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setHint(hint);
        field.setTextColor(Views.WHITE);
        field.setHintTextColor(Views.MUTED);
        field.setTextSize(16);
        Views.pad(field, 12, 10);
        field.setBackground(Views.focus(this, Views.TILE, Views.TILE, 8));
        Views.add(form, field, 8);
        return field;
    }

    private void pickFile() {
        if (busy) return;
        try {
            startActivityForResult(accountPicker(Intent.ACTION_OPEN_DOCUMENT), PICK_ACCOUNT);
        } catch (ActivityNotFoundException unavailable) {
            try {
                startActivityForResult(accountPicker(Intent.ACTION_GET_CONTENT), PICK_ACCOUNT);
            } catch (ActivityNotFoundException missing) {
                message.setText(getString(R.string.account_txt_file_manager, getString(R.string.app_name)));
            }
        }
    }

    private static Intent accountPicker(String action) {
        return new Intent(action)
                .setType(AccountDocument.MIME)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == WATCH_RECENT) {
            if (result == RESULT_OK && data != null) {
                MediaItem played = MediaItem.fromJsonString(data.getStringExtra(WatchActivity.EXTRA_PLAYED_ITEM));
                if (played != null) resumeFocus = played.key();
            }
            return;
        }
        if (request != PICK_ACCOUNT) return;
        if (result == RESULT_CANCELED) {
            if (!dashboard) message.setText("Choose the .txt file to fill the account fields.");
            return;
        }
        if (result != RESULT_OK && result < RESULT_FIRST_USER) return;
        if (dashboard) showLogin();
        AccountDocument.Selection file = AccountDocument.fromPicker(data);
        if (file == null) {
            message.setText(getString(R.string.account_txt_missing, getString(R.string.app_name)));
            return;
        }
        readAccount(file);
    }

    private void readAccount(AccountDocument.Selection document) {
        selectedDocument = document;
        importing = true;
        setBusy(true, "Reading account file…");
        io.execute(() -> {
            try {
                SourceAccount.Fields fields = AccountDocument.read(this, document);
                String notice = fields.hasValues() ? "Account read from TXT\nPress Connect"
                        : "Some account fields in the TXT are empty";
                ui.post(() -> finishImport(document, fields, notice));
            } catch (SecurityException denied) {
                ui.post(() -> finishImport(document, null,
                        getString(R.string.account_txt_no_access, getString(R.string.app_name))));
            } catch (IllegalArgumentException invalidAccount) {
                ui.post(() -> finishImport(document, null, TXT_FORMAT));
            } catch (Exception unreadable) {
                ui.post(() -> finishImport(document, null, "Couldn't open the selected TXT. Open or share it from your USB file manager."));
            }
        });
    }

    private void finishImport(AccountDocument.Selection document, SourceAccount.Fields fields, String notice) {
        if (closed || isFinishing() || selectedDocument != document) return;
        importing = false;
        if (fields == null) {
            selectedDocument = null;
            setBusy(false, notice);
            return;
        }
        fill(fields.server, fields.username, fields.password);
        setBusy(false, notice);
        connectButton.requestFocus();
    }

    private void fill(String serverValue, String userValue, String passwordValue) {
        server.setText(serverValue);
        username.setText(userValue);
        password.setText(passwordValue);
    }

    private void connect() {
        if (busy) return;
        final SourceAccount next;
        try {
            next = new SourceAccount(server.getText().toString(), username.getText().toString(), password.getText().toString());
        } catch (IllegalArgumentException error) {
            message.setText("Check the server URL and complete all three account fields");
            return;
        }
        setBusy(true, "Connecting…");
        io.execute(() -> {
            try {
                boolean accepted = new XtreamCatalog(next).isAuthorized();
                ui.post(() -> {
                    if (closed || isFinishing()) return;
                    if (!accepted) {
                        setBusy(false, "Login rejected. Check the account in your TXT.");
                        return;
                    }
                    next.save(this);
                    account = next;
                    busy = false;
                    showHome();
                });
            } catch (Exception error) {
                ui.post(() -> setBusy(false, "Couldn't reach the server. Check the URL and your connection."));
            }
        });
    }

    private void setBusy(boolean value, String label) {
        if (closed || isFinishing()) return;
        busy = value;
        message.setText(label);
        fileButton.setEnabled(!value);
        connectButton.setEnabled(!value);
    }

    private int dp(int value) {
        return Views.dp(this, value);
    }

    private static final class FormDraft {
        final String server, username, password, message;
        final AccountDocument.Selection document;
        final boolean importing;

        FormDraft(String server, String username, String password, String message,
                  AccountDocument.Selection document, boolean importing) {
            this.server = server;
            this.username = username;
            this.password = password;
            this.message = message;
            this.document = document;
            this.importing = importing;
        }
    }

    private final class Glyph extends View {
        private final int type;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(int type, int color) {
            super(HomeActivity.this);
            this.type = type;
            line.setColor(color);
            line.setStrokeWidth(dp(2));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            canvas.save();
            canvas.scale(.66f, .66f, w / 2, h / 2);
            RectF body = new RectF(w * .08f, h * .19f, w * .92f, h * .77f);
            canvas.drawRoundRect(body, dp(4), dp(4), line);
            if (type == 0) {
                canvas.drawLine(w * .35f, h * .89f, w * .65f, h * .89f, line);
            } else if (type == 1) {
                canvas.drawLine(w * .12f, h * .36f, w * .88f, h * .36f, line);
                canvas.drawLine(w * .4f, h * .22f, w * .3f, h * .34f, line);
                canvas.drawLine(w * .67f, h * .22f, w * .57f, h * .34f, line);
            } else {
                canvas.drawLine(w * .24f, h * .12f, w * .77f, h * .12f, line);
                canvas.drawLine(w * .25f, h * .88f, w * .77f, h * .88f, line);
            }
            canvas.restore();
        }
    }

}
