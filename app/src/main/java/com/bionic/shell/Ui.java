package com.bionic.shell;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int BG = 0xff070a12;
    static final int PANEL = 0xff0a101b;
    static final int CARD = 0xff0f1724;
    static final int BORDER = 0xff1f2d3f;
    static final int TEXT = 0xfff2f7fc;
    static final int MUTED = 0xff8b9cb1;
    static final int FAINT = 0xff5f7085;
    static final int ACCENT = 0xff2dd4bf;
    static final int ACCENT_SOFT = 0x332dd4bf;
    static final int ACCENT_BORDER = 0x662dd4bf;
    static final int OK = 0xff23d18b;
    static final int WARN = 0xfff5a623;
    static final int DANGER = 0xffff8a80;

    private Ui() {
    }

    static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }

    static GradientDrawable rounded(Context context, int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radiusDp));
        if (Color.alpha(stroke) != 0) {
            drawable.setStroke(dp(context, 1), stroke);
        }
        return drawable;
    }

    static TextView section(Context context, String label) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextColor(FAINT);
        view.setTextSize(10.5f);
        view.setLetterSpacing(0.14f);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setPadding(0, dp(context, 22), 0, dp(context, 8));
        return view;
    }

    static TextView title(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(TEXT);
        view.setTextSize(21.0f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    static TextView label(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(TEXT);
        view.setTextSize(14.5f);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static TextView body(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(MUTED);
        view.setTextSize(13.0f);
        view.setLineSpacing(dp(context, 2), 1f);
        return view;
    }

    static TextView note(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(FAINT);
        view.setTextSize(12.0f);
        view.setLineSpacing(dp(context, 2), 1f);
        return view;
    }

    static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 16);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(rounded(context, CARD, BORDER, 18));
        return card;
    }

    static Button button(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        styleButton(context, button, false);
        return button;
    }

    static Button accentButton(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        styleButton(context, button, true);
        return button;
    }

    /**
     * Explicit enabled/disabled styling. Custom backgrounds ignore
     * the framework's default disabled dimming, so disabled buttons
     * looked identical to enabled ones (device report 0.13.0).
     */
    static void styleEnabled(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1.0f : 0.38f);
        button.setTextColor(enabled ? TEXT : MUTED);
    }

    static void styleButton(Context context, Button button, boolean accent) {
        button.setAllCaps(false);
        button.setTextSize(14.0f);
        button.setTextColor(accent ? BG : TEXT);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        button.setMinHeight(dp(context, 44));
        button.setMinimumHeight(dp(context, 44));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackground(rounded(context, accent ? ACCENT : CARD,
                accent ? ACCENT : BORDER, 12));
    }

    static Button compactButton(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(12.0f);
        button.setTextColor(TEXT);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(context, 34));
        button.setMinimumHeight(dp(context, 34));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackground(rounded(context, CARD, BORDER, 10));
        return button;
    }

    static void styleKey(Context context, Button button, boolean active) {
        button.setTextColor(active ? BG : TEXT);
        button.setTypeface(Typeface.create("sans-serif-medium",
                active ? Typeface.BOLD : Typeface.NORMAL));
        button.setBackground(rounded(context, active ? ACCENT : CARD,
                active ? ACCENT : BORDER, 9));
    }

    static Button keyButton(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(11.5f);
        button.setTextColor(TEXT);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackground(rounded(context, CARD, BORDER, 9));
        return button;
    }

    static Button tabButton(Context context, String text) {
        Button button = compactButton(context, text);
        button.setTextSize(11.5f);
        button.setPadding(dp(context, 11), 0, dp(context, 11), 0);
        button.setMinHeight(dp(context, 32));
        button.setMinimumHeight(dp(context, 32));
        return button;
    }

    static void styleTab(Context context, Button button, boolean selected) {
        button.setTextColor(selected ? BG : MUTED);
        button.setTypeface(Typeface.create("sans-serif-medium",
                selected ? Typeface.BOLD : Typeface.NORMAL));
        button.setBackground(rounded(context, selected ? ACCENT : CARD,
                selected ? ACCENT : BORDER, 9));
    }

    static TextView symbolButton(Context context, String symbol, String description) {
        TextView button = new TextView(context);
        button.setText(symbol);
        button.setTextColor(MUTED);
        button.setTextSize(17.0f);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        button.setContentDescription(description);
        button.setBackground(rounded(context, CARD, BORDER, 11));
        return button;
    }

    static void styleCheckBox(Context context, CheckBox box) {
        box.setTextColor(TEXT);
        box.setTextSize(13.5f);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
    }

    static View divider(Context context) {
        View view = new View(context);
        view.setBackgroundColor(BORDER);
        return view;
    }
}
