package com.bionic.shell;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;

import java.io.File;

public final class SharedStorage {
    private static final String ROOT_NAME = "BionicShell_File_Cabinet";
    private static final String LEGACY_ROOT_NAME = "BionicShell";

    private static File sDownloadsDir;
    private static boolean sMigrationTried;
    private static boolean sEnsured;

    private SharedStorage() {
    }

    public static File downloadsDir(Context context) {
        if (sDownloadsDir != null) {
            return sDownloadsDir;
        }
        File resolved = null;
        File publicDownloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        if (publicDownloads != null && publicDownloads.isDirectory()) {
            resolved = publicDownloads;
        }
        if (resolved == null) {
            resolved = new File(Environment.getExternalStorageDirectory(), "Download");
        }
        sDownloadsDir = resolved;
        AppLog.appendLine(AppLog.SYSTEM,
                "storage: downloads=" + resolved.getAbsolutePath());
        return resolved;
    }

    public static File root(Context context) {
        File target = new File(downloadsDir(context), ROOT_NAME);
        if (!sMigrationTried && isAvailable(context)) {
            sMigrationTried = true;
            migrateLegacy(context, target);
        }
        return target;
    }

    public static File legacySharedModels() {
        return new File(new File(Environment.getExternalStorageDirectory(), LEGACY_ROOT_NAME),
                "models");
    }

    public static File cabinetModels(Context context) {
        return new File(root(context), "models");
    }

    public static File logs(Context context) {
        return new File(root(context), "logs");
    }

    public static File exports(Context context) {
        return new File(root(context), "exports");
    }

    public static boolean isAvailable(Context context) {
        if (context == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean ensure(Context context) {
        if (!isAvailable(context)) {
            return false;
        }
        File[] dirs = new File[] {
                root(context), logs(context), exports(context)
        };
        boolean ready = true;
        for (int i = 0; i < dirs.length; i++) {
            File dir = dirs[i];
            if (!dir.isDirectory() && !dir.mkdirs()) {
                ready = false;
            }
        }
        if (!sEnsured) {
            sEnsured = true;
            AppLog.appendLine(AppLog.SYSTEM, "storage: root="
                    + root(context).getAbsolutePath() + (ready ? "" : " (not writable)"));
        }
        return ready;
    }

    private static void migrateLegacy(Context context, File target) {
        if (target.exists()) {
            return;
        }
        File legacy = new File(Environment.getExternalStorageDirectory(), LEGACY_ROOT_NAME);
        if (!legacy.isDirectory()) {
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            AppLog.appendLine(AppLog.SYSTEM, "storage: cannot create " + parent.getAbsolutePath());
            return;
        }
        if (legacy.renameTo(target)) {
            AppLog.appendLine(AppLog.SYSTEM, "storage: migrated "
                    + legacy.getAbsolutePath() + " -> " + target.getAbsolutePath());
            rewriteModelPath(context, legacy, target);
        } else {
            AppLog.appendLine(AppLog.SYSTEM, "storage: cannot migrate "
                    + legacy.getAbsolutePath() + "; using a fresh cabinet");
        }
    }

    private static void rewriteModelPath(Context context, File oldRoot, File newRoot) {
        String path = ServerSettings.getModelPath(context);
        String prefix = oldRoot.getAbsolutePath();
        if (path.length() > prefix.length() && path.startsWith(prefix + File.separator)) {
            String updated = newRoot.getAbsolutePath() + path.substring(prefix.length());
            ServerSettings.setModelPath(context, updated);
            AppLog.appendLine(AppLog.SYSTEM, "storage: model path updated to " + updated);
        }
    }
}
