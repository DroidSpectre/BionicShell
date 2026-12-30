package com.bionic.shell;

import android.content.Context;
import android.content.res.AssetManager;
import android.system.ErrnoException;
import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.concurrent.TimeUnit;

public final class RuntimeBootstrap {
    private static final int RUNTIME_VERSION = 27;
    private static final String VERSION_FILE = ".runtime-version";
    private static final String PREFIX_ZIP_ASSET = "bootstrap/prefix.zip";

    private RuntimeBootstrap() {
    }

    public static File prefix(Context context) {
        return RuntimePaths.prefix(context);
    }

    public static File bin(Context context) {
        return new File(prefix(context), "bin");
    }

    public static void ensure(Context context) throws IOException {
        File prefix = prefix(context);
        File version = new File(prefix, VERSION_FILE);
        boolean prefixReady = version.isFile()
                && readVersion(version) == RUNTIME_VERSION
                && new File(prefix, "bin/bash").isFile()
                && new File(prefix, "var/lib/bpm/db.json").isFile();
        if (!prefixReady && hasAsset(context, PREFIX_ZIP_ASSET)) {
            installPrebuiltPrefix(context);
        } else if (hasAsset(context, PREFIX_ZIP_ASSET)) {
            // Repair sweep: an upgrade over a prefix extracted by a
            // buggy build keeps its (marker-valid) files but exec bits
            // may be missing. Errors are logged; terminal still opens.
            repairExecBits(context);
        }
        File[] dirs = new File[] {
                prefix,
                new File(prefix, "bin"),
                new File(prefix, "lib"),
                new File(prefix, "lib/glibc"),
                new File(prefix, "lib/musl"),
                new File(prefix, "lib/bpm"),
                new File(prefix, "etc/bpm"),
                new File(prefix, "etc"),
                new File(prefix, "tmp"),
                new File(prefix, "var")
        };
        for (int i = 0; i < dirs.length; i++) {
            if (!dirs[i].isDirectory() && !dirs[i].mkdirs()) {
                throw new IOException("cannot create " + dirs[i].getAbsolutePath());
            }
        }
        // Runtime trees + bpm script are NOT in prefix.zip; copy them
        // whenever missing, independent of the prefix marker (the
        // marker is written into staging before rename, so gating on
        // it would skip these forever on prebuilt installs).
        if (!new File(prefix, "lib/glibc/libc.so.6").isFile()) {
            copyAssetTree(context, "runtime/glibc", new File(prefix, "lib/glibc"));
        }
        if (!new File(prefix, "lib/musl/libc.so").isFile()) {
            copyAssetTree(context, "runtime/musl", new File(prefix, "lib/musl"));
        }
        copyAssetTree(context, "bpm/bpm.sh", new File(prefix, "lib/bpm/bpm.sh"));
        if (!version.isFile() || readVersion(version) != RUNTIME_VERSION) {
            copyAssetTree(context, "bpm/bootstrap.sh", new File(prefix, "lib/bpm/bootstrap.sh"));
            copyAssetTree(context, "repo/bionicshell-2026.pub.pem",
                    new File(prefix, "etc/bpm/public.pem"));
            copyAssetTree(context, "bootstrap", new File(prefix, "etc/bpm/repo"));
            writeText(version, String.valueOf(RUNTIME_VERSION));
        }
        writeWrappers(context);
        if (hasAsset(context, PREFIX_ZIP_ASSET)) {
            runSecondStage(context);
        } else {
            ensureBootstrapped(context);
        }
    }

    private static boolean hasAsset(Context context, String path) {
        try {
            String[] entries = context.getAssets().list(path);
            return entries != null;
        } catch (IOException exception) {
            try {
                InputStream input = context.getAssets().open(path);
                input.close();
                return true;
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    private static void installPrebuiltPrefix(Context context) throws IOException {
        File home = RuntimePaths.home(context);
        File staging = new File(home, "usr-staging");
        File prefix = prefix(context);
        AppLog.appendLine(AppLog.SYSTEM, "prefix: prebuilt install starting");
        try {
            deleteTree(staging);
            if (!staging.mkdirs()) {
                throw new IOException("cannot create staging " + staging.getAbsolutePath());
            }
            InputStream raw = context.getAssets().open(PREFIX_ZIP_ASSET);
            java.util.List<String[]> links = new java.util.ArrayList<String[]>();
            try {
                java.util.zip.ZipInputStream zip =
                        new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(raw));
                try {
                    java.util.zip.ZipEntry entry;
                    byte[] buffer = new byte[8192];
                    while ((entry = zip.getNextEntry()) != null) {
                        String name = entry.getName();
                        if ("SYMLINKS.txt".equals(name)) {
                            java.io.BufferedReader reader = new java.io.BufferedReader(
                                    new InputStreamReader(zip, "UTF-8"));
                            String line;
                            while ((line = reader.readLine()) != null) {
                                int arrow = line.indexOf("<-");
                                if (arrow > 0) {
                                    links.add(new String[] {
                                            line.substring(0, arrow), line.substring(arrow + 2)});
                                }
                            }
                            continue;
                        }
                        File target = safeChild(staging, name);
                        if (entry.isDirectory()) {
                            if (!target.isDirectory() && !target.mkdirs()) {
                                throw new IOException("cannot create " + target.getAbsolutePath());
                            }
                            continue;
                        }
                        File parent = target.getParentFile();
                        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                            throw new IOException("cannot create " + parent.getAbsolutePath());
                        }
                        FileOutputStream out = new FileOutputStream(target);
                        try {
                            int count;
                            while ((count = zip.read(buffer)) != -1) {
                                out.write(buffer, 0, count);
                            }
                            out.flush();
                        } finally {
                            out.close();
                        }
                        if (name.startsWith("bin/") || name.startsWith("libexec/")) {
                            // ZipInputStream drops unix modes; extracted
                            // files land 0600/0644. File.canExecute() is
                            // unreliable here (reported true while exec
                            // still denied), so chmod unconditionally
                            // and verify the actual mode bits.
                            try {
                                Os.chmod(target.getAbsolutePath(), 0700);
                            } catch (ErrnoException chmodError) {
                                throw new IOException("cannot chmod "
                                        + target.getAbsolutePath() + ": "
                                        + chmodError.getMessage());
                            }
                            int mode;
                            try {
                                mode = Os.stat(target.getAbsolutePath()).st_mode;
                            } catch (ErrnoException statError) {
                                throw new IOException("cannot stat "
                                        + target.getAbsolutePath() + ": " + statError.getMessage());
                            }
                            if ((mode & 0100) == 0) {
                                throw new IOException("extracted file lacks exec bit: "
                                        + target.getAbsolutePath()
                                        + " mode=" + Integer.toOctalString(mode));
                            }
                        }
                    }
                } finally {
                    zip.close();
                }
            } finally {
                raw.close();
            }
            for (String[] link : links) {
                File dest = safeChild(staging, link[1]);
                File parent = dest.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    parent.mkdirs();
                }
                if (dest.exists() || isSymbolicLink(dest)) {
                    dest.delete();
                }
                try {
                    Os.symlink(link[0], dest.getAbsolutePath());
                } catch (ErrnoException exception) {
                    throw new IOException("cannot create symlink " + dest.getAbsolutePath()
                            + ": " + exception.getMessage());
                }
            }
            if (!new File(staging, "bin/bash").isFile()) {
                throw new IOException("prebuilt prefix missing bin/bash");
            }
            writeText(new File(staging, VERSION_FILE), String.valueOf(RUNTIME_VERSION));
            deleteTree(prefix);
            if (!staging.renameTo(prefix)) {
                throw new IOException("cannot move staging prefix into place");
            }
            AppLog.appendLine(AppLog.SYSTEM, "prefix: prebuilt install complete");
            probeInstalledPrefix(context);
        } catch (IOException exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix: install failed: " + exception.getMessage());
            deleteTree(staging);
            throw exception;
        }
    }

    private static File safeChild(File root, String relative) throws IOException {
        String cleaned = relative.replace('\\', '/');
        while (cleaned.startsWith("./")) {
            cleaned = cleaned.substring(2);
        }
        if (cleaned.startsWith("/") || cleaned.contains("..")) {
            throw new IOException("unsafe zip entry: " + relative);
        }
        return new File(root, cleaned);
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists() && !isSymbolicLink(file)) {
            return;
        }
        if (file.isDirectory() && !isSymbolicLink(file)) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteTree(child);
                }
            }
        }
        file.delete();
    }

    // Diagnostic probe (debug-then-fix): after a prebuilt install,
    // record mode bits, link targets, and a real exec attempt for the
    // key binaries so a single device run distinguishes mode vs
    // symlink vs SELinux/loader denial. Logs only; never fails install.
    private static void probeInstalledPrefix(Context context) {
        String[] probes = {"bin/bash", "bin/toybox", "bin/ls", "bin/git", "bin/printf"};
        for (String rel : probes) {
            File file = new File(prefix(context), rel);
            StringBuilder line = new StringBuilder("prefix probe ").append(rel);
            try {
                android.system.StructStat stat = Os.stat(file.getAbsolutePath());
                line.append(" mode=").append(Integer.toOctalString(stat.st_mode & 0777));
                line.append(" size=").append(stat.st_size);
            } catch (Exception exception) {
                line.append(" statErr=").append(exception.getMessage());
            }
            String link = symlinkTarget(file);
            if (link != null) {
                line.append(" link->").append(link);
                try {
                    android.system.StructStat targetStat = Os.stat(file.getAbsolutePath());
                    line.append(" targetMode=").append(
                            Integer.toOctalString(targetStat.st_mode & 0777));
                } catch (Exception ignored) {
                }
            }
            line.append(" canExec=").append(file.canExecute());
            AppLog.appendLine(AppLog.SYSTEM, line.toString());
        }
        try {
            File ping = new File(prefix(context), "bin/bash");
            ProcessBuilder builder = new ProcessBuilder(
                    "/system/bin/sh", "-c", "exec \"$0\" --version", ping.getAbsolutePath());
            builder.environment().putAll(RuntimePaths.environmentMap(context));
            builder.redirectErrorStream(true);
            Process process = builder.start();
            final StringBuilder output = new StringBuilder();
            final Process running = process;
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    BufferedReader input = null;
                    try {
                        input = new BufferedReader(
                                new InputStreamReader(running.getInputStream(), "UTF-8"));
                        String textLine;
                        while ((textLine = input.readLine()) != null) {
                            output.append(textLine).append('\n');
                        }
                    } catch (IOException ignored) {
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "bionicshell-probe");
            reader.start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            try {
                reader.join(2000L);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (!finished) {
                process.destroy();
                AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec bash TIMEOUT");
            } else {
                String text = output.toString().trim();
                if (text.length() > 200) {
                    text = text.substring(0, 200);
                }
                AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec bash exit="
                        + process.exitValue() + " out=" + text.replace('\n', ' '));
            }
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec bash threw: "
                    + exception.getMessage());
        }
        try {
            File binDir = bin(context);
            android.system.StructStat binStat = Os.stat(binDir.getAbsolutePath());
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe bin dir mode="
                    + Integer.toOctalString(binStat.st_mode & 0777));
            android.system.StructStat prefixStat = Os.stat(prefix(context).getAbsolutePath());
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe usr dir mode="
                    + Integer.toOctalString(prefixStat.st_mode & 0777));
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe dirs threw: " + exception.getMessage());
        }
        probeExecVariants(context);
    }

    // Phase-2 falsification probes (logs only): distinguish SELinux /
    // execve-denial layers when mode bits are already 0700.
    private static void probeExecVariants(Context context) {
        try {
            String enforce = new String(
                    java.nio.file.Files.readAllBytes(
                            java.nio.file.Paths.get("/sys/fs/selinux/enforce")), "UTF-8").trim();
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe selinux enforce=" + enforce);
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe selinux read failed: "
                    + exception.getMessage());
        }
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String bashPath = new File(prefix(context), "bin/bash").getAbsolutePath();
        // (1) Direct execve via Runtime.exec (no shell intermediary).
        probeExec("direct", new String[] {bashPath, "--version"});
        // (2) Via our launcher (liblauncher.so bionic <bash> --version).
        probeExec("launcher", new String[] {
                nativeDir + "/liblauncher.so", "bionic", bashPath, "--version"});
        // (2b) Via preloaded exec shim (the terminal fix path): a shell
        // with LD_PRELOAD execs the prefix binary directly.
        probeExecWithEnv(context, "preload", new String[] {"/system/bin/sh", "-c",
                "exec \"$0\" --version", bashPath});
        // (3) Shell-copied file: if a copy made by /system/bin/sh execs
        // but the Java-extracted original does not, the creator/mode
        // path is implicated; if both fail, mount/SELinux is.
        try {
            File copy = new File(prefix(context), "bin/.probe-bash-copy");
            ProcessBuilder cp = new ProcessBuilder(
                    "/system/bin/sh", "-c",
                    "cp \"$1\" \"$2\" && chmod 700 \"$2\"", "sh", bashPath, copy.getAbsolutePath());
            cp.redirectErrorStream(true);
            Process cpProcess = cp.start();
            boolean cpDone = cpProcess.waitFor(10, TimeUnit.SECONDS);
            if (cpDone && cpProcess.exitValue() == 0 && copy.isFile()) {
                probeExec("shellcopy", new String[] {copy.getAbsolutePath(), "--version"});
                copy.delete();
            } else {
                AppLog.appendLine(AppLog.SYSTEM, "prefix probe shellcopy setup failed");
            }
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe shellcopy threw: "
                    + exception.getMessage());
        }
    }

    private static void probeExecWithEnv(Context context, String label, String[] argv) {
        try {
            ProcessBuilder builder = new ProcessBuilder(argv);
            builder.environment().putAll(RuntimePaths.environmentMap(context));
            builder.redirectErrorStream(true);
            runProbeProcess(label, builder);
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " threw: "
                    + exception.getMessage());
        }
    }

    private static void runProbeProcess(String label, ProcessBuilder builder) {
        try {
            Process process = builder.start();
            final StringBuilder output = new StringBuilder();
            final Process running = process;
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    BufferedReader input = null;
                    try {
                        input = new BufferedReader(
                                new InputStreamReader(running.getInputStream(), "UTF-8"));
                        String textLine;
                        while ((textLine = input.readLine()) != null) {
                            output.append(textLine).append('\n');
                        }
                    } catch (IOException ignored) {
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "bionicshell-probe3");
            reader.start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            try {
                reader.join(2000L);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (!finished) {
                process.destroy();
                AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " TIMEOUT");
                return;
            }
            String text = output.toString().trim();
            if (text.length() > 240) {
                text = text.substring(0, 240);
            }
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " exit="
                    + process.exitValue() + " out=" + text.replace('\n', ' '));
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " threw: "
                    + exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    private static void probeExec(String label, String[] argv) {
        try {
            ProcessBuilder builder = new ProcessBuilder(argv);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            final StringBuilder output = new StringBuilder();
            final Process running = process;
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    BufferedReader input = null;
                    try {
                        input = new BufferedReader(
                                new InputStreamReader(running.getInputStream(), "UTF-8"));
                        String textLine;
                        while ((textLine = input.readLine()) != null) {
                            output.append(textLine).append('\n');
                        }
                    } catch (IOException ignored) {
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "bionicshell-probe2");
            reader.start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            try {
                reader.join(2000L);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (!finished) {
                process.destroy();
                AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " TIMEOUT");
                return;
            }
            String text = output.toString().trim();
            if (text.length() > 240) {
                text = text.substring(0, 240);
            }
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " exit="
                    + process.exitValue() + " out=" + text.replace('\n', ' '));
        } catch (Exception exception) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix probe exec " + label + " threw: "
                    + exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    // Android SELinux/W^X denies direct execve of binaries in app
    // files/ (error 13, verified by probe: direct=T, shellcopy=T,
    // launcher works). So every payload binary in bin/ moves to
    // libexec/ (verbatim, symlinks preserved for argv0 dispatch) and
    // bin/<name> becomes a tiny sh wrapper exec'ing the launcher,
    // which lives in nativeLibraryDir where exec is allowed.
    // Wrapper-owned names (writeWrappers) are skipped. Idempotent via
    // the .launcher-wrapped marker; re-wrapping a wrapper is a no-op
    // because libexec/<name> already exists.
    private static final String[] WRAPPER_OWNED = {
            "bionic", "glibc", "musl", "shim", "shrun", "bpm",
            "hello-bionic", "hello-glibc", "hello-musl",
            "exec-bionic", "exec-glibc", "exec-musl",
            "dns-glibc", "dns-musl", "matrix-glibc",
            "runtime-test", "regression-test", "zstd",
    };

    private static boolean isWrapperOwned(String name) {
        for (String owned : WRAPPER_OWNED) {
            if (owned.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static void wrapBinariesForLauncher(Context context) throws IOException {
        File prefix = prefix(context);
        File marker = new File(prefix, "var/lib/bpm/.launcher-wrapped");
        File binDir = bin(context);
        File libexec = new File(prefix, "libexec");
        if (!libexec.isDirectory() && !libexec.mkdirs()) {
            throw new IOException("cannot create " + libexec.getAbsolutePath());
        }
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String launcher = nativeDir + "/liblauncher.so";
        File[] entries = binDir.listFiles();
        if (entries == null) {
            return;
        }
        int wrapped = 0;
        for (File entry : entries) {
            String name = entry.getName();
            if (isWrapperOwned(name) || entry.isDirectory()) {
                continue;
            }
            File real = new File(libexec, name);
            if (real.exists() || isSymbolicLink(real)) {
                continue; // already wrapped in a previous run
            }
            boolean isLink = isSymbolicLink(entry);
            String linkTarget = isLink ? symlinkTarget(entry) : null;
            // Move/copy the real entry into libexec verbatim.
            if (isLink) {
                try {
                    Os.symlink(linkTarget, real.getAbsolutePath());
                } catch (ErrnoException exception) {
                    throw new IOException("cannot link " + real.getAbsolutePath()
                            + ": " + exception.getMessage());
                }
            } else {
                copyFileBytes(entry, real);
            }
            boolean elf = isElfFile(real);
            entry.delete();
            String script;
            if (elf) {
                script = "#!/system/bin/sh\nexec \"" + launcher + "\" bionic \""
                        + real.getAbsolutePath() + "\" \"$@\"\n";
            } else {
                script = "#!/system/bin/sh\nexec /system/bin/sh \""
                        + real.getAbsolutePath() + "\" \"$@\"\n";
            }
            writeText(entry, script);
            wrapped++;
        }
        if (wrapped > 0) {
            AppLog.appendLine(AppLog.SYSTEM,
                    "prefix: wrapped " + wrapped + " binaries via launcher");
        }
        if (!marker.isFile()) {
            marker.getParentFile().mkdirs();
            writeText(marker, "wrapped\n");
        }
    }

    private static boolean isElfFile(File file) {
        try {
            java.io.FileInputStream input = new java.io.FileInputStream(file);
            try {
                byte[] magic = new byte[4];
                if (input.read(magic) < 4) {
                    return false;
                }
                return magic[0] == 0x7f && magic[1] == 'E' && magic[2] == 'L' && magic[3] == 'F';
            } finally {
                input.close();
            }
        } catch (IOException exception) {
            return false;
        }
    }

    private static void copyFileBytes(File from, File to) throws IOException {
        InputStream input = new FileInputStream(from);
        FileOutputStream output = new FileOutputStream(to);
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            output.flush();
        } finally {
            try {
                input.close();
            } finally {
                output.close();
            }
        }
        to.setExecutable(true, false);
    }

    private static void repairExecBits(Context context) {
        File binDir = bin(context);
        File[] entries = binDir.listFiles();
        if (entries == null) {
            return;
        }
        int fixed = 0;
        for (File entry : entries) {
            if (entry.isDirectory()) {
                continue;
            }
            try {
                int mode = isSymbolicLink(entry)
                        ? Os.lstat(entry.getAbsolutePath()).st_mode
                        : Os.stat(entry.getAbsolutePath()).st_mode;
                if ((mode & 0100) == 0) {
                    Os.chmod(entry.getAbsolutePath(), 0700);
                    fixed++;
                }
            } catch (Exception exception) {
                AppLog.appendLine(AppLog.SYSTEM, "prefix: chmod repair skipped "
                        + entry.getName() + ": " + exception.getMessage());
            }
        }
        if (fixed > 0) {
            AppLog.appendLine(AppLog.SYSTEM, "prefix: repaired exec bits on " + fixed + " files");
        }
    }

    private static void runSecondStage(Context context) throws IOException {
        File lock = new File(prefix(context), "var/lib/bpm/.second-stage.done");
        if (lock.isFile()) {
            return;
        }
        lock.getParentFile().mkdirs();
        File hooks = new File(prefix(context), "lib/bpm/postinst.d");
        File[] scripts = hooks.isDirectory() ? hooks.listFiles() : null;
        if (scripts != null) {
            java.util.Arrays.sort(scripts);
            for (File script : scripts) {
                if (!script.isFile()) {
                    continue;
                }
                AppLog.appendLine(AppLog.SYSTEM, "prefix: postinst " + script.getName());
                ProcessBuilder builder = new ProcessBuilder(
                        "/system/bin/sh", script.getAbsolutePath());
                builder.environment().putAll(RuntimePaths.environmentMap(context));
                builder.redirectErrorStream(true);
                Process process = builder.start();
                final StringBuilder output = new StringBuilder();
                final Process running = process;
                Thread reader = new Thread(new Runnable() {
                    public void run() {
                        BufferedReader input = null;
                        try {
                            input = new BufferedReader(
                                    new InputStreamReader(running.getInputStream(), "UTF-8"));
                            String line;
                            while ((line = input.readLine()) != null) {
                                output.append(line).append('\n');
                            }
                        } catch (IOException ignored) {
                        } finally {
                            if (input != null) {
                                try {
                                    input.close();
                                } catch (IOException ignored) {
                                }
                            }
                        }
                    }
                }, "bionicshell-second-stage");
                reader.start();
                boolean finished;
                try {
                    finished = process.waitFor(60, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("second stage interrupted");
                }
                if (!finished) {
                    process.destroy();
                    throw new IOException("second stage timed out: " + script.getName());
                }
                try {
                    reader.join(2000L);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                if (process.exitValue() != 0) {
                    throw new IOException("second stage failed (" + script.getName()
                            + "): " + output.toString().trim());
                }
            }
        }
        writeText(lock, String.valueOf(System.currentTimeMillis()) + "\n");
        AppLog.appendLine(AppLog.SYSTEM, "prefix: second stage complete");
    }

    private static void ensureBootstrapped(Context context) throws IOException {
        File bash = new File(bin(context), "bash");
        if (bash.isFile()) {
            return;
        }
        AppLog.appendLine(AppLog.SYSTEM, "bootstrap: first-run package install starting");
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    "/system/bin/sh", new File(bin(context), "bootstrap").getAbsolutePath());
            builder.environment().putAll(RuntimePaths.environmentMap(context));
            builder.environment().put("BIONICSHELL_NATIVE",
                    context.getApplicationInfo().nativeLibraryDir);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            final StringBuilder output = new StringBuilder();
            final Process running = process;
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    BufferedReader input = null;
                    try {
                        input = new BufferedReader(
                                new InputStreamReader(running.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = input.readLine()) != null) {
                            output.append(line).append('\n');
                        }
                    } catch (IOException ignored) {
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "bionicshell-bootstrap");
            reader.start();
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroy();
                throw new IOException("bootstrap timed out after 120s");
            }
            try {
                reader.join(2000L);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            AppLog.appendLine(AppLog.SYSTEM, "bootstrap output:\n" + output.toString());
            if (process.exitValue() != 0 || !bash.isFile()) {
                throw new IOException("bootstrap failed (exit " + process.exitValue()
                        + "): " + output.toString().trim());
            }
            AppLog.appendLine(AppLog.SYSTEM, "bootstrap: first-run package install complete");
        } catch (IOException exception) {
            AppLog.appendLine(AppLog.SYSTEM, "bootstrap: failed: " + exception.getMessage());
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("bootstrap interrupted");
        }
    }

    private static String symlinkTarget(File file) {
        try {
            return Os.readlink(file.getAbsolutePath());
        } catch (Exception exception) {
            return null;
        }
    }

    private static boolean isSymbolicLink(File file) {
        return symlinkTarget(file) != null;
    }

    private static long readVersion(File file) {
        try {
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.FileReader(file));
            try {
                String line = reader.readLine();
                return line == null ? -1L : Long.parseLong(line.trim());
            } finally {
                reader.close();
            }
        } catch (IOException exception) {
            return -1L;
        } catch (NumberFormatException exception) {
            return -1L;
        }
    }

    private static void copyAssetTree(Context context, String assetPath, File target)
            throws IOException {
        AssetManager assets = context.getAssets();
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            copyAssetFile(assets, assetPath, new File(target.getParentFile(),
                    target.getName()));
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) {
            throw new IOException("cannot create " + target.getAbsolutePath());
        }
        for (int i = 0; i < children.length; i++) {
            copyAssetTree(context, assetPath + "/" + children[i],
                    new File(target, children[i]));
        }
    }

    private static void copyAssetFile(AssetManager assets, String assetPath, File target)
            throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent.getAbsolutePath());
        }
        InputStream input = assets.open(assetPath);
        FileOutputStream output = new FileOutputStream(target);
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            output.flush();
        } finally {
            try {
                input.close();
            } catch (IOException ignored) {
            }
            output.close();
        }
    }

    private static void writeWrappers(Context context) throws IOException {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String prefix = prefix(context).getAbsolutePath();
        String launcher = nativeDir + "/liblauncher.so";
        String glibcLoader = nativeDir + "/libgloader.so";
        String muslLoader = nativeDir + "/libmloader.so";
        String glibcLib = prefix + "/lib/glibc";
        String muslLib = prefix + "/lib/musl";

        writeText(new File(bin(context), "bionic"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" bionic \"$@\"\n");
        writeText(new File(bin(context), "glibc"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" glibc \"$@\"\n");
        writeText(new File(bin(context), "musl"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" musl \"$@\"\n");
        writeText(new File(bin(context), "shim"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" shim \"$@\"\n");
        writeText(new File(bin(context), "bpm"),
                "#!/system/bin/sh\nexec \"" + nativeDir + "/liblauncher.so\" bionic \""
                        + prefix + "/bin/bash\" \"" + prefix + "/lib/bpm/bpm.sh\" \"$@\"\n");
        // `bootstrap` manual-install command retired with the prebuilt
        // prefix (Task 4): first run is automatic; remove stale wrapper.
        new File(bin(context), "bootstrap").delete();
        writeText(new File(prefix, "etc/bpm/native-dir"), nativeDir + "\n");
        File zstd = new File(bin(context), "zstd");
        String zstdTarget = nativeDir + "/libzstd.so";
        if (!zstdTarget.equals(symlinkTarget(zstd))) {
            if (zstd.exists() || isSymbolicLink(zstd)) {
                zstd.delete();
            }
            try {
                Os.symlink(zstdTarget, zstd.getAbsolutePath());
            } catch (ErrnoException e) {
                AppLog.appendLine(AppLog.SYSTEM,
                        "prefix: zstd symlink failed: " + e.getMessage());
            }
        }
        // `bin/script` is the util-linux script(1) payload (wrapped
        // for the launcher like every other binary); the launcher
        // script-mode lives at bin/shrun to avoid the collision.
        writeText(new File(bin(context), "shrun"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" shrun \"$@\"\n");

        writeText(new File(bin(context), "hello-bionic"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" bionic \""
                        + nativeDir + "/libfixture-bionic.so\" \"$@\"\n");
        writeText(new File(bin(context), "hello-glibc"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" glibc \""
                        + nativeDir + "/libfixture-glibc.so\" \"$@\"\n");
        writeText(new File(bin(context), "hello-musl"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" musl \""
                        + nativeDir + "/libfixture-musl.so\" \"$@\"\n");

        writeText(new File(bin(context), "exec-bionic"),
                "#!/system/bin/sh\n"
                        + "LD_PRELOAD=\"" + nativeDir + "/libbexec.so\" "
                        + "BIONICSHELL_EXEC_SHIM=1 BIONICSHELL_ABI=bionic "
                        + "exec \"" + launcher + "\" bionic \""
                        + nativeDir + "/libfixture-exec-bionic.so\" \"$@\"\n");
        writeText(new File(bin(context), "exec-glibc"),
                "#!/system/bin/sh\n"
                        + "BIONICSHELL_EXEC_SHIM=1 BIONICSHELL_ABI=glibc "
                        + "BIONICSHELL_GLIBC_LOADER=\"" + glibcLoader + "\" "
                        + "BIONICSHELL_GLIBC_LIB=\"" + glibcLib + "\" "
                        + "GLIBC_TUNABLES=glibc.pthread.rseq=0 "
                        + "LD_PRELOAD=\"" + nativeDir + "/libbexec-glibc.so\" "
                        + "exec \"" + glibcLoader + "\" --library-path \""
                        + glibcLib + ":" + nativeDir + "\" \""
                        + nativeDir + "/libfixture-exec-glibc.so\" \"$@\"\n");
        writeText(new File(bin(context), "exec-musl"),
                "#!/system/bin/sh\n"
                        + "BIONICSHELL_EXEC_SHIM=1 BIONICSHELL_ABI=musl "
                        + "BIONICSHELL_MUSL_LOADER=\"" + muslLoader + "\" "
                        + "BIONICSHELL_MUSL_LIB=\"" + muslLib + "\" "
                        + "LD_PRELOAD=\"" + nativeDir + "/libbexec-musl.so\" "
                        + "exec \"" + muslLoader + "\" --library-path \""
                        + muslLib + ":" + nativeDir + "\" \""
                        + nativeDir + "/libfixture-exec-musl.so\" \"$@\"\n");

        writeText(new File(bin(context), "dns-glibc"),
                "#!/system/bin/sh\n"
                        + "BIONICSHELL_LAUNCHER=\"" + launcher + "\" "
                        + "GLIBC_TUNABLES=glibc.pthread.rseq=0 "
                        + "LD_PRELOAD=\"" + nativeDir + "/libresolvefix-glibc.so\" "
                        + "exec \"" + glibcLoader + "\" --library-path \""
                        + glibcLib + ":" + nativeDir + "\" \""
                        + nativeDir + "/libfixture-dns-glibc.so\" \"$@\"\n");
        writeText(new File(bin(context), "dns-musl"),
                "#!/system/bin/sh\n"
                        + "BIONICSHELL_LAUNCHER=\"" + launcher + "\" "
                        + "LD_PRELOAD=\"" + nativeDir + "/libresolvefix-musl.so\" "
                        + "exec \"" + muslLoader + "\" --library-path \""
                        + muslLib + ":" + nativeDir + "\" \""
                        + nativeDir + "/libfixture-dns-musl.so\" \"$@\"\n");
        writeText(new File(bin(context), "matrix-glibc"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" glibc \""
                        + nativeDir + "/libfixture-matrix-glibc.so\" \"$@\"\n");

        writeText(new File(bin(context), "runtime-test"),
                "#!/system/bin/sh\n"
                        + "fail=0\n"
                        + "run() {\n"
                        + "  name=$1\n"
                        + "  shift\n"
                        + "  out=$(/system/bin/sh \"$@\" 2>&1)\n"
                        + "  case $? in\n"
                        + "    0) echo \"OK $name: $out\" ;;\n"
                        + "    *) echo \"FAIL $name: $out\"; fail=1 ;;\n"
                        + "  esac\n"
                        + "}\n"
                        + "run bionic \"" + bin(context) + "/hello-bionic\"\n"
                        + "run glibc \"" + bin(context) + "/hello-glibc\"\n"
                        + "run musl \"" + bin(context) + "/hello-musl\"\n"
                        + "printf '#!/system/bin/sh\\necho hello script\\n' > \""
                        + prefix + "/tmp/shebang.sh\"\n"
                        + "chmod 700 \"" + prefix + "/tmp/shebang.sh\"\n"
                        + "run shebang \"" + prefix + "/tmp/shebang.sh\"\n"
                        + "run exec-bionic \"" + bin(context) + "/exec-bionic\" \""
                        + nativeDir + "/libfixture-bionic.so\"\n"
                        + "run exec-glibc \"" + bin(context) + "/exec-glibc\" \""
                        + nativeDir + "/libfixture-glibc.so\"\n"
                        + "run exec-musl \"" + bin(context) + "/exec-musl\" \""
                        + nativeDir + "/libfixture-musl.so\"\n"
                        + "run dns-glibc \"" + bin(context) + "/dns-glibc\" example.com 443\n"
                        + "run dns-musl \"" + bin(context) + "/dns-musl\" example.com 443\n"
                        + "run pthread-glibc \"" + bin(context) + "/matrix-glibc\" pthread\n"
                        + "run fork-glibc \"" + bin(context) + "/matrix-glibc\" fork\n"
                        + "run dlopen-glibc \"" + bin(context) + "/matrix-glibc\" dlopen\n"
                        + "run system-glibc \"" + bin(context) + "/matrix-glibc\" system\n"
                        + "run align-glibc \"" + bin(context) + "/matrix-glibc\" align\n"
                        + "run stress-glibc \"" + bin(context) + "/matrix-glibc\" stress\n"
                        + "echo \"RESULT=$fail\"\n"
                        + "exit $fail\n");

        String regressionReport = new File(RuntimePaths.logs(context),
                "regression-test.txt").getAbsolutePath();
        String regressionComponent = context.getPackageName() + "/"
                + AppSettingsActivity.class.getName();
        writeText(new File(bin(context), "regression-test"),
                "#!/system/bin/sh\n"
                        + "report=\"" + regressionReport + "\"\n"
                        + "rm -f \"$report\"\n"
                        + "am start -n " + regressionComponent + " --ez "
                        + AppSettingsActivity.EXTRA_RUN_REGRESSION + " true\n"
                        + "i=0\n"
                        + "while [ $i -lt 300 ]; do\n"
                        + "  if [ -f \"$report\" ]; then\n"
                        + "    cat \"$report\"\n"
                        + "    exit 0\n"
                        + "  fi\n"
                        + "  sleep 1\n"
                        + "  i=$((i+1))\n"
                        + "done\n"
                        + "echo \"timed out waiting for $report\"\n"
                        + "exit 1\n");
    }

    private static void writeText(File target, String content) throws IOException {
        FileOutputStream output = new FileOutputStream(target);
        Writer writer = new OutputStreamWriter(output, "UTF-8");
        try {
            writer.write(content);
            writer.flush();
        } finally {
            writer.close();
        }
        target.setExecutable(true, false);
    }
}
