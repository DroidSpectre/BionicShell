package com.bionic.shell;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RegressionSelfTest {
    private static final long SERVER_READY_TIMEOUT_MS = 60000L;
    private static final long SERVER_STOP_TIMEOUT_MS = 10000L;
    private static final long SHELL_OUTPUT_TIMEOUT_MS = 5000L;
    private static final int SHELL_ROWS = 24;
    private static final int SHELL_COLS = 80;
    private static final int RUNTIME_CHECKS = 15;

    private static boolean sRunning;

    private static final class Counters {
        int failures;
        int skips;
    }

    private RegressionSelfTest() {
    }

    public static void saveReport(Context context, String result) {
        File directory = RuntimePaths.logs(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return;
        }
        File target = new File(directory, "regression-test.txt");
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(target), "UTF-8");
            writer.write(result == null ? "" : result);
            writer.flush();
        } catch (IOException ignored) {
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static String run(Context context) {
        synchronized (RegressionSelfTest.class) {
            if (sRunning) {
                return "BionicShell regression check\n"
                        + "FAIL concurrent: already running\nRESULT=1\n";
            }
            sRunning = true;
        }
        try {
            return runInternal(context);
        } finally {
            synchronized (RegressionSelfTest.class) {
                sRunning = false;
            }
        }
    }

    private static String runInternal(Context context) {
        StringBuilder report = new StringBuilder();
        Counters counters = new Counters();
        report.append("BionicShell regression check\n");
        report.append("version=").append(version(context)).append('\n');
        report.append("time=").append(timestamp()).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "regression check started");

        try {
            RuntimePaths.ensure(context);
        } catch (IOException exception) {
            fail(counters, report, "runtime-ensure", exception.getMessage());
            finish(report, counters);
            return report.toString();
        }

        try {
            File versionFile = new File(RuntimeBootstrap.prefix(context), ".runtime-version");
            File libcFile = new File(RuntimeBootstrap.prefix(context), "lib/glibc/libc.so.6");
            String runtime1 = RuntimeSelfTest.run(context);
            RuntimeSelfTest.saveReport(context, runtime1);
            if (runtimePassed(runtime1)) {
                pass(report, "runtime", runtimeSummary(runtime1));
            } else {
                fail(counters, report, "runtime", runtimeFailure(runtime1));
            }

            long versionMtime = versionFile.lastModified();
            long libcMtime = libcFile.lastModified();
            String runtime2 = RuntimeSelfTest.run(context);
            RuntimeSelfTest.saveReport(context, runtime2);
            if (runtimePassed(runtime2)) {
                pass(report, "runtime-repeat", runtimeSummary(runtime2));
            } else {
                fail(counters, report, "runtime-repeat", runtimeFailure(runtime2));
            }
            if (versionMtime != 0L && versionMtime == versionFile.lastModified()
                    && libcMtime != 0L && libcMtime == libcFile.lastModified()) {
                pass(report, "runtime-nocopy", "runtime marker and libc unchanged");
            } else {
                fail(counters, report, "runtime-nocopy",
                        "runtime files were rewritten between runs");
            }
            File bootBash = new File(RuntimeBootstrap.bin(context), "bash");
            File bootBpm = new File(RuntimeBootstrap.bin(context), "bpm");
            File bootGit = new File(RuntimeBootstrap.bin(context), "git");
            File bootTmux = new File(RuntimeBootstrap.bin(context), "tmux");
            File bootTar = new File(RuntimeBootstrap.bin(context), "tar");
            if (bootBash.isFile() && bootBpm.isFile()) {
                pass(report, "prefix-ready", "bash+bpm present after ensure"
                        + " git=" + bootGit.isFile() + " tmux=" + bootTmux.isFile()
                        + " tar=" + bootTar.isFile());
            } else {
                fail(counters, report, "prefix-ready",
                        "bash present=" + bootBash.isFile() + " bpm present=" + bootBpm.isFile());
            }
            File dbFile = new File(RuntimeBootstrap.prefix(context), "var/lib/bpm/db.json");
            int dbCount = -1;
            if (dbFile.isFile()) {
                try {
                    String dbText = new String(
                            java.nio.file.Files.readAllBytes(dbFile.toPath()), "UTF-8");
                    org.json.JSONObject db = new org.json.JSONObject(dbText);
                    org.json.JSONObject pkgs = db.optJSONObject("packages");
                    dbCount = pkgs == null ? 0 : pkgs.length();
                } catch (Exception ignored) {
                    dbCount = -2;
                }
            }
            if (dbCount > 0) {
                pass(report, "prefix-db", dbCount + " packages registered");
            } else {
                fail(counters, report, "prefix-db", "db packages=" + dbCount);
            }

            serverCheck(context, report, counters);
            shellCheck(context, report, counters);
        } catch (RuntimeException exception) {
            fail(counters, report, "unexpected", exception.toString());
        }
        finish(report, counters);
        return report.toString();
    }

    private static void finish(StringBuilder report, Counters counters) {
        report.append("SKIP count=").append(counters.skips).append('\n');
        report.append("RESULT=").append(counters.failures == 0 ? 0 : 1).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "regression check finished, failures="
                + counters.failures + " skips=" + counters.skips);
    }

    private static void serverCheck(Context context, StringBuilder report, Counters counters) {
        boolean wasRunning = LlamaRuntime.isRunning();
        boolean started = false;
        try {
            if (!wasRunning) {
                File model = selectedModel(context);
                if (model == null) {
                    skip(counters, report, "server",
                            "no model selected; choose a model on the Server screen");
                    return;
                }
                boolean reasoning = ServerSettings.getReasoning(context);
                ModelCatalog.CatalogModel catalogModel = ModelCatalog.byFileName(model.getName());
                Sampling sampling = catalogModel == null
                        ? Sampling.GENERIC : catalogModel.getSampling(reasoning);
                LlamaController.Config config = new LlamaController.Config(
                        model, 8080,
                        (int) ServerSettings.getContext(context),
                        ServerSettings.getThreads(context),
                        0,
                        ServerSettings.getApiKey(context),
                        sampling,
                        reasoning);
                AppLog.appendLine(AppLog.SERVER,
                        "regression: starting server with " + model.getName());
                if (!LlamaRuntime.start(context, config)) {
                    fail(counters, report, "server-start", "process exited immediately");
                    return;
                }
                started = true;
                pass(report, "server-start", model.getName());
            } else {
                pass(report, "server-start", "already running; using it");
            }

            long readyTimeout = wasRunning ? 10000L : SERVER_READY_TIMEOUT_MS;
            if (!waitForReady(readyTimeout)) {
                fail(counters, report, "server-ready", "not ready; " + serverTail());
                return;
            }
            pass(report, "server-ready", LlamaRuntime.getBaseUrl());

            try {
                pass(report, "chat", chat());
            } catch (IOException exception) {
                fail(counters, report, "chat", exception.getMessage());
            }

            if (started) {
                LlamaRuntime.stop();
                if (waitForStopped(SERVER_STOP_TIMEOUT_MS)) {
                    pass(report, "server-stop", "process gone");
                } else {
                    fail(counters, report, "server-stop", "process still running");
                }
            } else {
                skip(counters, report, "server-stop",
                        "server was already running; left running");
            }
        } catch (IOException exception) {
            fail(counters, report, "server", exception.getMessage());
        } catch (RuntimeException exception) {
            fail(counters, report, "server", exception.toString());
        } finally {
            if (started && LlamaRuntime.isRunning()) {
                LlamaRuntime.stop();
            }
        }
    }

    private static File selectedModel(Context context) {
        String path = ServerSettings.getModelPath(context);
        if (path.length() > 0) {
            File file = new File(path);
            if (file.isFile()) {
                return file;
            }
        }
        List<ModelRepository.ModelInfo> models = ModelRepository.list(context);
        File fallback = null;
        for (int i = 0; i < models.size(); i++) {
            File file = models.get(i).getFile();
            if (!file.isFile()) {
                continue;
            }
            if (file.getName().indexOf("Qwen3.5-0.8B") >= 0) {
                return file;
            }
            if (fallback == null) {
                fallback = file;
            }
        }
        return fallback;
    }

    private static boolean waitForReady(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (LlamaRuntime.isReady()) {
                return true;
            }
            if (!LlamaRuntime.isRunning()) {
                return false;
            }
            sleep(250L);
        }
        return LlamaRuntime.isReady();
    }

    private static boolean waitForStopped(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!LlamaRuntime.isRunning()) {
                return true;
            }
            sleep(100L);
        }
        return !LlamaRuntime.isRunning();
    }

    private static String chat() throws IOException {
        String base = LlamaRuntime.getBaseUrl();
        if (base.length() == 0) {
            throw new IOException("server URL is empty");
        }
        HttpURLConnection connection = null;
        try {
            URL url = new URL(base + "/v1/chat/completions");
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(120000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            String key = LlamaRuntime.getApiKey();
            if (key.length() > 0) {
                connection.setRequestProperty("Authorization", "Bearer " + key);
            }
            String body = "{\"model\":\"local\",\"messages\":[{\"role\":\"user\","
                    + "\"content\":\"Reply with exactly OK.\"}],\"max_tokens\":8,"
                    + "\"temperature\":0,\"stream\":false}";
            OutputStream output = connection.getOutputStream();
            try {
                output.write(body.getBytes("UTF-8"));
                output.flush();
            } finally {
                output.close();
            }
            int code = connection.getResponseCode();
            InputStream input = code >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            String response = readAll(input);
            if (code != 200) {
                throw new IOException("HTTP " + code + ": " + shorten(response, 300));
            }
            if (response.indexOf("\"choices\"") < 0) {
                throw new IOException("unexpected response: " + shorten(response, 300));
            }
            return "HTTP 200";
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void shellCheck(Context context, StringBuilder report, Counters counters) {
        TerminalSessionManager manager = TerminalSessionManager.get();
        List<Integer> created = new ArrayList<Integer>();
        try {
            while (manager.count() < TerminalSessionManager.MAX_SESSIONS) {
                TerminalSessionManager.Session session = manager.start(
                        context, SHELL_ROWS, SHELL_COLS);
                created.add(Integer.valueOf(session.getId()));
            }
            if (manager.count() == TerminalSessionManager.MAX_SESSIONS) {
                pass(report, "shells-open", manager.count() + " open");
            } else {
                fail(counters, report, "shells-open",
                        "expected 4 open, got " + manager.count());
            }

            try {
                manager.start(context, SHELL_ROWS, SHELL_COLS);
                fail(counters, report, "shells-cap", "fifth session started");
            } catch (IOException expected) {
                pass(report, "shells-cap", "fifth session rejected");
            }

            if (created.isEmpty()) {
                skip(counters, report, "shell-cleanup",
                        "all four shells already open; close one and rerun");
                skip(counters, report, "shells-switch", "UI switching is manual");
                return;
            }

            int testId = created.get(0).intValue();
            TerminalSessionManager.Session session = manager.get(testId);
            if (session == null || session.getTerminal() == null) {
                fail(counters, report, "shell-cleanup", "test session unavailable");
                return;
            }
            TerminalSession terminal = session.getTerminal();
            terminal.write("sleep 600 & echo CHILD=$!\n".getBytes("UTF-8"));
            int child = waitForChildPid(terminal, SHELL_OUTPUT_TIMEOUT_MS);
            if (child <= 0) {
                fail(counters, report, "shell-cleanup",
                        "did not see CHILD pid in shell output");
                return;
            }
            if (!isProcessAlive(child)) {
                fail(counters, report, "shell-cleanup",
                        "child pid " + child + " was not running");
                return;
            }
            manager.close(testId);
            created.remove(Integer.valueOf(testId));
            if (waitForProcessGone(child, SHELL_OUTPUT_TIMEOUT_MS)) {
                pass(report, "shell-cleanup",
                        "child pid " + child + " gone after close");
            } else {
                fail(counters, report, "shell-cleanup",
                        "child pid " + child + " survived session close");
            }
            skip(counters, report, "shells-switch", "UI switching is manual");
        } catch (IOException exception) {
            fail(counters, report, "shells", exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            fail(counters, report, "shells", "interrupted");
        } catch (RuntimeException exception) {
            fail(counters, report, "shells", exception.toString());
        } finally {
            for (int i = 0; i < created.size(); i++) {
                manager.close(created.get(i).intValue());
            }
        }
    }

    private static int waitForChildPid(TerminalSession terminal, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        Pattern pattern = Pattern.compile("CHILD=([0-9]+)");
        while (System.currentTimeMillis() < deadline) {
            String text;
            synchronized (terminal.getBufferLock()) {
                text = terminal.getBuffer().copyAll();
            }
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                    return -1;
                }
            }
            Thread.sleep(100L);
        }
        return -1;
    }

    private static boolean isProcessAlive(int pid) {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/sh", "-c", "kill -0 " + pid)
                    .redirectErrorStream(true).start();
            return process.waitFor() == 0;
        } catch (IOException exception) {
            return false;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static boolean waitForProcessGone(int pid, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!isProcessAlive(pid)) {
                return true;
            }
            Thread.sleep(100L);
        }
        return !isProcessAlive(pid);
    }

    private static boolean runtimePassed(String output) {
        if (output == null || output.indexOf("TIMEOUT") >= 0) {
            return false;
        }
        if (countLines(output, "FAIL ") > 0) {
            return false;
        }
        return countLines(output, "OK ") >= RUNTIME_CHECKS
                && output.indexOf("RESULT=0") >= 0;
    }

    private static String runtimeSummary(String output) {
        return countLines(output, "OK ") + "/" + RUNTIME_CHECKS + " checks";
    }

    private static String runtimeFailure(String output) {
        String failure = firstLineWithPrefix(output, "FAIL ");
        if (failure != null) {
            return failure;
        }
        if (output != null && output.indexOf("TIMEOUT") >= 0) {
            return "timed out";
        }
        String result = firstLineWithPrefix(output, "RESULT=");
        return result == null ? "no RESULT line" : result;
    }

    private static int countLines(String text, String prefix) {
        if (text == null || prefix == null) {
            return 0;
        }
        int count = 0;
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                end = text.length();
            }
            if (text.startsWith(prefix, start)) {
                count++;
            }
            start = end + 1;
        }
        return count;
    }

    private static String firstLineWithPrefix(String text, String prefix) {
        if (text == null || prefix == null) {
            return null;
        }
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                end = text.length();
            }
            if (text.startsWith(prefix, start)) {
                return text.substring(start, end);
            }
            start = end + 1;
        }
        return null;
    }

    private static String serverTail() {
        String log = AppLog.read(AppLog.SERVER);
        String[] lines = log.split("\n");
        int start = Math.max(0, lines.length - 8);
        StringBuilder text = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (text.length() > 0) {
                text.append(" | ");
            }
            text.append(lines[i]);
        }
        return shorten(text.toString(), 500);
    }

    private static String readAll(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, "UTF-8"));
        try {
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }
            return text.toString();
        } finally {
            reader.close();
        }
    }

    private static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').trim();
        if (value.length() <= max) {
            return value;
        }
        return value.substring(0, max) + "...";
    }

    private static String version(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception exception) {
            return "unknown";
        }
    }

    private static String timestamp() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
    }

    private static void pass(StringBuilder report, String name, String detail) {
        report.append("OK ").append(name);
        appendDetail(report, detail);
        report.append('\n');
        DiagnosticLevels.emitLive("L8 " + report.substring(report.lastIndexOf("\nOK ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "regression OK " + name + detailSuffix(detail));
    }

    private static void fail(Counters counters, StringBuilder report, String name, String detail) {
        counters.failures++;
        report.append("FAIL ").append(name);
        appendDetail(report, detail);
        report.append('\n');
        DiagnosticLevels.emitLive("L8 " + report.substring(report.lastIndexOf("\nFAIL ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "regression FAIL " + name + detailSuffix(detail));
    }

    private static void skip(Counters counters, StringBuilder report, String name, String detail) {
        counters.skips++;
        report.append("SKIP ").append(name);
        appendDetail(report, detail);
        report.append('\n');
        DiagnosticLevels.emitLive("L8 " + report.substring(report.lastIndexOf("\nSKIP ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "regression SKIP " + name + detailSuffix(detail));
    }

    private static void appendDetail(StringBuilder report, String detail) {
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(shorten(detail, 500));
        }
    }

    private static String detailSuffix(String detail) {
        return detail == null || detail.length() == 0 ? "" : ": " + shorten(detail, 500);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
