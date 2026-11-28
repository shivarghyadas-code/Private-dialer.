package com.shivarghya.dialer;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telecom.Call;
import android.widget.Toast;

/** Buttons on notifications: Decline, Hang up, Unblock. */
public class ActionReceiver extends BroadcastReceiver {
    static final String DECLINE = "com.shivarghya.dialer.DECLINE";
    static final String HANGUP = "com.shivarghya.dialer.HANGUP";
    static final String UNBLOCK_ALL = "com.shivarghya.dialer.UNBLOCK_ALL";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (DECLINE.equals(a)) {
            Call r = CallManager.ringing();
            if (r != null) r.reject(false, null);
        } else if (HANGUP.equals(a)) {
            for (Call k : CallManager.calls) {
                if (CallManager.live(k) && CallManager.state(k) != Call.STATE_RINGING) k.disconnect();
            }
        } else if (UNBLOCK_ALL.equals(a)) {
            String list = i.getStringExtra("number");
            if (list == null) return;
            final PendingResult pr = goAsync();
            final Context app = c.getApplicationContext();
            new Thread(() -> {
                try {
                    for (String n : list.split(",")) if (!n.trim().isEmpty()) Shield.unblock(app, n.trim());
                } finally {
                    pr.finish();
                }
            }).start();
            Toast.makeText(c, "Unblocked", Toast.LENGTH_SHORT).show();
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm != null) {
                for (android.service.notification.StatusBarNotification s : nm.getActiveNotifications()) {
                    if ("scam".equals(s.getTag())) nm.cancel(s.getTag(), s.getId());
                }
            }
        }
    }
}
