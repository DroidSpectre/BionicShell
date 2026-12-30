package com.bionic.shell;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class AppSettingsActivity extends Activity {
    public static final String EXTRA_RUN_REGRESSION = "run_regression";

    private static final int REQUEST_NOTIFICATIONS = 3001;
    private static final int REQUEST_STORAGE = 3002;

    private static final class PermissionRow {
        final int mKind;
        final TextView mState;
        final Button mAction;

        PermissionRow(int kind, TextView state, Button action) {
            mKind = kind;
            mState = state;
            mAction = action;
        }
    }

    private String mUiMode;
    private AppNav mNav;
    private TextView mStatus;
    private TextView mShared;
    private TextView mPackages;
    private Button mRegressionCheck;
    private Button mFullDiagnostic;
    private Button mVerify40;
    private boolean mRegressionRunning;
    private boolean mFullRunning;
    private boolean mVerify40Running;
    private PermissionRow[] mRows = new PermissionRow[0];

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mUiMode = SessionPreferences.getUiMode(this);
        buildUi();
        AppLog.appendLine(AppLog.SYSTEM, "settings: opened");
        if (state == null && getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_RUN_REGRESSION, false)) {
            runRegressionCheck();
        }
    }

    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_RUN_REGRESSION, false)) {
            runRegressionCheck();
        }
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

    private void runFullDiagnostic() {
        if (mFullRunning) {
            return;
        }
        mFullRunning = true;
        if (mFullDiagnostic != null) {
            mFullDiagnostic.setEnabled(false);
            mFullDiagnostic.setText("Running full diagnostic...");
        }
        AppLog.appendLine(AppLog.SYSTEM, "full diagnostic requested");
        new Thread(new Runnable() {
            public void run() {
                final String result = FullDiagnostic.run(AppSettingsActivity.this);
                FullDiagnostic.saveReport(AppSettingsActivity.this, result);
                runOnUiThread(new Runnable() {
                    public void run() {
                        mFullRunning = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (mFullDiagnostic != null) {
                            mFullDiagnostic.setEnabled(true);
                            mFullDiagnostic.setText("Run full diagnostic");
                        }
                        new AlertDialog.Builder(AppSettingsActivity.this)
                                .setTitle("Full diagnostic")
                                .setMessage(result)
                                .setPositiveButton("Close", null)
                                .show();
                    }
                });
            }
        }, "bionicshell-full-diagnostic").start();
    }

    private void runVerify40() {
        if (mVerify40Running) {
            return;
        }
        mVerify40Running = true;
        if (mVerify40 != null) {
            mVerify40.setEnabled(false);
            mVerify40.setText("Running verify40 battery...");
        }
        AppLog.appendLine(AppLog.SYSTEM, "verify40 battery requested");
        new Thread(new Runnable() {
            public void run() {
                final String result = Verify40.run(AppSettingsActivity.this);
                Verify40.saveReport(AppSettingsActivity.this, result);
                runOnUiThread(new Runnable() {
                    public void run() {
                        mVerify40Running = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (mVerify40 != null) {
                            mVerify40.setEnabled(true);
                            mVerify40.setText("Run verify40 battery");
                        }
                        new AlertDialog.Builder(AppSettingsActivity.this)
                                .setTitle("Verify40 battery")
                                .setMessage(result)
                                .setPositiveButton("Close", null)
                                .show();
                    }
                });
            }
        }, "bionicshell-verify40").start();
    }

    private void runRegressionCheck() {
        if (mRegressionRunning) {
            return;
        }
        mRegressionRunning = true;
        if (mRegressionCheck != null) {
            mRegressionCheck.setEnabled(false);
            mRegressionCheck.setText("Running regression check...");
        }
        AppLog.appendLine(AppLog.SYSTEM, "regression check requested");
        new Thread(new Runnable() {
            public void run() {
                final String result = RegressionSelfTest.run(AppSettingsActivity.this);
                RegressionSelfTest.saveReport(AppSettingsActivity.this, result);
                runOnUiThread(new Runnable() {
                    public void run() {
                        mRegressionRunning = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (mRegressionCheck != null) {
                            mRegressionCheck.setEnabled(true);
                            mRegressionCheck.setText("Run regression check");
                        }
                        new AlertDialog.Builder(AppSettingsActivity.this)
                                .setTitle("Regression check")
                                .setMessage(result)
                                .setPositiveButton("Close", null)
                                .show();
                    }
                });
            }
        }, "bionicshell-regression-check").start();
    }

    private void buildUi() {
        ScrollView root = new ScrollView(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        content.setPadding(pad, pad, pad, pad);
        root.addView(content);

        section(content, "STATUS");
        mStatus = Ui.body(this, "");
        content.addView(mStatus);

        buildThemeSection(content);

        section(content, "PERMISSIONS");
        PermissionMatrix.Entry[] entries = PermissionMatrix.entriesFor(Build.VERSION.SDK_INT);
        mRows = new PermissionRow[entries.length];
        for (int i = 0; i < entries.length; i++) {
            mRows[i] = buildPermissionRow(content, entries[i]);
        }

        section(content, "STORAGE");
        mShared = Ui.body(this, "");
        content.addView(mShared);

        section(content, "PACKAGES");
        mPackages = Ui.body(this, "");
        content.addView(mPackages);

        content.addView(Ui.note(this, "Reads the signed repository index from the shared "
                + "file cabinet. Package installation is handled by bpm."));

        Button packagesCheck = button("Check repo");
        packagesCheck.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                AppLog.appendLine(AppLog.SYSTEM, "packages: check requested");
                refreshPackages();
            }
        });
        content.addView(packagesCheck);

        Button packagesLog = button("Open package log");
        packagesLog.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                startActivity(new Intent(AppSettingsActivity.this, LogActivity.class)
                        .putExtra(LogActivity.EXTRA_CHANNEL, AppLog.SYSTEM));
            }
        });
        content.addView(packagesLog);

        section(content, "RUNTIME");
        content.addView(Ui.note(this, "Bionic, glibc, and musl launch through the packaged "
                + "loaders. The runtime check runs the fixture matrix and DNS/exec shims. "
                + "The regression check also starts and stops the server, sends one chat, "
                + "and checks shell cleanup and the four-shell cap. Full diagnostic runs "
                + "everything plus live version smokes for every bundled package and "
                + "interactive launch/close of nano, less, and tmux. The verify40 "
                + "battery runs the 0.12.40 first-launch list (new applets, zip, "
                + "rsync, script) in order."));
        mFullDiagnostic = button("Run full diagnostic");
        mFullDiagnostic.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                runFullDiagnostic();
            }
        });
        content.addView(mFullDiagnostic);
        mVerify40 = button("Run verify40 battery");
        mVerify40.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                runVerify40();
            }
        });
        content.addView(mVerify40);
        final Button runtimeCheck = button("Run runtime check");
        runtimeCheck.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                runtimeCheck.setEnabled(false);
                runtimeCheck.setText("Running runtime check...");
                AppLog.appendLine(AppLog.SYSTEM, "runtime check started");
                new Thread(new Runnable() {
                    public void run() {
                        final String result = RuntimeSelfTest.run(AppSettingsActivity.this);
                        RuntimeSelfTest.saveReport(AppSettingsActivity.this, result);
                        AppLog.appendLine(AppLog.SYSTEM, "runtime check finished");
                        AppLog.appendLine(AppLog.SYSTEM, "runtime check report:\n" + result);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                runtimeCheck.setEnabled(true);
                                runtimeCheck.setText("Run runtime check");
                                new AlertDialog.Builder(AppSettingsActivity.this)
                                        .setTitle("Runtime check")
                                        .setMessage(result)
                                        .setPositiveButton("Close", null)
                                        .show();
                            }
                        });
                    }
                }, "bionicshell-runtime-check").start();
            }
        });
        content.addView(runtimeCheck);

        mRegressionCheck = button("Run regression check");
        mRegressionCheck.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                runRegressionCheck();
            }
        });
        content.addView(mRegressionCheck);

        section(content, "SHELLS");
        CheckBox wake = new CheckBox(this);
        wake.setText("Keep CPU awake while shells run");
        Ui.styleCheckBox(this, wake);
        wake.setChecked(SessionPreferences.isWakelockEnabled(this));
        wake.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                SessionPreferences.setWakelockEnabled(AppSettingsActivity.this, checked);
                AppLog.appendLine(AppLog.SYSTEM, "settings: shell wakelock=" + checked);
            }
        });
        content.addView(wake);

        section(content, "SERVER");
        Button server = button("Server settings");
        server.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                startActivity(new Intent(AppSettingsActivity.this, SettingsActivity.class));
            }
        });
        content.addView(server);

        section(content, "DIAGNOSTICS");
        Button logs = button("Logs");
        logs.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                startActivity(new Intent(AppSettingsActivity.this, LogActivity.class)
                        .putExtra(LogActivity.EXTRA_CHANNEL, AppLog.SYSTEM));
            }
        });
        content.addView(logs);

        TextView note = Ui.note(this, "Permission state refreshes automatically when you "
                + "return from a system dialog.");
        note.setPadding(0, dp(16), 0, 0);
        content.addView(note);

        mNav = AppNav.install(this, root, AppNav.PAGE_SETTINGS, null, false);
        setContentView(mNav.getRoot());
    }

    private void buildThemeSection(LinearLayout content) {
        section(content, "NAVIGATION LAYOUT");
        LinearLayout card = Ui.card(this);
        card.setPadding(dp(16), dp(15), dp(16), dp(16));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.label(this, "Navigation layout");
        title.setTextSize(17.0f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = new TextView(this);
        pill.setText("LAYOUT A / B");
        pill.setTextColor(Ui.ACCENT);
        pill.setTextSize(10.0f);
        pill.setAllCaps(true);
        pill.setLetterSpacing(0.08f);
        pill.setPadding(dp(9), dp(5), dp(9), dp(5));
        pill.setBackground(rounded(Ui.ACCENT_SOFT, Ui.ACCENT_BORDER, 99));
        titleRow.addView(pill);
        card.addView(titleRow);

        TextView description = Ui.body(this, "Choose how to move between Terminal, "
                + "Server, Settings, and Logs. Switching recreates the current screen; "
                + "running shells are kept.");
        description.setPadding(0, dp(5), 0, dp(10));
        card.addView(description);

        card.addView(layoutChoice("A", "Bottom tabs", SessionPreferences.UI_TABS,
                Ui.ACCENT));
        card.addView(layoutChoice("B", "Navigation drawer", SessionPreferences.UI_DRAWER,
                Ui.ACCENT));
        content.addView(card);
    }

    private View layoutChoice(String code, String title, final String mode, int accent) {
        boolean selected = mode.equals(SessionPreferences.getUiMode(this));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        row.setBackground(selected
                ? rounded(withAlpha(accent, 0x2e), withAlpha(accent, 0x88), 14)
                : rounded(Ui.PANEL, Ui.BORDER, 14));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(title + (selected ? ", selected" : ""));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                chooseLayout(mode);
            }
        });

        TextView badge = new TextView(this);
        badge.setText(code);
        badge.setTextColor(selected ? accent : Ui.MUTED);
        badge.setTextSize(14.0f);
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setBackground(rounded(selected
                ? withAlpha(accent, 0x2e) : Ui.CARD,
                selected ? withAlpha(accent, 0x88) : Ui.BORDER, 10));
        row.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(11), 0, dp(6), 0);
        TextView label = Ui.label(this, title);
        label.setTextSize(14.0f);
        copy.addView(label);
        TextView sub = Ui.note(this, "Layout " + code);
        sub.setTextSize(10.5f);
        copy.addView(sub);
        row.addView(copy, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (selected) {
            TextView check = new TextView(this);
            check.setText("\u2713");
            check.setTextColor(accent);
            check.setTextSize(18.0f);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(check);
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(7);
        row.setLayoutParams(params);
        return row;
    }

    private void chooseLayout(String mode) {
        if (mode.equals(SessionPreferences.getUiMode(this))) {
            return;
        }
        SessionPreferences.setUiMode(this, mode);
        AppLog.appendLine(AppLog.SYSTEM, "settings: navigation layout=" + mode);
        recreate();
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (android.graphics.Color.alpha(stroke) != 0) {
            drawable.setStroke(dp(1), stroke);
        }
        return drawable;
    }

    private int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }

    private PermissionRow buildPermissionRow(LinearLayout content,
                                             PermissionMatrix.Entry entry) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blockParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        blockParams.bottomMargin = dp(10);
        block.setLayoutParams(blockParams);

        TextView label = Ui.label(this, entry.getLabel());
        label.setTextSize(15.0f);
        block.addView(label);

        block.addView(Ui.note(this, entry.getSummary()));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        controlsParams.topMargin = dp(4);
        controls.setLayoutParams(controlsParams);

        TextView state = new TextView(this);
        state.setTextSize(13.0f);
        controls.addView(state);

        final int kind = entry.getKind();
        Button action = button("");
        action.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                onPermissionAction(kind);
            }
        });
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actionParams.leftMargin = dp(12);
        action.setLayoutParams(actionParams);
        controls.addView(action);

        block.addView(controls);
        content.addView(block);
        return new PermissionRow(kind, state, action);
    }

    private void refresh() {
        boolean notificationGranted = Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        boolean allFilesGranted = Build.VERSION.SDK_INT >= 30
                && Environment.isExternalStorageManager();
        boolean legacyStorageGranted = supportsLegacyStorage()
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        boolean batteryExempt = isBatteryExempt();

        for (int i = 0; i < mRows.length; i++) {
            PermissionRow row = mRows[i];
            int value = PermissionMatrix.state(row.mKind, Build.VERSION.SDK_INT,
                    notificationGranted, allFilesGranted, legacyStorageGranted, batteryExempt);
            row.mState.setText(PermissionMatrix.stateLabel(value));
            row.mState.setTextColor(value == PermissionMatrix.STATE_GRANTED
                    ? Ui.OK : Ui.WARN);
            boolean granted = value == PermissionMatrix.STATE_GRANTED;
            row.mAction.setText(granted ? "Manage" : "Grant");
            row.mAction.setVisibility(value == PermissionMatrix.STATE_UNAVAILABLE
                    ? View.GONE : View.VISIBLE);
        }

        StringBuilder status = new StringBuilder();
        status.append("Version: ").append(versionName()).append('\n');
        status.append("Device: ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append('\n');
        status.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
        status.append("ABI: ").append(abi).append('\n');
        status.append("Shells: ")
                .append(TerminalSessionManager.get().summary())
                .append('\n');
        if (LlamaRuntime.isRunning()) {
            status.append("Server: running at ").append(LlamaRuntime.getBaseUrl());
        } else {
            status.append("Server: stopped");
        }
        mStatus.setText(status.toString());

        StringBuilder storage = new StringBuilder();
        storage.append("App home: ").append(RuntimePaths.home(this).getAbsolutePath())
                .append('\n');
        storage.append("Shared root: ")
                .append(SharedStorage.isAvailable(this)
                        ? SharedStorage.root(this).getAbsolutePath() : "not granted")
                .append('\n');
        storage.append("Models: ").append(RuntimePaths.models(this).getAbsolutePath())
                .append('\n');
        storage.append("Logs: ").append(RuntimePaths.logs(this).getAbsolutePath())
                .append('\n');
        storage.append("Shared storage: ")
                .append(SharedStorage.isAvailable(this) ? "full access" : "app folders only");
        mShared.setText(storage.toString());

        refreshPackages();
    }

    private void refreshPackages() {
        if (mPackages == null) {
            return;
        }
        PackageRepository.Status status = PackageRepository.inspect(this);
        StringBuilder text = new StringBuilder();
        text.append("Repository: ").append(status.repository).append('\n');
        text.append("Channel: ").append(status.channel).append('\n');
        text.append("ABI: ").append(status.arch).append(" / ").append(status.abi).append('\n');
        text.append("Updated: ").append(status.updated.length() == 0
                ? "unknown" : status.updated).append('\n');
        text.append("Signature: ").append(status.signature).append('\n');
        text.append("Packages: ").append(status.packageCount);
        if (status.error.length() > 0) {
            text.append('\n').append(status.error);
        }
        mPackages.setText(text.toString());
        mPackages.setTextColor(status.isReady() ? Ui.MUTED : Ui.WARN);
        AppLog.appendLine(AppLog.SYSTEM, "packages: repository=" + status.repository
                + " signature=" + status.signature
                + " count=" + status.packageCount
                + (status.error.length() == 0 ? "" : " error=" + status.error));
    }

    private void onPermissionAction(int kind) {
        if (kind == PermissionMatrix.KIND_NOTIFICATIONS) {
            boolean granted = Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            if (granted || Build.VERSION.SDK_INT < 33) {
                openNotificationSettings();
            } else {
                AppLog.appendLine(AppLog.SYSTEM, "permission request: notifications");
                requestPermissions(
                        new String[] { Manifest.permission.POST_NOTIFICATIONS },
                        REQUEST_NOTIFICATIONS);
            }
            return;
        }
        if (kind == PermissionMatrix.KIND_ALL_FILES) {
            AppLog.appendLine(AppLog.SYSTEM, "permission screen: all files access");
            openAllFilesSettings();
            return;
        }
        if (kind == PermissionMatrix.KIND_LEGACY_STORAGE) {
            AppLog.appendLine(AppLog.SYSTEM, "permission request: legacy storage");
            requestPermissions(new String[] {
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQUEST_STORAGE);
            return;
        }
        if (kind == PermissionMatrix.KIND_BATTERY) {
            AppLog.appendLine(AppLog.SYSTEM, "permission screen: battery optimization");
            openBatterySettings();
        }
    }

    private void openNotificationSettings() {
        Intent primary = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        primary.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        Intent fallback = appDetailsIntent();
        try {
            startActivity(primary);
        } catch (ActivityNotFoundException exception) {
            startActivity(fallback);
        }
    }

    private void openAllFilesSettings() {
        Intent primary = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        primary.setData(Uri.parse("package:" + getPackageName()));
        Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        try {
            startActivity(primary);
        } catch (ActivityNotFoundException exception) {
            try {
                startActivity(fallback);
            } catch (ActivityNotFoundException ignored) {
                startActivity(appDetailsIntent());
            }
        }
    }

    private void openBatterySettings() {
        if (isBatteryExempt()) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            return;
        }
        Intent primary = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        primary.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(primary);
        } catch (ActivityNotFoundException exception) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                startActivity(appDetailsIntent());
            }
        }
    }

    private Intent appDetailsIntent() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + getPackageName()));
        return intent;
    }

    private boolean isBatteryExempt() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean supportsLegacyStorage() {
        return PermissionMatrix.supportsLegacyStorage(Build.VERSION.SDK_INT);
    }

    private String versionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception exception) {
            return "unknown";
        }
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE) {
            boolean storageGranted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            AppLog.appendLine(AppLog.SYSTEM, "permission result: storage="
                    + (storageGranted ? "granted" : "denied"));
            refresh();
            return;
        }
        if (requestCode != REQUEST_NOTIFICATIONS) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        AppLog.appendLine(AppLog.SYSTEM, "permission result: notifications="
                + (granted ? "granted" : "denied"));
        if (!granted) {
            Toast.makeText(this,
                    "Notifications stay off until allowed in system settings",
                    Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private Button button(String label) {
        return Ui.button(this, label);
    }

    private void section(LinearLayout content, String label) {
        content.addView(Ui.section(this, label));
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
