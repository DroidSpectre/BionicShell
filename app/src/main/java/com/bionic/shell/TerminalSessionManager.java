package com.bionic.shell;

import android.content.Context;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TerminalSessionManager {
    public static final int MAX_SESSIONS = 4;

    public interface Listener {
        void onSessionsChanged();
    }

    public static final class Session {
        private final int mId;
        private volatile TerminalSession mTerminal;
        private volatile TerminalSession.Listener mViewListener;
        private volatile boolean mExited;
        private volatile int mExitStatus = -1;

        private Session(int id) {
            mId = id;
        }

        public int getId() {
            return mId;
        }

        public String getLabel() {
            return "Shell " + mId;
        }

        public TerminalSession getTerminal() {
            return mTerminal;
        }

        public boolean isRunning() {
            TerminalSession terminal = mTerminal;
            return terminal != null && terminal.isRunning() && !mExited;
        }

        public boolean hasExited() {
            return mExited;
        }

        public int getExitStatus() {
            return mExitStatus;
        }

        public int getPid() {
            TerminalSession terminal = mTerminal;
            return terminal == null ? -1 : terminal.getPid();
        }
    }

    private static final TerminalSessionManager INSTANCE = new TerminalSessionManager();
    private final Map<Integer, Session> mSessions = new LinkedHashMap<Integer, Session>();
    private final List<Listener> mListeners = new ArrayList<Listener>();

    private TerminalSessionManager() {
    }

    public static TerminalSessionManager get() {
        return INSTANCE;
    }

    public synchronized boolean isRunning() {
        for (Session session : mSessions.values()) {
            if (session.isRunning()) {
                return true;
            }
        }
        return false;
    }

    public synchronized int runningCount() {
        int count = 0;
        for (Session session : mSessions.values()) {
            if (session.isRunning()) {
                count++;
            }
        }
        return count;
    }

    public synchronized int count() {
        return mSessions.size();
    }

    public synchronized String summary() {
        return runningCount() + " running / " + mSessions.size() + " open";
    }

    public synchronized Session get(int id) {
        return mSessions.get(Integer.valueOf(id));
    }

    public synchronized List<Session> sessions() {
        return new ArrayList<Session>(mSessions.values());
    }

    public Session start(Context context, int rows, int cols) throws IOException {
        synchronized (this) {
            int id = nextFreeId();
            if (id < 0) {
                throw new IOException("All four shells are already open");
            }
            return startSlot(context, id, rows, cols);
        }
    }

    public Session restart(Context context, int id, int rows, int cols) throws IOException {
        synchronized (this) {
            Session old = mSessions.remove(Integer.valueOf(id));
            if (old != null) {
                old.mViewListener = null;
                if (old.mTerminal != null) {
                    old.mTerminal.close();
                }
            }
            return startSlot(context, id, rows, cols);
        }
    }

    private Session startSlot(Context context, int id, int rows, int cols) throws IOException {
        final Session record = new Session(id);
        mSessions.put(Integer.valueOf(id), record);
        TerminalSession.Listener bridge = new TerminalSession.Listener() {
            public void onScreenChanged() {
                TerminalSession.Listener listener = record.mViewListener;
                if (listener != null) {
                    listener.onScreenChanged();
                }
            }

            public void onExit(int status) {
                onSessionExit(record.mId, status);
            }
        };
        try {
            TerminalSession terminal = TerminalSession.start(context, rows, cols, bridge);
            record.mTerminal = terminal;
            AppLog.appendLine(AppLog.TERMINAL,
                    "session ready id=" + id + " pid=" + terminal.getPid());
        } catch (IOException exception) {
            mSessions.remove(Integer.valueOf(id));
            notifyChanged();
            throw exception;
        }
        ShellService.start(context);
        notifyChanged();
        return record;
    }

    private int nextFreeId() {
        for (int id = 1; id <= MAX_SESSIONS; id++) {
            if (!mSessions.containsKey(Integer.valueOf(id))) {
                return id;
            }
        }
        return -1;
    }

    public synchronized void attach(int id, TerminalSession.Listener listener) {
        Session session = mSessions.get(Integer.valueOf(id));
        if (session != null) {
            session.mViewListener = listener;
        }
    }

    public synchronized void detach(int id) {
        Session session = mSessions.get(Integer.valueOf(id));
        if (session != null) {
            session.mViewListener = null;
        }
    }

    public void close(int id) {
        Session session;
        synchronized (this) {
            session = mSessions.remove(Integer.valueOf(id));
            if (session == null) {
                return;
            }
            session.mViewListener = null;
        }
        if (session.mTerminal != null) {
            session.mTerminal.close();
        }
        notifyChanged();
    }

    public void closeAll() {
        List<Session> sessions;
        synchronized (this) {
            sessions = new ArrayList<Session>(mSessions.values());
            mSessions.clear();
            for (Session session : sessions) {
                session.mViewListener = null;
            }
        }
        for (Session session : sessions) {
            if (session.mTerminal != null) {
                session.mTerminal.close();
            }
        }
        notifyChanged();
    }

    public void addListener(Listener listener) {
        synchronized (this) {
            if (listener != null && !mListeners.contains(listener)) {
                mListeners.add(listener);
            }
        }
    }

    public void removeListener(Listener listener) {
        synchronized (this) {
            mListeners.remove(listener);
        }
    }

    private void onSessionExit(int id, int status) {
        Session session;
        TerminalSession.Listener listener;
        synchronized (this) {
            session = mSessions.get(Integer.valueOf(id));
            if (session == null) {
                return;
            }
            session.mExited = true;
            session.mExitStatus = status;
            listener = session.mViewListener;
        }
        AppLog.appendLine(AppLog.TERMINAL, "session exit id=" + id + " status=" + status);
        notifyChanged();
        if (listener != null) {
            listener.onExit(status);
        }
    }

    private void notifyChanged() {
        List<Listener> listeners;
        synchronized (this) {
            listeners = new ArrayList<Listener>(mListeners);
        }
        for (Listener listener : listeners) {
            listener.onSessionsChanged();
        }
    }
}
