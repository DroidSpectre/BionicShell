package com.bionic.shell;

public final class PermissionMatrix {
    public static final int KIND_NOTIFICATIONS = 1;
    public static final int KIND_ALL_FILES = 2;
    public static final int KIND_BATTERY = 3;
    public static final int KIND_LEGACY_STORAGE = 4;

    public static final int STATE_GRANTED = 1;
    public static final int STATE_DENIED = 2;
    public static final int STATE_UNAVAILABLE = 3;

    public static final int MIN_NOTIFICATION_SDK = 33;
    public static final int MIN_ALL_FILES_SDK = 30;
    public static final int MIN_BATTERY_SDK = 23;
    public static final int MIN_LEGACY_STORAGE_SDK = 23;
    public static final int MAX_LEGACY_STORAGE_SDK = 29;

    private static final int NO_MAX_SDK = Integer.MAX_VALUE;

    public static final class Entry {
        private final int mKind;
        private final String mLabel;
        private final String mSummary;
        private final int mMinSdk;
        private final int mMaxSdk;

        Entry(int kind, String label, String summary, int minSdk, int maxSdk) {
            mKind = kind;
            mLabel = label;
            mSummary = summary;
            mMinSdk = minSdk;
            mMaxSdk = maxSdk;
        }

        public int getKind() {
            return mKind;
        }

        public String getLabel() {
            return mLabel;
        }

        public String getSummary() {
            return mSummary;
        }

        public int getMinSdk() {
            return mMinSdk;
        }

        public int getMaxSdk() {
            return mMaxSdk;
        }
    }

    private static final Entry[] ENTRIES = new Entry[] {
            new Entry(KIND_NOTIFICATIONS, "Notifications",
                    "Lets the shell and server show their status notifications.",
                    MIN_NOTIFICATION_SDK, NO_MAX_SDK),
            new Entry(KIND_ALL_FILES, "All files access",
                    "Lets the shell read and write shared storage such as /sdcard.",
                    MIN_ALL_FILES_SDK, NO_MAX_SDK),
            new Entry(KIND_LEGACY_STORAGE, "Storage access",
                    "Lets the shell read and write shared storage such as /sdcard.",
                    MIN_LEGACY_STORAGE_SDK, MAX_LEGACY_STORAGE_SDK),
            new Entry(KIND_BATTERY, "Battery optimization",
                    "Keep long-running shell and server jobs alive in the background.",
                    MIN_BATTERY_SDK, NO_MAX_SDK)
    };

    private PermissionMatrix() {
    }

    public static Entry[] entriesFor(int sdkInt) {
        int count = 0;
        for (int i = 0; i < ENTRIES.length; i++) {
            if (applies(ENTRIES[i], sdkInt)) {
                count++;
            }
        }
        Entry[] result = new Entry[count];
        int index = 0;
        for (int i = 0; i < ENTRIES.length; i++) {
            if (applies(ENTRIES[i], sdkInt)) {
                result[index] = ENTRIES[i];
                index++;
            }
        }
        return result;
    }

    public static boolean supportsNotificationPermission(int sdkInt) {
        return sdkInt >= MIN_NOTIFICATION_SDK;
    }

    public static boolean supportsAllFiles(int sdkInt) {
        return sdkInt >= MIN_ALL_FILES_SDK;
    }

    public static boolean supportsLegacyStorage(int sdkInt) {
        return sdkInt >= MIN_LEGACY_STORAGE_SDK && sdkInt <= MAX_LEGACY_STORAGE_SDK;
    }

    public static int state(int kind, int sdkInt, boolean notificationGranted,
                            boolean allFilesGranted, boolean legacyStorageGranted,
                            boolean batteryExempt) {
        if (kind == KIND_NOTIFICATIONS) {
            if (!supportsNotificationPermission(sdkInt)) {
                return STATE_GRANTED;
            }
            return notificationGranted ? STATE_GRANTED : STATE_DENIED;
        }
        if (kind == KIND_ALL_FILES) {
            if (!supportsAllFiles(sdkInt)) {
                return STATE_UNAVAILABLE;
            }
            return allFilesGranted ? STATE_GRANTED : STATE_DENIED;
        }
        if (kind == KIND_LEGACY_STORAGE) {
            if (!supportsLegacyStorage(sdkInt)) {
                return STATE_UNAVAILABLE;
            }
            return legacyStorageGranted ? STATE_GRANTED : STATE_DENIED;
        }
        if (kind == KIND_BATTERY) {
            if (sdkInt < MIN_BATTERY_SDK) {
                return STATE_UNAVAILABLE;
            }
            return batteryExempt ? STATE_GRANTED : STATE_DENIED;
        }
        return STATE_UNAVAILABLE;
    }

    public static String stateLabel(int state) {
        if (state == STATE_GRANTED) {
            return "Granted";
        }
        if (state == STATE_DENIED) {
            return "Not granted";
        }
        return "Unavailable";
    }

    private static boolean applies(Entry entry, int sdkInt) {
        return sdkInt >= entry.getMinSdk() && sdkInt <= entry.getMaxSdk();
    }
}
