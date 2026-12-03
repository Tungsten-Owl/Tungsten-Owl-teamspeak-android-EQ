package com.webspeak.ts3;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.webspeak.ts3.core.SessionEvent;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Session log as a dense, level-tagged event table. */
final class EventAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final Context context;
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
    private final List<SessionEvent> rows = new ArrayList<>();

    EventAdapter(Context context) {
        this.context = context;
        inflater = LayoutInflater.from(context);
    }

    void add(SessionEvent event) {
        rows.add(event);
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
    public SessionEvent getItem(int position) {
        return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) view = inflater.inflate(R.layout.row_event, parent, false);
        SessionEvent event = rows.get(position);
        TextView timeView = view.findViewById(R.id.event_time);
        TextView level = view.findViewById(R.id.event_level);
        TextView line = view.findViewById(R.id.event_line);

        timeView.setText(time.format(new Date(event.timestamp)));
        line.setText(event.text);
        if (event.level == SessionEvent.ERROR) {
            level.setText("ERR");
            level.setTextColor(context.getColor(R.color.danger));
            level.setBackgroundResource(R.drawable.bg_level_err);
            line.setTextColor(context.getColor(R.color.danger));
        } else if (event.level == SessionEvent.WARNING) {
            level.setText("WARN");
            level.setTextColor(context.getColor(R.color.warning));
            level.setBackgroundResource(R.drawable.bg_level_warn);
            line.setTextColor(context.getColor(R.color.warning));
        } else {
            level.setText("INFO");
            level.setTextColor(context.getColor(R.color.accent_deep));
            level.setBackgroundResource(R.drawable.bg_level_info);
            line.setTextColor(context.getColor(R.color.text));
        }
        return view;
    }
}
