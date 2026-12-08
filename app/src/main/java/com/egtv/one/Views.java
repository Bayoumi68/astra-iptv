package com.egtv.one;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

final class Views {
    static final int BACKGROUND = 0xff090e1c;
    static final int PANEL = 0xff111b2d;
    static final int TILE = 0xff18263e;
    static final int EDGE = 0xff30415b;
    static final int WHITE = 0xfff2f5fc;
    static final int MUTED = 0xffa6b4cd;
    static final int GOLD = 0xfff1cc8a;
    static final int INK = 0xff20180b;

    private Views() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static boolean handheld(Context context) {
        Configuration config = context.getResources().getConfiguration();
        int mode = config.uiMode & Configuration.UI_MODE_TYPE_MASK;
        if (mode == Configuration.UI_MODE_TYPE_TELEVISION
                || config.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH) return false;
        PackageManager features = context.getPackageManager();
        return features.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
                && !features.hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    static boolean portrait(Context context) {
        return context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    static void keepTvLandscape(Activity activity) {
        if (!handheld(activity) && activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
    }

    static GradientDrawable rounded(Context c, int color, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(c, radius));
        if (stroke != 0) shape.setStroke(dp(c, 1), stroke);
        return shape;
    }

    static GradientDrawable gradient(Context c, int first, int last, int radius) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{first, last});
        shape.setCornerRadius(dp(c, radius));
        return shape;
    }

    static StateListDrawable focus(Context c, int normal, int selected, int radius) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable highlight = rounded(c, selected, radius, 0);
        highlight.setStroke(dp(c, 2), GOLD);
        states.addState(new int[]{android.R.attr.state_focused}, highlight);
        states.addState(new int[]{android.R.attr.state_pressed}, highlight);
        states.addState(new int[]{}, rounded(c, normal, radius, 0));
        return states;
    }

    static ColorStateList actionText(boolean primary) {
        int normal = primary ? GOLD : WHITE;
        return new ColorStateList(new int[][]{
                new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_focused},
                new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{0xff77839a, INK, INK, normal});
    }

    static TextView text(Context c, String value, float size, int color) {
        TextView text = new TextView(c);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        return text;
    }

    static TextView title(Context c, String value, float size) {
        TextView text = text(c, value, size, WHITE);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    static TextView button(Context c, String value, boolean primary) {
        TextView button = text(c, value, 15, WHITE);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(actionText(primary));
        button.setId(View.generateViewId());
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setMinHeight(dp(c, handheld(c) ? 48 : 43));
        button.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        button.setBackground(focus(c, primary ? 0xff322839 : TILE, GOLD, 8));
        return button;
    }

    static LinearLayout column(Context c) {
        LinearLayout layout = new LinearLayout(c);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout row(Context c) {
        LinearLayout layout = new LinearLayout(c);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    static void add(LinearLayout parent, View view, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(parent.getContext(), gap);
        parent.addView(view, lp);
    }

    static void pad(View v, int x, int y) {
        v.setPadding(dp(v.getContext(), x), dp(v.getContext(), y),
                dp(v.getContext(), x), dp(v.getContext(), y));
    }

    static ProgressBar addWatchProgress(LinearLayout parent, int gap) {
        Context context = parent.getContext();
        ProgressBar bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        Drawable background = rounded(context, 0xff34466a, 2, 0);
        Drawable played = new ClipDrawable(rounded(context, 0xffb6c3ff, 2, 0), Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable track = new LayerDrawable(new Drawable[]{background, played});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        bar.setProgressDrawable(track);
        bar.setMax(1000);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 4));
        size.topMargin = dp(context, gap);
        parent.addView(bar, size);
        return bar;
    }

    static void showWatchProgress(ProgressBar bar, long position, long duration) {
        boolean known = position > 0L && duration > 0L;
        bar.setVisibility(known ? View.VISIBLE : View.GONE);
        bar.setProgress(known ? (int) Math.round(Math.min(1d, (double) position / duration) * bar.getMax()) : 0);
    }

    static ListView list(Context c, boolean titles) {
        ListView list = new ListView(c);
        list.setId(View.generateViewId());
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setDivider(rounded(c, 0, 0, 0));
        list.setDividerHeight(dp(c, 4));
        list.setCacheColorHint(0);
        list.setVerticalScrollBarEnabled(false);
        list.setSelector(focus(c, 0, titles ? 0x28304559 : 0x493c4c65, 9));
        list.setDrawSelectorOnTop(true);
        return list;
    }

    static String time(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        long minutes = seconds / 60L;
        String tail = (seconds % 60L < 10L ? "0" : "") + (seconds % 60L);
        if (minutes < 60L) return minutes + ":" + tail;
        String middle = (minutes % 60L < 10L ? "0" : "") + (minutes % 60L);
        return (minutes / 60L) + ":" + middle + ":" + tail;
    }
}
