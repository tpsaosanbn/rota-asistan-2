package com.rota.assistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import java.util.ArrayList;

/**
 * Reliable 2-Tier Voice Capture Manager:
 * 1) Releases WakeWordService hardware mic completely first (160ms settle).
 * 2) Uses Android SpeechRecognizer if selected/available, AND automatically falls back
 *    to built-in offline Vosk Turkish SpeechService if Android SpeechRecognizer fails or returns audio/client error.
 * 3) Always tears down mic immediately after result/error so the green mic privacy dot turns off right away.
 */
public final class VoiceInputManager {
    public interface Listener {
        void onListeningStarted();
        void onPartialText(String text);
        void onRms(float rmsDb);
        void onFinalText(String text);
        void onError(String message);
    }

    private final Activity activity;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SpeechRecognizer androidRecognizer;
    private Model voskModel;
    private SpeechService voskService;
    private boolean active = false;
    private String lastPartial = "";

    public VoiceInputManager(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    public boolean isActive() {
        return active;
    }

    public void start() {
        stop();
        active = true;
        WakeWordService.pauseListening(activity);
        lastPartial = "";

        // Wait 180ms so WakeWordService finishes releasing AudioRecord cleanly
        handler.postDelayed(() -> {
            if (!active) return;
            String pref = SecureKeyStore.getMicEngine(activity);
            if (SecureKeyStore.MIC_VOSK.equals(pref)) {
                startVoskCapture();
            } else if (SpeechRecognizer.isRecognitionAvailable(activity)) {
                startAndroidSpeechRecognizer();
            } else {
                startVoskCapture();
            }
        }, 180);
    }

    public void stop() {
        active = false;
        handler.removeCallbacksAndMessages(null);
        destroyAndroidRecognizer();
        destroyVoskService();
    }

    private void startAndroidSpeechRecognizer() {
        try {
            destroyAndroidRecognizer();
            androidRecognizer = SpeechRecognizer.createSpeechRecognizer(activity);
            androidRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    if (active) listener.onListeningStarted();
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {
                    if (active) listener.onRms(rmsdB);
                }
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int error) {
                    if (!active) return;
                    destroyAndroidRecognizer();
                    // If Google/Android recognizer failed due to audio/client/network/busy, fall back to offline Vosk!
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        startVoskCapture();
                        return;
                    }
                    if (!lastPartial.trim().isEmpty()) {
                        String fallback = lastPartial.trim();
                        active = false;
                        listener.onFinalText(fallback);
                        return;
                    }
                    active = false;
                    listener.onError("Ses algılanamadı, tekrar dokunup konuş.");
                }
                @Override public void onResults(Bundle results) {
                    if (!active) return;
                    active = false;
                    destroyAndroidRecognizer();
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty() && !list.get(0).trim().isEmpty()) {
                        listener.onFinalText(list.get(0).trim());
                    } else if (!lastPartial.trim().isEmpty()) {
                        listener.onFinalText(lastPartial.trim());
                    } else {
                        listener.onError("Ne dediğini duyamadım, tekrar dener misin?");
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    if (!active) return;
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        lastPartial = list.get(0);
                        listener.onPartialText(lastPartial);
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
            androidRecognizer.startListening(intent);
        } catch (Exception e) {
            destroyAndroidRecognizer();
            startVoskCapture();
        }
    }

    private void startVoskCapture() {
        if (!active) return;
        listener.onPartialText("Çevrimdışı Türkçe kulak açılıyor…");
        if (voskModel != null) {
            runVoskService();
            return;
        }
        StorageService.unpack(activity, "model-tr", "model",
                loadedModel -> {
                    voskModel = loadedModel;
                    if (active) runVoskService();
                },
                err -> {
                    active = false;
                    listener.onError("Ses motoru başlatılamadı: " + err.getMessage());
                });
    }

    private void runVoskService() {
        try {
            destroyVoskService();
            Recognizer rec = new Recognizer(voskModel, 16000.0f);
            voskService = new SpeechService(rec, 16000.0f);
            listener.onListeningStarted();
            // Auto-timeout after 8 seconds if user stops talking
            handler.postDelayed(() -> {
                if (!active) return;
                String partial = lastPartial.trim();
                stop();
                if (!partial.isEmpty()) {
                    listener.onFinalText(partial);
                } else {
                    listener.onError("Ses gelmedi, tekrar dokun.");
                }
            }, 8000);

            voskService.startListening(new org.vosk.android.RecognitionListener() {
                @Override public void onPartialResult(String hypothesis) {
                    if (!active) return;
                    String t = parseJson(hypothesis, "partial");
                    if (!t.isEmpty()) {
                        lastPartial = t;
                        listener.onPartialText(t);
                        listener.onRms(6f);
                    }
                }
                @Override public void onResult(String hypothesis) {
                    if (!active) return;
                    String t = parseJson(hypothesis, "text");
                    if (t.isEmpty()) t = lastPartial.trim();
                    if (!t.isEmpty()) {
                        stop();
                        listener.onFinalText(t);
                    }
                }
                @Override public void onFinalResult(String hypothesis) {
                    if (!active) return;
                    String t = parseJson(hypothesis, "text");
                    if (t.isEmpty()) t = lastPartial.trim();
                    stop();
                    if (!t.isEmpty()) listener.onFinalText(t);
                    else listener.onError("Ses algılanamadı.");
                }
                @Override public void onError(Exception exception) {
                    if (!active) return;
                    stop();
                    listener.onError("Mikrofon hatası: " + exception.getMessage());
                }
                @Override public void onTimeout() {
                    if (!active) return;
                    String t = lastPartial.trim();
                    stop();
                    if (!t.isEmpty()) listener.onFinalText(t);
                    else listener.onError("Dinleme süresi doldu.");
                }
            });
        } catch (Exception e) {
            stop();
            listener.onError("Mikrofon açılamadı.");
        }
    }

    private String parseJson(String raw, String key) {
        if (raw == null || raw.isEmpty()) return "";
        try { return new JSONObject(raw).optString(key, "").trim(); } catch (Exception ignored) { return ""; }
    }

    private void destroyAndroidRecognizer() {
        if (androidRecognizer != null) {
            try { androidRecognizer.cancel(); } catch (Exception ignored) {}
            try { androidRecognizer.destroy(); } catch (Exception ignored) {}
            androidRecognizer = null;
        }
    }

    private void destroyVoskService() {
        if (voskService != null) {
            try { voskService.stop(); } catch (Exception ignored) {}
            try { voskService.shutdown(); } catch (Exception ignored) {}
            voskService = null;
        }
    }

    public void destroy() {
        stop();
        if (voskModel != null) {
            try { voskModel.close(); } catch (Exception ignored) {}
            voskModel = null;
        }
    }
}
