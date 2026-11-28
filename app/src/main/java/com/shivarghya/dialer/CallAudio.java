package com.shivarghya.dialer;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

/**
 * Call sound: full earpiece volume, the phone's own noise reduction, and "Extra loud"
 * (hearing-aid boost). The call audio itself runs inside the phone's modem, so these are
 * the switches an app can reach; how strong the effect is depends on the phone.
 */
final class CallAudio {
    private CallAudio() {}

    static final String K_MAX_VOL = "max_volume", K_NOISE = "noise_reduction", K_LOUD = "extra_loud",
            K_AUTO_REC = "auto_record", K_REC_SPEAKER = "record_speaker";

    private static boolean loudOn;

    static SharedPreferences prefs(Context c) {
        return Shield.prefs(c);
    }

    /** Called once when a call connects. */
    static void onConnected(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean(K_NOISE, true)) param(c, "noise_suppression=auto");
        if (p.getBoolean(K_MAX_VOL, true)) maxVolume(c);
        if (p.getBoolean(K_LOUD, false)) setLoud(c, true);
    }

    /** Called when the last call has ended: put the hearing-aid boost back. */
    static void onAllEnded(Context c) {
        if (loudOn) {
            param(c, "HACSetting=OFF");
            loudOn = false;
        }
    }

    static boolean loud(Context c) {
        return prefs(c).getBoolean(K_LOUD, false);
    }

    /** "Extra loud": hearing-aid mode (raises the earpiece on many phones) + full volume. Remembered for next calls. */
    static void setLoud(Context c, boolean on) {
        prefs(c).edit().putBoolean(K_LOUD, on).apply();
        param(c, on ? "HACSetting=ON" : "HACSetting=OFF");
        loudOn = on;
        if (on) maxVolume(c);
    }

    static void maxVolume(Context c) {
        try {
            AudioManager am = c.getSystemService(AudioManager.class);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, max, 0);
        } catch (RuntimeException ignored) {
        }
    }

    private static void param(Context c, String kv) {
        try {
            AudioManager am = c.getSystemService(AudioManager.class);
            if (am != null) am.setParameters(kv);
        } catch (RuntimeException ignored) {
        }
    }
}
