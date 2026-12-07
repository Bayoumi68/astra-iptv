package com.egtv.one;

import android.content.Context;
import android.text.TextUtils;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class SearchKeys extends FrameLayout {
    interface Submit {
        void search(String value);
    }

    private final LinearLayout keyboard;
    private final TextView heading, input;
    private final Submit submit, change;
    private final Runnable close;
    private final int keyWidth;
    private View firstKey;
    private TextView submitKey;
    private boolean inline;
    private boolean arabic;
    private String query = "";

    SearchKeys(Context context, Submit submit, Runnable close, Submit change) {
        super(context);
        this.submit = submit;
        this.close = close;
        this.change = change;
        setVisibility(GONE);
        LinearLayout shell = Views.column(context);
        shell.setBackground(Views.rounded(context, Views.PANEL, 14, Views.EDGE));
        Views.pad(shell, 14, 11);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(dp(686), screenWidth - dp(26));
        keyWidth = Math.min(dp(48), (width - dp(32)) / 12 - dp(3));
        LayoutParams panel = new LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        panel.bottomMargin = dp(16);
        addView(shell, panel);
        heading = Views.title(context, "Search the library", 19);
        shell.addView(heading);
        input = Views.text(context, "", 19, Views.GOLD);
        input.setSingleLine(true);
        input.setEllipsize(TextUtils.TruncateAt.START);
        Views.add(shell, input, 8);
        keyboard = Views.column(context);
        Views.add(shell, keyboard, 7);
        buildKeys();
    }

    void open(String value, boolean inline) {
        this.inline = inline;
        heading.setText(inline ? "Find in this section" : "Search the library");
        submitKey.setText(inline ? "Done" : "Search");
        setBackgroundColor(inline ? 0 : 0xb0090e1c);
        query = value;
        update();
        setVisibility(VISIBLE);
        firstKey.requestFocus();
    }

    boolean handleKey(KeyEvent event) {
        if (getVisibility() != VISIBLE || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int code = event.getKeyCode();
        int direction = focusDirection(code);
        if (direction != 0) {
            View current = keyboard.findFocus();
            if (current == null) firstKey.requestFocus();
            else {
                View next = FocusFinder.getInstance().findNextFocus(keyboard, current, direction);
                if (next != null) next.requestFocus();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DEL) {
            delete();
            return true;
        }
        int symbol = event.getUnicodeChar();
        if (Character.isLetterOrDigit(symbol) || symbol == ' ') {
            append(new String(Character.toChars(symbol)));
            return true;
        }
        return false;
    }

    private static int focusDirection(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: return View.FOCUS_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return View.FOCUS_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return View.FOCUS_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return View.FOCUS_RIGHT;
            default: return 0;
        }
    }

    private void buildKeys() {
        keyboard.removeAllViews();
        firstKey = null;
        String[] labels = arabic
                ? new String[]{"1234567890", "ضصثقفغعهخحج", "شسيبلاتنمكط", "ئءؤرأىةوزظذد"}
                : new String[]{"1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"};
        for (String line : labels) {
            LinearLayout row = Views.row(getContext());
            row.setGravity(Gravity.CENTER_HORIZONTAL);
            keyboard.addView(row);
            TextView start = null;
            for (int i = 0; i < line.length(); i++) {
                String letter = line.substring(i, i + 1);
                TextView key = key(row, letter, keyWidth, () -> append(letter));
                if (start == null) start = key;
            }
            if (firstKey == null) firstKey = start;
        }
        LinearLayout options = Views.row(getContext());
        options.setGravity(Gravity.CENTER_HORIZONTAL);
        keyboard.addView(options);
        key(options, arabic ? "ABC" : "العربية", keyWidth * 2, () -> {
            arabic = !arabic;
            buildKeys();
            firstKey.requestFocus();
        });
        key(options, "Space", keyWidth * 2, () -> append(" "));
        key(options, "⌫", keyWidth * 2, this::delete).setContentDescription("Delete one character");
        key(options, "Clear", keyWidth * 2, () -> edit(""));
        submitKey = key(options, inline ? "Done" : "Search", keyWidth * 2, this::send);
        key(options, "Close", keyWidth * 2, close);
    }

    private TextView key(LinearLayout row, String label, int width, Runnable action) {
        TextView key = Views.button(getContext(), label, false);
        key.setFocusableInTouchMode(true);
        key.setSingleLine(true);
        key.setPadding(0, 0, 0, 0);
        key.setMinHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, dp(38));
        lp.setMargins(0, dp(3), dp(3), 0);
        row.addView(key, lp);
        key.setOnClickListener(v -> action.run());
        return key;
    }

    private void append(String value) {
        if (query.length() + value.length() <= 100) edit(query + value);
    }

    private void delete() {
        if (!query.isEmpty()) edit(query.substring(0, query.offsetByCodePoints(query.length(), -1)));
    }

    private void edit(String value) {
        query = value;
        update();
        if (inline) change.search(query);
    }

    private void update() {
        input.setText(query.isEmpty() ? "Enter a title or channel name" : query);
    }

    private void send() {
        String text = query.trim();
        if (inline) close.run();
        else if (!text.isEmpty()) submit.search(text);
    }

    private int dp(int value) {
        return Views.dp(getContext(), value);
    }
}
