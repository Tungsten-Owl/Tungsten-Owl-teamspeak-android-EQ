package com.webspeak.ts3;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.webspeak.ts3.core.ChannelInfo;
import com.webspeak.ts3.core.MemberInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Channel members with their current channel, avatar and voice flags. */
final class MemberAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final Context context;
    private final AvatarRepository avatars;
    private final List<MemberInfo> all = new ArrayList<>();
    private final List<MemberInfo> rows = new ArrayList<>();
    private final Map<Integer, String> channelNames = new HashMap<>();
    static final int FILTER_ALL = 0;
    static final int FILTER_TALKING = 1;
    static final int FILTER_MUTED = 2;
    private int filter = FILTER_ALL;
    /** Client ids that are currently transmitting voice. */
    private Set<Integer> talking = Collections.emptySet();
    private int selfId;

    MemberAdapter(Context context, AvatarRepository avatars) {
        this.context = context;
        this.avatars = avatars;
        inflater = LayoutInflater.from(context);
    }

    void setData(List<MemberInfo> members, List<ChannelInfo> channels, int selfId) {
        all.clear();
        all.addAll(members);
        channelNames.clear();
        for (ChannelInfo channel : channels) channelNames.put(channel.id, channel.name);
        this.selfId = selfId;
        applyFilter();
        notifyDataSetChanged();
    }

    /** Updates the speaking indicator; see {@link ChannelAdapter#setTalking}. */
    void setTalking(Set<Integer> talkingIds) {
        talking = talkingIds == null ? Collections.<Integer>emptySet() : talkingIds;
        applyFilter();
        notifyDataSetChanged();
    }

    void setFilter(int mode) {
        if (filter == mode) return;
        filter = mode;
        applyFilter();
        notifyDataSetChanged();
    }

    private void applyFilter() {
        rows.clear();
        for (MemberInfo member : all) {
            if (filter == FILTER_TALKING && !talking.contains(member.id)) continue;
            if (filter == FILTER_MUTED && !member.inputMuted) continue;
            rows.add(member);
        }
        rows.sort((left, right) -> {
            int channel = Integer.compare(left.channelId, right.channelId);
            return channel != 0 ? channel : left.nickname.compareToIgnoreCase(right.nickname);
        });
    }

    @Override
    public int getCount() {
        return rows.size();
    }

    @Override
    public MemberInfo getItem(int position) {
        return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
        return rows.get(position).id;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) view = inflater.inflate(R.layout.row_member, parent, false);
        MemberInfo member = rows.get(position);
        TextView index = view.findViewById(R.id.member_index);
        ImageView avatar = view.findViewById(R.id.member_avatar);
        View ring = view.findViewById(R.id.member_avatar_ring);
        TextView name = view.findViewById(R.id.member_name);
        TextView meta = view.findViewById(R.id.member_meta);
        TextView self = view.findViewById(R.id.member_self);
        TextView talkingBadge = view.findViewById(R.id.member_talking);
        TextView mutedBadge = view.findViewById(R.id.member_muted);

        index.setText(String.format(java.util.Locale.ROOT, "%02d", position + 1));
        avatar.setImageBitmap(avatars.avatarFor(member));
        boolean isTalking = talking.contains(member.id);
        ring.setVisibility(isTalking ? View.VISIBLE : View.GONE);
        talkingBadge.setVisibility(isTalking ? View.VISIBLE : View.GONE);
        mutedBadge.setVisibility(!isTalking && member.inputMuted ? View.VISIBLE : View.GONE);
        self.setVisibility(member.id == selfId ? View.VISIBLE : View.GONE);

        name.setText(member.nickname.isEmpty()
                ? context.getString(R.string.client_fallback, member.id) : member.nickname);
        name.setTextColor(context.getColor(isTalking ? R.color.accent : R.color.text));
        name.setAlpha(member.away ? 0.55f : 1f);
        index.setTextColor(context.getColor(isTalking ? R.color.accent : R.color.muted_2));

        StringBuilder label = new StringBuilder();
        String channel = channelNames.get(member.channelId);
        label.append(channel == null
                ? context.getString(R.string.channel_fallback, member.channelId) : channel);
        if (member.type == 1) label.append(" · query");
        if (isTalking) {
            label.append(" · ").append(context.getString(R.string.member_talking));
        } else {
            if (member.outputMuted || member.outputOnlyMuted) {
                label.append(" · ").append(context.getString(R.string.flag_out_muted));
            }
            if (member.inputMuted) {
                label.append(" · ").append(context.getString(R.string.flag_in_muted));
            }
            if (member.away) label.append(" · ").append(context.getString(R.string.flag_away));
        }
        if (member.prioritySpeaker) {
            label.append(" · ").append(context.getString(R.string.flag_priority));
        }
        if (member.talker) label.append(" · ").append(context.getString(R.string.flag_talker));
        meta.setText(label.toString());
        meta.setTextColor(context.getColor(isTalking ? R.color.accent : R.color.muted));
        view.setSelected(isTalking);
        return view;
    }
}