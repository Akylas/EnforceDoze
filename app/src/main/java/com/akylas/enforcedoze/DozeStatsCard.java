package com.akylas.enforcedoze;

/**
 * One row of the Doze stats list: the summary header, a day separator or a single Doze session.
 */
public class DozeStatsCard {
    public static final int TYPE_SUMMARY = 0;
    public static final int TYPE_DAY = 1;
    public static final int TYPE_SESSION = 2;

    public final int type;

    // TYPE_SUMMARY
    public String totalTime;
    public String sessions;
    public String drainPerHour;

    // TYPE_DAY
    public String day;

    // TYPE_SESSION
    public long startMs;
    public long endMs;
    public int drain;
    public boolean maintenance;

    private DozeStatsCard(int type) {
        this.type = type;
    }

    public static DozeStatsCard summary(String totalTime, String sessions, String drainPerHour) {
        DozeStatsCard card = new DozeStatsCard(TYPE_SUMMARY);
        card.totalTime = totalTime;
        card.sessions = sessions;
        card.drainPerHour = drainPerHour;
        return card;
    }

    public static DozeStatsCard day(String day) {
        DozeStatsCard card = new DozeStatsCard(TYPE_DAY);
        card.day = day;
        return card;
    }

    public static DozeStatsCard session(long startMs, long endMs, int drain, boolean maintenance) {
        DozeStatsCard card = new DozeStatsCard(TYPE_SESSION);
        card.startMs = startMs;
        card.endMs = endMs;
        card.drain = drain;
        card.maintenance = maintenance;
        return card;
    }
}
