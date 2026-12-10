package com.bionic.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PermissionMatrixTest {

    @Test
    public void entriesOnApi26UseLegacyStorageAndBattery() {
        PermissionMatrix.Entry[] entries = PermissionMatrix.entriesFor(26);
        assertEquals(2, entries.length);
        assertEquals(PermissionMatrix.KIND_LEGACY_STORAGE, entries[0].getKind());
        assertEquals(PermissionMatrix.KIND_BATTERY, entries[1].getKind());
    }

    @Test
    public void entriesOnApi29StillUseLegacyStorage() {
        PermissionMatrix.Entry[] entries = PermissionMatrix.entriesFor(29);
        assertEquals(2, entries.length);
        assertEquals(PermissionMatrix.KIND_LEGACY_STORAGE, entries[0].getKind());
    }

    @Test
    public void entriesOnApi30UseAllFilesInsteadOfLegacy() {
        PermissionMatrix.Entry[] entries = PermissionMatrix.entriesFor(30);
        assertEquals(2, entries.length);
        assertEquals(PermissionMatrix.KIND_ALL_FILES, entries[0].getKind());
        assertEquals(PermissionMatrix.KIND_BATTERY, entries[1].getKind());
    }

    @Test
    public void entriesOnApi33IncludeAllThreeInOrder() {
        PermissionMatrix.Entry[] entries = PermissionMatrix.entriesFor(33);
        assertEquals(3, entries.length);
        assertEquals(PermissionMatrix.KIND_NOTIFICATIONS, entries[0].getKind());
        assertEquals(PermissionMatrix.KIND_ALL_FILES, entries[1].getKind());
        assertEquals(PermissionMatrix.KIND_BATTERY, entries[2].getKind());
    }

    @Test
    public void supportFlagsRespectThresholds() {
        assertFalse(PermissionMatrix.supportsNotificationPermission(32));
        assertTrue(PermissionMatrix.supportsNotificationPermission(33));
        assertFalse(PermissionMatrix.supportsAllFiles(29));
        assertTrue(PermissionMatrix.supportsAllFiles(30));
        assertTrue(PermissionMatrix.supportsLegacyStorage(29));
        assertFalse(PermissionMatrix.supportsLegacyStorage(30));
    }

    @Test
    public void notificationStateIsGrantedWithoutRuntimePermission() {
        assertEquals(PermissionMatrix.STATE_GRANTED,
                PermissionMatrix.state(PermissionMatrix.KIND_NOTIFICATIONS, 32,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_DENIED,
                PermissionMatrix.state(PermissionMatrix.KIND_NOTIFICATIONS, 33,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_GRANTED,
                PermissionMatrix.state(PermissionMatrix.KIND_NOTIFICATIONS, 33,
                        true, false, false, false));
    }

    @Test
    public void allFilesStateIsUnavailableBeforeApi30() {
        assertEquals(PermissionMatrix.STATE_UNAVAILABLE,
                PermissionMatrix.state(PermissionMatrix.KIND_ALL_FILES, 29,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_DENIED,
                PermissionMatrix.state(PermissionMatrix.KIND_ALL_FILES, 30,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_GRANTED,
                PermissionMatrix.state(PermissionMatrix.KIND_ALL_FILES, 36,
                        false, true, false, false));
    }

    @Test
    public void legacyStorageStateOnlyAppliesThroughApi29() {
        assertEquals(PermissionMatrix.STATE_DENIED,
                PermissionMatrix.state(PermissionMatrix.KIND_LEGACY_STORAGE, 29,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_GRANTED,
                PermissionMatrix.state(PermissionMatrix.KIND_LEGACY_STORAGE, 29,
                        false, false, true, false));
        assertEquals(PermissionMatrix.STATE_UNAVAILABLE,
                PermissionMatrix.state(PermissionMatrix.KIND_LEGACY_STORAGE, 30,
                        false, true, false, false));
    }

    @Test
    public void batteryStateFollowsExemption() {
        assertEquals(PermissionMatrix.STATE_DENIED,
                PermissionMatrix.state(PermissionMatrix.KIND_BATTERY, 36,
                        false, false, false, false));
        assertEquals(PermissionMatrix.STATE_GRANTED,
                PermissionMatrix.state(PermissionMatrix.KIND_BATTERY, 36,
                        false, false, false, true));
    }

    @Test
    public void unknownKindIsUnavailable() {
        assertEquals(PermissionMatrix.STATE_UNAVAILABLE,
                PermissionMatrix.state(99, 36, true, true, true, true));
    }

    @Test
    public void stateLabelsAreStable() {
        assertEquals("Granted", PermissionMatrix.stateLabel(PermissionMatrix.STATE_GRANTED));
        assertEquals("Not granted", PermissionMatrix.stateLabel(PermissionMatrix.STATE_DENIED));
        assertEquals("Unavailable", PermissionMatrix.stateLabel(PermissionMatrix.STATE_UNAVAILABLE));
    }
}
