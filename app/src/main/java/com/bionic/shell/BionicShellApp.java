package com.bionic.shell;

import android.app.Application;

public final class BionicShellApp extends Application {
    public void onCreate() {
        super.onCreate();
        AppLog.init(this);
        AppLog.appendLine("app start");
        DeviceStats.log(this, AppLog.SYSTEM, "app start");
        CrashLog.install(this);
        new Thread(new Runnable() {
            public void run() {
                try {
                    ModelRepository.migrateExternalModels(BionicShellApp.this);
                } catch (Throwable error) {
                    AppLog.appendLine("models: migration failed: "
                            + error.getClass().getSimpleName() + ": " + error.getMessage());
                }
            }
        }, "bionicshell-model-migrate").start();
    }

    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        AppLog.appendLine("memory trim level=" + level + " " + DeviceStats.memory(this));
    }
}
