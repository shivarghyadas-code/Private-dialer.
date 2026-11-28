package com.shivarghya.dialer;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

/**
 * Does nothing by itself. While a call is on, Android gives silence to every app's
 * microphone except an app with an accessibility service turned on. Turning this on lets
 * Private Dialer's call recorder hear the call. It reads nothing on the screen.
 */
public class RecordHelper extends AccessibilityService {
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
