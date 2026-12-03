package com.webspeak.ts3;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;

/**
 * Voice prompts for channel, chat, mute and connection events.
 *
 * <p>The clips are the official TeamSpeak default sound pack, decoded once by
 * {@link SoundPool}. They use the media usage rather than the voice-
 * communication one: prompts follow ordinary playback and never pass through
 * the microphone's echo canceller.
 */
final class SoundEffects {
    private static final String TAG = "SoundEffects";

    /** Relative to the media stream, so 1.0 is the loudest a prompt can be. */
    private volatile float volume = 1f;

    private final SoundPool pool;
    private final int joined;
    private final int left;
    private final int disconnected;
    private final int poked;
    private final int message;
    private final int micMuted;
    private final int micUnmuted;
    private final int speakerMuted;
    private final int speakerResumed;
    private final int channelSwitched;
    private final int movedByOther;
    private final int connected;
    private final int connectionLost;
    private final int disconnectedFromServer;
    private final int micClickOff;
    private final int micClickOn;

    SoundEffects(Context context) {
        Context app = context.getApplicationContext();
        pool = new SoundPool.Builder()
                .setMaxStreams(5)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        joined = pool.load(app, R.raw.user_join, 1);
        left = pool.load(app, R.raw.user_leave, 1);
        disconnected = pool.load(app, R.raw.user_disconnect, 1);
        poked = pool.load(app, R.raw.you_were_poked, 1);
        message = pool.load(app, R.raw.chat_message_inbound, 1);
        micMuted = pool.load(app, R.raw.mic_muted, 1);
        micUnmuted = pool.load(app, R.raw.mic_activated, 1);
        speakerMuted = pool.load(app, R.raw.sound_muted, 1);
        speakerResumed = pool.load(app, R.raw.sound_resumed, 1);
        channelSwitched = pool.load(app, R.raw.channel_switched, 1);
        movedByOther = pool.load(app, R.raw.you_were_moved, 1);
        connected = pool.load(app, R.raw.connected, 1);
        connectionLost = pool.load(app, R.raw.connection_lost, 1);
        disconnectedFromServer = pool.load(app, R.raw.disconnected, 1);
        micClickOff = pool.load(app, R.raw.mic_click_off, 1);
        micClickOn = pool.load(app, R.raw.mic_click_on, 1);
        pool.setOnLoadCompleteListener((soundPool, sampleId, status) -> {
            if (status != 0) {
                Log.w(TAG, "clip " + sampleId + " failed to decode, status=" + status);
            }
        });
    }

    /** Sets the prompt level as a fraction of the media stream, 0 being muted. */
    void setVolume(float level) {
        volume = Math.max(0f, Math.min(1f, level));
    }

    void memberJoined() {
        play(joined);
    }

    void memberLeft() {
        play(left);
    }

    void memberDisconnected() {
        play(disconnected);
    }

    void poked() {
        play(poked);
    }

    void messageReceived() {
        play(message);
    }

    void microphoneMuted() {
        play(micMuted);
    }

    void microphoneUnmuted() {
        play(micUnmuted);
    }

    void speakerMuted() {
        play(speakerMuted);
    }

    void speakerResumed() {
        play(speakerResumed);
    }

    void channelSwitched() {
        play(channelSwitched);
    }

    void movedByOther() {
        play(movedByOther);
    }

    void connected() {
        play(connected);
    }

    void connectionLost() {
        play(connectionLost);
    }

    void disconnected() {
        play(disconnectedFromServer);
    }

    /** Short click when another member toggles their microphone. */
    void memberMicClicked(boolean muted) {
        play(muted ? micClickOff : micClickOn);
    }

    private void play(int sound) {
        if (sound == 0) {
            Log.w(TAG, "clip not loaded, prompt skipped");
            return;
        }
        float level = volume;
        if (level <= 0f) return;
        pool.play(sound, level, level, 1, 0, 1f);
    }

    void release() {
        pool.release();
    }
}