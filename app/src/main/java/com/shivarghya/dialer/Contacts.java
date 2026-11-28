package com.shivarghya.dialer;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The phone's contacts: number → name (cached), and the full list for the Contacts tab. */
final class Contacts {
    private Contacts() {}

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    static final class Entry {
        long id;
        String name, number, type;
    }

    static boolean canRead(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Contact name, or null if the number is not saved. */
    static String lookup(Context c, String number) {
        if (number == null || number.trim().isEmpty() || Num.hasLetter(number)) return null;
        String k = Num.key(number);
        String hit = CACHE.get(k);
        if (hit != null) return hit.isEmpty() ? null : hit;
        if (!canRead(c)) return null;
        String name = null;
        Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number.trim()));
        try (Cursor cur = c.getContentResolver().query(u,
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) name = cur.getString(0);
        } catch (RuntimeException ignored) {
        }
        CACHE.put(k, name == null ? "" : name);
        return name == null || name.isEmpty() ? null : name;
    }

    static boolean isKnown(Context c, String number) {
        return lookup(c, number) != null;
    }

    /** Name if saved, otherwise the number nicely spaced. */
    static String name(Context c, String number) {
        String n = lookup(c, number);
        return n != null ? n : Num.pretty(number);
    }

    /** One row per (contact, phone number), sorted by name. */
    static List<Entry> all(Context c) {
        List<Entry> out = new ArrayList<>();
        if (!canRead(c)) return out;
        String[] proj = {
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.Contacts.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.LABEL};
        Set<String> seen = new HashSet<>();
        try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                null, null, ContactsContract.Contacts.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                Entry e = new Entry();
                e.id = cur.getLong(0);
                e.name = cur.getString(1);
                e.number = cur.getString(2);
                if (e.number == null || e.number.trim().isEmpty()) continue;
                if (e.name == null || e.name.trim().isEmpty()) e.name = Num.pretty(e.number);
                if (!seen.add(e.id + "|" + Num.key(e.number))) continue;
                CharSequence label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        c.getResources(), cur.getInt(3), cur.getString(4));
                e.type = label == null ? "" : label.toString();
                CACHE.put(Num.key(e.number), e.name);
                out.add(e);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    static void clear() {
        CACHE.clear();
    }
}
