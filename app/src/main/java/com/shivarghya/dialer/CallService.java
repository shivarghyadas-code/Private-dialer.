package com.shivarghya.dialer;

import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;

/**
 * Android hands every phone call to this service once Private Dialer is the phone app.
 * The ringtone and vibration are still played by Android itself.
 */
public class CallService extends InCallService {

    @Override
    public void onCreate() {
        super.onCreate();
        CallManager.service = this;
        Notif.channels(this);
    }

    @Override
    public void onDestroy() {
        if (CallManager.service == this) CallManager.service = null;
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        CallManager.service = this;
        CallManager.added(this, call);
    }

    @Override
    public void onCallRemoved(Call call) {
        CallManager.removed(this, call);
    }

    /** Volume (or power) button pressed while ringing. */
    @Override
    public void onSilenceRinger() {
        CallManager.silenceRinger(this);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onCallAudioStateChanged(CallAudioState audioState) {
        CallManager.audioChanged(audioState);
    }
}
