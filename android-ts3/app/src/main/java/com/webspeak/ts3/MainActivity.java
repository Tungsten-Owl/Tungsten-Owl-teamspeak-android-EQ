package com.webspeak.ts3;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.webspeak.ts3.core.SessionEvent;
import com.webspeak.ts3.core.Ts3Config;
import com.webspeak.ts3.core.Ts3Identity;
import com.webspeak.ts3.core.Ts3Session;

/** Connection form for a direct TeamSpeak 3 server. */
public final class MainActivity extends BaseActivity {
    private static final String PREFS = "ts3";

    private EditText hostField;
    private EditText portField;
    private EditText nicknameField;
    private EditText passwordField;
    private EditText channelField;
    private EditText tokenField;
    private EditText relayHostField;
    private EditText relayPortField;
    private EditText relayTokenField;
    private EditText identityField;
    private Button connectButton;
    private Button generateButton;
    private Button languageButton;
    private TextView statusView;
    private ProgressBar connectProgress;
    private View advancedContent;
    private ImageView advancedArrow;

    private SharedPreferences preferences;
    private Ts3Session session;
    private volatile boolean connecting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        // Same edge-to-edge handling as the room and the about page: on a window
        // that already fits the system bars the inset is 0, so this is a no-op.
        View mainRoot = findViewById(R.id.main_root);
        mainRoot.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0,
                    insets.getSystemWindowInsetBottom());
            return insets;
        });
        mainRoot.requestApplyInsets();

        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        session = Ts3App.get().session();

        hostField = findViewById(R.id.main_host);
        portField = findViewById(R.id.main_port);
        nicknameField = findViewById(R.id.main_nickname);
        // Fixed prefix shown next to the field; the field itself only holds the name.
        ((TextView) findViewById(R.id.main_nickname_tag)).setText(Names.ANDROID_TAG);
        passwordField = findViewById(R.id.main_password);
        channelField = findViewById(R.id.main_channel);
        tokenField = findViewById(R.id.main_token);
        relayHostField = findViewById(R.id.main_relay_host);
        relayPortField = findViewById(R.id.main_relay_port);
        relayTokenField = findViewById(R.id.main_relay_token);
        identityField = findViewById(R.id.main_identity);
        connectButton = findViewById(R.id.main_connect);
        generateButton = findViewById(R.id.main_generate);
        languageButton = findViewById(R.id.main_language);
        statusView = findViewById(R.id.main_status);
        connectProgress = findViewById(R.id.main_progress);
        updateLanguageButton();
        languageButton.setOnClickListener(view -> {
            AppLanguage.set(this, "en".equals(AppLanguage.get(this)) ? "zh" : "en");
            recreate();
        });

        hostField.setText(preferences.getString("host", ""));
        portField.setText(Integer.toString(preferences.getInt("port", 9987)));
        // First run: a random nickname, so two fresh installs do not arrive with the
        // same name. The value is stored immediately, so it stays stable afterwards.
        String savedNickname = preferences.getString("nickname", null);
        if (savedNickname == null || savedNickname.trim().isEmpty()) {
            savedNickname = randomNickname();
            preferences.edit().putString("nickname", savedNickname).apply();
        }
        nicknameField.setText(savedNickname);
        channelField.setText(preferences.getString("channel", ""));
        tokenField.setText(preferences.getString("token", ""));
        relayHostField.setText(preferences.getString("relayHost", ""));
        int savedRelayPort = preferences.getInt("relayPort", 40000);
        relayPortField.setText(Integer.toString(savedRelayPort <= 0 ? 40000 : savedRelayPort));
        relayTokenField.setText(preferences.getString("relayToken", ""));
        identityField.setText(preferences.getString("identity", ""));

        advancedContent = findViewById(R.id.main_advanced_content);
        advancedArrow = findViewById(R.id.main_advanced_arrow);
        findViewById(R.id.main_advanced_toggle).setOnClickListener(view -> {
            boolean open = advancedContent.getVisibility() != View.VISIBLE;
            advancedContent.setVisibility(open ? View.VISIBLE : View.GONE);
            advancedArrow.animate().rotation(open ? 180f : 0f).setDuration(180L).start();
        });

        connectButton.setOnClickListener(view -> connect());
        generateButton.setOnClickListener(view -> confirmNewIdentity(1));
        View aboutEntry = findViewById(R.id.main_about);
        aboutEntry.setOnClickListener(view -> startActivity(new Intent(this, AboutActivity.class)
                .putExtra(AboutActivity.EXTRA_GATE, false)));

        if (session.isConnected()) {
            startActivity(new Intent(this, RoomActivity.class));
        }
    }

    /** Three explicit confirmations before an identity is replaced. */
    private void confirmNewIdentity(int step) {
        int title;
        int message;
        int positive;
        if (step == 1) {
            title = R.string.identity_confirm_title_1;
            message = R.string.identity_confirm_message_1;
            positive = R.string.identity_confirm_continue;
        } else if (step == 2) {
            title = R.string.identity_confirm_title_2;
            message = R.string.identity_confirm_message_2;
            positive = R.string.identity_confirm_continue;
        } else {
            title = R.string.identity_confirm_title_3;
            message = R.string.identity_confirm_message_3;
            positive = R.string.identity_confirm_generate;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positive, (inner, which) -> {
                    if (step < 3) confirmNewIdentity(step + 1);
                    else generateIdentity();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(shown -> {
            Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (confirm != null) confirm.setTextColor(getColor(R.color.danger));
        });
        dialog.show();
    }

    /** Fresh-install nickname; the [Android] tag is added separately on connect. */
    private String randomNickname() {
        return getString(R.string.random_nickname, 1000 + new java.util.Random().nextInt(9000));
    }

    private void connect() {
        try {
            connectInternal();
        } catch (Throwable error) {
            connecting = false;
            if (connectButton != null) {
                connectButton.setEnabled(true);
                connectButton.setText(R.string.connect);
            }
            if (generateButton != null) generateButton.setEnabled(true);
            if (connectProgress != null) connectProgress.setVisibility(View.GONE);
            String detail = error.getMessage();
            if (detail == null || detail.isEmpty()) detail = error.getClass().getSimpleName();
            if (statusView != null) {
                statusView.setTextColor(getColor(R.color.danger));
                statusView.setText(getString(R.string.connection_failed_status, detail));
            }
            Toast.makeText(this, getString(R.string.connection_failed_status, detail),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void connectInternal() {
        if (connecting) return;
        String host = hostField.getText().toString().trim();
        if (host.isEmpty()) {
            statusView.setTextColor(getColor(R.color.danger));
            statusView.setText(R.string.enter_host);
            Toast.makeText(this, R.string.enter_host, Toast.LENGTH_SHORT).show();
            hostField.requestFocus();
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portField.getText().toString().trim());
        } catch (NumberFormatException error) {
            port = 9987;
        }
        if (port < 1 || port > 65535) port = 9987;
        final int finalPort = port;
        // The [Android] tag is ours, never the user's: whatever was typed is
        // normalised back to the bare nickname here, and the tag is added only to
        // the name the session registers with.
        String nickname = Names.withoutTag(nicknameField.getText().toString());
        if (nickname.isEmpty()) nickname = randomNickname();
        final String finalNickname = nickname;
        String relayHost = relayHostField.getText().toString().trim();
        int relayPort;
        try {
            relayPort = Integer.parseInt(relayPortField.getText().toString().trim());
        } catch (NumberFormatException error) {
            relayPort = 40000;
        }
        if (relayHost.isEmpty()) {
            relayPort = 0;
        } else if (relayPort < 1 || relayPort > 65535) {
            relayPort = 40000;
        }
        final int finalRelayPort = relayPort;
        final String relayToken = relayTokenField.getText().toString().trim();

        preferences.edit()
                .putString("host", host)
                .putInt("port", finalPort)
                .putString("nickname", finalNickname)
                .putString("channel", channelField.getText().toString().trim())
                .putString("token", tokenField.getText().toString().trim())
                .putString("relayHost", relayHost)
                .putInt("relayPort", finalRelayPort)
                .putString("relayToken", relayToken)
                .putString("identity", identityField.getText().toString().trim())
                .apply();

        final Ts3Config config = new Ts3Config(
                host,
                finalPort,
                Names.withTag(finalNickname),
                passwordField.getText().toString(),
                channelField.getText().toString().trim(),
                tokenField.getText().toString().trim(),
                identityField.getText().toString(),
                relayHost,
                finalRelayPort,
                relayToken
        );

        connecting = true;
        connectButton.setEnabled(false);
        generateButton.setEnabled(false);
        connectButton.setText(R.string.connect_busy);
        connectProgress.setVisibility(View.VISIBLE);
        statusView.setTextColor(getColor(R.color.text));
        String connectingText = relayHost.isEmpty()
                ? getString(R.string.connecting_status, host, finalPort)
                : getString(R.string.connecting_relay_status, relayHost, host, finalPort);
        statusView.setText(connectingText);

        session.setListener(new Ts3Session.Listener() {
            @Override
            public void onStateChanged(Ts3Session.State state, String detail) {
                runOnUiThread(() -> statusView.setText(state + ": " + detail));
            }

            @Override
            public void onDirectoryChanged() {
            }

            @Override
            public void onChatMessage(com.webspeak.ts3.core.ChatMessage message) {
            }

            @Override
            public void onSessionEvent(SessionEvent event) {
                runOnUiThread(() -> statusView.setText(event.text));
            }
        });

        new Thread(() -> {
            try {
                session.connect(config);
                String saved = session.getIdentityText();
                if (saved != null && !saved.isEmpty()) {
                    preferences.edit().putString("identity", saved).apply();
                }
                runOnUiThread(() -> {
                    connecting = false;
                    connectButton.setEnabled(true);
                    generateButton.setEnabled(true);
                    connectButton.setText(R.string.connect);
                    connectProgress.setVisibility(View.GONE);
                    statusView.setTextColor(getColor(R.color.accent));
                    statusView.setText(R.string.connected_status);
                    startActivity(new Intent(MainActivity.this, RoomActivity.class));
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    connecting = false;
                    connectButton.setEnabled(true);
                    generateButton.setEnabled(true);
                    connectButton.setText(R.string.connect);
                    connectProgress.setVisibility(View.GONE);
                    String message = error.getMessage();
                    String detail = message == null || message.isEmpty()
                            ? error.getClass().getSimpleName() : message;
                    statusView.setTextColor(getColor(R.color.danger));
                    statusView.setText(getString(R.string.connection_failed_status, detail));
                    Toast.makeText(MainActivity.this,
                            getString(R.string.connection_failed_status, detail),
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "ts3-connect").start();
    }

    private void updateLanguageButton() {
        boolean english = "en".equals(AppLanguage.get(this));
        SpannableStringBuilder label = new SpannableStringBuilder("中文/EN");
        label.setSpan(new ForegroundColorSpan(getColor(
                        english ? R.color.muted : R.color.accent)),
                0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new ForegroundColorSpan(getColor(
                        english ? R.color.accent : R.color.muted)),
                3, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        languageButton.setText(label);
        languageButton.setContentDescription(getString(R.string.language));
    }

    private void generateIdentity() {        generateButton.setEnabled(false);
        statusView.setText(R.string.generating_identity);
        new Thread(() -> {
            try {
                final String identity = Ts3Identity.generate(Ts3Identity.DEFAULT_SECURITY_LEVEL);
                runOnUiThread(() -> {
                    identityField.setText(identity);
                    if (advancedContent.getVisibility() != View.VISIBLE) {
                        advancedContent.setVisibility(View.VISIBLE);
                        advancedArrow.animate().rotation(180f).setDuration(180L).start();
                    }
                    statusView.setText(R.string.identity_generated);
                    generateButton.setEnabled(true);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    statusView.setText(getString(R.string.identity_failed, String.valueOf(error)));
                    generateButton.setEnabled(true);
                });
            }
        }, "ts3-identity").start();
    }
}
