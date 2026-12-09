package com.inhouse.timer;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.util.HashMap;
import java.util.Map;

/**
 * Resizable home-screen widget with a live chronometer and the switch.
 *   small  (from 2×1): time + what it means, one button (pause, or start studying)
 *   wide   (from 4×1): time + away · pause · study
 *   tall   (from 2×2): logo, state, big time, totals, and the three buttons (with words when wide)
 * The chronometer ticks by itself; the app refreshes the rest on every change, every minute
 * while the timer runs, when the balance crosses zero and at midnight.
 */
public class TimerWidget extends AppWidgetProvider {
    private static final float WIDE_DP = 250f;
    private static final float TALL_DP = 110f;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        TimerState state = TimerStore.load(context);
        for (int id : ids) manager.updateAppWidget(id, views(context, manager, id, state));
        Surfaces.schedule(context, state);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        manager.updateAppWidget(id, views(context, manager, id, TimerStore.load(context)));
    }

    static void updateAll(Context context, TimerState state) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if (manager == null) return;
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TimerWidget.class));
        for (int id : ids) manager.updateAppWidget(id, views(context, manager, id, state));
    }

    private static RemoteViews views(Context context, AppWidgetManager manager, int id, TimerState state) {
        long now = System.currentTimeMillis();
        if (Build.VERSION.SDK_INT >= 31) {
            Map<SizeF, RemoteViews> sizes = new HashMap<>();
            sizes.put(new SizeF(100f, 40f), small(context, state, now));
            sizes.put(new SizeF(WIDE_DP, 40f), wide(context, state, now));
            sizes.put(new SizeF(100f, TALL_DP), tall(context, state, now, false));
            sizes.put(new SizeF(WIDE_DP, TALL_DP), tall(context, state, now, true));
            return new RemoteViews(sizes);
        }
        Bundle o = manager.getAppWidgetOptions(id);
        int w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250);
        int h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110);
        if (h >= TALL_DP) return tall(context, state, now, w >= WIDE_DP);
        return w >= WIDE_DP ? wide(context, state, now) : small(context, state, now);
    }

    private static void common(Context context, RemoteViews v, TimerState state, long now) {
        long balance = state.balance(now);
        long[] chrono = Surfaces.chronometer(state, now);
        v.setInt(R.id.w_bg, "setColorFilter", Surfaces.color(balance));
        v.setChronometer(R.id.w_time, chrono[0], null, state.run != null);
        v.setChronometerCountDown(R.id.w_time, chrono[1] == 1);
        v.setTextViewText(R.id.w_cap, Surfaces.caption(context, balance));
        v.setOnClickPendingIntent(R.id.w_root, TimerService.openApp(context));
    }

    private static RemoteViews small(Context context, TimerState state, long now) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_small);
        common(context, v, state, now);
        boolean running = state.run != null;
        v.setImageViewResource(R.id.w_toggle_icon, running ? R.drawable.ic_pause : R.drawable.ic_study);
        v.setInt(R.id.w_toggle, "setBackgroundResource", running ? R.drawable.w_btn_on : R.drawable.w_btn);
        v.setInt(R.id.w_toggle_icon, "setColorFilter", running ? 0xFF141416 : 0xFFFFFFFF);
        v.setContentDescription(R.id.w_toggle, context.getString(running ? R.string.btn_pause : R.string.btn_study));
        v.setOnClickPendingIntent(R.id.w_toggle, TimerService.action(context, ActionReceiver.TOGGLE, 21));
        return v;
    }

    private static RemoteViews wide(Context context, TimerState state, long now) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_wide);
        common(context, v, state, now);
        buttons(context, v, state, false);
        return v;
    }

    private static RemoteViews tall(Context context, TimerState state, long now, boolean words) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_tall);
        common(context, v, state, now);
        v.setTextViewText(R.id.w_state, state.run == null ? context.getString(R.string.today) : Surfaces.running(context, state));
        long[] t = state.today(now);
        v.setTextViewText(R.id.w_tot, context.getString(R.string.totals, Surfaces.hm(t[1]), Surfaces.hm(t[0])));
        buttons(context, v, state, words);
        return v;
    }

    /** Away · pause · study: the active position is white, like the app's switch. */
    private static void buttons(Context context, RemoteViews v, TimerState state, boolean words) {
        String active = state.run == null ? "stop" : state.run.kind;
        button(v, R.id.w_out, R.id.w_out_icon, R.id.w_out_text, TimerState.OUT.equals(active), words);
        button(v, R.id.w_pause, R.id.w_pause_icon, 0, "stop".equals(active), false);
        button(v, R.id.w_study, R.id.w_study_icon, R.id.w_study_text, TimerState.STUDY.equals(active), words);
        v.setOnClickPendingIntent(R.id.w_out, TimerService.action(context, ActionReceiver.OUT, 31));
        v.setOnClickPendingIntent(R.id.w_pause, TimerService.action(context, ActionReceiver.PAUSE, 32));
        v.setOnClickPendingIntent(R.id.w_study, TimerService.action(context, ActionReceiver.STUDY, 33));
    }

    private static void button(RemoteViews v, int box, int icon, int text, boolean on, boolean words) {
        v.setInt(box, "setBackgroundResource", on ? R.drawable.w_btn_on : R.drawable.w_btn);
        v.setInt(icon, "setColorFilter", on ? 0xFF141416 : 0xFFFFFFFF);
        if (text != 0) {
            v.setViewVisibility(text, words ? View.VISIBLE : View.GONE);
            v.setTextColor(text, on ? 0xFF141416 : 0xFFFFFFFF);
        }
    }
}
