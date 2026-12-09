package com.inhouse.timer;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.content.ContextCompat;

/**
 * Everything outside the page that shows the timer: the home-screen widget, the
 * foreground service with its notification, and the alarm that wakes the widget at
 * the next midnight or when the running balance crosses zero.
 */
final class Surfaces {
    private static final String TAG = "InhouseTimer";

    // Same colours as the page: graphite in balance, signal red while study is owed, cobalt with credit.
    static final int EVEN = 0xFF1E1E22;
    static final int DEBT = 0xFFCD2C1E;
    static final int CREDIT = 0xFF2442D6;

    private Surfaces() {}

    static int color(long balance) {
        if (Math.abs(balance) < 30) return EVEN;
        return balance > 0 ? DEBT : CREDIT;
    }

    static String caption(Context context, long balance) {
        if (Math.abs(balance) < 30) return context.getString(R.string.state_even);
        return context.getString(balance > 0 ? R.string.state_debt : R.string.state_credit);
    }

    static String running(Context context, TimerState state) {
        if (state.run == null) return context.getString(R.string.run_paused);
        String kind = context.getString(TimerState.STUDY.equals(state.run.kind) ? R.string.run_study : R.string.run_out);
        return state.run.label == null || state.run.label.isEmpty() ? kind : kind + " · " + state.run.label;
    }

    static String hm(long sec) {
        sec = Math.abs(sec);
        return (sec / 3600) + ":" + String.format(java.util.Locale.ROOT, "%02d", (sec % 3600) / 60);
    }

    /**
     * Chronometer base for |balance|: counts up while it grows, down while the run pays it back.
     * Returns {base, countDown ? 1 : 0}.
     */
    static long[] chronometer(TimerState state, long now) {
        long b = state.balance(now);
        int dir = state.direction();
        boolean down = dir != 0 && b != 0 && Long.signum(b) != dir;
        long base = down ? SystemClock.elapsedRealtime() + Math.abs(b) * 1000L : SystemClock.elapsedRealtime() - Math.abs(b) * 1000L;
        return new long[]{base, down ? 1 : 0};
    }

    static void refresh(Context context, TimerState state, boolean byUser) {
        Context app = context.getApplicationContext();
        TimerWidget.updateAll(app, state);
        boolean wantService = state.run != null && state.screenOff;
        TimerService live = TimerService.live;
        if (wantService) {
            if (live != null) {
                live.refresh();
            } else {
                try {
                    ContextCompat.startForegroundService(app, new Intent(app, TimerService.class));
                } catch (RuntimeException e) {
                    // Android does not let a background alarm start the service; the next
                    // tap on the app, widget or notification starts it.
                    Log.w(TAG, "Foreground service not started: " + e);
                }
            }
        } else if (live != null) {
            live.refresh();
        }
        schedule(app, state);
    }

    /** One inexact alarm at the next event: midnight, or the zero crossing of a running balance. */
    static void schedule(Context context, TimerState state) {
        long now = System.currentTimeMillis();
        long next = TimerState.nextMidnight(now) + 2000;
        long zero = state.msToZero(now);
        if (zero > 0) next = Math.min(next, now + zero + 500);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        if (alarms == null) return;
        PendingIntent tick = PendingIntent.getBroadcast(context, 90,
                new Intent(context, ActionReceiver.class).setAction(ActionReceiver.TICK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        alarms.cancel(tick);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC, next, tick);
    }
}
