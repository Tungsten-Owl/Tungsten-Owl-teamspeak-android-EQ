package com.webspeak.ts3.core;

/** One connected client, kept current from client notifications. */
public final class MemberInfo {
    public int id;
    public int databaseId;
    public int channelId;
    public int channelGroupId;
    public String nickname = "";
    public String uniqueId = "";
    public String avatarKey = "";
    public String avatarHash = "";
    /**
     * HTTPS URL of the member's myTeamSpeak avatar, or empty.
     *
     * <p>TeamSpeak 6 clients upload their picture to the myTeamSpeak cloud and the
     * server advertises it as {@code client_myteamspeak_avatar = "<flag>,<url>"}.
     * Such a member has no {@link #avatarKey} at all — the channel-0 file area is
     * the TS3 mechanism — so reading only the file area leaves every TS6 client on
     * an initials avatar. This is the URL part, already unwrapped.
     */
    public String avatarUrl = "";
    public int type;
    public int[] serverGroups = new int[0];
    public boolean inputMuted;
    public boolean outputMuted;
    public boolean outputOnlyMuted;
    public boolean away;
    /**
     * True while the server reports this client actively transmitting voice
     * ({@code client_flag_talking}). This is the TS3 "who is talking now"
     * signal; do not confuse it with {@link #talker}.
     */
    public boolean talking;
    /** True when the client holds talker permission ({@code client_is_talker}). */
    public boolean talker;
    public boolean prioritySpeaker;
    public boolean channelCommander;
    public boolean recording;
    public String description = "";
}
