package com.bionic.shell;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.concurrent.TimeUnit;

/**
 * Verify40 battery (button equivalent of verify40.sh): runs the
 * 0.12.40 first-launch test list through a real PTY shell in order,
 * logging PASS/FAIL per test. Writes verify40-results.txt to the
 * logs dir and mirrors lines to AppLog SYSTEM. Single batch at a
 * time; safe to run anytime (only scratch dirs under $HOME).
 */
public final class Verify40 {
    private static final long CMD_TIMEOUT_MS = 30000L;
    private static final int SHELL_ROWS = 24;
    private static final int SHELL_COLS = 80;
    private static final int EXPECTED_PACKAGES = 31;

    private static boolean sRunning;

    private static final class Counters {
        int pass;
        int fail;
    }

    private Verify40() {
    }

    public static void saveReport(Context context, String result) {
        File directory = RuntimePaths.logs(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return;
        }
        writeText(new File(directory, "verify40-results.txt"), result);
    }

    private static void writeText(File target, String text) {
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(target), "UTF-8");
            writer.write(text == null ? "" : text);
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
        synchronized (Verify40.class) {
            if (sRunning) {
                return "BionicShell verify40 battery\nFAIL concurrent: already running\nRESULT=FAIL\n";
            }
            sRunning = true;
        }
        try {
            return runInternal(context);
        } finally {
            synchronized (Verify40.class) {
                sRunning = false;
            }
        }
    }

    private static String runInternal(Context context) {
        StringBuilder report = new StringBuilder();
        Counters counters = new Counters();
        report.append("BionicShell verify40 battery\n");
        report.append("version=").append(version(context)).append('\n');
        report.append("time=").append(timestamp()).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "verify40 battery started");

        try {
            RuntimePaths.ensure(context);
        } catch (IOException exception) {
            fail(counters, report, "runtime-ensure", String.valueOf(exception.getMessage()));
            finish(report, counters);
            return report.toString();
        }

        TerminalSessionManager manager = TerminalSessionManager.get();
        TerminalSessionManager.Session session;
        try {
            session = manager.start(context, SHELL_ROWS, SHELL_COLS);
        } catch (IOException exception) {
            fail(counters, report, "pty-open", String.valueOf(exception.getMessage()));
            finish(report, counters);
            return report.toString();
        }
        int id = session.getId();
        TerminalSession terminal = session.getTerminal();
        if (terminal == null) {
            fail(counters, report, "pty-open", "terminal unavailable");
            try {
                manager.close(id);
            } catch (Exception ignored) {
            }
            finish(report, counters);
            return report.toString();
        }

        try {
            step(counters, report, terminal, "T1a", "bpm version", "bpm version");
            step(counters, report, terminal, "T1b", "bpm update", "bpm update");

            // T2: list count
            {
                String out = runCmd(terminal, "bpm list | wc -l");
                String num = firstInt(out);
                if (String.valueOf(EXPECTED_PACKAGES).equals(num)) {
                    pass(counters, report, "T2", "list count=31");
                } else {
                    fail(counters, report, "T2", "list count=" + num + " want=31");
                }
            }

            // T3: new applets present + hexdump runs
            String[] applets = {"hexdump", "hd", "who", "wget", "ftpget", "host"};
            for (String a : applets) {
                String out = runCmd(terminal, "command -v " + a);
                if (out != null && out.contains("/bin/" + a)) {
                    pass(counters, report, "T3-" + a + "-present", a + " in PATH");
                } else {
                    fail(counters, report, "T3-" + a + "-present", "not in PATH: " + tailText(out));
                }
            }
            step(counters, report, terminal, "T3-hexdump-run",
                    "hexdump -C on scratch file",
                    "printf 'v40-test\\n' > $HOME/v40-hex.txt; hexdump -C $HOME/v40-hex.txt");

            // T4: zip / unzip
            step(counters, report, terminal, "T4a-setup",
                    "scratch zip inputs",
                    "mkdir -p $HOME/ztest; printf 'hello-zip\\n' > $HOME/ztest/a.txt");
            step(counters, report, terminal, "T4a", "zip create",
                    "zip $HOME/ztest/out.zip $HOME/ztest/a.txt");
            step(counters, report, terminal, "T4b", "unzip -l",
                    "unzip -l $HOME/ztest/out.zip");

            // T5: rsync
            step(counters, report, terminal, "T5a", "rsync --version", "rsync --version");
            step(counters, report, terminal, "T5b-setup",
                    "rsync scratch + content",
                    "mkdir -p $HOME/rsync-src $HOME/rsync-dst; "
                            + "printf 'sync-me\\n' > $HOME/rsync-src/f.txt");
            step(counters, report, terminal, "T5b", "rsync -a local copy",
                    "rsync -a $HOME/rsync-src/ $HOME/rsync-dst/");
            {
                String out = runCmd(terminal, "cat $HOME/rsync-dst/f.txt");
                if (out != null && out.contains("sync-me")) {
                    pass(counters, report, "T5c-content", "dst content ok");
                } else {
                    fail(counters, report, "T5c-content", "unexpected: " + tailText(out));
                }
            }

            // T6: script typescript
            step(counters, report, terminal, "T6a", "script --version", "script --version");
            {
                String out = runCmd(terminal,
                        "script -q -c 'echo inside-script' $HOME/typescript");
                String chk = runCmd(terminal, "test -f $HOME/typescript && echo TS_OK");
                if (out != null && chk != null && chk.contains("TS_OK")) {
                    pass(counters, report, "T6b", "script typescript written");
                } else {
                    fail(counters, report, "T6b", "no typescript: " + tailText(out));
                }
            }

            // T7: bpm verify
            step(counters, report, terminal, "T7", "bpm verify", "bpm verify");

            // T8: remove + reinstall rsync
            step(counters, report, terminal, "T8a", "bpm remove rsync", "bpm remove rsync");
            step(counters, report, terminal, "T8b", "bpm install rsync", "bpm install rsync");
            step(counters, report, terminal, "T8c", "rsync --version after reinstall",
                    "rsync --version");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            fail(counters, report, "battery", "interrupted");
        } finally {
            try {
                manager.close(id);
            } catch (Exception ignored) {
            }
        }
        finish(report, counters);
        return report.toString();
    }

    // ---------- one test ----------

    private static void step(Counters counters, StringBuilder report,
                             TerminalSession terminal, String id, String desc, String cmd)
            throws InterruptedException {
        String out = runCmd(terminal, cmd);
        if (out == null) {
            fail(counters, report, id, "no output/timeout (" + desc + ")");
        } else if (out.contains("V40_OK=0")) {
            pass(counters, report, id, desc);
        } else {
            fail(counters, report, id, desc + ": " + tailText(out));
        }
    }

    private static String runCmd(TerminalSession terminal, String cmd)
            throws InterruptedException {
        String marker = "V40_OK";
        String full = cmd + "; echo " + marker + "=$?";
        return runPtyCommand(terminal, full, marker, CMD_TIMEOUT_MS);
    }

    // ---------- PTY plumbing (mirrors FullDiagnostic) ----------

    private static String runPtyCommand(TerminalSession terminal, String cmd,
                                        String marker, long timeoutMs)
            throws InterruptedException {
        String before = snapshot(terminal);
        terminal.write(utf8(cmd + "\n"));
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!terminal.isRunning()) {
                return null;
            }
            String now = snapshot(terminal);
            String delta = now.length() >= before.length()
                    ? now.substring(before.length()) : now;
            if (marker == null) {
                if (delta.length() > 0) {
                    return delta;
                }
            } else if (cmd.contains(marker + "=")
                    ? parseMarkerCode(delta, marker) != null
                    : delta.contains(marker)) {
                sleep(200L);
                String settled = snapshot(terminal);
                return settled.length() >= before.length()
                        ? settled.substring(before.length()) : settled;
            }
            sleep(120L);
        }
        if (!terminal.isRunning()) {
            return null;
        }
        String now = snapshot(terminal);
        return now.length() >= before.length() ? now.substring(before.length()) : now;
    }

    private static byte[] utf8(String text) {
        try {
            return text.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException exception) {
            return text.getBytes();
        }
    }

    private static String snapshot(TerminalSession terminal) {
        synchronized (terminal.getBufferLock()) {
            return terminal.getBuffer().copyAll();
        }
    }

    private static String parseMarkerCode(String out, String marker) {
        if (out == null || marker == null) {
            return null;
        }
        String prefix = marker + "=";
        int idx = out.lastIndexOf(prefix);
        if (idx < 0) {
            return null;
        }
        int start = idx + prefix.length();
        int end = start;
        while (end < out.length()) {
            char c = out.charAt(end);
            if (c < '0' || c > '9') {
                break;
            }
            end++;
        }
        if (end == start) {
            return null;
        }
        return out.substring(start, end);
    }

    private static String firstInt(String text) {
        if (text == null) {
            return "?";
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        return digits.length() == 0 ? "?" : digits.toString();
    }

    private static String tailText(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (t.length() > 240) {
            t = t.substring(t.length() - 240);
        }
        return shorten(t, 240);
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

    private static void pass(Counters counters, StringBuilder report,
                             String name, String detail) {
        counters.pass++;
        report.append("PASS ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(shorten(detail, 500));
        }
        report.append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "verify40 PASS " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + shorten(detail, 500)));
    }

    private static void fail(Counters counters, StringBuilder report,
                             String name, String detail) {
        counters.fail++;
        report.append("FAIL ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(shorten(detail, 500));
        }
        report.append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "verify40 FAIL " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + shorten(detail, 500)));
    }

    private static void finish(StringBuilder report, Counters counters) {
        report.append("SUMMARY pass=").append(counters.pass)
                .append(" fail=").append(counters.fail).append('\n');
        report.append("RESULT=").append(counters.fail == 0 ? "PASS" : "FAIL").append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "verify40 battery finished, pass="
                + counters.pass + " fail=" + counters.fail);
    }

    private static String version(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception exception) {
            return "unknown";
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static String timestamp() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
    }
}
