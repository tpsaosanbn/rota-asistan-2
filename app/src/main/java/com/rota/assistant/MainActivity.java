package com.rota.assistant;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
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
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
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
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_VOICE_INTENT = 101;
    private static final int REQ_CONTACT_PICK = 102;
    private static final int REQ_PERMISSIONS = 103;
    private static final int REQ_WAKE_MIC = 104;

    private DrawerLayout drawerLayout;
    private NavigationView navView;
    private ViewFlipper viewFlipper;
    private TextView txtStatus, txtAiHeadline, txtAiSub, btnWakePill, btnTtsToggle;
    private TextView tabAi, tabPlans, tabChats, tabApps, btnFilterGames;
    private View aiOrb;
    private RecyclerView recyclerChat, recyclerApps;
    private EditText inputPrompt, inputAppSearch;
    private LinearLayout plansContainer, chatsContainer, quickChipsRow;

    private ChatStorage.Session activeSession;
    private ChatAdapter chatAdapter;
    private OnlineAiClient aiClient;
    private TextToSpeech tts;
    private SpeechRecognizer inlineRecognizer;
    private ObjectAnimator orbAnimator;

    private final List<AppLauncherHelper.AppEntry> allApps = new ArrayList<>();
    private final List<AppLauncherHelper.AppEntry> filteredApps = new ArrayList<>();
    private AppsAdapter appsAdapter;
    private boolean gamesOnlyFilter = false;
    private boolean aiBusy = false;
    private boolean voiceListening = false;

    private String pendingAction = "", pendingTarget = "", pendingBody = "", pendingStage = "";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureLockScreenBehavior();
        setContentView(R.layout.activity_main);

        aiClient = new OnlineAiClient(this);
        initTts();
        bindViews();
        setupInsets();
        setupDrawerAndTabs();
        setupQuickChips();
        setupChat();
        setupAppsLauncher();
        refreshAllViews();
        requestInitialNotificationPermission();

        if (SecureKeyStore.isWakeEnabled(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && !WakeWordService.isRunning()) {
            WakeWordService.startService(this);
        }

        handleIncomingWakeIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingWakeIntent(intent);
    }

    private void configureLockScreenBehavior() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km != null) {
                try {
                    km.requestDismissKeyguard(this, null);
                } catch (Exception ignored) {}
            }
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
    }

    private void handleIncomingWakeIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(WakeWordService.EXTRA_WAKE_TRIGGERED, false)) {
            intent.removeExtra(WakeWordService.EXTRA_WAKE_TRIGGERED);
            String heard = intent.getStringExtra("wake_phrase");
            selectPage(0);
            setAiState("Uyandım! Seni dinliyorum…",
                    heard == null || heard.isEmpty() ? "Sesli komut bekleniyor" : "Algılanan: \"" + heard + "\"",
                    true);
            speak("Dinliyorum.");
            mainHandler.postDelayed(this::startVoiceCapture, 950);
        }
    }

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                try {
                    tts.setLanguage(Locale.forLanguageTag("tr-TR"));
                } catch (Exception ignored) {}
            }
        });
    }

    private void speak(String text) {
        if (!SecureKeyStore.isTtsEnabled(this) || tts == null || text == null || text.isEmpty()) return;
        try {
            String clean = text.replace("●", "").trim();
            if (clean.length() > 260) clean = clean.substring(0, 260);
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "rota_tts");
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
        btnTtsToggle = findViewById(R.id.btn_tts_toggle);
        aiOrb = findViewById(R.id.ai_orb);

        tabAi = findViewById(R.id.tab_ai);
        tabPlans = findViewById(R.id.tab_plans);
        tabChats = findViewById(R.id.tab_chats);
        tabApps = findViewById(R.id.tab_apps);

        recyclerChat = findViewById(R.id.recycler_chat);
        recyclerApps = findViewById(R.id.recycler_apps);
        inputPrompt = findViewById(R.id.input_prompt);
        inputAppSearch = findViewById(R.id.input_app_search);
        btnFilterGames = findViewById(R.id.btn_filter_games);
        plansContainer = findViewById(R.id.plans_container);
        chatsContainer = findViewById(R.id.chats_container);
        quickChipsRow = findViewById(R.id.quick_chips_row);

        findViewById(R.id.btn_menu).setOnClickListener(v -> drawerLayout.openDrawer(GravityCompat.START));
        findViewById(R.id.btn_settings_top).setOnClickListener(v -> showSettingsDialog());
        btnWakePill.setOnClickListener(v -> showWakeSetupDialog());
        btnTtsToggle.setOnClickListener(v -> {
            boolean next = !SecureKeyStore.isTtsEnabled(this);
            SecureKeyStore.setTtsEnabled(this, next);
            refreshTtsToggle();
            Toast.makeText(this, next ? "Sesli yanıt açıldı" : "Sesli yanıt kapatıldı", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_send).setOnClickListener(v -> submitPrompt());
        findViewById(R.id.btn_mic).setOnClickListener(v -> startVoiceCapture());
        findViewById(R.id.ai_orb_card).setOnClickListener(v -> startVoiceCapture());
        inputPrompt.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitPrompt();
                return true;
            }
            return false;
        });

        findViewById(R.id.btn_add_plan).setOnClickListener(v -> showAddPlanDialog());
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
        tabChats.setOnClickListener(v -> selectPage(2));
        tabApps.setOnClickListener(v -> selectPage(3));

        navView.setNavigationItemSelectedListener(item -> {
            drawerLayout.closeDrawer(GravityCompat.START);
            int id = item.getItemId();
            if (id == R.id.nav_home) selectPage(0);
            else if (id == R.id.nav_plans) selectPage(1);
            else if (id == R.id.nav_chats) selectPage(2);
            else if (id == R.id.nav_apps) selectPage(3);
            else if (id == R.id.nav_new_chat) startNewChat();
            else if (id == R.id.nav_wake) showWakeSetupDialog();
            else if (id == R.id.nav_accessibility) showAccessibilityDialog();
            else if (id == R.id.nav_settings) showSettingsDialog();
            return true;
        });
    }

    private void selectPage(int page) {
        viewFlipper.setDisplayedChild(page);
        TextView[] tabs = {tabAi, tabPlans, tabChats, tabApps};
        for (int i = 0; i < tabs.length; i++) {
            boolean active = i == page;
            tabs[i].setBackgroundResource(active ? R.drawable.bg_composer : R.drawable.bg_card_surface);
            tabs[i].setTextColor(active ? 0xFF10B981 : 0xFF94A3B8);
        }
        if (page == 1) renderPlansList();
        if (page == 2) renderChatsList();
        if (page == 3) loadInstalledApps();
    }

    private void setupQuickChips() {
        String[][] chips = {
                {"💬 WhatsApp Mesaj", "WhatsApp'tan "},
                {"▶ YouTube Ara", "YouTube'da "},
                {"🎮 PUBG Aç", "PUBG aç"},
                {"⏰ 10 dk Hatırlat", "10 dakika sonra su içmeyi hatırlat"},
                {"🔦 Feneri Aç", "El fenerini aç"}
        };
        quickChipsRow.removeAllViews();
        for (String[] pair : chips) {
            TextView tv = new TextView(this);
            tv.setText(pair[0]);
            tv.setTextSize(12);
            tv.setTextColor(0xFFF1F5F9);
            tv.setBackgroundResource(R.drawable.bg_card_surface);
            tv.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                String fill = pair[1];
                if (fill.endsWith(" ")) {
                    inputPrompt.setText(fill);
                    inputPrompt.setSelection(fill.length());
                    inputPrompt.requestFocus();
                } else {
                    sendUserCommand(fill);
                }
            });
            quickChipsRow.addView(tv);
        }
    }

    private void setupChat() {
        activeSession = ChatStorage.getOrCreateActiveSession(this);
        chatAdapter = new ChatAdapter(activeSession.messages);
        recyclerChat.setLayoutManager(new LinearLayoutManager(this));
        recyclerChat.setAdapter(chatAdapter);
        scrollToBottom();
    }

    private void setupAppsLauncher() {
        appsAdapter = new AppsAdapter(filteredApps, entry -> {
            String opened = AppLauncherHelper.openApp(this, entry.label);
            if (opened != null) {
                Toast.makeText(this, opened + " açılıyor…", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Uygulama açılamadı.", Toast.LENGTH_SHORT).show();
            }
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
            btnFilterGames.setBackgroundResource(gamesOnlyFilter ? R.drawable.bg_composer : R.drawable.bg_card_surface);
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
        if (SecureKeyStore.isWakeEnabled(this) && !voiceListening
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.resumeListening(this);
        }
    }

    private void refreshAllViews() {
        refreshStatus();
        refreshWakePill();
        refreshTtsToggle();
        renderPlansList();
        renderChatsList();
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
        String text;
        int color;
        if (!online) {
            text = "●  ÇEVRİMDIŞI · YEREL MOD";
            color = 0xFFF59E0B;
        } else if (aiReady) {
            text = "●  ÇEVRİMİÇİ · " + provider.toUpperCase(Locale.ROOT);
            color = 0xFF22C55E;
        } else {
            text = "●  ÇEVRİMİÇİ · AI ANAHTARI EKLE";
            color = 0xFF22C55E;
        }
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

        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        int activePlans = 0;
        long now = System.currentTimeMillis();
        for (ChatStorage.Plan p : plans) {
            if (p.at > now) activePlans++;
        }
        tabPlans.setText(activePlans > 0 ? "📅 Planlarım (" + activePlans + ")" : "📅 Planlarım");
    }

    private void refreshWakePill() {
        boolean active = SecureKeyStore.isWakeEnabled(this) && WakeWordService.isRunning();
        btnWakePill.setText(active ? "🎙 Hey Rota: AÇIK" : "🎙 Hey Rota");
        btnWakePill.setTextColor(active ? 0xFF10B981 : 0xFF94A3B8);
        btnWakePill.setBackgroundResource(active ? R.drawable.bg_composer : R.drawable.bg_card_surface);
    }

    private void refreshTtsToggle() {
        boolean on = SecureKeyStore.isTtsEnabled(this);
        btnTtsToggle.setText(on ? "🔊" : "🔇");
    }

    private void setAiState(String headline, String sub, boolean pulse) {
        txtAiHeadline.setText(headline);
        txtAiSub.setText(sub);
        if (pulse) {
            if (orbAnimator == null) {
                orbAnimator = ObjectAnimator.ofPropertyValuesHolder(
                        aiOrb,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f, 1f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f, 1f));
                orbAnimator.setDuration(900);
                orbAnimator.setRepeatCount(ObjectAnimator.INFINITE);
            }
            if (!orbAnimator.isRunning()) orbAnimator.start();
        } else if (orbAnimator != null && orbAnimator.isRunning()) {
            orbAnimator.cancel();
            aiOrb.setScaleX(1f);
            aiOrb.setScaleY(1f);
        }
    }

    private void appendChat(String role, String content, String badge) {
        ChatStorage.Message msg = new ChatStorage.Message(role, content, System.currentTimeMillis(), badge);
        activeSession.messages.add(msg);
        ChatStorage.appendMessage(this, activeSession.id, msg);
        chatAdapter.notifyItemInserted(activeSession.messages.size() - 1);
        scrollToBottom();
        if ("assistant".equals(role)) {
            speak(content);
        }
    }

    private void scrollToBottom() {
        if (activeSession.messages.isEmpty()) return;
        recyclerChat.post(() -> recyclerChat.smoothScrollToPosition(activeSession.messages.size() - 1));
    }

    private void submitPrompt() {
        String s = inputPrompt.getText().toString().trim();
        if (s.isEmpty()) return;
        inputPrompt.setText("");
        sendUserCommand(s);
    }

    private void sendUserCommand(String text) {
        selectPage(0);
        appendChat("user", text, "");

        // 1) Fast local Turkish NLU check
        LocalCommandEngine.ParsedCommand local = LocalCommandEngine.tryParse(text);
        if (local != null) {
            dispatchAction(local.action, local.args, "Yerel Komut");
            refreshStatus();
            return;
        }

        // 2) Online AI check
        if (aiBusy) {
            appendChat("assistant", "Önceki isteğini tamamlıyorum, birkaç saniye sonra tekrar dene.", "Rota");
            return;
        }
        if (!SecureKeyStore.hasAiConfigured(this)) {
            appendChat("assistant",
                    "Bu serbest komutu online yapay zekâ ile çözmem için Ayarlar (⚙) bölümünden Gemini, Groq veya OpenAI API anahtarı eklemelisin.\n\n"
                            + "İstersen \"YouTube'da müzik ara\", \"PUBG aç\", \"WhatsApp'tan Ali'ye selam yaz\" veya \"10 dakika sonra su içmeyi hatırlat\" gibi komutları anahtarsız da anında çalıştırabilirim.",
                    "Kurulum");
            return;
        }

        aiBusy = true;
        setAiState("Yapay Zekâ Düşünüyor…", SecureKeyStore.providerDisplayName(this) + " yanıt hazırlıyor", true);

        String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm Z (EEEE)", Locale.forLanguageTag("tr-TR")).format(new Date());
        String sampleApps = buildSampleAppsString();

        aiClient.ask(activeSession.messages, nowStr, sampleApps, result -> runOnUiThread(() -> {
            aiBusy = false;
            setAiState("Dinlemeye ve Yardıma Hazırım", "Uygulama aç, mesaj hazırla, ara veya hatırlat", false);
            refreshStatus();
            if (!result.action.isEmpty()) {
                try {
                    dispatchAction(result.action, new JSONObject(result.arguments), SecureKeyStore.providerDisplayName(this));
                } catch (Exception e) {
                    appendChat("assistant", "Komutu ayrıştırırken hata oluştu. Tekrar söyler misin?", "Hata");
                }
            } else {
                appendChat("assistant", result.text, result.isError ? "Bağlantı" : SecureKeyStore.providerDisplayName(this));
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

    private void dispatchAction(String action, JSONObject args, String sourceBadge) {
        switch (action) {
            case "respond_to_user":
                appendChat("assistant", args.optString("message", "Nasıl yardımcı olayım?"), sourceBadge);
                break;
            case "local_time":
                appendChat("assistant", "Şu an saat " + new SimpleDateFormat("HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date()) + ".", sourceBadge);
                break;
            case "local_date":
                appendChat("assistant", "Bugün " + new SimpleDateFormat("d MMMM yyyy EEEE", Locale.forLanguageTag("tr-TR")).format(new Date()) + ".", sourceBadge);
                break;
            case "show_plans":
                selectPage(1);
                break;
            case "show_chats":
                selectPage(2);
                break;
            case "show_apps":
                selectPage(3);
                break;
            case "show_settings":
                showSettingsDialog();
                break;
            case "open_app": {
                String appName = args.optString("app_name");
                String opened = AppLauncherHelper.openApp(this, appName);
                if (opened != null) {
                    appendChat("assistant", opened + " açılıyor.", sourceBadge);
                } else {
                    appendChat("assistant", "\"" + appName + "\" adlı yüklü uygulama/oyun bulunamadı. Uygulamalar sekmesinden adını kontrol edebilirsin.", sourceBadge);
                }
                break;
            }
            case "search_in_app": {
                String appName = args.optString("app_name");
                String query = args.optString("query");
                if (AppLauncherHelper.searchInApp(this, appName, query)) {
                    appendChat("assistant", appName + " içinde \"" + query + "\" aranıyor.", sourceBadge);
                } else {
                    appendChat("assistant", appName + " içinde arama başlatılamadı.", sourceBadge);
                }
                break;
            }
            case "whatsapp_message":
            case "call_person":
            case "send_sms":
                beginContactAction(action, args.optString("target"), args.optString("message"));
                break;
            case "set_reminder":
                scheduleReminder(args.optString("title", "Hatırlatma"),
                        args.optString("when_iso", ""),
                        args.optInt("minutes_from_now", 0));
                break;
            case "set_alarm": {
                int h = args.optInt("hour", 8);
                int m = args.optInt("minute", 0);
                String label = args.optString("label", "Rota Alarmı");
                if (AppLauncherHelper.setAlarm(this, h, m, label)) {
                    appendChat("assistant", String.format(Locale.US, "Saat %02d:%02d için alarm kuruldu.", h, m), sourceBadge);
                } else {
                    appendChat("assistant", "Telefonun saat uygulamasına alarm gönderilemedi.", sourceBadge);
                }
                break;
            }
            case "set_timer": {
                int secs = args.optInt("seconds", 60);
                String label = args.optString("label", "Rota Zamanlayıcı");
                if (AppLauncherHelper.setTimer(this, secs, label)) {
                    appendChat("assistant", secs + " saniyelik zamanlayıcı başlatıldı.", sourceBadge);
                } else {
                    appendChat("assistant", "Zamanlayıcı başlatılamadı.", sourceBadge);
                }
                break;
            }
            case "device_control":
                handleDeviceControl(args.optString("action"), sourceBadge);
                break;
            case "ui_automate":
                handleUiAutomation(args.optString("command"), args.optString("text"), sourceBadge);
                break;
            default:
                appendChat("assistant", "Bu işlem desteklenmiyor: " + action, sourceBadge);
        }
    }

    private void handleDeviceControl(String cmd, String badge) {
        switch (cmd) {
            case "flashlight_on":
                appendChat("assistant", AppLauncherHelper.setTorch(this, true), badge);
                break;
            case "flashlight_off":
                appendChat("assistant", AppLauncherHelper.setTorch(this, false), badge);
                break;
            case "wifi_settings":
                AppLauncherHelper.openWifiSettings(this);
                appendChat("assistant", "Wi-Fi ayarları açılıyor.", badge);
                break;
            case "bluetooth_settings":
                AppLauncherHelper.openBluetoothSettings(this);
                appendChat("assistant", "Bluetooth ayarları açılıyor.", badge);
                break;
            case "open_camera":
                AppLauncherHelper.openCamera(this);
                appendChat("assistant", "Kamera açılıyor.", badge);
                break;
            case "volume_up":
            case "volume_down":
            case "mute": {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                if (am != null) {
                    int dir = "volume_up".equals(cmd) ? AudioManager.ADJUST_RAISE
                            : "volume_down".equals(cmd) ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_MUTE;
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
                    appendChat("assistant", "Ses seviyesi ayarlandı.", badge);
                }
                break;
            }
            case "go_home":
                if (RotaAccessibilityService.isRunning()) {
                    RotaAccessibilityService.getInstance().goHome();
                    appendChat("assistant", "Ana ekrana dönüldü.", badge);
                } else {
                    Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                    startActivity(home);
                }
                break;
            case "go_back":
                if (RotaAccessibilityService.isRunning()) {
                    RotaAccessibilityService.getInstance().goBack();
                    appendChat("assistant", "Geri gidildi.", badge);
                } else {
                    appendChat("assistant", "Geri tuşu için Uygulama İçi Kontrol (Erişilebilirlik) izni gerekiyor.", badge);
                }
                break;
            default:
                appendChat("assistant", "Bilinmeyen cihaz kontrolü: " + cmd, badge);
        }
    }

    private void handleUiAutomation(String cmd, String text, String badge) {
        RotaAccessibilityService svc = RotaAccessibilityService.getInstance();
        if (svc == null) {
            appendChat("assistant",
                    "Açık uygulamaların içinde tıklama/yazma/kaydırma yapabilmem için \"Uygulama İçi Kontrol (Erişilebilirlik)\" iznini açmalısın. Üç çizgili menüden (☰) kolayca açabilirsin.",
                    badge);
            return;
        }
        boolean ok = false;
        if ("click_text".equals(cmd)) ok = svc.clickByText(text);
        else if ("type_text".equals(cmd)) ok = svc.typeText(text);
        else if ("scroll_down".equals(cmd)) ok = svc.scroll(true);
        else if ("scroll_up".equals(cmd)) ok = svc.scroll(false);
        else if ("back".equals(cmd)) ok = svc.goBack();
        else if ("home".equals(cmd)) ok = svc.goHome();

        appendChat("assistant", ok ? "Ekranda işlem uygulandı." : "Ekranda hedeflenen öğe bulunamadı.", badge);
    }

    private void beginContactAction(String action, String target, String body) {
        pendingAction = action;
        pendingTarget = target == null ? "" : target.trim();
        pendingBody = body == null ? "" : body.trim();

        if (ContactHelper.looksLikePhone(pendingTarget)) {
            executeContactAction(action, pendingTarget, pendingTarget, pendingBody);
            return;
        }

        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingStage = "contacts";
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_PERMISSIONS);
            return;
        }

        List<ContactHelper.ContactMatch> matches = ContactHelper.findMatches(this, pendingTarget);
        if (matches.size() == 1) {
            ContactHelper.ContactMatch m = matches.get(0);
            executeContactAction(action, m.name, m.phone, pendingBody);
        } else if (matches.size() > 1) {
            String[] labels = new String[matches.size()];
            for (int i = 0; i < matches.size(); i++) {
                labels[i] = matches.get(i).name + " (" + matches.get(i).phone + ")";
            }
            new AlertDialog.Builder(this)
                    .setTitle("Hangi kişiyi seçelim?")
                    .setItems(labels, (d, which) -> {
                        ContactHelper.ContactMatch m = matches.get(which);
                        executeContactAction(action, m.name, m.phone, pendingBody);
                    })
                    .setNegativeButton("İptal", null)
                    .show();
        } else {
            // Let user pick from system contacts
            try {
                Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                startActivityForResult(i, REQ_CONTACT_PICK);
                appendChat("assistant", "\"" + pendingTarget + "\" rehberde otomatik eşleşmedi. Rehberden kişiyi seç.", "Rehber");
            } catch (Exception e) {
                appendChat("assistant", "Rehber açılamadı. Telefon numarasını doğrudan yazabilirsin.", "Hata");
            }
        }
    }

    private void executeContactAction(String action, String displayName, String phone, String body) {
        if ("whatsapp_message".equals(action)) {
            if (body.isEmpty()) {
                appendChat("assistant", "WhatsApp mesaj içeriği boş. Ne yazmamı istediğini söyle.", "WhatsApp");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("WhatsApp Mesaj Onayı")
                    .setMessage("Alıcı: " + displayName + " (" + phone + ")\n\n"
                            + "Gönderilecek mesaj:\n\"" + body + "\"\n\n"
                            + "Bunu göndereceğim, emin misin?")
                    .setNegativeButton("Vazgeç", (d, w) ->
                            appendChat("assistant", "WhatsApp mesajı iptal edildi.", "WhatsApp"))
                    .setPositiveButton("Eminim, Gönder", (d, w) -> openWhatsAppChat(displayName, phone, body))
                    .show();
            return;
        }

        if ("call_person".equals(action)) {
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                pendingStage = "call";
                pendingTarget = phone;
                requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_PERMISSIONS);
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(phone))));
                appendChat("assistant", displayName + " aranıyor…", "Arama");
            } catch (Exception e) {
                appendChat("assistant", "Arama başlatılamadı.", "Hata");
            }
            return;
        }

        if ("send_sms".equals(action)) {
            if (body.isEmpty()) {
                appendChat("assistant", "SMS metni boş.", "SMS");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("SMS Gönderim Onayı")
                    .setMessage("Alıcı: " + displayName + " (" + phone + ")\n\nMesaj:\n\"" + body + "\"\n\nGöndermek istediğine emin misin?")
                    .setNegativeButton("Vazgeç", null)
                    .setPositiveButton("Eminim, Gönder", (d, w) -> sendSmsNow(displayName, phone, body))
                    .show();
        }
    }

    private void sendSmsNow(String displayName, String phone, String body) {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            pendingStage = "sms";
            pendingTarget = phone;
            pendingBody = body;
            requestPermissions(new String[]{Manifest.permission.SEND_SMS}, REQ_PERMISSIONS);
            return;
        }
        try {
            android.telephony.SmsManager.getDefault().sendTextMessage(phone, null, body, null, null);
            appendChat("assistant", displayName + " kişisine SMS gönderildi.", "SMS");
        } catch (Exception e) {
            appendChat("assistant", "SMS gönderilemedi: " + e.getMessage(), "Hata");
        }
    }

    private void openWhatsAppChat(String displayName, String phone, String body) {
        try {
            String digits = phone.replaceAll("\\D", "");
            if (digits.startsWith("00")) digits = digits.substring(2);
            else if (digits.startsWith("0")) digits = "90" + digits.substring(1);

            String url = "https://wa.me/" + digits + "?text=" + URLEncoder.encode(body, "UTF-8");
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);

            if (RotaAccessibilityService.isRunning()) {
                RotaAccessibilityService.getInstance().scheduleConfirmedWhatsAppSend();
                appendChat("assistant", displayName + " için WhatsApp açılıyor ve mesaj gönderiliyor.", "WhatsApp");
            } else {
                appendChat("assistant", displayName + " sohbeti mesaj hazır şekilde açıldı. WhatsApp'ta Gönder'e dokunabilirsin (otomatik gönderim için Erişilebilirlik iznini açabilirsin).", "WhatsApp");
            }
        } catch (Exception e) {
            appendChat("assistant", "WhatsApp açılamadı. Uygulamanın yüklü olduğundan emin ol.", "Hata");
        }
    }

    private void scheduleReminder(String title, String whenIso, int minutesFromNow) {
        try {
            long at;
            if (minutesFromNow > 0) {
                at = System.currentTimeMillis() + minutesFromNow * 60_000L;
            } else if (whenIso != null && !whenIso.trim().isEmpty()) {
                at = OffsetDateTime.parse(whenIso.trim()).toInstant().toEpochMilli();
            } else {
                appendChat("assistant", "Hatırlatma zamanını anlayamadım. Örneğin \"15 dakika sonra ilacımı al hatırlat\" diyebilirsin.", "Planlarım");
                return;
            }
            if (at < System.currentTimeMillis() + 5000) {
                appendChat("assistant", "Hatırlatıcı zamanı geçmiş veya çok yakın. İleri bir zaman söyle.", "Planlarım");
                return;
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pendingStage = "notification";
                pendingTarget = title;
                pendingBody = String.valueOf(at);
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERMISSIONS);
                return;
            }
            if (Build.VERSION.SDK_INT >= 31) {
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                if (am != null && !am.canScheduleExactAlarms()) {
                    startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())));
                    appendChat("assistant", "Tam saatinde bildirim verebilmem için açılan ekrandan Alarm & Hatırlatıcı iznini ver.", "İzin");
                    return;
                }
            }

            int id = (int) (System.currentTimeMillis() & 0x7fffffff);
            Intent i = new Intent(this, ReminderReceiver.class)
                    .putExtra("title", title)
                    .putExtra("plan_id", id);
            PendingIntent pi = PendingIntent.getBroadcast(this, id, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
            ChatStorage.addPlan(this, id, title, at);
            refreshStatus();
            String formatted = new SimpleDateFormat("dd MMM, HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date(at));
            appendChat("assistant", "Hatırlatıcı kuruldu: " + title + " (" + formatted + ")", "Planlarım");
        } catch (Exception e) {
            appendChat("assistant", "Zamanı ayrıştıramadım. Dakika veya saat belirterek tekrar dene.", "Planlarım");
        }
    }

    private void showAddPlanDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText titleIn = new EditText(this);
        titleIn.setHint("Hatırlatıcı başlığı (örn: İlaç iç)");
        titleIn.setTextColor(0xFFF1F5F9);
        titleIn.setHintTextColor(0xFF94A3B8);
        box.addView(titleIn);

        EditText minsIn = new EditText(this);
        minsIn.setHint("Kaç dakika sonra? (örn: 15)");
        minsIn.setTextColor(0xFFF1F5F9);
        minsIn.setHintTextColor(0xFF94A3B8);
        minsIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(minsIn);

        new AlertDialog.Builder(this)
                .setTitle("Yeni Hatırlatıcı")
                .setView(box)
                .setNegativeButton("İptal", null)
                .setPositiveButton("Kur", (d, w) -> {
                    String t = titleIn.getText().toString().trim();
                    String mStr = minsIn.getText().toString().trim();
                    if (t.isEmpty() || mStr.isEmpty()) return;
                    try {
                        int mins = Integer.parseInt(mStr);
                        scheduleReminder(t, "", mins);
                        renderPlansList();
                    } catch (NumberFormatException ignored) {}
                })
                .show();
    }

    private void renderPlansList() {
        plansContainer.removeAllViews();
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        long now = System.currentTimeMillis();
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, d MMM · HH:mm", Locale.forLanguageTag("tr-TR"));
        int shown = 0;

        for (ChatStorage.Plan p : plans) {
            if (p.at <= now - 60_000L) continue;
            shown++;
            LinearLayout card = new LinearLayout(this);
            card.setBackgroundResource(R.drawable.bg_card_surface);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.setLayoutParams(lp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText(p.title);
            t.setTextColor(0xFFF1F5F9);
            t.setTextSize(15);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView d = new TextView(this);
            d.setText("⏰ " + fmt.format(new Date(p.at)));
            d.setTextColor(0xFF10B981);
            d.setTextSize(12);
            info.addView(t);
            info.addView(d);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            TextView del = new TextView(this);
            del.setText("Sil");
            del.setTextColor(0xFFEF4444);
            del.setPadding(dp(10), dp(6), dp(6), dp(6));
            del.setOnClickListener(v -> {
                ChatStorage.deletePlan(this, p.id);
                renderPlansList();
                refreshStatus();
            });
            card.addView(del);
            plansContainer.addView(card);
        }

        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText("Henüz aktif hatırlatıcı yok.\nSohbete \"15 dakika sonra ders çalışmayı hatırlat\" yazabilir veya + Ekle'ye basabilirsin.");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(13);
            empty.setPadding(dp(8), dp(20), dp(8), dp(20));
            plansContainer.addView(empty);
        }
    }

    private void renderChatsList() {
        chatsContainer.removeAllViews();
        List<ChatStorage.Session> sessions = ChatStorage.loadSessions(this);
        SimpleDateFormat fmt = new SimpleDateFormat("d MMM · HH:mm", Locale.forLanguageTag("tr-TR"));

        for (ChatStorage.Session s : sessions) {
            boolean isCurrent = activeSession != null && s.id.equals(activeSession.id);
            LinearLayout card = new LinearLayout(this);
            card.setBackgroundResource(isCurrent ? R.drawable.bg_composer : R.drawable.bg_card_surface);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.setLayoutParams(lp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText((isCurrent ? "● " : "") + s.title);
            t.setTextColor(isCurrent ? 0xFF10B981 : 0xFFF1F5F9);
            t.setTextSize(14);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView sub = new TextView(this);
            sub.setText(s.messages.size() + " mesaj · " + fmt.format(new Date(s.updatedAt)));
            sub.setTextColor(0xFF94A3B8);
            sub.setTextSize(11);
            info.addView(t);
            info.addView(sub);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            card.setOnClickListener(v -> {
                ChatStorage.setActiveSessionId(this, s.id);
                setupChat();
                selectPage(0);
            });

            TextView del = new TextView(this);
            del.setText("Sil");
            del.setTextColor(0xFFEF4444);
            del.setPadding(dp(10), dp(6), dp(6), dp(6));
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
        selectPage(0);
    }

    private void startVoiceCapture() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStage = "voice";
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMISSIONS);
            return;
        }

        WakeWordService.pauseListening(this);
        voiceListening = true;

        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            startInlineSpeechRecognizer();
        } else {
            launchVoiceIntentFallback();
        }
    }

    private void startInlineSpeechRecognizer() {
        try {
            if (inlineRecognizer != null) {
                inlineRecognizer.destroy();
            }
            inlineRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            inlineRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    setAiState("Dinliyorum…", "Konuşmaya başlayabilirsin", true);
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    setAiState("İşleniyor…", "Sesin yazıya çevriliyor", true);
                }
                @Override public void onError(int error) {
                    voiceListening = false;
                    setAiState("Dinlemeye ve Yardıma Hazırım", "Uygulama aç, mesaj hazırla, ara veya hatırlat", false);
                    WakeWordService.resumeListening(MainActivity.this);
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        Toast.makeText(MainActivity.this, "Ses algılanamadı, tekrar dene.", Toast.LENGTH_SHORT).show();
                    } else {
                        launchVoiceIntentFallback();
                    }
                }
                @Override public void onResults(Bundle results) {
                    voiceListening = false;
                    setAiState("Dinlemeye ve Yardıma Hazırım", "Uygulama aç, mesaj hazırla, ara veya hatırlat", false);
                    WakeWordService.resumeListening(MainActivity.this);
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        sendUserCommand(list.get(0));
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        txtAiSub.setText("\"" + list.get(0) + "\"");
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            inlineRecognizer.startListening(intent);
        } catch (Exception e) {
            launchVoiceIntentFallback();
        }
    }

    private void launchVoiceIntentFallback() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Rota seni dinliyor");
            startActivityForResult(i, REQ_VOICE_INTENT);
        } catch (Exception e) {
            voiceListening = false;
            WakeWordService.resumeListening(this);
            appendChat("assistant", "Bu cihazda konuşmayı yazıya çevirme servisi bulunamadı.", "Ses");
        }
    }

    private void showSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        sv.addView(box);

        TextView info = new TextView(this);
        info.setText("Çevrimiçi Yapay Zekâ Sağlayıcısı Seçin:\n• Gemini AI (Google AI Studio'dan ücretsiz anahtar alınabilir)\n• Groq AI (Ücretsiz hızlı API)\n• OpenAI (GPT-4o mini)\n• Özel Sunucu URL");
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
                "Google Gemini (Önerilen · Ücretsiz Katman)",
                "Groq AI (Çok Hızlı · Ücretsiz Katman)",
                "OpenAI (GPT-4o mini)",
                "Özel Sunucu (OpenAI Uyumlu URL)"
        };
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        String curProv = SecureKeyStore.getProvider(this);
        for (int i = 0; i < providers.length; i++) {
            if (providers[i].equals(curProv)) spinner.setSelection(i);
        }
        box.addView(spinner);

        EditText keyIn = new EditText(this);
        keyIn.setHint("API Anahtarı (cihazda Android Keystore ile şifrelenir)");
        keyIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyIn.setTextColor(0xFFF1F5F9);
        keyIn.setHintTextColor(0xFF94A3B8);
        keyIn.setText(SecureKeyStore.readApiKey(this));
        box.addView(keyIn);

        EditText modelIn = new EditText(this);
        modelIn.setHint("Model (boş bırakılırsa otomatik seçilir)");
        modelIn.setTextColor(0xFFF1F5F9);
        modelIn.setHintTextColor(0xFF94A3B8);
        modelIn.setText(SecureKeyStore.getModel(this));
        box.addView(modelIn);

        EditText urlIn = new EditText(this);
        urlIn.setHint("Özel URL (sadece Özel Sunucu seçiliyse)");
        urlIn.setTextColor(0xFFF1F5F9);
        urlIn.setHintTextColor(0xFF94A3B8);
        urlIn.setText(SecureKeyStore.getCustomUrl(this));
        box.addView(urlIn);

        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            boolean first = true;
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (first) { first = false; return; }
                String sel = providers[pos];
                modelIn.setText(SecureKeyStore.defaultModelFor(sel));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });

        TextView testResult = new TextView(this);
        testResult.setPadding(0, dp(8), 0, dp(8));
        testResult.setTextSize(12);
        testResult.setTextColor(0xFF06B6D4);
        box.addView(testResult);

        Button testBtn = new Button(this);
        testBtn.setText("Bağlantıyı Test Et");
        testBtn.setOnClickListener(v -> {
            String p = providers[spinner.getSelectedItemPosition()];
            testResult.setText("Test ediliyor…");
            aiClient.testConnection(p, keyIn.getText().toString(), modelIn.getText().toString(), urlIn.getText().toString(),
                    res -> runOnUiThread(() -> testResult.setText(res.isError ? "Başarısız: " + res.text : "Başarılı! AI yanıtı: " + res.text)));
        });
        box.addView(testBtn);

        new AlertDialog.Builder(this)
                .setTitle("Rota AI Ayarları")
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
                        if (m.isEmpty() || m.equals(SecureKeyStore.defaultModelFor(curProv))) {
                            SecureKeyStore.setModel(this, SecureKeyStore.defaultModelFor(p));
                        } else {
                            SecureKeyStore.setModel(this, m);
                        }
                        SecureKeyStore.setCustomUrl(this, urlIn.getText().toString());
                        refreshStatus();
                        Toast.makeText(this, "Ayarlar güvenli kaydedildi", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(this, "Kaydedilemedi: " + e.getMessage(), Toast.LENGTH_SHORT).show();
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
        desc.setText("Çevrimdışı Türkçe Vosk ses modeli sayesinde ekran kapalı/kilitliyken bile arka planda \"Hey Rota\", \"Uyan\" veya \"Lan uyan\" kelimelerini dinleyip kilit ekranında açılabilir.\n\nNot: Telefon tamamen güçten kapalıyken hiçbir Android uygulaması çalışamaz.");
        desc.setTextSize(13);
        desc.setTextColor(0xFF94A3B8);
        box.addView(desc);

        CheckBox swWake = new CheckBox(this);
        swWake.setText("Arka Plan Sesli Uyandırma (Hey Rota)");
        swWake.setChecked(SecureKeyStore.isWakeEnabled(this));
        swWake.setPadding(0, dp(12), 0, dp(8));
        box.addView(swWake);

        EditText phrasesIn = new EditText(this);
        phrasesIn.setHint("Uyandırma kelimeleri (virgülle ayır)");
        phrasesIn.setTextColor(0xFFF1F5F9);
        phrasesIn.setHintTextColor(0xFF94A3B8);
        phrasesIn.setText(SecureKeyStore.getCustomWakePhrases(this));
        box.addView(phrasesIn);

        Button batteryBtn = new Button(this);
        batteryBtn.setText("Pil Kısıtlamasını Kaldır (Kilit Ekranı İçin Önerilen)");
        batteryBtn.setOnClickListener(v -> requestIgnoreBatteryOptimization());
        box.addView(batteryBtn);

        Button overlayBtn = new Button(this);
        overlayBtn.setText("Diğer Uygulamaların Üstünde Açılma İzni Ver");
        overlayBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {}
        });
        box.addView(overlayBtn);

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
                .setTitle("Hey Rota · Kilit Ekranı Kurulumu")
                .setView(sv)
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Uygula", (d, w) -> {
                    SecureKeyStore.setCustomWakePhrases(this, phrasesIn.getText().toString());
                    boolean enable = swWake.isChecked();
                    SecureKeyStore.setWakeEnabled(this, enable);
                    if (enable) {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_WAKE_MIC);
                        } else {
                            WakeWordService.startService(this);
                            refreshWakePill();
                        }
                    } else {
                        WakeWordService.stopService(this);
                        refreshWakePill();
                    }
                })
                .show();
    }

    private void showAccessibilityDialog() {
        boolean active = RotaAccessibilityService.isRunning();
        new AlertDialog.Builder(this)
                .setTitle("Uygulama İçi Kontrol (Erişilebilirlik)")
                .setMessage("Durum: " + (active ? "AKTİF ✅" : "KAPALI")
                        + "\n\nBu izin açıldığında Rota:\n"
                        + "• Açık oyun ve uygulamalarda ekrandaki butonlara basabilir\n"
                        + "• Arama kutularına yazı yazabilir, aşağı/yukarı kaydırabilir\n"
                        + "• Sen WhatsApp mesajını onayladıktan sonra Gönder tuşuna otomatik basabilir")
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Erişilebilirlik Ayarını Aç", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception e) {
                        Toast.makeText(this, "Ayar açılamadı.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void requestIgnoreBatteryOptimization() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } else {
                Toast.makeText(this, "Pil optimizasyonu zaten devre dışı.", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Pil ayarları açılamadı.", Toast.LENGTH_SHORT).show();
        }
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
        if (requestCode == REQ_VOICE_INTENT) {
            voiceListening = false;
            WakeWordService.resumeListening(this);
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (res != null && !res.isEmpty()) sendUserCommand(res.get(0));
            }
            return;
        }
        if (requestCode == REQ_CONTACT_PICK && resultCode == RESULT_OK && data != null) {
            Uri u = data.getData();
            if (u != null) {
                try (android.database.Cursor cur = getContentResolver().query(u,
                        new String[]{
                                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                ContactsContract.CommonDataKinds.Phone.NUMBER
                        }, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) {
                        executeContactAction(pendingAction, cur.getString(0), cur.getString(1), pendingBody);
                    }
                } catch (Exception e) {
                    appendChat("assistant", "Seçilen kişi okunamadı.", "Rehber");
                }
            }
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
                Toast.makeText(this, "Hey Rota için mikrofon izni gerekiyor.", Toast.LENGTH_LONG).show();
            }
            return;
        }

        if (requestCode != REQ_PERMISSIONS) return;
        String stage = pendingStage;
        pendingStage = "";
        if (!granted) {
            if (!stage.isEmpty()) appendChat("assistant", "Bu özellik için Android izni gerekli.", "İzin");
            return;
        }
        if ("voice".equals(stage)) startVoiceCapture();
        else if ("contacts".equals(stage)) beginContactAction(pendingAction, pendingTarget, pendingBody);
        else if ("call".equals(stage)) executeContactAction("call_person", pendingTarget, pendingTarget, "");
        else if ("sms".equals(stage)) sendSmsNow(pendingTarget, pendingTarget, pendingBody);
        else if ("notification".equals(stage)) {
            try {
                long at = Long.parseLong(pendingBody);
                int mins = (int) Math.max(1, (at - System.currentTimeMillis()) / 60_000L);
                scheduleReminder(pendingTarget, "", mins);
            } catch (Exception ignored) {}
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
        }
        if (inlineRecognizer != null) {
            try { inlineRecognizer.destroy(); } catch (Exception ignored) {}
        }
    }
}
