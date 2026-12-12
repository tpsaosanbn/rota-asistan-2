package com.rota.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Gemini-style translucent floating assistant sheet over any foreground app or lock screen.
 * Uses VoiceInputManager (with automatic offline Vosk fallback) and tears down mic immediately after command.
 */
public class AssistOverlayActivity extends AppCompatActivity implements ActionExecutor.Host {
    private static final int REQ_CONTACT_PICK = 202;
    private static final int REQ_PERMISSIONS = 203;
    private static final int REQ_GALLERY_PICK = 204;

    private AiOrbView orb;
    private TextView txtTitle, txtScreenBadge, txtResponse;
    private EditText input;
    private LinearLayout chipsRow;

    private OnlineAiClient aiClient;
    private ActionExecutor executor;
    private VoiceInputManager voiceManager;
    private TextToSpeech tts;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean awaitingYesNo = false;
    private Runnable pendingYesAction, pendingNoAction;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureLockScreen();
        setContentView(R.layout.activity_assist_overlay);

        aiClient = new OnlineAiClient(this);
        executor = new ActionExecutor(this);
        initVoiceManager();
        initTts();
        bindViews();
        updateScreenBadge();

        if (getIntent() != null) {
            handleOverlayExtras(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) handleOverlayExtras(intent);
    }

    private void handleOverlayExtras(Intent intent) {
        if (intent.hasExtra("agent_result")) {
            String res = intent.getStringExtra("agent_result");
            intent.removeExtra("agent_result");
            if (res != null && !res.isEmpty()) {
                txtResponse.setText(res);
                speak(res, "reply");
            }
            return;
        }
        if (intent.getBooleanExtra(WakeWordService.EXTRA_WAKE_TRIGGERED, false)) {
            intent.removeExtra(WakeWordService.EXTRA_WAKE_TRIGGERED);
            handler.postDelayed(this::startVoiceCapture, 250);
        }
    }

    private void configureLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km != null) {
                try { km.requestDismissKeyguard(this, null); } catch (Exception ignored) {}
            }
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
    }

    private void initVoiceManager() {
        voiceManager = new VoiceInputManager(this, new VoiceInputManager.Listener() {
            @Override public void onListeningStarted() {
                orb.setMode(AiOrbView.MODE_LISTENING);
                txtTitle.setText(awaitingYesNo ? "Evet mi Hayır mı? Dinliyorum…" : "Dinliyorum… Konuş!");
            }
            @Override public void onPartialText(String text) {
                txtResponse.setText("\"" + text + "\"");
            }
            @Override public void onRms(float rmsDb) {
                orb.setVoiceEnergy(rmsDb);
            }
            @Override public void onFinalText(String text) {
                orb.setMode(AiOrbView.MODE_IDLE);
                txtTitle.setText("Rota OS");
                handleUserText(text);
            }
            @Override public void onError(String message) {
                orb.setMode(AiOrbView.MODE_IDLE);
                txtTitle.setText("Rota OS");
                txtResponse.setText(message);
            }
        });
    }

    private void bindViews() {
        orb = findViewById(R.id.ov_orb);
        txtTitle = findViewById(R.id.ov_title);
        txtScreenBadge = findViewById(R.id.ov_screen_badge);
        txtResponse = findViewById(R.id.ov_response);
        input = findViewById(R.id.ov_input);
        chipsRow = findViewById(R.id.ov_chips);

        findViewById(R.id.overlay_backdrop).setOnClickListener(v -> finish());
        findViewById(R.id.ov_btn_close).setOnClickListener(v -> finish());
        findViewById(R.id.ov_btn_open_full).setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class));
            finish();
        });
        orb.setOnClickListener(v -> startVoiceCapture());
        findViewById(R.id.ov_mic).setOnClickListener(v -> startVoiceCapture());
        findViewById(R.id.ov_send).setOnClickListener(v -> submitInput());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitInput();
                return true;
            }
            return false;
        });

        String[][] chips = {
                {"🌐 Yazıyı Çevir", "Ekrandaki yazıyı Türkçeye çevir"},
                {"👀 Ekranda Ne Var?", "Bu ekranda ne var özetle"},
                {"⏭ Reklamı Atla", "Reklamı atla"},
                {"🎵 Şarkıyı Değiştir", "Şarkıyı değiştir"},
                {"🛡 VPN Başlat", "VPN'e gir ve başlat"},
                {"🖼 Duvar Kağıdı", "Ekrandakini duvar kağıdım yap"}
        };
        float d = getResources().getDisplayMetrics().density;
        for (String[] c : chips) {
            TextView tv = new TextView(this);
            tv.setText(c[0]);
            tv.setTextSize(11);
            tv.setTextColor(0xFFF8FAFC);
            tv.setBackgroundResource(R.drawable.bg_bento_card);
            tv.setPadding((int) (11 * d), (int) (7 * d), (int) (11 * d), (int) (7 * d));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = (int) (7 * d);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> handleUserText(c[1]));
            chipsRow.addView(tv);
        }
    }

    private void updateScreenBadge() {
        String ctx = RotaAccessibilityService.getLastScreenContextText();
        String img = RotaAccessibilityService.getLastScreenshotBase64();
        if (!img.isEmpty()) {
            txtScreenBadge.setText("Ekran + Görsel Algılandı ✅");
        } else if (!ctx.isEmpty()) {
            txtScreenBadge.setText("Ekran Metni Algılandı ✅");
        } else if (RotaAccessibilityService.isRunning()) {
            txtScreenBadge.setText("Ekran Okuma Hazır ✅");
        } else {
            txtScreenBadge.setText("Ekran Okuma için Erişilebilirlik izni açılabilir");
        }
    }

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                try { tts.setLanguage(Locale.forLanguageTag("tr-TR")); } catch (Exception ignored) {}
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        if ("confirm_yesno".equals(utteranceId) || "listen_next".equals(utteranceId)) {
                            handler.post(() -> startVoiceCapture());
                        }
                    }
                    @Override public void onError(String utteranceId) {}
                });
            }
        });
    }

    private void speak(String text, String uttId) {
        if (!SecureKeyStore.isTtsEnabled(this) || tts == null || text == null || text.isEmpty()) return;
        try {
            String clean = text.length() > 260 ? text.substring(0, 260) : text;
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId);
        } catch (Exception ignored) {}
    }

    private void submitInput() {
        String s = input.getText().toString().trim();
        if (s.isEmpty()) return;
        input.setText("");
        handleUserText(s);
    }

    private void handleUserText(String text) {
        if (awaitingYesNo) {
            awaitingYesNo = false;
            String norm = AppLauncherHelper.normalize(text);
            if (norm.contains("evet") || norm.contains("tamam") || norm.contains("onay") || norm.contains("gonder") || norm.equals("ok")) {
                if (pendingYesAction != null) pendingYesAction.run();
            } else {
                if (pendingNoAction != null) pendingNoAction.run();
            }
            pendingYesAction = null;
            pendingNoAction = null;
            return;
        }

        if (executor.isAwaitingPlanTime() && executor.tryHandleAwaitingPlanTime(text)) {
            return;
        }

        ChatStorage.Session session = ChatStorage.getOrCreateActiveSession(this);
        ChatStorage.appendMessage(this, session.id, new ChatStorage.Message("user", text, System.currentTimeMillis(), ""));

        LocalCommandEngine.ParsedCommand local = LocalCommandEngine.tryParse(text);
        if (local != null) {
            executor.dispatch(local.action, local.args, "Yerel Motor");
            return;
        }

        if (!SecureKeyStore.hasAiConfigured(this)) {
            onAssistantReply("Ekranı çevirmek veya yapay zekâya serbest soru sormak için Tam Ekran > Ayarlar'dan ücretsiz Gemini veya Groq anahtarı ekleyebilirsin.", "Kurulum", false);
            return;
        }

        orb.setMode(AiOrbView.MODE_THINKING);
        txtTitle.setText("Rota OS · Düşünüyor…");
        txtResponse.setText("Ekran inceleniyor ve yanıt hazırlanıyor…");

        String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm Z (EEEE)", Locale.forLanguageTag("tr-TR")).format(new Date());
        List<ChatStorage.Message> turn = new ArrayList<>(session.messages);
        String screenCtx = RotaAccessibilityService.getLastScreenContextText();
        String screenImg = RotaAccessibilityService.getLastScreenshotBase64();

        aiClient.ask(turn, nowStr, "", screenCtx, screenImg, res -> runOnUiThread(() -> {
            orb.setMode(AiOrbView.MODE_IDLE);
            txtTitle.setText("Rota OS");
            if (!res.action.isEmpty()) {
                try {
                    executor.dispatch(res.action, new JSONObject(res.arguments), SecureKeyStore.providerDisplayName(this));
                } catch (Exception e) {
                    onAssistantReply("Komut çalıştırılamadı.", "Hata", false);
                }
            } else {
                onAssistantReply(res.text, SecureKeyStore.providerDisplayName(this), false);
            }
        }));
    }

    private void startVoiceCapture() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            executor.pendingStage = "voice";
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMISSIONS);
            return;
        }
        if (voiceManager.isActive()) {
            voiceManager.stop();
            orb.setMode(AiOrbView.MODE_IDLE);
            txtTitle.setText("Rota OS");
            return;
        }
        voiceManager.start();
    }

    @Override public Activity getActivity() { return this; }

    @Override
    public void onAssistantReply(String text, String badge, boolean speakAndListenNext) {
        txtResponse.setText(text);
        ChatStorage.Session session = ChatStorage.getOrCreateActiveSession(this);
        ChatStorage.appendMessage(this, session.id, new ChatStorage.Message("assistant", text, System.currentTimeMillis(), badge));
        speak(text, speakAndListenNext ? "listen_next" : "reply");
        if (speakAndListenNext && (!SecureKeyStore.isTtsEnabled(this) || tts == null)) {
            handler.postDelayed(this::startVoiceCapture, 300);
        }
    }

    @Override
    public void onRequestYesNoConfirmation(String spokenQuestion, Runnable onYes, Runnable onNo) {
        awaitingYesNo = true;
        pendingYesAction = onYes;
        pendingNoAction = onNo;
        txtResponse.setText(spokenQuestion + "\n\n(Elsiz Mod: \"Evet\" veya \"Hayır\" de)");
        if (SecureKeyStore.isTtsEnabled(this) && tts != null) {
            speak(spokenQuestion, "confirm_yesno");
        } else {
            handler.postDelayed(this::startVoiceCapture, 300);
        }
    }

    @Override public void onRequestPermission(String[] perms, int reqCode) { requestPermissions(perms, reqCode); }
    @Override public void onPickContactIntent(Intent intent) { startActivityForResult(intent, REQ_CONTACT_PICK); }
    @Override public void onPickGalleryImageIntent(Intent intent) { startActivityForResult(intent, REQ_GALLERY_PICK); }
    @Override public void onNavigateTab(int tabIndex) {
        startActivity(new Intent(this, MainActivity.class).putExtra("open_tab", tabIndex));
        finish();
    }
    @Override public void onOpenSettings() {
        startActivity(new Intent(this, MainActivity.class).putExtra("open_settings", true));
        finish();
    }
    @Override public void onHandsFreeChanged(boolean enabled) {}
    @Override public void onPlansUpdated() {}

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CONTACT_PICK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try (android.database.Cursor cur = getContentResolver().query(data.getData(),
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    executor.executeContactAction(executor.pendingAction, cur.getString(0), cur.getString(1), executor.pendingBody);
                }
            } catch (Exception ignored) {}
        } else if (requestCode == REQ_GALLERY_PICK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            boolean ok = AppLauncherHelper.setWallpaperFromUri(this, uri, true, true);
            onAssistantReply(ok ? "Seçtiğin görsel duvar kağıdın yapıldı!" : "Duvar kağıdı ayarlanamadı.", "Duvar Kağıdı", false);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            Toast.makeText(this, "İzin gerekli.", Toast.LENGTH_SHORT).show();
            return;
        }
        String stage = executor.pendingStage;
        executor.pendingStage = "";
        if ("voice".equals(stage)) startVoiceCapture();
        else if ("contacts".equals(stage)) executor.beginContactAction(executor.pendingAction, executor.pendingTarget, executor.pendingBody);
        else if ("call".equals(stage)) executor.executeContactAction("call_person", executor.pendingTarget, executor.pendingTarget, "");
        else if ("sms".equals(stage)) executor.sendSmsNow(executor.pendingTarget, executor.pendingTarget, executor.pendingBody);
        else if ("bluetooth".equals(stage)) onAssistantReply(AppLauncherHelper.connectBluetooth(this, executor.pendingTarget), "Bluetooth", false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        voiceManager.stop();
        if (SecureKeyStore.isWakeEnabled(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.resumeListening(this);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        voiceManager.destroy();
        if (tts != null) try { tts.shutdown(); } catch (Exception ignored) {}
    }
}
