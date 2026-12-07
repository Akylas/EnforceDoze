package com.akylas.enforcedoze;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * RecyclerView adapter for the Doze stats: summary header, day separators and session cards
 */
public class DozeStatsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    // sessions using at least this much battery get the warning treatment
    static final int HIGH_DRAIN_PERCENT = 3;

    private final List<DozeStatsCard> cards = new ArrayList<>();

    static class SummaryHolder extends RecyclerView.ViewHolder {
        final TextView totalTime, sessions, drainPerHour;

        SummaryHolder(@NonNull View itemView) {
            super(itemView);
            totalTime = itemView.findViewById(R.id.summaryTotalTime);
            sessions = itemView.findViewById(R.id.summarySessions);
            drainPerHour = itemView.findViewById(R.id.summaryDrainPerHour);
        }
    }

    static class DayHolder extends RecyclerView.ViewHolder {
        final TextView day;

        DayHolder(@NonNull View itemView) {
            super(itemView);
            day = itemView.findViewById(R.id.dayHeader);
        }
    }

    static class SessionHolder extends RecyclerView.ViewHolder {
        final View iconBackground;
        final ImageView icon;
        final TextView title, subtitle, drain;

        SessionHolder(@NonNull View itemView) {
            super(itemView);
            iconBackground = itemView.findViewById(R.id.iconBackground);
            icon = itemView.findViewById(R.id.icon);
            title = itemView.findViewById(R.id.title);
            subtitle = itemView.findViewById(R.id.subtitle);
            drain = itemView.findViewById(R.id.drain);
        }
    }

    @Override
    public int getItemViewType(int position) {
        return cards.get(position).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (viewType) {
            case DozeStatsCard.TYPE_SUMMARY:
                return new SummaryHolder(inflater.inflate(R.layout.list_item_doze_summary, parent, false));
            case DozeStatsCard.TYPE_DAY:
                return new DayHolder(inflater.inflate(R.layout.list_item_doze_day_header, parent, false));
            default:
                return new SessionHolder(inflater.inflate(R.layout.list_item_doze_session, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        DozeStatsCard card = cards.get(position);
        if (holder instanceof SummaryHolder) {
            SummaryHolder h = (SummaryHolder) holder;
            h.totalTime.setText(card.totalTime);
            h.sessions.setText(card.sessions);
            h.drainPerHour.setText(card.drainPerHour);
        } else if (holder instanceof DayHolder) {
            ((DayHolder) holder).day.setText(card.day);
        } else {
            bindSession((SessionHolder) holder, card);
        }
    }

    private void bindSession(SessionHolder h, DozeStatsCard card) {
        Context context = h.itemView.getContext();
        boolean high = card.drain >= HIGH_DRAIN_PERCENT;

        int containerAttr = high ? com.google.android.material.R.attr.colorErrorContainer
                : com.google.android.material.R.attr.colorSecondaryContainer;
        int onContainerAttr = high ? com.google.android.material.R.attr.colorOnErrorContainer
                : com.google.android.material.R.attr.colorOnSecondaryContainer;
        int container = MaterialColors.getColor(context, containerAttr, 0);
        int onContainer = MaterialColors.getColor(context, onContainerAttr, 0);

        h.iconBackground.setBackgroundTintList(ColorStateList.valueOf(container));
        h.icon.setImageResource(high ? R.drawable.ic_warning_24dp : R.drawable.ic_bolt_24dp);
        h.icon.setImageTintList(ColorStateList.valueOf(onContainer));
        h.drain.setText(card.drain > 0 ? context.getString(R.string.stats_drain_percent, card.drain) : context.getString(R.string.stats_drain_none));
        h.drain.setTextColor(high ? onContainer : MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0));

        String duration = formatDuration(context, card.endMs - card.startMs);
        h.title.setText(card.maintenance ? context.getString(R.string.stats_maintenance_title, duration) : duration);
        h.subtitle.setText(formatRange(context, card.startMs, card.endMs));

        // maintenance windows are secondary: outlined and quieter than real doze sessions
        com.google.android.material.card.MaterialCardView cardView = (com.google.android.material.card.MaterialCardView) h.itemView;
        cardView.setStrokeWidth(card.maintenance ? (int) (context.getResources().getDisplayMetrics().density) : 0);
        cardView.setStrokeColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0));
        cardView.setCardBackgroundColor(card.maintenance
                ? MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, 0)
                : MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceVariant, 0));
        h.itemView.setContentDescription(context.getString(R.string.stats_session_description,
                h.title.getText(), h.subtitle.getText(), card.drain));
    }

    static String formatDuration(Context context, long ms) {
        long totalMinutes = Math.max(0, ms) / 60000;
        long days = totalMinutes / (24 * 60);
        long hours = (totalMinutes / 60) % 24;
        long minutes = totalMinutes % 60;
        if (days > 0) {
            return context.getString(R.string.stats_duration_days_hours, days, hours);
        } else if (hours > 0) {
            return context.getString(R.string.stats_duration_hours_minutes, hours, minutes);
        } else if (totalMinutes > 0) {
            return context.getString(R.string.stats_duration_minutes, minutes);
        }
        return context.getString(R.string.stats_duration_under_minute);
    }

    static String formatRange(Context context, long startMs, long endMs) {
        java.text.DateFormat time = DateFormat.getTimeFormat(context);
        String start = time.format(new Date(startMs));
        String end = time.format(new Date(endMs));
        if (!sameDay(startMs, endMs)) {
            end = end + " (" + DateUtils.formatDateTime(context, endMs, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL) + ")";
        }
        return start + " – " + end;
    }

    static boolean sameDay(long a, long b) {
        java.util.Calendar ca = java.util.Calendar.getInstance();
        java.util.Calendar cb = java.util.Calendar.getInstance();
        ca.setTimeInMillis(a);
        cb.setTimeInMillis(b);
        return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR)
                && ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR);
    }

    @Override
    public int getItemCount() {
        return cards.size();
    }

    public void addCard(DozeStatsCard card) {
        cards.add(card);
        notifyItemInserted(cards.size() - 1);
    }

    public void clearAll() {
        int size = cards.size();
        cards.clear();
        notifyItemRangeRemoved(0, size);
    }
}
