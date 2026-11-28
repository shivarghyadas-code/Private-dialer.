package com.shivarghya.dialer;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;

import java.util.ArrayList;
import java.util.List;

/** Call history from the phone's call log. Repeated calls from one number in a row are grouped. */
final class Recents {
    private Recents() {}

    static final class Row {
        String number;
        long date, duration;
        int type;
        int times = 1;
    }

    static boolean canRead(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
    }

    private static final String[] PROJ = {CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE,
            CallLog.Calls.DURATION};

    static List<Row> load(Context c, int limit, boolean missedOnly) {
        List<Row> out = new ArrayList<>();
        if (!canRead(c)) return out;
        String where = missedOnly ? CallLog.Calls.TYPE + "=" + CallLog.Calls.MISSED_TYPE : null;
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, PROJ, where, null,
                CallLog.Calls.DEFAULT_SORT_ORDER)) {
            if (cur == null) return out;
            Row prev = null;
            int scanned = 0;
            while (cur.moveToNext() && out.size() < limit && scanned < 3000) {
                scanned++;
                Row r = new Row();
                r.number = cur.getString(0);
                if (r.number == null) r.number = "";
                r.date = cur.getLong(1);
                r.type = cur.getInt(2);
                r.duration = cur.getLong(3);
                if (prev != null && prev.type == r.type && Num.same(prev.number, r.number)
                        && prev.date - r.date < 6 * 3600_000L) {
                    prev.times++;
                    continue;
                }
                out.add(r);
                prev = r;
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    static boolean isMissed(int type) {
        return type == CallLog.Calls.MISSED_TYPE;
    }

    static boolean isBlocked(int type) {
        return type == CallLog.Calls.BLOCKED_TYPE || type == CallLog.Calls.REJECTED_TYPE;
    }

    /** Arrow + word for the row. */
    static String label(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE: return "↙ Incoming";
            case CallLog.Calls.OUTGOING_TYPE: return "↗ Outgoing";
            case CallLog.Calls.MISSED_TYPE: return "✕ Missed";
            case CallLog.Calls.REJECTED_TYPE: return "⊘ Declined";
            case CallLog.Calls.BLOCKED_TYPE: return "⛔ Blocked";
            case CallLog.Calls.VOICEMAIL_TYPE: return "Voicemail";
            default: return "Call";
        }
    }

    static int color(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE: return Ui.GREEN;
            case CallLog.Calls.OUTGOING_TYPE: return Ui.BLUE;
            case CallLog.Calls.MISSED_TYPE: return Ui.RED;
            default: return Ui.GREY;
        }
    }
}
