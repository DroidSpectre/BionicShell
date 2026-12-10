package com.bionic.shell;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import java.util.Locale;

public final class DeviceStats {
    private DeviceStats() {
    }

    public static String battery(Context context) {
        if (context == null) {
            return "battery=unknown";
        }
        BatteryInfo info = readBattery(context);
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        StringBuilder result = new StringBuilder();
        result.append("battery=");
        if (info.level >= 0) {
            result.append(info.level).append('%');
        } else {
            result.append("unknown");
        }
        result.append(" charging=").append(chargingLabel(info));
        if (info.temperature >= 0) {
            result.append(" temp=").append(String.format(Locale.US, "%.1fC",
                    info.temperature / 10.0));
        } else {
            result.append(" temp=unknown");
        }
        result.append(" saver=").append(power != null && power.isPowerSaveMode() ? "on" : "off");
        result.append(" thermal=").append(thermalLabel(power));
        return result.toString();
    }

    public static String memory(Context context) {
        if (context == null) {
            return "memory=unknown";
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(
                Context.ACTIVITY_SERVICE);
        if (manager == null) {
            return "memory=unknown";
        }
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        MemInfo swap = MemInfo.read();
        StringBuilder result = new StringBuilder();
        result.append("memory=avail=").append(formatBytes(info.availMem));
        result.append(" total=").append(formatBytes(info.totalMem));
        result.append(" low=").append(info.lowMemory);
        if (swap.swapTotalBytes > 0) {
            long used = swap.swapTotalBytes - swap.swapFreeBytes;
            result.append(" swap=").append(formatBytes(used)).append('/')
                    .append(formatBytes(swap.swapTotalBytes));
        } else {
            result.append(" swap=unknown");
        }
        return result.toString();
    }

    public static void log(Context context, int channel, String label) {
        String prefix = label == null || label.length() == 0 ? "" : label + " ";
        AppLog.appendLine(channel, prefix + battery(context));
        AppLog.appendLine(channel, prefix + memory(context));
    }

    private static BatteryInfo readBattery(Context context) {
        BatteryInfo info = new BatteryInfo();
        BatteryManager manager = (BatteryManager) context.getSystemService(
                Context.BATTERY_SERVICE);
        if (manager != null) {
            info.level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        }
        Intent intent = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) {
            return info;
        }
        info.status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        info.plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        info.temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        if (info.level < 0) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                info.level = level * 100 / scale;
            }
        }
        return info;
    }

    private static String chargingLabel(BatteryInfo info) {
        if (info.status == BatteryManager.BATTERY_STATUS_FULL) {
            return "full";
        }
        if (info.status != BatteryManager.BATTERY_STATUS_CHARGING
                && info.status != BatteryManager.BATTERY_STATUS_DISCHARGING
                && info.status != BatteryManager.BATTERY_STATUS_NOT_CHARGING) {
            if (info.plugged == 0) {
                return "no";
            }
        }
        if (info.plugged == BatteryManager.BATTERY_PLUGGED_AC) {
            return "ac";
        }
        if (info.plugged == BatteryManager.BATTERY_PLUGGED_USB) {
            return "usb";
        }
        if (info.plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS) {
            return "wireless";
        }
        if (info.plugged == BatteryManager.BATTERY_PLUGGED_DOCK) {
            return "dock";
        }
        return info.status == BatteryManager.BATTERY_STATUS_CHARGING ? "yes" : "no";
    }

    private static String thermalLabel(PowerManager power) {
        if (power == null || Build.VERSION.SDK_INT < 29) {
            return "unknown";
        }
        switch (power.getCurrentThermalStatus()) {
            case PowerManager.THERMAL_STATUS_NONE:
                return "none";
            case PowerManager.THERMAL_STATUS_LIGHT:
                return "light";
            case PowerManager.THERMAL_STATUS_MODERATE:
                return "moderate";
            case PowerManager.THERMAL_STATUS_SEVERE:
                return "severe";
            case PowerManager.THERMAL_STATUS_CRITICAL:
                return "critical";
            case PowerManager.THERMAL_STATUS_EMERGENCY:
                return "emergency";
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                return "shutdown";
            default:
                return "unknown";
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0) {
            return "0";
        }
        double gib = bytes / 1073741824.0;
        if (gib >= 1.0) {
            return String.format(Locale.US, "%.1fGB", gib);
        }
        return String.format(Locale.US, "%.0fMB", bytes / 1048576.0);
    }

    private static final class BatteryInfo {
        int level = -1;
        int status = -1;
        int plugged;
        int temperature = -1;
    }
}
