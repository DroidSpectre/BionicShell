package com.bionic.shell;

public final class RamFit {
    public static final int FITS = 0;
    public static final int TIGHT = 1;
    public static final int OVER = 2;

    private static final long MEGABYTE = 1024L * 1024L;

    private RamFit() {
    }

    public static long estimateBytes(long fileBytes, int contextSize) {
        if (fileBytes < 0) {
            fileBytes = 0;
        }
        if (contextSize < 1024) {
            contextSize = 1024;
        }
        return fileBytes + fileBytes / 4 + 64L * MEGABYTE * (contextSize / 1024);
    }

    public static int classify(long estimateBytes, long totalMemoryBytes) {
        if (totalMemoryBytes <= 0 || estimateBytes <= 0) {
            return FITS;
        }
        if (estimateBytes * 2 < totalMemoryBytes) {
            return FITS;
        }
        if (estimateBytes * 4 < totalMemoryBytes * 3) {
            return TIGHT;
        }
        return OVER;
    }

    public static int classifyAvailable(long estimateBytes, long availableBytes) {
        if (availableBytes <= 0 || estimateBytes <= 0) {
            return FITS;
        }
        if (estimateBytes * 10 <= availableBytes * 6) {
            return FITS;
        }
        if (estimateBytes * 10 <= availableBytes * 11) {
            return TIGHT;
        }
        return OVER;
    }

    public static int classifyForDevice(long estimateBytes, long availableBytes,
                                        long totalBytes) {
        int fit = classifyAvailable(estimateBytes, availableBytes);
        if (fit == OVER && totalBytes > 0 && estimateBytes > 0
                && estimateBytes * 2 < totalBytes) {
            return TIGHT;
        }
        return fit;
    }

    public static int suggestContext(long fileBytes, long availableBytes, int[] contexts) {
        if (contexts == null || contexts.length == 0) {
            return 1024;
        }
        int best = contexts[0];
        for (int i = 0; i < contexts.length; i++) {
            int context = contexts[i];
            if (classifyAvailable(estimateBytes(fileBytes, context), availableBytes) != OVER) {
                best = context;
            }
        }
        return best;
    }

    public static int suggestThreads(long totalMemoryBytes) {
        if (totalMemoryBytes <= 0) {
            return 2;
        }
        long gib = totalMemoryBytes / (1024L * 1024L * 1024L);
        if (gib <= 4) {
            return 2;
        }
        if (gib <= 6) {
            return 4;
        }
        return 6;
    }

    public static String label(int fitClass) {
        if (fitClass == TIGHT) {
            return "may be tight";
        }
        if (fitClass == OVER) {
            return "too large for this device";
        }
        return "fits";
    }
}
