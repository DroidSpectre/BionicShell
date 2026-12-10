package com.bionic.shell;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQUEST_SAVE = 1001;
    private static final String STATE_ACTIVE = "active_shell";

    private String mUiMode;
    private int mActiveId = -1;
    private TerminalView mTerminal;
    private TerminalSession mSession;
    private TextView mStatus;
    private String mPendingSaveText = "";
    private AppNav mNav;
    private TextView mDrawerStatus;
    private LinearLayout mDrawerSessions;
    private HorizontalScrollView mTabScroll;
    private LinearLayout mTabStrip;
    private Button mCtrlButton;

    private final TerminalSessionManager.Listener mManagerListener =
            new TerminalSessionManager.Listener() {
                public void onSessionsChanged() {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            syncActiveSession();
                            refreshSessionUi();
                        }
                    });
                }
            };

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mUiMode = SessionPreferences.getUiMode(this);
        mActiveId = state != null
                ? state.getInt(STATE_ACTIVE, SessionPreferences.getActiveId(this))
                : SessionPreferences.getActiveId(this);
        buildUi();
        TerminalSessionManager.get().addListener(mManagerListener);
        ensureInitialSession();
        refreshSessionUi();
    }

    protected void onResume() {
        super.onResume();
        String mode = SessionPreferences.getUiMode(this);
        if (!mode.equals(mUiMode)) {
            recreate();
            return;
        }
        if (mTerminal != null) {
            mTerminal.requestFocus();
        }
        refreshSessionUi();
    }

    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (mNav != null) {
            mNav.onConfigurationChanged();
        }
        if (mTerminal != null) {
            mTerminal.refreshAfterLayout();
        }
    }

    public void onBackPressed() {
        if (mNav != null && mNav.onBackPressed()) {
            return;
        }
        super.onBackPressed();
    }

    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(STATE_ACTIVE, mActiveId);
    }

    protected void onDestroy() {
        TerminalSessionManager.get().removeListener(mManagerListener);
        if (mActiveId >= 0) {
            TerminalSessionManager.get().detach(mActiveId);
        }
        super.onDestroy();
    }

    private void buildUi() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Ui.BG);

        mTabScroll = new HorizontalScrollView(this);
        mTabScroll.setHorizontalScrollBarEnabled(false);
        mTabScroll.setBackgroundColor(Ui.PANEL);
        mTabScroll.setVisibility(SessionPreferences.UI_TABS.equals(mUiMode)
                ? View.VISIBLE : View.GONE);
        mTabStrip = new LinearLayout(this);
        mTabStrip.setOrientation(LinearLayout.HORIZONTAL);
        int tabPad = Ui.dp(this, 4);
        mTabStrip.setPadding(Ui.dp(this, 6), tabPad, Ui.dp(this, 6), tabPad);
        mTabScroll.addView(mTabStrip);
        content.addView(mTabScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        mStatus = new TextView(this);
        mStatus.setTextColor(Ui.WARN);
        mStatus.setTextSize(12.0f);
        mStatus.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 4));
        mStatus.setVisibility(View.GONE);
        content.addView(mStatus);

        mTerminal = new TerminalView(this);
        mTerminal.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));
        mTerminal.setCtrlListener(new TerminalView.CtrlListener() {
            public void onCtrlStateChanged(boolean sticky) {
                updateCtrlButton(sticky);
            }
        });
        content.addView(mTerminal);

        HorizontalScrollView keyScroll = new HorizontalScrollView(this);
        keyScroll.setHorizontalScrollBarEnabled(false);
        keyScroll.setBackgroundColor(Ui.PANEL);
        keyScroll.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        LinearLayout keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.setGravity(Gravity.CENTER_VERTICAL);
        keys.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);

        mCtrlButton = addKey(keys, "CTRL", KeyEvent.KEYCODE_CTRL_LEFT, 0);
        mCtrlButton.setContentDescription("Sticky control modifier");
        mCtrlButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                mTerminal.setCtrlSticky(!mTerminal.isCtrlSticky());
                mTerminal.requestFocus();
            }
        });
        updateCtrlButton(false);

        addKey(keys, "Esc", KeyEvent.KEYCODE_ESCAPE, 0);
        addKey(keys, "Tab", KeyEvent.KEYCODE_TAB, 0);
        addKey(keys, "\u2190", KeyEvent.KEYCODE_DPAD_LEFT, 0);
        addKey(keys, "\u2191", KeyEvent.KEYCODE_DPAD_UP, 0);
        addKey(keys, "\u2193", KeyEvent.KEYCODE_DPAD_DOWN, 0);
        addKey(keys, "\u2192", KeyEvent.KEYCODE_DPAD_RIGHT, 0);
        addKey(keys, "Home", KeyEvent.KEYCODE_MOVE_HOME, 0);
        addKey(keys, "End", KeyEvent.KEYCODE_MOVE_END, 0);
        addText(keys, "|");
        addText(keys, "-");
        addText(keys, "/");
        addText(keys, "~");
        keyScroll.addView(keys);
        content.addView(keyScroll);

        mNav = AppNav.install(this, content, AppNav.PAGE_TERMINAL,
                new AppNav.Extras() {
                    public void buildTopBarActions(Activity activity, LinearLayout row) {
                        TextView keyboard = Ui.symbolButton(activity, "\u2328\uFE0F",
                                "Show keyboard");
                        keyboard.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View view) {
                                mTerminal.performClick();
                            }
                        });
                        addTopBarAction(row, keyboard);

                        TextView transcript = Ui.symbolButton(activity, "\uD83D\uDCC4",
                                "Terminal transcript");
                        transcript.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View view) {
                                showTranscriptActions();
                            }
                        });
                        addTopBarAction(row, transcript);
                    }

                    public void buildDrawerExtras(Activity activity, LinearLayout column) {
                        MainActivity.this.buildDrawerExtras(column);
                    }
                }, true);
        final View root = mNav.getRoot();
        setContentView(root);
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    public void onGlobalLayout() {
                        if (mTerminal != null) {
                            mTerminal.refreshAfterLayout();
                        }
                        root.invalidate();
                    }
                });
    }

    private void buildDrawerExtras(LinearLayout column) {
        mDrawerStatus = Ui.body(this, "");
        mDrawerStatus.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 10));
        column.addView(mDrawerStatus);

        TextView section = Ui.section(this, "SHELLS");
        section.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        column.addView(section);

        mDrawerSessions = new LinearLayout(this);
        mDrawerSessions.setOrientation(LinearLayout.VERTICAL);
        column.addView(mDrawerSessions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        dividerParams.topMargin = Ui.dp(this, 10);
        dividerParams.bottomMargin = Ui.dp(this, 10);
        column.addView(Ui.divider(this), dividerParams);

        Button transcript = Ui.button(this, "Terminal transcript");
        transcript.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                mNav.closeDrawer();
                showTranscriptActions();
            }
        });
        column.addView(transcript, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void updateDrawerStatus() {
        if (mDrawerStatus == null) {
            return;
        }
        String model = "none";
        String modelPath = ServerSettings.getModelPath(this);
        if (LlamaRuntime.isRunning()) {
            String activePath = LlamaRuntime.getModelPath();
            if (activePath.length() > 0) {
                modelPath = activePath;
            }
        }
        if (modelPath.length() > 0) {
            File file = new File(modelPath);
            model = file.getName() + (file.isFile() ? "" : " (missing)");
        }
        String server = "stopped";
        if (LlamaRuntime.isRunning()) {
            server = "running at " + LlamaRuntime.getBaseUrl();
        }
        TerminalSessionManager.Session active =
                TerminalSessionManager.get().get(mActiveId);
        String activeLabel = active == null ? "none" : active.getLabel();
        mDrawerStatus.setText("Active: " + activeLabel
                + "\nShells: " + TerminalSessionManager.get().summary()
                + "\nUI: " + (SessionPreferences.UI_TABS.equals(mUiMode) ? "tabs" : "drawer")
                + "\nModel: " + model + "\nServer: " + server);
    }

    private void ensureInitialSession() {
        TerminalSessionManager manager = TerminalSessionManager.get();
        if (manager.count() == 0) {
            startSession();
            return;
        }
        if (manager.get(mActiveId) == null) {
            mActiveId = firstSessionId();
        }
        if (mActiveId > 0) {
            attachSession(mActiveId);
        }
    }

    private void syncActiveSession() {
        TerminalSessionManager manager = TerminalSessionManager.get();
        if (mActiveId >= 0 && manager.get(mActiveId) != null) {
            return;
        }
        mActiveId = -1;
        mSession = null;
        if (mTerminal != null) {
            mTerminal.setSession(null);
        }
        int id = firstSessionId();
        if (id > 0) {
            attachSession(id);
        } else {
            showStatus("No shells. Use + New to start one.");
        }
    }

    private int firstSessionId() {
        List<TerminalSessionManager.Session> sessions =
                TerminalSessionManager.get().sessions();
        for (TerminalSessionManager.Session session : sessions) {
            if (session.isRunning()) {
                return session.getId();
            }
        }
        return sessions.isEmpty() ? -1 : sessions.get(0).getId();
    }

    private void startSession() {
        if (TerminalSessionManager.get().count() >= TerminalSessionManager.MAX_SESSIONS) {
            Toast.makeText(this, "Four shells are already open", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            TerminalSessionManager.Session session =
                    TerminalSessionManager.get().start(this, 24, 80);
            attachSession(session.getId());
            mStatus.setVisibility(View.GONE);
        } catch (IOException exception) {
            AppLog.appendLine("shell start failed: " + exception.getMessage());
            showStatus("Cannot start shell: " + exception.getMessage());
            Toast.makeText(this, "Cannot start shell", Toast.LENGTH_LONG).show();
        }
        refreshSessionUi();
    }

    private void attachSession(int id) {
        TerminalSessionManager.Session session = TerminalSessionManager.get().get(id);
        if (session == null) {
            return;
        }
        if (mActiveId >= 0) {
            TerminalSessionManager.get().detach(mActiveId);
        }
        mActiveId = id;
        mSession = session.getTerminal();
        TerminalSessionManager.get().attach(id, listenerFor(id));
        SessionPreferences.setActiveId(this, id);
        mTerminal.setSession(mSession);
        mTerminal.requestFocus();
        if (session.hasExited()) {
            showStatus(session.getLabel() + " exited with status " + session.getExitStatus());
        } else {
            mStatus.setVisibility(View.GONE);
        }
    }

    private TerminalSession.Listener listenerFor(final int id) {
        return new TerminalSession.Listener() {
            public void onScreenChanged() {
                if (mActiveId == id && mTerminal != null) {
                    mTerminal.invalidate();
                }
            }

            public void onExit(int status) {
                if (mActiveId == id) {
                    showStatus("Shell " + id + " exited with status " + status);
                }
                refreshSessionUi();
            }
        };
    }

    private void switchTo(int id) {
        if (mActiveId == id && mSession != null && mSession.isRunning()) {
            if (mNav != null) {
                mNav.closeDrawer();
            }
            mTerminal.requestFocus();
            return;
        }
        attachSession(id);
        refreshSessionUi();
        if (mNav != null) {
            mNav.closeDrawer();
        }
    }

    private void newSession() {
        startSession();
        if (mNav != null) {
            mNav.closeDrawer();
        }
    }

    private void restartSession(int id) {
        try {
            TerminalSessionManager.get().restart(this, id, 24, 80);
            attachSession(id);
            mStatus.setVisibility(View.GONE);
        } catch (IOException exception) {
            showStatus("Cannot restart shell: " + exception.getMessage());
            Toast.makeText(this, "Cannot restart shell", Toast.LENGTH_LONG).show();
        }
        refreshSessionUi();
    }

    private void stopSession(final int id) {
        TerminalSessionManager.Session session = TerminalSessionManager.get().get(id);
        if (session == null) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Terminate " + session.getLabel() + "?")
                .setMessage("Other shells keep running.")
                .setPositiveButton("Terminate", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        doStopSession(id);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void doStopSession(int id) {
        TerminalSessionManager.get().close(id);
        refreshSessionUi();
    }

    private void sessionActions(final int id) {
        TerminalSessionManager.Session session = TerminalSessionManager.get().get(id);
        if (session == null) {
            return;
        }
        String[] items = new String[] { "Restart shell", "Terminate shell" };
        new AlertDialog.Builder(this)
                .setTitle(session.getLabel())
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            restartSession(id);
                        } else {
                            stopSession(id);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshSessionUi() {
        rebuildDrawerSessions();
        if (SessionPreferences.UI_TABS.equals(mUiMode)) {
            rebuildTabs();
        }
        updateDrawerStatus();
    }

    private void rebuildDrawerSessions() {
        if (mDrawerSessions == null) {
            return;
        }
        mDrawerSessions.removeAllViews();
        List<TerminalSessionManager.Session> sessions =
                TerminalSessionManager.get().sessions();
        if (sessions.isEmpty()) {
            TextView empty = Ui.note(this, "No shells open.");
            empty.setPadding(0, dp(4), 0, dp(6));
            mDrawerSessions.addView(empty);
        }
        for (int i = 0; i < sessions.size(); i++) {
            final TerminalSessionManager.Session session = sessions.get(i);
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setBackgroundColor(session.getId() == mActiveId
                    ? Ui.ACCENT_SOFT : 0x00000000);
            int pad = dp(6);
            block.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams blockParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            blockParams.bottomMargin = dp(4);
            block.setLayoutParams(blockParams);

            Button label = Ui.compactButton(this, session.getLabel());
            label.setTextSize(14.0f);
            label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            label.setBackgroundColor(0x00000000);
            label.setPadding(0, 0, 0, 0);
            label.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    switchTo(session.getId());
                }
            });
            block.addView(label);

            TextView state = Ui.note(this, statusText(session));
            state.setTextColor(session.isRunning() ? Ui.OK : Ui.DANGER);
            block.addView(state);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            Button restart = smallButton("Restart");
            restart.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    restartSession(session.getId());
                }
            });
            actions.addView(restart);
            Button stop = smallButton("Stop");
            stop.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    stopSession(session.getId());
                }
            });
            actions.addView(stop);
            block.addView(actions);
            mDrawerSessions.addView(block);
        }

        Button add = Ui.compactButton(this,
                TerminalSessionManager.get().count() >= TerminalSessionManager.MAX_SESSIONS
                        ? "4 / 4 shells" : "+ New shell");
        add.setEnabled(TerminalSessionManager.get().count()
                < TerminalSessionManager.MAX_SESSIONS);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                newSession();
            }
        });
        mDrawerSessions.addView(add, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void rebuildTabs() {
        if (mTabStrip == null) {
            return;
        }
        mTabStrip.removeAllViews();
        List<TerminalSessionManager.Session> sessions =
                TerminalSessionManager.get().sessions();
        for (int i = 0; i < sessions.size(); i++) {
            final TerminalSessionManager.Session session = sessions.get(i);
            boolean selected = session.getId() == mActiveId;
            Button tab = Ui.tabButton(this, session.getLabel());
            Ui.styleTab(this, tab, selected);
            if (!selected) {
                tab.setTextColor(session.isRunning() ? Ui.TEXT : Ui.DANGER);
            }
            tab.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    switchTo(session.getId());
                }
            });
            tab.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View view) {
                    sessionActions(session.getId());
                    return true;
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.rightMargin = dp(2);
            mTabStrip.addView(tab, params);
        }

        boolean full = TerminalSessionManager.get().count()
                >= TerminalSessionManager.MAX_SESSIONS;
        Button add = Ui.tabButton(this, full ? "4/4" : "+ New");
        add.setEnabled(!full);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                newSession();
            }
        });
        mTabStrip.addView(add);

        Button actions = Ui.tabButton(this, "...");
        actions.setContentDescription("Active shell actions");
        actions.setEnabled(mActiveId >= 0);
        actions.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                if (mActiveId >= 0) {
                    sessionActions(mActiveId);
                }
            }
        });
        mTabStrip.addView(actions);
    }

    private String statusText(TerminalSessionManager.Session session) {
        if (session.isRunning()) {
            return "running · pid " + session.getPid();
        }
        if (session.hasExited()) {
            return "exited (" + session.getExitStatus() + ")";
        }
        return "starting";
    }

    private Button smallButton(String label) {
        return Ui.compactButton(this, label);
    }

    private void showStatus(String text) {
        if (mStatus == null) {
            return;
        }
        mStatus.setText(text);
        mStatus.setVisibility(View.VISIBLE);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void addTopBarAction(LinearLayout row, View button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 36), Ui.dp(this, 36));
        params.leftMargin = Ui.dp(this, 6);
        row.addView(button, params);
    }

    private void updateCtrlButton(boolean sticky) {
        if (mCtrlButton == null) {
            return;
        }
        Ui.styleKey(this, mCtrlButton, sticky);
    }

    private Button addKey(LinearLayout row, String label, final int keyCode,
                         final int metaState) {
        Button button = Ui.keyButton(this, label);
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                mTerminal.sendKey(keyCode, metaState);
                mTerminal.requestFocus();
            }
        });
        row.addView(button, keyParams());
        return button;
    }

    private void addText(LinearLayout row, final String text) {
        Button button = Ui.keyButton(this, text);
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                mTerminal.sendText(text);
                mTerminal.requestFocus();
            }
        });
        row.addView(button, keyParams());
    }

    private LinearLayout.LayoutParams keyParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 42), Ui.dp(this, 34));
        params.rightMargin = Ui.dp(this, 4);
        return params;
    }

    private String transcript() {
        if (mSession == null) {
            return "";
        }
        synchronized (mSession.getBufferLock()) {
            return mSession.getBuffer().copyAll();
        }
    }

    private void showTranscriptActions() {
        final String[] items = new String[] {
                "Copy selected output", "Copy all output", "Paste into terminal",
                "Share terminal transcript", "Save terminal transcript"
        };
        new AlertDialog.Builder(this)
                .setTitle("Terminal transcript")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            if (!mTerminal.hasSelection()) {
                                Toast.makeText(MainActivity.this, "No terminal output selected",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                            mTerminal.copySelection();
                        } else if (which == 1) {
                            mTerminal.copyAll();
                        } else if (which == 2) {
                            mTerminal.pasteClipboard();
                        } else if (which == 3) {
                            shareTranscript();
                        } else if (which == 4) {
                            saveTranscript();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void shareTranscript() {
        String text = transcript();
        if (text.length() == 0) {
            Toast.makeText(this, "No terminal output to share", Toast.LENGTH_SHORT).show();
            return;
        }
        AppLog.appendLine(AppLog.TERMINAL, "transcript share chars=" + text.length());
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, "BionicShell terminal transcript");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Share terminal transcript"));
    }

    private void saveTranscript() {
        String text = transcript();
        if (text.length() == 0) {
            Toast.makeText(this, "No terminal output to save", Toast.LENGTH_SHORT).show();
            return;
        }
        mPendingSaveText = text;
        AppLog.appendLine(AppLog.TERMINAL, "transcript save chars=" + text.length());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, "bionicshell-terminal.txt");
        startActivityForResult(intent, REQUEST_SAVE);
    }

    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        OutputStream output = null;
        try {
            output = getContentResolver().openOutputStream(uri);
            if (output != null) {
                output.write(mPendingSaveText.getBytes("UTF-8"));
                Toast.makeText(this, "Terminal transcript saved", Toast.LENGTH_SHORT).show();
            }
        } catch (IOException exception) {
            Toast.makeText(this, "Save failed: " + exception.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
