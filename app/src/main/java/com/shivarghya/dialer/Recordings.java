package com.shivarghya.dialer;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;

/** Call recordings saved by RecorderService. */
final class Recordings {
    private Recordings() {}

    static final class Item {
        Uri uri;
        String name, who;
        long date, durationMs, size;
    }

    static List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        Uri coll = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE};
        try (Cursor cur = c.getContentResolver().query(coll, proj,
                MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?", new String[]{"%" + RecorderService.FOLDER + "%"},
                MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                Item i = new Item();
                i.uri = ContentUris.withAppendedId(coll, cur.getLong(0));
                i.name = cur.getString(1);
                if (i.name != null && i.name.endsWith(".m4a")) i.name = i.name.substring(0, i.name.length() - 4);
                i.who = who(i.name);
                i.date = cur.getLong(2) * 1000L;
                i.durationMs = cur.getLong(3);
                i.size = cur.getLong(4);
                out.add(i);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    /** "Rahul Kumar 28-11-2026 09.45 AM" → "Rahul Kumar" */
    static String who(String name) {
        if (name == null || name.trim().isEmpty()) return "Call recording";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(.*?)\\s+\\d{2}-\\d{2}-\\d{4}\\s+\\d{1,2}\\.\\d{2}\\s*[AaPp][Mm]$").matcher(name.trim());
        return m.matches() && !m.group(1).trim().isEmpty() ? m.group(1).trim() : name.trim();
    }

    static boolean delete(Context c, Uri u) {
        try {
            return c.getContentResolver().delete(u, null, null) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
