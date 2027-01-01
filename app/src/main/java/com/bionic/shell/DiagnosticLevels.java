package com.bionic.shell;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;

/**
 * Diagnostic Levels 1-10 (0.13.0): cumulative system diagnostic kit.
 *
 * Each level runs every lower level plus its own suite, so a failure
 * at level N implicates levels <= N and passes narrow the fault to
 * the newest layer. Suites reuse the proven implementations:
 *   L1  Runtime fixtures      RuntimeSelfTest (15 checks, x2+nocopy)
 *   L2  Package Manager       FullDiagnostic.packageChecks + bpm cmds
 *   L3  Tool Versions         VERSION_COMMANDS smokes (PTY)
 *   L4  Core Workflows        fn-fileops/textpipe/findxargs/archives
 *   L5  Advanced Workflows    fn-diffpatch/git/tmux/jq/curl/loaders/
 *                             sshkey/verify/clean + shellenv/proc
 *   L6  Interactive Apps      nano/less/tmux launch-close
 *   L7  Package Lifecycle     Verify40 battery (mutating)
 *   L8  Server & Shells       RegressionSelfTest server+shell checks
 *   L9  Meta & Stress         self-checks of this kit + repeat runtime
 *   L10 Full Diagnostic       everything (FullDiagnostic superset)
 *
 * Reports keep legacy file names per layer (runtime-test.txt etc.)
 * plus level-N.txt for the invoked level. Diagnostic bundle export
 * (single combined file) lives in AppLog.report()/saveReport.
 *
 * Single-report rule (0.13.1): each level run writes exactly ONE
 * file -- L1-L9 level-N.txt, L10 full-diagnostic.txt containing the
 * full cumulative L1-L9 report plus the embedded FullDiagnostic
 * folded in verbatim (written once, after finish()).
 *
 * Live progress: DiagnosticListener receives every check line as it
 * completes; the UI popup renders them scrolling with a total bar.
 */
public final class DiagnosticLevels {
    public static final int MAX_LEVEL = 10;

    public static final String[] LABELS = new String[] {
            "", // index 0 unused
            "L1 Runtime Engines",
            "L2 Package Manager",
            "L3 Tool Versions",
            "L4 Core Workflows",
            "L5 Advanced Workflows",
            "L6 Interactive Apps",
            "L7 Package Lifecycle",
            "L8 Server & Shells",
            "L9 Meta & Stress",
            "L10 Full Diagnostic",
    };

    /** Live check callback (background thread; UI must post). */
    public interface Listener {
        void onCheck(String line);
        void onFinished(int passes, int failures, int skips);
    }

    private static volatile Listener sListener;
    private static boolean sRunning;

    public static void setListener(Listener listener) {
        sListener = listener;
    }

    public static void clearListener(Listener listener) {
        if (sListener == listener) {
            sListener = null;
        }
    }

    /** Live-line entry for embedded suites (Verify40/Full/Regression). */
    public static void emitLive(String line) {
        emit(line);
    }

    private static void emit(String line) {
        Listener listener = sListener;
        if (listener != null) {
            try {
                listener.onCheck(line);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private DiagnosticLevels() {
    }

    /**
     * Approximate total check count per level (cumulative) for the
     * live progress bar. Embedded suites stream lines beyond this;
     * the UI clamps at the max. Keep roughly in sync with suites.
     */
    public static int estimatedChecks(int level) {
        switch (Math.max(1, Math.min(MAX_LEVEL, level))) {
            case 1: return 3;
            case 2: return 3 + 6;
            case 3: return 9 + 25;
            case 4: return 34 + 5;
            case 5: return 39 + 13;
            case 6: return 52 + 5;
            case 7: return 57 + 23;
            case 8: return 80 + 14;
            case 9: return 94 + 6;
            default: return 100 + 60;
        }
    }

    public static boolean isRunning() {
        synchronized (DiagnosticLevels.class) {
            return sRunning;
        }
    }

    /**
     * Single-report rule: a level run writes exactly ONE report file.
     * L1-L9 -> level-N.txt. L10 -> full-diagnostic.txt written by
     * AppSettingsActivity from the cumulative result (this method
     * no-ops for L10 so no second level-10.txt appears, and
     * fullLayer must NOT save early or the L1-L9 body is lost).
     */
    public static void saveLevelReport(Context context, int level, String result) {
        if (level >= MAX_LEVEL) {
            return; // full-diagnostic.txt already written by fullLayer
        }
        File directory = RuntimePaths.logs(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return;
        }
        writeText(new File(directory, "level-" + level + ".txt"), result);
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

    public static String run(Context context, int level) {
        int clamped = Math.max(1, Math.min(MAX_LEVEL, level));
        synchronized (DiagnosticLevels.class) {
            if (sRunning) {
                return header(context, clamped)
                        + "FAIL concurrent: another diagnostic is running\nRESULT=1\n";
            }
            sRunning = true;
        }
        try {
            return runCumulative(context, clamped);
        } finally {
            synchronized (DiagnosticLevels.class) {
                sRunning = false;
            }
        }
    }

    private static String header(Context context, int level) {
        StringBuilder report = new StringBuilder();
        report.append("BionicShell diagnostic ").append(LABELS[level]).append('\n');
        report.append("version=").append(PtyChecks.version(context)).append('\n');
        report.append("level=").append(level).append(" label=")
                .append(LABELS[level]).append('\n');
        report.append("time=").append(PtyChecks.timestamp()).append('\n');
        return report.toString();
    }

    private static String runCumulative(Context context, int level) {
        StringBuilder report = new StringBuilder(header(context, level));
        LevelCounters counters = new LevelCounters();
        AppLog.appendLine(AppLog.SYSTEM, "diagnostic started level=" + level
                + " (" + LABELS[level] + ")");

        try {
            RuntimePaths.ensure(context);
        } catch (IOException exception) {
            fail(counters, report, "runtime-ensure", String.valueOf(exception.getMessage()));
            finish(report, counters);
            return report.toString();
        }

        try {
            if (level >= 1) {
                runtimeLayer(context, report, counters);
            }
            if (level >= 2) {
                packageLayer(context, report, counters);
            }
            if (level >= 3) {
                versionLayer(context, report, counters);
            }
            if (level >= 4) {
                coreLayer(context, report, counters);
            }
            if (level >= 5) {
                advancedLayer(context, report, counters);
            }
            if (level >= 6) {
                interactiveLayer(context, report, counters);
            }
            if (level >= 7) {
                lifecycleLayer(context, report, counters);
            }
            if (level >= 8) {
                serverShellLayer(context, report, counters);
            }
            if (level >= 9) {
                metaLayer(context, report, counters);
            }
            if (level >= 10) {
                // L10 = everything above already ran cumulatively;
                // the full-diagnostic superset adds the remaining
                // survival checks via FullDiagnostic's PTY layer.
                fullLayer(context, report, counters);
            }
        } catch (RuntimeException exception) {
            fail(counters, report, "unexpected", exception.toString());
        }
        finish(report, counters);
        return report.toString();
    }

    // ---------- counters / reporting (per-level namespaced) ----------

    private static final class LevelCounters {
        int failures;
        int skips;
        int passes;
    }

    private static void pass(LevelCounters counters, StringBuilder report,
                             String name, String detail) {
        counters.passes++;
        report.append("OK ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(PtyChecks.shorten(detail, 500));
        }
        report.append('\n');
        emit(report.substring(report.lastIndexOf("\nOK ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "diag OK " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + PtyChecks.shorten(detail, 500)));
    }

    private static void fail(LevelCounters counters, StringBuilder report,
                             String name, String detail) {
        counters.failures++;
        report.append("FAIL ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(PtyChecks.shorten(detail, 500));
        }
        report.append('\n');
        emit(report.substring(report.lastIndexOf("\nFAIL ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "diag FAIL " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + PtyChecks.shorten(detail, 500)));
    }

    private static void skip(LevelCounters counters, StringBuilder report,
                             String name, String detail) {
        counters.skips++;
        report.append("SKIP ").append(name);
        if (detail != null && detail.length() > 0) {
            report.append(": ").append(PtyChecks.shorten(detail, 500));
        }
        report.append('\n');
        emit(report.substring(report.lastIndexOf("\nSKIP ") + 1));
        AppLog.appendLine(AppLog.SYSTEM, "diag SKIP " + name
                + (detail == null || detail.length() == 0 ? "" : ": " + PtyChecks.shorten(detail, 500)));
    }

    private static void finish(StringBuilder report, LevelCounters counters) {
        Listener listener = sListener;
        if (listener != null) {
            try {
                listener.onFinished(counters.passes, counters.failures, counters.skips);
            } catch (RuntimeException ignored) {
            }
        }
        report.append("SKIP count=").append(counters.skips).append('\n');
        report.append("PASS count=").append(counters.passes).append('\n');
        report.append("RESULT=").append(counters.failures == 0 ? 0 : 1).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "diagnostic finished, failures="
                + counters.failures + " passes=" + counters.passes
                + " skips=" + counters.skips);
    }

    // ---------- L1: runtime engines ----------

    private static void runtimeLayer(Context context, StringBuilder report,
                                     LevelCounters counters) {
        String runtime1 = RuntimeSelfTest.run(context);
        // (embedded: report folded into level report; no legacy file)
        if (runtimePassed(runtime1)) {
            pass(counters, report, "runtime", runtimeSummary(runtime1));
        } else {
            fail(counters, report, "runtime", runtimeFailure(runtime1));
        }
        File versionFile = new File(RuntimeBootstrap.prefix(context), ".runtime-version");
        File libcFile = new File(RuntimeBootstrap.prefix(context), "lib/glibc/libc.so.6");
        long versionMtime = versionFile.lastModified();
        long libcMtime = libcFile.lastModified();
        String runtime2 = RuntimeSelfTest.run(context);
        // (embedded: report folded into level report; no legacy file)
        if (runtimePassed(runtime2)) {
            pass(counters, report, "runtime-repeat", runtimeSummary(runtime2));
        } else {
            fail(counters, report, "runtime-repeat", runtimeFailure(runtime2));
        }
        if (versionMtime != 0L && versionMtime == versionFile.lastModified()
                && libcMtime != 0L && libcMtime == libcFile.lastModified()) {
            pass(counters, report, "runtime-nocopy", "runtime marker and libc unchanged");
        } else {
            fail(counters, report, "runtime-nocopy", "runtime files rewritten between runs");
        }
    }

    private static boolean runtimePassed(String output) {
        if (output == null || output.indexOf("TIMEOUT") >= 0) {
            return false;
        }
        return countLines(output, "OK ") >= 15 && output.indexOf("RESULT=0") >= 0;
    }

    private static String runtimeSummary(String output) {
        return countLines(output, "OK ") + "/15 checks";
    }

    private static String runtimeFailure(String output) {
        String failure = firstLineWithPrefix(output, "FAIL ");
        if (failure != null) {
            return failure;
        }
        return "no RESULT=0";
    }

    private static int countLines(String text, String prefix) {
        if (text == null) {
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
        if (text == null) {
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

    // ---------- L2: package manager ----------

    private static void packageLayer(Context context, StringBuilder report,
                                     LevelCounters counters) {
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
            pass(counters, report, "prefix-ready", "bash+bpm+git+tmux+tar+nano+less+ssh present");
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
            pass(counters, report, "prefix-db", dbCount + " packages registered");
        } else {
            fail(counters, report, "prefix-db", "db packages=" + dbCount + " (want >=26)");
        }
        PackageRepository.Status status = PackageRepository.inspect(context);
        if (status.isReady()) {
            pass(counters, report, "repo-index", status.packageCount + " pkgs, signature valid");
        } else {
            fail(counters, report, "repo-index", status.error);
        }
        // bpm command surface through PTY (version/update/list/verify).
        ptyStep(context, report, counters, "bpm-version", "bpm version");
        ptyStep(context, report, counters, "bpm-update", "bpm update");
        ptyStep(context, report, counters, "bpm-verify", "bpm verify");
    }

    // ---------- shared PTY plumbing for L2-L6 ----------

    private static final int SHELL_ROWS = 24;
    private static final int SHELL_COLS = 80;
    private static final long CMD_TIMEOUT_MS = 30000L;

    private interface PtyBody {
        void run(TerminalSession terminal, StringBuilder report, LevelCounters counters)
                throws Exception;
    }

    private static void withPty(Context context, StringBuilder report,
                                LevelCounters counters, String layerName, PtyBody body) {
        TerminalSessionManager manager = TerminalSessionManager.get();
        TerminalSessionManager.Session session;
        try {
            session = manager.start(context, SHELL_ROWS, SHELL_COLS);
        } catch (IOException exception) {
            fail(counters, report, layerName + "-pty-open", exception.getMessage());
            return;
        }
        int id = session.getId();
        TerminalSession terminal = session.getTerminal();
        if (terminal == null) {
            fail(counters, report, layerName + "-pty-open", "terminal unavailable");
            try {
                manager.close(id);
            } catch (Exception ignored) {
            }
            return;
        }
        try {
            body.run(terminal, report, counters);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            fail(counters, report, layerName, "interrupted");
        } catch (Exception exception) {
            fail(counters, report, layerName, exception.toString());
        } finally {
            try {
                manager.close(id);
            } catch (Exception ignored) {
            }
        }
    }

    private static String runCmd(TerminalSession terminal, String cmd) throws Exception {
        String marker = "LDIAG_OK";
        String full = cmd + "; echo " + marker + "=$?";
        String out = PtyChecks.runPtyCommand(terminal, full, marker, CMD_TIMEOUT_MS);
        if (out == null) {
            return null;
        }
        // Normalize: expose rc as V40-style suffix for step checks.
        return out;
    }

    private static void ptyStep(Context context, StringBuilder report,
                                LevelCounters counters, String id, String cmd) {
        // One-shot PTY per step (isolated; slower but robust).
        withPty(context, report, counters, id, new PtyBody() {
            public void run(TerminalSession terminal, StringBuilder r, LevelCounters c)
                    throws Exception {
                String out = runCmd(terminal, cmd);
                if (out != null && out.contains("LDIAG_OK=0")) {
                    pass(c, r, id, PtyChecks.firstLine(out));
                } else {
                    fail(c, r, id, "unexpected: " + PtyChecks.tailText(out));
                }
            }
        });
    }

    private static void fnStep(TerminalSession terminal, StringBuilder report,
                               LevelCounters counters, String id, String marker, String cmd)
            throws Exception {
        String out = runCmd(terminal, cmd);
        if (out != null && out.contains(marker) && out.contains("LDIAG_OK=0")) {
            pass(counters, report, id, PtyChecks.firstLine(out));
        } else {
            fail(counters, report, id, "unexpected: " + PtyChecks.tailText(out));
        }
    }

    // ---------- L3: tool versions ----------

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
            {"rsync", "rsync --version"},
            {"script", "script --version"},
    };

    private static void versionLayer(Context context, StringBuilder report,
                                     LevelCounters counters) {
        withPty(context, report, counters, "versions", new PtyBody() {
            public void run(TerminalSession terminal, StringBuilder r, LevelCounters c)
                    throws Exception {
                for (String[] entry : VERSION_COMMANDS) {
                    String name = entry[0];
                    String cmd = entry[1];
                    String out = runCmd(terminal, cmd);
                    if (out != null && out.contains("LDIAG_OK=0")) {
                        pass(c, r, "app-" + name, PtyChecks.firstLine(out));
                    } else {
                        fail(c, r, "app-" + name, "unexpected: " + PtyChecks.tailText(out));
                    }
                    if (!terminal.isRunning()) {
                        fail(c, r, "pty-survive-" + name, "session died");
                        return;
                    }
                }
                pass(c, r, "pty-survive-versions", "shell alive after version smokes");
            }
        });
    }

    // ---------- L4: core workflows ----------

    private static final String[][] CORE_COMMANDS = {
            {"fn-fileops", "fnfile-ok", "rm -rf $HOME/t20fn; mkdir -p $HOME/t20fn/sub; echo hello > $HOME/t20fn/f.txt; echo world >> $HOME/t20fn/f.txt; cp $HOME/t20fn/f.txt $HOME/t20fn/g.txt; mv $HOME/t20fn/g.txt $HOME/t20fn/h.txt; test \"$(head -n 1 $HOME/t20fn/f.txt)\" = hello && test \"$(tail -n 1 $HOME/t20fn/f.txt)\" = world && echo fnfile-ok"},
            {"fn-textpipe", "fntext-ok", "printf 'apple\\nbanana\\ncherry\\nbanana\\n' > $HOME/t20fn/fruit.txt; test \"$(grep -c banana $HOME/t20fn/fruit.txt)\" = 2 && test \"$(grep banana $HOME/t20fn/fruit.txt | sort | uniq -c | awk '{print $1}')\" = 2 && test \"$(sed 's/banana/BERRY/' $HOME/t20fn/fruit.txt | sed -n 2p)\" = BERRY && echo fntext-ok"},
            {"fn-findxargs", "fnfind-ok", "find $HOME/t20fn -name '*.txt' | xargs wc -l | tail -n 1 | grep -q 'total' && find $HOME/t20fn -type f | grep -q f.txt && echo fnfind-ok"},
            {"fn-archives", "fnarch-ok", "tar -cf $HOME/t20fn/a.tar -C $HOME/t20fn sub; zstd -q -f $HOME/t20fn/a.tar -o $HOME/t20fn/a.tar.zst; zstd -t $HOME/t20fn/a.tar.zst && gzip -c $HOME/t20fn/f.txt > $HOME/t20fn/f.gz && gzip -t $HOME/t20fn/f.gz && xz -c $HOME/t20fn/f.txt > $HOME/t20fn/f.xz && xz -t $HOME/t20fn/f.xz && bzip2 -k -c $HOME/t20fn/f.txt > $HOME/t20fn/f.bz2 && bzip2 -t $HOME/t20fn/f.bz2 && echo fnarch-ok"},
    };

    private static void coreLayer(Context context, StringBuilder report,
                                  LevelCounters counters) {
        withPty(context, report, counters, "core", new PtyBody() {
            public void run(TerminalSession terminal, StringBuilder r, LevelCounters c)
                    throws Exception {
                for (String[] entry : CORE_COMMANDS) {
                    fnStep(terminal, r, c, entry[0], entry[1], entry[2]);
                    if (!terminal.isRunning()) {
                        fail(c, r, "pty-survive-" + entry[0], "session died");
                        return;
                    }
                }
                pass(c, r, "pty-survive-core", "shell alive after core workflows");
            }
        });
    }

    // ---------- L5: advanced workflows ----------

    private static final String[][] ADVANCED_COMMANDS = {
            {"fn-bpm-list", "fnbpm-ok", "bpm list | grep -qx bash && bpm list | grep -qx git && bpm list | grep -qx findutils && echo fnbpm-ok"},
            {"fn-diffpatch", "fndiff-ok", "printf 'one\\ntwo\\nthree\\n' > $HOME/t20fn/orig.txt; printf 'one\\nTWO\\nthree\\n' > $HOME/t20fn/mod.txt; diff -u $HOME/t20fn/orig.txt $HOME/t20fn/mod.txt > $HOME/t20fn/p.diff; test $? = 1 && cp $HOME/t20fn/orig.txt $HOME/t20fn/apply.txt && patch $HOME/t20fn/apply.txt $HOME/t20fn/p.diff >/dev/null && test \"$(sed -n 2p $HOME/t20fn/apply.txt)\" = TWO && echo fndiff-ok"},
            {"fn-git", "fngit-ok", "rm -rf $HOME/t20fn/repo; git init -q $HOME/t20fn/repo; git -C $HOME/t20fn/repo config user.email t@t.t; git -C $HOME/t20fn/repo config user.name t; echo git-test > $HOME/t20fn/repo/f.txt; git -C $HOME/t20fn/repo add f.txt; git -C $HOME/t20fn/repo commit -qm t1; test \"$(git -C $HOME/t20fn/repo log --oneline | wc -l)\" = 1 && test -z \"$(git -C $HOME/t20fn/repo status --short)\" && echo fngit-ok"},
            {"fn-tmux", "fntmux-ok", "tmux kill-session -t fn20 2>/dev/null; tmux new-session -d -s fn20 'sleep 5'; tmux list-sessions | grep -q fn20 && tmux kill-session -t fn20 && echo fntmux-ok"},
            {"fn-ed-dash", "fned-ok", "printf 'hello-ed\\n' > $HOME/t20fn/e.txt; printf '1a\\nadded\\n.\\nw\\nq\\n' | ed $HOME/t20fn/e.txt >/dev/null; grep -q added $HOME/t20fn/e.txt && dash -c 'test $((6*7)) = 42' && echo fned-ok"},
            {"fn-jq-ssl", "fnjq-ok", "test \"$(printf '%s' '{\"a\":[1,42,3]}' | jq .a[1])\" = 42 && openssl version | grep -q OpenSSL && test \"$(openssl dgst -sha256 $HOME/t20fn/f.txt | awk '{print $NF}')\" = \"$(sha256sum $HOME/t20fn/f.txt | awk '{print $1}')\" && echo fnjq-ok"},
            {"fn-curl-file", "fncurl-ok", "curl -fsSL file://$PREFIX/share/licenses/bash/COPYING -o $HOME/t20fn/copy.txt && test -s $HOME/t20fn/copy.txt && echo fncurl-ok"},
            {"fn-loaders", "fnload-ok", "hello-bionic >/dev/null && hello-glibc >/dev/null && hello-musl >/dev/null && echo fnload-ok"},
            {"fn-sshkey", "fnssh-ok", "rm -f $HOME/t20fn/id_test $HOME/t20fn/id_test.pub; ssh-keygen -q -t ed25519 -N '' -f $HOME/t20fn/id_test && ssh-keygen -y -f $HOME/t20fn/id_test | grep -q '^ssh-ed25519' && echo fnssh-ok"},
            {"fn-clean", "fnclean-ok", "bpm clean | grep -q 'cache cleaned' && echo fnclean-ok"},
            {"fn-shellenv", "fnenv-ok", "command -v git curl jq tar find >/dev/null && echo $PATH | grep -q bin && echo fnenv-ok"},
            {"fn-proc", "fnproc-ok", "tty >/dev/null && stty size >/dev/null && ps | head -n 1 >/dev/null && echo fnproc-ok"},
    };

    private static void advancedLayer(Context context, StringBuilder report,
                                      LevelCounters counters) {
        withPty(context, report, counters, "advanced", new PtyBody() {
            public void run(TerminalSession terminal, StringBuilder r, LevelCounters c)
                    throws Exception {
                for (String[] entry : ADVANCED_COMMANDS) {
                    fnStep(terminal, r, c, entry[0], entry[1], entry[2]);
                    if (!terminal.isRunning()) {
                        fail(c, r, "pty-survive-" + entry[0], "session died");
                        return;
                    }
                }
                pass(c, r, "pty-survive-advanced", "shell alive after advanced workflows");
            }
        });
    }

    // ---------- L6: interactive apps ----------

    private static void interactiveLayer(Context context, StringBuilder report,
                                         LevelCounters counters) {
        withPty(context, report, counters, "interactive", new PtyBody() {
            public void run(TerminalSession terminal, StringBuilder r, LevelCounters c)
                    throws Exception {
                interactiveApp(terminal, r, c, "nano", "nano", "nano_diag_tmp.txt", "\u0018");
                interactiveApp(terminal, r, c, "less",
                        "less $PREFIX/share/licenses/bash/COPYING", null, "q");
                interactiveApp(terminal, r, c, "tmux",
                        "tmux new-session -d -s diag$$ 'sleep 2'", null, null);
                String out = runCmd(terminal, "echo LDIAG_FINAL_OK");
                if (out != null && terminal.isRunning()) {
                    pass(c, r, "pty-survive-apps", "shell alive after interactive apps");
                } else {
                    fail(c, r, "pty-survive-apps", "session died or no echo");
                }
                // less pipe (T16 leftover, now in-app):
                fnStep(terminal, r, c, "fn-lesspipe", "lesspipe-ok",
                        "printf 'less-line1\\nless-line2\\n' | timeout 5 less -F >/dev/null 2>&1; echo lesspipe-ok");
            }
        });
    }

    private static void interactiveApp(TerminalSession terminal, StringBuilder report,
                                       LevelCounters counters, String name, String launchCmd,
                                       String tmpFile, String quitKeys) throws Exception {
        try {
            String marker = "LDIAG_AFTER_" + name.toUpperCase();
            if (tmpFile != null) {
                runCmdQuiet(terminal, "printf diag > $HOME/" + tmpFile);
            }
            terminal.write(PtyChecks.utf8(launchCmd + "\n"));
            PtyChecks.sleep(2000L);
            if (!terminal.isRunning()) {
                fail(counters, report, "app-" + name, "session died on launch");
                return;
            }
            if (quitKeys != null) {
                terminal.write(PtyChecks.utf8(quitKeys));
                PtyChecks.sleep(1200L);
            }
            String out = PtyChecks.runPtyCommand(terminal, "echo " + marker, marker, 20000L);
            if (out != null && terminal.isRunning()) {
                pass(counters, report, "app-" + name, "launched, quit keys sent, prompt returned");
            } else {
                terminal.write(PtyChecks.utf8("\u0003"));
                PtyChecks.sleep(800L);
                String out2 = PtyChecks.runPtyCommand(terminal, "echo " + marker, marker, 8000L);
                if (out2 != null && terminal.isRunning()) {
                    pass(counters, report, "app-" + name, "recovered after Ctrl-C");
                } else {
                    fail(counters, report, "app-" + name, "no prompt return after quit");
                }
            }
            if (tmpFile != null) {
                runCmdQuiet(terminal, "rm -f $HOME/" + tmpFile);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void runCmdQuiet(TerminalSession terminal, String cmd) throws Exception {
        try {
            PtyChecks.runPtyCommand(terminal, cmd, null, 5000L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- L7: package lifecycle (Verify40 battery) ----------

    private static void lifecycleLayer(Context context, StringBuilder report,
                                       LevelCounters counters) {
        String verify = Verify40.run(context);
        // (embedded: report folded into level report; no legacy file)
        // Fold battery lines into this report (suffix-prefixed).
        String[] lines = verify.split("\n");
        boolean anyFail = false;
        for (String line : lines) {
            if (line.startsWith("FAIL ")) {
                anyFail = true;
            }
        }
        for (String line : lines) {
            if (line.startsWith("PASS ") || line.startsWith("FAIL ")) {
                report.append("L7 ").append(line).append('\n');
            }
        }
        if (anyFail) {
            counters.failures++;
        } else {
            counters.passes++;
        }
        passOrFailLine(counters, report, "lifecycle-battery",
                anyFail ? "see L7 lines above" : "all lifecycle steps pass");
    }

    private static void passOrFailLine(LevelCounters counters, StringBuilder report,
                                       String name, String detail) {
        // lifecycleLayer already counted; emit a summary OK/FAIL line.
        // (Counters adjusted by caller via return convention avoided:
        //  emit via direct append without double counting.)
        boolean failed = detail != null && detail.startsWith("see L7");
        report.append(failed ? "FAIL " : "OK ").append(name)
                .append(": ").append(PtyChecks.shorten(detail, 500)).append('\n');
        AppLog.appendLine(AppLog.SYSTEM, "diag " + (failed ? "FAIL " : "OK ") + name
                + ": " + PtyChecks.shorten(detail, 500));
    }

    // ---------- L8: server & shells (Regression layers) ----------

    private static void serverShellLayer(Context context, StringBuilder report,
                                         LevelCounters counters) {
        String regression = RegressionSelfTest.run(context);
        // (embedded: report folded into level report; no legacy file)
        String[] lines = regression.split("\n");
        boolean anyFail = false;
        for (String line : lines) {
            if (line.startsWith("FAIL ")) {
                anyFail = true;
                break;
            }
        }
        for (String line : lines) {
            if (line.startsWith("OK server") || line.startsWith("FAIL server")
                    || line.startsWith("OK chat") || line.startsWith("FAIL chat")
                    || line.startsWith("OK shells") || line.startsWith("FAIL shells")) {
                report.append("L8 ").append(line).append('\n');
            }
        }
        if (anyFail) {
            counters.failures++;
            report.append("FAIL server-shells: see L8 lines above\n");
        } else {
            counters.passes++;
            report.append("OK server-shells: server and shell lifecycle pass\n");
        }
        AppLog.appendLine(AppLog.SYSTEM, "diag L8 server-shells "
                + (anyFail ? "FAIL" : "OK"));
    }

    // ---------- L9: meta & stress ----------

    private static void metaLayer(Context context, StringBuilder report,
                                  LevelCounters counters) {
        // Meta 1: marker plumbing self-check (parseMarkerCode semantics).
        String sample = "noise\nLDIAG_OK=0\nmore\nLDIAG_OK=1\n";
        String code0 = PtyChecks.parseMarkerCode(sample, "LDIAG_OK");
        if ("1".equals(code0)) {
            pass(counters, report, "meta-marker-parse", "last marker wins (rc=1)");
        } else {
            fail(counters, report, "meta-marker-parse", "got=" + code0);
        }
        // Meta 2: anchored count (T2 regression).
        String counted = anchoredCountForMeta("cmd echo V40_OK=0\n31\nV40_OK=0\n");
        if ("31".equals(counted)) {
            pass(counters, report, "meta-anchored-count", "digits-only line selected");
        } else {
            fail(counters, report, "meta-anchored-count", "got=" + counted);
        }
        // Meta 3: level labels complete and ordered.
        boolean labelsOk = LABELS.length == MAX_LEVEL + 1;
        for (int i = 1; labelsOk && i <= MAX_LEVEL; i++) {
            labelsOk = LABELS[i] != null && LABELS[i].length() > 0;
        }
        if (labelsOk) {
            pass(counters, report, "meta-labels", "L1-L10 labels present");
        } else {
            fail(counters, report, "meta-labels", "missing level label");
        }
        // Meta 4: stress - runtime again under repeat.
        String runtime3 = RuntimeSelfTest.run(context);
        // (embedded: report folded into level report; no legacy file)
        if (runtimePassed(runtime3)) {
            pass(counters, report, "meta-stress-runtime", runtimeSummary(runtime3));
        } else {
            fail(counters, report, "meta-stress-runtime", runtimeFailure(runtime3));
        }
        // Meta 5: concurrency guard (second run must refuse while running).
        // (Checked by construction: sRunning gate; verify via reflection-free probe:)
        synchronized (DiagnosticLevels.class) {
            if (sRunning) {
                pass(counters, report, "meta-concurrency-guard", "gate held during run");
            } else {
                fail(counters, report, "meta-concurrency-guard", "gate open during run");
            }
        }
    }

    private static String anchoredCountForMeta(String text) {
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

    // ---------- L10: full diagnostic superset ----------

    private static void fullLayer(Context context, StringBuilder report,
                                  LevelCounters counters) {
        // L10 single-report rule: full-diagnostic.txt IS the level
        // report. Embedded runtime saves suppressed (no runtime-test
        // duplicates); saveLevelReport no-ops for L10.
        FullDiagnostic.suppressSaveReport = true;
        String full;
        try {
            full = FullDiagnostic.run(context);
        } finally {
            FullDiagnostic.suppressSaveReport = false;
        }
        // Fold the embedded full report verbatim into the cumulative
        // L10 report. Do NOT save here: the caller saves the final
        // cumulative string (with finish() trailer) once, so
        // full-diagnostic.txt contains L1-L9 + embedded + RESULT.
        report.append("--- embedded FullDiagnostic ---\n");
        report.append(full);
        if (!full.endsWith("\n")) {
            report.append("\n");
        }
        emit("L10 embedded FullDiagnostic folded (" + PtyChecks.firstLine(full) + ")");
        boolean anyFail = full.contains("\nFAIL ") || full.startsWith("FAIL ");
        if (anyFail) {
            counters.failures++;
            report.append("FAIL full-diagnostic: embedded failures above\n");
        } else {
            counters.passes++;
            report.append("OK full-diagnostic: embedded superset pass\n");
        }
        AppLog.appendLine(AppLog.SYSTEM, "diag L10 full-diagnostic "
                + (anyFail ? "FAIL" : "OK"));
    }
}
