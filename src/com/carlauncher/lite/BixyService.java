package com.carlauncher.lite;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/**
 * BIXY: Always-on offline-first car voice assistant & startup welcome chime service.
 * Keeps listening politely in the background (even while Android Auto, Maps, or Night Clock is open),
 * speaks the startup greeting once per car start, and can be toggled ON/OFF anytime.
 */
public class BixyService extends Service implements TextToSpeech.OnInitListener, RecognitionListener {
    public static final String ACTION_START = "com.carlauncher.lite.BIXY_START";
    public static final String ACTION_STOP = "com.carlauncher.lite.BIXY_STOP";
    public static final String ACTION_LISTEN_NOW = "com.carlauncher.lite.BIXY_LISTEN_NOW";
    public static final String ACTION_GREET_NOW = "com.carlauncher.lite.BIXY_GREET_NOW";
    public static final String ACTION_GREET_IF_DUE = "com.carlauncher.lite.BIXY_GREET_IF_DUE";
    public static final String ACTION_STATUS = "com.carlauncher.lite.BIXY_STATUS";
    public static final String ACTION_EXEC_TEXT = "com.carlauncher.lite.BIXY_EXEC_TEXT";

    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_LAST_HEARD = "last_heard";
    public static final String EXTRA_LAST_REPLY = "last_reply";
    public static final String EXTRA_PARTIAL = "partial";
    public static final String EXTRA_RMS = "rms";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_TEXT = "text";

    public static final String STATE_OFF = "off";
    public static final String STATE_NO_MIC = "no_mic";
    public static final String STATE_NO_ENGINE = "no_engine";
    public static final String STATE_STANDBY = "standby";
    public static final String STATE_ACTIVE = "active";
    public static final String STATE_SPEAKING = "speaking";

    public static final String GREETING_TEXT =
            "Hi! Welcome to the car. Have a safe drive! "
                    + "I'm Bixy, your voice assistant. Please let me know if you need any assistance.";

    private static final String CHANNEL_ID = "drivelite_bixy";
    private static final int NOTIF_ID = 1002;
    private static final long GREETING_COOLDOWN_MS = 5 * 60_000L; // 5 minutes
    private static final long ACTIVE_WINDOW_MS = 10_000L;

    private static final String[] WAKE_WORDS = {
            "hey bixy", "hi bixy", "ok bixy", "okay bixy",
            "hey bixie", "hi bixie", "hey bixby", "hi bixby",
            "bixy", "bixie", "biksi", "bixi", "bixby", "big c", "pixy", "vixy", "bix"
    };

    // Shared in-process state for instant UI readout
    public static volatile String latestState = STATE_OFF;
    public static volatile String latestHeard = "";
    public static volatile String latestReply = "";
    public static volatile String latestPartial = "";
    public static volatile float latestRms = 0f;
    public static volatile String latestError = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean pendingGreeting = false;
    private boolean pendingListenAfterSpeak = false;
    private boolean ttsSpeaking = false;

    private SpeechRecognizer recognizer;
    private Intent recognizerIntent;
    private boolean isListening = false;
    private boolean activeCommandWindow = false;
    private int consecutiveErrors = 0;

    private final Runnable restartListenRunnable = new Runnable() {
        @Override
        public void run() {
            startListeningSafely();
        }
    };

    private final Runnable expireActiveWindowRunnable = new Runnable() {
        @Override
        public void run() {
            activeCommandWindow = false;
            if (TripStore.get(BixyService.this).isBixyEnabled() && hasMicPermission() && !ttsSpeaking) {
                setState(STATE_STANDBY);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForegroundSafely();
        initTts();
        initRecognizerIntent();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Always satisfy startForegroundService() contract immediately on Android 8–14
        // so calling stopSelf() for ACTION_STOP / Bixy OFF / cooldown never throws RemoteServiceException.
        startForegroundSafely();

        TripStore store = TripStore.get(this);
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            store.setBixyEnabled(false);
            stopListeningSafely();
            setState(STATE_OFF);
            stopForegroundSafely();
            stopSelf();
            return START_NOT_STICKY;
        }

        boolean shouldGreetNow = ACTION_GREET_NOW.equals(action);
        boolean shouldGreetIfDue = ACTION_GREET_IF_DUE.equals(action);
        boolean shouldListenNow = ACTION_LISTEN_NOW.equals(action);

        if (shouldGreetNow) {
            playWelcomeGreeting();
            if (store.isBixyEnabled() && hasMicPermission()) {
                handler.postDelayed(restartListenRunnable, 5_500L);
            }
            return START_STICKY;
        }

        if (shouldGreetIfDue && store.isBixyGreetingEnabled()) {
            long now = System.currentTimeMillis();
            if (now - store.getBixyLastGreetingMs() >= GREETING_COOLDOWN_MS) {
                store.setBixyLastGreetingMs(now);
                playWelcomeGreeting();
            }
        }

        if (!store.isBixyEnabled()) {
            stopListeningSafely();
            setState(STATE_OFF);
            // Allow greeting to finish before stopping if greeting was triggered
            if (!pendingGreeting && !ttsSpeaking) {
                stopForegroundSafely();
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        if (!hasMicPermission()) {
            setState(STATE_NO_MIC);
            return START_STICKY;
        }

        if (shouldListenNow) {
            openActiveWindow(true);
            return START_STICKY;
        }

        if (!ttsSpeaking && !pendingGreeting && !isListening) {
            handler.removeCallbacks(restartListenRunnable);
            handler.postDelayed(restartListenRunnable, 500L);
        }
        return START_STICKY;
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(this, this);
        } catch (Exception ignored) {
            ttsReady = false;
        }
    }

    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS && tts != null) {
            try {
                int res = tts.setLanguage(new Locale("en", "IN"));
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.US);
                }
                selectBestFemaleVoice(tts);
                tts.setSpeechRate(0.96f);
                tts.setPitch(1.06f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                ttsSpeaking = true;
                                stopListeningSafely();
                                setState(STATE_SPEAKING);
                            }
                        });
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                onTtsFinished();
                            }
                        });
                    }

                    @Override
                    public void onError(String utteranceId) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                onTtsFinished();
                            }
                        });
                    }
                });
                ttsReady = true;
                if (pendingGreeting) {
                    pendingGreeting = false;
                    speakGreetingAfterChime();
                }
            } catch (Exception ignored) {
                ttsReady = false;
            }
        }
    }

    private void onTtsFinished() {
        ttsSpeaking = false;
        TripStore store = TripStore.get(this);
        if (!store.isBixyEnabled()) {
            setState(STATE_OFF);
            stopForegroundSafely();
            stopSelf();
            return;
        }
        if (!hasMicPermission()) {
            setState(STATE_NO_MIC);
            return;
        }
        if (pendingListenAfterSpeak) {
            pendingListenAfterSpeak = false;
            activeCommandWindow = true;
            setState(STATE_ACTIVE);
            handler.removeCallbacks(expireActiveWindowRunnable);
            handler.postDelayed(expireActiveWindowRunnable, ACTIVE_WINDOW_MS);
            handler.removeCallbacks(restartListenRunnable);
            handler.postDelayed(restartListenRunnable, 200L);
        } else {
            setState(activeCommandWindow ? STATE_ACTIVE : STATE_STANDBY);
            handler.removeCallbacks(restartListenRunnable);
            handler.postDelayed(restartListenRunnable, 450L);
        }
    }

    private void playWelcomeGreeting() {
        latestReply = GREETING_TEXT;
        if (!ttsReady) {
            pendingGreeting = true;
            playSoftChime();
            return;
        }
        speakGreetingAfterChime();
    }

    private void speakGreetingAfterChime() {
        playSoftChime();
        stopListeningSafely();
        ttsSpeaking = true;
        setState(STATE_SPEAKING);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                speakRaw(GREETING_TEXT, "bixy_greet", false);
            }
        }, 420L);
    }

    /**
     * Picks the warmest, highest-quality installed offline English female voice
     * (preferring en-IN, then en-GB/en-US, avoiding obvious male voices).
     */
    private void selectBestFemaleVoice(TextToSpeech engine) {
        if (Build.VERSION.SDK_INT < 21 || engine == null) return;
        try {
            Set<Voice> voices = engine.getVoices();
            if (voices == null || voices.isEmpty()) return;

            Voice best = null;
            int bestScore = Integer.MIN_VALUE;

            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                String lang = v.getLocale().getLanguage();
                if (lang == null || !lang.equalsIgnoreCase("en")) continue;

                String name = v.getName() != null ? v.getName().toLowerCase(Locale.US) : "";
                String country = v.getLocale().getCountry() != null ? v.getLocale().getCountry().toUpperCase(Locale.US) : "";

                int score = 0;
                // Strongly prefer offline voices so greeting works without internet
                if (!v.isNetworkConnectionRequired()) score += 40;
                if (v.getQuality() >= Voice.QUALITY_HIGH) score += 25;
                else if (v.getQuality() >= Voice.QUALITY_NORMAL) score += 10;

                // Regional preference: India English first, then US/GB
                if ("IN".equals(country)) score += 30;
                else if ("US".equals(country)) score += 20;
                else if ("GB".equals(country)) score += 18;

                // Female voice heuristics across Google, Samsung, Microsoft, and stock engines
                if (name.contains("female") || name.contains("woman")
                        || name.contains("neerja") || name.contains("heera") || name.contains("aditi")
                        || name.contains("veena") || name.contains("kavya") || name.contains("meera")
                        || name.contains("aria") || name.contains("jenny") || name.contains("ava")
                        || name.contains("emma") || name.contains("sonia") || name.contains("samantha")
                        || name.contains("karen") || name.contains("moira") || name.contains("tessa")
                        || name.contains("serena") || name.contains("zoe") || name.contains("allison")
                        || name.contains("en-in-x-enc") || name.contains("en-in-x-ene")
                        || name.contains("en-us-x-sfg") || name.contains("en-us-x-tpc")
                        || name.contains("en-us-x-tpf") || name.contains("en-us-x-iog")
                        || name.contains("en-gb-x-gba") || name.contains("en-gb-x-gbc")) {
                    score += 55;
                }
                if (name.contains("wavenet") || name.contains("neural") || name.contains("hd")) {
                    score += 15;
                }
                if (name.contains("male") && !name.contains("female")) {
                    score -= 80;
                }
                if (name.contains("rishi") || name.contains("daniel") || name.contains("david")
                        || name.contains("george") || name.contains("mark") || name.contains("prabhat")
                        || name.contains("en-in-x-end") || name.contains("en-gb-x-rjs")
                        || name.contains("en-us-x-iom") || name.contains("en-us-x-tpd")) {
                    score -= 70;
                }

                if (score > bestScore) {
                    bestScore = score;
                    best = v;
                }
            }

            if (best != null) {
                engine.setVoice(best);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Synthesizes a warm, smooth dual-note car startup chime (E5 -> A5)
     * with soft fade-in/out envelope — zero bundled audio files needed.
     */
    private void playSoftChime() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                playWarmToneSequence(new double[]{659.25, 880.0}, new int[]{180, 320}, 0.28);
            }
        }).start();
    }

    private void playListenBeep() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                playWarmToneSequence(new double[]{880.0}, new int[]{120}, 0.22);
            }
        }).start();
    }

    private void playWarmToneSequence(double[] freqs, int[] durationsMs, double volume) {
        AudioTrack track = null;
        try {
            int sampleRate = 24000;
            int gapSamples = (int) (sampleRate * 0.025);
            int totalSamples = 0;
            for (int i = 0; i < durationsMs.length; i++) {
                totalSamples += (int) (sampleRate * (durationsMs[i] / 1000.0));
                if (i < durationsMs.length - 1) totalSamples += gapSamples;
            }
            short[] pcm = new short[totalSamples];
            int cursor = 0;
            for (int i = 0; i < freqs.length; i++) {
                int len = (int) (sampleRate * (durationsMs[i] / 1000.0));
                double freq = freqs[i];
                int fadeIn = Math.max(1, (int) (sampleRate * 0.015));
                for (int s = 0; s < len; s++) {
                    double t = s / (double) sampleRate;
                    // Smooth attack + exponential bell decay
                    double env = s < fadeIn
                            ? (s / (double) fadeIn)
                            : Math.exp(-3.4 * ((s - fadeIn) / (double) Math.max(1, len - fadeIn)));
                    // Gentle fundamental + subtle warm 2nd harmonic
                    double wave = (0.82 * Math.sin(2.0 * Math.PI * freq * t))
                            + (0.18 * Math.sin(2.0 * Math.PI * (freq * 2.0) * t));
                    double sample = wave * env * volume;
                    pcm[cursor++] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample * 32767.0));
                }
                if (i < freqs.length - 1) {
                    cursor += gapSamples;
                }
            }

            int bufBytes = pcm.length * 2;
            track = new AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes,
                    AudioTrack.MODE_STATIC
            );
            track.write(pcm, 0, pcm.length);
            track.play();
            Thread.sleep((long) ((pcm.length / (double) sampleRate) * 1000L) + 120L);
        } catch (Exception ignored) {
            // Fallback to ToneGenerator if AudioTrack fails on a quirky head unit
            try {
                final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 50);
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 200);
                Thread.sleep(260L);
                tg.release();
            } catch (Exception ignored2) {
            }
        } finally {
            if (track != null) {
                try {
                    track.stop();
                    track.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void speakReply(String text, boolean listenAfter) {
        if (text == null || text.isEmpty()) return;
        latestReply = text;
        if (!TripStore.get(this).isBixyVoiceRepliesEnabled() && !listenAfter) {
            broadcastStatus();
            return;
        }
        speakRaw(text, "bixy_reply_" + System.currentTimeMillis(), listenAfter);
    }

    private void speakRaw(String text, String utteranceId, boolean listenAfter) {
        if (!ttsReady || tts == null) {
            pendingListenAfterSpeak = false;
            ttsSpeaking = false;
            if (listenAfter) {
                activeCommandWindow = true;
                setState(STATE_ACTIVE);
                handler.postDelayed(restartListenRunnable, 200L);
            }
            return;
        }
        pendingListenAfterSpeak = listenAfter;
        ttsSpeaking = true;
        stopListeningSafely();
        setState(STATE_SPEAKING);
        Bundle params = new Bundle();
        params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId);
        } catch (Exception e) {
            onTtsFinished();
        }
    }

    private void initRecognizerIntent() {
        recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
    }

    private void openActiveWindow(boolean withBeep) {
        activeCommandWindow = true;
        handler.removeCallbacks(expireActiveWindowRunnable);
        handler.postDelayed(expireActiveWindowRunnable, ACTIVE_WINDOW_MS);
        setState(STATE_ACTIVE);
        if (withBeep) {
            playListenBeep();
        }
        stopListeningSafely();
        handler.removeCallbacks(restartListenRunnable);
        handler.postDelayed(restartListenRunnable, withBeep ? 180L : 80L);
    }

    private void startListeningSafely() {
        if (!TripStore.get(this).isBixyEnabled()) {
            setState(STATE_OFF);
            return;
        }
        if (!hasMicPermission()) {
            setState(STATE_NO_MIC);
            return;
        }
        if (ttsSpeaking || isListening) return;

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setState(STATE_NO_ENGINE);
            return;
        }

        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(this);
            }
            recognizer.startListening(recognizerIntent);
            isListening = true;
            setState(activeCommandWindow ? STATE_ACTIVE : STATE_STANDBY);
        } catch (Exception e) {
            isListening = false;
            destroyRecognizer();
            scheduleRestart(2_500L);
        }
    }

    private void stopListeningSafely() {
        handler.removeCallbacks(restartListenRunnable);
        if (recognizer != null) {
            try {
                recognizer.stopListening();
                recognizer.cancel();
            } catch (Exception ignored) {
            }
        }
        isListening = false;
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
            }
            recognizer = null;
        }
        isListening = false;
    }

    private void scheduleRestart(long delayMs) {
        handler.removeCallbacks(restartListenRunnable);
        if (TripStore.get(this).isBixyEnabled() && hasMicPermission() && !ttsSpeaking) {
            handler.postDelayed(restartListenRunnable, delayMs);
        }
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
        isListening = true;
        consecutiveErrors = 0;
        setState(activeCommandWindow ? STATE_ACTIVE : STATE_STANDBY);
    }

    @Override
    public void onBeginningOfSpeech() {}

    private long lastRmsBroadcastMs = 0L;

    @Override
    public void onRmsChanged(float rmsdB) {
        latestRms = rmsdB;
        if (!activeCommandWindow) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastRmsBroadcastMs >= 65L) {
            lastRmsBroadcastMs = now;
            broadcastStatus();
        }
    }

    @Override
    public void onBufferReceived(byte[] buffer) {}

    @Override
    public void onEndOfSpeech() {
        isListening = false;
    }

    @Override
    public void onError(int error) {
        isListening = false;
        if (!TripStore.get(this).isBixyEnabled() || ttsSpeaking) return;

        long delay;
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            if (activeCommandWindow) {
                latestError = "Didn't hear anything — tap Mic to speak again.";
                broadcastStatus();
            }
            delay = 650L;
        } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            latestError = "Microphone permission needed.";
            setState(STATE_NO_MIC);
            return;
        } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
            destroyRecognizer();
            latestError = "Mic busy — retrying...";
            broadcastStatus();
            delay = 1_500L;
        } else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
            latestError = "Offline voice pack missing. Tap System Mic or download offline English speech.";
            consecutiveErrors++;
            broadcastStatus();
            delay = consecutiveErrors >= 3 ? 8_000L : 3_000L;
        } else if (error == SpeechRecognizer.ERROR_AUDIO) {
            latestError = "Audio input error (mic used by another app?).";
            consecutiveErrors++;
            broadcastStatus();
            delay = consecutiveErrors >= 3 ? 8_000L : 3_000L;
        } else {
            latestError = "Speech engine error (" + error + "). Tap System Mic to speak.";
            consecutiveErrors++;
            broadcastStatus();
            if (consecutiveErrors >= 4) {
                destroyRecognizer();
                delay = 8_000L;
            } else if (consecutiveErrors >= 2) {
                delay = 4_000L;
            } else {
                delay = 2_000L;
            }
        }
        scheduleRestart(delay);
    }

    @Override
    public void onResults(Bundle results) {
        isListening = false;
        consecutiveErrors = 0;
        latestError = "";
        ArrayList<String> matches = results != null
                ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                : null;
        if (matches != null && !matches.isEmpty()) {
            latestPartial = "";
            handleTranscript(matches);
        } else {
            scheduleRestart(450L);
        }
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        if (partialResults == null) return;
        ArrayList<String> partial = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (partial != null && !partial.isEmpty() && partial.get(0) != null) {
            String txt = partial.get(0).trim();
            if (!txt.isEmpty()) {
                latestPartial = txt;
                // If user starts saying "Bixy" live in standby, pop up the animated overlay!
                if (!activeCommandWindow && stripWakeWord(txt.toLowerCase(Locale.US)) != null) {
                    activeCommandWindow = true;
                    handler.removeCallbacks(expireActiveWindowRunnable);
                    handler.postDelayed(expireActiveWindowRunnable, ACTIVE_WINDOW_MS);
                    setState(STATE_ACTIVE);
                } else if (activeCommandWindow) {
                    broadcastStatus();
                }
            }
        }
    }

    @Override
    public void onEvent(int eventType, Bundle params) {}

    private void handleTranscript(ArrayList<String> matches) {
        String primary = matches.get(0);
        latestHeard = primary;
        latestError = "";
        broadcastStatus();

        // Try each alternative hypothesis in case wake word appeared in #2
        for (String raw : matches) {
            if (raw == null) continue;
            String lower = raw.toLowerCase(Locale.US).trim();

            String stripped = stripWakeWord(lower);
            if (stripped != null) {
                // Wake word heard!
                if (stripped.isEmpty()) {
                    // User just said "Bixy" -> answer and keep animated overlay open
                    activeCommandWindow = true;
                    latestReply = "Listening...";
                    handler.removeCallbacks(expireActiveWindowRunnable);
                    handler.postDelayed(expireActiveWindowRunnable, ACTIVE_WINDOW_MS);
                    playListenBeep();
                    speakRaw("Yes?", "bixy_yes", true);
                    return;
                }
                if (processCommand(stripped)) return;
            }

            if (activeCommandWindow) {
                if (processCommand(lower)) return;
            }
        }

        if (activeCommandWindow) {
            latestReply = "Didn't match command: \"" + primary + "\"";
            broadcastStatus();
        }

        scheduleRestart(450L);
    }

    private boolean processCommand(String cmdText) {
        BixyCommandHandler.Result res = BixyCommandHandler.execute(this, cmdText);
        if (!res.matched) return false;

        activeCommandWindow = false;
        latestError = "";
        handler.removeCallbacks(expireActiveWindowRunnable);
        latestReply = res.spokenReply != null ? res.spokenReply : "Done";
        broadcastStatus();

        if (res.disableBixy) {
            TripStore.get(this).setBixyEnabled(false);
            stopListeningSafely();
            speakRaw(res.spokenReply, "bixy_bye", false);
            return true;
        }

        if (res.spokenReply != null && !res.spokenReply.isEmpty()) {
            speakReply(res.spokenReply, false);
        } else {
            scheduleRestart(450L);
        }
        return true;
    }

    /**
     * Returns command text after the wake word, "" if only wake word was said,
     * or null if no wake word matched.
     */
    private String stripWakeWord(String lower) {
        for (String w : WAKE_WORDS) {
            if (lower.equals(w)) return "";
            int idx = lower.indexOf(w);
            if (idx >= 0) {
                String after = lower.substring(idx + w.length()).replaceAll("^[\\s,.:;!?-]+", "").trim();
                return after;
            }
        }
        return null;
    }

    private boolean hasMicPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void setState(String state) {
        latestState = state;
        updateNotification(state);
        broadcastStatus();
    }

    private void broadcastStatus() {
        Intent i = new Intent(ACTION_STATUS);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, latestState);
        i.putExtra(EXTRA_LAST_HEARD, latestHeard);
        i.putExtra(EXTRA_LAST_REPLY, latestReply);
        i.putExtra(EXTRA_PARTIAL, latestPartial);
        i.putExtra(EXTRA_RMS, latestRms);
        i.putExtra(EXTRA_ERROR, latestError);
        sendBroadcast(i);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Bixy Voice Assistant",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 1, open, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("Bixy Voice Assistant")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void startForegroundSafely() {
        Notification notif = buildNotification("Say \"Bixy\" followed by a command");
        try {
            if (Build.VERSION.SDK_INT >= 30 && hasMicPermission()) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else if (Build.VERSION.SDK_INT < 34) {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception ignored) {
            if (Build.VERSION.SDK_INT < 34) {
                try {
                    startForeground(NOTIF_ID, notif);
                } catch (Exception ignored2) {
                }
            }
        }
    }

    private void stopForegroundSafely() {
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
    }

    private void updateNotification(String state) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String txt;
        switch (state) {
            case STATE_ACTIVE: txt = "Listening for command..."; break;
            case STATE_SPEAKING: txt = "Speaking..."; break;
            case STATE_NO_MIC: txt = "Mic permission needed"; break;
            case STATE_NO_ENGINE: txt = "No speech engine installed"; break;
            case STATE_OFF: txt = "Off"; break;
            default: txt = "Always on · Say \"Bixy\""; break;
        }
        try {
            nm.notify(NOTIF_ID, buildNotification(txt));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(restartListenRunnable);
        handler.removeCallbacks(expireActiveWindowRunnable);
        destroyRecognizer();
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
