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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Channel tree with each channel's members and avatars nested underneath. */
final class ChannelAdapter extends BaseAdapter {
    private static final int TYPE_CHANNEL = 0;
    private static final int TYPE_MEMBER = 1;

    private final LayoutInflater inflater;
    private final Context context;
    private final AvatarRepository avatars;
    private final List<ChannelRow> rows = new ArrayList<>();
    private final Map<Integer, Integer> channelNumbers = new HashMap<>();
    /** Client ids that are currently transmitting voice. */
    private Set<Integer> talking = Collections.emptySet();
    /** Channels with at least one talking member, derived from {@link #rows}. */
    private final Set<Integer> activeChannels = new HashSet<>();
    private int selfId;
    private int currentChannelId;

    ChannelAdapter(Context context, AvatarRepository avatars) {
        this.context = context;
        this.avatars = avatars;
        inflater = LayoutInflater.from(context);
    }

    void setRows(List<ChannelRow> newRows) {
        rows.clear();
        rows.addAll(newRows);
        channelNumbers.clear();
        int number = 0;
        for (ChannelRow row : rows) {
            if (!row.isMember() && !row.channel.isSpacer()) {
                channelNumbers.put(row.channel.id, ++number);
            }
        }
        rebuildActiveChannels();
        notifyDataSetChanged();
    }

    void setSelfId(int selfId) {
        this.selfId = selfId;
    }

    void setCurrentChannel(int channelId) {
        if (currentChannelId == channelId) return;
        currentChannelId = channelId;
        notifyDataSetChanged();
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
        TextView index = view.findViewById(R.id.channel_index);
        TextView name = view.findViewById(R.id.channel_name);
        TextView detail = view.findViewById(R.id.channel_detail);
        TextView meta = view.findViewById(R.id.channel_meta);
        View dot = view.findViewById(R.id.channel_dot);

        boolean spacer = row.channel.isSpacer();
        boolean isCurrent = row.channel.id == currentChannelId;
        boolean active = activeChannels.contains(row.channel.id);

        Integer number = channelNumbers.get(row.channel.id);
        index.setText(number == null ? "—" : String.format(java.util.Locale.ROOT, "%02d", number));
        index.setTextColor(context.getColor(isCurrent ? R.color.accent : R.color.muted_2));

        String raw = row.channel.name.isEmpty() ? ("#" + row.channel.id) : row.channel.name;
        CharSequence formatted = ChannelNameFormatter.format(raw, row.depth);
        name.setText(formatted);
        name.setTextColor(context.getColor(spacer ? R.color.muted
                : isCurrent ? R.color.accent : R.color.text));
        name.setMovementMethod(hasLink(formatted) ? LinkMovementMethod.getInstance() : null);

        // Green/acid bar: somebody inside this channel is talking right now.
        dot.setVisibility(active && !spacer ? View.VISIBLE : View.INVISIBLE);

        StringBuilder subtitle = new StringBuilder();
        if (!spacer) {
            int count = row.channel.memberCount;
            if (row.channel.maxClients > 0) {
                subtitle.append(context.getString(R.string.channel_people_max_format,
                        count, row.channel.maxClients));
            } else if (count > 0) {
                subtitle.append(context.getString(R.string.channel_people_format, count));
            }
            if (row.channel.password) {
                if (subtitle.length() > 0) subtitle.append(" · ");
                subtitle.append(context.getString(R.string.channel_locked));
            }
            if (row.channel.isDefault) {
                if (subtitle.length() > 0) subtitle.append(" · ");
                subtitle.append(context.getString(R.string.channel_default));
            }
            if (active) {
                if (subtitle.length() > 0) subtitle.append(" · ");
                subtitle.append(context.getString(R.string.channel_active));
            }
        }
        detail.setText(subtitle);
        detail.setVisibility(subtitle.length() == 0 ? View.GONE : View.VISIBLE);

        if (spacer || row.channel.memberCount <= 0) {
            meta.setVisibility(View.GONE);
        } else {
            meta.setVisibility(View.VISIBLE);
            meta.setText(String.valueOf(row.channel.memberCount));
            meta.setTextColor(context.getColor(isCurrent ? R.color.accent : R.color.muted));
        }
        view.setSelected(isCurrent);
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
        name.setTextColor(context.getColor(isTalking ? R.color.accent : R.color.text));
        name.setAlpha(member.away ? 0.55f : 1f);

        if (isTalking) {
            meta.setText(R.string.member_talking);
            meta.setTextColor(context.getColor(R.color.accent));
        } else {
            meta.setText(member.away ? R.string.member_away : R.string.member_online);
            meta.setTextColor(context.getColor(R.color.muted_2));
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