package com.shivarghya.dialer;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.BlockedNumberContract;
import android.provider.Telephony;

import java.util.ArrayList;
import java.util.List;

/**
 * Scam Shield: catches the fake "money credited" SMS, blocks the numbers behind it,
 * and warns on the call screen.
 */
final class Shield {
    private Shield() {}

    /** A stranger's call this long before the fake SMS is treated as part of the same scam. */
    static final long BEFORE_MS = 30 * 60_000L;
    /** For this long after a fake SMS, calls from unknown numbers get a red warning. */
    static final long AFTER_MS = 3 * 3600_000L;

    static final String K_BLOCK_SENDER = "block_sender", K_BLOCK_CALLERS = "block_callers",
            K_SPEAK = "speak", K_LANG = "lang";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("shield", Context.MODE_PRIVATE);
    }

    // ---- blocking ----

    /** Block in Scam Shield's list and in Android's own block list (works when this is the phone app). */
    static boolean block(Context c, String number, String reason) {
        if (number == null || Num.key(number).isEmpty()) return false;
        boolean fresh = Store.get(c).block(number, reason);
        systemBlock(c, number);
        return fresh;
    }

    static void unblock(Context c, String number) {
        Store.get(c).unblock(number);
        try {
            if (BlockedNumberContract.canCurrentUserBlockNumbers(c)) {
                BlockedNumberContract.unblock(c, number);
                String e = Num.e164(number);
                if (!e.equals(number)) BlockedNumberContract.unblock(c, e);
                String k = Num.key(number);
                if (!k.equals(number)) BlockedNumberContract.unblock(c, k);
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static void systemBlock(Context c, String number) {
        try {
            if (!BlockedNumberContract.canCurrentUserBlockNumbers(c)) return;
            String e = Num.e164(number);
            if (BlockedNumberContract.isBlocked(c, e)) return;
            ContentValues v = new ContentValues();
            v.put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, e);
            c.getContentResolver().insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, v);
        } catch (RuntimeException ignored) {
            // Not the phone app yet: Scam Shield's own list (Screening) still rejects the calls.
        }
    }

    // ---- incoming SMS ----

    /** Called for every incoming SMS (on a background thread). */
    static void onSms(Context c, String sender, String body, long when) {
        ScamDetector.Verdict v = ScamDetector.check(sender, body);
        if (v.level == ScamDetector.NONE) return;
        String amount = ScamDetector.rupees(v.paise);

        if (Contacts.isKnown(c, sender)) {
            // A saved contact: never block, just a reminder to check.
            if (v.level >= ScamDetector.SUSPECT) {
                Notif.check(c, "Check before you believe: " + amount,
                        Contacts.name(c, sender) + " sent a message saying " + amount
                                + " was sent / credited. Open your bank app (YONO SBI / PNB ONE) and check the real balance first.");
            }
            return;
        }

        // Strangers who called shortly before this SMS (finished calls + a call going on right now).
        List<Store.CallRow> callers = new ArrayList<>();
        for (Store.CallRow r : Store.get(c).callsSince(when - BEFORE_MS)) addUnique(callers, r);
        for (Store.CallRow r : CallManager.liveUnknown()) addUnique(callers, r);

        int level = v.level;
        if (level == ScamDetector.SUSPECT && !callers.isEmpty()) level = ScamDetector.FAKE;   // call + SMS = the scam

        if (level != ScamDetector.FAKE) {
            Notif.check(c, "Check before you believe: " + amount,
                    "An SMS from " + Num.pretty(sender) + " says " + amount
                            + " was sent to you. Banks never send messages from a mobile number. "
                            + "Open YONO SBI / PNB ONE and check the real balance before you send anything back.");
            return;
        }

        if (Store.get(c).hasFake(sender, when)) return;   // same SMS seen twice
        Store.get(c).addFake(sender, v.paise, body, when);

        SharedPreferences p = prefs(c);
        List<String> blocked = new ArrayList<>();
        if (p.getBoolean(K_BLOCK_SENDER, true)) {
            block(c, sender, "Sent a fake " + amount + " credit SMS · " + Ui.full(when));
            blocked.add(sender);
        }
        if (p.getBoolean(K_BLOCK_CALLERS, true)) {
            for (Store.CallRow r : callers) {
                if (Num.same(r.raw, sender)) continue;
                long mins = Math.max(0, (when - r.start) / 60_000L);
                block(c, r.raw, "Called " + (mins == 0 ? "just" : mins + " min") + " before the fake " + amount
                        + " SMS from " + Num.pretty(sender));
                blocked.add(r.raw);
            }
        }

        Notif.fakeCaught(c, v.paise, sender, blocked);
        CallManager.changed();      // red warning on the call screen if the scammer is on the line
        alarm(c, v.paise);
    }

    private static void addUnique(List<Store.CallRow> list, Store.CallRow r) {
        for (Store.CallRow x : list) if (Num.same(x.raw, r.raw)) return;
        list.add(r);
    }

    /** Speak the warning (or only vibrate when a call is going on). */
    static void alarm(Context c, long paise) {
        if (CallManager.hasLiveCall() || !prefs(c).getBoolean(K_SPEAK, true)) {
            try {
                Vibrator vib = c.getSystemService(Vibrator.class);
                if (vib != null) vib.vibrate(VibrationEffect.createWaveform(new long[]{0, 700, 300, 700, 300, 700}, -1));
            } catch (RuntimeException ignored) {
            }
            return;
        }
        Speaker.warn(c, prefs(c).getString(K_LANG, "en"), paise);
    }

    // ---- call screen warning ----

    /** Red warning text for a call from this number, or null. */
    static String warningFor(Context c, String number) {
        if (number == null) return null;
        try {
            Store.Blocked b = Store.get(c).blocked(number);
            if (b != null) return "SCAM NUMBER — " + b.reason + ". Do not send any money.";
            if (Contacts.isKnown(c, number)) return null;
            Store.Fake f = Store.get(c).lastFakeSince(System.currentTimeMillis() - AFTER_MS);
            if (f != null) {
                return "Careful: a fake " + ScamDetector.rupees(f.paise) + " money SMS came at " + Ui.full(f.at)
                        + ". If this caller says he sent money by mistake, hang up. Check your bank app.";
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    // ---- scan old messages ----

    static final class Found {
        String sender, body;
        long at;
        ScamDetector.Verdict verdict;
    }

    static boolean canReadSms(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Fake money messages from unknown mobile numbers in the inbox, last `days` days. */
    static List<Found> scan(Context c, int days) {
        List<Found> out = new ArrayList<>();
        if (!canReadSms(c)) return out;
        long since = System.currentTimeMillis() - days * 86400_000L;
        Uri inbox = Telephony.Sms.Inbox.CONTENT_URI;
        try (Cursor cur = c.getContentResolver().query(inbox,
                new String[]{Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE},
                Telephony.Sms.DATE + ">?", new String[]{Long.toString(since)}, Telephony.Sms.DATE + " DESC")) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                String s = cur.getString(0), b = cur.getString(1);
                ScamDetector.Verdict v = ScamDetector.check(s, b);
                if (v.level < ScamDetector.SUSPECT) continue;
                if (Contacts.isKnown(c, s)) continue;
                Found f = new Found();
                f.sender = s;
                f.body = b;
                f.at = cur.getLong(2);
                f.verdict = v;
                out.add(f);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }
}
