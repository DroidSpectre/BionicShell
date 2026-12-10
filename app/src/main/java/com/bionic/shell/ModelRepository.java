package com.bionic.shell;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class ModelRepository {
    private ModelRepository() {
    }

    public static File modelsDir(Context context) {
        return RuntimePaths.models(context);
    }

    public static List<ModelInfo> list(Context context) {
        List<File> dirs = new ArrayList<File>();
        File primary = modelsDir(context);
        dirs.add(primary);
        File legacy = RuntimePaths.legacyModels(context);
        if (!legacy.getAbsolutePath().equals(primary.getAbsolutePath())) {
            dirs.add(legacy);
        }
        List<ModelInfo> result = new ArrayList<ModelInfo>();
        List<String> seen = new ArrayList<String>();
        for (int d = 0; d < dirs.size(); d++) {
            File dir = dirs.get(d);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                continue;
            }
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (int i = 0; i < files.length; i++) {
                File file = files[i];
                String lower = file.getName().toLowerCase(Locale.US);
                if (!file.isFile() || !lower.endsWith(".gguf") || seen.contains(lower)) {
                    continue;
                }
                seen.add(lower);
                result.add(new ModelInfo(file));
            }
        }
        Collections.sort(result, new Comparator<ModelInfo>() {
            public int compare(ModelInfo first, ModelInfo second) {
                return first.getName().compareToIgnoreCase(second.getName());
            }
        });
        return result;
    }

    public static ModelInfo importFromUri(Context context, Uri uri, String displayName)
            throws IOException {
        File dir = modelsDir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create models directory");
        }
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) {
            throw new IOException("cannot open model URI");
        }
        File temporary = new File(dir, ".import-" + System.nanoTime() + ".part");
        File target = null;
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(temporary);
            byte[] buffer = new byte[65536];
            while (true) {
                int count = input.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count > 0) {
                    output.write(buffer, 0, count);
                }
            }
            output.flush();
            output.close();
            output = null;
            target = uniqueTarget(dir, safeName(displayName));
            if (!temporary.renameTo(target)) {
                throw new IOException("cannot move imported model into place");
            }
        } catch (IOException exception) {
            deleteQuietly(temporary);
            if (target != null && target.exists()) {
                deleteQuietly(target);
            }
            throw exception;
        } finally {
            try {
                input.close();
            } catch (IOException ignored) {
            }
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
        return new ModelInfo(target);
    }

    public static void migrateExternalModels(Context context) {
        File target = modelsDir(context);
        if (!target.isDirectory() && !target.mkdirs()) {
            AppLog.appendLine(AppLog.SYSTEM, "models: cannot create " + target.getAbsolutePath());
            return;
        }
        List<File> sources = new ArrayList<File>();
        sources.add(SharedStorage.cabinetModels(context));
        sources.add(SharedStorage.legacySharedModels());
        int found = 0;
        int migrated = 0;
        int kept = 0;
        int failed = 0;
        for (int s = 0; s < sources.size(); s++) {
            File source = sources.get(s);
            if (sameFile(source, target) || !source.isDirectory()) {
                continue;
            }
            File[] files = source.listFiles();
            if (files == null) {
                continue;
            }
            for (int i = 0; i < files.length; i++) {
                File file = files[i];
                if (!file.isFile()
                        || !file.getName().toLowerCase(Locale.US).endsWith(".gguf")) {
                    continue;
                }
                found++;
                File destination = new File(target, file.getName());
                if (destination.exists()) {
                    if (destination.length() == file.length()) {
                        file.delete();
                        kept++;
                    } else {
                        failed++;
                        AppLog.appendLine(AppLog.SYSTEM, "models: name clash for "
                                + file.getAbsolutePath() + "; keeping external file");
                    }
                    continue;
                }
                AppLog.appendLine(AppLog.SYSTEM, "models: migrating " + file.getName()
                        + " (" + (file.length() / (1024 * 1024)) + " MB)");
                if (copyToInternal(file, destination)) {
                    migrated++;
                    AppLog.appendLine(AppLog.SYSTEM, "models: migrated " + file.getName());
                    if (ServerSettings.getModelPath(context).equals(file.getAbsolutePath())) {
                        ServerSettings.setModelPath(context, destination.getAbsolutePath());
                    }
                    file.delete();
                } else {
                    failed++;
                    AppLog.appendLine(AppLog.SYSTEM,
                            "models: cannot migrate " + file.getAbsolutePath());
                }
            }
            File[] remaining = source.listFiles();
            if (remaining != null && remaining.length == 0) {
                source.delete();
            }
        }
        if (found > 0) {
            AppLog.appendLine(AppLog.SYSTEM, "models: migration finished, copied=" + migrated
                    + " present=" + kept + " failed=" + failed);
        }
        moveSelectedModelToInternal(context, target);
    }

    private static void moveSelectedModelToInternal(Context context, File modelsDir) {
        String path = ServerSettings.getModelPath(context);
        if (path.length() == 0) {
            return;
        }
        File current = new File(path);
        if (!current.isFile() || isInside(modelsDir, current)) {
            return;
        }
        File destination = new File(modelsDir, current.getName());
        if (destination.exists()) {
            if (destination.length() == current.length()) {
                ServerSettings.setModelPath(context, destination.getAbsolutePath());
                AppLog.appendLine(AppLog.SYSTEM,
                        "models: selected model already copied to "
                                + destination.getAbsolutePath());
            } else {
                AppLog.appendLine(AppLog.SYSTEM, "models: name clash for "
                        + current.getAbsolutePath() + "; keeping external path");
            }
            return;
        }
        AppLog.appendLine(AppLog.SYSTEM, "models: copying selected model "
                + current.getName() + " (" + (current.length() / (1024 * 1024)) + " MB)");
        if (copyToInternal(current, destination)) {
            ServerSettings.setModelPath(context, destination.getAbsolutePath());
            AppLog.appendLine(AppLog.SYSTEM, "models: selected model copied to "
                    + destination.getAbsolutePath());
        } else {
            AppLog.appendLine(AppLog.SYSTEM,
                    "models: cannot copy selected model " + current.getAbsolutePath());
        }
    }

    private static boolean copyToInternal(File from, File to) {
        File temp = new File(to.getParentFile(), "." + to.getName() + ".part");
        FileInputStream input = null;
        FileOutputStream output = null;
        try {
            input = new FileInputStream(from);
            output = new FileOutputStream(temp);
            byte[] buffer = new byte[65536];
            while (true) {
                int count = input.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count > 0) {
                    output.write(buffer, 0, count);
                }
            }
            output.flush();
            output.close();
            output = null;
            if (temp.length() != from.length() || to.exists()) {
                throw new IOException("incomplete copy");
            }
            if (!temp.renameTo(to)) {
                throw new IOException("cannot move into models directory");
            }
            return true;
        } catch (IOException exception) {
            temp.delete();
            return false;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean sameFile(File first, File second) {
        return first.getAbsolutePath().equals(second.getAbsolutePath());
    }

    private static boolean isInside(File directory, File file) {
        try {
            String dir = directory.getCanonicalPath() + File.separator;
            String path = file.getCanonicalPath();
            return path.startsWith(dir);
        } catch (IOException exception) {
            return false;
        }
    }

    public static String safeName(String displayName) {
        String value = displayName == null ? "" : displayName;
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        value = value.replaceAll("[^A-Za-z0-9._-]", "_");
        if (value.length() == 0) {
            value = "model.gguf";
        }
        if (!value.toLowerCase(Locale.US).endsWith(".gguf")) {
            value = value + ".gguf";
        }
        if (value.length() > 120) {
            value = value.substring(0, 115) + ".gguf";
        }
        return value;
    }

    private static File uniqueTarget(File dir, String name) {
        File target = new File(dir, name);
        if (!target.exists()) {
            return target;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        int suffix = 1;
        while (true) {
            target = new File(dir, base + "-" + suffix + extension);
            if (!target.exists()) {
                return target;
            }
            suffix++;
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    public static final class ModelInfo {
        private final File mFile;
        private final String mName;
        private final long mSize;

        ModelInfo(File file) {
            mFile = file;
            mName = file.getName();
            mSize = file.length();
        }

        public File getFile() {
            return mFile;
        }

        public String getName() {
            return mName;
        }

        public long getSize() {
            return mSize;
        }
    }
}
