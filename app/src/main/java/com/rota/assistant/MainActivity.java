package com.rota.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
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
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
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

public class MainActivity extends AppCompatActivity implements ActionExecutor.Host {
    private static final int REQ_VOICE_INTENT = 101;
    private static final int REQ_CONTACT_PICK = 102;
    private static final int REQ_PERMISSIONS = 103;
    private static final int REQ_WAKE_MIC = 104;
    private static final int REQ_GALLERY_PICK = 105;

    private DrawerLayout drawerLayout;
    private NavigationView navView;
    private ViewFlipper viewFlipper;
    private TextView txtStatus, txtAiHeadline, txtAiSub, btnWakePill, btnHandsFreePill, btnTtsToggle;
    private TextView tabAi, tabPlans, tabChats, tabApps, btnFilterGames;
    private AiOrbView aiOrb;
    private RecyclerView recyclerChat, recyclerApps;
    private EditText inputPrompt, inputAppSearch;
    private LinearLayout plansContainer, chatsContainer, quickChipsRow;

    private ChatStorage.Session activeSession;
    private ChatAdapter chatAdapter;
    private OnlineAiClient aiClient;
    private ActionExecutor executor;
    private TextToSpeech tts;
    private SpeechRecognizer inlineRecognizer;

    private final List<AppLauncherHelper.AppEntry> allApps = new ArrayList<>();
    private final List<AppLauncherHelper.AppEntry> filteredApps = new ArrayList<>();
    private AppsAdapter appsAdapter;
    private boolean gamesOnlyFilter = false;
    private boolean aiBusy = false;
    private boolean voiceListening = false;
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
                            if ("confirm_yesno".equals(utteranceId)) {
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
        btnHandsFreePill.setOnClickListener(v -> {
            boolean next = !SecureKeyStore.isHandsFreeEnabled(this);
            SecureKeyStore.setHandsFreeEnabled(this, next);
            refreshHandsFreePill();
            Toast.makeText(this, next ? "Elsiz Mod Açık (Sesli Evet/Hayır)" : "Elsiz Mod Kapalı", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_overlay_test).setOnClickListener(v -> {
            startActivity(new Intent(this, AssistOverlayActivity.class));
        });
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
                {"🚗 Elsiz Mod", "Elsiz modu aç"},
                {"🎧 Bluetooth Bağlan", "Bluetooth'a bağlan"},
                {"⏭ Şarkıyı Değiştir", "Şarkıyı değiştir"},
                {"🛡 VPN Başlat", "VPN'e gir ve başlat"},
                {"🔁 Her Gün 08:30", "Her gün saat 08:30'da ilaç içmeyi hatırlat"},
                {"🖼 Duvar Kağıdı", "Uzay mor duvar kağıdı yap"},
                {"💬 WhatsApp", "WhatsApp'tan "}
        };
        quickChipsRow.removeAllViews();
        for (String[] pair : chips) {
            TextView tv = new TextView(this);
            tv.setText(pair[0]);
            tv.setTextSize(12);
            tv.setTextColor(0xFFF8FAFC);
            tv.setBackgroundResource(R.drawable.bg_card_surface);
            tv.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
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
        chatAdapter = new ChatAdapter(activeSession.messages, text -> speak(text, "manual_tts"));
        recyclerChat.setLayoutManager(new LinearLayoutManager(this));
        recyclerChat.setAdapter(chatAdapter);
        scrollToBottom();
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
        refreshHandsFreePill();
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
        String text = !online ? "●  ÇEVRİMDIŞI · YEREL MOD"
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

        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        int activePlans = 0;
        long now = System.currentTimeMillis();
        for (ChatStorage.Plan p : plans) {
            if (p.isDaily() || p.at > now) activePlans++;
        }
        tabPlans.setText(activePlans > 0 ? "📅 Planlarım (" + activePlans + ")" : "📅 Planlarım");
    }

    private void refreshWakePill() {
        boolean wake = SecureKeyStore.isWakeEnabled(this) && WakeWordService.isRunning();
        boolean orbOn = SecureKeyStore.isFloatingOrbEnabled(this) && FloatingOrbService.isRunning();
        btnWakePill.setText(wake ? "🎙 Sesli: AÇIK" : (orbOn ? "✦ Küre: AÇIK" : "🎙 Uyandırma"));
        boolean active = wake || orbOn;
        btnWakePill.setTextColor(active ? 0xFF10B981 : 0xFF94A3B8);
        btnWakePill.setBackgroundResource(active ? R.drawable.bg_composer : R.drawable.bg_card_surface);
    }

    private void refreshHandsFreePill() {
        boolean hf = SecureKeyStore.isHandsFreeEnabled(this);
        btnHandsFreePill.setText(hf ? "🚗 Elsiz: AÇIK" : "🚗 Elsiz");
        btnHandsFreePill.setTextColor(hf ? 0xFF38BDF8 : 0xFF94A3B8);
        btnHandsFreePill.setBackgroundResource(hf ? R.drawable.bg_composer : R.drawable.bg_card_surface);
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
        scrollToBottom();
        if ("assistant".equals(role)) {
            speak(content, uttId);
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

        LocalCommandEngine.ParsedCommand local = LocalCommandEngine.tryParse(text);
        if (local != null) {
            executor.dispatch(local.action, local.args, "Yerel Motor");
            refreshStatus();
            return;
        }

        if (aiBusy) {
            appendChat("assistant", "Önceki isteğini tamamlıyorum, birazdan tekrar dene.", "Rota", "reply");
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
                    setAiState("Rota AI · Komut Bekleniyor", "Konuşmak için küreye dokun veya aşağıya yaz", AiOrbView.MODE_IDLE);
                    refreshStatus();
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

    // ActionExecutor.Host callbacks
    @Override public Activity getActivity() { return this; }

    @Override
    public void onAssistantReply(String text, String badge, boolean speakAndListenNext) {
        appendChat("assistant", text, badge, "reply");
    }

    @Override
    public void onRequestYesNoConfirmation(String spokenQuestion, Runnable onYes, Runnable onNo) {
        awaitingYesNo = true;
        pendingYesAction = onYes;
        pendingNoAction = onNo;
        appendChat("assistant", spokenQuestion + "\n\n(Elsiz Mod aktif — \"Evet\" veya \"Hayır\" diyebilirsin)", "Sesli Onay", "confirm_yesno");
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
    @Override public void onPlansUpdated() { refreshStatus(); renderPlansList(); }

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

    private void renderPlansList() {
        plansContainer.removeAllViews();
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(this);
        long now = System.currentTimeMillis();
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, d MMM · HH:mm", Locale.forLanguageTag("tr-TR"));
        int shown = 0;

        for (ChatStorage.Plan p : plans) {
            if (!p.isDaily() && p.at <= now - 60_000L) continue;
            shown++;
            LinearLayout card = new LinearLayout(this);
            card.setBackgroundResource(R.drawable.bg_ai_response_card);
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
            t.setTextSize(15);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView d = new TextView(this);
            d.setText((p.isDaily() ? String.format(Locale.US, "Her gün %02d:%02d", p.hour, p.minute) : fmt.format(new Date(p.at))));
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
            empty.setText("Aktif hatırlatıcı yok.\n\"Her gün 08:30'da ilaç içmeyi hatırlat\" yazabilir veya + Plan Ekle'ye basabilirsin.");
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
            card.setBackgroundResource(isCurrent ? R.drawable.bg_composer : R.drawable.bg_ai_response_card);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.setLayoutParams(lp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText((isCurrent ? "✦ " : "") + s.title);
            t.setTextColor(isCurrent ? 0xFF10B981 : 0xFFF8FAFC);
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
            executor.pendingStage = "voice";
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
            if (inlineRecognizer != null) inlineRecognizer.destroy();
            inlineRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            inlineRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    setAiState(awaitingYesNo ? "Evet mi Hayır mı?" : "Dinliyorum…", "Konuşmaya başlayabilirsin", AiOrbView.MODE_LISTENING);
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) { aiOrb.setVoiceEnergy(rmsdB); }
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    setAiState("İşleniyor…", "Sesin çözümleniyor", AiOrbView.MODE_THINKING);
                }
                @Override public void onError(int error) {
                    voiceListening = false;
                    setAiState("Rota AI · Komut Bekleniyor", "Konuşmak için küreye dokun veya aşağıya yaz", AiOrbView.MODE_IDLE);
                    WakeWordService.resumeListening(MainActivity.this);
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        Toast.makeText(MainActivity.this, "Ses algılanamadı.", Toast.LENGTH_SHORT).show();
                    } else {
                        launchVoiceIntentFallback();
                    }
                }
                @Override public void onResults(Bundle results) {
                    voiceListening = false;
                    setAiState("Rota AI · Komut Bekleniyor", "Konuşmak için küreye dokun veya aşağıya yaz", AiOrbView.MODE_IDLE);
                    WakeWordService.resumeListening(MainActivity.this);
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) sendUserCommand(list.get(0));
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) txtAiSub.setText("\"" + list.get(0) + "\"");
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            inlineRecognizer.startListening(intent);
        } catch (Exception e) {
            launchVoiceIntentFallback();
        }
    }

    private void launchVoiceIntentFallback() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Rota seni dinliyor");
            startActivityForResult(i, REQ_VOICE_INTENT);
        } catch (Exception e) {
            voiceListening = false;
            WakeWordService.resumeListening(this);
            appendChat("assistant", "Sesle yazma servisi cihazda bulunamadı.", "Ses", "reply");
        }
    }

    private void showSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        sv.addView(box);

        TextView info = new TextView(this);
        info.setText("Çevrimiçi Yapay Zekâ Sağlayıcısı (Ekran Vision için Gemini veya OpenAI önerilir):");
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

        TextView testResult = new TextView(this);
        testResult.setPadding(0, dp(8), 0, dp(8));
        testResult.setTextSize(12);
        testResult.setTextColor(0xFF38BDF8);
        box.addView(testResult);

        Button testBtn = new Button(this);
        testBtn.setText("Bağlantıyı Test Et");
        testBtn.setOnClickListener(v -> {
            String p = providers[spinner.getSelectedItemPosition()];
            testResult.setText("Test ediliyor…");
            aiClient.testConnection(p, keyIn.getText().toString(), modelIn.getText().toString(), urlIn.getText().toString(),
                    res -> runOnUiThread(() -> testResult.setText(res.isError ? "Başarısız: " + res.text : "Başarılı! " + res.text)));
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
                        SecureKeyStore.setModel(this, m.isEmpty() ? SecureKeyStore.defaultModelFor(p) : m);
                        SecureKeyStore.setCustomUrl(this, urlIn.getText().toString());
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
        desc.setText("Şarj Dostu Uyandırma Seçenekleri:\n• Yüzen Mini Küre: 0% mikrofon pili harcar! Herhangi bir uygulamanın üstünde durur, dokununca ekranı görüp Gemini tarzı açılır.\n• Düşük Güç 'Hey Rota': Yalnızca konuşma sesi algılandığında çevrimdışı kelime kontrolü yapar; komut dışındaki sesleri dinlemez/kaydetmez.");
        desc.setTextSize(12);
        desc.setTextColor(0xFF94A3B8);
        box.addView(desc);

        CheckBox swOrb = new CheckBox(this);
        swOrb.setText("Yüzen Mini Küre (0% Mikrofon Pili · Önerilen)");
        swOrb.setTextColor(0xFFF8FAFC);
        swOrb.setChecked(SecureKeyStore.isFloatingOrbEnabled(this));
        swOrb.setPadding(0, dp(10), 0, dp(6));
        box.addView(swOrb);

        CheckBox swWake = new CheckBox(this);
        swWake.setText("Düşük Güç Sesli Uyandırma (\"Hey Rota\")");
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
        overlayBtn.setText("Diğer Uygulamaların Üstünde Açılma İzni Ver");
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
                            Toast.makeText(this, "Yüzen Küre için Üstte Gösterme izni verin.", Toast.LENGTH_LONG).show();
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
                        + "• Ekranda istediğin videoyu veya butonu bulup tıklayabilir\n"
                        + "• VPN başlatma, Bluetooth bağlantısı ve onay sonrası WhatsApp Gönder işlemini otomatik tamamlayabilir")
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Erişilebilirlik Ayarını Aç", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception ignored) {}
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
        if (requestCode == REQ_VOICE_INTENT) {
            voiceListening = false;
            WakeWordService.resumeListening(this);
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (res != null && !res.isEmpty()) sendUserCommand(res.get(0));
            }
            return;
        }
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
        if (tts != null) try { tts.shutdown(); } catch (Exception ignored) {}
        if (inlineRecognizer != null) try { inlineRecognizer.destroy(); } catch (Exception ignored) {}
    }
}
