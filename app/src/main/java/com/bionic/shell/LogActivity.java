package com.bionic.shell;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class LogActivity extends Activity {
    public static final String EXTRA_CHANNEL = "channel";

    private String mUiMode;
    private AppNav mNav;
    private TextView mText;
    private ScrollView mScroll;
    private Button[] mTabs;
    private int mChannel;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mUiMode = SessionPreferences.getUiMode(this);
        AppLog.init(this);
        mChannel = getIntent().getIntExtra(EXTRA_CHANNEL, AppLog.SYSTEM);
        if (mChannel < 0 || mChannel >= AppLog.CHANNEL_COUNT) {
            mChannel = AppLog.SYSTEM;
        }
        buildUi();
    }

    protected void onResume() {
        super.onResume();
        if (!SessionPreferences.getUiMode(this).equals(mUiMode)) {
            recreate();
            return;
        }
        refresh();
    }

    public void onBackPressed() {
        if (mNav != null && mNav.onBackPressed()) {
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        mTabs = new Button[AppLog.CHANNEL_COUNT];
        for (int i = 0; i < AppLog.CHANNEL_COUNT; i++) {
            final int channel = i;
            Button tab = Ui.tabButton(this, AppLog.name(i));
            tab.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    selectChannel(channel);
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.rightMargin = dp(4);
            tabs.addView(tab, params);
            mTabs[i] = tab;
        }
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        HorizontalScrollView actionScroll = new HorizontalScrollView(this);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(button("Refresh", new View.OnClickListener() {
            public void onClick(View view) {
                refresh();
            }
        }));
        actions.addView(button("Copy", new View.OnClickListener() {
            public void onClick(View view) {
                copyCurrent();
            }
        }));
        actions.addView(button("Save", new View.OnClickListener() {
            public void onClick(View view) {
                saveCurrent();
            }
        }));
        actions.addView(button("Clear", new View.OnClickListener() {
            public void onClick(View view) {
                confirmClear();
            }
        }));
        actions.addView(button("Share report", new View.OnClickListener() {
            public void onClick(View view) {
                shareReport();
            }
        }));
        actionScroll.addView(actions);
        root.addView(actionScroll);

        mScroll = new ScrollView(this);
        mText = new TextView(this);
        mText.setTypeface(Typeface.MONOSPACE);
        mText.setTextSize(12.0f);
        mText.setTextColor(Ui.TEXT);
        mText.setTextIsSelectable(true);
        mText.setPadding(dp(8), dp(8), dp(8), dp(8));
        mScroll.addView(mText);
        root.addView(mScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        mNav = AppNav.install(this, root, AppNav.PAGE_LOGS, null, false);
        setContentView(mNav.getRoot());
        updateTabs();
    }

    private Button button(String label, View.OnClickListener listener) {
        Button button = Ui.compactButton(this, label);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(4);
        button.setLayoutParams(params);
        return button;
    }

    private void selectChannel(int channel) {
        mChannel = channel;
        updateTabs();
        refresh();
    }

    private void updateTabs() {
        for (int i = 0; i < mTabs.length; i++) {
            Ui.styleTab(this, mTabs[i], i == mChannel);
        }
    }

    private void refresh() {
        String text = AppLog.read(mChannel);
        mText.setText(text.length() == 0 ? "(no entries)" : text);
        mScroll.post(new Runnable() {
            public void run() {
                mScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void copyCurrent() {
        String text = AppLog.read(mChannel);
        if (text.length() == 0) {
            Toast.makeText(this, "No " + AppLog.name(mChannel) + " log entries",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(
                CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(
                "BionicShell " + AppLog.name(mChannel) + " log", text));
        Toast.makeText(this, AppLog.name(mChannel) + " log copied",
                Toast.LENGTH_SHORT).show();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("Clear " + AppLog.name(mChannel) + " log?")
                .setPositiveButton("Clear", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        AppLog.clear(mChannel);
                        refresh();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveCurrent() {
        String text = AppLog.read(mChannel);
        if (text.length() == 0) {
            Toast.makeText(this, "No " + AppLog.name(mChannel) + " log entries to save",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        java.io.File dir = null;
        try {
            if (SharedStorage.isAvailable(this)) {
                dir = SharedStorage.logs(this);
            }
        } catch (Exception ignored) {
        }
        if (dir == null) {
            dir = RuntimePaths.logs(this);
        }
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            Toast.makeText(this, "Cannot create logs directory", Toast.LENGTH_LONG).show();
            return;
        }
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                java.util.Locale.US).format(new java.util.Date());
        java.io.File file = new java.io.File(dir,
                "bionicshell-" + AppLog.name(mChannel).toLowerCase() + "-" + stamp + ".txt");
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(file);
            try {
                out.write(text.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            AppLog.appendLine(AppLog.SYSTEM, "logs: saved " + AppLog.name(mChannel)
                    + " log to " + file.getAbsolutePath());
            Toast.makeText(this, "Saved " + file.getName(), Toast.LENGTH_LONG).show();
        } catch (java.io.IOException exception) {
            Toast.makeText(this, "Save failed: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void shareReport() {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, "BionicShell diagnostics");
        intent.putExtra(Intent.EXTRA_TEXT, AppLog.report(this));
        startActivity(Intent.createChooser(intent, "Share diagnostics"));
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
