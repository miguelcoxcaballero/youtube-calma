package com.inhouse.timer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The single saved copy of the state (private SharedPreferences, no backup). Every
 * change goes through save(), which tells the open page and refreshes the widget,
 * the notification and the alarms.
 */
final class TimerStore {
    interface Listener {
        void onState(String json, Object source);
    }

    private static final String PREFS = "timer";
    private static final String KEY = "state";
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private TimerStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The current state, with a run that crossed midnight already split and saved. */
    static synchronized TimerState load(Context context) {
        TimerState state = TimerState.parse(prefs(context).getString(KEY, null));
        if (state.normalize(System.currentTimeMillis())) write(context, state);
        return state;
    }

    static synchronized void save(Context context, TimerState state, Object source, boolean byUser) {
        state.normalize(System.currentTimeMillis());
        String json = write(context, state);
        for (Listener l : LISTENERS) MAIN.post(() -> l.onState(json, source));
        Surfaces.refresh(context, state, byUser);
    }

    /** Re-applies the state everywhere after a tick, a reboot or a midnight. */
    static void refresh(Context context, boolean byUser) {
        TimerState state = load(context);
        String json = state.toJson();
        for (Listener l : LISTENERS) MAIN.post(() -> l.onState(json, null));
        Surfaces.refresh(context, state, byUser);
    }

    private static String write(Context context, TimerState state) {
        String json = state.toJson();
        prefs(context).edit().putString(KEY, json).commit();
        return json;
    }

    static void listen(Listener listener) {
        LISTENERS.addIfAbsent(listener);
    }

    static void unlisten(Listener listener) {
        LISTENERS.remove(listener);
    }
}
