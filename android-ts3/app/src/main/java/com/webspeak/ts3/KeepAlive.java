package com.webspeak.ts3;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * Entry points for the background connection service.
 *
 * <p>The room keeps its TS3 session in {@link Ts3App}, so the only thing a
 * background session needs from the platform is a process that is not killed or
 * frozen: a foreground service for the lifetime of the call, a partial wake lock
 * while the screen is off (the ts3j keepalive pings run on a thread that would
 * otherwise be suspended), and a Wi-Fi lock so the radio is not idle when the
 * screen goes dark. Everything here is behind one user-visible switch
 * ("keep the connection in the background"), so a user who wants the old
 * behaviour — the room only holds the link while it is on screen — can turn it
 * off and nothing is left running.
 */
public final class KeepAlive {
    /** SharedPreferences file used by the whole app. */
    static final String PREFS = "ts3";
    /** Stores the single switch; default on, because screen-off voice is the point. */
    static final String KEY_ENABLED = "backgroundKeepAlive";

    private KeepAlive() {
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
        if (enabled) start(context);
        else stop(context);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Starts (or re-arms) the foreground service. Safe to call repeatedly. */
    static void start(Context context) {
        if (!isEnabled(context)) return;
        Intent intent = new Intent(context, KeepAliveService.class)
                .setAction(KeepAliveService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getApplicationContext().startForegroundService(intent);
            } else {
                context.getApplicationContext().startService(intent);
            }
        } catch (Throwable ignored) {
            // A foreground-service start can be refused when the app is already
            // in the background (Android 12+); the room starts it from a
            // visible activity, so this only guards the rare race.
        }
    }

    /** Stops the service and drops its wake/Wi-Fi locks. */
    static void stop(Context context) {
        try {
            context.getApplicationContext().stopService(
                    new Intent(context, KeepAliveService.class));
        } catch (Throwable ignored) {
        }
    }

    /** True when the system is allowed to doze this app. */
    static boolean isBatteryOptimizationIgnored(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null
                && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    /**
     * Asks for an exemption from Doze. Without it the platform may stop waking
     * the app for its socket timeout and the session is torn down after a while;
     * the request is a system dialog, so it must come from an activity.
     */
    static void requestBatteryOptimizationExemption(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || isBatteryOptimizationIgnored(activity)) {
            return;
        }
        Intent intent = new Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + activity.getPackageName()));
        try {
            activity.startActivity(intent);
        } catch (Throwable ignored) {
            try {
                activity.startActivity(new Intent(
                        Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignoredAgain) {
            }
        }
    }
}
