package com.inhouse.timer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * After a reboot, an app update or a clock or time zone change, the widget, the
 * alarm and (if the timer was running) the notification are set up again. Any other
 * intent only refreshes what is already saved.
 */
public class SystemReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean start = Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        TimerStore.refresh(context, start);
    }
}
