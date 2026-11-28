package com.shivarghya.dialer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The calls going on right now (filled by CallService), shared with the call screen. */
@SuppressWarnings("deprecation")
final class CallManager {
    private CallManager() {}

    static volatile InCallService service;
    static volatile CallAudioState audio;
    static final List<Call> calls = new CopyOnWriteArrayList<>();
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    /** Incoming calls from numbers not in contacts: call → time it started ringing. */
    private static final Map<Call, Long> unknownIncoming = new ConcurrentHashMap<>();
    /** Calls that already got the "connected" sound setup (volume, noise reduction, auto-record). */
    private static final Map<Call, Boolean> connected = new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static Context app;

    private static final Call.Callback CALLBACK = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            onState(call, state);
        }

        @Override
        public void onDetailsChanged(Call call, Call.Details details) {
            changed();
        }
    };

    // ---- called by CallService ----

    static void added(Context c, Call call) {
        app = c.getApplicationContext();
        calls.add(call);
        call.registerCallback(CALLBACK);
        if (isIncoming(call)) {
            String n = number(call);
            if (n != null && !Contacts.isKnown(app, n)) unknownIncoming.put(call, System.currentTimeMillis());
        }
        openScreen(app);
        // Post the notification a moment later: if the call screen opened, it is skipped (no pop-up over it).
        final Context c2 = app;
        MAIN.postDelayed(() -> Notif.updateCalls(c2), 900);
        changed();
    }

    static void removed(Context c, Call call) {
        call.unregisterCallback(CALLBACK);
        calls.remove(call);
        connected.remove(call);
        remember(call);
        if (!hasLiveCall()) allEnded(c.getApplicationContext());
        Notif.updateCalls(c.getApplicationContext());
        changed();
    }

    static void audioChanged(CallAudioState s) {
        audio = s;
        if (s != null && app != null && hasLiveCall()) CallAudio.onRouteChanged(app, s.getRoute());
        changed();
    }

    private static void onState(Call call, int state) {
        if (state == Call.STATE_DISCONNECTED) {
            remember(call);
            if (!hasLiveCall() && app != null) allEnded(app);
        }
        if (state == Call.STATE_ACTIVE && app != null && connected.put(call, Boolean.TRUE) == null) {
            onConnected(app, call);
        }
        if (app != null) Notif.updateCalls(app);
        changed();
    }

    private static void onConnected(Context c, Call call) {
        CallAudio.onConnected(c);
        if (CallAudio.prefs(c).getBoolean(CallAudio.K_AUTO_REC, false) && !RecorderService.running) {
            startRecording(c, call);
        }
    }

    /** Start recording this call. Turns the speaker on first if that setting is on. */
    static boolean startRecording(Context c, Call call) {
        if (CallAudio.prefs(c).getBoolean(CallAudio.K_REC_SPEAKER, false)) setSpeaker(true);
        return RecorderService.start(c, number(call));
    }

    private static void allEnded(Context c) {
        RecorderService.stop();
        CallAudio.onAllEnded(c);
    }

    /** Save a finished call from an unknown number, so a fake SMS that arrives later can be linked to it. */
    private static void remember(Call call) {
        Long start = unknownIncoming.remove(call);
        if (start == null || app == null) return;
        final String n = number(call);
        final long s = start, e = System.currentTimeMillis();
        final Context c = app;
        IO.execute(() -> {
            try {
                Store.get(c).addCall(n, s, e);
            } catch (RuntimeException ignored) {
            }
        });
    }

    static void openScreen(Context c) {
        Intent i = new Intent(c, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (RuntimeException ignored) {
            // The notification's full-screen intent still shows the call.
        }
    }

    // ---- listeners (call screen, home screen) ----

    static void listen(Runnable r) {
        listeners.add(r);
    }

    static void unlisten(Runnable r) {
        listeners.remove(r);
    }

    static void changed() {
        MAIN.post(() -> {
            for (Runnable r : listeners) r.run();
        });
    }

    // ---- queries ----

    static int state(Call call) {
        return call.getState();
    }

    static boolean isIncoming(Call call) {
        try {
            return call.getDetails().getCallDirection() == Call.Details.DIRECTION_INCOMING;
        } catch (RuntimeException e) {
            return state(call) == Call.STATE_RINGING;
        }
    }

    static String number(Call call) {
        if (call == null || call.getDetails() == null) return null;
        Uri h = call.getDetails().getHandle();
        if (h == null) return null;
        String s = h.getSchemeSpecificPart();
        return s == null || s.trim().isEmpty() ? null : s;
    }

    static boolean live(Call call) {
        int s = state(call);
        return s != Call.STATE_DISCONNECTED && s != Call.STATE_DISCONNECTING;
    }

    /** The call to show on screen: a ringing one first, then the one being dialled or talked on. */
    static Call primary() {
        Call ringing = null, active = null, holding = null, other = null;
        for (Call c : calls) {
            int s = state(c);
            if (s == Call.STATE_RINGING) ringing = c;
            else if (s == Call.STATE_ACTIVE || s == Call.STATE_DIALING || s == Call.STATE_CONNECTING
                    || s == Call.STATE_SELECT_PHONE_ACCOUNT || s == Call.STATE_NEW) active = c;
            else if (s == Call.STATE_HOLDING) holding = c;
            else other = c;
        }
        if (ringing != null) return ringing;
        if (active != null) return active;
        if (holding != null) return holding;
        return other;
    }

    /** Another live call besides the one shown (e.g. one on hold). */
    static Call secondary(Call shown) {
        for (Call c : calls) if (c != shown && live(c)) return c;
        return null;
    }

    static Call ringing() {
        for (Call c : calls) if (state(c) == Call.STATE_RINGING) return c;
        return null;
    }

    static boolean hasLiveCall() {
        for (Call c : calls) if (live(c)) return true;
        return false;
    }

    /** Unknown-number incoming calls happening right now: number → start time. */
    static List<Store.CallRow> liveUnknown() {
        List<Store.CallRow> out = new ArrayList<>();
        for (Map.Entry<Call, Long> e : unknownIncoming.entrySet()) {
            if (!live(e.getKey())) continue;
            String n = number(e.getKey());
            if (n == null) continue;
            Store.CallRow r = new Store.CallRow();
            r.raw = n;
            r.start = e.getValue();
            r.end = System.currentTimeMillis();
            out.add(r);
        }
        return out;
    }

    /** Phone is locked or its screen is off (e.g. in a pocket). */
    static boolean phoneLocked(Context c) {
        try {
            android.app.KeyguardManager km = c.getSystemService(android.app.KeyguardManager.class);
            android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
            return (km != null && km.isKeyguardLocked()) || (pm != null && !pm.isInteractive());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Android silences the ringtone when a volume button is pressed during ringing and tells the
     * phone app. On a locked phone that press declines the call (like the iPhone side button).
     */
    static void silenceRinger(Context c) {
        Call r = ringing();
        if (r == null) return;
        if (!CallAudio.prefs(c).getBoolean(CallAudio.K_VOL_REJECT, true)) return;
        if (!phoneLocked(c)) return;
        r.reject(false, null);
    }

    // ---- audio ----

    static boolean muted() {
        CallAudioState a = audio;
        return a != null && a.isMuted();
    }

    static boolean onSpeaker() {
        CallAudioState a = audio;
        return a != null && a.getRoute() == CallAudioState.ROUTE_SPEAKER;
    }

    static boolean onBluetooth() {
        CallAudioState a = audio;
        return a != null && a.getRoute() == CallAudioState.ROUTE_BLUETOOTH;
    }

    static void setMuted(boolean m) {
        InCallService s = service;
        if (s != null) s.setMuted(m);
    }

    static void setSpeaker(boolean on) {
        InCallService s = service;
        if (s != null) s.setAudioRoute(on ? CallAudioState.ROUTE_SPEAKER : CallAudioState.ROUTE_WIRED_OR_EARPIECE);
    }
}
