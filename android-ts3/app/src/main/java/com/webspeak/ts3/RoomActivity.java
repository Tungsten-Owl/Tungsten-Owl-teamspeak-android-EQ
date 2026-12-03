package com.webspeak.ts3;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.github.manevolent.ts3j.command.CommandException;
import com.webspeak.ts3.core.ChannelInfo;
import com.webspeak.ts3.core.ChatMessage;
import com.webspeak.ts3.core.MemberInfo;
import com.webspeak.ts3.core.SessionEvent;
import com.webspeak.ts3.core.Ts3Session;
import com.webspeak.ts3.core.VoiceEngine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Direct TeamSpeak 3 room: channels, members, chat, events and voice controls. */
public final class RoomActivity extends BaseActivity {
    private static final int REQUEST_MICROPHONE = 41;
    private static final int REQUEST_NOTIFICATIONS = 42;
    private static final int REQUEST_BLUETOOTH = 43;
    private static final int REQUEST_AVATAR = 44;
    /** The battery-optimisation prompt is shown at most once per process. */
    private static boolean batteryPromptShown;

    private Ts3Session session;
    private AndroidAudioEngine audio;
    private VoiceEngine voice;
    private SoundEffects sounds;

    private ChannelAdapter channelAdapter;
    private MemberAdapter memberAdapter;
    private ChatAdapter chatAdapter;
    private EventAdapter eventAdapter;
    private AvatarRepository avatars;

    private ListView channelList;
    private ListView memberList;
    private ListView chatList;
    private ListView eventList;

    private TextView titleView;
    private TextView statusView;
    private ImageButton microphoneButton;
    private ImageButton speakerButton;
    private ImageButton settingsButton;
    private ImageButton leaveButton;
    private ImageButton sendButton;
    private EditText chatInput;
    private Spinner chatTarget;
    private View chatBar;
    private View micFab;
    private View[] tabViews = new View[4];
    private TextView[] tabNumbers = new TextView[4];
    private TextView[] tabLabels = new TextView[4];
    private View[] tabLines = new View[4];
    private TextView[] navItems = new TextView[4];
    private TextView pingView;
    private TextView countView;
    private TextView countLabelView;
    private final TextView[] metricLabels = new TextView[3];
    private final TextView[] metricValues = new TextView[3];
    private final TextView[] memberFilters = new TextView[3];
    private int memberFilter;
    private int currentTab;
    private final Handler metricHandler = new Handler(Looper.getMainLooper());
    private Runnable metricPoller;

    private String selfNickname = "";
    private String hostName = "";

    private static final int ERROR_INVALID_CHANNEL_PASSWORD = 781;
    private int privateTargetId;
    private String privateTargetName = "";
    private final Map<String, Integer> memberVolumes = new HashMap<>();
    private final Set<String> memberMuted = new HashSet<>();
    private boolean microphoneWanted;
    private boolean joiningChannel;
    private final Map<Integer, Boolean> lastMemberMuted = new HashMap<>();
    private int lastSelfChannelId = -1;
    private int requestedChannelId = -1;
    private boolean selfMoveRequested;
    private boolean leaving;
    private boolean channelPasswordDialogOpen;
    private boolean reconnecting;
    private boolean eventSounds = true;
    private int eventSoundVolume = 100;
    private boolean resumed;
    private boolean networkLost;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private WifiManager.WifiLock wifiLock;
    private AlertDialog microphoneIntro;

    /** Speaking-indicator poll: see {@link #pollTalking()}. */
    private static final long TALK_POLL_MS = 120L;
    private final Handler talkHandler = new Handler(Looper.getMainLooper());
    private final Set<Integer> lastTalking = new HashSet<>();
    private Runnable talkPoller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_room);
        applyKeepScreenOn();

        session = Ts3App.get().session();
        audio = Ts3App.get().audio();
        voice = Ts3App.get().voice();
        loadMemberAudioSettings();
        eventSounds = getSharedPreferences("ts3", MODE_PRIVATE)
                .getBoolean("eventSounds", true);
        eventSoundVolume = getSharedPreferences("ts3", MODE_PRIVATE)
                .getInt("eventSoundVolume", 100);
        sounds = new SoundEffects(this);
        sounds.setVolume(eventSoundVolume / 100f);
        audio.setNoiseSuppressionEnabled(getSharedPreferences("ts3", MODE_PRIVATE)
                .getBoolean("noiseSuppression", false));
        // Route choice: the legacy "useEarpiece" boolean is only a migration
        // fallback for installations that predate the two route spinners.
        int outputRoute = getSharedPreferences("ts3", MODE_PRIVATE).getInt(
                "audioOutputRoute",
                getSharedPreferences("ts3", MODE_PRIVATE).getBoolean("useEarpiece", true)
                        ? AndroidAudioEngine.ROUTE_EARPIECE
                        : AndroidAudioEngine.ROUTE_SPEAKER);
        audio.setOutputRoute(outputRoute);
        audio.setInputRoute(getSharedPreferences("ts3", MODE_PRIVATE).getInt(
                "audioInputRoute", AndroidAudioEngine.INPUT_AUTO));
        if (outputRoute >= AndroidAudioEngine.ROUTE_BT_CALL
                || audio.getInputRoute() == AndroidAudioEngine.INPUT_BT_CALL) {
            ensureBluetoothPermission();
        }
        audio.setVoiceOptimization(getSharedPreferences("ts3", MODE_PRIVATE)
                .getBoolean("voiceOptimization", true));
        audio.setQqVoiceMode(getSharedPreferences("ts3", MODE_PRIVATE)
                .getBoolean("qqVoiceMode", true));
        audio.setRawMicrophone(getSharedPreferences("ts3", MODE_PRIVATE)
                .getBoolean("rawMicrophone", false));
        audio.setRnnoiseWet(getSharedPreferences("ts3", MODE_PRIVATE)
                .getInt("rnnoiseWet", 80) / 100f);
        audio.setRnnoiseGate(getSharedPreferences("ts3", MODE_PRIVATE)
                .getInt("rnnoiseGate", 0) / 100f);
        audio.setMicGain(getSharedPreferences("ts3", MODE_PRIVATE)
                .getInt("micGain", 100) / 100f);
        audio.setMicEq(
                getSharedPreferences("ts3", MODE_PRIVATE).getInt("eqLow", 0),
                getSharedPreferences("ts3", MODE_PRIVATE).getInt("eqMid", 0),
                getSharedPreferences("ts3", MODE_PRIVATE).getInt("eqHigh", 0));
        audio.setDenoiseModel(AndroidAudioEngine.MODEL_RNNOISE);
        if (!session.isConnected()) {
            finish();
            return;
        }

        titleView = findViewById(R.id.room_title);
        statusView = findViewById(R.id.room_status);
        microphoneButton = findViewById(R.id.room_mic);
        speakerButton = findViewById(R.id.room_speaker);
        settingsButton = findViewById(R.id.room_settings);
        leaveButton = findViewById(R.id.room_leave);
        sendButton = findViewById(R.id.room_chat_send);
        chatInput = findViewById(R.id.room_chat_input);
        chatTarget = findViewById(R.id.room_chat_target);
        chatBar = findViewById(R.id.room_chat_bar);
        micFab = findViewById(R.id.room_mic);
        pingView = findViewById(R.id.room_ping);
        countView = findViewById(R.id.room_count);
        countLabelView = findViewById(R.id.room_count_label);
        metricLabels[0] = findViewById(R.id.room_metric_label_1);
        metricLabels[1] = findViewById(R.id.room_metric_label_2);
        metricLabels[2] = findViewById(R.id.room_metric_label_3);
        metricValues[0] = findViewById(R.id.room_metric_value_1);
        metricValues[1] = findViewById(R.id.room_metric_value_2);
        metricValues[2] = findViewById(R.id.room_metric_value_3);

        View root = findViewById(R.id.room_root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0,
                    insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.requestApplyInsets();

        selfNickname = session.getConfig().nickname;
        hostName = session.getConfig().host;
        titleView.setText(currentChannelName());
        countView.setText("00");
        statusView.setText(getString(R.string.room_meta, hostName));

        FrameLayout content = findViewById(R.id.room_content);
        LayoutInflater inflater = LayoutInflater.from(this);
        View channelsView = inflater.inflate(R.layout.tab_channels, content, false);
        View membersView = inflater.inflate(R.layout.tab_members, content, false);
        View chatView = inflater.inflate(R.layout.tab_chat, content, false);
        View eventsView = inflater.inflate(R.layout.tab_events, content, false);
        content.addView(channelsView);
        content.addView(membersView);
        content.addView(chatView);
        content.addView(eventsView);
        tabViews = new View[]{channelsView, membersView, chatView, eventsView};
        bindNavigation();
        bindMemberFilters();
        selectTab(0);

        channelList = channelsView.findViewById(R.id.channel_list);
        memberList = membersView.findViewById(R.id.member_list);
        chatList = chatView.findViewById(R.id.chat_list);
        eventList = eventsView.findViewById(R.id.event_list);

        avatars = new AvatarRepository(this, session);
        channelAdapter = new ChannelAdapter(this, avatars);
        memberAdapter = new MemberAdapter(this, avatars);
        memberAdapter.setFilter(memberFilter);
        chatAdapter = new ChatAdapter(this, avatars);
        eventAdapter = new EventAdapter(this);
        avatars.setOnLoaded(() -> runOnUiThread(() -> {
            channelAdapter.notifyDataSetChanged();
            chatAdapter.notifyDataSetChanged();
        }));
        channelList.setAdapter(channelAdapter);
        memberList.setAdapter(memberAdapter);
        chatList.setAdapter(chatAdapter);
        eventList.setAdapter(eventAdapter);
        channelAdapter.setSelfId(session.getSelfId());

        ArrayAdapter<String> targets = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{getString(R.string.channel_target),
                        getString(R.string.server_target),
                        getString(R.string.private_target)});
        targets.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        chatTarget.setAdapter(targets);
        chatTarget.setSelection(0);

        channelList.setOnItemClickListener((parent, view, position, id) -> {
            ChannelRow row = channelAdapter.getItem(position);
            if (row.isMember()) showMemberActions(row.member);
            else joinChannel(row.channel);
        });
        memberList.setOnItemClickListener((parent, view, position, id) ->
                showMemberActions(memberAdapter.getItem(position)));
        microphoneButton.setOnClickListener(view -> toggleMicrophone());
        speakerButton.setOnClickListener(view -> toggleSpeaker());
        settingsButton.setOnClickListener(view -> showSettings());
        leaveButton.setOnClickListener(view -> leave());
        sendButton.setOnClickListener(view -> sendChat());
        chatInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                    && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                sendChat();
            }
            return true;
        });

        voice.setSpeakerMuted(false);
        audio.stopMicrophone();
        microphoneWanted = false;
        voice.setMicrophoneMuted(true);
        audio.startPlayback();
        updateSpeakerButton();
        updateMicrophoneButton();

        session.setListener(new Ts3Session.Listener() {
            @Override
            public void onStateChanged(Ts3Session.State state, String detail) {
                runOnUiThread(() -> {
                    statusView.setText(state == Ts3Session.State.CONNECTED
                            ? getString(R.string.room_meta, hostName) : detail);
                    if (state == Ts3Session.State.RECONNECTING) {
                        if (!reconnecting) {
                            if (eventSounds && sounds != null) sounds.connectionLost();
                            // Drop the old AudioTrack/AudioRecord and all
                            // queued PCM. Reusing them after a network change
                            // can leave playback or capture stuck.
                            audio.stopMicrophone();
                            audio.stopPlayback();
                        }
                        reconnecting = true;
                        return;
                    }
                    boolean wasReconnecting = reconnecting;
                    reconnecting = false;
                    // With the background service running, a reconnect also has to
                    // rebuild playback and capture while the room is not on screen;
                    // otherwise the call comes back silent until the user returns.
                    boolean audible = resumed || KeepAlive.isEnabled(RoomActivity.this);
                    if (state == Ts3Session.State.CONNECTED && wasReconnecting && audible) {
                        if (eventSounds && sounds != null) sounds.connected();
                        // Do not reuse the old AudioTrack after a reconnect:
                        // its stream buffer and speaker queues can still hold
                        // frames from the pre-reconnect session.
                        audio.restartPlayback();
                        if (microphoneWanted && hasMicrophonePermission()) startMicrophone();
                    }
                    if (state == Ts3Session.State.DISCONNECTED || state == Ts3Session.State.ERROR) {
                        if (!leaving) {
                            if (eventSounds && sounds != null) sounds.disconnected();
                            Toast.makeText(RoomActivity.this, detail, Toast.LENGTH_LONG).show();
                            // Let the spoken disconnect prompt finish before the
                            // activity (and its SoundPool) is destroyed.
                            talkHandler.postDelayed(RoomActivity.this::finish, 1100L);
                        }
                    }
                });
            }

            @Override
            public void onDirectoryChanged() {
                runOnUiThread(RoomActivity.this::refreshDirectory);
            }

            @Override
            public void onChatMessage(ChatMessage message) {
                runOnUiThread(() -> {
                    chatAdapter.add(message);
                    chatList.setSelection(Math.max(0, chatAdapter.getCount() - 1));
                    if (!message.outgoing && sounds != null) sounds.messageReceived();
                    if (currentTab == 2) updateHeader();
                });
            }

            @Override
            public void onSessionEvent(SessionEvent event) {
                runOnUiThread(() -> {
                    eventAdapter.add(event);
                    eventList.setSelection(Math.max(0, eventAdapter.getCount() - 1));
                    if (currentTab == 3) updateHeader();
                });
            }

            @Override
            public void onMemberJoined(MemberInfo member) {
                if (!eventSounds || sounds == null) return;
                sounds.memberJoined();
            }

            @Override
            public void onMemberLeft(MemberInfo member, boolean disconnected) {
                if (!eventSounds || sounds == null) return;
                if (disconnected) sounds.memberDisconnected();
                else sounds.memberLeft();
            }

            @Override
            public void onPoke(String invoker, String message) {
                if (!eventSounds || sounds == null) return;
                sounds.poked();
            }
        });

        connectivityManager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                if (!networkLost) return;
                networkLost = false;
                runOnUiThread(() -> session.reconnectNow());
            }

            @Override
            public void onLost(Network network) {
                networkLost = true;
                runOnUiThread(() -> session.reconnectNow());
            }
        };
        if (connectivityManager != null) {
            try {
                connectivityManager.registerDefaultNetworkCallback(networkCallback);
            } catch (Throwable ignored) {
                networkCallback = null;
            }
        }

        chatAdapter.clear();
        for (ChatMessage message : session.getChatHistory()) chatAdapter.add(message);
        eventAdapter.clear();
        for (SessionEvent event : session.getEvents()) eventAdapter.add(event);
        refreshDirectory();
        startKeepAlive();
        showMicrophoneIntro(savedInstanceState == null);
        if (eventSounds && sounds != null) {
            talkHandler.postDelayed(() -> { if (sounds != null) sounds.connected(); }, 700L);
        }
    }

    /**
     * Decides whether the room window pins the display on.
     *
     * <p>The flag used to be added unconditionally, which made "keep the call
     * alive while the screen is off" impossible to reach: a window holding
     * keep-screen-on keeps a SCREEN_BRIGHT_WAKE_LOCK with ON_AFTER_RELEASE, so
     * the very moment the user pressed power the display lit back up ~200 ms
     * later. With the background switch on, the foreground service owns the
     * session instead and the screen is allowed to go dark.
     */
    private void applyKeepScreenOn() {
        int flags = getWindow().getAttributes().flags;
        if (KeepAlive.isEnabled(this)) {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else if ((flags & android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) == 0) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /**
     * Hands the session over to the foreground service so the link survives the
     * screen going off. Started here, while the activity is visible, because
     * Android 12+ refuses a foreground-service start from the background.
     */
    private void startKeepAlive() {
        if (!KeepAlive.isEnabled(this)) return;
        requestNotificationPermission();
        KeepAlive.start(this);
        if (!batteryPromptShown && !KeepAlive.isBatteryOptimizationIgnored(this)) {
            batteryPromptShown = true;
            promptBatteryExemption();
        }
    }

    private void requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                REQUEST_NOTIFICATIONS);
    }

    private void promptBatteryExemption() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_opt_title)
                .setMessage(R.string.battery_opt_message)
                .setPositiveButton(R.string.battery_opt_confirm,
                        (dialog, which) -> KeepAlive.requestBatteryOptimizationExemption(this))
                .setNegativeButton(R.string.battery_opt_later, null)
                .show();
    }

    private void showMicrophoneIntro(boolean firstCreate) {
        if (!firstCreate || microphoneWanted || audio.isMicrophoneRunning()) return;
        microphoneIntro = new AlertDialog.Builder(this)
                .setTitle(R.string.mic_intro_title)
                .setMessage(R.string.mic_intro_message)
                .setPositiveButton(R.string.mic_intro_enable,
                        (dialog, which) -> toggleMicrophone())
                .setNegativeButton(R.string.mic_intro_later, null)
                .setCancelable(true)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        startTalkPoller();
        startMetricPoller();
        if (!KeepAlive.isEnabled(this)) acquireWifiLock();
        if (reconnecting) return;
        audio.startPlayback();
        if (microphoneWanted && hasMicrophonePermission()) startMicrophone();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        stopTalkPoller();
        stopMetricPoller();
        // While the background service owns the session it also owns capture and
        // the Wi-Fi lock. Releasing them here is exactly what used to drop the
        // connection (and mute the microphone) the moment the screen went off.
        if (KeepAlive.isEnabled(this)) return;
        audio.stopMicrophone();
        releaseWifiLock();
    }

    private void acquireWifiLock() {
        if (wifiLock == null) {
            WifiManager manager = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            if (manager != null) {
                wifiLock = manager.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ts3:voice");
                wifiLock.setReferenceCounted(false);
            }
        }
        if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
    }

    private void releaseWifiLock() {
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    private void startTalkPoller() {
        if (talkPoller == null) {
            talkPoller = new Runnable() {
                @Override
                public void run() {
                    pollTalking();
                    talkHandler.postDelayed(this, TALK_POLL_MS);
                }
            };
        }
        talkHandler.removeCallbacks(talkPoller);
        pollTalking();
        talkHandler.postDelayed(talkPoller, TALK_POLL_MS);
    }

    private void stopTalkPoller() {
        if (talkPoller != null) talkHandler.removeCallbacks(talkPoller);
    }

    /**
     * Speaking indicator ("who is talking"). Merges three sources:
     * <ul>
     *   <li>downlink audio loudness measured in {@link VoiceEngine} — works on
     *       every server, including continuous-transmission senders;</li>
     *   <li>the server's {@code client_flag_talking} broadcasts, which also
     *       cover speakers whose audio this client cannot decode;</li>
     *   <li>the local microphone loudness, so your own row lights up too.</li>
     * </ul>
     * The merged set only reaches the adapters when it actually changed, so
     * idle ticks are free and the lists are not rebuilt while nobody speaks.
     */
    private void pollTalking() {
        if (session == null || voice == null || channelAdapter == null) return;
        Set<Integer> talking = voice.getTalkingClients();
        for (MemberInfo member : session.getMembers()) {
            if (member.talking) talking.add(member.id);
        }
        if (voice.isSelfTalking()) talking.add(session.getSelfId());
        if (talking.equals(lastTalking)) return;
        lastTalking.clear();
        lastTalking.addAll(talking);
        channelAdapter.setTalking(new HashSet<>(talking));
        memberAdapter.setTalking(new HashSet<>(talking));
    }

    private void bindMemberFilters() {
        memberFilters[0] = findViewById(R.id.member_filter_all);
        memberFilters[1] = findViewById(R.id.member_filter_talking);
        memberFilters[2] = findViewById(R.id.member_filter_muted);
        for (int i = 0; i < memberFilters.length; i++) {
            final int mode = i;
            memberFilters[i].setOnClickListener(view -> setMemberFilter(mode));
        }
        setMemberFilter(0);
    }

    private void setMemberFilter(int mode) {
        memberFilter = mode;
        for (int i = 0; i < memberFilters.length; i++) {
            boolean active = i == mode;
            memberFilters[i].setTextColor(getColor(active ? R.color.accent : R.color.muted));
            memberFilters[i].setBackgroundResource(active ? R.drawable.bg_filter_active : 0);
            memberFilters[i].setSelected(active);
        }
        if (memberAdapter != null) memberAdapter.setFilter(mode);
    }

    private void updateMemberFilterCounts(int all, int talking, int muted) {
        if (memberFilters[0] == null) return;
        memberFilters[0].setText(getString(R.string.filter_all) + " " + count(all));
        memberFilters[1].setText(getString(R.string.filter_talking) + " " + count(talking));
        memberFilters[2].setText(getString(R.string.filter_muted) + " " + count(muted));
    }

    private void bindNavigation() {
        View[] tabs = {
                findViewById(R.id.room_tab_channels),
                findViewById(R.id.room_tab_members),
                findViewById(R.id.room_tab_chat),
                findViewById(R.id.room_tab_events)
        };
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            tabs[i].setOnClickListener(view -> selectTab(index));
        }
        tabNumbers[0] = findViewById(R.id.room_tab_channels_no);
        tabNumbers[1] = findViewById(R.id.room_tab_members_no);
        tabNumbers[2] = findViewById(R.id.room_tab_chat_no);
        tabNumbers[3] = findViewById(R.id.room_tab_events_no);
        tabLabels[0] = findViewById(R.id.room_tab_channels_label);
        tabLabels[1] = findViewById(R.id.room_tab_members_label);
        tabLabels[2] = findViewById(R.id.room_tab_chat_label);
        tabLabels[3] = findViewById(R.id.room_tab_events_label);
        tabLines[0] = findViewById(R.id.room_tab_channels_line);
        tabLines[1] = findViewById(R.id.room_tab_members_line);
        tabLines[2] = findViewById(R.id.room_tab_chat_line);
        tabLines[3] = findViewById(R.id.room_tab_events_line);
        navItems[0] = findViewById(R.id.room_nav_channels);
        navItems[1] = findViewById(R.id.room_nav_members);
        navItems[2] = findViewById(R.id.room_nav_chat);
        navItems[3] = findViewById(R.id.room_nav_events);
        for (int i = 0; i < navItems.length; i++) {
            final int index = i;
            navItems[i].setOnClickListener(view -> selectTab(index));
        }
    }

    /** Switches the four room sections and keeps every selected state in sync. */
    private void selectTab(int tab) {
        if (tabViews == null || tab < 0 || tab >= tabViews.length) return;
        currentTab = tab;
        for (int i = 0; i < tabViews.length; i++) {
            boolean active = i == tab;
            tabViews[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabLines[i].setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            tabLabels[i].setTextColor(getColor(active ? R.color.accent : R.color.muted));
            tabNumbers[i].setTextColor(getColor(active ? R.color.accent : R.color.muted_2));
            navItems[i].setSelected(active);
        }
        chatBar.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        microphoneButton.setVisibility(tab == 2 ? View.GONE : View.VISIBLE);
        if (tab == 2 && chatAdapter != null && chatAdapter.getCount() > 0) {
            chatList.setSelection(chatAdapter.getCount() - 1);
        }
        updateHeader();
    }

    /** Header title, count and telemetry strip follow the selected section. */
    private void updateHeader() {
        if (titleView == null || session == null) return;
        int members = session.getMembers().size();
        int talking = lastTalking.size();
        int muted = 0;
        for (MemberInfo member : session.getMembers()) {
            if (member.inputMuted) muted++;
        }
        updateMemberFilterCounts(members, talking, muted);
        int chats = chatAdapter == null ? 0 : chatAdapter.getCount();
        int events = eventAdapter == null ? 0 : eventAdapter.getCount();
        int info = 0, warn = 0, error = 0;
        for (SessionEvent event : session.getEvents()) {
            if (event.level == SessionEvent.ERROR) error++;
            else if (event.level == SessionEvent.WARNING) warn++;
            else info++;
        }
        switch (currentTab) {
            case 1:
                titleView.setText(R.string.members);
                setCount(members, "CLIENTS");
                setMetric(0, "ONLINE", count(members));
                setMetric(1, "TALKING", count(talking));
                setMetric(2, "MUTED", count(muted));
                break;
            case 2:
                titleView.setText(R.string.chat);
                setCount(chats, "LINES");
                setMetric(0, "TARGET", "CHANNEL");
                setMetric(1, "HISTORY", "300 MAX");
                setMetric(2, "ENCRYPTION", "TS3");
                break;
            case 3:
                titleView.setText(R.string.events);
                setCount(events, "ENTRIES");
                setMetric(0, "INFO", count(info));
                setMetric(1, "WARN", count(warn));
                setMetric(2, "ERROR", count(error));
                break;
            default:
                titleView.setText(currentChannelName());
                setCount(members, "CLIENTS");
                setMetric(0, "UPLINK", "OPUS 48K");
                setMetric(1, "LATENCY", rttText());
                setMetric(2, "JITTER", jitterText());
                break;
        }
    }

    private void setCount(int value, String label) {
        countView.setText(String.format(java.util.Locale.ROOT, "%02d", value));
        countLabelView.setText(label);
    }

    private void setMetric(int index, String label, String value) {
        metricLabels[index].setText(label);
        metricValues[index].setText(value);
    }

    private static String count(int value) {
        return String.format(java.util.Locale.ROOT, "%02d", value);
    }

    private String rttText() {
        int rtt = voice == null ? 0 : voice.getNetworkRttMs();
        return rtt > 0 ? rtt + " MS" : "-- MS";
    }

    private String jitterText() {
        int jitter = voice == null ? 0 : voice.getNetworkJitterMs();
        return jitter > 0 ? jitter + " MS" : "-- MS";
    }

    /** Identity of the virtual server this session is connected to. */
    private String serverKey() {
        if (session == null || session.getConfig() == null) return "";
        String host = session.getConfig().host == null
                ? "" : session.getConfig().host.trim().toLowerCase(java.util.Locale.ROOT);
        return host + ":" + session.getConfig().port;
    }

    private String currentChannelName() {
        int id = session == null ? 0 : session.currentChannelId();
        for (ChannelInfo channel : session.getChannels()) {
            if (channel.id == id) {
                return channel.name.isEmpty() ? getString(R.string.app_name) : channel.name;
            }
        }
        return getString(R.string.app_name);
    }

    private void startMetricPoller() {
        if (metricPoller == null) {
            metricPoller = new Runnable() {
                @Override
                public void run() {
                    pollMetrics();
                    metricHandler.postDelayed(this, 2000L);
                }
            };
        }
        metricHandler.removeCallbacks(metricPoller);
        pollMetrics();
        metricHandler.postDelayed(metricPoller, 2000L);
    }

    private void stopMetricPoller() {
        if (metricPoller != null) metricHandler.removeCallbacks(metricPoller);
    }

    private void pollMetrics() {
        if (voice == null) return;
        int rtt = voice.getNetworkRttMs();
        int jitter = voice.getNetworkJitterMs();
        pingView.setText(rtt > 0 ? rtt + " MS" : "-- MS");
        pingView.setTextColor(getColor(rtt > 0 ? R.color.accent : R.color.muted));
        pingView.setBackgroundResource(rtt > 0 ? R.drawable.bg_ping : R.drawable.bg_chip);
        updateHeader();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        stopTalkPoller();
        stopMetricPoller();
        releaseWifiLock();
        if (microphoneIntro != null) {
            microphoneIntro.dismiss();
            microphoneIntro = null;
        }
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Throwable ignored) {
            }
            networkCallback = null;
        }
        if (avatars != null) avatars.close();
        if (sounds != null) {
            sounds.release();
            sounds = null;
        }
        if (isFinishing()) {
            KeepAlive.stop(this);
            session.setListener(null);
            audio.stopMicrophone();
            audio.stopPlayback();
            session.disconnect();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        leave();
    }

    private void refreshDirectory() {
        List<ChannelInfo> channels = session.getChannels();
        List<MemberInfo> members = session.getMembers();
        Map<Integer, Integer> counts = new HashMap<>();
        for (MemberInfo member : members) {
            counts.put(member.channelId, counts.getOrDefault(member.channelId, 0) + 1);
        }
        for (ChannelInfo channel : channels) {
            Integer count = counts.get(channel.id);
            channel.memberCount = count == null ? 0 : count;
        }
        List<ChannelRow> rows = flatten(channels, members);
        channelAdapter.setRows(rows);
        channelAdapter.setSelfId(session.getSelfId());
        channelAdapter.setCurrentChannel(session.currentChannelId());
        memberAdapter.setData(members, channels, session.getSelfId());
        applyMemberAudioSettings();
        playMemberMuteChanges(members);
        playSelfChannelChange();
        countView.setText(String.format(java.util.Locale.ROOT, "%02d", members.size()));
        titleView.setText(currentChannelName());
        statusView.setText(reconnecting ? getString(R.string.reconnecting)
                : getString(R.string.room_meta, hostName));
        updateHeader();
    }

    /**
     * Orders siblings the way the official client does: {@code channel_order}
     * is the id of the predecessor channel, not a numeric rank. 0 starts a
     * chain; every following channel names the channel it is inserted after.
     * Unknown predecessors are treated as heads so a malformed row cannot drag
     * a channel out of the tree, and cycles fall back to channel id order.
     */
    private static void sortSiblings(List<ChannelInfo> siblings) {
        if (siblings.size() < 2) return;
        Map<Integer, ChannelInfo> byId = new HashMap<>();
        for (ChannelInfo channel : siblings) byId.put(channel.id, channel);
        Map<Integer, List<ChannelInfo>> after = new HashMap<>();
        List<ChannelInfo> heads = new ArrayList<>();
        for (ChannelInfo channel : siblings) {
            if (channel.order == 0 || channel.order == channel.id
                    || !byId.containsKey(channel.order)) {
                heads.add(channel);
            } else {
                after.computeIfAbsent(channel.order, key -> new ArrayList<>()).add(channel);
            }
        }
        java.util.Comparator<ChannelInfo> byIdOrder =
                (left, right) -> Integer.compare(left.id, right.id);
        heads.sort(byIdOrder);
        for (List<ChannelInfo> list : after.values()) list.sort(byIdOrder);

        List<ChannelInfo> ordered = new ArrayList<>(siblings.size());
        Set<Integer> used = new HashSet<>();
        for (ChannelInfo head : heads) {
            ChannelInfo current = head;
            while (current != null && used.add(current.id)) {
                ordered.add(current);
                List<ChannelInfo> next = after.get(current.id);
                current = next == null || next.isEmpty() ? null : next.remove(0);
            }
        }
        // A cycle or a row whose predecessor is itself leaves channels behind;
        // append them in id order rather than dropping them from the list.
        for (ChannelInfo channel : siblings) {
            if (used.add(channel.id)) ordered.add(channel);
        }
        siblings.clear();
        siblings.addAll(ordered);
    }

    /** Short clicks for other members toggling their microphone. */
    private void playMemberMuteChanges(List<MemberInfo> members) {
        boolean initial = lastMemberMuted.isEmpty();
        Map<Integer, Boolean> next = new HashMap<>();
        for (MemberInfo member : members) {
            next.put(member.id, member.inputMuted);
            if (initial || member.id == session.getSelfId()) continue;
            Boolean previous = lastMemberMuted.get(member.id);
            if (previous != null && previous != member.inputMuted
                    && eventSounds && sounds != null) {
                sounds.memberMicClicked(member.inputMuted);
            }
        }
        lastMemberMuted.clear();
        lastMemberMuted.putAll(next);
    }

    /** Voice prompt when this client lands in a different channel. */
    private void playSelfChannelChange() {
        if (session == null) return;
        int current = session.currentChannelId();
        if (lastSelfChannelId == -1) {
            lastSelfChannelId = current;
            return;
        }
        if (current == lastSelfChannelId) return;
        if (eventSounds && sounds != null) {
            if (selfMoveRequested && current == requestedChannelId) sounds.channelSwitched();
            else sounds.movedByOther();
        }
        lastSelfChannelId = current;
        requestedChannelId = -1;
        selfMoveRequested = false;
    }

    private static List<ChannelRow> flatten(List<ChannelInfo> channels, List<MemberInfo> members) {
        Map<Integer, ChannelInfo> byId = new HashMap<>();
        for (ChannelInfo channel : channels) byId.put(channel.id, channel);

        Map<Integer, List<ChannelInfo>> children = new HashMap<>();
        List<ChannelInfo> roots = new ArrayList<>();
        for (ChannelInfo channel : channels) {
            if (channel.parentId == 0 || !byId.containsKey(channel.parentId)) {
                roots.add(channel);
            } else {
                children.computeIfAbsent(channel.parentId, key -> new ArrayList<>()).add(channel);
            }
        }
        sortSiblings(roots);
        for (List<ChannelInfo> list : children.values()) sortSiblings(list);

        List<ChannelRow> channelRows = new ArrayList<>();
        Set<Integer> visited = new HashSet<>();
        ArrayList<ChannelRow> stack = new ArrayList<>();
        for (int i = roots.size() - 1; i >= 0; i--) stack.add(new ChannelRow(roots.get(i), 0));
        while (!stack.isEmpty()) {
            ChannelRow row = stack.remove(stack.size() - 1);
            if (!visited.add(row.channel.id)) continue;
            channelRows.add(row);
            List<ChannelInfo> kids = children.get(row.channel.id);
            if (kids != null) {
                for (int i = kids.size() - 1; i >= 0; i--) {
                    stack.add(new ChannelRow(kids.get(i), row.depth + 1));
                }
            }
        }

        Map<Integer, List<MemberInfo>> byChannel = new HashMap<>();
        for (MemberInfo member : members) {
            byChannel.computeIfAbsent(member.channelId, key -> new ArrayList<>()).add(member);
        }
        for (List<MemberInfo> list : byChannel.values()) {
            list.sort((left, right) -> left.nickname.compareToIgnoreCase(right.nickname));
        }

        List<ChannelRow> result = new ArrayList<>();
        for (ChannelRow row : channelRows) {
            result.add(row);
            if (row.channel.isSpacer()) continue;
            List<MemberInfo> room = byChannel.get(row.channel.id);
            if (room == null) continue;
            for (MemberInfo member : room) {
                result.add(new ChannelRow(row.channel, member, row.depth + 1));
            }
        }
        return result;
    }

    private void joinChannel(ChannelInfo channel) {
        if (channel == null) return;
        // Tapping the row of the channel we are already in is not a join: it
        // used to send a duplicate move, and a failure there erased the saved
        // password. A pending join / password dialog must also swallow repeats.
        if (session != null && channel.id == session.currentChannelId()) return;
        if (joiningChannel || channelPasswordDialogOpen) return;
        if (channel.isSpacer()) {
            Toast.makeText(this, R.string.spacer_channel, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!channel.password) {
            joinOnWorker(channel, "", false);
            return;
        }
        String remembered = Ts3App.get().channelPassword(serverKey(), channel.id);
        if (!remembered.isEmpty()) {
            joinOnWorker(channel, remembered, true);
            return;
        }
        promptChannelPassword(channel);
    }

    private void promptChannelPassword(ChannelInfo channel) {
        channelPasswordDialogOpen = true;
        EditText input = new EditText(this);
        input.setHint("Channel password");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Join " + channel.name)
                .setView(input)
                .setPositiveButton("Join",
                        (dialog, which) -> joinOnWorker(channel, input.getText().toString(), false))
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> channelPasswordDialogOpen = false)
                .show();
    }

    private void pickAvatar() {
        Intent pick = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        pick.setType("image/*");
        try {
            startActivityForResult(pick, REQUEST_AVATAR);
        } catch (Throwable first) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("image/*");
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            try {
                startActivityForResult(Intent.createChooser(fallback,
                        getString(R.string.change_avatar)), REQUEST_AVATAR);
            } catch (Throwable second) {
                Toast.makeText(this, R.string.avatar_picker_missing, Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_AVATAR && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            uploadAvatar(data.getData());
        }
    }

    private void uploadAvatar(Uri uri) {
        Toast.makeText(this, R.string.avatar_preparing, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                byte[] data = AvatarUploader.prepare(this, uri);
                session.uploadAvatar(data);
                runOnUiThread(() -> {
                    MemberInfo self = session.getMember(session.getSelfId());
                    if (self != null && avatars != null) avatars.invalidate(self.uniqueId);
                    refreshDirectory();
                    Toast.makeText(this, R.string.avatar_uploaded, Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    String detail = messageOf(error);
                    if (eventAdapter != null) {
                        eventAdapter.add(new SessionEvent(SessionEvent.ERROR,
                                "Avatar upload failed: " + detail));
                    }
                    Toast.makeText(this,
                            getString(R.string.avatar_upload_failed, detail),
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "ts3-avatar-upload").start();
    }

    private void joinOnWorker(ChannelInfo channel, String password, boolean remembered) {
        if (joiningChannel) return;
        joiningChannel = true;
        requestedChannelId = channel.id;
        selfMoveRequested = true;
        new Thread(() -> {
            try {
                session.joinChannel(channel.id, password);
                if (channel.password && !password.isEmpty()) {
                    Ts3App.get().rememberChannelPassword(serverKey(), channel.id, password);
                }
                runOnUiThread(() -> joiningChannel = false);
                // Channel switches are silent: the selected row and the
                // header update are the confirmation.
            } catch (Throwable error) {
                boolean invalidPassword = error instanceof CommandException
                        && ((CommandException) error).getErrorId()
                        == ERROR_INVALID_CHANNEL_PASSWORD;
                // Only a rejected remembered password is discarded. A timeout,
                // a permission error or a duplicate move must not wipe it.
                if (invalidPassword && remembered && channel.password) {
                    Ts3App.get().forgetChannelPassword(serverKey(), channel.id);
                }
                requestedChannelId = -1;
                selfMoveRequested = false;
                final boolean rejectedPassword = invalidPassword && remembered;
                runOnUiThread(() -> {
                    joiningChannel = false;
                    eventAdapter.add(new SessionEvent(SessionEvent.ERROR,
                            "Join failed: " + messageOf(error)));
                    if (channel.password && rejectedPassword) {
                        // The remembered password was rejected by this server.
                        promptChannelPassword(channel);
                    }
                });
            }
        }, "ts3-join").start();
    }

    private void loadMemberAudioSettings() {
        android.content.SharedPreferences prefs = getSharedPreferences("ts3", MODE_PRIVATE);
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("memberVol:") && entry.getValue() instanceof Integer) {
                memberVolumes.put(key.substring("memberVol:".length()),
                        (Integer) entry.getValue());
            } else if (key.startsWith("memberMute:")
                    && Boolean.TRUE.equals(entry.getValue())) {
                memberMuted.add(key.substring("memberMute:".length()));
            }
        }
    }

    private void applyMemberAudioSettings() {
        if (session == null || voice == null) return;
        for (MemberInfo member : session.getMembers()) {
            String uid = member.uniqueId == null ? "" : member.uniqueId;
            Integer saved = memberVolumes.get(uid);
            voice.setClientVolume(member.id, saved == null ? 1f : saved / 100f);
            voice.setClientMuted(member.id, memberMuted.contains(uid));
        }
    }

    private void showMemberAudio(MemberInfo member) {
        String uid = member.uniqueId == null ? "" : member.uniqueId;
        int initial = memberVolumes.getOrDefault(uid, 100);
        boolean initiallyMuted = memberMuted.contains(uid);
        int padding = dp(20);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padding, padding, padding, 0);

        TextView value = new TextView(this);
        value.setTextSize(13);
        value.setText(getString(R.string.member_volume_value, initial));
        box.addView(value);

        SeekBar volume = new SeekBar(this);
        volume.setMax(200);
        volume.setProgress(initial);
        box.addView(volume);

        CheckBox mute = new CheckBox(this);
        mute.setText(R.string.member_local_mute);
        mute.setChecked(initiallyMuted);
        box.addView(mute);

        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(getString(R.string.member_volume_value, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        new AlertDialog.Builder(this)
                .setTitle(member.nickname)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    int percent = volume.getProgress();
                    boolean locallyMuted = mute.isChecked();
                    if (!uid.isEmpty()) {
                        memberVolumes.put(uid, percent);
                        if (locallyMuted) memberMuted.add(uid);
                        else memberMuted.remove(uid);
                        android.content.SharedPreferences.Editor editor =
                                getSharedPreferences("ts3", MODE_PRIVATE).edit();
                        if (percent == 100) editor.remove("memberVol:" + uid);
                        else editor.putInt("memberVol:" + uid, percent);
                        if (locallyMuted) editor.putBoolean("memberMute:" + uid, true);
                        else editor.remove("memberMute:" + uid);
                        editor.apply();
                    }
                    voice.setClientVolume(member.id, percent / 100f);
                    voice.setClientMuted(member.id, locallyMuted);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showMemberActions(MemberInfo member) {
        if (member.id == session.getSelfId()) {
            new AlertDialog.Builder(this)
                    .setTitle(member.nickname)
                    .setItems(new String[]{getString(R.string.change_avatar)},
                            (dialog, which) -> pickAvatar())
                    .show();
            return;
        }
        String[] actions = {
                getString(R.string.member_audio),
                getString(R.string.member_private_message),
                getString(R.string.member_poke)
        };
        new AlertDialog.Builder(this)
                .setTitle(member.nickname)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) {
                        showMemberAudio(member);
                    } else if (which == 1) {
                        privateTargetId = member.id;
                        privateTargetName = member.nickname;
                        chatTarget.setSelection(2);
                        chatInput.requestFocus();
                        Toast.makeText(this, "Private target: " + member.nickname,
                                Toast.LENGTH_SHORT).show();
                    } else {
                        promptPoke(member);
                    }
                })
                .show();
    }

    private void promptPoke(MemberInfo member) {
        EditText input = new EditText(this);
        input.setHint("Poke message");
        new AlertDialog.Builder(this)
                .setTitle("Poke " + member.nickname)
                .setView(input)
                .setPositiveButton("Poke", (dialog, which) -> {
                    String message = input.getText().toString().trim();
                    if (message.isEmpty()) message = "Poke";
                    final String finalMessage = message;
                    new Thread(() -> {
                        try {
                            session.poke(member.id, finalMessage);
                        } catch (Throwable error) {
                            runOnUiThread(() -> eventAdapter.add(new SessionEvent(SessionEvent.ERROR,
                                    "Poke failed: " + messageOf(error))));
                        }
                    }, "ts3-poke").start();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void sendChat() {
        String text = chatInput.getText().toString().trim();
        if (text.isEmpty()) return;
        int target = chatTarget.getSelectedItemPosition();
        if (target == 2 && privateTargetId == 0) {
            Toast.makeText(this, "Choose a member for a private message first",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        chatInput.setText("");
        new Thread(() -> {
            try {
                if (target == 1) session.sendServerMessage(text);
                else if (target == 2) session.sendPrivateMessage(privateTargetId, text);
                else session.sendChannelMessage(text);
            } catch (Throwable error) {
                runOnUiThread(() -> eventAdapter.add(new SessionEvent(SessionEvent.ERROR,
                        "Send failed: " + messageOf(error))));
            }
        }, "ts3-chat").start();
    }

    private void toggleMicrophone() {
        if (audio.isMicrophoneRunning()) {
            microphoneWanted = false;
            audio.stopMicrophone();
            voice.setMicrophoneMuted(true);
            updateMicrophoneButton();
            if (eventSounds && sounds != null) sounds.microphoneMuted();
            return;
        }
        microphoneWanted = true;
        if (!hasMicrophonePermission()) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MICROPHONE);
            return;
        }
        startMicrophone();
        if (audio.isMicrophoneRunning() && eventSounds && sounds != null) {
            sounds.microphoneUnmuted();
        }
    }

    private void startMicrophone() {
        voice.setMicrophoneMuted(false);
        if (!audio.startMicrophone(this)) {
            microphoneWanted = false;
            voice.setMicrophoneMuted(true);
            Toast.makeText(this, "Microphone could not be started", Toast.LENGTH_LONG).show();
        } else {
            // Capture is now allowed, so the service can take the microphone
            // foreground-service type; the type list is recomputed per start.
            KeepAlive.start(this);
        }
        updateMicrophoneButton();
    }

    private void updateMicrophoneButton() {
        boolean on = audio.isMicrophoneRunning();
        microphoneButton.setImageResource(on ? R.drawable.ic_mic : R.drawable.ic_mic_off);
        microphoneButton.setBackgroundResource(on ? R.drawable.bg_mic_fab_on : R.drawable.bg_mic_fab);
        microphoneButton.setImageTintList(ColorStateList.valueOf(
                getColor(on ? R.color.accent : R.color.background_deep)));
        microphoneButton.setContentDescription(getString(on ? R.string.mic_on : R.string.mic_off));
    }

    private void selectSettingsPage(TextView[] tabs, LinearLayout[] pages, int index) {
        for (int i = 0; i < pages.length; i++) {
            boolean active = i == index;
            pages[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabs[i].setTextColor(getColor(active ? R.color.accent : R.color.muted));
            tabs[i].setBackgroundResource(active ? R.drawable.bg_filter_active : 0);
        }
        // A shorter page must start at its top instead of inheriting the scroll
        // position of the previous page.
        tabs[index].post(() -> {
            android.view.ViewParent parent = tabs[index].getParent();
            while (parent != null && !(parent instanceof android.widget.ScrollView)) {
                parent = parent.getParent();
            }
            if (parent instanceof android.widget.ScrollView) {
                ((android.widget.ScrollView) parent).scrollTo(0, 0);
            }
        });
    }

    private void showSettings() {
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padding, padding, padding, 0);

        // Four short pages instead of one long scroll: output, microphone,
        // denoise and general. Every control still lives in the same dialog, so
        // OK/Cancel keep applying the whole form at once.
        final LinearLayout outputPage = new LinearLayout(this);
        outputPage.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout micPage = new LinearLayout(this);
        micPage.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout denoisePage = new LinearLayout(this);
        denoisePage.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout generalPage = new LinearLayout(this);
        generalPage.setOrientation(LinearLayout.VERTICAL);

        LinearLayout settingsTabs = new LinearLayout(this);
        settingsTabs.setOrientation(LinearLayout.HORIZONTAL);
        settingsTabs.setBackgroundResource(R.drawable.bg_chip);
        final LinearLayout[] settingsPages = {outputPage, micPage, denoisePage, generalPage};
        final TextView[] settingsTabViews = new TextView[4];
        String[] settingsTabTitles = {
                getString(R.string.settings_tab_output),
                getString(R.string.settings_tab_mic),
                getString(R.string.settings_tab_denoise),
                getString(R.string.settings_tab_general)
        };
        for (int i = 0; i < settingsPages.length; i++) {
            TextView tab = new TextView(this);
            tab.setText(settingsTabTitles[i]);
            tab.setTextSize(11);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setTag(i);
            tab.setTextColor(getColor(i == 0 ? R.color.accent : R.color.muted));
            tab.setBackgroundResource(i == 0 ? R.drawable.bg_filter_active : 0);
            final int index = i;
            tab.setOnClickListener(view -> selectSettingsPage(settingsTabViews, settingsPages, index));
            settingsTabs.addView(tab, new LinearLayout.LayoutParams(0, dp(44), 1f));
            settingsTabViews[i] = tab;
        }
        box.addView(settingsTabs);
        box.addView(outputPage);
        box.addView(micPage);
        box.addView(denoisePage);
        box.addView(generalPage);
        micPage.setVisibility(View.GONE);
        denoisePage.setVisibility(View.GONE);
        generalPage.setVisibility(View.GONE);

        Button avatarButton = new Button(this);
        avatarButton.setText(R.string.change_avatar);
        avatarButton.setAllCaps(false);
        avatarButton.setTextSize(13);
        generalPage.addView(avatarButton);

        TextView languageLabel = new TextView(this);
        languageLabel.setText(R.string.language);
        languageLabel.setTextSize(13);
        generalPage.addView(languageLabel);

        RadioGroup languages = new RadioGroup(this);
        languages.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton chinese = new RadioButton(this);
        chinese.setId(View.generateViewId());
        chinese.setText(R.string.chinese);
        RadioButton english = new RadioButton(this);
        english.setId(View.generateViewId());
        english.setText(R.string.english);
        languages.addView(chinese);
        languages.addView(english);
        if ("en".equals(AppLanguage.get(this))) english.setChecked(true);
        else chinese.setChecked(true);
        generalPage.addView(languages);

        TextView label = new TextView(this);
        label.setText(R.string.settings_volume);
        label.setTextSize(13);
        SeekBar volume = new SeekBar(this);
        volume.setMax(200);
        volume.setProgress(Math.round(voice.getVolume() * 100f));
        outputPage.addView(label);
        outputPage.addView(volume);

        TextView micGainLabel = new TextView(this);
        micGainLabel.setTextSize(13);
        micGainLabel.setText(getString(R.string.mic_gain, Math.round(audio.getMicGain() * 100)));
        micPage.addView(micGainLabel);
        SeekBar micGain = new SeekBar(this);
        micGain.setMax(200);
        micGain.setProgress(Math.round(audio.getMicGain() * 100));
        micGain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                micGainLabel.setText(getString(R.string.mic_gain, progress));
                audio.setMicGain(progress / 100f);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        micPage.addView(micGain);

        TextView eqTitle = new TextView(this);
        eqTitle.setText(R.string.mic_eq);
        eqTitle.setTextSize(13);
        micPage.addView(eqTitle);
        addEqBand(micPage, R.string.mic_eq_low, 0);
        addEqBand(micPage, R.string.mic_eq_mid, 1);
        addEqBand(micPage, R.string.mic_eq_high, 2);

        // Master switch first: it decides whether any denoising runs, and the
        // model list under it only matters while it is on.
        CheckBox noiseSuppression = new CheckBox(this);
        noiseSuppression.setText(R.string.noise_suppression);
        noiseSuppression.setChecked(audio.isNoiseSuppressionEnabled());
        denoisePage.addView(noiseSuppression);

        // RNNoise is the only bundled denoiser; its two sliders are the whole
        // model section.
        LinearLayout rnGroup = new LinearLayout(this);
        rnGroup.setOrientation(LinearLayout.VERTICAL);

        TextView rnWetLabel = new TextView(this);
        rnWetLabel.setText(getString(R.string.rnnoise_strength,
                Math.round(audio.getRnnoiseWet() * 100)));
        rnGroup.addView(rnWetLabel);
        SeekBar rnWet = new SeekBar(this);
        rnWet.setMax(100);
        rnWet.setProgress(Math.round(audio.getRnnoiseWet() * 100));
        rnWet.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                rnWetLabel.setText(getString(R.string.rnnoise_strength, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        rnGroup.addView(rnWet);

        TextView rnGateLabel = new TextView(this);
        rnGateLabel.setText(getString(R.string.rnnoise_gate,
                Math.round(audio.getRnnoiseGate() * 100)));
        rnGroup.addView(rnGateLabel);
        SeekBar rnGate = new SeekBar(this);
        rnGate.setMax(100);
        rnGate.setProgress(Math.round(audio.getRnnoiseGate() * 100));
        rnGate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                rnGateLabel.setText(getString(R.string.rnnoise_gate, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        rnGroup.addView(rnGate);
        denoisePage.addView(rnGroup);

        noiseSuppression.setOnCheckedChangeListener((button, checked) ->
                rnGroup.setVisibility(checked ? View.VISIBLE : View.GONE));
        rnGroup.setVisibility(noiseSuppression.isChecked() ? View.VISIBLE : View.GONE);

        CheckBox eventSoundsBox = new CheckBox(this);
        eventSoundsBox.setText(R.string.event_sounds);
        eventSoundsBox.setChecked(eventSounds);
        outputPage.addView(eventSoundsBox);

        TextView eventVolumeLabel = new TextView(this);
        eventVolumeLabel.setTextSize(13);
        eventVolumeLabel.setText(getString(R.string.event_sound_volume, eventSoundVolume));
        outputPage.addView(eventVolumeLabel);
        SeekBar eventVolume = new SeekBar(this);
        eventVolume.setMax(100);
        eventVolume.setProgress(eventSoundVolume);
        eventVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                eventVolumeLabel.setText(getString(R.string.event_sound_volume, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                // Play one prompt at the level being picked so the setting can be
                // judged by ear, then fall back to the saved level: Cancel leaves
                // the preference untouched, and the preview must not outlive it.
                if (sounds == null) return;
                sounds.setVolume(seekBar.getProgress() / 100f);
                sounds.memberJoined();
                sounds.setVolume(eventSoundVolume / 100f);
            }
        });
        outputPage.addView(eventVolume);

        TextView outputLabel = new TextView(this);
        outputLabel.setText(R.string.audio_output);
        outputLabel.setTextSize(13);
        outputPage.addView(outputLabel);
        Spinner outputSpinner = new Spinner(this);
        ArrayAdapter<CharSequence> outputAdapter = ArrayAdapter.createFromResource(
                this, R.array.audio_output_options, android.R.layout.simple_spinner_item);
        outputAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        outputSpinner.setAdapter(outputAdapter);
        outputSpinner.setSelection(clampRoute(audio.getOutputRoute(), 0, 4));
        outputPage.addView(outputSpinner);

        TextView inputLabel = new TextView(this);
        inputLabel.setText(R.string.audio_input);
        inputLabel.setTextSize(13);
        micPage.addView(inputLabel);
        Spinner inputSpinner = new Spinner(this);
        ArrayAdapter<CharSequence> inputAdapter = ArrayAdapter.createFromResource(
                this, R.array.audio_input_options, android.R.layout.simple_spinner_item);
        inputAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        inputSpinner.setAdapter(inputAdapter);
        inputSpinner.setSelection(clampRoute(audio.getInputRoute(), 0, 2));
        micPage.addView(inputSpinner);

        CheckBox voiceOptimization = new CheckBox(this);
        voiceOptimization.setText(R.string.voice_optimization);
        voiceOptimization.setChecked(audio.isVoiceOptimization());
        micPage.addView(voiceOptimization);

        CheckBox qqVoice = new CheckBox(this);
        qqVoice.setText(R.string.qq_voice_mode);
        qqVoice.setChecked(audio.isQqVoiceMode());
        micPage.addView(qqVoice);

        CheckBox rawMicrophone = new CheckBox(this);
        rawMicrophone.setText(R.string.raw_microphone);
        rawMicrophone.setChecked(audio.isRawMicrophone());
        micPage.addView(rawMicrophone);

        // One switch for the whole background story: the foreground service, the
        // screen-off wake lock and the Wi-Fi lock all follow it.
        CheckBox keepAliveBox = new CheckBox(this);
        keepAliveBox.setText(R.string.keep_alive_setting);
        keepAliveBox.setChecked(KeepAlive.isEnabled(this));
        generalPage.addView(keepAliveBox);

        android.widget.ScrollView settingsScroll = new android.widget.ScrollView(this);
        settingsScroll.addView(box);

        AlertDialog settingsDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings)
                .setView(settingsScroll)
                .setNeutralButton(R.string.about, (dialog, which) -> startActivity(
                        new android.content.Intent(RoomActivity.this, AboutActivity.class)
                                .putExtra(AboutActivity.EXTRA_GATE, false)))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    voice.setVolume(volume.getProgress() / 100f);
                    eventSounds = eventSoundsBox.isChecked();
                    eventSoundVolume = eventVolume.getProgress();
                    if (sounds != null) sounds.setVolume(eventSoundVolume / 100f);
                    getSharedPreferences("ts3", MODE_PRIVATE).edit()
                            .putBoolean("eventSounds", eventSounds)
                            .putInt("eventSoundVolume", eventSoundVolume)
                            .apply();
                    audio.setNoiseSuppressionEnabled(noiseSuppression.isChecked());
                    audio.setRnnoiseWet(rnWet.getProgress() / 100f);
                    audio.setRnnoiseGate(rnGate.getProgress() / 100f);
                    int newOutput = outputSpinner.getSelectedItemPosition();
                    int newInput = inputSpinner.getSelectedItemPosition();
                    if (newInput == AndroidAudioEngine.INPUT_BT_CALL
                            && newOutput != AndroidAudioEngine.ROUTE_BT_CALL) {
                        // The Bluetooth microphone only exists on the SCO link;
                        // make the shown output match what will actually run.
                        newOutput = AndroidAudioEngine.ROUTE_BT_CALL;
                        outputSpinner.setSelection(newOutput);
                        Toast.makeText(this, R.string.bluetooth_mic_needs_call,
                                Toast.LENGTH_LONG).show();
                    }
                    boolean routeChanged = newOutput != audio.getOutputRoute()
                            || newInput != audio.getInputRoute()
                            || audio.isVoiceOptimization() != voiceOptimization.isChecked();
                    boolean rawChanged = audio.isRawMicrophone() != rawMicrophone.isChecked();
                    boolean bluetoothRoute = newOutput >= AndroidAudioEngine.ROUTE_BT_CALL
                            || newInput == AndroidAudioEngine.INPUT_BT_CALL;
                    audio.setOutputRoute(newOutput);
                    audio.setInputRoute(newInput);
                    audio.setVoiceOptimization(voiceOptimization.isChecked());
                    audio.setQqVoiceMode(qqVoice.isChecked());
                    audio.setRawMicrophone(rawMicrophone.isChecked());
                    getSharedPreferences("ts3", MODE_PRIVATE).edit()
                            .putBoolean("noiseSuppression", noiseSuppression.isChecked())
                            .putInt("rnnoiseWet", rnWet.getProgress())
                            .putInt("rnnoiseGate", rnGate.getProgress())
                            .putInt("micGain", micGain.getProgress())
                            .putInt("eqLow", Math.round(audio.getEqLowDb()))
                            .putInt("eqMid", Math.round(audio.getEqMidDb()))
                            .putInt("eqHigh", Math.round(audio.getEqHighDb()))
                            .putInt("audioOutputRoute", newOutput)
                            .putInt("audioInputRoute", newInput)
                            .putBoolean("voiceOptimization", voiceOptimization.isChecked())
                            .putBoolean("qqVoiceMode", qqVoice.isChecked())
                            .putBoolean("rawMicrophone", rawMicrophone.isChecked())
                            .apply();
                    if (bluetoothRoute) ensureBluetoothPermission();
                    if (rawChanged && microphoneWanted
                            && audio.isMicrophoneRunning()) {
                        audio.stopMicrophone();
                        startMicrophone();
                    }
                    if (routeChanged) audio.restartPlayback();
                    if (routeChanged && microphoneWanted && audio.isMicrophoneRunning()) {
                        audio.stopMicrophone();
                        startMicrophone();
                    }
                    boolean keepAliveNow = keepAliveBox.isChecked();
                    if (keepAliveNow != KeepAlive.isEnabled(RoomActivity.this)) {
                        KeepAlive.setEnabled(RoomActivity.this, keepAliveNow);
                        applyKeepScreenOn();
                        if (keepAliveNow) {
                            promptBatteryExemption();
                        } else {
                            // The old path owns capture again from now on.
                            acquireWifiLock();
                        }
                    }
                    String selected = english.isChecked() ? "en" : "zh";
                    String previous = AppLanguage.get(this);
                    AppLanguage.set(this, selected);
                    if (!previous.equals(selected)) recreate();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        avatarButton.setOnClickListener(view -> {
            settingsDialog.dismiss();
            pickAvatar();
        });
        settingsDialog.show();
    }

    /**
     * One EQ band row: a ±12 dB slider that applies live, so the change is audible
     * while dragging instead of only after OK.
     */
    private void addEqBand(LinearLayout parent, int titleRes, int band) {
        float value = band == 0 ? audio.getEqLowDb()
                : band == 1 ? audio.getEqMidDb() : audio.getEqHighDb();
        TextView label = new TextView(this);
        label.setText(getString(titleRes, Math.round(value)));
        parent.addView(label);
        SeekBar bar = new SeekBar(this);
        bar.setMax(24);
        bar.setProgress(Math.round(value) + 12);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float db = progress - 12;
                label.setText(getString(titleRes, Math.round(db)));
                if (band == 0) audio.setMicEq(db, audio.getEqMidDb(), audio.getEqHighDb());
                else if (band == 1) audio.setMicEq(audio.getEqLowDb(), db, audio.getEqHighDb());
                else audio.setMicEq(audio.getEqLowDb(), audio.getEqMidDb(), db);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        parent.addView(bar);
    }

    private void toggleSpeaker() {
        boolean muted = !voice.isSpeakerMuted();
        voice.setSpeakerMuted(muted);
        if (!muted) audio.startPlayback();
        updateSpeakerButton();
        if (eventSounds && sounds != null) {
            if (muted) sounds.speakerMuted();
            else sounds.speakerResumed();
        }
    }

    private void updateSpeakerButton() {
        boolean on = !voice.isSpeakerMuted();
        speakerButton.setImageResource(on ? R.drawable.ic_speaker : R.drawable.ic_speaker_off);
        speakerButton.setImageTintList(ColorStateList.valueOf(
                getColor(on ? R.color.text : R.color.danger)));
        speakerButton.setContentDescription(getString(on ? R.string.speaker_on : R.string.speaker_off));
    }

    private boolean hasMicrophonePermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasBluetoothPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureBluetoothPermission() {
        if (hasBluetoothPermission()) return;
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
    }

    private static int clampRoute(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_BLUETOOTH) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                Toast.makeText(this, R.string.bluetooth_denied, Toast.LENGTH_LONG).show();
            }
            // Re-open the streams so the newly allowed route is resolved now.
            audio.restartPlayback();
            if (microphoneWanted && audio.isMicrophoneRunning()) {
                audio.stopMicrophone();
                startMicrophone();
            }
            return;
        }
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (grantResults.length > 0
                    && grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.notification_denied, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != REQUEST_MICROPHONE) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startMicrophone();
        } else {
            microphoneWanted = false;
            voice.setMicrophoneMuted(true);
            updateMicrophoneButton();
            Toast.makeText(this, R.string.microphone_required,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void leave() {
        if (leaving) return;
        leaving = true;
        if (eventSounds && sounds != null) sounds.disconnected();
        KeepAlive.stop(this);
        session.setListener(null);
        audio.stopMicrophone();
        audio.stopPlayback();
        session.disconnect();
        // The prompt is about 0.95 s long; keep the activity (and SoundPool)
        // alive until it has played instead of cutting it off in onDestroy.
        talkHandler.postDelayed(() -> {
            if (!isFinishing()) finish();
        }, 1100L);
    }

    private static String messageOf(Throwable error) {
        if (error == null) return "unknown";
        String message = error.getMessage();
        return message == null || message.isEmpty() ? error.getClass().getSimpleName() : message;
    }
}
