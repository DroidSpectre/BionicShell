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
        report.append("version=").append(PtyChecks.version(context)).append('\n');
        report.append("time=").append(PtyChecks.timestamp()).append('\n');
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
                String num = anchoredCount(out);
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
                    fail(counters, report, "T3-" + a + "-present", "not in PATH: " + PtyChecks.tailText(out));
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
                    fail(counters, report, "T5c-content", "unexpected: " + PtyChecks.tailText(out));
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
                    fail(counters, report, "T6b", "no typescript: " + PtyChecks.tailText(out));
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
            fail(counters, report, id, desc + ": " + PtyChecks.tailText(out));
        }
    }

    private static String runCmd(TerminalSession terminal, String cmd)
            throws InterruptedException {
        String marker = "V40_OK";
        String full = cmd + "; echo " + marker + "=$?";
        return PtyChecks.runPtyCommand(terminal, full, marker, CMD_TIMEOUT_MS);
    }

    // ---------- PTY plumbing (mirrors FullDiagnostic) ----------

    // Anchored count: PTY deltas include the echoed command line
    // (digits in markers like V40_OK) and prompt redraws, so the
    // first digit run is unreliable (device T2 read 40, want 31).
    // Accept only a line that is digits + optional whitespace.
    private static String anchoredCount(String text) {
        if (text == null) {
            return "?";
        }
        String[] lines = text.split("\n");
        for (String line : lines) {
            String s = line.trim();
            if (s.length() == 0) {
                continue;
            }
            boolean digits = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < '0' || c > '9') {
                    digits = false;
                    break;
                }
            }
            if (digits) {
                return s;
            }
        }
        return "?";
    }

    private static void pass(Counters counters, StringBuilder report,
                             String name, String detail) {
        counters.pass++;
        report.append("PASS ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(PtyChecks.shorten(detail, 500));
        }
        report.append('\n');
        DiagnosticLevels.emitLive("L7 " + report.substring(report.lastIndexOf("\nPASS ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "verify40 PASS " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + PtyChecks.shorten(detail, 500)));
    }

    private static void fail(Counters counters, StringBuilder report,
                             String name, String detail) {
        counters.fail++;
        report.append("FAIL ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(PtyChecks.shorten(detail, 500));
        }
        report.append('\n');
        DiagnosticLevels.emitLive("L7 " + report.substring(report.lastIndexOf("\nFAIL ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "verify40 FAIL " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + PtyChecks.shorten(detail, 500)));
    }

    private static void finish(StringBuilder report, Counters counters) {
        report.append("SUMMARY pass=").append(counters.pass)
                .append(" fail=").append(counters.fail).append('\n');
        report.append("RESULT=").append(counters.fail == 0 ? "PASS" : "FAIL").append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "verify40 battery finished, pass="
                + counters.pass + " fail=" + counters.fail);
    }
}
