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
            params.rightMargin = dp(8);
            tabs.addView(tab, params);
            mTabs[i] = tab;
        }
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        // Actions row: Refresh/Copy/Clear left (wide spacing);
        // right side stacks Save Report over Share Report. Both
        // export the ENTIRE combined report as one file/text, so
        // a single tap replaces per-channel saves.
        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout leftActions = new LinearLayout(this);
        leftActions.setOrientation(LinearLayout.HORIZONTAL);
        leftActions.addView(button("Refresh", new View.OnClickListener() {
            public void onClick(View view) {
                refresh();
            }
        }));
        leftActions.addView(button("Copy", new View.OnClickListener() {
            public void onClick(View view) {
                copyCurrent();
            }
        }));
        leftActions.addView(button("Clear", new View.OnClickListener() {
            public void onClick(View view) {
                confirmClear();
            }
        }));
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        actionsRow.addView(leftActions, leftParams);
        LinearLayout reportActions = new LinearLayout(this);
        reportActions.setOrientation(LinearLayout.VERTICAL);
        Button saveReport = button("Save report", new View.OnClickListener() {
            public void onClick(View view) {
                saveCombinedReport();
            }
        });
        Button shareReportBtn = button("Share report", new View.OnClickListener() {
            public void onClick(View view) {
                shareReport();
            }
        });
        reportActions.addView(saveReport);
        reportActions.addView(shareReportBtn);
        actionsRow.addView(reportActions);
        root.addView(actionsRow);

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
        params.rightMargin = dp(8);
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

    private void saveCombinedReport() {
        java.io.File file = AppLog.saveReport(this);
        if (file == null) {
            Toast.makeText(this, "Save failed (no logs directory)", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Saved " + file.getName(), Toast.LENGTH_LONG).show();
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
