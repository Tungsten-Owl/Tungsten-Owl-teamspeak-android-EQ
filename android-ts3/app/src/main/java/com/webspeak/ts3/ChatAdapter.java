package com.webspeak.ts3;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.webspeak.ts3.core.ChatMessage;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Chat history as a compact message log: time, sender, target, body. */
final class ChatAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final Context context;
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final List<ChatMessage> rows = new ArrayList<>();
    private final AvatarRepository avatars;

    ChatAdapter(Context context, AvatarRepository avatars) {
        this.context = context;
        inflater = LayoutInflater.from(context);
        this.avatars = avatars;
    }

    void add(ChatMessage message) {
        rows.add(message);
        while (rows.size() > 300) rows.remove(0);
        notifyDataSetChanged();
    }

    void clear() {
        rows.clear();
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return rows.size();
    }

    @Override
    public ChatMessage getItem(int position) {
        return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) view = inflater.inflate(R.layout.row_chat, parent, false);
        ChatMessage message = rows.get(position);
        ImageView avatar = view.findViewById(R.id.chat_avatar);
        TextView name = view.findViewById(R.id.chat_name);
        TextView timeView = view.findViewById(R.id.chat_time);
        TextView tag = view.findViewById(R.id.chat_tag);
        TextView line = view.findViewById(R.id.chat_line);

        avatar.setImageBitmap(avatars.avatarFor(message));
        String sender = message.outgoing ? context.getString(R.string.chat_you)
                : (message.invokerName.isEmpty()
                ? context.getString(R.string.client_fallback, message.invokerId)
                : message.invokerName);
        name.setText(sender);
        name.setTextColor(context.getColor(message.outgoing ? R.color.accent : R.color.text));
        timeView.setText(time.format(new Date(message.timestamp)));
        tag.setText(message.targetLabel().toUpperCase(Locale.ROOT));
        line.setText(message.message);
        view.setActivated(message.outgoing);
        return view;
    }
}
