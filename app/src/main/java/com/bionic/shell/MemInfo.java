package com.bionic.shell;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

public final class MemInfo {
    public final long swapTotalBytes;
    public final long swapFreeBytes;

    private MemInfo(long swapTotalBytes, long swapFreeBytes) {
        this.swapTotalBytes = Math.max(0, swapTotalBytes);
        this.swapFreeBytes = Math.max(0, swapFreeBytes);
    }

    public static MemInfo read() {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader("/proc/meminfo"));
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }
            return fromText(text.toString());
        } catch (IOException exception) {
            return new MemInfo(0, 0);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    static MemInfo fromText(String text) {
        long swapTotal = 0;
        long swapFree = 0;
        if (text != null) {
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.startsWith("SwapTotal:")) {
                    swapTotal = parseKilobytes(line);
                } else if (line.startsWith("SwapFree:")) {
                    swapFree = parseKilobytes(line);
                }
            }
        }
        return new MemInfo(swapTotal, swapFree);
    }

    private static long parseKilobytes(String line) {
        int colon = line.indexOf(':');
        if (colon < 0) {
            return 0;
        }
        String value = line.substring(colon + 1).trim();
        int space = value.indexOf(' ');
        if (space >= 0) {
            value = value.substring(0, space);
        }
        try {
            return Long.parseLong(value) * 1024L;
        } catch (NumberFormatException exception) {
            return 0;
        }
    }
}
