package com.rota.assistant;

import org.json.JSONObject;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fast Turkish offline NLU parser handling system controls, media, Bluetooth, VPN,
 * wallpaper, daily/once reminders, screen actions, and apps/games before network AI.
 */
public final class LocalCommandEngine {
    public static final class ParsedCommand {
        public final String action;
        public final JSONObject args;

        public ParsedCommand(String action, JSONObject args) {
            this.action = action;
            this.args = args;
        }
    }

    private LocalCommandEngine() {}

    public static ParsedCommand tryParse(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        String q = normalize(trimmed);
        if (q.isEmpty()) return null;

        try {
            // Hands-Free mode toggle
            if (q.contains("elsiz mod") || q.contains("eller serbest")) {
                boolean off = q.contains("kapat") || q.contains("cik") || q.contains("durdur");
                return new ParsedCommand("hands_free_mode", new JSONObject().put("enabled", !off));
            }

            // Humor mode toggle & Meme fun commands
            if (q.contains("mizah mod") || q.contains("espri mod")) {
                boolean off = q.contains("kapat") || q.contains("cik");
                return new ParsedCommand("humor_mode", new JSONObject().put("enabled", !off));
            }
            if (q.contains("yazi tura") || q.contains("yazi mi tura mi")) {
                return new ParsedCommand("respond_to_user", new JSONObject().put("message", MemeEngine.flipCoin()));
            }
            Matcher rngM = Pattern.compile("(\\d+)\\s*(?:ile|ve)\\s*(\\d+)\\s*arasi.*sayi").matcher(q);
            if (rngM.find()) {
                int a = Integer.parseInt(rngM.group(1));
                int b = Integer.parseInt(rngM.group(2));
                return new ParsedCommand("respond_to_user", new JSONObject().put("message", MemeEngine.randomNumber(a, b)));
            }
            if (q.contains("saka yap") || q.contains("espri yap") || q.contains("bana moral ver")
                    || q.equals("gunun sozu") || q.equals("sikildim") || q.contains("bu yol cikmiyor mu")) {
                String msg = q.contains("gunun sozu") ? MemeEngine.randomTicker() : MemeEngine.randomJokeOrMoral();
                return new ParsedCommand("respond_to_user", new JSONObject().put("message", msg));
            }

            // Plan Countdown / Smart Create: "spora gitmem ne kadar kaldı", "saat kaç spora ne kadar kaldı"
            if (q.contains("ne kadar kaldi") || q.contains("ne kadar var")) {
                String cleaned = q.replaceAll("\\b(saat|kac|ne|kadar|kaldi|var|gitmeme|gitmem|yapmama|icmeme|olmasina|benim|rota|hey)\\b", " ")
                        .replaceAll("\\s+", " ").trim();
                String topic = cleaned.isEmpty() ? "plan" : preserveTurkishQuery(trimmed, cleaned);
                return new ParsedCommand("check_or_create_plan", new JSONObject().put("topic", topic));
            }

            // Urgent / Normal Quick Notes
            Matcher urgentNoteM = Pattern.compile("^(?:onemli\\s+not\\s+al|sesli\\s+not\\s+al|hatirlatmali\\s+not\\s+al)\\s*[:\\-]?\\s+(.+)$").matcher(q);
            if (urgentNoteM.find()) {
                String noteText = preserveTurkishQuery(trimmed, urgentNoteM.group(1).trim());
                return new ParsedCommand("add_note", new JSONObject().put("text", noteText).put("important", true));
            }
            Matcher noteM = Pattern.compile("^(?:not\\s+al|not\\s+ekle|bunu\\s+not\\s+et)\\s*[:\\-]?\\s+(.+)$").matcher(q);
            if (noteM.find()) {
                String noteText = preserveTurkishQuery(trimmed, noteM.group(1).trim());
                return new ParsedCommand("add_note", new JSONObject().put("text", noteText).put("important", false));
            }
            if (q.equals("notlarim") || q.equals("notlari goster")) {
                return new ParsedCommand("show_plans", new JSONObject());
            }

            // Smart Routines: Focus, Game, Sleep
            if (q.contains("odak mod") || q.contains("ders mod") || q.contains("pomodoro")) {
                return new ParsedCommand("run_routine", new JSONObject().put("routine", "focus"));
            }
            if (q.contains("oyun mod")) {
                return new ParsedCommand("run_routine", new JSONObject().put("routine", "game"));
            }
            if (q.contains("uyku rutin") || q.contains("gece mod") || q.equals("iyi geceler rota")) {
                return new ParsedCommand("run_routine", new JSONObject().put("routine", "sleep"));
            }

            // Instant offline Math calculator: "250 çarpı 18", "1500 + 350", "1200 bölü 4"
            String mathRes = tryEvaluateMath(q);
            if (mathRes != null) {
                return new ParsedCommand("respond_to_user", new JSONObject().put("message", mathRes));
            }

            // Skip Ad / Like on active screen
            if (q.contains("reklami atla") || q.equals("reklam atla")) {
                return new ParsedCommand("ui_automate", new JSONObject().put("command", "skip_ad"));
            }
            if (q.equals("videoyu begen") || q.equals("bunu begen")) {
                return new ParsedCommand("ui_automate", new JSONObject().put("command", "click_text").put("text", "beğen"));
            }

            // Simple system queries
            if (q.equals("saat kac") || q.equals("saat ne")) {
                return new ParsedCommand("local_time", new JSONObject());
            }
            if (q.contains("bugun tarih") || q.equals("tarih ne") || q.equals("bugun gunlerden ne")) {
                return new ParsedCommand("local_date", new JSONObject());
            }
            if (q.equals("planlarim") || q.equals("planlarimi goster") || q.equals("hatirlaticilarim")) {
                return new ParsedCommand("show_plans", new JSONObject());
            }
            if (q.equals("sohbetler") || q.equals("gecmis sohbetler")) {
                return new ParsedCommand("show_chats", new JSONObject());
            }
            if (q.equals("ayarlar") || q.equals("rota ayarlari")) {
                return new ParsedCommand("show_settings", new JSONObject());
            }
            if (q.equals("uygulamalar") || q.equals("oyunlar") || q.equals("uygulamalari goster")) {
                return new ParsedCommand("show_apps", new JSONObject());
            }

            // Screen translate / describe (needs Online AI + Screen context, let it route to OnlineAI unless handled as screen_action)
            if (q.contains("ekrandaki") && (q.contains("bul") || q.contains("tikla") || q.contains("ac"))) {
                Matcher scrFind = Pattern.compile("ekrandaki\\s+(.+?)\\s+(?:videosunu\\s+|videoyu\\s+|butonunu\\s+)?(bul|tikla|ac)$").matcher(q);
                if (scrFind.find()) {
                    String target = preserveTurkishQuery(trimmed, scrFind.group(1).replaceAll("\\b(bana|su|o|videoyu|yaziyi)\\b", "").trim());
                    if (!target.isEmpty() && !q.contains("cevir")) {
                        return new ParsedCommand("ui_automate", new JSONObject()
                                .put("command", "find_and_open")
                                .put("text", target));
                    }
                }
            }

            // Live & Static Wallpaper commands
            if (q.contains("duvar kagid")) {
                if (q.contains("canli") || q.contains("hareketli")) {
                    return new ParsedCommand("set_wallpaper", new JSONObject().put("source", "live"));
                }
                if (q.contains("ekran") || q.contains("bunu") || q.contains("sunu")) {
                    return new ParsedCommand("set_wallpaper", new JSONObject().put("source", "screen"));
                }
                if (q.contains("uzay") || q.contains("kirmizi") || q.contains("mavi") || q.contains("mor")
                        || q.contains("altin") || q.contains("yesil") || q.contains("neon")) {
                    return new ParsedCommand("set_wallpaper", new JSONObject()
                            .put("source", "theme")
                            .put("theme", trimmed));
                }
                return new ParsedCommand("set_wallpaper", new JSONObject().put("source", "gallery"));
            }

            // Multi-step cross-app Agent tasks: "TikTok'a gir ve en son kim mesaj atmış bak ve söyle"
            if ((q.contains("gir") || q.contains("ac"))
                    && (q.contains("bak") || q.contains("oku") || q.contains("kim") || q.contains("soyle") || q.contains("mesaj atmis"))) {
                return new ParsedCommand("start_agent_task", new JSONObject().put("goal", trimmed));
            }

            // VPN launch & connect
            if (q.contains("vpn") || (q.contains("warp") && (q.contains("baglan") || q.contains("baslat") || q.contains("ac")))) {
                String hint = q.contains("warp") ? "warp" : q.contains("proton") ? "proton" : q.contains("nord") ? "nord" : "";
                return new ParsedCommand("vpn_connect", new JSONObject().put("app_name", hint));
            }

            // Bluetooth connect
            if (q.contains("bluetooth") || q.contains("blutut") || q.contains("blutoot")) {
                String dev = q.replaceAll(".*\\b(bluetooth|blutut|blutoot)(?:'?[ae]|a)?\\s*", "")
                        .replaceAll("\\b(baglan|ac|cihazina|cihaza)\\b", "")
                        .trim();
                return new ParsedCommand("bluetooth_connect", new JSONObject().put("device_name", dev));
            }

            // Media / Song control
            if (q.contains("sarkiyi degistir") || q.contains("sonraki sarki") || q.contains("siradaki sarki")
                    || q.contains("muzigi degistir") || q.contains("sarkiyi gec")) {
                return new ParsedCommand("media_control", new JSONObject().put("command", "next"));
            }
            if (q.contains("onceki sarki") || q.contains("onceki muzik")) {
                return new ParsedCommand("media_control", new JSONObject().put("command", "previous"));
            }
            if (q.contains("sarkiyi durdur") || q.contains("muzigi durdur")) {
                return new ParsedCommand("media_control", new JSONObject().put("command", "pause"));
            }
            if (q.equals("sarkiyi ac") || q.equals("muzigi ac") || q.contains("muzigi devam")) {
                return new ParsedCommand("media_control", new JSONObject().put("command", "play"));
            }
            Matcher songM = Pattern.compile("^(.+?)\\s+(?:sarkisini|sarkiyi|parcasini)\\s+(?:ac|cal|oynat)$").matcher(q);
            if (songM.find()) {
                String song = preserveTurkishQuery(trimmed, songM.group(1).trim());
                return new ParsedCommand("media_control", new JSONObject()
                        .put("command", "play_song")
                        .put("song_query", song));
            }

            // Flashlight & device controls
            if (q.contains("fener") && (q.contains("ac") || q.contains("yak"))) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "flashlight_on"));
            }
            if (q.contains("fener") && (q.contains("kapat") || q.contains("sondur"))) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "flashlight_off"));
            }
            if (q.contains("wifi") && q.contains("ayar")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "wifi_settings"));
            }
            if (q.equals("kamerayi ac") || q.equals("kamera ac")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "open_camera"));
            }
            if (q.equals("sesi ac") || q.equals("sesi artir")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "volume_up"));
            }
            if (q.equals("sesi kis") || q.equals("sesi azalt")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "volume_down"));
            }
            if (q.equals("ana ekrana don") || q.equals("ana ekran")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "go_home"));
            }
            if (q.equals("geri git") || q.equals("geri don")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "go_back"));
            }

            // Accessibility UI controls
            if (q.equals("asagi kaydir") || q.equals("asagi in")) {
                return new ParsedCommand("ui_automate", new JSONObject().put("command", "scroll_down"));
            }
            if (q.equals("yukari kaydir") || q.equals("yukari cik")) {
                return new ParsedCommand("ui_automate", new JSONObject().put("command", "scroll_up"));
            }
            Matcher clickM = Pattern.compile("^ekranda\\s+(.+?)\\s+(tikla|bas)$").matcher(q);
            if (clickM.find()) {
                return new ParsedCommand("ui_automate", new JSONObject()
                        .put("command", "click_text")
                        .put("text", clickM.group(1)));
            }

            // In-app searches: "YouTube'da X ara", "Spotify'dan Duman çal"
            Matcher searchM = Pattern.compile(
                    "^(youtube|yutup|spotify|google|chrome|haritalar|harita|play\\s*store|google\\s*play|instagram|tiktok|trendyol|netflix)(?:'?[dt][ae]n?|\\s+da|\\s+de|\\s+dan|\\s+den|\\s+icinde)?\\s+(.+?)\\s+(ara|bul|cal|ac|izle)$",
                    Pattern.CASE_INSENSITIVE)
                    .matcher(q);
            if (searchM.find()) {
                String app = searchM.group(1);
                String normQuery = searchM.group(2).trim();
                String origQuery = preserveTurkishQuery(trimmed, normQuery);
                return new ParsedCommand("search_in_app", new JSONObject()
                        .put("app_name", app)
                        .put("query", origQuery));
            }

            // WhatsApp message
            Matcher wpM = Pattern.compile(
                    "^(?:whatsapp|vatsap|watsap|wp)(?:'?[dt][ae]n|\\s+tan|\\s+dan)?\\s+([^'\\s]+(?:\\s+[^'\\s]+)?)'?(?:ye|ya|e|a|na|ne)\\s+(.+?)(?:\\s+(?:yaz|gonder|ilet|yolla|mesaj at))?$")
                    .matcher(q);
            if (wpM.find() && (q.contains("yaz") || q.contains("gonder") || q.contains("mesaj") || q.contains("yolla") || q.contains("ilet"))) {
                String target = preserveTurkishQuery(trimmed, wpM.group(1).trim());
                String msg = preserveTurkishQuery(trimmed, wpM.group(2).trim());
                if (!target.isEmpty() && !msg.isEmpty()) {
                    return new ParsedCommand("whatsapp_message", new JSONObject()
                            .put("target", target)
                            .put("message", msg));
                }
            }

            // Daily recurring reminder: "her gün saat 08:30'da ilaç içmeyi hatırlat" or "bana 21:00 için her gün hatırlatıcı koy"
            if (q.contains("her gun") && (q.contains("hatirlat") || q.contains("hatirlatici"))) {
                Matcher hm = Pattern.compile("(\\d{1,2})[:.](\\d{2})").matcher(q);
                if (hm.find()) {
                    int h = Math.min(23, Integer.parseInt(hm.group(1)));
                    int m = Math.min(59, Integer.parseInt(hm.group(2)));
                    String cleaned = q.replaceAll("(\\d{1,2})[:.](\\d{2})(?:'?[dt][ae]|\\s+icin)?", "")
                            .replaceAll("\\b(bana|her|gun|saat|icin|hatirlat|hatirlatici|koy|kur|ekle)\\b", "")
                            .replaceAll("\\s+", " ").trim();
                    String title = cleaned.isEmpty() ? "Günlük Hatırlatma" : preserveTurkishQuery(trimmed, cleaned);
                    ZoneId zone = ZoneId.systemDefault();
                    ZonedDateTime targetDt = ZonedDateTime.of(LocalDate.now(zone), LocalTime.of(h, m), zone);
                    if (!targetDt.isAfter(ZonedDateTime.now(zone))) {
                        targetDt = targetDt.plusDays(1);
                    }
                    return new ParsedCommand("set_reminder", new JSONObject()
                            .put("title", title)
                            .put("when_iso", targetDt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                            .put("repeat", ChatStorage.REPEAT_DAILY));
                }
            }

            // Relative reminder
            Matcher remMin = Pattern.compile(
                    "^(\\d+)\\s*(dakika|dk|saat)\\s+sonra\\s+(.+?)\\s*(?:hatirlat|hatirlatici kur|hatirlatici)?$")
                    .matcher(q);
            if (remMin.find() && q.contains("hatirlat")) {
                int num = Integer.parseInt(remMin.group(1));
                int mins = remMin.group(2).startsWith("saat") ? num * 60 : num;
                String title = preserveTurkishQuery(trimmed, remMin.group(3).trim());
                if (title.isEmpty()) title = "Hatırlatma";
                return new ParsedCommand("set_reminder", new JSONObject()
                        .put("title", title)
                        .put("minutes_from_now", mins)
                        .put("repeat", ChatStorage.REPEAT_ONCE));
            }

            // Clock-time reminder
            Matcher remClock = Pattern.compile(
                    "^(?:(yarin)\\s+)?(?:saat\\s+)?(\\d{1,2})[:.](\\d{2})(?:'?[dt][ae]|\\s+icin)?\\s+(.+?)\\s*(?:hatirlat|hatirlatici kur|hatirlatici koy)$")
                    .matcher(q);
            if (remClock.find()) {
                boolean tomorrow = remClock.group(1) != null;
                int h = Math.min(23, Integer.parseInt(remClock.group(2)));
                int m = Math.min(59, Integer.parseInt(remClock.group(3)));
                String title = preserveTurkishQuery(trimmed, remClock.group(4).trim());
                if (title.isEmpty()) title = "Hatırlatma";
                ZoneId zone = ZoneId.systemDefault();
                ZonedDateTime targetDt = ZonedDateTime.of(LocalDate.now(zone), LocalTime.of(h, m), zone);
                if (tomorrow || !targetDt.isAfter(ZonedDateTime.now(zone))) {
                    targetDt = targetDt.plusDays(1);
                }
                return new ParsedCommand("set_reminder", new JSONObject()
                        .put("title", title)
                        .put("when_iso", targetDt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                        .put("repeat", ChatStorage.REPEAT_ONCE));
            }

            // Timer
            Matcher timerM = Pattern.compile("^(\\d+)\\s*(saniye|sn|dakika|dk)\\s*(?:zamanlayici|sayac)\\s*(?:kur|baslat)?$").matcher(q);
            if (timerM.find()) {
                int val = Integer.parseInt(timerM.group(1));
                int secs = timerM.group(2).startsWith("dak") || timerM.group(2).equals("dk") ? val * 60 : val;
                return new ParsedCommand("set_timer", new JSONObject().put("seconds", secs).put("label", "Rota Zamanlayıcı"));
            }

            // Alarm
            Matcher alarmM = Pattern.compile("(\\d{1,2})[:.](\\d{2}).*alarm").matcher(q);
            if (alarmM.find()) {
                int h = Math.min(23, Integer.parseInt(alarmM.group(1)));
                int m = Math.min(59, Integer.parseInt(alarmM.group(2)));
                return new ParsedCommand("set_alarm", new JSONObject().put("hour", h).put("minute", m).put("label", "Rota Alarmı"));
            }

            // Phone call
            Matcher callM = Pattern.compile("^(.+?)(?:'?[yiıuü])?\\s+(?:telefonla\\s+)?ara$").matcher(q);
            if (callM.find() && !q.contains("youtube") && !q.contains("google") && !q.contains("spotify")
                    && !q.contains("whatsapp") && !q.contains("harita") && !q.contains("play") && !q.contains("ekran")) {
                String target = callM.group(1).trim();
                if (!target.isEmpty()) {
                    return new ParsedCommand("call_person", new JSONObject().put("target", target));
                }
            }

            // Open any app or game (must not swallow screen/translate/multi-step commands)
            if (q.matches("^.+\\b(ac|baslat|gir)\\b$") && !q.contains("ekran") && !q.contains("cevir")
                    && !q.contains("bak") && !q.contains("soyle") && !q.contains("oku")) {
                String app = q.replaceAll("\\b(ac|baslat|gir|uygulamayi|uygulamasini|uygulamasina|oyunu|oyununu|oyununa|oyuna|lutfen)\\b", "")
                        .replaceAll("['’](i|yi|yu|u|ni|nu|a|e|ya|ye|na|ne)$", "")
                        .trim();
                if (!app.isEmpty() && !app.contains("fener")) {
                    return new ParsedCommand("open_app", new JSONObject().put("app_name", app));
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String preserveTurkishQuery(String original, String normSlice) {
        if (normSlice == null || normSlice.isEmpty()) return "";
        String[] origWords = original.trim().split("\\s+");
        String[] sliceWords = normSlice.trim().split("\\s+");
        if (origWords.length == 0 || sliceWords.length == 0) return normSlice;
        String firstTarget = sliceWords[0];
        for (int i = 0; i <= origWords.length - sliceWords.length; i++) {
            String cand = normalize(origWords[i]).replaceAll("[^a-z0-9]", "");
            if (cand.contains(firstTarget.replaceAll("[^a-z0-9]", ""))) {
                boolean allMatch = true;
                for (int j = 0; j < sliceWords.length; j++) {
                    String ow = normalize(origWords[i + j]).replaceAll("[^a-z0-9]", "");
                    String sw = sliceWords[j].replaceAll("[^a-z0-9]", "");
                    if (!ow.contains(sw) && !sw.contains(ow)) {
                        allMatch = false;
                        break;
                    }
                }
                if (allMatch) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = 0; j < sliceWords.length; j++) {
                        if (j > 0) sb.append(' ');
                        sb.append(origWords[i + j]);
                    }
                    return sb.toString().replaceAll("['’](ye|ya|e|a|na|ne|yi|yu|i|u|de|da|te|ta)$", "");
                }
            }
        }
        return normSlice;
    }

    private static String tryEvaluateMath(String q) {
        try {
            String expr = q.replace("kac eder", "").replace("kac yapar", "").replace("kac", "")
                    .replace("arti", "+").replace("topla", "+")
                    .replace("eksi", "-").replace("cikar", "-")
                    .replace("carpi", "*").replace("kere", "*")
                    .replace("bolu", "/").replaceAll("\\s+", " ").trim();
            Matcher m = Pattern.compile("^(-?\\d+(?:[.,]\\d+)?)\\s*([+\\-*/x])\\s*(-?\\d+(?:[.,]\\d+)?)$").matcher(expr);
            if (!m.find()) return null;
            double a = Double.parseDouble(m.group(1).replace(',', '.'));
            String op = m.group(2);
            double b = Double.parseDouble(m.group(3).replace(',', '.'));
            double res;
            if ("+".equals(op)) res = a + b;
            else if ("-".equals(op)) res = a - b;
            else if ("*".equals(op) || "x".equals(op)) res = a * b;
            else if ("/".equals(op)) {
                if (b == 0) return "Sıfıra bölünmez kral, evreni çökertmeyelim.";
                res = a / b;
            } else return null;
            String formatted = (res == Math.floor(res) && !Double.isInfinite(res))
                    ? String.valueOf((long) res)
                    : String.format(Locale.US, "%.2f", res);
            return "🧮 Sonuç: " + formatted;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String normalize(String s) {
        return s.toLowerCase(new Locale("tr", "TR"))
                .replace('ı', 'i')
                .replace('ğ', 'g')
                .replace('ü', 'u')
                .replace('ş', 's')
                .replace('ö', 'o')
                .replace('ç', 'c')
                .replaceAll("\\s+", " ")
                .trim();
    }
}
