package com.shivarghya.dialer;

import android.net.Uri;
import android.telecom.Call;
import android.telecom.CallScreeningService;

/** Rejects calls from numbers on Scam Shield's block list before the phone rings. */
public class Screening extends CallScreeningService {
    @Override
    public void onScreenCall(Call.Details d) {
        CallResponse.Builder r = new CallResponse.Builder();
        try {
            boolean incoming = d.getCallDirection() == Call.Details.DIRECTION_INCOMING;
            Uri h = d.getHandle();
            String num = h == null ? null : h.getSchemeSpecificPart();
            if (incoming && num != null && Store.get(this).isBlocked(num)) {
                r.setDisallowCall(true).setRejectCall(true).setSkipNotification(true).setSkipCallLog(false);
                Notif.blockedCall(this, num);
            }
        } catch (RuntimeException ignored) {
        }
        respondToCall(d, r.build());
    }
}
