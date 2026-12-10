package com.bionic.shell;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ServerSettingsTest {

    @Test
    public void threadCountIsOneOfTwoFourOrSix() {
        assertEquals(2, ServerSettings.normalizeThreads(1));
        assertEquals(2, ServerSettings.normalizeThreads(2));
        assertEquals(4, ServerSettings.normalizeThreads(3));
        assertEquals(4, ServerSettings.normalizeThreads(4));
        assertEquals(6, ServerSettings.normalizeThreads(5));
        assertEquals(6, ServerSettings.normalizeThreads(64));
    }
}
