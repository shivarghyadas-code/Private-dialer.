package com.shivarghya.dialer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Scam Shield's own small database, kept only on the phone:
 *  - blocked: numbers blocked and why
 *  - calls:   recent incoming calls from unknown numbers (to link a fake SMS with the call before it)
 *  - fakes:   fake money messages that were caught
 */
final class Store extends SQLiteOpenHelper {
    private static Store inst;

    static synchronized Store get(Context c) {
        if (inst == null) inst = new Store(c.getApplicationContext());
        return inst;
    }

    private Store(Context c) {
        super(c, "shield.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE blocked (k TEXT PRIMARY KEY, raw TEXT, reason TEXT, at INTEGER)");
        db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY AUTOINCREMENT, k TEXT, raw TEXT, start INTEGER, endt INTEGER)");
        db.execSQL("CREATE TABLE fakes (id INTEGER PRIMARY KEY AUTOINCREMENT, k TEXT, raw TEXT, paise INTEGER, body TEXT, at INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
    }

    static final class Blocked {
        String key, raw, reason;
        long at;
    }

    static final class Fake {
        String raw, body;
        long paise, at;
    }

    static final class CallRow {
        String raw;
        long start, end;
    }

    // ---- blocked ----

    /** Returns true if newly blocked (false if it was already on the list). */
    synchronized boolean block(String raw, String reason) {
        String k = Num.key(raw);
        if (k.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("k", k);
        v.put("raw", raw.trim());
        v.put("reason", reason);
        v.put("at", System.currentTimeMillis());
        return getWritableDatabase().insertWithOnConflict("blocked", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    synchronized void unblock(String raw) {
        getWritableDatabase().delete("blocked", "k=?", new String[]{Num.key(raw)});
    }

    synchronized Blocked blocked(String raw) {
        String k = Num.key(raw);
        if (k.isEmpty()) return null;
        try (Cursor c = getReadableDatabase().query("blocked", new String[]{"k", "raw", "reason", "at"},
                "k=?", new String[]{k}, null, null, null)) {
            if (c.moveToFirst()) return blockedRow(c);
        }
        return null;
    }

    boolean isBlocked(String raw) {
        return blocked(raw) != null;
    }

    synchronized List<Blocked> blockedList() {
        List<Blocked> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("blocked", new String[]{"k", "raw", "reason", "at"},
                null, null, null, null, "at DESC")) {
            while (c.moveToNext()) out.add(blockedRow(c));
        }
        return out;
    }

    synchronized Set<String> blockedKeys() {
        Set<String> out = new HashSet<>();
        try (Cursor c = getReadableDatabase().query("blocked", new String[]{"k"}, null, null, null, null, null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    private static Blocked blockedRow(Cursor c) {
        Blocked b = new Blocked();
        b.key = c.getString(0);
        b.raw = c.getString(1);
        b.reason = c.getString(2);
        b.at = c.getLong(3);
        return b;
    }

    // ---- calls from unknown numbers ----

    synchronized void addCall(String raw, long start, long end) {
        if (raw == null || raw.trim().isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("k", Num.key(raw));
        v.put("raw", raw.trim());
        v.put("start", start);
        v.put("endt", end);
        db.insert("calls", null, v);
        db.delete("calls", "endt<?", new String[]{Long.toString(System.currentTimeMillis() - 3 * 86400_000L)});
    }

    /** Calls that were still going on at, or ended after, time t. */
    synchronized List<CallRow> callsSince(long t) {
        List<CallRow> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("calls", new String[]{"raw", "start", "endt"},
                "endt>=?", new String[]{Long.toString(t)}, null, null, "start DESC")) {
            while (c.moveToNext()) {
                CallRow r = new CallRow();
                r.raw = c.getString(0);
                r.start = c.getLong(1);
                r.end = c.getLong(2);
                out.add(r);
            }
        }
        return out;
    }

    // ---- fake messages ----

    synchronized void addFake(String raw, long paise, String body, long at) {
        ContentValues v = new ContentValues();
        v.put("k", Num.key(raw));
        v.put("raw", raw == null ? "" : raw.trim());
        v.put("paise", paise);
        v.put("body", body);
        v.put("at", at);
        getWritableDatabase().insert("fakes", null, v);
    }

    synchronized boolean hasFake(String raw, long at) {
        try (Cursor c = getReadableDatabase().query("fakes", new String[]{"id"}, "k=? AND at=?",
                new String[]{Num.key(raw), Long.toString(at)}, null, null, null)) {
            return c.moveToFirst();
        }
    }

    synchronized Fake lastFakeSince(long t) {
        List<Fake> l = fakes("at>=?", new String[]{Long.toString(t)}, 1);
        return l.isEmpty() ? null : l.get(0);
    }

    synchronized List<Fake> fakes(int limit) {
        return fakes(null, null, limit);
    }

    private List<Fake> fakes(String where, String[] args, int limit) {
        List<Fake> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("fakes", new String[]{"raw", "paise", "body", "at"},
                where, args, null, null, "at DESC", Integer.toString(limit))) {
            while (c.moveToNext()) {
                Fake f = new Fake();
                f.raw = c.getString(0);
                f.paise = c.getLong(1);
                f.body = c.getString(2);
                f.at = c.getLong(3);
                out.add(f);
            }
        }
        return out;
    }
}
