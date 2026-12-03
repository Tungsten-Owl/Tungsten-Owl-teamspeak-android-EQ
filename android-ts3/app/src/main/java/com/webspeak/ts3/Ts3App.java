package com.webspeak.ts3;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.webspeak.ts3.core.Ts3Session;
import com.webspeak.ts3.core.VoiceEngine;


/** Process-wide direct TS3 session and audio resources. */
public final class Ts3App extends Application {
    private static Ts3App instance;

    private Handler mainHandler;
    private AndroidAudioEngine audio;
    private VoiceEngine voice;
    private Ts3Session session;

    public static Ts3App get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        mainHandler = new Handler(Looper.getMainLooper());
        audio = new AndroidAudioEngine(this);
        voice = new VoiceEngine(audio);
        audio.setVoiceEngine(voice);
        session = new Ts3Session(command -> mainHandler.post(command), voice);
    }

    public Ts3Session session() {
        return session;
    }

    public VoiceEngine voice() {
        return voice;
    }

    public AndroidAudioEngine audio() {
        return audio;
    }

    public Handler mainHandler() {
        return mainHandler;
    }

    /**
     * Channel passwords are stored per server (host:port) and channel id.
     *
     * <p>Channel ids are only unique inside one virtual server: remembering the
     * password by id alone made server B's channel 5 inherit server A's channel 5
     * password. The server key keeps the two namespaces apart.
     */
    public String channelPassword(String serverKey, int channelId) {
        String password = getSharedPreferences("ts3_channel_passwords", MODE_PRIVATE)
                .getString(channelPasswordKey(serverKey, channelId), "");
        return password == null ? "" : password;
    }

    public void rememberChannelPassword(String serverKey, int channelId, String password) {
        if (password == null || password.isEmpty()) return;
        getSharedPreferences("ts3_channel_passwords", MODE_PRIVATE).edit()
                .putString(channelPasswordKey(serverKey, channelId), password)
                .apply();
    }

    public void forgetChannelPassword(String serverKey, int channelId) {
        getSharedPreferences("ts3_channel_passwords", MODE_PRIVATE).edit()
                .remove(channelPasswordKey(serverKey, channelId))
                .apply();
    }

    private static String channelPasswordKey(String serverKey, int channelId) {
        String server = serverKey == null || serverKey.isEmpty() ? "unknown" : serverKey;
        return "pw:" + server + ":" + channelId;
    }

    public void shutdown() {
        try {
            session.disconnect();
        } catch (Throwable ignored) {
        }
        audio.close();
    }
}
