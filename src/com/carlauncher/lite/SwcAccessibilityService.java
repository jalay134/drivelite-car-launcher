package com.carlauncher.lite;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional global Steering Wheel Control interceptor.
 * Once enabled in Accessibility Settings (or via ADB), remapped steering buttons work
 * across Maps, Music, Android Auto, and the launcher.
 */
public class SwcAccessibilityService extends AccessibilityService {
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Unused: we only need hardware key-event filtering for steering wheel controls.
    }

    @Override
    public void onInterrupt() {}

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (SwcHelper.notifyIfCapturing(event)) {
            return true;
        }
        return SwcHelper.handleCustomMapping(this, event);
    }
}
