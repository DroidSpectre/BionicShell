package com.bionic.shell;

import android.content.Context;
import android.content.res.AssetManager;
import android.system.ErrnoException;
import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.concurrent.TimeUnit;

public final class RuntimeBootstrap {
    private static final int RUNTIME_VERSION = 14;
    private static final String VERSION_FILE = ".runtime-version";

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
        File version = new File(prefix, VERSION_FILE);
        if (!version.isFile() || readVersion(version) != RUNTIME_VERSION) {
            copyAssetTree(context, "runtime/glibc", new File(prefix, "lib/glibc"));
            copyAssetTree(context, "runtime/musl", new File(prefix, "lib/musl"));
            copyAssetTree(context, "bpm/bpm.sh", new File(prefix, "lib/bpm/bpm.sh"));
            copyAssetTree(context, "bpm/bootstrap.sh", new File(prefix, "lib/bpm/bootstrap.sh"));
            copyAssetTree(context, "repo/bionicshell-2026.pub.pem",
                    new File(prefix, "etc/bpm/public.pem"));
            copyAssetTree(context, "bootstrap", new File(prefix, "etc/bpm/repo"));
            writeText(version, String.valueOf(RUNTIME_VERSION));
        }
        writeWrappers(context);
        ensureBootstrapped(context);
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
        writeText(new File(bin(context), "bootstrap"),
                "#!/system/bin/sh\nexport BIONICSHELL_NATIVE=\"" + nativeDir
                        + "\"\nexec /system/bin/sh \"" + prefix
                        + "/lib/bpm/bootstrap.sh\" \"$@\"\n");
        writeText(new File(prefix, "etc/bpm/native-dir"), nativeDir + "\n");
        File zstd = new File(bin(context), "zstd");
        String zstdTarget = nativeDir + "/libzstd.so";
        if (!zstdTarget.equals(symlinkTarget(zstd))) {
            if (zstd.exists() || isSymbolicLink(zstd)) {
                zstd.delete();
            }
            try {
                Os.symlink(zstdTarget, zstd.getAbsolutePath());
            } catch (ErrnoException ignored) {
            }
        }
        writeText(new File(bin(context), "script"),
                "#!/system/bin/sh\nexec \"" + launcher + "\" script \"$@\"\n");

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
