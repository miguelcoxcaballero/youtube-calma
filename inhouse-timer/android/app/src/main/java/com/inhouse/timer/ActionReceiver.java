package com.inhouse.timer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Buttons of the widget and the notification, and the app's own alarm. Not exported:
 * only this app's PendingIntents reach it. System events go to SystemReceiver.
 */
public class ActionReceiver extends BroadcastReceiver {
    static final String OUT = "com.inhouse.timer.action.OUT";
    static final String STUDY = "com.inhouse.timer.action.STUDY";
    static final String PAUSE = "com.inhouse.timer.action.PAUSE";
    static final String TOGGLE = "com.inhouse.timer.action.TOGGLE";
    static final String TICK = "com.inhouse.timer.action.TICK";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        PendingResult pending = goAsync();
        try {
            long now = System.currentTimeMillis();
            switch (action) {
                case OUT:
                case STUDY:
                case PAUSE:
                case TOGGLE: {
                    TimerState state = TimerStore.load(context);
                    String target = OUT.equals(action) ? TimerState.OUT
                            : STUDY.equals(action) ? TimerState.STUDY
                            : TOGGLE.equals(action) && state.run == null ? TimerState.STUDY : "stop";
                    state.go(target, now);
                    TimerStore.save(context, state, this, true);
                    break;
                }
                case TICK:
                    TimerStore.refresh(context, false);
                    break;
                default:
                    break;
            }
        } finally {
            pending.finish();
        }
    }
}
