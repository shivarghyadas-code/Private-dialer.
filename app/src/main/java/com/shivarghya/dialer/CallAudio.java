package com.shivarghya.dialer;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

/**
 * Call sound: full earpiece volume and the phone's own noise reduction.
 *
 * Note: v1.1 had an "Extra loud" hearing-aid (HAC) mode. On the Poco M3 it cut the call audio
 * and the microphone, so it is gone; every call now switches HAC off again to repair phones
 * where it was left on.
 */
final class CallAudio {
    private CallAudio() {}

    static final String K_MAX_VOL = "max_volume", K_NOISE = "noise_reduction",
            K_AUTO_REC = "auto_record", K_REC_SPEAKER = "record_speaker",
            K_LOCK_SLIDE = "lock_slide", K_VOL_REJECT = "volume_reject", K_CLEAN_REC = "clean_recording";

    private static int lastRoute = -1;

    /**
     * Some phones reset their call noise reduction when the sound moves between earpiece,
     * speaker and headset, so switch it on again after every change.
     */
    static void onRouteChanged(Context c, int route) {
        if (route == lastRoute) return;
        lastRoute = route;
        if (prefs(c).getBoolean(K_NOISE, true)) param(c, "noise_suppression=auto");
    }

    static SharedPreferences prefs(Context c) {
        return Shield.prefs(c);
    }

    /** Undo the v1.1 hearing-aid mode in case it is still on. Safe to call any time. */
    static void repair(Context c) {
        param(c, "HACSetting=OFF");
        prefs(c).edit().remove("extra_loud").apply();
    }

    /** Called once when a call connects. */
    static void onConnected(Context c) {
        repair(c);
        SharedPreferences p = prefs(c);
        if (p.getBoolean(K_NOISE, true)) param(c, "noise_suppression=auto");
        if (p.getBoolean(K_MAX_VOL, true)) maxVolume(c, false);
    }

    static void onAllEnded(Context c) {
        lastRoute = -1;
    }

    static boolean atMax(Context c) {
        try {
            AudioManager am = c.getSystemService(AudioManager.class);
            return am != null && am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    >= am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Earpiece / speaker call volume to the top. showBar = show Android's volume bar. */
    static void maxVolume(Context c, boolean showBar) {
        try {
            AudioManager am = c.getSystemService(AudioManager.class);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, max, showBar ? AudioManager.FLAG_SHOW_UI : 0);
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
