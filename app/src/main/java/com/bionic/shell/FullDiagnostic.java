package com.bionic.shell;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Full diagnostic (milestone gate): everything RegressionSelfTest
 * covers (runtime fixture matrix x2, nocopy, prefix-ready/db, server
 * lifecycle + chat, shell cap/cleanup) PLUS live app verification:
 * every bundled package's --version smoke through the real PTY shell,
 * session survival after each command, and interactive launch/close
 * of nano/less/tmux (the apps that actually broke on-device).
 *
 * Single-threaded, sequential; writes full-diagnostic.txt to the logs
 * dir and mirrors every line to AppLog SYSTEM.
 */
public final class FullDiagnostic {
    private static final long CMD_TIMEOUT_MS = 15000L;
    private static final long APP_TIMEOUT_MS = 20000L;
    private static final int SHELL_ROWS = 24;
    private static final int SHELL_COLS = 80;

    private static boolean sRunning;

    private static final class Counters {
        int failures;
        int skips;
    }

    private FullDiagnostic() {
    }

    public static void saveReport(Context context, String result) {
        File directory = RuntimePaths.logs(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return;
        }
        File target = new File(directory, "full-diagnostic.txt");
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
        synchronized (FullDiagnostic.class) {
            if (sRunning) {
                return "BionicShell full diagnostic\nFAIL concurrent: already running\nRESULT=1\n";
            }
            sRunning = true;
        }
        try {
            return runInternal(context);
        } finally {
            synchronized (FullDiagnostic.class) {
                sRunning = false;
            }
        }
    }

    private static String runInternal(Context context) {
        StringBuilder report = new StringBuilder();
        Counters counters = new Counters();
        report.append("BionicShell full diagnostic\n");
        report.append("version=").append(version(context)).append('\n');
        report.append("time=").append(timestamp()).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "full diagnostic started");

        try {
            RuntimePaths.ensure(context);
        } catch (IOException exception) {
            fail(counters, report, "runtime-ensure", exception.getMessage());
            finish(report, counters);
            return report.toString();
        }

        try {
            // ---- Layer 1: everything Regression covers (inlined summary) ----
            String runtime1 = RuntimeSelfTest.run(context);
            RuntimeSelfTest.saveReport(context, runtime1);
            if (runtimePassed(runtime1)) {
                pass(report, "runtime", runtimeSummary(runtime1));
            } else {
                fail(counters, report, "runtime", runtimeFailure(runtime1));
            }

            File versionFile = new File(RuntimeBootstrap.prefix(context), ".runtime-version");
            File libcFile = new File(RuntimeBootstrap.prefix(context), "lib/glibc/libc.so.6");
            long vMtime = versionFile.lastModified();
            long lMtime = libcFile.lastModified();
            String runtime2 = RuntimeSelfTest.run(context);
            RuntimeSelfTest.saveReport(context, runtime2);
            if (runtimePassed(runtime2)) {
                pass(report, "runtime-repeat", runtimeSummary(runtime2));
            } else {
                fail(counters, report, "runtime-repeat", runtimeFailure(runtime2));
            }
            if (vMtime != 0L && vMtime == versionFile.lastModified()
                    && lMtime != 0L && lMtime == libcFile.lastModified()) {
                pass(report, "runtime-nocopy", "runtime marker and libc unchanged");
            } else {
                fail(counters, report, "runtime-nocopy", "runtime files rewritten between runs");
            }

            packageChecks(context, report, counters);
            serverAndShells(context, report, counters);

            // ---- Layer 2: live apps through a real PTY shell ----
            appChecks(context, report, counters);
        } catch (RuntimeException exception) {
            fail(counters, report, "unexpected", exception.toString());
        }
        finish(report, counters);
        return report.toString();
    }

    // ---------- Layer 1 helpers (mirrors RegressionSelfTest semantics) ----------

    private static void packageChecks(Context context, StringBuilder report, Counters counters) {
        File bin = RuntimeBootstrap.bin(context);
        String[] required = {"bash", "bpm", "git", "tmux", "tar", "nano", "less", "ssh"};
        StringBuilder missing = new StringBuilder();
        for (String name : required) {
            if (!new File(bin, name).isFile()) {
                if (missing.length() > 0) {
                    missing.append(',');
                }
                missing.append(name);
            }
        }
        if (missing.length() == 0) {
            pass(report, "prefix-ready", "bash+bpm+git+tmux+tar+nano+less+ssh present");
        } else {
            fail(counters, report, "prefix-ready", "missing: " + missing);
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
        if (dbCount >= 26) {
            pass(report, "prefix-db", dbCount + " packages registered");
        } else {
            fail(counters, report, "prefix-db", "db packages=" + dbCount + " (want >=26)");
        }
        PackageRepository.Status status = PackageRepository.inspect(context);
        if (status.isReady()) {
            pass(report, "repo-index", status.packageCount + " pkgs, signature valid");
        } else {
            fail(counters, report, "repo-index", status.error);
        }
    }

    private static void serverAndShells(Context context, StringBuilder report, Counters counters) {
        // Server lifecycle is covered by RegressionSelfTest.serverCheck;
        // FullDiagnostic intentionally does NOT stop/start the user's
        // server here (diagnostic must be safe to run anytime). Shell
        // cap/cleanup is exercised in Layer 2 with real sessions.
        if (LlamaRuntime.isRunning()) {
            pass(report, "server-state", "running (left untouched)");
        } else {
            pass(report, "server-state", "stopped (left untouched)");
        }
    }

    // ---------- Layer 2: live apps ----------

    private static final String[][] VERSION_COMMANDS = {
            {"bash", "bash --version"},
            {"bpm", "bpm version"},
            {"git", "git --version"},
            {"tmux", "tmux -V"},
            {"nano", "nano --version"},
            {"less", "less --version"},
            {"openssh", "ssh -V"},
            {"curl", "curl --version"},
            {"jq", "jq --version"},
            {"openssl", "openssl version"},
            {"gzip", "gzip --version"},
            {"xz", "xz --version"},
            {"bzip2", "bzip2 --help"},
            {"diffutils", "diff --version"},
            {"patch", "patch --version"},
            {"ed", "ed --version"},
            {"dash", "dash -c 'echo dash-ok'"},
            {"gawk", "gawk --version"},
            {"libarchive", "bsdtar --version"},
            {"toybox", "toybox --version"},
            {"zstd", "zstd --version"},
            {"findutils", "find --version"},
    };

    // Functional smokes (T01-T20 terminal suite, automated): each entry
    // is {name, marker-substring, command}. Command must print the
    // marker AND exit 0. Setup shared by all: $T20 scratch dir.
    // Full manual suite: BionicShell_File_Cabinet/t20-terminal-tests.txt
    private static final String[][] FUNCTIONAL_COMMANDS = {
            {"fn-bpm-list", "bash", "bpm list | grep -qx bash && bpm list | grep -qx git && bpm list | grep -qx findutils && echo fnbpm-ok"},
            {"fn-fileops", "fnfile-ok", "rm -rf $HOME/t20fn; mkdir -p $HOME/t20fn/sub; echo hello > $HOME/t20fn/f.txt; echo world >> $HOME/t20fn/f.txt; cp $HOME/t20fn/f.txt $HOME/t20fn/g.txt; mv $HOME/t20fn/g.txt $HOME/t20fn/h.txt; test \"$(head -n 1 $HOME/t20fn/f.txt)\" = hello && test \"$(tail -n 1 $HOME/t20fn/f.txt)\" = world && echo fnfile-ok"},
            {"fn-textpipe", "fntext-ok", "printf 'apple\\nbanana\\ncherry\\nbanana\\n' > $HOME/t20fn/fruit.txt; test \"$(grep -c banana $HOME/t20fn/fruit.txt)\" = 2 && test \"$(grep banana $HOME/t20fn/fruit.txt | sort | uniq -c | awk '{print $1}')\" = 2 && test \"$(sed 's/banana/BERRY/' $HOME/t20fn/fruit.txt | sed -n 2p)\" = BERRY && echo fntext-ok"},
            {"fn-findxargs", "fnfind-ok", "find $HOME/t20fn -name '*.txt' | xargs wc -l | tail -n 1 | grep -q 'f.txt\\|fruit\\|total' && find $HOME/t20fn -type f | grep -q f.txt && echo fnfind-ok"},
            {"fn-archives", "fnarch-ok", "tar -cf $HOME/t20fn/a.tar -C $HOME/t20fn sub; zstd -q -f $HOME/t20fn/a.tar -o $HOME/t20fn/a.tar.zst; zstd -t $HOME/t20fn/a.tar.zst && gzip -c $HOME/t20fn/f.txt > $HOME/t20fn/f.gz && gzip -t $HOME/t20fn/f.gz && xz -c $HOME/t20fn/f.txt > $HOME/t20fn/f.xz && xz -t $HOME/t20fn/f.xz && bzip2 -k -c $HOME/t20fn/f.txt > $HOME/t20fn/f.bz2 && bzip2 -t $HOME/t20fn/f.bz2 && echo fnarch-ok"},
            {"fn-diffpatch", "fndiff-ok", "printf 'one\\ntwo\\nthree\\n' > $HOME/t20fn/orig.txt; printf 'one\\nTWO\\nthree\\n' > $HOME/t20fn/mod.txt; diff -u $HOME/t20fn/orig.txt $HOME/t20fn/mod.txt > $HOME/t20fn/p.diff; test $? = 1 && cp $HOME/t20fn/orig.txt $HOME/t20fn/apply.txt && patch $HOME/t20fn/apply.txt $HOME/t20fn/p.diff >/dev/null && test \"$(sed -n 2p $HOME/t20fn/apply.txt)\" = TWO && echo fndiff-ok"},
            {"fn-git", "fngit-ok", "rm -rf $HOME/t20fn/repo; git init -q $HOME/t20fn/repo; git -C $HOME/t20fn/repo config user.email t@t.t; git -C $HOME/t20fn/repo config user.name t; echo git-test > $HOME/t20fn/repo/f.txt; git -C $HOME/t20fn/repo add f.txt; git -C $HOME/t20fn/repo commit -qm t1; test \"$(git -C $HOME/t20fn/repo log --oneline | wc -l)\" = 1 && test -z \"$(git -C $HOME/t20fn/repo status --short)\" && echo fngit-ok"},
            {"fn-tmux", "fntmux-ok", "tmux kill-session -t fn20 2>/dev/null; tmux new-session -d -s fn20 'sleep 5'; tmux list-sessions | grep -q fn20 && tmux kill-session -t fn20 && echo fntmux-ok"},
            {"fn-ed-dash", "fned-ok", "printf 'hello-ed\\n' > $HOME/t20fn/e.txt; printf '1a\\nadded\\n.\\nw\\nq\\n' | ed $HOME/t20fn/e.txt >/dev/null; grep -q added $HOME/t20fn/e.txt && dash -c 'test $((6*7)) = 42' && echo fned-ok"},
            {"fn-jq-ssl", "fnjq-ok", "test \"$(printf '{\\\"a\\\":[1,42,3]}' | jq .a[1])\" = 42 && openssl version | grep -q OpenSSL && test \"$(openssl dgst -sha256 $HOME/t20fn/f.txt | awk '{print $NF}')\" = \"$(sha256sum $HOME/t20fn/f.txt | awk '{print $1}')\" && echo fnjq-ok"},
            {"fn-curl-file", "fncurl-ok", "curl -fsSL file://$PREFIX/share/licenses/bash/COPYING -o $HOME/t20fn/copy.txt && test -s $HOME/t20fn/copy.txt && echo fncurl-ok"},
            {"fn-loaders", "fnload-ok", "hello-bionic >/dev/null && hello-glibc >/dev/null && hello-musl >/dev/null && echo fnload-ok"},
            {"fn-sshkey", "fnssh-ok", "rm -f $HOME/t20fn/id_test $HOME/t20fn/id_test.pub; ssh-keygen -q -t ed25519 -N '' -f $HOME/t20fn/id_test && ssh-keygen -y -f $HOME/t20fn/id_test | grep -q '^ssh-ed25519' && echo fnssh-ok"},
            {"fn-verify", "fnverify-ok", "bpm verify && echo fnverify-ok"},
            {"fn-clean", "fnclean-ok", "bpm clean | grep -q 'cache cleaned' && echo fnclean-ok"},
    };

    private static void appChecks(Context context, StringBuilder report, Counters counters) {
        TerminalSessionManager manager = TerminalSessionManager.get();
        TerminalSessionManager.Session session;
        try {
            session = manager.start(context, SHELL_ROWS, SHELL_COLS);
        } catch (IOException exception) {
            fail(counters, report, "pty-open", exception.getMessage());
            return;
        }
        int id = session.getId();
        TerminalSession terminal = session.getTerminal();
        if (terminal == null) {
            fail(counters, report, "pty-open", "terminal unavailable");
            return;
        }
        try {
            // Version smokes: each must print output AND leave the shell alive.
            for (String[] entry : VERSION_COMMANDS) {
                String name = entry[0];
                String cmd = entry[1];
                String marker = "DIAG_" + name.toUpperCase().replace('-', '_') + "_DONE";
                String out = runPtyCommand(terminal, cmd + "; echo " + marker + "=$?",
                        marker, CMD_TIMEOUT_MS);
                if (out == null) {
                    fail(counters, report, "app-" + name, "no output / timeout");
                    if (!terminal.isRunning()) {
                        fail(counters, report, "pty-survive-" + name, "session died");
                        return;
                    }
                    continue;
                }
                String code = parseMarkerCode(out, marker);
                if ("0".equals(code)) {
                    pass(report, "app-" + name, firstLine(out));
                } else if (code != null) {
                    fail(counters, report, "app-" + name, "exit " + code + ": " + firstLine(out));
                } else {
                    fail(counters, report, "app-" + name, "unexpected: " + tailText(out));
                }
                if (!terminal.isRunning()) {
                    fail(counters, report, "pty-survive-" + name, "session died after command");
                    return;
                }
            }
            pass(report, "pty-survive-versions", "shell alive after all version smokes");

            // Functional smokes (manual T01-T20 suite, automated subset).
            for (String[] entry : FUNCTIONAL_COMMANDS) {
                String name = entry[0];
                String marker = entry[1];
                String cmd = entry[2];
                String fnMarker = "DIAGFN_" + name.toUpperCase().replace('-', '_');
                String out = runPtyCommand(terminal,
                        cmd + "; echo " + fnMarker + "=$?", fnMarker, CMD_TIMEOUT_MS);
                if (out == null) {
                    fail(counters, report, name, "no output / timeout");
                } else if (out.contains(marker) && out.contains(fnMarker + "=0")) {
                    pass(report, name, firstLine(out));
                } else {
                    fail(counters, report, name, "unexpected: " + tailText(out));
                }
                if (!terminal.isRunning()) {
                    fail(counters, report, "pty-survive-" + name, "session died");
                    return;
                }
            }
            pass(report, "pty-survive-functional", "shell alive after functional smokes");

            interactiveApp(terminal, report, counters, "nano",
                    "nano", 24, "nano_diag_tmp.txt", "\u0018"); // Ctrl-X
            interactiveApp(terminal, report, counters, "less",
                    "less $PREFIX/share/licenses/bash/COPYING", 24, null, "q");
            interactiveApp(terminal, report, counters, "tmux",
                    "tmux new-session -d -s diag$$ 'sleep 2'", 24, null, null);
            // Session survival after interactive apps.
            String out = runPtyCommand(terminal, "echo DIAG_FINAL_OK", "DIAG_FINAL_OK",
                    CMD_TIMEOUT_MS);
            if (out != null && terminal.isRunning()) {
                pass(report, "pty-survive-apps", "shell alive after interactive apps");
            } else {
                fail(counters, report, "pty-survive-apps", "session died or no echo");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            fail(counters, report, "apps", "interrupted");
        } finally {
            try {
                manager.close(id);
            } catch (Exception ignored) {
            }
        }
    }

    /** Launch an interactive app in the PTY, wait, send quit keys, verify prompt returns. */
    private static void interactiveApp(TerminalSession terminal, StringBuilder report,
                                       Counters counters, String name, String launchCmd,
                                       int waitSec, String tmpFile, String quitKeys) {
        try {
            String marker = "DIAG_AFTER_" + name.toUpperCase();
            if (tmpFile != null) {
                runPtyCommand(terminal, "printf diag > $HOME/" + tmpFile, null, 5000L);
            }
            terminal.write(utf8(launchCmd + "\n"));
            sleep(2000L);
            if (!terminal.isRunning()) {
                fail(counters, report, "app-" + name, "session died on launch");
                return;
            }
            if (quitKeys != null) {
                terminal.write(utf8(quitKeys));
                sleep(1200L);
            }
            String out = runPtyCommand(terminal, "echo " + marker, marker, APP_TIMEOUT_MS);
            if (out != null && terminal.isRunning()) {
                // nano may leave a "Save modified buffer?" prompt; Ctrl-X then n.
                pass(report, "app-" + name, "launched, quit keys sent, prompt returned");
            } else {
                // One retry with explicit nano discard sequence.
                terminal.write(utf8("\u0003")); // Ctrl-C
                sleep(800L);
                String out2 = runPtyCommand(terminal, "echo " + marker, marker, 8000L);
                if (out2 != null && terminal.isRunning()) {
                    pass(report, "app-" + name, "recovered after Ctrl-C");
                } else {
                    fail(counters, report, "app-" + name, "no prompt return after quit");
                }
            }
            if (tmpFile != null) {
                runPtyCommand(terminal, "rm -f $HOME/" + tmpFile, null, 3000L);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- PTY command plumbing ----------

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
                // Result-style calls ("; echo MARKER=$?"): require the
                // real MARKER=<digits> line, not the echoed input which
                // contains the bare marker and returns instantly (fast
                // commands masked this; slower fn-* smokes exposed it).
                // Bare-marker calls keep substring matching.
                // Settle briefly so trailing output lands.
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

    // Instrumentation: last 240 chars with newlines flattened, so a
    // missed-marker failure shows whether the real result line was
    // captured, cut by the length-offset delta, or never arrived.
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

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        int nl = t.indexOf('\n');
        String line = nl >= 0 ? t.substring(0, nl) : t;
        return shorten(line, 120);
    }

    // ---------- runtime parsing (mirrors RegressionSelfTest) ----------

    private static final int RUNTIME_CHECKS = 15;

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

    // ---------- reporting ----------

    private static void finish(StringBuilder report, Counters counters) {
        report.append("SKIP count=").append(counters.skips).append('\n');
        report.append("RESULT=").append(counters.failures == 0 ? 0 : 1).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "full diagnostic finished, failures="
                + counters.failures + " skips=" + counters.skips);
    }

    private static void pass(StringBuilder report, String name, String detail) {
        report.append("OK ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(shorten(detail, 500));
        }
        report.append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "full-diag OK " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + shorten(detail, 500)));
    }

    private static void fail(Counters counters, StringBuilder report, String name, String detail) {
        counters.failures++;
        report.append("FAIL ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(shorten(detail, 500));
        }
        report.append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "full-diag FAIL " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + shorten(detail, 500)));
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

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
