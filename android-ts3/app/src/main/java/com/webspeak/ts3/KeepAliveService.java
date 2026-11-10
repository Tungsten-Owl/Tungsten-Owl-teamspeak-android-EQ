package com.webspeak.ts3;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import com.webspeak.ts3.core.Ts3Session;

/**
 * Keeps the TeamSpeak session alive while the app is not on screen.
 *
 * <p>Why every part of this is needed on a modern phone:
 *
 * <ul>
 *   <li><b>Foreground service.</b> The session lives in {@link Ts3App}. Once the
 *       room is paused the process is a cached process, which Doze freezes and
 *       low-memory killers reap; an audio call that is silent for a minute is
 *       exactly what gets frozen first. A foreground service keeps the process
 *       at foreground priority for as long as the user is in a room, so the
 *       socket threads keep running.</li>
 *   <li><b>Partial wake lock.</b> ts3j keeps the link up with a UDP ping every
 *       second. Those pings are sent from a scheduled thread; when the device
 *       suspends, that thread stops and the server drops an apparently silent
 *       client after its timeout. The lock is held only while the screen is off
 *       (the screen on already keeps the CPU awake), and released again when the
 *       screen comes back.</li>
 *   <li><b>Wi-Fi lock.</b> Lets the Wi-Fi radio stay in a low-latency power save
 *       state instead of dropping into its idle mode, which is what makes the
 *       first second of screen-off audio stutter and can lose the NAT mapping.</li>
 *   <li><b>Battery-optimisation exemption.</b> Requested from the room, not
 *       here: Doze ignores wake locks for apps that are not whitelisted, so
 *       without it the lock above buys very little on a stock device.</li>
 * </ul>
 */
public final class KeepAliveService extends Service {
    public static final String ACTION_START = "com.webspeak.ts3.KEEPALIVE_START";
    public static final String ACTION_STOP = "com.webspeak.ts3.KEEPALIVE_STOP";
    public static final String ACTION_TOGGLE_MIC = "com.webspeak.ts3.KEEPALIVE_TOGGLE_MIC";

    /** Tag for {@code adb logcat -s Ts3KeepAlive} while checking screen-off behaviour. */
    static final String TAG = "Ts3KeepAlive";

    private static final String CHANNEL_ID = "ts3-connection";
    private static final int NOTIFICATION_ID = 4211;
    private static final long STATUS_POLL_MS = 5000L;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private BroadcastReceiver screenReceiver;
    private Handler handler;
    private Runnable statusPoll;
    private String lastStatus;
    private boolean foreground;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        createChannel();
        registerScreenReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            leaveRoom();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_MIC.equals(action)) {
            toggleMicrophone();
        }

        // A restart after the process was killed arrives with a null intent: only
        // resume when the app is still meant to be in a room.
        Ts3App app = Ts3App.get();
        if (app == null || app.session() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!KeepAlive.isEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Ts3Session.State state = app.session().getState();
        if (state == Ts3Session.State.DISCONNECTED || state == Ts3Session.State.ERROR) {
            stopSelf();
            return START_NOT_STICKY;
        }

        startForegroundCompat(buildNotification(statusText(state), microphoneOn()));
        acquireWifiLock();
        updateWakeLock();
        startStatusPoll();
        Log.i(TAG, "holding session: state=" + state + " mic=" + microphoneOn());
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "releasing session");
        stopStatusPoll();
        releaseWakeLock();
        releaseWifiLock();
        unregisterScreenReceiver();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------------------------------------------------------- session

    private void leaveRoom() {
        Ts3App app = Ts3App.get();
        if (app != null) {
            app.audio().stopMicrophone();
            app.audio().stopPlayback();
            try {
                app.session().disconnect();
            } catch (Throwable ignored) {
            }
        }
        stopSelf();
    }

    private void toggleMicrophone() {
        Ts3App app = Ts3App.get();
        if (app == null) return;
        AndroidAudioEngine audio = app.audio();
        if (audio.isMicrophoneRunning()) {
            audio.stopMicrophone();
            app.voice().setMicrophoneMuted(true);
        } else {
            app.voice().setMicrophoneMuted(false);
            if (!audio.startMicrophone(this)) {
                app.voice().setMicrophoneMuted(true);
            }
        }
        updateWakeLock();
        refreshNotification(statusText(currentState()), microphoneOn());
    }

    private boolean microphoneOn() {
        Ts3App app = Ts3App.get();
        return app != null && app.audio().isMicrophoneRunning();
    }

    private Ts3Session.State currentState() {
        Ts3App app = Ts3App.get();
        return app == null ? Ts3Session.State.DISCONNECTED : app.session().getState();
    }

    private String statusText(Ts3Session.State state) {
        switch (state) {
            case CONNECTED:
                return getString(R.string.keep_alive_status_connected);
            case CONNECTING:
                return getString(R.string.keep_alive_status_connecting);
            case RECONNECTING:
                return getString(R.string.keep_alive_status_reconnecting);
            case ERROR:
                return getString(R.string.keep_alive_status_error);
            default:
                return getString(R.string.keep_alive_status_disconnected);
        }
    }

    // -------------------------------------------------------------- wake locks

    private void updateWakeLock() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        boolean screenOff = power != null && !power.isInteractive();
        if (screenOff) acquireWakeLock();
        else releaseWakeLock();
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            if (power == null) return;
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ts3:connection");
            wakeLock.setReferenceCounted(false);
        }
        if (!wakeLock.isHeld()) {
            try {
                wakeLock.acquire();
                Log.i(TAG, "wake lock held (screen off)");
            } catch (Throwable ignored) {
            }
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
                Log.i(TAG, "wake lock released (screen on)");
            } catch (Throwable ignored) {
            }
        }
    }

    private void acquireWifiLock() {
        if (wifiLock != null && wifiLock.isHeld()) return;
        WifiManager manager = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
        if (manager == null) return;
        if (wifiLock == null) {
            int mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mode = WifiManager.WIFI_MODE_FULL_LOW_LATENCY;
            }
            try {
                wifiLock = manager.createWifiLock(mode, "ts3:connection");
            } catch (Throwable ignored) {
                wifiLock = null;
            }
            if (wifiLock == null) {
                try {
                    wifiLock = manager.createWifiLock(
                            WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ts3:connection");
                } catch (Throwable ignored) {
                    wifiLock = null;
                }
            }
            if (wifiLock != null) wifiLock.setReferenceCounted(false);
        }
        if (wifiLock != null && !wifiLock.isHeld()) {
            try {
                wifiLock.acquire();
            } catch (Throwable ignored) {
            }
        }
    }

    private void releaseWifiLock() {
        if (wifiLock != null && wifiLock.isHeld()) {
            try {
                wifiLock.release();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------ notification

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.keep_alive_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.keep_alive_channel_desc));
        channel.setShowBadge(false);
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String status, boolean micOn) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent mic = PendingIntent.getService(this, 1,
                new Intent(this, KeepAliveService.class).setAction(ACTION_TOGGLE_MIC),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, KeepAliveService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Icon icon = Icon.createWithResource(this, R.mipmap.ic_launcher);
        builder.setContentTitle(getString(R.string.keep_alive_title))
                .setContentText(status)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(icon,
                        getString(micOn ? R.string.keep_alive_action_mute
                                : R.string.keep_alive_action_unmute), mic).build())
                .addAction(new Notification.Action.Builder(icon,
                        getString(R.string.keep_alive_action_leave), stop).build());
        return builder.build();
    }

    private void startStatusPoll() {
        if (statusPoll != null) return;
        statusPoll = new Runnable() {
            @Override
            public void run() {
                Ts3Session.State state = currentState();
                if (state == Ts3Session.State.DISCONNECTED || state == Ts3Session.State.ERROR) {
                    // The session is gone: nothing left to keep alive.
                    stopSelf();
                    return;
                }
                refreshNotification(statusText(state), microphoneOn());
                handler.postDelayed(this, STATUS_POLL_MS);
            }
        };
        handler.postDelayed(statusPoll, STATUS_POLL_MS);
    }

    private void stopStatusPoll() {
        if (statusPoll != null && handler != null) {
            handler.removeCallbacks(statusPoll);
        }
        statusPoll = null;
    }

    private void refreshNotification(String status, boolean micOn) {
        String key = status + "|" + micOn;
        if (key.equals(lastStatus) && foreground) return;
        lastStatus = key;
        startForegroundCompat(buildNotification(status, micOn));
    }

    /**
     * Starts the service in the foreground with the service types it actually
     * uses. Android 14 refuses a {@code microphone} type unless RECORD_AUDIO is
     * granted at that moment, so the type list is computed per call and the
     * microphone bit is only added while capture is allowed.
     */
    private void startForegroundCompat(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, foregroundServiceTypes());
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foreground = true;
        } catch (Throwable error) {
            // Permission changed under us (microphone revoked): fall back to
            // media playback only, which needs no runtime permission.
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
                foreground = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private int foregroundServiceTypes() {
        int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        boolean recording = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (recording && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        return types;
    }

    // ----------------------------------------------------------- screen state

    private void registerScreenReceiver() {
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    acquireWakeLock();
                } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    updateWakeLock();
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenReceiver, filter);
        }
    }

    private void unregisterScreenReceiver() {
        if (screenReceiver == null) return;
        try {
            unregisterReceiver(screenReceiver);
        } catch (Throwable ignored) {
        }
        screenReceiver = null;
    }
}
