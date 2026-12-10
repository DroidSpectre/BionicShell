package com.bionic.shell;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class MemInfoTest {

    @Test
    public void parsesSwapTotals() {
        MemInfo info = MemInfo.fromText(
                "MemTotal:        3532900 kB\n"
                        + "MemFree:          125524 kB\n"
                        + "SwapCached:       140848 kB\n"
                        + "SwapTotal:       8388604 kB\n"
                        + "SwapFree:        6243140 kB\n");
        assertEquals(8388604L * 1024L, info.swapTotalBytes);
        assertEquals(6243140L * 1024L, info.swapFreeBytes);
    }

    @Test
    public void handlesMissingOrMalformedValues() {
        MemInfo info = MemInfo.fromText("MemTotal: 100 kB\nSwapTotal: nope\n");
        assertEquals(0, info.swapTotalBytes);
        assertEquals(0, info.swapFreeBytes);
        assertEquals(0, MemInfo.fromText(null).swapTotalBytes);
    }
}
