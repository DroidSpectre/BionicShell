package com.bionic.shell;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class RamFitTest {
    private static final long MIB = 1024L * 1024L;
    private static final long GIB = 1024L * MIB;

    @Test
    public void estimateGrowsWithContext() {
        assertEquals(1610612736L, RamFit.estimateBytes(1L * GIB, 4096));
        assertEquals(1409286144L, RamFit.estimateBytes(1L * GIB, 1024));
        assertEquals(1377828864L, RamFit.estimateBytes(1L * 1000L * MIB, 1024));
    }

    @Test
    public void tinyContextIsClamped() {
        assertEquals(RamFit.estimateBytes(1L * GIB, 1024), RamFit.estimateBytes(1L * GIB, 0));
    }

    @Test
    public void classifiesAgainstTotalMemory() {
        long total = 4L * GIB;
        assertEquals(RamFit.FITS, RamFit.classify(1L * GIB, total));
        assertEquals(RamFit.TIGHT, RamFit.classify((long) (2.5 * GIB), total));
        assertEquals(RamFit.OVER, RamFit.classify(3L * GIB, total));
        assertEquals(RamFit.FITS, RamFit.classify(0, total));
        assertEquals(RamFit.FITS, RamFit.classify(1L * GIB, 0));
    }

    @Test
    public void classifiesAgainstAvailableMemory() {
        long available = 1L * GIB;
        assertEquals(RamFit.FITS, RamFit.classifyAvailable(600L * MIB, available));
        assertEquals(RamFit.TIGHT, RamFit.classifyAvailable(800L * MIB, available));
        assertEquals(RamFit.OVER, RamFit.classifyAvailable(1200L * MIB, available));
        assertEquals(RamFit.FITS, RamFit.classifyAvailable(0, available));
        assertEquals(RamFit.FITS, RamFit.classifyAvailable(800L * MIB, 0));
    }

    @Test
    public void deviceFitDoesNotCallAHalfTotalModelTooLarge() {
        long total = 4L * GIB;
        assertEquals(RamFit.TIGHT, RamFit.classifyForDevice(1200L * MIB, 700L * MIB, total));
        assertEquals(RamFit.OVER, RamFit.classifyForDevice(3L * GIB, 700L * MIB, total));
        assertEquals(RamFit.FITS, RamFit.classifyForDevice(300L * MIB, 700L * MIB, total));
    }

    @Test
    public void suggestsLargestContextWithHeadroom() {
        int[] options = new int[] {1024, 2048, 4096, 8192};
        assertEquals(2048, RamFit.suggestContext(500L * MIB, 800L * MIB, options));
        assertEquals(1024, RamFit.suggestContext(2L * GIB, 500L * MIB, options));
    }

    @Test
    public void suggestsThreadsFromTotalMemory() {
        assertEquals(2, RamFit.suggestThreads(4L * GIB));
        assertEquals(4, RamFit.suggestThreads(6L * GIB));
        assertEquals(6, RamFit.suggestThreads(8L * GIB));
        assertEquals(2, RamFit.suggestThreads(0));
    }

    @Test
    public void labelsAreStable() {
        assertEquals("fits", RamFit.label(RamFit.FITS));
        assertEquals("may be tight", RamFit.label(RamFit.TIGHT));
        assertEquals("too large for this device", RamFit.label(RamFit.OVER));
    }
}
