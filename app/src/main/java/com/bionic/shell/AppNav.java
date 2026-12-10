package com.bionic.shell;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class AppNav {
    static final int PAGE_TERMINAL = 0;
    static final int PAGE_SERVER = 1;
    static final int PAGE_SETTINGS = 2;
    static final int PAGE_LOGS = 3;

    private static final String[] LABELS = {
            "Terminal", "Server", "Settings", "Logs"
    };
    private static final int[] ICONS = {
            android.R.drawable.ic_menu_view,
            android.R.drawable.ic_menu_share,
            android.R.drawable.ic_menu_preferences,
            android.R.drawable.ic_menu_recent_history
    };

    private static final int BG = Ui.BG;
    private static final int PANEL = Ui.PANEL;
    private static final int CARD = Ui.CARD;
    private static final int BORDER = Ui.BORDER;
    private static final int TEXT = Ui.TEXT;
    private static final int MUTED = Ui.MUTED;
    private static final int FAINT = Ui.FAINT;
    private static final int ACCENT = Ui.ACCENT;

    interface Extras {
        void buildTopBarActions(Activity activity, LinearLayout row);

        void buildDrawerExtras(Activity activity, LinearLayout column);
    }

    private final Activity mActivity;
    private final Extras mExtras;
    private final FrameLayout mRoot;
    private final LinearLayout mDrawer;
    private final View mScrim;
    private final int mActive;
    private int mDrawerWidth;
    private final String mMode;
    private boolean mDrawerOpen;

    private AppNav(Activity activity, View content, int active, Extras extras,
                   boolean includeIme) {
        mActivity = activity;
        mExtras = extras;
        mActive = active;
        mMode = SessionPreferences.getUiMode(activity);

        mRoot = new FrameLayout(activity);
        mRoot.setBackgroundColor(BG);

        LinearLayout shell = new LinearLayout(activity);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG);
        shell.addView(buildTopBar(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        shell.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        if (SessionPreferences.UI_TABS.equals(mMode)) {
            shell.addView(buildBottomNav(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        mRoot.addView(shell, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        mScrim = new View(activity);
        mScrim.setBackgroundColor(Color.BLACK);
        mScrim.setAlpha(0f);
        mScrim.setVisibility(View.GONE);
        mScrim.setClickable(true);
        mScrim.setContentDescription("Close navigation");
        mScrim.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                closeDrawer();
            }
        });
        mRoot.addView(mScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        int screen = activity.getResources().getDisplayMetrics().widthPixels;
        mDrawerWidth = Math.min(dp(310), Math.max(dp(250), screen * 4 / 5));
        mDrawer = buildDrawer(extras);
        mRoot.addView(mDrawer, new FrameLayout.LayoutParams(
                mDrawerWidth, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START));
        mDrawer.setVisibility(View.INVISIBLE);
        mDrawer.setTranslationX(-mDrawerWidth);

        WindowInsetsHelper.apply(activity, mRoot, includeIme);
    }

    static AppNav install(Activity activity, View content, int active, Extras extras,
                          boolean includeIme) {
        return new AppNav(activity, content, active, extras, includeIme);
    }

    View getRoot() {
        return mRoot;
    }

    boolean onBackPressed() {
        if (mDrawerOpen) {
            closeDrawer();
            return true;
        }
        return false;
    }

    void onConfigurationChanged() {
        int screen = mActivity.getResources().getDisplayMetrics().widthPixels;
        mDrawerWidth = Math.min(dp(310), Math.max(dp(250), screen * 4 / 5));
        ViewGroup.LayoutParams params = mDrawer.getLayoutParams();
        params.width = mDrawerWidth;
        mDrawer.setLayoutParams(params);
        if (!mDrawerOpen) {
            mDrawer.setTranslationX(-mDrawerWidth);
        }
    }

    void openDrawer() {
        if (mDrawerOpen) {
            return;
        }
        mDrawerOpen = true;
        mDrawer.setVisibility(View.VISIBLE);
        mDrawer.setTranslationX(-mDrawerWidth);
        mScrim.setVisibility(View.VISIBLE);
        mScrim.setAlpha(0f);
        mDrawer.animate().translationX(0f).setDuration(200).start();
        mScrim.animate().alpha(0.58f).setDuration(180).start();
    }

    void closeDrawer() {
        if (!mDrawerOpen) {
            return;
        }
        mDrawerOpen = false;
        mDrawer.animate().translationX(-mDrawerWidth).setDuration(170)
                .withEndAction(new Runnable() {
                    public void run() {
                        if (!mDrawerOpen) {
                            mDrawer.setVisibility(View.INVISIBLE);
                        }
                    }
                }).start();
        mScrim.animate().alpha(0f).setDuration(170)
                .withEndAction(new Runnable() {
                    public void run() {
                        if (!mDrawerOpen) {
                            mScrim.setVisibility(View.GONE);
                        }
                    }
                }).start();
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(mActivity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BG);
        bar.setPadding(dp(16), dp(10), dp(16), dp(8));

        if (SessionPreferences.UI_DRAWER.equals(mMode)) {
            FrameLayout menu = iconButton(android.R.drawable.ic_menu_more,
                    "Open navigation", new Runnable() {
                        public void run() {
                            openDrawer();
                        }
                    });
            bar.addView(menu, new LinearLayout.LayoutParams(dp(44), dp(44)));
        } else {
            TextView logo = new TextView(mActivity);
            logo.setText(">_");
            logo.setTextColor(ACCENT);
            logo.setTextSize(14.0f);
            logo.setGravity(Gravity.CENTER);
            logo.setTypeface(android.graphics.Typeface.MONOSPACE,
                    android.graphics.Typeface.BOLD);
            logo.setBackground(rounded(CARD, BORDER, 12));
            bar.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        }

        LinearLayout copy = new LinearLayout(mActivity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(11), 0, 0, 0);
        TextView title = new TextView(mActivity);
        title.setText("BionicShell");
        title.setTextColor(TEXT);
        title.setTextSize(19.0f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        copy.addView(title);
        TextView page = new TextView(mActivity);
        page.setText(LABELS[mActive].toUpperCase());
        page.setTextColor(ACCENT);
        page.setTextSize(10.5f);
        page.setLetterSpacing(0.12f);
        copy.addView(page);
        bar.addView(copy, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (mExtras != null) {
            LinearLayout actions = new LinearLayout(mActivity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            mExtras.buildTopBarActions(mActivity, actions);
            bar.addView(actions);
        }
        return bar;
    }

    private View buildBottomNav() {
        LinearLayout bar = new LinearLayout(mActivity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(BG);
        bar.addView(divider(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout row = new LinearLayout(mActivity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(5), dp(8), dp(6));
        for (int i = 0; i < LABELS.length; i++) {
            row.addView(navItem(i, false), new LinearLayout.LayoutParams(
                    0, dp(54), 1f));
        }
        bar.addView(row);
        return bar;
    }

    private LinearLayout buildDrawer(Extras extras) {
        LinearLayout panel = new LinearLayout(mActivity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(20), dp(18), dp(16));
        GradientDrawable background = new GradientDrawable();
        background.setColor(PANEL);
        background.setStroke(dp(1), BORDER);
        float radius = dp(24);
        background.setCornerRadii(new float[] { 0, 0, radius, radius, radius, radius, 0, 0 });
        panel.setBackground(background);
        panel.setElevation(dp(18));
        panel.setClickable(true);

        LinearLayout header = new LinearLayout(mActivity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = new TextView(mActivity);
        logo.setText(">_");
        logo.setTextColor(ACCENT);
        logo.setTextSize(14.0f);
        logo.setGravity(Gravity.CENTER);
        logo.setTypeface(android.graphics.Typeface.MONOSPACE,
                android.graphics.Typeface.BOLD);
        logo.setBackground(rounded(CARD, BORDER, 12));
        header.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout copy = new LinearLayout(mActivity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(11), 0, dp(6), 0);
        TextView title = new TextView(mActivity);
        title.setText("BionicShell");
        title.setTextColor(TEXT);
        title.setTextSize(20.0f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        copy.addView(title);
        TextView page = new TextView(mActivity);
        page.setText(LABELS[mActive]);
        page.setTextColor(MUTED);
        page.setTextSize(11.0f);
        copy.addView(page);
        header.addView(copy, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(iconButton(android.R.drawable.ic_menu_close_clear_cancel,
                "Close navigation", new Runnable() {
                    public void run() {
                        closeDrawer();
                    }
                }), new LinearLayout.LayoutParams(dp(44), dp(44)));
        panel.addView(header);

        TextView section = new TextView(mActivity);
        section.setText("NAVIGATION");
        section.setTextColor(FAINT);
        section.setTextSize(10.5f);
        section.setLetterSpacing(0.14f);
        section.setPadding(0, dp(26), 0, dp(8));
        panel.addView(section);

        for (int i = 0; i < LABELS.length; i++) {
            panel.addView(navItem(i, true));
        }

        if (extras != null) {
            ScrollView scroll = new ScrollView(mActivity);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout column = new LinearLayout(mActivity);
            column.setOrientation(LinearLayout.VERTICAL);
            extras.buildDrawerExtras(mActivity, column);
            scroll.addView(column);
            panel.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            panel.addView(new View(mActivity), new LinearLayout.LayoutParams(
                    0, 0, 1f));
        }

        TextView footer = new TextView(mActivity);
        footer.setText("Local runtime \u00b7 no root\nBionicShell " + versionName());
        footer.setTextColor(FAINT);
        footer.setTextSize(10.0f);
        footer.setLineSpacing(dp(3), 1f);
        footer.setPadding(0, dp(12), 0, 0);
        panel.addView(footer);
        return panel;
    }

    private View navItem(final int page, boolean drawer) {
        boolean selected = page == mActive;
        LinearLayout item = new LinearLayout(mActivity);
        item.setOrientation(drawer ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        item.setGravity(drawer
                ? (Gravity.CENTER_VERTICAL)
                : (Gravity.CENTER));
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(LABELS[page] + (selected ? ", selected" : ""));
        item.setPadding(dp(drawer ? 14 : 2), 0, dp(drawer ? 14 : 2), 0);
        if (drawer) {
            item.setBackground(selected
                    ? rounded(0x332dd4bf, 0x662dd4bf, 14)
                    : null);
        } else if (selected) {
            item.setBackground(rounded(0x332dd4bf, 0x662dd4bf, 14));
        }
        item.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                navigate(page);
            }
        });

        ImageView icon = new ImageView(mActivity);
        icon.setImageResource(ICONS[page]);
        icon.setColorFilter(selected ? ACCENT : MUTED);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (drawer) {
            item.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        } else {
            item.addView(icon, new LinearLayout.LayoutParams(dp(21), dp(21)));
        }

        TextView label = new TextView(mActivity);
        label.setText(LABELS[page]);
        label.setTextColor(selected ? ACCENT : MUTED);
        label.setTextSize(drawer ? 14.5f : 10.5f);
        label.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (drawer) {
            label.setPadding(dp(13), 0, 0, 0);
            item.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            label.setPadding(0, dp(3), 0, 0);
            item.addView(label);
        }

        if (drawer) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
            params.topMargin = dp(3);
            item.setLayoutParams(params);
        }
        return item;
    }

    private FrameLayout iconButton(int iconRes, String description, final Runnable action) {
        FrameLayout box = new FrameLayout(mActivity);
        box.setBackground(rounded(CARD, BORDER, 12));
        box.setClickable(true);
        box.setFocusable(true);
        box.setContentDescription(description);
        ImageView icon = new ImageView(mActivity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(MUTED);
        box.addView(icon, new FrameLayout.LayoutParams(
                dp(21), dp(21), Gravity.CENTER));
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                action.run();
            }
        });
        return box;
    }

    private void navigate(int page) {
        if (page == mActive) {
            closeDrawer();
            return;
        }
        Class<?> target;
        if (page == PAGE_SERVER) {
            target = ServerActivity.class;
        } else if (page == PAGE_SETTINGS) {
            target = AppSettingsActivity.class;
        } else if (page == PAGE_LOGS) {
            target = LogActivity.class;
        } else {
            target = MainActivity.class;
        }
        Intent intent = new Intent(mActivity, target);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (page == PAGE_LOGS) {
            intent.putExtra(LogActivity.EXTRA_CHANNEL, AppLog.SYSTEM);
        }
        mActivity.startActivity(intent);
        closeDrawer();
    }

    private View divider() {
        View view = new View(mActivity);
        view.setBackgroundColor(BORDER);
        return view;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (Color.alpha(stroke) != 0) {
            drawable.setStroke(dp(1), stroke);
        }
        return drawable;
    }

    private String versionName() {
        try {
            PackageInfo info = mActivity.getPackageManager()
                    .getPackageInfo(mActivity.getPackageName(), 0);
            return info.versionName;
        } catch (Exception exception) {
            return "";
        }
    }

    private int dp(int value) {
        return (int) (value * mActivity.getResources().getDisplayMetrics().density + 0.5f);
    }
}
