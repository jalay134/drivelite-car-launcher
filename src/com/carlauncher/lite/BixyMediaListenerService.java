package com.carlauncher.lite;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.KeyEvent;

import java.util.List;

/**
 * Lightweight NotificationListenerService used ONLY to obtain active MediaController
 * sessions (Spotify, YouTube Music, VLC, stock players, Android Auto / ZLink) so Bixy
 * can reliably skip, go back, pause/play, and seek +/-10 seconds even inside Android Auto.
 */
public class BixyMediaListenerService extends NotificationListenerService {

    public static boolean isAccessEnabled(Context context) {
        try {
            String flat = Settings.Secure.getString(
                    context.getContentResolver(),
                    "enabled_notification_listeners"
            );
            if (flat == null || flat.isEmpty()) return false;
            String expected = context.getPackageName() + "/" + BixyMediaListenerService.class.getName();
            String expectedShort = context.getPackageName() + "/.BixyMediaListenerService";
            return flat.contains(expected) || flat.contains(expectedShort);
        } catch (Exception e) {
            return false;
        }
    }

    private static MediaController pickBestController(Context context) {
        if (!isAccessEnabled(context)) return null;
        try {
            MediaSessionManager msm = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            ComponentName cn = new ComponentName(context, BixyMediaListenerService.class);
            List<MediaController> list = msm.getActiveSessions(cn);
            if (list == null || list.isEmpty()) return null;

            MediaController firstFallback = list.get(0);
            for (MediaController mc : list) {
                PlaybackState st = mc.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                    return mc;
                }
            }
            for (MediaController mc : list) {
                String pkg = mc.getPackageName() != null ? mc.getPackageName().toLowerCase() : "";
                if (pkg.contains("gearhead") || pkg.contains("zlink") || pkg.contains("hr")
                        || pkg.contains("spotify") || pkg.contains("music") || pkg.contains("vlc")) {
                    return mc;
                }
            }
            return firstFallback;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static String nextTrack(Context context) {
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                mc.getTransportControls().skipToNext();
                return "Next track";
            } catch (Exception ignored) {
            }
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT);
        return "Next track";
    }

    public static String previousTrack(Context context) {
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                mc.getTransportControls().skipToPrevious();
                return "Previous track";
            } catch (Exception ignored) {
            }
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        return "Previous track";
    }

    public static String play(Context context) {
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                mc.getTransportControls().play();
                return "Playing";
            } catch (Exception ignored) {
            }
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY);
        return "Playing";
    }

    public static String pause(Context context) {
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                mc.getTransportControls().pause();
                return "Paused";
            } catch (Exception ignored) {
            }
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE);
        return "Paused";
    }

    public static String stop(Context context) {
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                mc.getTransportControls().stop();
                return "Stopped";
            } catch (Exception ignored) {
            }
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_STOP);
        return "Stopped";
    }

    /**
     * Seeks forward or backward by deltaMs (e.g. +10000 or -10000).
     * Uses exact live MediaController position on active sessions (works in Spotify,
     * YouTube Music, VLC, and Android Auto media sessions), with media-key fallback.
     */
    public static String seekBy(Context context, long deltaMs) {
        int secs = (int) Math.abs(Math.round(deltaMs / 1000.0));
        MediaController mc = pickBestController(context);
        if (mc != null) {
            try {
                PlaybackState st = mc.getPlaybackState();
                if (st != null) {
                    long basePos = st.getPosition();
                    if (basePos < 0L) basePos = 0L;
                    if (st.getState() == PlaybackState.STATE_PLAYING && st.getLastPositionUpdateTime() > 0L) {
                        long elapsed = SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime();
                        float speed = st.getPlaybackSpeed() > 0f ? st.getPlaybackSpeed() : 1.0f;
                        basePos += (long) (elapsed * speed);
                    }
                    long target = Math.max(0L, basePos + deltaMs);
                    mc.getTransportControls().seekTo(target);
                    return deltaMs >= 0
                            ? "Forward " + secs + " seconds"
                            : "Back " + secs + " seconds";
                }
            } catch (Exception ignored) {
            }
        }

        // Fallback: dispatch STEP_FORWARD/BACKWARD (API 23+) and FAST_FORWARD/REWIND media keys
        int stepKey = deltaMs >= 0 ? KeyEvent.KEYCODE_MEDIA_STEP_FORWARD : KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD;
        int ffKey = deltaMs >= 0 ? KeyEvent.KEYCODE_MEDIA_FAST_FORWARD : KeyEvent.KEYCODE_MEDIA_REWIND;
        if (Build.VERSION.SDK_INT >= 23) {
            sendMediaKey(context, stepKey);
        }
        sendMediaKey(context, ffKey);
        return deltaMs >= 0
                ? "Skipping forward " + secs + " seconds"
                : "Rewinding " + secs + " seconds";
    }

    public static void sendMediaKey(Context context, int keyCode) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }
}
