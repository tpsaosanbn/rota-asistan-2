package com.rota.assistant;

import android.content.Context;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Multi-provider Online AI Client with Multimodal Screen Vision + Full Android Tool Calling.
 * Supports Google Gemini, OpenAI, Groq, and Custom OpenAI-compatible endpoints.
 */
public final class OnlineAiClient {
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build();

    public interface Callback {
        void onResult(Result result);
    }

    public static final class Result {
        public final String text;
        public final String action;
        public final String arguments;
        public final boolean isError;

        public Result(String text, String action, String arguments, boolean isError) {
            this.text = text == null ? "" : text;
            this.action = action == null ? "" : action;
            this.arguments = arguments == null ? "{}" : arguments;
            this.isError = isError;
        }
    }

    private final Context context;

    public OnlineAiClient(Context context) {
        this.context = context.getApplicationContext();
    }

    public void ask(List<ChatStorage.Message> history, String localTime, String installedAppsSample,
                    String screenContextText, String screenshotBase64, Callback callback) {
        IO.execute(() -> {
            try {
                String provider = SecureKeyStore.getProvider(context);
                String key = SecureKeyStore.readApiKey(context);
                String model = SecureKeyStore.getModel(context);
                String customUrl = SecureKeyStore.getCustomUrl(context);

                if (!SecureKeyStore.PROVIDER_CUSTOM.equals(provider) && key.isEmpty()) {
                    callback.onResult(new Result(
                            "Çevrimiçi AI için Ayarlar'dan API anahtarı eklemelisin (Gemini veya Groq ücretsiz anahtar alabilirsin).",
                            "", "", true));
                    return;
                }
                if (SecureKeyStore.PROVIDER_CUSTOM.equals(provider) && customUrl.isEmpty()) {
                    callback.onResult(new Result(
                            "Özel AI sunucu adresi (URL) boş. Ayarlar'dan kontrol et.",
                            "", "", true));
                    return;
                }

                String sysPrompt = buildSystemPrompt(localTime, installedAppsSample, screenContextText);
                Result res = SecureKeyStore.PROVIDER_GEMINI.equals(provider)
                        ? callGeminiWithTools(key, model, sysPrompt, history, screenContextText, screenshotBase64, toolDefs())
                        : callOpenAiWithTools(provider, key, model, customUrl, sysPrompt, history, screenContextText, screenshotBase64, toolDefs());
                callback.onResult(res);
            } catch (SocketTimeoutException te) {
                callback.onResult(new Result(
                        "Yapay zekâ zamanında yanıt vermedi (zaman aşımı). İnterneti kontrol edip tekrar dene.",
                        "", "", true));
            } catch (Exception e) {
                String msg = e.getMessage();
                callback.onResult(new Result(
                        msg != null && !msg.isEmpty() ? msg : "Bağlantı kurulamadı. İnternet ve AI ayarlarını kontrol et.",
                        "", "", true));
            }
        });
    }

    public void planNextAgentStep(String goal, List<String> stepLog, String screenContextText,
                                  String screenshotBase64, Callback callback) {
        IO.execute(() -> {
            try {
                String provider = SecureKeyStore.getProvider(context);
                String key = SecureKeyStore.readApiKey(context);
                String model = SecureKeyStore.getModel(context);
                String customUrl = SecureKeyStore.getCustomUrl(context);

                String sys = "Sen Android UI Otomasyon Ajanısın. Kullanıcının hedefi: \"" + goal + "\".\n"
                        + "Şimdiye kadarki adımlar:\n" + String.join("\n", stepLog) + "\n"
                        + "Mevcut ekranı incele ve hedefe ulaşmak için TEK bir sonraki adımı seç:\n"
                        + "- Hedef uygulamaya henüz girilmediyse: open_app(app_name)\n"
                        + "- Ekrandaki bir butona/mesaja/sekneye basılacaksa: click_text(text)\n"
                        + "- Arama/yazma kutusuna yazılacaksa: type_text(text)\n"
                        + "- Aşağı/yukarı kaydırmak gerekiyorsa: scroll(direction='down'|'up')\n"
                        + "- Geri dönülecekse: back()\n"
                        + "- İstenen bilgi ekranda görünüyorsa veya görev tamamlandıysa: finish(answer='Kullanıcıya söylenecek net Türkçe yanıt').\n"
                        + "Mesaj silme veya izinsiz mesaj gönderme yapma; sadece oku ve gezin.";

                List<ChatStorage.Message> turn = java.util.Collections.singletonList(
                        new ChatStorage.Message("user", "Hedef: " + goal + "\nMevcut Ekran:\n" + screenContextText,
                                System.currentTimeMillis(), ""));

                Result res = callAgentModel(provider, key, model, customUrl, sys, turn, screenshotBase64);
                callback.onResult(res);
            } catch (Exception e) {
                callback.onResult(new Result("Ajan adımı başarısız: " + e.getMessage(), "", "", true));
            }
        });
    }

    private Result callAgentModel(String provider, String key, String model, String customUrl,
                                  String sysPrompt, List<ChatStorage.Message> turn, String screenshotBase64) throws Exception {
        ToolDef[] agentTools = new ToolDef[]{
                new ToolDef("open_app", "Hedef uygulamayı aç.", new String[]{"app_name"}, new String[]{"string"}, new String[]{"Uygulama adı"}, new String[]{"app_name"}),
                new ToolDef("click_text", "Ekrandaki görünen metne veya butona tıkla.", new String[]{"text"}, new String[]{"string"}, new String[]{"Tıklanacak öğe metni"}, new String[]{"text"}),
                new ToolDef("type_text", "Aktif metin kutusuna yaz.", new String[]{"text"}, new String[]{"string"}, new String[]{"Yazılacak metin"}, new String[]{"text"}),
                new ToolDef("scroll", "Ekranı kaydır.", new String[]{"direction"}, new String[]{"string"}, new String[]{"down veya up"}, new String[]{"direction"}),
                new ToolDef("back", "Geri tuşuna bas.", new String[]{}, new String[]{}, new String[]{}, new String[]{}),
                new ToolDef("finish", "Görev tamamlandığında kullanıcıya cevabı ver.", new String[]{"answer"}, new String[]{"string"}, new String[]{"Türkçe yanıt"}, new String[]{"answer"})
        };
        if (SecureKeyStore.PROVIDER_GEMINI.equals(provider)) {
            return callGeminiWithTools(key, model, sysPrompt, turn, "", screenshotBase64, agentTools);
        }
        return callOpenAiWithTools(provider, key, model, customUrl, sysPrompt, turn, "", screenshotBase64, agentTools);
    }

    public void testConnection(String provider, String apiKey, String model, String customUrl, Callback callback) {
        IO.execute(() -> {
            try {
                String useModel = (model == null || model.trim().isEmpty())
                        ? SecureKeyStore.defaultModelFor(provider) : model.trim();
                List<ChatStorage.Message> ping = java.util.Collections.singletonList(
                        new ChatStorage.Message("user", "Sadece 'Bağlantı başarılı' yaz.", System.currentTimeMillis(), ""));
                Result res = SecureKeyStore.PROVIDER_GEMINI.equals(provider)
                        ? callGeminiWithTools(apiKey.trim(), useModel, "Kısa Türkçe yanıt ver.", ping, "", "", toolDefs())
                        : callOpenAiWithTools(provider, apiKey.trim(), useModel, customUrl.trim(),
                                "Kısa Türkçe yanıt ver.", ping, "", "", toolDefs());
                callback.onResult(res);
            } catch (Exception e) {
                callback.onResult(new Result("Hata: " + e.getMessage(), "", "", true));
            }
        });
    }

    private String buildSystemPrompt(String localTime, String installedAppsSample, String screenContextText) {
        boolean acc = RotaAccessibilityService.isRunning();
        boolean handsFree = SecureKeyStore.isHandsFreeEnabled(context);
        boolean humor = SecureKeyStore.isHumorEnabled(context);
        return "Sen Rota OS 5.0'sın: Türkçe konuşan, her komutu anlayan, son derece akıllı Android asistanı. "
                + "Şu anki yerel zaman: " + localTime + ". "
                + "Erişilebilirlik (ekran okuma, tıklama, kaydırma, çok adımlı görev): " + (acc ? "AKTİF" : "KAPALI") + ". "
                + "Elsiz Mod: " + (handsFree ? "AÇIK" : "KAPALI") + ". "
                + "Kişilik Modu: " + (humor
                    ? "MİZAH & MEME MODU AÇIK (Güncel Türk internet mizahına hakim, esprili ama işi hızla çözen tonda konuş)."
                    : "CİDDİ MOD (Kısa, profesyonel ve net Türkçe konuş).") + " "
                + "Yüklü bazı uygulama/oyunlar: " + installedAppsSample + ". "
                + (screenContextText != null && !screenContextText.isEmpty()
                    ? "\nKullanıcının şu an baktığı ekrandan alınan bölge verileri:\n" + screenContextText + "\n"
                    : "")
                + "Kurallar:\n"
                + "1) Kısa, net, doğal Türkçe yanıt ver.\n"
                + "2) SEÇİCİ EKRAN ÇEVİRİSİ: Kullanıcı 'ekrandaki metni çevir' dediğinde TÜM ekranı veya saat/pil/menü butonlarını/zaten Türkçe arayüzü çevirme! Ekranı tara, yalnızca yabancı dildeki asıl içerik bölgesini (gönderi, altyazı, makale, mesaj) seçip çevir ve hangi bölgede olduğunu (ör. 'Orta kısımdaki gönderi:') kısaca yaz.\n"
                + "3) DOĞRUDAN ÇEVİRİ: Kullanıcı 'yarın eve gideceğim bunu İngilizceye çevir' gibi bir cümle verirse doğrudan çeviriyi yap ve söyle.\n"
                + "4) ÇOK ADIMLI GÖREVLER: Kullanıcı başka bir uygulamanın içine girip bir şeye bakmanı isterse (ör. 'TikTok'a gir en son kim mesaj atmış bak ve söyle'), start_agent_task(goal=...) aracını çağır.\n"
                + "5) PLAN SORGUSU: 'Spora gitmem ne kadar kaldı' gibi bir soru sorulursa check_or_create_plan(topic=...) aracını çağır.\n"
                + "6) 'Her gün saat HH:MM' hatırlatıcılarında repeat='daily' kullan; 'canlı duvar kağıdı' için set_wallpaper(source='live') kullan.\n"
                + "7) WhatsApp/SMS için alıcı ve mesaj belirgin olmalı; eksikse kısaca sor.";
    }

    private Result callGeminiWithTools(String key, String model, String sysPrompt, List<ChatStorage.Message> history,
                                       String screenContextText, String screenshotBase64, ToolDef[] activeTools) throws Exception {
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + key;

        JSONObject root = new JSONObject();
        root.put("systemInstruction", new JSONObject()
                .put("parts", new JSONArray().put(new JSONObject().put("text", sysPrompt))));

        JSONArray contents = new JSONArray();
        int start = Math.max(0, history.size() - 14);
        String lastRole = "";
        for (int i = start; i < history.size(); i++) {
            ChatStorage.Message m = history.get(i);
            if (m.content == null || m.content.trim().isEmpty()) continue;
            String role = "user".equals(m.role) ? "user" : "model";
            if (contents.length() == 0 && !"user".equals(role)) continue;

            boolean isLastUser = (i == history.size() - 1) && "user".equals(role);
            if (role.equals(lastRole) && contents.length() > 0) {
                JSONObject prev = contents.getJSONObject(contents.length() - 1);
                JSONArray prevParts = prev.getJSONArray("parts");
                String prevText = prevParts.getJSONObject(0).optString("text", "");
                prevParts.getJSONObject(0).put("text", prevText + "\n" + m.content);
                if (isLastUser && screenshotBase64 != null && !screenshotBase64.isEmpty()) {
                    prevParts.put(new JSONObject().put("inlineData",
                            new JSONObject().put("mimeType", "image/jpeg").put("data", screenshotBase64)));
                }
            } else {
                JSONArray parts = new JSONArray();
                String textPayload = m.content;
                if (isLastUser && screenContextText != null && !screenContextText.isEmpty()) {
                    textPayload = m.content + "\n\n[Aktif Ekran Verisi]\n" + screenContextText;
                }
                parts.put(new JSONObject().put("text", textPayload));
                if (isLastUser && screenshotBase64 != null && !screenshotBase64.isEmpty()) {
                    parts.put(new JSONObject().put("inlineData",
                            new JSONObject().put("mimeType", "image/jpeg").put("data", screenshotBase64)));
                }
                contents.put(new JSONObject().put("role", role).put("parts", parts));
                lastRole = role;
            }
        }
        root.put("contents", contents);

        JSONArray decls = new JSONArray();
        for (ToolDef td : activeTools) {
            decls.put(td.toGeminiSchema());
        }
        root.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", decls)));

        Request req = new Request.Builder()
                .url(url)
                .post(RequestBody.create(root.toString(), JSON_MEDIA))
                .build();

        try (Response resp = HTTP.newCall(req).execute()) {
            String raw = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) {
                throw new IllegalStateException(mapHttpError("Gemini", resp.code(), raw));
            }
            JSONObject json = new JSONObject(raw);
            JSONArray candidates = json.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                return new Result("AI boş yanıt döndürdü.", "", "", true);
            }
            JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
            if (content == null) return new Result("Yanıt okunamadı.", "", "", true);
            JSONArray parts = content.optJSONArray("parts");
            if (parts == null) return new Result("Yanıt içeriği boş.", "", "", true);

            StringBuilder textOut = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                if (part.has("functionCall")) {
                    JSONObject fc = part.getJSONObject("functionCall");
                    String name = fc.optString("name", "");
                    JSONObject args = fc.optJSONObject("args");
                    return new Result("", name, args == null ? "{}" : args.toString(), false);
                }
                if (part.has("text")) {
                    textOut.append(part.optString("text", ""));
                }
            }
            String out = textOut.toString().trim();
            return new Result(out.isEmpty() ? "Anladım." : out, "", "", false);
        }
    }

    private Result callOpenAiWithTools(String provider, String key, String model, String customUrl,
                                       String sysPrompt, List<ChatStorage.Message> history,
                                       String screenContextText, String screenshotBase64, ToolDef[] activeTools) throws Exception {
        String url;
        if (SecureKeyStore.PROVIDER_GROQ.equals(provider)) {
            url = "https://api.groq.com/openai/v1/chat/completions";
        } else if (SecureKeyStore.PROVIDER_CUSTOM.equals(provider)) {
            url = customUrl;
        } else {
            url = "https://api.openai.com/v1/chat/completions";
        }

        boolean supportsVision = SecureKeyStore.PROVIDER_OPENAI.equals(provider) && screenshotBase64 != null && !screenshotBase64.isEmpty();

        JSONObject root = new JSONObject();
        root.put("model", model);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
        int start = Math.max(0, history.size() - 14);
        for (int i = start; i < history.size(); i++) {
            ChatStorage.Message m = history.get(i);
            if (m.content == null || m.content.trim().isEmpty()) continue;
            String role = "user".equals(m.role) ? "user" : "assistant";
            boolean isLastUser = (i == history.size() - 1) && "user".equals(role);
            if (isLastUser && supportsVision) {
                JSONArray contentArr = new JSONArray();
                String textPayload = screenContextText != null && !screenContextText.isEmpty()
                        ? m.content + "\n\n[Aktif Ekran Verisi]\n" + screenContextText : m.content;
                contentArr.put(new JSONObject().put("type", "text").put("text", textPayload));
                contentArr.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + screenshotBase64)));
                msgs.put(new JSONObject().put("role", role).put("content", contentArr));
            } else {
                String textPayload = isLastUser && screenContextText != null && !screenContextText.isEmpty()
                        ? m.content + "\n\n[Aktif Ekran Verisi]\n" + screenContextText : m.content;
                msgs.put(new JSONObject().put("role", role).put("content", textPayload));
            }
        }
        root.put("messages", msgs);

        JSONArray tools = new JSONArray();
        for (ToolDef td : activeTools) {
            tools.put(td.toOpenAiSchema());
        }
        root.put("tools", tools);
        root.put("tool_choice", "auto");

        Request.Builder rb = new Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json; charset=utf-8")
                .post(RequestBody.create(root.toString(), JSON_MEDIA));
        if (!key.isEmpty()) {
            rb.addHeader("Authorization", "Bearer " + key);
        }

        try (Response resp = HTTP.newCall(rb.build()).execute()) {
            String raw = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) {
                throw new IllegalStateException(mapHttpError(provider, resp.code(), raw));
            }
            JSONObject json = new JSONObject(raw);
            JSONArray choices = json.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                return new Result("AI yanıt döndürmedi.", "", "", true);
            }
            JSONObject message = choices.getJSONObject(0).optJSONObject("message");
            if (message == null) return new Result("Yanıt mesajı boş.", "", "", true);

            JSONArray toolCalls = message.optJSONArray("tool_calls");
            if (toolCalls != null && toolCalls.length() > 0) {
                JSONObject fn = toolCalls.getJSONObject(0).optJSONObject("function");
                if (fn != null) {
                    return new Result("", fn.optString("name", ""), fn.optString("arguments", "{}"), false);
                }
            }
            String content = message.optString("content", "").trim();
            return new Result(content.isEmpty() ? "Anladım." : content, "", "", false);
        }
    }

    private String mapHttpError(String provider, int code, String body) {
        String detail = "";
        try {
            JSONObject err = new JSONObject(body).optJSONObject("error");
            if (err != null) detail = err.optString("message", "");
        } catch (Exception ignored) {}

        if (code == 401 || code == 403) {
            return provider + " API anahtarı geçersiz veya yetkisiz (" + code + "). Ayarlar'dan kontrol et.";
        }
        if (code == 404) {
            return provider + " modeli bulunamadı (" + code + "). Ayarlar'dan model adını kontrol et.";
        }
        if (code == 429) {
            return provider + " istek limitine/kotasına ulaşıldı (429). Biraz sonra tekrar dene.";
        }
        return provider + " hatası (" + code + ")" + (detail.isEmpty() ? "" : ": " + detail);
    }

    private static final class ToolDef {
        final String name;
        final String desc;
        final String[] keys;
        final String[] types;
        final String[] descs;
        final String[] required;

        ToolDef(String name, String desc, String[] keys, String[] types, String[] descs, String[] required) {
            this.name = name;
            this.desc = desc;
            this.keys = keys;
            this.types = types;
            this.descs = descs;
            this.required = required;
        }

        JSONObject toGeminiSchema() throws Exception {
            JSONObject props = new JSONObject();
            for (int i = 0; i < keys.length; i++) {
                props.put(keys[i], new JSONObject()
                        .put("type", types[i].toUpperCase())
                        .put("description", descs[i]));
            }
            JSONArray req = new JSONArray();
            for (String r : required) req.put(r);
            return new JSONObject()
                    .put("name", name)
                    .put("description", desc)
                    .put("parameters", new JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", props)
                            .put("required", req));
        }

        JSONObject toOpenAiSchema() throws Exception {
            JSONObject props = new JSONObject();
            for (int i = 0; i < keys.length; i++) {
                props.put(keys[i], new JSONObject()
                        .put("type", types[i])
                        .put("description", descs[i]));
            }
            JSONArray req = new JSONArray();
            for (String r : required) req.put(r);
            return new JSONObject()
                    .put("type", "function")
                    .put("function", new JSONObject()
                            .put("name", name)
                            .put("description", desc)
                            .put("parameters", new JSONObject()
                                    .put("type", "object")
                                    .put("properties", props)
                                    .put("required", req)));
        }
    }

    private ToolDef[] toolDefs() {
        return new ToolDef[]{
                new ToolDef("respond_to_user",
                        "Kullanıcıya kısa Türkçe yanıt, ekran çevirisi veya özet ver.",
                        new String[]{"message"}, new String[]{"string"},
                        new String[]{"Kullanıcıya gösterilecek Türkçe yanıt"}, new String[]{"message"}),
                new ToolDef("open_app",
                        "Telefonda yüklü herhangi bir uygulamayı veya oyunu aç.",
                        new String[]{"app_name"}, new String[]{"string"},
                        new String[]{"Uygulama veya oyun adı"}, new String[]{"app_name"}),
                new ToolDef("search_in_app",
                        "YouTube, Spotify, Google, Chrome, Haritalar, Play Store veya başka bir uygulamada arama yap.",
                        new String[]{"app_name", "query"}, new String[]{"string", "string"},
                        new String[]{"Uygulama adı", "Aranacak kelime"}, new String[]{"app_name", "query"}),
                new ToolDef("media_control",
                        "Müzik çal veya şarkıyı değiştir: play_song, next, previous, pause, play, toggle.",
                        new String[]{"command", "song_query"}, new String[]{"string", "string"},
                        new String[]{"play_song, next, previous, pause, play, toggle", "play_song ise şarkı/sanatçı adı"},
                        new String[]{"command"}),
                new ToolDef("bluetooth_connect",
                        "Bluetooth ayarlarını aç ve varsa belirtilen cihaza bağlan.",
                        new String[]{"device_name"}, new String[]{"string"},
                        new String[]{"Opsiyonel cihaz adı (örn: AirPods, JBL)"}, new String[]{}),
                new ToolDef("vpn_connect",
                        "Telefondaki VPN uygulamasını aç ve bağlantıyı başlat.",
                        new String[]{"app_name"}, new String[]{"string"},
                        new String[]{"Opsiyonel VPN uygulama adı (örn: WARP, ProtonVPN)"}, new String[]{}),
                new ToolDef("set_wallpaper",
                        "Duvar kağıdı ayarla: source='screen' (aktif ekran), 'live' (canlı duvar kağıdı), 'gallery' (galeriden seç), 'theme' (renk/tema).",
                        new String[]{"source", "theme"}, new String[]{"string", "string"},
                        new String[]{"screen, live, gallery veya theme", "theme ise tema açıklaması"},
                        new String[]{"source"}),
                new ToolDef("check_or_create_plan",
                        "Kullanıcının planlarında bir konu (ör. spor, ders, ilaç) için ne kadar kaldığını kontrol et; yoksa ayarlamak için sor.",
                        new String[]{"topic"}, new String[]{"string"},
                        new String[]{"Aranacak plan konusu"}, new String[]{"topic"}),
                new ToolDef("start_agent_task",
                        "Birden fazla ekran veya uygulama arası adım gerektiren görevleri (ör. TikTok'a gir en son mesaja bak ve söyle) otonom yürüt.",
                        new String[]{"goal"}, new String[]{"string"},
                        new String[]{"Kullanıcının tam görevi"}, new String[]{"goal"}),
                new ToolDef("add_note",
                        "Kullanıcının hızlı notunu kaydet; important=true ise gün içinde yüksek sesli hatırlatma kur.",
                        new String[]{"text", "important"}, new String[]{"string", "boolean"},
                        new String[]{"Kaydedilecek not metni", "Önemli / gün içi sesli hatırlatma mı"}, new String[]{"text"}),
                new ToolDef("whatsapp_message",
                        "WhatsApp'tan bir kişiye mesaj hazırla (onay alınır; Elsiz Modda sesle Evet/Hayır sorulur).",
                        new String[]{"target", "message"}, new String[]{"string", "string"},
                        new String[]{"Kişi adı veya numara", "Mesaj metni"}, new String[]{"target", "message"}),
                new ToolDef("call_person",
                        "Telefon araması başlat.",
                        new String[]{"target"}, new String[]{"string"},
                        new String[]{"Kişi adı veya numara"}, new String[]{"target"}),
                new ToolDef("send_sms",
                        "SMS mesajı gönder (onay istenir).",
                        new String[]{"target", "message"}, new String[]{"string", "string"},
                        new String[]{"Kişi adı veya numara", "SMS metni"}, new String[]{"target", "message"}),
                new ToolDef("set_reminder",
                        "Planlarım listesine tek seferlik veya her gün tekrarlı bildirim hatırlatıcısı kur.",
                        new String[]{"title", "when_iso", "minutes_from_now", "repeat"},
                        new String[]{"string", "string", "integer", "string"},
                        new String[]{"Hatırlatma başlığı", "ISO-8601 tarih saat", "Kaç dakika sonra", "once veya daily (her gün için daily)"},
                        new String[]{"title"}),
                new ToolDef("set_alarm",
                        "Saat uygulamasına alarm kur.",
                        new String[]{"hour", "minute", "label"}, new String[]{"integer", "integer", "string"},
                        new String[]{"Saat (0-23)", "Dakika (0-59)", "Etiket"}, new String[]{"hour", "minute"}),
                new ToolDef("set_timer",
                        "Zamanlayıcı kur.",
                        new String[]{"seconds", "label"}, new String[]{"integer", "string"},
                        new String[]{"Saniye", "Etiket"}, new String[]{"seconds"}),
                new ToolDef("hands_free_mode",
                        "Elsiz modu aç veya kapat.",
                        new String[]{"enabled"}, new String[]{"boolean"},
                        new String[]{"true ise açar, false ise kapatır"}, new String[]{"enabled"}),
                new ToolDef("run_routine",
                        "Hazır akıllı rutin çalıştır: focus (25 dk odak/ders), game (oyun modu), sleep (uyku/gece rutini).",
                        new String[]{"routine"}, new String[]{"string"},
                        new String[]{"focus, game veya sleep"}, new String[]{"routine"}),
                new ToolDef("device_control",
                        "Cihaz kontrolü: flashlight_on, flashlight_off, wifi_settings, bluetooth_settings, open_camera, volume_up, volume_down, mute, go_home, go_back.",
                        new String[]{"action"}, new String[]{"string"},
                        new String[]{"Kontrol komutu"}, new String[]{"action"}),
                new ToolDef("ui_automate",
                        "Açık ekranda işlem yap: click_text, find_and_open (video/öğe ara ve tıkla), skip_ad (reklamı atla), type_text, scroll_down, scroll_up, back, home.",
                        new String[]{"command", "text"}, new String[]{"string", "string"},
                        new String[]{"Komut", "Tıklanacak/bulunacak/yazılacak metin"}, new String[]{"command"})
        };
    }
}
