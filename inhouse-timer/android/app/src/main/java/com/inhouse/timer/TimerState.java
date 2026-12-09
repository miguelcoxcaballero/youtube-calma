package com.inhouse.timer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * The whole app state, shared by the page (assets/web/index.html), the widget,
 * the notification and the foreground service. Same JSON as the page:
 * { v:3, entries:[{id,kind,label,sec,at,manual}], run:{kind,label,started}|null, screenOff }
 * "at" is when an entry ended (ms). The balance of a day is away ("out") minus study,
 * in seconds: positive = study still owed, negative = credit. It returns to zero at 00:00;
 * a run that crosses midnight is split so each day keeps its own part (same rule as
 * Core.normalize in the page).
 */
final class TimerState {
    static final String OUT = "out";
    static final String STUDY = "study";

    static final class Entry {
        String id;
        String kind;
        String label;
        long sec;
        long at;
        boolean manual;
    }

    static final class Run {
        String kind;
        String label;
        long started;
    }

    final List<Entry> entries = new ArrayList<>();
    Run run;
    boolean screenOff = true;

    private static final SecureRandom RANDOM = new SecureRandom();

    static TimerState parse(String json) {
        TimerState state = new TimerState();
        if (json == null || json.isEmpty()) return state;
        try {
            JSONObject root = new JSONObject(json);
            JSONArray list = root.optJSONArray("entries");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o == null) continue;
                    String kind = o.optString("kind");
                    if (!OUT.equals(kind) && !STUDY.equals(kind)) continue;
                    Entry e = new Entry();
                    e.id = o.optString("id", newId());
                    e.kind = kind;
                    e.label = o.optString("label", "");
                    e.sec = Math.max(0, o.optLong("sec"));
                    e.at = o.optLong("at");
                    e.manual = o.optBoolean("manual");
                    state.entries.add(e);
                }
            }
            JSONObject r = root.optJSONObject("run");
            if (r != null && (OUT.equals(r.optString("kind")) || STUDY.equals(r.optString("kind")))) {
                Run run = new Run();
                run.kind = r.optString("kind");
                run.label = r.isNull("label") ? null : r.optString("label", null);
                run.started = r.optLong("started");
                state.run = run;
            }
            state.screenOff = root.optBoolean("screenOff", true);
        } catch (JSONException ignored) {
            // A damaged state starts empty rather than crashing the widget.
        }
        return state;
    }

    String toJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("v", 3);
            JSONArray list = new JSONArray();
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("kind", e.kind);
                o.put("label", e.label == null ? "" : e.label);
                o.put("sec", e.sec);
                o.put("at", e.at);
                o.put("manual", e.manual);
                list.put(o);
            }
            root.put("entries", list);
            if (run != null) {
                JSONObject r = new JSONObject();
                r.put("kind", run.kind);
                r.put("label", run.label == null ? JSONObject.NULL : run.label);
                r.put("started", run.started);
                root.put("run", r);
            } else {
                root.put("run", JSONObject.NULL);
            }
            root.put("screenOff", screenOff);
            return root.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static long dayStart(long ts) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static long nextMidnight(long ts) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dayStart(ts));
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    /** Runs shorter than a minute are not kept in the day's log (same rule as the page). */
    static final long MIN_SEC = 60;

    /** Splits a run that started on an earlier day. Returns true if anything changed. */
    boolean normalize(long now) {
        boolean changed = entries.removeIf(e -> !e.manual && e.sec < MIN_SEC);
        if (run == null) return changed;
        while (dayStart(run.started) < dayStart(now)) {
            long mid = nextMidnight(run.started);
            long sec = Math.round((mid - run.started) / 1000.0);
            if (sec >= MIN_SEC) entries.add(entry(run.kind, run.label, sec, mid - 1, false));
            run.started = mid;
            changed = true;
        }
        return changed;
    }

    /** Seconds of study and away today, the running part included: {study, out}. */
    long[] today(long now) {
        long start = dayStart(now);
        long end = nextMidnight(now);
        long study = 0;
        long out = 0;
        for (Entry e : entries) {
            if (e.at < start || e.at >= end) continue;
            if (STUDY.equals(e.kind)) study += e.sec; else out += e.sec;
        }
        if (run != null) {
            long el = elapsed(now);
            if (STUDY.equals(run.kind)) study += el; else out += el;
        }
        return new long[]{study, out};
    }

    long elapsed(long now) {
        if (run == null) return 0;
        return Math.max(0, (now - Math.max(run.started, dayStart(now))) / 1000);
    }

    /** Today's balance in seconds: positive = study owed, negative = credit. */
    long balance(long now) {
        long[] t = today(now);
        return t[1] - t[0];
    }

    /** +1 while away runs, -1 while study runs, 0 when paused. */
    int direction() {
        if (run == null) return 0;
        return OUT.equals(run.kind) ? 1 : -1;
    }

    /** Ms until the running balance crosses zero, or -1 if it never will. */
    long msToZero(long now) {
        int dir = direction();
        long b = balance(now);
        if (dir == 0 || b == 0 || Long.signum(b) == dir) return -1;
        return Math.abs(b) * 1000L;
    }

    Entry stop(long now) {
        if (run == null) return null;
        normalize(now);
        long sec = elapsed(now);
        Run r = run;
        run = null;
        if (sec < MIN_SEC) return null;
        Entry e = entry(r.kind, r.label, sec, now, false);
        entries.add(e);
        return e;
    }

    /** Moves the switch: "out", "study" or anything else to pause. */
    void go(String kind, long now) {
        if (run != null && run.kind.equals(kind)) return;
        stop(now);
        if (OUT.equals(kind) || STUDY.equals(kind)) {
            Run r = new Run();
            r.kind = kind;
            r.started = now;
            run = r;
        }
    }

    private static Entry entry(String kind, String label, long sec, long at, boolean manual) {
        Entry e = new Entry();
        e.id = newId();
        e.kind = kind;
        e.label = label == null ? "" : label;
        e.sec = sec;
        e.at = at;
        e.manual = manual;
        return e;
    }

    private static String newId() {
        return Long.toString(Math.abs(RANDOM.nextLong()), 36);
    }
}
