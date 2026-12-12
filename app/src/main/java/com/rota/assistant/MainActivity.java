package com.rota.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.navigation.NavigationView;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Rota OS 4.0:
 * - Non-messenger Cyberpunk Bento AI Dashboard (Hero Orb + Live HUD Card + 2-Column Smart Bento Grid)
 * - Reliable 2-tier VoiceInputManager (Google/Android SpeechRecognizer + automatic offline Vosk fallback)
 * - Background microphone OFF by default so green mic indicator stays off until you tap Orb/Mic
 * - Full history tucked cleanly in "Geçmiş" tab, Plans & Notes in "Plan & Not", Apps/Games in "Uygulamalar"
 */
public class MainActivity extends AppCompatActivity implements ActionExecutor.Host {
    private static final int REQ_CONTACT_PICK = 102;
    private static final int REQ_PERMISSIONS = 103;
    private static final int REQ_WAKE_MIC = 104;
    private static final int REQ_GALLERY_PICK = 105;

    private DrawerLayout drawerLayout;
    private NavigationView navView;
    private ViewFlipper viewFlipper;
    private TextView txtStatus, txtAiHeadline, txtAiSub, btnWakePill, btnHandsFreePill, btnHumorPill, btnTtsToggle;
    private TextView txtHudBadge, txtHudPrompt, txtHudAnswer, txtBentoAcc, txtBentoPlan;
    private TextView tabAi, tabPlans, tabApps, tabChats, btnFilterGames;
    private AiOrbView aiOrb;
    private RecyclerView recyclerChat, recyclerApps;
    private EditText inputPrompt, inputAppSearch;
    private LinearLayout plansContainer, chatsContainer;

    private ChatStorage.Session activeSession;
    private ChatAdapter chatAdapter;
    private OnlineAiClient aiClient;
    private ActionExecutor executor;
    private VoiceInputManager voiceManager;
    private TextToSpeech tts;

    private final List<AppLauncherHelper.AppEntry> allApps = new ArrayList<>();
    private final List<AppLauncherHelper.AppEntry> filteredApps = new ArrayList<>();
    private AppsAdapter appsAdapter;
    private boolean gamesOnlyFilter = false;
    private boolean aiBusy = false;
    private boolean torchOn = false;
    private boolean awaitingYesNo = false;
    private Runnable pendingYesAction, pendingNoAction;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureLockScreenBehavior();
        setContentView(R.layout.activity_main);

        aiClient = new OnlineAiClient(this);
        executor = new ActionExecutor(this);
        initVoiceManager();
        initTts();
        bindViews();
        setupInsets();
        setupDrawerAndTabs();
        setupChat();
        setupAppsLauncher();
        refreshAllViews();
        requestInitialNotificationPermission();

        // Background mic stays OFF unless user explicitly enabled it in v4+
        if (!SecureKeyStore.isWakeEnabled(this) && WakeWordService.isRunning()) {
            WakeWordService.stopService(this);
        } else if (SecureKeyStore.isWakeEnabled(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && !WakeWordService.isRunning()) {
            WakeWordService.startService(this);
        }
        if (SecureKeyStore.isFloatingOrbEnabled(this) && !FloatingOrbService.isRunning()) {
            FloatingOrbService.startService(this);
        }

        handleIntentExtras(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntentExtras(intent);
    }

    private void configureLockScreenBehavior() {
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

    private void handleIntentExtras(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("open_tab")) {
            selectPage(intent.getIntExtra("open_tab", 0));
            intent.removeExtra("open_tab");
        }
        if (intent.getBooleanExtra("open_settings", false)) {
            intent.removeExtra("open_settings");
            showSettingsDialog();
        }
    }

    private void initVoiceManager() {
        voiceManager = new VoiceInputManager(this, new VoiceInputManager.Listener() {
            @Override public void onListeningStarted() {
                setAiState(awaitingYesNo ? "Evet mi Hayır mı?" : "Seni Dinliyorum…",
                        "Konuşabilirsin (bitince mikrofon kapanır)", AiOrbView.MODE_LISTENING);
            }
            @Override public void onPartialText(String text) {
                txtAiSub.setText("\"" + text + "\"");
                txtHudPrompt.setVisibility(View.VISIBLE);
                txtHudPrompt.setText("Sen (canlı): \"" + text + "\"");
            }
            @Override public void onRms(float rmsDb) {
                aiOrb.setVoiceEnergy(rmsDb);
            }
            @Override public void onFinalText(String text) {
                resetIdleOrbState();
                sendUserCommand(text);
                if (SecureKeyStore.isWakeEnabled(MainActivity.this)) {
                    WakeWordService.resumeListening(MainActivity.this);
                }
            }
            @Override public void onError(String message) {
                resetIdleOrbState();
                txtHudBadge.setText("🎙 MİKROFON");
                txtHudAnswer.setText(message);
                if (SecureKeyStore.isWakeEnabled(MainActivity.this)) {
                    WakeWordService.resumeListening(MainActivity.this);
                }
            }
        });
    }

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                try { tts.setLanguage(Locale.forLanguageTag("tr-TR")); } catch (Exception ignored) {}
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {
                        mainHandler.post(() -> aiOrb.setMode(AiOrbView.MODE_SPEAKING));
                    }
                    @Override public void onDone(String utteranceId) {
                        mainHandler.post(() -> {
                            aiOrb.setMode(AiOrbView.MODE_IDLE);
                            if ("confirm_yesno".equals(utteranceId) || "listen_next".equals(utteranceId)) {
                                startVoiceCapture();
                            }
                        });
                    }
                    @Override public void onError(String utteranceId) {
                        mainHandler.post(() -> aiOrb.setMode(AiOrbView.MODE_IDLE));
                    }
                });
            }
        });
    }

    private void speak(String text, String uttId) {
        if (!SecureKeyStore.isTtsEnabled(this) || tts == null || text == null || text.isEmpty()) return;
        try {
            String clean = text.replace("●", "").replace("**", "").trim();
            if (clean.length() > 260) clean = clean.substring(0, 260);
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId);
        } catch (Exception ignored) {}
    }

    private void bindViews() {
        drawerLayout = findViewById(R.id.drawer_layout);
        navView = findViewById(R.id.nav_view);
        viewFlipper = findViewById(R.id.view_flipper);
        txtStatus = findViewById(R.id.txt_status);
        txtAiHeadline = findViewById(R.id.txt_ai_headline);
        txtAiSub = findViewById(R.id.txt_ai_sub);
        btnWakePill = findViewById(R.id.btn_wake_pill);
        btnHandsFreePill = findViewById(R.id.btn_handsfree_pill);
        btnHumorPill = findViewById(R.id.btn_humor_pill);
        btnTtsToggle = findViewById(R.id.btn_tts_toggle);
        aiOrb = findViewById(R.id.ai_orb);

        txtHudBadge = findViewById(R.id.txt_hud_badge);
        txtHudPrompt = findViewById(R.id.txt_hud_prompt);
        txtHudAnswer = findViewById(R.id.txt_hud_answer);
        txtBentoAcc = findViewById(R.id.txt_bento_acc);
        txtBentoPlan = findViewById(R.id.txt_bento_plan);

        tabAi = findViewById(R.id.tab_ai);
        tabPlans = findViewById(R.id.tab_plans);
        tabApps = findViewById(R.id.tab_apps);
        tabChats = findViewById(R.id.tab_chats);

        recyclerChat = findViewById(R.id.recycler_chat);
        recyclerApps = findViewById(R.id.recycler_apps);
        inputPrompt = findViewById(R.id.input_prompt);
        inputAppSearch = findViewById(R.id.input_app_search);
        btnFilterGames = findViewById(R.id.btn_filter_games);
        plansContainer = findViewById(R.id.plans_container);
        chatsContainer = findViewById(R.id.chats_container);

        findViewById(R.id.btn_menu).setOnClickListener(v -> drawerLayout.openDrawer(GravityCompat.START));
        findViewById(R.id.btn_settings_top).setOnClickListener(v -> showSettingsDialog());
        btnWakePill.setOnClickListener(v -> {
            if (WakeWordService.isRunning() || SecureKeyStore.isWakeEnabled(this)) {
                SecureKeyStore.setWakeEnabled(this, false);
                WakeWordService.stopService(this);
                refreshWakePill();
                Toast.makeText(this, "Arka plan mikrofonu kapatıldı (yeşil ışık söndü)", Toast.LENGTH_SHORT).show();
            } else {
                showWakeSetupDialog();
            }
        });
        btnHumorPill.setOnClickListener(v -> {
            boolean next = !SecureKeyStore.isHumorEnabled(this);
            SecureKeyStore.setHumorEnabled(this, next);
            refreshHumorPill();
            resetIdleOrbState();
            Toast.makeText(this, next ? "Mizah & Meme Modu Açık 😎" : "Ciddi Mod", Toast.LENGTH_SHORT).show();
        });
        btnHandsFreePill.setOnClickListener(v -> {
            boolean next = !SecureKeyStore.isHandsFreeEnabled(this);
            SecureKeyStore.setHandsFreeEnabled(this, next);
            refreshHandsFreePill();
            Toast.makeText(this, next ? "Elsiz Mod Açık (Sesli Evet/Hayır)" : "Elsiz Mod Kapalı", Toast.LENGTH_SHORT).show();
        });
        btnTtsToggle.setOnClickListener(v -> {
            boolean next = !SecureKeyStore.isTtsEnabled(this);
            SecureKeyStore.setTtsEnabled(this, next);
            refreshTtsToggle();
            Toast.makeText(this, next ? "Sesli yanıt açıldı" : "Sesli yanıt kapatıldı", Toast.LENGTH_SHORT).show();
        });

        // HUD buttons
        findViewById(R.id.btn_hud_copy).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Rota OS", txtHudAnswer.getText().toString()));
                Toast.makeText(this, "Kopyalandı", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btn_hud_speak).setOnClickListener(v -> speak(txtHudAnswer.getText().toString(), "hud_tts"));

        // Bento Cards wiring
        findViewById(R.id.bento_screen).setOnClickListener(v -> {
            if (RotaAccessibilityService.isRunning()) {
                startActivity(new Intent(this, AssistOverlayActivity.class));
            } else {
                showAccessibilityDialog();
            }
        });
        findViewById(R.id.bento_next_plan).setOnClickListener(v -> selectPage(1));
        findViewById(R.id.btn_routine_focus).setOnClickListener(v -> sendUserCommand("Odak modu aç"));
        findViewById(R.id.btn_routine_game).setOnClickListener(v -> sendUserCommand("Oyun modu aç"));
        findViewById(R.id.btn_routine_sleep).setOnClickListener(v -> sendUserCommand("Uyku rutini"));
        findViewById(R.id.btn_quick_vpn).setOnClickListener(v -> sendUserCommand("VPN'e gir ve başlat"));
        findViewById(R.id.btn_quick_bt).setOnClickListener(v -> sendUserCommand("Bluetooth'a bağlan"));
        findViewById(R.id.btn_quick_next_song).setOnClickListener(v -> sendUserCommand("Şarkıyı değiştir"));
        findViewById(R.id.btn_quick_wallpaper).setOnClickListener(v -> {
            String[] opts = {"Canlı Duvar Kağıdı (Rota Aurora)", "Galeriden Fotoğraf Seç", "Sakin Gece Teması Yap"};
            new AlertDialog.Builder(this)
                    .setTitle("Duvar Kağıdı Seç")
                    .setItems(opts, (d, which) -> {
                        if (which == 0) sendUserCommand("Canlı duvar kağıdı yap");
                        else if (which == 1) sendUserCommand("Galeriden duvar kağıdı yap");
                        else sendUserCommand("Uzay mor duvar kağıdı yap");
                    })
                    .show();
        });
        findViewById(R.id.btn_quick_torch).setOnClickListener(v -> {
            torchOn = !torchOn;
            sendUserCommand(torchOn ? "El fenerini aç" : "El fenerini kapat");
        });
        findViewById(R.id.btn_quick_wp).setOnClickListener(v -> {
            inputPrompt.setText("WhatsApp'tan ");
            inputPrompt.setSelection(inputPrompt.length());
            inputPrompt.requestFocus();
        });
        findViewById(R.id.btn_quick_coin).setOnClickListener(v -> sendUserCommand("Yazı tura at"));
        findViewById(R.id.btn_quick_joke).setOnClickListener(v -> sendUserCommand("Bana moral ver"));
        findViewById(R.id.btn_quick_note).setOnClickListener(v -> showAddNoteDialog());

        // Hero Orb + Floating Dock
        aiOrb.setOnClickListener(v -> startVoiceCapture());
        findViewById(R.id.btn_mic).setOnClickListener(v -> startVoiceCapture());
        findViewById(R.id.btn_send).setOnClickListener(v -> submitPrompt());
        findViewById(R.id.btn_overlay_test).setOnClickListener(v -> startActivity(new Intent(this, AssistOverlayActivity.class)));
        inputPrompt.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitPrompt();
                return true;
            }
            return false;
        });

        findViewById(R.id.btn_add_plan).setOnClickListener(v -> showAddPlanDialog());
        findViewById(R.id.btn_add_note).setOnClickListener(v -> showAddNoteDialog());
        findViewById(R.id.btn_new_chat_tab).setOnClickListener(v -> startNewChat());
    }

    private void setupInsets() {
        View mainContainer = findViewById(R.id.main_container);
        ViewCompat.setOnApplyWindowInsetsListener(mainContainer, (v, insets) -> {
            androidx.core.graphics.Insets sys = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(dp(14) + sys.left, dp(10) + sys.top, dp(14) + sys.right, dp(10) + sys.bottom);
            return insets;
        });
    }

    private void setupDrawerAndTabs() {
        tabAi.setOnClickListener(v -> selectPage(0));
        tabPlans.setOnClickListener(v -> selectPage(1));
        tabApps.setOnClickListener(v -> selectPage(2));
        tabChats.setOnClickListener(v -> selectPage(3));

        navView.setNavigationItemSelectedListener(item -> {
            drawerLayout.closeDrawer(GravityCompat.START);
            int id = item.getItemId();
            if (id == R.id.nav_home) selectPage(0);
            else if (id == R.id.nav_plans) selectPage(1);
            else if (id == R.id.nav_apps) selectPage(2);
            else if (id == R.id.nav_chats) selectPage(3);
            else if (id == R.id.nav_new_chat) startNewChat();
            else if (id == R.id.nav_wake) showWakeSetupDialog();
            else if (id == R.id.nav_accessibility) showAccessibilityDialog();
            else if (id == R.id.nav_settings) showSettingsDialog();
            return true;
        });
    }

    private void selectPage(int page) {
        viewFlipper.setDisplayedChild(page);
        TextView[] tabs = {tabAi, tabPlans, tabApps, tabChats};
        for (int i = 0; i < tabs.length; i++) {
            boolean active = i == page;
            tabs[i].setBackgroundResource(active ? R.drawable.bg_dock_pill : R.drawable.bg_bento_card);
            tabs[i].setTextColor(active ? 0xFF06B6D4 : 0xFF94A3B8);
        }
        if (page == 1) renderPlansAndNotes();
        if (page == 2) loadInstalledApps();
        if (page == 3) renderChatsList();
    }

    private void setupChat() {
        activeSession = ChatStorage.getOrCreateActiveSession(this);
        chatAdapter = new ChatAdapter(activeSession.messages, text -> speak(text, "manual_tts"));
        recyclerChat.setLayoutManager(new LinearLayoutManager(this));
        recyclerChat.setAdapter(chatAdapter);
    }

    private void setupAppsLauncher() {
        appsAdapter = new AppsAdapter(filteredApps, entry -> {
            String opened = AppLauncherHelper.openApp(this, entry.label);
            if (opened != null) Toast.makeText(this, opened + " açılıyor…", Toast.LENGTH_SHORT).show();
        });
        recyclerApps.setLayoutManager(new LinearLayoutManager(this));
        recyclerApps.setAdapter(appsAdapter);

        inputAppSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filterApps(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        btnFilterGames.setOnClickListener(v -> {
            gamesOnlyFilter = !gamesOnlyFilter;
            btnFilterGames.setBackgroundResource(gamesOnlyFilter ? R.drawable.bg_dock_pill : R.drawable.bg_bento_card);
            btnFilterGames.setTextColor(gamesOnlyFilter ? 0xFF10B981 : 0xFF94A3B8);
            filterApps();
        });
    }

    private void loadInstalledApps() {
        new Thread(() -> {
            List<AppLauncherHelper.AppEntry> loaded = AppLauncherHelper.listLaunchableApps(this);
            runOnUiThread(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                filterApps();
            });
        }).start();
    }

    private void filterApps() {
        String q = AppLauncherHelper.normalize(inputAppSearch.getText().toString());
        filteredApps.clear();
        for (AppLauncherHelper.AppEntry e : allApps) {
            if (gamesOnlyFilter && !e.isGame) continue;
            if (q.isEmpty() || AppLauncherHelper.normalize(e.label).contains(q)) {
                filteredApps.add(e);
            }
        }
        appsAdapter.notifyDataSetChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllViews();
    }

    @Override
    protected void onPause() {
        super.onPause();
        voiceManager.stop();
        resetIdleOrbState();
        if (SecureKeyStore.isWakeEnabled(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.resumeListening(this);
        }
    }

    private void refreshAllViews() {
        refreshStatus();
        refreshWakePill();
        refreshHandsFreePill();
        refreshHumorPill();
        refreshTtsToggle();
        refreshBentoCards();
        renderPlansAndNotes();
        renderChatsList();
    }

    private void resetIdleOrbState() {
        String sub = SecureKeyStore.isHumorEnabled(this)
                ? MemeEngine.randomTicker()
                : "Sadece sen dokunduğunda veya çağırdığında dinler";
        setAiState("Küreye Dokun ve Konuş", sub, AiOrbView.MODE_IDLE);
    }

    private void refreshStatus() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        boolean online = false;
        if (cm != null) {
            Network net = cm.getActiveNetwork();
            if (net != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                online = caps != null && (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
            }
        }
        boolean aiReady = SecureKeyStore.hasAiConfigured(this);
        String provider = SecureKeyStore.providerDisplayName(this);
        String text = !online ? "●  ÇEVRİMDIŞI · YEREL"
                : aiReady ? "●  ÇEVRİMİÇİ · " + provider.toUpperCase(Locale.ROOT)
                : "●  ÇEVRİMİÇİ · AI ANAHTARI EKLE";
        int color = online ? 0xFF22C55E : 0xFFF59E0B;
        txtStatus.setText(text);
        txtStatus.setTextColor(color);

        View header = navView.getHeaderView(0);
        if (header != null) {
            TextView hs = header.findViewById(R.id.nav_header_status);
            if (hs != null) {
                hs.setText(text);
                hs.setTextColor(color);
            }
        }
    }

    private void refreshBentoCards() {
        boolean acc = RotaAccessibilityService.isRunning();
        txtBentoAcc.setText(acc ? "✅ Ekran Okuma Aktif" : "⚡ Açmak için dokun");
        txtBentoAcc.setTextColor(acc ? 0xFF22C55E : 0xFFF59E0B);

        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        ChatStorage.Plan soonest = null;
        long now = System.currentTimeMillis();
        int activePlans = 0;
        for (ChatStorage.Plan p : plans) {
            if (p.isDaily() || p.at > now) {
                activePlans++;
                if (soonest == null || p.at < soonest.at) soonest = p;
            }
        }
        if (soonest != null) {
            String when = soonest.isDaily()
                    ? String.format(Locale.US, "Her gün %02d:%02d", soonest.hour, soonest.minute)
                    : new SimpleDateFormat("d MMM HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date(soonest.at));
            txtBentoPlan.setText((soonest.isDaily() ? "🔁 " : "⏰ ") + soonest.title + " (" + when + ")");
            txtBentoPlan.setTextColor(0xFFF8FAFC);
        } else {
            txtBentoPlan.setText("Aktif plan yok");
            txtBentoPlan.setTextColor(0xFF94A3B8);
        }
        tabPlans.setText(activePlans > 0 ? "📅 Plan (" + activePlans + ")" : "📅 Plan & Not");
    }

    private void refreshWakePill() {
        boolean wake = SecureKeyStore.isWakeEnabled(this) && WakeWordService.isRunning();
        boolean orbOn = SecureKeyStore.isFloatingOrbEnabled(this) && FloatingOrbService.isRunning();
        if (wake) {
            btnWakePill.setText("🔴 Arka Plan Mic Açık (Kapat)");
            btnWakePill.setTextColor(0xFFEF4444);
        } else if (orbOn) {
            btnWakePill.setText("✦ Yüzen Küre Aktif (0% Mic)");
            btnWakePill.setTextColor(0xFF10B981);
        } else {
            btnWakePill.setText("🔇 Arka Plan Mic Kapalı");
            btnWakePill.setTextColor(0xFF94A3B8);
        }
    }

    private void refreshHandsFreePill() {
        boolean hf = SecureKeyStore.isHandsFreeEnabled(this);
        btnHandsFreePill.setText(hf ? "🚗 Elsiz: AÇIK" : "🚗 Elsiz");
        btnHandsFreePill.setTextColor(hf ? 0xFF06B6D4 : 0xFF94A3B8);
        btnHandsFreePill.setBackgroundResource(hf ? R.drawable.bg_dock_pill : R.drawable.bg_bento_card);
    }

    private void refreshHumorPill() {
        boolean hm = SecureKeyStore.isHumorEnabled(this);
        btnHumorPill.setText(hm ? "😎 Mizah" : "😐 Ciddi");
        btnHumorPill.setTextColor(hm ? 0xFFA855F7 : 0xFF94A3B8);
        btnHumorPill.setBackgroundResource(hm ? R.drawable.bg_dock_pill : R.drawable.bg_bento_card);
    }

    private void refreshTtsToggle() {
        btnTtsToggle.setText(SecureKeyStore.isTtsEnabled(this) ? "🔊" : "🔇");
    }

    private void setAiState(String headline, String sub, int orbMode) {
        txtAiHeadline.setText(headline);
        txtAiSub.setText(sub);
        aiOrb.setMode(orbMode);
    }

    private void appendChat(String role, String content, String badge, String uttId) {
        ChatStorage.Message msg = new ChatStorage.Message(role, content, System.currentTimeMillis(), badge);
        activeSession.messages.add(msg);
        ChatStorage.appendMessage(this, activeSession.id, msg);
        chatAdapter.notifyItemInserted(activeSession.messages.size() - 1);

        if ("user".equals(role)) {
            txtHudPrompt.setVisibility(View.VISIBLE);
            txtHudPrompt.setText("Sen: " + content);
        } else {
            txtHudBadge.setText("✦ " + (badge == null || badge.isEmpty() ? "ROTA OS" : badge.toUpperCase(Locale.ROOT)));
            txtHudAnswer.setText(content);
            speak(content, uttId);
        }
    }

    private void submitPrompt() {
        String s = inputPrompt.getText().toString().trim();
        if (s.isEmpty()) return;
        inputPrompt.setText("");
        sendUserCommand(s);
    }

    private void sendUserCommand(String text) {
        if (awaitingYesNo) {
            awaitingYesNo = false;
            appendChat("user", text, "", "");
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

        appendChat("user", text, "", "");

        if (executor.isAwaitingPlanTime() && executor.tryHandleAwaitingPlanTime(text)) {
            refreshAllViews();
            return;
        }

        LocalCommandEngine.ParsedCommand local = LocalCommandEngine.tryParse(text);
        if (local != null) {
            executor.dispatch(local.action, local.args, "Yerel Motor");
            refreshAllViews();
            return;
        }

        if (aiBusy) {
            appendChat("assistant", "Önceki isteğini tamamlıyorum, birazdan tekrar dene.", "Rota OS", "reply");
            return;
        }
        if (!SecureKeyStore.hasAiConfigured(this)) {
            appendChat("assistant",
                    "Bu serbest isteği çevrimiçi yapay zekâ ile çözmem için Ayarlar (⚙) kısmından Gemini, Groq veya OpenAI API anahtarı eklemelisin.",
                    "Kurulum", "reply");
            return;
        }

        aiBusy = true;
        setAiState("Yapay Zekâ Düşünüyor…", SecureKeyStore.providerDisplayName(this) + " yanıt hazırlıyor", AiOrbView.MODE_THINKING);

        String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm Z (EEEE)", Locale.forLanguageTag("tr-TR")).format(new Date());
        String sampleApps = buildSampleAppsString();

        aiClient.ask(activeSession.messages, nowStr, sampleApps,
                RotaAccessibilityService.getLastScreenContextText(),
                RotaAccessibilityService.getLastScreenshotBase64(),
                result -> runOnUiThread(() -> {
                    aiBusy = false;
                    resetIdleOrbState();
                    refreshAllViews();
                    if (!result.action.isEmpty()) {
                        try {
                            executor.dispatch(result.action, new JSONObject(result.arguments), SecureKeyStore.providerDisplayName(this));
                        } catch (Exception e) {
                            appendChat("assistant", "Komut ayrıştırılamadı.", "Hata", "reply");
                        }
                    } else {
                        appendChat("assistant", result.text, result.isError ? "Bağlantı" : SecureKeyStore.providerDisplayName(this), "reply");
                    }
                }));
    }

    private String buildSampleAppsString() {
        List<AppLauncherHelper.AppEntry> apps = AppLauncherHelper.listLaunchableApps(this);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(apps.size(), 40); i++) {
            if (i > 0) sb.append(", ");
            sb.append(apps.get(i).label);
        }
        return sb.toString();
    }

    // ActionExecutor.Host
    @Override public Activity getActivity() { return this; }
    @Override public void onAssistantReply(String text, String badge, boolean speakAndListenNext) {
        appendChat("assistant", text, badge, speakAndListenNext ? "listen_next" : "reply");
        refreshHumorPill();
        if (speakAndListenNext && (!SecureKeyStore.isTtsEnabled(this) || tts == null)) {
            mainHandler.postDelayed(this::startVoiceCapture, 300);
        }
    }
    @Override
    public void onRequestYesNoConfirmation(String spokenQuestion, Runnable onYes, Runnable onNo) {
        awaitingYesNo = true;
        pendingYesAction = onYes;
        pendingNoAction = onNo;
        appendChat("assistant", spokenQuestion + "\n\n(Elsiz Mod: \"Evet\" veya \"Hayır\" de)", "Sesli Onay", "confirm_yesno");
        if (!SecureKeyStore.isTtsEnabled(this) || tts == null) {
            mainHandler.postDelayed(this::startVoiceCapture, 300);
        }
    }
    @Override public void onRequestPermission(String[] perms, int reqCode) { requestPermissions(perms, reqCode); }
    @Override public void onPickContactIntent(Intent intent) { startActivityForResult(intent, REQ_CONTACT_PICK); }
    @Override public void onPickGalleryImageIntent(Intent intent) { startActivityForResult(intent, REQ_GALLERY_PICK); }
    @Override public void onNavigateTab(int tabIndex) { selectPage(tabIndex); }
    @Override public void onOpenSettings() { showSettingsDialog(); }
    @Override public void onHandsFreeChanged(boolean enabled) { refreshHandsFreePill(); }
    @Override public void onPlansUpdated() { refreshBentoCards(); renderPlansAndNotes(); }

    private void showAddPlanDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText titleIn = new EditText(this);
        titleIn.setHint("Hatırlatıcı başlığı (örn: İlaç iç)");
        titleIn.setTextColor(0xFFF8FAFC);
        titleIn.setHintTextColor(0xFF94A3B8);
        box.addView(titleIn);

        EditText timeIn = new EditText(this);
        timeIn.setHint("Saat (08:30) veya dakika sayısı (15)");
        timeIn.setTextColor(0xFFF8FAFC);
        timeIn.setHintTextColor(0xFF94A3B8);
        box.addView(timeIn);

        CheckBox cbDaily = new CheckBox(this);
        cbDaily.setText("Her gün bu saatte tekrarla");
        cbDaily.setTextColor(0xFFF8FAFC);
        box.addView(cbDaily);

        new AlertDialog.Builder(this)
                .setTitle("Yeni Plan / Hatırlatıcı")
                .setView(box)
                .setNegativeButton("İptal", null)
                .setPositiveButton("Kur", (d, w) -> {
                    String t = titleIn.getText().toString().trim();
                    String val = timeIn.getText().toString().trim();
                    if (t.isEmpty() || val.isEmpty()) return;
                    String repeat = cbDaily.isChecked() ? ChatStorage.REPEAT_DAILY : ChatStorage.REPEAT_ONCE;
                    if (val.contains(":") || val.contains(".")) {
                        try {
                            String[] parts = val.split("[:.]");
                            int h = Math.min(23, Integer.parseInt(parts[0].trim()));
                            int m = Math.min(59, Integer.parseInt(parts[1].trim()));
                            Calendar cal = Calendar.getInstance();
                            cal.set(Calendar.HOUR_OF_DAY, h);
                            cal.set(Calendar.MINUTE, m);
                            cal.set(Calendar.SECOND, 0);
                            cal.set(Calendar.MILLISECOND, 0);
                            if (cal.getTimeInMillis() <= System.currentTimeMillis() + 5000) {
                                cal.add(Calendar.DAY_OF_YEAR, 1);
                            }
                            String iso = java.time.ZonedDateTime.ofInstant(cal.toInstant(), java.time.ZoneId.systemDefault())
                                    .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME);
                            executor.scheduleReminder(t, iso, 0, repeat);
                        } catch (Exception ignored) {}
                    } else {
                        try {
                            executor.scheduleReminder(t, "", Integer.parseInt(val), repeat);
                        } catch (NumberFormatException ignored) {}
                    }
                })
                .show();
    }

    private void showAddNoteDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText noteIn = new EditText(this);
        noteIn.setHint("Hızlı notun nedir?");
        noteIn.setTextColor(0xFFE6EAF2);
        noteIn.setHintTextColor(0xFF9AA5B8);
        wrap.addView(noteIn, new LinearLayout.LayoutParams(-1, -2));

        CheckBox cbUrgent = new CheckBox(this);
        cbUrgent.setText("📌 Önemli Not (Gün içinde sesli ve belirgin hatırlat)");
        cbUrgent.setTextColor(0xFFE6EAF2);
        wrap.addView(cbUrgent);

        new AlertDialog.Builder(this)
                .setTitle("Hızlı Not Al")
                .setView(wrap)
                .setNegativeButton("İptal", null)
                .setPositiveButton("Kaydet", (d, w) -> {
                    String txt = noteIn.getText().toString().trim();
                    if (!txt.isEmpty()) {
                        boolean urgent = cbUrgent.isChecked();
                        long remindAt = urgent ? (System.currentTimeMillis() + 2 * 60 * 60_000L) : 0L;
                        ChatStorage.Note created = ChatStorage.addNote(this, txt, urgent, remindAt);
                        if (urgent && created != null) {
                            ReminderReceiver.scheduleNoteReminder(this, created, remindAt);
                        }
                        renderPlansAndNotes();
                        Toast.makeText(this, urgent ? "Önemli not sesli hatırlatmayla kaydedildi" : "Not kaydedildi", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void renderPlansAndNotes() {
        plansContainer.removeAllViews();
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        long now = System.currentTimeMillis();
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, d MMM · HH:mm", Locale.forLanguageTag("tr-TR"));
        int shownPlans = 0;

        for (ChatStorage.Plan p : plans) {
            if (!p.isDaily() && p.at <= now - 60_000L) continue;
            shownPlans++;
            LinearLayout card = new LinearLayout(this);
            card.setBackgroundResource(R.drawable.bg_bento_card);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.setLayoutParams(lp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText((p.isDaily() ? "🔁 " : "⏰ ") + p.title);
            t.setTextColor(0xFFF8FAFC);
            t.setTextSize(14);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView d = new TextView(this);
            d.setText(p.isDaily() ? String.format(Locale.US, "Her gün %02d:%02d", p.hour, p.minute) : fmt.format(new Date(p.at)));
            d.setTextColor(0xFF10B981);
            d.setTextSize(11);
            info.addView(t);
            info.addView(d);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            TextView del = new TextView(this);
            del.setText("Sil");
            del.setTextColor(0xFFEF4444);
            del.setPadding(dp(10), dp(6), dp(6), dp(6));
            del.setOnClickListener(v -> {
                ChatStorage.deletePlan(this, p.id);
                renderPlansAndNotes();
                refreshBentoCards();
            });
            card.addView(del);
            plansContainer.addView(card);
        }

        if (shownPlans == 0) {
            TextView empty = new TextView(this);
            empty.setText("Aktif hatırlatıcı yok. \"Her gün 08:30'da ilaç hatırlat\" diyebilir veya + Plan'a basabilirsin.");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(12);
            empty.setPadding(dp(4), dp(8), dp(4), dp(14));
            plansContainer.addView(empty);
        }

        List<ChatStorage.Note> notes = ChatStorage.loadNotes(this);
        if (!notes.isEmpty()) {
            TextView nh = new TextView(this);
            nh.setText("📝 Hızlı Notlarım");
            nh.setTextColor(0xFF06B6D4);
            nh.setTextSize(14);
            nh.setTypeface(null, android.graphics.Typeface.BOLD);
            nh.setPadding(dp(2), dp(12), dp(2), dp(8));
            plansContainer.addView(nh);

            for (ChatStorage.Note n : notes) {
                LinearLayout card = new LinearLayout(this);
                card.setBackgroundResource(R.drawable.bg_hud_card);
                card.setPadding(dp(14), dp(11), dp(14), dp(11));
                card.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(8);
                card.setLayoutParams(lp);

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                TextView nt = new TextView(this);
                nt.setText((n.urgentInDay ? "📌 " : "📝 ") + n.text);
                nt.setTextColor(0xFFE6EAF2);
                nt.setTextSize(13);
                row.addView(nt, new LinearLayout.LayoutParams(0, -2, 1));

                TextView del = new TextView(this);
                del.setText("Sil");
                del.setTextColor(0xFFF87171);
                del.setPadding(dp(10), dp(4), dp(4), dp(4));
                del.setOnClickListener(v -> {
                    ChatStorage.deleteNote(this, n.id);
                    renderPlansAndNotes();
                });
                row.addView(del);
                card.addView(row);

                TextView remToggle = new TextView(this);
                remToggle.setText(n.urgentInDay ? "🔔 Gün İçi Yüksek Sesli Hatırlatma: AÇIK (Kapat)" : "🔕 Gün İçi Sesli Hatırlatmayı Aç");
                remToggle.setTextColor(n.urgentInDay ? 0xFF4FD1C5 : 0xFF9AA5B8);
                remToggle.setTextSize(11);
                remToggle.setPadding(0, dp(6), 0, 0);
                remToggle.setOnClickListener(v -> {
                    if (n.urgentInDay) {
                        ChatStorage.updateNoteSchedule(this, n.id, false, 0, 0L);
                    } else {
                        int remId = 600_000 + (int) (System.currentTimeMillis() & 0x3ffff);
                        long nextAt = System.currentTimeMillis() + 2 * 60 * 60_000L;
                        ChatStorage.updateNoteSchedule(this, n.id, true, remId, nextAt);
                        ReminderReceiver.scheduleNoteReminder(this,
                                new ChatStorage.Note(n.id, n.text, n.createdAt, remId, true, nextAt), nextAt);
                    }
                    renderPlansAndNotes();
                });
                card.addView(remToggle);
                plansContainer.addView(card);
            }
        }
    }

    private void renderChatsList() {
        chatsContainer.removeAllViews();
        List<ChatStorage.Session> sessions = ChatStorage.loadSessions(this);
        SimpleDateFormat fmt = new SimpleDateFormat("d MMM · HH:mm", Locale.forLanguageTag("tr-TR"));

        for (ChatStorage.Session s : sessions) {
            boolean isCurrent = activeSession != null && s.id.equals(activeSession.id);
            LinearLayout card = new LinearLayout(this);
            card.setBackgroundResource(isCurrent ? R.drawable.bg_dock_pill : R.drawable.bg_bento_card);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            card.setLayoutParams(lp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText((isCurrent ? "✦ " : "") + s.title);
            t.setTextColor(isCurrent ? 0xFF06B6D4 : 0xFFF8FAFC);
            t.setTextSize(13);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView sub = new TextView(this);
            sub.setText(s.messages.size() + " kayıt · " + fmt.format(new Date(s.updatedAt)));
            sub.setTextColor(0xFF94A3B8);
            sub.setTextSize(10);
            info.addView(t);
            info.addView(sub);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            card.setOnClickListener(v -> {
                ChatStorage.setActiveSessionId(this, s.id);
                setupChat();
            });

            TextView del = new TextView(this);
            del.setText("Sil");
            del.setTextColor(0xFFEF4444);
            del.setPadding(dp(8), dp(4), dp(4), dp(4));
            del.setOnClickListener(v -> {
                ChatStorage.deleteSession(this, s.id);
                setupChat();
                renderChatsList();
            });
            card.addView(del);
            chatsContainer.addView(card);
        }
    }

    private void startNewChat() {
        activeSession = ChatStorage.createNewSession(this);
        setupChat();
        renderChatsList();
        resetIdleOrbState();
    }

    private void startVoiceCapture() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            executor.pendingStage = "voice";
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMISSIONS);
            return;
        }
        if (voiceManager.isActive()) {
            voiceManager.stop();
            resetIdleOrbState();
            return;
        }
        voiceManager.start();
    }

    private void showSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        sv.addView(box);

        TextView info = new TextView(this);
        info.setText("Çevrimiçi Yapay Zekâ & Ses Motoru Ayarları:");
        info.setTextSize(12);
        info.setTextColor(0xFF94A3B8);
        box.addView(info);

        String[] providers = {
                SecureKeyStore.PROVIDER_GEMINI,
                SecureKeyStore.PROVIDER_GROQ,
                SecureKeyStore.PROVIDER_OPENAI,
                SecureKeyStore.PROVIDER_CUSTOM
        };
        String[] labels = {
                "Google Gemini (Önerilen · Görsel Ekran Okuma + Ücretsiz)",
                "Groq AI (Çok Hızlı · Ücretsiz)",
                "OpenAI (GPT-4o mini + Görsel)",
                "Özel Sunucu URL"
        };
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        String curProv = SecureKeyStore.getProvider(this);
        for (int i = 0; i < providers.length; i++) {
            if (providers[i].equals(curProv)) spinner.setSelection(i);
        }
        box.addView(spinner);

        EditText keyIn = new EditText(this);
        keyIn.setHint("API Anahtarı (Android Keystore ile şifrelenir)");
        keyIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyIn.setTextColor(0xFFF8FAFC);
        keyIn.setHintTextColor(0xFF94A3B8);
        keyIn.setText(SecureKeyStore.readApiKey(this));
        box.addView(keyIn);

        EditText modelIn = new EditText(this);
        modelIn.setHint("Model");
        modelIn.setTextColor(0xFFF8FAFC);
        modelIn.setHintTextColor(0xFF94A3B8);
        modelIn.setText(SecureKeyStore.getModel(this));
        box.addView(modelIn);

        EditText urlIn = new EditText(this);
        urlIn.setHint("Özel URL (sadece Özel Sunucu için)");
        urlIn.setTextColor(0xFFF8FAFC);
        urlIn.setHintTextColor(0xFF94A3B8);
        urlIn.setText(SecureKeyStore.getCustomUrl(this));
        box.addView(urlIn);

        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            boolean first = true;
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (first) { first = false; return; }
                modelIn.setText(SecureKeyStore.defaultModelFor(providers[pos]));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });

        TextView micLbl = new TextView(this);
        micLbl.setText("\nMikrofon Ses Algılama Motoru:");
        micLbl.setTextSize(12);
        micLbl.setTextColor(0xFF94A3B8);
        box.addView(micLbl);

        String[] micEngines = {SecureKeyStore.MIC_AUTO, SecureKeyStore.MIC_VOSK, SecureKeyStore.MIC_ANDROID};
        String[] micLabels = {"Otomatik (Önce Android + Çevrimdışı Vosk Yedekli)", "Sadece Çevrimdışı Türkçe Vosk (Her telefonda çalışır)", "Sadece Google/Android Ses"};
        Spinner micSpin = new Spinner(this);
        micSpin.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, micLabels));
        String curMic = SecureKeyStore.getMicEngine(this);
        for (int i = 0; i < micEngines.length; i++) {
            if (micEngines[i].equals(curMic)) micSpin.setSelection(i);
        }
        box.addView(micSpin);

        TextView testResult = new TextView(this);
        testResult.setPadding(0, dp(8), 0, dp(8));
        testResult.setTextSize(12);
        testResult.setTextColor(0xFF06B6D4);
        box.addView(testResult);

        Button testBtn = new Button(this);
        testBtn.setText("AI Bağlantısını Test Et");
        testBtn.setOnClickListener(v -> {
            String p = providers[spinner.getSelectedItemPosition()];
            testResult.setText("Test ediliyor…");
            aiClient.testConnection(p, keyIn.getText().toString(), modelIn.getText().toString(), urlIn.getText().toString(),
                    res -> runOnUiThread(() -> testResult.setText(res.isError ? "Başarısız: " + res.text : "Başarılı! " + res.text)));
        });
        box.addView(testBtn);

        new AlertDialog.Builder(this)
                .setTitle("Rota OS Ayarları")
                .setView(sv)
                .setNegativeButton("Kapat", null)
                .setNeutralButton("Anahtarı Sil", (d, w) -> {
                    SecureKeyStore.clearApiKey(this);
                    refreshStatus();
                })
                .setPositiveButton("Kaydet", (d, w) -> {
                    try {
                        String p = providers[spinner.getSelectedItemPosition()];
                        SecureKeyStore.setProvider(this, p);
                        SecureKeyStore.saveApiKey(this, keyIn.getText().toString());
                        String m = modelIn.getText().toString().trim();
                        SecureKeyStore.setModel(this, m.isEmpty() ? SecureKeyStore.defaultModelFor(p) : m);
                        SecureKeyStore.setCustomUrl(this, urlIn.getText().toString());
                        SecureKeyStore.setMicEngine(this, micEngines[micSpin.getSelectedItemPosition()]);
                        refreshStatus();
                        Toast.makeText(this, "Ayarlar kaydedildi", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(this, "Kaydedilemedi", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showWakeSetupDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        sv.addView(box);

        TextView desc = new TextView(this);
        desc.setText("• Yüzen Mini Küre (ÖNERİLEN): Arka planda 0% mikrofon kullanır (Android yeşil mikrofon ışığı yanmaz!). Her uygulamanın kenarında durur, dokununca açılır.\n• Arka Plan Sesli Uyandırma ('Hey Rota'): Mikrofonu bekletir (yeşil mikrofon ışığı görünür). İstemezseniz kapalı tutun.");
        desc.setTextSize(12);
        desc.setTextColor(0xFF94A3B8);
        box.addView(desc);

        CheckBox swOrb = new CheckBox(this);
        swOrb.setText("Yüzen Mini Küre (0% Mic · Yeşil Işık Yok · Önerilen)");
        swOrb.setTextColor(0xFFF8FAFC);
        swOrb.setChecked(SecureKeyStore.isFloatingOrbEnabled(this));
        swOrb.setPadding(0, dp(10), 0, dp(6));
        box.addView(swOrb);

        CheckBox swWake = new CheckBox(this);
        swWake.setText("Arka Plan 'Hey Rota' Dinleme (Yeşil Mic Işığını Yakar)");
        swWake.setTextColor(0xFFF8FAFC);
        swWake.setChecked(SecureKeyStore.isWakeEnabled(this));
        swWake.setPadding(0, dp(6), 0, dp(6));
        box.addView(swWake);

        EditText phrasesIn = new EditText(this);
        phrasesIn.setHint("Uyandırma kelimeleri (virgülle ayır)");
        phrasesIn.setTextColor(0xFFF8FAFC);
        phrasesIn.setHintTextColor(0xFF94A3B8);
        phrasesIn.setText(SecureKeyStore.getCustomWakePhrases(this));
        box.addView(phrasesIn);

        Button overlayBtn = new Button(this);
        overlayBtn.setText("Üstte Gösterme İzni Ver (Yüzen Küre İçin)");
        overlayBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {}
        });
        box.addView(overlayBtn);

        Button batteryBtn = new Button(this);
        batteryBtn.setText("Pil Kısıtlamasını Kaldır");
        batteryBtn.setOnClickListener(v -> requestIgnoreBatteryOptimization());
        box.addView(batteryBtn);

        if (Build.VERSION.SDK_INT >= 34) {
            Button fsiBtn = new Button(this);
            fsiBtn.setText("Tam Ekran Uyandırma İzni Ver");
            fsiBtn.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {}
            });
            box.addView(fsiBtn);
        }

        new AlertDialog.Builder(this)
                .setTitle("Uyandırma & Yüzen Küre")
                .setView(sv)
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Uygula", (d, w) -> {
                    SecureKeyStore.setCustomWakePhrases(this, phrasesIn.getText().toString());
                    boolean orbOn = swOrb.isChecked();
                    SecureKeyStore.setFloatingOrbEnabled(this, orbOn);
                    if (orbOn) {
                        if (!Settings.canDrawOverlays(this)) {
                            Toast.makeText(this, "Üstte Gösterme iznini açın.", Toast.LENGTH_LONG).show();
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } else {
                            FloatingOrbService.startService(this);
                        }
                    } else {
                        FloatingOrbService.stopService(this);
                    }

                    boolean wakeOn = swWake.isChecked();
                    SecureKeyStore.setWakeEnabled(this, wakeOn);
                    if (wakeOn) {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_WAKE_MIC);
                        } else {
                            WakeWordService.startService(this);
                        }
                    } else {
                        WakeWordService.stopService(this);
                    }
                    refreshWakePill();
                })
                .show();
    }

    private void showAccessibilityDialog() {
        boolean active = RotaAccessibilityService.isRunning();
        new AlertDialog.Builder(this)
                .setTitle("Ekran & Uygulama Kontrolü (Erişilebilirlik)")
                .setMessage("Durum: " + (active ? "AKTİF ✅" : "KAPALI")
                        + "\n\nBu izin açıldığında Rota:\n"
                        + "• Bulunduğun ekrandaki yazıları okuyup çevirebilir\n"
                        + "• Ekrandaki videoyu/butonu bulup tıklayabilir, reklamı atlayabilir\n"
                        + "• VPN başlatma, Bluetooth bağlantısı ve onay sonrası WhatsApp Gönder işlemini otomatik tamamlayabilir")
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Erişilebilirlik Ayarını Aç", (d, w) -> {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception ignored) {}
                })
                .show();
    }

    private void requestIgnoreBatteryOptimization() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } else {
                Toast.makeText(this, "Pil optimizasyonu zaten devre dışı.", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {}
    }

    private void requestInitialNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERMISSIONS);
        }
    }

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
            onAssistantReply(ok ? "Seçtiğin fotoğraf duvar kağıdın yapıldı!" : "Duvar kağıdı ayarlanamadı.", "Duvar Kağıdı", false);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;

        if (requestCode == REQ_WAKE_MIC) {
            if (granted) {
                WakeWordService.startService(this);
                refreshWakePill();
            } else {
                SecureKeyStore.setWakeEnabled(this, false);
                Toast.makeText(this, "Sesli uyandırma için mikrofon izni gerekli.", Toast.LENGTH_LONG).show();
            }
            return;
        }

        if (requestCode != REQ_PERMISSIONS) return;
        String stage = executor.pendingStage;
        executor.pendingStage = "";
        if (!granted) {
            if (!stage.isEmpty()) appendChat("assistant", "Bu özellik için Android izni gerekli.", "İzin", "reply");
            return;
        }
        if ("voice".equals(stage)) startVoiceCapture();
        else if ("contacts".equals(stage)) executor.beginContactAction(executor.pendingAction, executor.pendingTarget, executor.pendingBody);
        else if ("call".equals(stage)) executor.executeContactAction("call_person", executor.pendingTarget, executor.pendingTarget, "");
        else if ("sms".equals(stage)) executor.sendSmsNow(executor.pendingTarget, executor.pendingTarget, executor.pendingBody);
        else if ("bluetooth".equals(stage)) onAssistantReply(AppLauncherHelper.connectBluetooth(this, executor.pendingTarget), "Bluetooth", false);
        else if ("notification".equals(stage)) {
            try {
                long at = Long.parseLong(executor.pendingBody);
                int mins = (int) Math.max(1, (at - System.currentTimeMillis()) / 60_000L);
                executor.scheduleReminder(executor.pendingTarget, "", mins, executor.pendingRepeat);
            } catch (Exception ignored) {}
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        voiceManager.destroy();
        if (tts != null) try { tts.shutdown(); } catch (Exception ignored) {}
    }
}
