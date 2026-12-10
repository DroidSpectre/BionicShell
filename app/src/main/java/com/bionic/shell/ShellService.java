package com.bionic.shell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;

public final class ShellService extends Service {
    public static final String ACTION_STOP_ALL = "com.bionic.shell.action.STOP_ALL_SHELLS";

    private static final String CHANNEL_ID = "shell_sessions";
    private static final int NOTIFICATION_ID = 2;
    private static final long MONITOR_INTERVAL_MS = 5000L;

    private final Handler mHandler = new Handler();
    private PowerManager.WakeLock mWakeLock;

    private final Runnable mMonitor = new Runnable() {
        public void run() {
            TerminalSessionManager manager = TerminalSessionManager.get();
            if (!manager.isRunning()) {
                stopForeground(true);
                stopSelf();
                return;
            }
            updateWakeLock();
            updateNotification();
            mHandler.postDelayed(this, MONITOR_INTERVAL_MS);
        }
    };

    public static void start(Context context) {
        context.startForegroundService(new Intent(context, ShellService.class));
    }

    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        AppLog.appendLine(AppLog.TERMINAL, "shell service started");
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_ALL.equals(intent.getAction())) {
            TerminalSessionManager.get().closeAll();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        TerminalSessionManager manager = TerminalSessionManager.get();
        if (!manager.isRunning()) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        updateWakeLock();
        mHandler.removeCallbacks(mMonitor);
        mHandler.postDelayed(mMonitor, MONITOR_INTERVAL_MS);
        return START_STICKY;
    }

    public void onDestroy() {
        mHandler.removeCallbacks(mMonitor);
        releaseWakeLock();
        AppLog.appendLine(AppLog.TERMINAL, "shell service stopped");
        super.onDestroy();
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        NotificationManager manager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Shell sessions", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Keeps terminal sessions running in the background");
        manager.createNotificationChannel(channel);
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(this, 3, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, ShellService.class);
        stop.setAction(ACTION_STOP_ALL);
        PendingIntent stopIntent = PendingIntent.getService(this, 4, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        TerminalSessionManager manager = TerminalSessionManager.get();
        String text = manager.runningCount() + " running · " + manager.count() + " open";
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("BionicShell sessions")
                .setContentText(text)
                .setContentIntent(openIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                        "Stop all", stopIntent);
        return builder.build();
    }

    private void updateWakeLock() {
        boolean enabled = SessionPreferences.isWakelockEnabled(this)
                && TerminalSessionManager.get().isRunning();
        if (enabled) {
            acquireWakeLock();
        } else {
            releaseWakeLock();
        }
    }

    private void acquireWakeLock() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            return;
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null) {
            return;
        }
        mWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                "BionicShell:shells");
        mWakeLock.setReferenceCounted(false);
        mWakeLock.acquire();
        AppLog.appendLine(AppLog.TERMINAL, "shell wake lock acquired");
    }

    private void releaseWakeLock() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
            AppLog.appendLine(AppLog.TERMINAL, "shell wake lock released");
        }
        mWakeLock = null;
    }
}
