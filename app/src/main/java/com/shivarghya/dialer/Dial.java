package com.shivarghya.dialer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Places calls, asking "SIM 1 or SIM 2?" when the phone has two SIMs and no default. */
final class Dial {
    private Dial() {}

    static final int REQ_CALL = 41;

    static List<PhoneAccountHandle> sims(Context c) {
        List<PhoneAccountHandle> out = new ArrayList<>();
        TelecomManager tm = c.getSystemService(TelecomManager.class);
        if (tm == null) return out;
        try {
            List<PhoneAccountHandle> l = tm.getCallCapablePhoneAccounts();
            if (l != null) out.addAll(l);
        } catch (SecurityException ignored) {
        }
        return out;
    }

    static String simLabel(Context c, PhoneAccountHandle h, int index) {
        String label = null;
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            PhoneAccount a = tm == null ? null : tm.getPhoneAccount(h);
            if (a != null && a.getLabel() != null) label = a.getLabel().toString();
        } catch (RuntimeException ignored) {
        }
        String sim = "SIM " + (index + 1);
        return label == null || label.trim().isEmpty() ? sim : sim + " · " + label;
    }

    static void call(Activity a, String number) {
        if (number == null || number.trim().isEmpty()) return;
        if (a.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE}, REQ_CALL);
            Toast.makeText(a, "Allow phone calls, then tap call again", Toast.LENGTH_LONG).show();
            return;
        }
        final Uri uri = Uri.fromParts("tel", number.trim(), null);
        List<PhoneAccountHandle> sims = sims(a);
        PhoneAccountHandle def = null;
        try {
            TelecomManager tm = a.getSystemService(TelecomManager.class);
            if (tm != null) def = tm.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL);
        } catch (RuntimeException ignored) {
        }
        if (sims.size() > 1 && def == null) {
            String[] labels = new String[sims.size()];
            for (int i = 0; i < sims.size(); i++) labels[i] = simLabel(a, sims.get(i), i);
            new AlertDialog.Builder(a)
                    .setTitle("Call " + Contacts.name(a, number) + " with")
                    .setItems(labels, (d, which) -> place(a, uri, sims.get(which)))
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
            place(a, uri, def);
        }
    }

    private static void place(Context c, Uri uri, PhoneAccountHandle h) {
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            Bundle extras = new Bundle();
            if (h != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, h);
            tm.placeCall(uri, extras);
        } catch (RuntimeException e) {
            try {
                Intent i = new Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (h != null) i.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, h);
                c.startActivity(i);
            } catch (RuntimeException e2) {
                Toast.makeText(c, "Could not place the call", Toast.LENGTH_LONG).show();
            }
        }
    }
}
