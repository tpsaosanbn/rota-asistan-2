package com.rota.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.provider.Settings;
import androidx.appcompat.app.AlertDialog;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Shared command & Hands-Free confirmation engine used by both MainActivity and AssistOverlayActivity.
 * Eliminates duplicated action-dispatch, contact-resolution, wallpaper, and reminder logic.
 */
public final class ActionExecutor {
    public interface Host {
        Activity getActivity();
        void onAssistantReply(String text, String badge, boolean speakAndListenNext);
        void onRequestYesNoConfirmation(String spokenQuestion, Runnable onYes, Runnable onNo);
        void onRequestPermission(String[] perms, int reqCode);
        void onPickContactIntent(Intent intent);
        void onPickGalleryImageIntent(Intent intent);
        void onNavigateTab(int tabIndex);
        void onOpenSettings();
        void onHandsFreeChanged(boolean enabled);
        void onPlansUpdated();
    }

    private final Host host;
    private final AgentTaskRunner agentRunner;
    public String pendingAction = "";
    public String pendingTarget = "";
    public String pendingBody = "";
    public String pendingStage = "";
    public String pendingRepeat = ChatStorage.REPEAT_ONCE;
    public String awaitingPlanTopic = "";
    public Bitmap pendingWallpaperBmp = null;

    public ActionExecutor(Host host) {
        this.host = host;
        this.agentRunner = new AgentTaskRunner(
                host.getActivity(), new OnlineAiClient(host.getActivity()));
    }

    public boolean isAwaitingPlanTime() {
        return !awaitingPlanTopic.isEmpty();
    }

    public boolean tryHandleAwaitingPlanTime(String userText) {
        if (awaitingPlanTopic.isEmpty()) return false;
        String topic = awaitingPlanTopic;
        String q = AppLauncherHelper.normalize(userText);
        if (q.contains("iptal") || q.contains("vazgec") || q.equals("hayir")) {
            awaitingPlanTopic = "";
            host.onAssistantReply("Tamam, plan eklenmedi.", "Planlarım", false);
            return true;
        }
        String repeat = q.contains("her gun") ? ChatStorage.REPEAT_DAILY : ChatStorage.REPEAT_ONCE;
        java.util.regex.Matcher hm = java.util.regex.Pattern.compile("(\\d{1,2})[:.](\\d{2})").matcher(q);
        if (hm.find()) {
            awaitingPlanTopic = "";
            int h = Math.min(23, Integer.parseInt(hm.group(1)));
            int m = Math.min(59, Integer.parseInt(hm.group(2)));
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
            scheduleReminder(topic, iso, 0, repeat);
            return true;
        }
        java.util.regex.Matcher minM = java.util.regex.Pattern.compile("(\\d+)\\s*(saat|dakika|dk)").matcher(q);
        if (minM.find()) {
            awaitingPlanTopic = "";
            int n = Integer.parseInt(minM.group(1));
            int mins = minM.group(2).startsWith("saat") ? n * 60 : n;
            scheduleReminder(topic, "", mins, repeat);
            return true;
        }
        awaitingPlanTopic = "";
        return false;
    }

    public void dispatch(String action, JSONObject args, String sourceBadge) {
        Activity act = host.getActivity();
        switch (action) {
            case "respond_to_user":
                host.onAssistantReply(args.optString("message", "Nasıl yardımcı olayım?"), sourceBadge, false);
                break;
            case "hands_free_mode": {
                boolean enabled = args.optBoolean("enabled", true);
                SecureKeyStore.setHandsFreeEnabled(act, enabled);
                host.onHandsFreeChanged(enabled);
                host.onAssistantReply(enabled
                                ? "Elsiz Mod açıldı. Onay gereken işlerde sadece 'Evet' veya 'Hayır' demen yeterli."
                                : "Elsiz Mod kapatıldı.",
                        "Elsiz Mod", false);
                break;
            }
            case "humor_mode": {
                boolean enabled = args.optBoolean("enabled", true);
                SecureKeyStore.setHumorEnabled(act, enabled);
                host.onAssistantReply(enabled
                                ? "Mizah & Meme Modu açıldı! Hazır ol, laf sokmaya başlıyorum."
                                : "Ciddi moda geçildi.",
                        "Kişilik", false);
                break;
            }
            case "add_note": {
                String text = args.optString("text", "").trim();
                boolean important = args.optBoolean("important", false);
                if (!text.isEmpty()) {
                    long remindAt = important ? (System.currentTimeMillis() + 2 * 60 * 60_000L) : 0L;
                    ChatStorage.Note created = ChatStorage.addNote(act, text, important, remindAt);
                    if (important && created != null) {
                        ReminderReceiver.scheduleNoteReminder(act, created, remindAt);
                    }
                    host.onPlansUpdated();
                    host.onAssistantReply(important
                                    ? "📌 Önemli not kaydedildi! Gün içinde yüksek sesli bildirimle hatırlatacağım: \"" + text + "\""
                                    : "📝 Not kaydedildi: \"" + text + "\"",
                            important ? "Önemli Not" : "Notlarım", false);
                }
                break;
            }
            case "check_or_create_plan":
                handleCheckOrCreatePlan(args.optString("topic", ""));
                break;
            case "start_agent_task": {
                String goal = args.optString("goal", "").trim();
                if (!goal.isEmpty()) {
                    host.onAssistantReply("Görev başlatıldı: \"" + goal + "\". Adımları ekrandan izliyorum…", "Akıllı Ajan", false);
                    agentRunner.runGoal(goal, new AgentTaskRunner.Callback() {
                        @Override public void onProgress(String statusText) {
                            host.getActivity().runOnUiThread(() ->
                                    host.onAssistantReply(statusText, "Akıllı Ajan", false));
                        }
                        @Override public void onFinished(String finalAnswer) {
                            host.getActivity().runOnUiThread(() ->
                                    host.onAssistantReply(finalAnswer, "Akıllı Ajan", false));
                        }
                    });
                }
                break;
            }
            case "run_routine":
                handleRoutine(args.optString("routine", "focus"));
                break;
            case "local_time":
                host.onAssistantReply("Şu an saat " + new SimpleDateFormat("HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date()) + ".", sourceBadge, false);
                break;
            case "local_date":
                host.onAssistantReply("Bugün " + new SimpleDateFormat("d MMMM yyyy EEEE", Locale.forLanguageTag("tr-TR")).format(new Date()) + ".", sourceBadge, false);
                break;
            case "show_plans":
                host.onNavigateTab(1);
                break;
            case "show_chats":
                host.onNavigateTab(2);
                break;
            case "show_apps":
                host.onNavigateTab(3);
                break;
            case "show_settings":
                host.onOpenSettings();
                break;
            case "open_app": {
                String appName = args.optString("app_name");
                String opened = AppLauncherHelper.openApp(act, appName);
                if (opened != null) {
                    String low = AppLauncherHelper.normalize(opened);
                    boolean game = low.contains("pubg") || low.contains("roblox") || low.contains("brawl")
                            || low.contains("minecraft") || low.contains("clash") || low.contains("legends");
                    String msg = game ? MemeEngine.decorate(act, opened + " açılıyor.", "open_game") : opened + " açılıyor.";
                    host.onAssistantReply(msg, sourceBadge, false);
                } else {
                    host.onAssistantReply("\"" + appName + "\" adlı yüklü uygulama/oyun bulunamadı.", sourceBadge, false);
                }
                break;
            }
            case "search_in_app": {
                String appName = args.optString("app_name");
                String query = args.optString("query");
                if (AppLauncherHelper.searchInApp(act, appName, query)) {
                    host.onAssistantReply(appName + " içinde \"" + query + "\" aranıyor.", sourceBadge, false);
                } else {
                    host.onAssistantReply(appName + " içinde arama başlatılamadı.", sourceBadge, false);
                }
                break;
            }
            case "media_control": {
                String cmd = args.optString("command", "toggle");
                if ("play_song".equals(cmd)) {
                    host.onAssistantReply(AppLauncherHelper.playSong(act, args.optString("song_query")), "Müzik", false);
                } else {
                    String reply = AppLauncherHelper.controlMedia(act, cmd);
                    if ("next".equals(cmd)) reply = MemeEngine.decorate(act, reply, "media_next");
                    host.onAssistantReply(reply, "Müzik", false);
                }
                break;
            }
            case "bluetooth_connect": {
                if (Build.VERSION.SDK_INT >= 31
                        && act.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    pendingStage = "bluetooth";
                    pendingTarget = args.optString("device_name", "");
                    host.onRequestPermission(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 103);
                    return;
                }
                host.onAssistantReply(AppLauncherHelper.connectBluetooth(act, args.optString("device_name", "")), "Bluetooth", false);
                break;
            }
            case "vpn_connect":
                host.onAssistantReply(MemeEngine.decorate(act,
                        AppLauncherHelper.launchAndStartVpn(act, args.optString("app_name", "")), "vpn"), "VPN", false);
                break;
            case "set_wallpaper":
                handleWallpaper(args.optString("source", "gallery"), args.optString("theme", ""));
                break;
            case "whatsapp_message":
            case "call_person":
            case "send_sms":
                beginContactAction(action, args.optString("target"), args.optString("message"));
                break;
            case "set_reminder":
                scheduleReminder(
                        args.optString("title", "Hatırlatma"),
                        args.optString("when_iso", ""),
                        args.optInt("minutes_from_now", 0),
                        args.optString("repeat", ChatStorage.REPEAT_ONCE));
                break;
            case "set_alarm": {
                int h = args.optInt("hour", 8);
                int m = args.optInt("minute", 0);
                String label = args.optString("label", "Rota Alarmı");
                if (AppLauncherHelper.setAlarm(act, h, m, label)) {
                    String msg = String.format(Locale.US, "Saat %02d:%02d için alarm kuruldu.", h, m);
                    host.onAssistantReply(MemeEngine.decorate(act, msg, "alarm"), sourceBadge, false);
                } else {
                    host.onAssistantReply("Saat uygulamasına alarm gönderilemedi.", sourceBadge, false);
                }
                break;
            }
            case "set_timer": {
                int secs = args.optInt("seconds", 60);
                String label = args.optString("label", "Rota Zamanlayıcı");
                if (AppLauncherHelper.setTimer(act, secs, label)) {
                    host.onAssistantReply(secs + " saniyelik zamanlayıcı başlatıldı.", sourceBadge, false);
                } else {
                    host.onAssistantReply("Zamanlayıcı başlatılamadı.", sourceBadge, false);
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
                host.onAssistantReply("Bu işlem desteklenmiyor: " + action, sourceBadge, false);
        }
    }

    private void handleRoutine(String routine) {
        Activity act = host.getActivity();
        if ("game".equals(routine)) {
            if (Settings.canDrawOverlays(act) && !FloatingOrbService.isRunning()) {
                SecureKeyStore.setFloatingOrbEnabled(act, true);
                FloatingOrbService.startService(act);
            }
            host.onNavigateTab(3);
            host.onAssistantReply("Oyun Modu hazır! Yüzen küre aktif (izin varsa) ve oyunların listelendi.", "Oyun Rutini", false);
            return;
        }
        if ("sleep".equals(routine)) {
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
            }
            host.onAssistantReply("Uyku rutini aktif: Medya sesi kısıldı. İstersen 'Sabah 08:00'a alarm kur' diyebilirsin.", "Uyku Rutini", false);
            return;
        }
        // Focus / Pomodoro 25 min
        AppLauncherHelper.setTimer(act, 25 * 60, "Rota Odak (25 dk)");
        host.onAssistantReply(MemeEngine.decorate(act, "Odak Modu başlatıldı: 25 dakikalık sayaç kuruldu.", "focus"), "Odak Rutini", false);
    }

    private void handleCheckOrCreatePlan(String rawTopic) {
        Activity act = host.getActivity();
        String topic = AppLauncherHelper.normalize(rawTopic);
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(act);
        long now = System.currentTimeMillis();
        ChatStorage.Plan match = null;
        for (ChatStorage.Plan p : plans) {
            if (!p.isDaily() && p.at <= now) continue;
            String normTitle = AppLauncherHelper.normalize(p.title);
            if (topic.isEmpty() || normTitle.contains(topic) || topic.contains(normTitle)) {
                if (match == null || p.at < match.at) match = p;
            }
        }
        String nowClock = new SimpleDateFormat("HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date(now));
        if (match != null) {
            long diffMs = Math.max(0, match.at - now);
            long minsTotal = diffMs / 60_000L;
            long hrs = minsTotal / 60;
            long mins = minsTotal % 60;
            String rem = hrs > 0 ? hrs + " saat " + mins + " dakika" : mins + " dakika";
            String planTime = new SimpleDateFormat("HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date(match.at));
            host.onAssistantReply(
                    "Şu an saat " + nowClock + ". \"" + match.title + "\" planın saat " + planTime
                            + "'de — yaklaşık **" + rem + "** kaldı!",
                    "Plan Kontrolü", false);
        } else {
            String cleanTopic = rawTopic == null || rawTopic.trim().isEmpty() ? "Spor" : rawTopic.trim();
            awaitingPlanTopic = cleanTopic;
            host.onAssistantReply(
                    "Şu an saat " + nowClock + ", planlarında \"" + cleanTopic + "\" için kayıtlı bir hatırlatıcı yok.\n"
                            + "Saat kaçta ayarlayayım? (Örn: \"18:30\", \"her gün 19:00\" veya \"1 saat sonra\")",
                    "Plan Oluştur", SecureKeyStore.isHandsFreeEnabled(act));
        }
    }

    private void handleWallpaper(String source, String theme) {
        Activity act = host.getActivity();
        if ("live".equals(source)) {
            Bitmap bmp = RotaAccessibilityService.getLastScreenshotBitmap();
            if (bmp != null) {
                RotaLiveWallpaperService.saveBackdropBitmap(act, bmp);
            }
            boolean ok = RotaLiveWallpaperService.openLiveWallpaperPicker(act);
            host.onAssistantReply(ok
                            ? "Rota Canlı Duvar Kağıdı hazırlandı! Açılan ekranda 'Duvar kağıdı ayarla'ya dokunman yeterli."
                            : "Canlı duvar kağıdı seçici açılamadı.",
                    "Canlı Duvar Kağıdı", false);
            return;
        }
        if ("screen".equals(source)) {
            Bitmap bmp = RotaAccessibilityService.getLastScreenshotBitmap();
            if (bmp == null) {
                host.onAssistantReply("Ekran görüntüsü alınamadı; Erişilebilirlik izni açıksa önce ekranı açıp tekrar dene ya da galeriden seçebilirsin.", "Duvar Kağıdı", false);
                return;
            }
            confirmWallpaperBitmap(bmp, "Mevcut ekran görüntüsü duvar kağıdın yapılsın mı?");
            return;
        }
        if ("theme".equals(source)) {
            Bitmap bmp = AppLauncherHelper.generateThemeWallpaper(theme);
            confirmWallpaperBitmap(bmp, "Hazırlanan tema görseli duvar kağıdın yapılsın mı?");
            return;
        }
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
        host.onPickGalleryImageIntent(Intent.createChooser(pick, "Duvar kağıdı seç"));
        host.onAssistantReply("Galeriden duvar kağıdı yapmak istediğin fotoğrafı seç.", "Duvar Kağıdı", false);
    }

    public void confirmWallpaperBitmap(Bitmap bmp, String question) {
        Activity act = host.getActivity();
        pendingWallpaperBmp = bmp;
        if (SecureKeyStore.isHandsFreeEnabled(act)) {
            host.onRequestYesNoConfirmation(
                    question + " Evet mi hayır mı?",
                    () -> {
                        boolean ok = AppLauncherHelper.setWallpaperFromBitmap(act, bmp, true, true);
                        host.onAssistantReply(ok ? "Duvar kağıdın güncellendi!" : "Duvar kağıdı ayarlanamadı.", "Duvar Kağıdı", false);
                    },
                    () -> host.onAssistantReply("Duvar kağıdı değiştirilmedi.", "Duvar Kağıdı", false));
            return;
        }
        new AlertDialog.Builder(act)
                .setTitle("Duvar Kağıdı Ayarla")
                .setMessage(question)
                .setNegativeButton("İptal", null)
                .setNeutralButton("Sadece Ana Ekran", (d, w) -> {
                    boolean ok = AppLauncherHelper.setWallpaperFromBitmap(act, bmp, true, false);
                    host.onAssistantReply(ok ? "Ana ekran duvar kağıdın güncellendi!" : "Duvar kağıdı ayarlanamadı.", "Duvar Kağıdı", false);
                })
                .setPositiveButton("Ana + Kilit Ekranı", (d, w) -> {
                    boolean ok = AppLauncherHelper.setWallpaperFromBitmap(act, bmp, true, true);
                    host.onAssistantReply(ok ? "Ana ve kilit ekranı duvar kağıdın güncellendi!" : "Duvar kağıdı ayarlanamadı.", "Duvar Kağıdı", false);
                })
                .show();
    }

    private void handleDeviceControl(String cmd, String badge) {
        Activity act = host.getActivity();
        switch (cmd) {
            case "flashlight_on":
                host.onAssistantReply(MemeEngine.decorate(act, AppLauncherHelper.setTorch(act, true), "flashlight"), badge, false);
                break;
            case "flashlight_off":
                host.onAssistantReply(AppLauncherHelper.setTorch(act, false), badge, false);
                break;
            case "wifi_settings":
                AppLauncherHelper.openWifiSettings(act);
                host.onAssistantReply("Wi-Fi ayarları açılıyor.", badge, false);
                break;
            case "bluetooth_settings":
                AppLauncherHelper.openBluetoothSettings(act);
                host.onAssistantReply("Bluetooth ayarları açılıyor.", badge, false);
                break;
            case "open_camera":
                AppLauncherHelper.openCamera(act);
                host.onAssistantReply("Kamera açılıyor.", badge, false);
                break;
            case "volume_up":
            case "volume_down":
            case "mute": {
                AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int dir = "volume_up".equals(cmd) ? AudioManager.ADJUST_RAISE
                            : "volume_down".equals(cmd) ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_MUTE;
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
                    host.onAssistantReply("Ses seviyesi ayarlandı.", badge, false);
                }
                break;
            }
            case "go_home":
                if (RotaAccessibilityService.isRunning()) {
                    RotaAccessibilityService.getInstance().goHome();
                    host.onAssistantReply("Ana ekrana dönüldü.", badge, false);
                } else {
                    act.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
                }
                break;
            case "go_back":
                if (RotaAccessibilityService.isRunning()) {
                    RotaAccessibilityService.getInstance().goBack();
                    host.onAssistantReply("Geri gidildi.", badge, false);
                } else {
                    host.onAssistantReply("Geri tuşu için Erişilebilirlik izni gerekiyor.", badge, false);
                }
                break;
            default:
                host.onAssistantReply("Bilinmeyen kontrol: " + cmd, badge, false);
        }
    }

    private void handleUiAutomation(String cmd, String text, String badge) {
        RotaAccessibilityService svc = RotaAccessibilityService.getInstance();
        if (svc == null) {
            host.onAssistantReply(
                    "Bu ekranı kontrol edip içerik bulabilmem için 3 çizgili menüden (☰) \"Ekran & Uygulama Kontrolü (Erişilebilirlik)\" iznini açmalısın.",
                    badge, false);
            return;
        }
        if ("find_and_open".equals(cmd)) {
            svc.findAndOpenOnScreen(text, ok -> host.getActivity().runOnUiThread(() ->
                    host.onAssistantReply(ok
                                    ? "\"" + text + "\" ekranda bulundu ve açılıyor."
                                    : "\"" + text + "\" ekranda bulunamadı.",
                            "Ekran Kontrolü", false)));
            return;
        }
        boolean ok = false;
        if ("click_text".equals(cmd)) ok = svc.clickByText(text);
        else if ("skip_ad".equals(cmd)) ok = svc.skipAd();
        else if ("type_text".equals(cmd)) ok = svc.typeText(text);
        else if ("scroll_down".equals(cmd)) ok = svc.scroll(true);
        else if ("scroll_up".equals(cmd)) ok = svc.scroll(false);
        else if ("back".equals(cmd)) ok = svc.goBack();
        else if ("home".equals(cmd)) ok = svc.goHome();
        host.onAssistantReply(ok ? "Ekranda işlem uygulandı." : "Ekranda hedeflenen öğe bulunamadı.", "Ekran Kontrolü", false);
    }

    public void beginContactAction(String action, String target, String body) {
        Activity act = host.getActivity();
        pendingAction = action;
        pendingTarget = target == null ? "" : target.trim();
        pendingBody = body == null ? "" : body.trim();

        if (ContactHelper.looksLikePhone(pendingTarget)) {
            executeContactAction(action, pendingTarget, pendingTarget, pendingBody);
            return;
        }

        if (act.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingStage = "contacts";
            host.onRequestPermission(new String[]{Manifest.permission.READ_CONTACTS}, 103);
            return;
        }

        List<ContactHelper.ContactMatch> matches = ContactHelper.findMatches(act, pendingTarget);
        if (matches.size() == 1 || (matches.size() > 1 && SecureKeyStore.isHandsFreeEnabled(act))) {
            ContactHelper.ContactMatch m = matches.get(0);
            executeContactAction(action, m.name, m.phone, pendingBody);
        } else if (matches.size() > 1) {
            String[] labels = new String[matches.size()];
            for (int i = 0; i < matches.size(); i++) {
                labels[i] = matches.get(i).name + " (" + matches.get(i).phone + ")";
            }
            new AlertDialog.Builder(act)
                    .setTitle("Hangi kişiyi seçelim?")
                    .setItems(labels, (d, which) -> {
                        ContactHelper.ContactMatch m = matches.get(which);
                        executeContactAction(action, m.name, m.phone, pendingBody);
                    })
                    .setNegativeButton("İptal", null)
                    .show();
        } else {
            try {
                Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                host.onPickContactIntent(i);
                host.onAssistantReply("\"" + pendingTarget + "\" rehberde bulunamadı. Kişiyi seç.", "Rehber", false);
            } catch (Exception e) {
                host.onAssistantReply("Rehber açılamadı. Telefon numarasını doğrudan söyleyebilirsin.", "Hata", false);
            }
        }
    }

    public void executeContactAction(String action, String displayName, String phone, String body) {
        Activity act = host.getActivity();
        if ("whatsapp_message".equals(action)) {
            if (body.isEmpty()) {
                host.onAssistantReply("WhatsApp mesaj içeriği boş. Ne yazmamı istediğini söyle.", "WhatsApp", false);
                return;
            }
            if (SecureKeyStore.isHandsFreeEnabled(act)) {
                host.onRequestYesNoConfirmation(
                        displayName + " kişisine \"" + body + "\" mesajını WhatsApp'tan göndereceğim. Evet mi hayır mı?",
                        () -> openWhatsAppChat(displayName, phone, body),
                        () -> host.onAssistantReply("WhatsApp mesajı iptal edildi.", "WhatsApp", false));
                return;
            }
            new AlertDialog.Builder(act)
                    .setTitle("WhatsApp Mesaj Onayı")
                    .setMessage("Alıcı: " + displayName + " (" + phone + ")\n\nGönderilecek mesaj:\n\"" + body + "\"\n\nBunu göndereceğim, emin misin?")
                    .setNegativeButton("Vazgeç", (d, w) -> host.onAssistantReply("WhatsApp mesajı iptal edildi.", "WhatsApp", false))
                    .setPositiveButton("Eminim, Gönder", (d, w) -> openWhatsAppChat(displayName, phone, body))
                    .show();
            return;
        }

        if ("call_person".equals(action)) {
            if (act.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                pendingStage = "call";
                pendingTarget = phone;
                host.onRequestPermission(new String[]{Manifest.permission.CALL_PHONE}, 103);
                return;
            }
            try {
                act.startActivity(new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(phone))));
                host.onAssistantReply(displayName + " aranıyor…", "Arama", false);
            } catch (Exception e) {
                host.onAssistantReply("Arama başlatılamadı.", "Hata", false);
            }
            return;
        }

        if ("send_sms".equals(action)) {
            if (body.isEmpty()) {
                host.onAssistantReply("SMS metni boş.", "SMS", false);
                return;
            }
            if (SecureKeyStore.isHandsFreeEnabled(act)) {
                host.onRequestYesNoConfirmation(
                        displayName + " kişisine \"" + body + "\" SMS'ini göndereceğim. Evet mi hayır mı?",
                        () -> sendSmsNow(displayName, phone, body),
                        () -> host.onAssistantReply("SMS iptal edildi.", "SMS", false));
                return;
            }
            new AlertDialog.Builder(act)
                    .setTitle("SMS Gönderim Onayı")
                    .setMessage("Alıcı: " + displayName + " (" + phone + ")\n\nMesaj:\n\"" + body + "\"\n\nGöndermek istediğine emin misin?")
                    .setNegativeButton("Vazgeç", null)
                    .setPositiveButton("Eminim, Gönder", (d, w) -> sendSmsNow(displayName, phone, body))
                    .show();
        }
    }

    public void sendSmsNow(String displayName, String phone, String body) {
        Activity act = host.getActivity();
        if (act.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            pendingStage = "sms";
            pendingTarget = phone;
            pendingBody = body;
            host.onRequestPermission(new String[]{Manifest.permission.SEND_SMS}, 103);
            return;
        }
        try {
            android.telephony.SmsManager.getDefault().sendTextMessage(phone, null, body, null, null);
            host.onAssistantReply(displayName + " kişisine SMS gönderildi.", "SMS", false);
        } catch (Exception e) {
            host.onAssistantReply("SMS gönderilemedi: " + e.getMessage(), "Hata", false);
        }
    }

    private void openWhatsAppChat(String displayName, String phone, String body) {
        Activity act = host.getActivity();
        try {
            String digits = phone.replaceAll("\\D", "");
            if (digits.startsWith("00")) digits = digits.substring(2);
            else if (digits.startsWith("0")) digits = "90" + digits.substring(1);

            String url = "https://wa.me/" + digits + "?text=" + URLEncoder.encode(body, "UTF-8");
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);

            if (RotaAccessibilityService.isRunning()) {
                RotaAccessibilityService.getInstance().scheduleConfirmedWhatsAppSend();
                host.onAssistantReply(displayName + " için WhatsApp açılıyor ve mesaj gönderiliyor.", "WhatsApp", false);
            } else {
                host.onAssistantReply(displayName + " sohbeti mesaj hazır şekilde açıldı (otomatik Gönder için Erişilebilirlik iznini açabilirsin).", "WhatsApp", false);
            }
        } catch (Exception e) {
            host.onAssistantReply("WhatsApp açılamadı.", "Hata", false);
        }
    }

    public void scheduleReminder(String title, String whenIso, int minutesFromNow, String repeat) {
        Activity act = host.getActivity();
        try {
            long at;
            if (minutesFromNow > 0) {
                at = System.currentTimeMillis() + minutesFromNow * 60_000L;
            } else if (whenIso != null && !whenIso.trim().isEmpty()) {
                at = OffsetDateTime.parse(whenIso.trim()).toInstant().toEpochMilli();
            } else {
                host.onAssistantReply("Hatırlatma zamanını anlayamadım. Örneğin \"her gün 08:30'da ilaç hatırlat\" diyebilirsin.", "Planlarım", false);
                return;
            }
            if (at < System.currentTimeMillis() + 5000) {
                host.onAssistantReply("Hatırlatıcı zamanı geçmiş veya çok yakın.", "Planlarım", false);
                return;
            }
            if (Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pendingStage = "notification";
                pendingTarget = title;
                pendingBody = String.valueOf(at);
                pendingRepeat = repeat;
                host.onRequestPermission(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 103);
                return;
            }
            if (Build.VERSION.SDK_INT >= 31) {
                AlarmManager am = (AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
                if (am != null && !am.canScheduleExactAlarms()) {
                    act.startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + act.getPackageName())));
                    host.onAssistantReply("Tam saatinde bildirim verebilmem için Alarm & Hatırlatıcı iznini aç.", "İzin", false);
                    return;
                }
            }

            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(at);
            int id = (int) (System.currentTimeMillis() & 0x7fffffff);
            ChatStorage.Plan plan = new ChatStorage.Plan(
                    id, title, at, repeat, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
            ReminderReceiver.scheduleExactPlanAlarm(act, plan);
            ChatStorage.addOrUpdatePlan(act, plan);
            host.onPlansUpdated();

            String formatted = new SimpleDateFormat("dd MMM, HH:mm", Locale.forLanguageTag("tr-TR")).format(new Date(at));
            String prefix = plan.isDaily() ? "🔁 Her gün " : "";
            host.onAssistantReply(prefix + "hatırlatıcı kuruldu: " + title + " (" + formatted + ")", "Planlarım", false);
        } catch (Exception e) {
            host.onAssistantReply("Zamanı ayrıştıramadım.", "Planlarım", false);
        }
    }
}
