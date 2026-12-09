package com.inhouse.timer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.RemoteViews;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/**
 * Keeps the running timer visible with the screen off: a foreground service with an
 * ongoing notification in the app's colours, a live chronometer and the three buttons.
 * Time is always computed from timestamps, so nothing is lost if Android stops it; the
 * service only keeps the notification and the widget exact (zero crossing, midnight,
 * the totals every minute) and announces the 50/50 point.
 */
public class TimerService extends Service {
    static volatile TimerService live;

    static final String CHANNEL_RUN = "running";
    static final String CHANNEL_ALERT = "alerts";
    private static final int ID_RUN = 1;
    private static final int ID_EVEN = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = () -> TimerStore.refresh(this, false);
    private long lastBalance = Long.MIN_VALUE;

    @Override
    public void onCreate() {
        super.onCreate();
        live = this;
        channels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        refresh();
        return START_STICKY;
    }

    /** Re-reads the state; stops when nothing runs or the user turned it off. */
    void refresh() {
        TimerState state = TimerStore.load(this);
        long now = System.currentTimeMillis();
        handler.removeCallbacks(tick);
        if (state.run == null || !state.screenOff) {
            lastBalance = Long.MIN_VALUE;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        Notification notification = build(this, state, now);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_RUN, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(ID_RUN, notification);
        }
        long balance = state.balance(now);
        if (lastBalance > 0 && balance <= 0 && TimerState.STUDY.equals(state.run.kind)) announceEven();
        lastBalance = balance;
        // Next refresh: the zero crossing, midnight or the next whole minute (totals in the widget).
        long next = 60_000 - now % 60_000 + 200;
        long zero = state.msToZero(now);
        if (zero > 0) next = Math.min(next, zero + 300);
        next = Math.min(next, TimerState.nextMidnight(now) - now + 1500);
        handler.postDelayed(tick, Math.max(500, next));
    }

    private void announceEven() {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return;
        Notification n = new NotificationCompat.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Surfaces.EVEN)
                .setContentTitle(getString(R.string.even_title))
                .setContentText(getString(R.string.even_text))
                .setContentIntent(openApp(this))
                .setAutoCancel(true)
                .setTimeoutAfter(10 * 60_000)
                .build();
        try {
            NotificationManagerCompat.from(this).notify(ID_EVEN, n);
        } catch (SecurityException ignored) {
            // Notifications are off for this app.
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        if (live == this) live = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    static void channels(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        NotificationChannel run = new NotificationChannel(CHANNEL_RUN, context.getString(R.string.channel_run), NotificationManager.IMPORTANCE_LOW);
        run.setDescription(context.getString(R.string.channel_run_desc));
        run.setShowBadge(false);
        run.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationChannel alert = new NotificationChannel(CHANNEL_ALERT, context.getString(R.string.channel_alert), NotificationManager.IMPORTANCE_DEFAULT);
        alert.setDescription(context.getString(R.string.channel_alert_desc));
        nm.createNotificationChannel(run);
        nm.createNotificationChannel(alert);
    }

    static PendingIntent openApp(Context context) {
        Intent open = new Intent(context, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent action(Context context, String action, int code) {
        return PendingIntent.getBroadcast(context, code, new Intent(context, ActionReceiver.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification build(Context context, TimerState state, long now) {
        long balance = state.balance(now);
        int color = Surfaces.color(balance);
        long[] chrono = Surfaces.chronometer(state, now);
        RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.notification);
        view.setTextViewText(R.id.n_state, Surfaces.running(context, state));
        view.setChronometer(R.id.n_time, chrono[0], null, true);
        view.setChronometerCountDown(R.id.n_time, chrono[1] == 1);
        view.setTextViewText(R.id.n_cap, Surfaces.caption(context, balance));
        long[] t = state.today(now);
        view.setTextViewText(R.id.n_tot, context.getString(R.string.totals, Surfaces.hm(t[1]), Surfaces.hm(t[0])));

        NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_RUN)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(color)
                .setColorized(true)
                .setStyle(new NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(view)
                .setCustomBigContentView(view)
                .setContentTitle(Surfaces.running(context, state))
                .setContentText(Surfaces.caption(context, balance))
                .setContentIntent(openApp(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
        // Away on the left, study on the right, like the switch in the app.
        if (!TimerState.OUT.equals(state.run.kind)) b.addAction(R.drawable.ic_out, context.getString(R.string.btn_out), action(context, ActionReceiver.OUT, 11));
        b.addAction(R.drawable.ic_pause, context.getString(R.string.btn_pause), action(context, ActionReceiver.PAUSE, 12));
        if (!TimerState.STUDY.equals(state.run.kind)) b.addAction(R.drawable.ic_study, context.getString(R.string.btn_study), action(context, ActionReceiver.STUDY, 13));
        return b.build();
    }
}
