package com.egtv.one;

import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class SearchKeys extends FrameLayout {
    interface Submit {
        void search(String value);
    }

    private final LinearLayout keyboard;
    private final TextView heading, input, backspace;
    private final EditText editor;
    private final Submit submit, change;
    private final Runnable close;
    private View firstKey;
    private TextView submitKey;
    private boolean inline;
    private boolean arabic;
    private boolean settingEditorText;
    private boolean imePending;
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
        boolean handheld = Views.handheld(context);
        int gravity = (handheld ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        LayoutParams panel = new LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        if (handheld) panel.topMargin = dp(12);
        else panel.bottomMargin = dp(16);
        addView(shell, panel);
        heading = Views.title(context, "Search the library", 19);
        shell.addView(heading);
        if (handheld) {
            keyboard = null;
            input = null;
            backspace = null;
            editor = addEditor(shell);
        } else {
            editor = null;
            keyboard = Views.column(context);
            Views.add(shell, keyboard, 8);
            LinearLayout entry = addKeyRow(keyboard);
            entry.setGravity(Gravity.CENTER_VERTICAL);
            input = Views.text(context, "", 19, Views.GOLD);
            input.setSingleLine(true);
            input.setEllipsize(TextUtils.TruncateAt.START);
            LinearLayout.LayoutParams inputSize = new LinearLayout.LayoutParams(0, -2, 1);
            inputSize.rightMargin = dp(8);
            entry.addView(input, inputSize);
            backspace = key(entry, "Backspace", dp(110), this::delete);
            backspace.setContentDescription("Backspace, delete one character");
            LinearLayout rows = Views.column(context);
            Views.add(keyboard, rows, 7);
            buildKeys(rows, width - dp(32));
        }
    }

    private EditText addEditor(LinearLayout shell) {
        Context context = getContext();
        LinearLayout entry = Views.row(context);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        Views.add(shell, entry, 8);
        EditText field = new EditText(context);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setSingleLine(true);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        field.setHint("Title or channel");
        field.setTextSize(17);
        field.setTextColor(Views.WHITE);
        field.setHintTextColor(Views.MUTED);
        field.setBackground(Views.rounded(context, Views.BACKGROUND, 8, Views.EDGE));
        field.setMinimumHeight(dp(48));
        Views.pad(field, 10, 6);
        entry.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) {
                if (!settingEditorText && inline && getVisibility() == VISIBLE) change.search(value.toString());
            }
        });
        field.setOnEditorActionListener((v, action, event) -> {
            if (event != null) {
                int code = event.getKeyCode();
                if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
                if (event.getAction() == KeyEvent.ACTION_UP) send();
                return true;
            }
            if (action != EditorInfo.IME_ACTION_SEARCH && action != EditorInfo.IME_ACTION_DONE) return false;
            send();
            return true;
        });

        submitKey = Views.button(context, "Search", true);
        submitKey.setOnClickListener(v -> send());
        LinearLayout.LayoutParams submitSize = new LinearLayout.LayoutParams(-2, -2);
        submitSize.leftMargin = dp(6);
        entry.addView(submitKey, submitSize);
        TextView closeKey = Views.button(context, "×", false);
        closeKey.setContentDescription("Close search");
        closeKey.setOnClickListener(v -> close.run());
        LinearLayout.LayoutParams closeSize = new LinearLayout.LayoutParams(dp(48), -2);
        closeSize.leftMargin = dp(6);
        entry.addView(closeKey, closeSize);
        return field;
    }

    void open(String value, boolean inline) {
        this.inline = inline;
        heading.setText(inline ? "Find in this section" : "Search the library");
        submitKey.setText(inline ? "Done" : "Search");
        setBackgroundColor(inline ? 0 : 0xb0090e1c);
        if (editor == null) {
            query = value;
            update();
            setVisibility(VISIBLE);
            firstKey.requestFocus();
        } else {
            editor.setImeOptions((inline ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_SEARCH)
                    | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
            settingEditorText = true;
            editor.setText(value);
            editor.setSelection(editor.length());
            settingEditorText = false;
            setVisibility(VISIBLE);
            editor.requestFocus();
            imePending = true;
            editor.post(this::showImeWhenFocused);
        }
    }

    String text() {
        return editor == null ? query : editor.getText().toString();
    }

    void dismiss() {
        imePending = false;
        if (editor != null && getVisibility() == VISIBLE && editor.getWindowToken() != null) {
            InputMethodManager ime = inputMethod();
            if (ime != null) ime.hideSoftInputFromWindow(editor.getWindowToken(), 0);
        }
        setVisibility(GONE);
    }

    @Override public void onWindowFocusChanged(boolean windowFocused) {
        super.onWindowFocusChanged(windowFocused);
        if (windowFocused && imePending) editor.post(this::showImeWhenFocused);
    }

    private void showImeWhenFocused() {
        if (!imePending || !hasWindowFocus() || !editor.hasFocus()) return;
        imePending = false;
        InputMethodManager ime = inputMethod();
        if (ime != null) ime.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
    }

    private InputMethodManager inputMethod() {
        return (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    boolean handleKey(KeyEvent event) {
        if (editor != null || getVisibility() != VISIBLE || event.getAction() != KeyEvent.ACTION_DOWN) return false;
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

    private void buildKeys(LinearLayout rows, int available) {
        rows.removeAllViews();
        firstKey = null;
        boolean portrait = Views.portrait(getContext());
        int columns = portrait ? Math.max(1, Math.min(8, available / dp(48))) : 12;
        int keyWidth = Math.max(dp(1), Math.min(dp(48), available / columns - dp(3)));
        int optionWidth = portrait ? Math.max(dp(1), available / 3 - dp(3)) : keyWidth * 2;
        String[] labels = arabic
                ? new String[]{"1234567890", "ضصثقفغعهخحج", "شسيبلاتنمكط", "ئءؤرأىةوزظذد"}
                : new String[]{"1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"};
        for (String line : labels) {
            for (int start = 0; start < line.length(); start += columns) {
                LinearLayout row = addKeyRow(rows);
                for (int i = start; i < Math.min(start + columns, line.length()); i++) {
                    String letter = line.substring(i, i + 1);
                    TextView key = key(row, letter, keyWidth, () -> append(letter));
                    if (firstKey == null) firstKey = key;
                }
            }
        }
        firstKey.setNextFocusUpId(backspace.getId());
        backspace.setNextFocusDownId(firstKey.getId());
        LinearLayout options = addKeyRow(rows);
        key(options, arabic ? "ABC" : "العربية", optionWidth, () -> {
            arabic = !arabic;
            buildKeys(rows, available);
            firstKey.requestFocus();
        });
        key(options, "Space", optionWidth, () -> append(" "));
        if (columns < 12) options = addKeyRow(rows);
        key(options, "Clear", optionWidth, () -> edit(""));
        submitKey = key(options, inline ? "Done" : "Search", optionWidth, this::send);
        key(options, "Close", optionWidth, close);
    }

    private LinearLayout addKeyRow(LinearLayout parent) {
        LinearLayout row = Views.row(getContext());
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        parent.addView(row);
        return row;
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
        String text = text().trim();
        if (inline) close.run();
        else if (!text.isEmpty()) submit.search(text);
    }

    private int dp(int value) {
        return Views.dp(getContext(), value);
    }
}
