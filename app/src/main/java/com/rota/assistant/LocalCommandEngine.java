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
 * Fast, offline Turkish NLU command parser.
 * Executes common commands immediately without waiting on network, and falls back to OnlineAiClient for free-form AI.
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
            if (q.contains("bluetooth") && q.contains("ayar")) {
                return new ParsedCommand("device_control", new JSONObject().put("action", "bluetooth_settings"));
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

            // In-app searches: "YouTube'da X ara", "YouTube'dan Tarkan aç", "Spotify'da X çal", "Google'da X ara"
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

            // WhatsApp message: "WhatsApp'tan Ahmet'e selam naber yaz/gönder"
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

            // Relative reminder: "10 dakika sonra ilacımı al hatırlat"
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
                        .put("minutes_from_now", mins));
            }

            // Clock-time reminder: "yarın 09:00'da ders çalışmayı hatırlat" or "saat 16:30'da toplantı hatırlat"
            Matcher remClock = Pattern.compile(
                    "^(?:(yarin)\\s+)?(?:saat\\s+)?(\\d{1,2})[:.](\\d{2})(?:'?[dt][ae])?\\s+(.+?)\\s*(?:hatirlat|hatirlatici kur)$")
                    .matcher(q);
            if (remClock.find()) {
                boolean tomorrow = remClock.group(1) != null;
                int h = Math.min(23, Integer.parseInt(remClock.group(2)));
                int m = Math.min(59, Integer.parseInt(remClock.group(3)));
                String title = preserveTurkishQuery(trimmed, remClock.group(4).trim());
                if (title.isEmpty()) title = "Hatırlatma";
                ZoneId zone = ZoneId.systemDefault();
                LocalDate date = LocalDate.now(zone);
                ZonedDateTime targetDt = ZonedDateTime.of(date, LocalTime.of(h, m), zone);
                if (tomorrow || !targetDt.isAfter(ZonedDateTime.now(zone))) {
                    targetDt = targetDt.plusDays(1);
                }
                return new ParsedCommand("set_reminder", new JSONObject()
                        .put("title", title)
                        .put("when_iso", targetDt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)));
            }

            // Timer: "5 dakika zamanlayıcı kur"
            Matcher timerM = Pattern.compile("^(\\d+)\\s*(saniye|sn|dakika|dk)\\s*(?:zamanlayici|sayac)\\s*(?:kur|baslat)?$").matcher(q);
            if (timerM.find()) {
                int val = Integer.parseInt(timerM.group(1));
                int secs = timerM.group(2).startsWith("dak") || timerM.group(2).equals("dk") ? val * 60 : val;
                return new ParsedCommand("set_timer", new JSONObject().put("seconds", secs).put("label", "Rota Zamanlayıcı"));
            }

            // Alarm: "saat 07:30 alarm kur"
            Matcher alarmM = Pattern.compile("(\\d{1,2})[:.](\\d{2}).*alarm").matcher(q);
            if (alarmM.find()) {
                int h = Math.min(23, Integer.parseInt(alarmM.group(1)));
                int m = Math.min(59, Integer.parseInt(alarmM.group(2)));
                return new ParsedCommand("set_alarm", new JSONObject().put("hour", h).put("minute", m).put("label", "Rota Alarmı"));
            }

            // Phone call: "Ahmet'i ara"
            Matcher callM = Pattern.compile("^(.+?)(?:'?[yiıuü])?\\s+(?:telefonla\\s+)?ara$").matcher(q);
            if (callM.find() && !q.contains("youtube") && !q.contains("google") && !q.contains("spotify")
                    && !q.contains("whatsapp") && !q.contains("harita") && !q.contains("play")) {
                String target = callM.group(1).trim();
                if (!target.isEmpty()) {
                    return new ParsedCommand("call_person", new JSONObject().put("target", target));
                }
            }

            // Open any app or game: "PUBG aç", "WhatsApp uygulamasını başlat", "Brawl Stars oyununa gir"
            if (q.matches("^.+\\b(ac|baslat|gir)\\b$")) {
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

    /** Maps a normalized substring back to the original Turkish-accented tokens from the raw input. */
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
