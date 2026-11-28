package com.shivarghya.dialer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/**
 * Sees every incoming SMS (a copy; Private Messages stays the SMS app) and checks it for the
 * fake "money credited" trick. Works without internet.
 */
public class SmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(i.getAction())) return;
        SmsMessage[] parts;
        try {
            parts = Telephony.Sms.Intents.getMessagesFromIntent(i);
        } catch (RuntimeException e) {
            return;
        }
        if (parts == null || parts.length == 0) return;
        String sender = null;
        StringBuilder body = new StringBuilder();
        for (SmsMessage m : parts) {
            if (m == null) continue;
            if (sender == null) sender = m.getOriginatingAddress();
            String b = m.getMessageBody();
            if (b != null) body.append(b);
        }
        if (sender == null || body.length() == 0) return;
        final String s = sender, b = body.toString();
        final long when = System.currentTimeMillis();
        final Context app = c.getApplicationContext();
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                Shield.onSms(app, s, b, when);
            } catch (RuntimeException ignored) {
            } finally {
                pr.finish();
            }
        }).start();
    }
}
