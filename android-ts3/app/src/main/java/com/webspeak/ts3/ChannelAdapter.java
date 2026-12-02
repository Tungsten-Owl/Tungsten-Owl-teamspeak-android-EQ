package com.webspeak.ts3;

import android.content.Context;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.webspeak.ts3.core.MemberInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Channel tree with each channel's members and avatars nested underneath. */
final class ChannelAdapter extends BaseAdapter {
    private static final int TYPE_CHANNEL = 0;
    private static final int TYPE_MEMBER = 1;

    private final LayoutInflater inflater;
    private final Context context;
    private final AvatarRepository avatars;
    private final List<ChannelRow> rows = new ArrayList<>();
    /** Client ids that are currently transmitting voice. */
    private Set<Integer> talking = Collections.emptySet();
    /** Channels with at least one talking member, derived from {@link #rows}. */
    private final Set<Integer> activeChannels = new HashSet<>();
    private int selfId;

    ChannelAdapter(Context context, AvatarRepository avatars) {
        this.context = context;
        this.avatars = avatars;
        inflater = LayoutInflater.from(context);
    }

    void setRows(List<ChannelRow> newRows) {
        rows.clear();
        rows.addAll(newRows);
        rebuildActiveChannels();
        notifyDataSetChanged();
    }

    void setSelfId(int selfId) {
        this.selfId = selfId;
    }

    /**
     * Updates the speaking indicator. Called from the room's talk poller only
     * when the set actually changed, so the notify cost stays proportional to
     * real talk start/stop transitions.
     */
    void setTalking(Set<Integer> talkingIds) {
        talking = talkingIds == null ? Collections.<Integer>emptySet() : talkingIds;
        rebuildActiveChannels();
        notifyDataSetChanged();
    }

    private void rebuildActiveChannels() {
        activeChannels.clear();
        for (ChannelRow row : rows) {
            if (row.isMember() && talking.contains(row.member.id)) {
                activeChannels.add(row.channel.id);
            }
        }
    }

    @Override
    public int getCount() {
        return rows.size();
    }

    @Override
    public ChannelRow getItem(int position) {
        return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
        ChannelRow row = rows.get(position);
        return row.isMember() ? row.member.id : row.channel.id;
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).isMember() ? TYPE_MEMBER : TYPE_CHANNEL;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ChannelRow row = rows.get(position);
        if (row.isMember()) return memberView(row.member, convertView, parent);
        return channelView(row, convertView, parent);
    }

    private View channelView(ChannelRow row, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) view = inflater.inflate(R.layout.row_channel, parent, false);
        TextView name = view.findViewById(R.id.channel_name);
        TextView meta = view.findViewById(R.id.channel_meta);
        View dot = view.findViewById(R.id.channel_dot);
        String raw = row.channel.name.isEmpty() ? ("#" + row.channel.id) : row.channel.name;
        boolean spacer = row.channel.isSpacer();
        if (row.channel.password) raw = "🔒 " + raw;
        if (row.channel.isDefault && !spacer) raw = "* " + raw;
        CharSequence formatted = ChannelNameFormatter.format(raw, row.depth);
        name.setText(formatted);
        name.setTextColor(context.getColor(spacer ? R.color.muted : R.color.text));
        name.setMovementMethod(hasLink(formatted) ? LinkMovementMethod.getInstance() : null);
        // Green dot: somebody inside this channel is talking right now.
        dot.setVisibility(activeChannels.contains(row.channel.id)
                ? View.VISIBLE : View.INVISIBLE);
        if (spacer || row.channel.memberCount <= 0) {
            meta.setVisibility(View.GONE);
        } else {
            meta.setVisibility(View.VISIBLE);
            meta.setText(String.valueOf(row.channel.memberCount));
        }
        return view;
    }

    private View memberView(MemberInfo member, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = inflater.inflate(R.layout.row_channel_member, parent, false);
        }
        ImageView avatar = view.findViewById(R.id.channel_member_avatar);
        View ring = view.findViewById(R.id.channel_member_avatar_ring);
        TextView name = view.findViewById(R.id.channel_member_name);
        TextView meta = view.findViewById(R.id.channel_member_meta);
        TextView self = view.findViewById(R.id.channel_member_self);
        TextView talkingBadge = view.findViewById(R.id.channel_member_talking);
        TextView mutedBadge = view.findViewById(R.id.channel_member_muted);

        avatar.setImageBitmap(avatars.avatarFor(member));
        boolean isTalking = talking.contains(member.id);
        ring.setVisibility(isTalking ? View.VISIBLE : View.GONE);
        talkingBadge.setVisibility(isTalking ? View.VISIBLE : View.GONE);

        name.setText(member.nickname.isEmpty()
                ? context.getString(R.string.client_fallback, member.id) : member.nickname);
        name.setTextColor(context.getColor(isTalking ? R.color.talking : R.color.text));
        name.setAlpha(member.away ? 0.55f : 1f);

        if (isTalking) {
            meta.setText(R.string.member_talking);
            meta.setTextColor(context.getColor(R.color.talking));
        } else {
            meta.setText(member.away ? R.string.member_away : R.string.member_online);
            meta.setTextColor(context.getColor(R.color.muted));
        }

        boolean micMuted = member.inputMuted;
        mutedBadge.setVisibility(!isTalking && micMuted ? View.VISIBLE : View.GONE);
        self.setVisibility(member.id == selfId ? View.VISIBLE : View.GONE);
        return view;
    }

    private boolean hasLink(CharSequence text) {
        if (!(text instanceof Spanned)) return false;
        return ((Spanned) text).getSpans(0, text.length(), URLSpan.class).length > 0;
    }
}
