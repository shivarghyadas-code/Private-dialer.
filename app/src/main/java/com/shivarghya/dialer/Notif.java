package com.shivarghya.dialer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.telecom.Call;

import java.util.List;

/** Notifications: incoming call, ongoing call, Scam Shield alerts. */
final class Notif {
    private Notif() {}

    static final String CH_INCOMING = "incoming", CH_ONGOING = "ongoing", CH_SCAM = "scam", CH_BLOCKED = "blocked";
    static final int ID_INCOMING = 1, ID_ONGOING = 2;

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        // Android itself plays the ringtone, so this channel is silent (no double ringing).
        NotificationChannel in = new NotificationChannel(CH_INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH);
        in.setSound(null, null);
        in.enableVibration(false);
        in.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationChannel on = new NotificationChannel(CH_ONGOING, "Ongoing call", NotificationManager.IMPORTANCE_LOW);
        on.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationChannel scam = new NotificationChannel(CH_SCAM, "Scam alerts", NotificationManager.IMPORTANCE_HIGH);
        scam.enableVibration(true);
        scam.setVibrationPattern(new long[]{0, 600, 250, 600, 250, 600});
        scam.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationChannel blocked = new NotificationChannel(CH_BLOCKED, "Blocked calls", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(in);
        nm.createNotificationChannel(on);
        nm.createNotificationChannel(scam);
        nm.createNotificationChannel(blocked);
    }

    private static final int PI = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

    private static PendingIntent callScreen(Context c, int req, boolean answer) {
        Intent i = new Intent(c, CallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("answer", answer);
        return PendingIntent.getActivity(c, req, i, PI);
    }

    private static PendingIntent action(Context c, int req, String action, String number) {
        Intent i = new Intent(c, ActionReceiver.class).setAction(action);
        if (number != null) i.putExtra("number", number);
        return PendingIntent.getBroadcast(c, req, i, PI);
    }

    private static PendingIntent shieldTab(Context c, int req) {
        Intent i = new Intent(c, MainActivity.class)
                .putExtra("tab", MainActivity.T_SHIELD)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, req, i, PI);
    }

    private static Notification.Action act(Context c, int icon, String title, PendingIntent pi) {
        return new Notification.Action.Builder(Icon.createWithResource(c, icon), title, pi).build();
    }

    /** Keep the incoming / ongoing call notifications in step with the calls. */
    static void updateCalls(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        channels(c);
        try {
            Call ringing = CallManager.ringing();
            if (ringing != null && CallActivity.visible) {
                nm.cancel(ID_INCOMING);          // the call screen is already showing; no pop-up on top of it
            } else if (ringing != null) {
                String num = CallManager.number(ringing);
                String name = num == null ? "Private number" : Contacts.name(c, num);
                String warn = Shield.warningFor(c, num);
                Notification n = new Notification.Builder(c, CH_INCOMING)
                        .setSmallIcon(R.drawable.ic_stat_call)
                        .setContentTitle(name)
                        .setContentText(warn != null ? warn : "Incoming call")
                        .setStyle(new Notification.BigTextStyle().bigText(warn != null ? warn : "Incoming call"))
                        .setColor(warn != null ? Ui.RED : Ui.GREEN)
                        .setCategory(Notification.CATEGORY_CALL)
                        .setOngoing(true)
                        .setContentIntent(callScreen(c, 10, false))
                        .setFullScreenIntent(callScreen(c, 11, false), true)
                        .addAction(act(c, R.drawable.ic_stat_end, "Decline", action(c, 12, ActionReceiver.DECLINE, null)))
                        .addAction(act(c, R.drawable.ic_stat_call, "Answer", callScreen(c, 13, true)))
                        .build();
                nm.notify(ID_INCOMING, n);
            } else {
                nm.cancel(ID_INCOMING);
            }

            Call other = null;
            for (Call k : CallManager.calls) {
                if (k != ringing && CallManager.live(k)) {
                    other = k;
                    break;
                }
            }
            if (other != null) {
                String num = CallManager.number(other);
                String name = num == null ? "Private number" : Contacts.name(c, num);
                int s = CallManager.state(other);
                String text = s == Call.STATE_ACTIVE ? "Ongoing call" : s == Call.STATE_HOLDING ? "On hold" : "Calling…";
                Notification.Builder b = new Notification.Builder(c, CH_ONGOING)
                        .setSmallIcon(R.drawable.ic_stat_call)
                        .setContentTitle(name)
                        .setContentText(text + " · tap to return")
                        .setColor(Ui.GREEN)
                        .setCategory(Notification.CATEGORY_CALL)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .setContentIntent(callScreen(c, 20, false))
                        .addAction(act(c, R.drawable.ic_stat_end, "Hang up", action(c, 21, ActionReceiver.HANGUP, null)));
                long connected = other.getDetails().getConnectTimeMillis();
                if (s == Call.STATE_ACTIVE && connected > 0) {
                    b.setWhen(connected).setShowWhen(true).setUsesChronometer(true);
                }
                nm.notify(ID_ONGOING, b.build());
            } else {
                nm.cancel(ID_ONGOING);
            }
        } catch (RuntimeException ignored) {
        }
    }

    /** Fake money SMS caught and numbers blocked. */
    static void fakeCaught(Context c, long paise, String sender, List<String> blocked) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        channels(c);
        int id = (int) (System.currentTimeMillis() / 1000);
        String amount = ScamDetector.rupees(paise);
        StringBuilder text = new StringBuilder();
        text.append("The SMS from ").append(Num.pretty(sender)).append(" saying ").append(amount)
                .append(" came to you is FAKE. Real bank messages never come from a mobile number. ")
                .append("Do not send any money back. Check YONO SBI / PNB ONE to see your real balance.");
        if (!blocked.isEmpty()) {
            text.append("\n\nBlocked: ");
            for (int i = 0; i < blocked.size(); i++) {
                if (i > 0) text.append(", ");
                text.append(Num.pretty(blocked.get(i)));
            }
        }
        Notification.Builder b = new Notification.Builder(c, CH_SCAM)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle("⚠ Fake " + amount + " message — scam blocked")
                .setContentText("Do not send money back. Real bank SMS never come from a mobile number.")
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setColor(Ui.RED)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(shieldTab(c, id));
        if (!blocked.isEmpty()) {
            b.addAction(act(c, R.drawable.ic_stat_shield, "Unblock (it was not a scam)",
                    action(c, id + 1, ActionReceiver.UNBLOCK_ALL, String.join(",", blocked))));
        }
        nm.notify("scam", id, b.build());
    }

    /** A softer "check your bank app before you believe this" note. */
    static void check(Context c, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        channels(c);
        int id = (int) (System.currentTimeMillis() / 1000);
        Notification n = new Notification.Builder(c, CH_SCAM)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setColor(Ui.ORANGE)
                .setAutoCancel(true)
                .setContentIntent(shieldTab(c, id))
                .build();
        nm.notify("check", id, n);
    }

    /** A blocked scam number tried to call. */
    static void blockedCall(Context c, String number) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        channels(c);
        Notification n = new Notification.Builder(c, CH_BLOCKED)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle("Stopped a call from a scam number")
                .setContentText(Num.pretty(number))
                .setColor(Ui.RED)
                .setAutoCancel(true)
                .setContentIntent(shieldTab(c, 30))
                .build();
        nm.notify("blockedcall", Num.key(number).hashCode(), n);
    }
}
