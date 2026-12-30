package com.bionic.shell;

import android.content.Context;
import android.content.pm.PackageInfo;

/**
 * Shared PTY command plumbing for diagnostic suites (FullDiagnostic,
 * Verify40, DiagnosticLevels). Extracted verbatim from
 * FullDiagnostic (0.13.0) so every suite shares ONE marker/delta
 * implementation; fixes land here once.
 */
public final class PtyChecks {
    private PtyChecks() {
    }

    public static String runPtyCommand(TerminalSession terminal, String cmd,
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

    public static byte[] utf8(String text) {
        try {
            return text.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException exception) {
            return text.getBytes();
        }
    }

    public static String snapshot(TerminalSession terminal) {
        synchronized (terminal.getBufferLock()) {
            return terminal.getBuffer().copyAll();
        }
    }

    public static String parseMarkerCode(String out, String marker) {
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

    public static String tailText(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (t.length() > 240) {
            t = t.substring(t.length() - 240);
        }
        return shorten(t, 240);
    }

    public static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        int nl = t.indexOf('\n');
        String line = nl >= 0 ? t.substring(0, nl) : t;
        return shorten(line, 120);
    }

    // ---------- runtime parsing (mirrors RegressionSelfTest) ----------

    public static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').trim();
        if (value.length() <= max) {
            return value;
        }
        return value.substring(0, max) + "...";
    }

    public static String version(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception exception) {
            return "unknown";
        }
    }

    public static String timestamp() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
    }

    public static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
