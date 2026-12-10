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
 * Multi-provider Online AI Client using OkHttp.
 * Supports Google Gemini, OpenAI, Groq, and Custom OpenAI-compatible endpoints with tool calling.
 */
public final class OnlineAiClient {
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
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

    public void ask(List<ChatStorage.Message> history, String localTime, String installedAppsSample, Callback callback) {
        IO.execute(() -> {
            try {
                String provider = SecureKeyStore.getProvider(context);
                String key = SecureKeyStore.readApiKey(context);
                String model = SecureKeyStore.getModel(context);
                String customUrl = SecureKeyStore.getCustomUrl(context);

                if (!SecureKeyStore.PROVIDER_CUSTOM.equals(provider) && key.isEmpty()) {
                    callback.onResult(new Result(
                            "Çevrimiçi AI için Ayarlar'dan bir API anahtarı eklemelisin (Gemini veya Groq ücretsiz anahtar alabilirsin).",
                            "", "", true));
                    return;
                }
                if (SecureKeyStore.PROVIDER_CUSTOM.equals(provider) && customUrl.isEmpty()) {
                    callback.onResult(new Result(
                            "Özel AI sunucu adresi (URL) boş. Ayarlar'dan kontrol et.",
                            "", "", true));
                    return;
                }

                String sysPrompt = buildSystemPrompt(localTime, installedAppsSample);
                Result res = SecureKeyStore.PROVIDER_GEMINI.equals(provider)
                        ? callGemini(key, model, sysPrompt, history)
                        : callOpenAiCompatible(provider, key, model, customUrl, sysPrompt, history);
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

    public void testConnection(String provider, String apiKey, String model, String customUrl, Callback callback) {
        IO.execute(() -> {
            try {
                String useModel = (model == null || model.trim().isEmpty())
                        ? SecureKeyStore.defaultModelFor(provider) : model.trim();
                List<ChatStorage.Message> ping = java.util.Collections.singletonList(
                        new ChatStorage.Message("user", "Sadece 'Bağlantı başarılı' yaz.", System.currentTimeMillis(), ""));
                Result res = SecureKeyStore.PROVIDER_GEMINI.equals(provider)
                        ? callGemini(apiKey.trim(), useModel, "Kısa Türkçe yanıt ver.", ping)
                        : callOpenAiCompatible(provider, apiKey.trim(), useModel, customUrl.trim(), "Kısa Türkçe yanıt ver.", ping);
                callback.onResult(res);
            } catch (Exception e) {
                callback.onResult(new Result("Hata: " + e.getMessage(), "", "", true));
            }
        });
    }

    private String buildSystemPrompt(String localTime, String installedAppsSample) {
        boolean acc = RotaAccessibilityService.isRunning();
        return "Sen Rota'sın: Türkçe konuşan, modern, hızlı ve akıllı Android telefon asistanı. "
                + "Şu anki yerel zaman: " + localTime + ". "
                + "Erişilebilirlik (uygulama içi dokunma/yazma/kaydırma) durumu: " + (acc ? "AKTİF" : "KAPALI") + ". "
                + "Telefondaki bazı yüklü uygulama/oyun örnekleri: " + installedAppsSample + ". "
                + "Kurallar:\n"
                + "1) Kısa, net ve doğal Türkçe yanıt ver.\n"
                + "2) Kullanıcı uygulama/oyun açmak, YouTube/Spotify/Google/Harita/Play Store'da arama yapmak, WhatsApp mesajı hazırlamak, telefon araması yapmak, SMS göndermek, hatırlatıcı/alarm/zamanlayıcı kurmak, el feneri/ayarlar açmak veya açık uygulamada tıklama/yazma/kaydırma yapmak isterse uygun aracı (tool) çağır.\n"
                + "3) WhatsApp mesajı veya SMS için kişi adı ve mesaj metni gerekliyse ikisini de doldur; metin belirsizse respond_to_user ile kısaca sor.\n"
                + "4) Hatırlatıcılarda mümkünse minutes_from_now veya ISO-8601 when_iso değerini doğru hesapla.\n"
                + "5) Yapamadığın bir şey varsa dürüstçe söyle, uydurma.";
    }

    private Result callGemini(String key, String model, String sysPrompt, List<ChatStorage.Message> history) throws Exception {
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
            // Gemini requires conversation history to start with a user turn
            if (contents.length() == 0 && !"user".equals(role)) continue;
            if (role.equals(lastRole) && contents.length() > 0) {
                JSONObject prev = contents.getJSONObject(contents.length() - 1);
                JSONArray prevParts = prev.getJSONArray("parts");
                String prevText = prevParts.getJSONObject(0).optString("text", "");
                prevParts.getJSONObject(0).put("text", prevText + "\n" + m.content);
            } else {
                contents.put(new JSONObject()
                        .put("role", role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", m.content))));
                lastRole = role;
            }
        }
        root.put("contents", contents);

        JSONArray decls = new JSONArray();
        for (ToolDef td : toolDefs()) {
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

    private Result callOpenAiCompatible(String provider, String key, String model, String customUrl,
                                        String sysPrompt, List<ChatStorage.Message> history) throws Exception {
        String url;
        if (SecureKeyStore.PROVIDER_GROQ.equals(provider)) {
            url = "https://api.groq.com/openai/v1/chat/completions";
        } else if (SecureKeyStore.PROVIDER_CUSTOM.equals(provider)) {
            url = customUrl;
        } else {
            url = "https://api.openai.com/v1/chat/completions";
        }

        JSONObject root = new JSONObject();
        root.put("model", model);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
        int start = Math.max(0, history.size() - 14);
        for (int i = start; i < history.size(); i++) {
            ChatStorage.Message m = history.get(i);
            msgs.put(new JSONObject()
                    .put("role", "user".equals(m.role) ? "user" : "assistant")
                    .put("content", m.content));
        }
        root.put("messages", msgs);

        JSONArray tools = new JSONArray();
        for (ToolDef td : toolDefs()) {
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
                        "Kullanıcıya kısa Türkçe yanıt ver veya eksik bilgi sor.",
                        new String[]{"message"}, new String[]{"string"},
                        new String[]{"Kullanıcıya gösterilecek yanıt"}, new String[]{"message"}),
                new ToolDef("open_app",
                        "Telefonda yüklü herhangi bir uygulamayı veya oyunu aç.",
                        new String[]{"app_name"}, new String[]{"string"},
                        new String[]{"Uygulama veya oyun adı (örn: WhatsApp, PUBG, YouTube, Brawl Stars)"}, new String[]{"app_name"}),
                new ToolDef("search_in_app",
                        "YouTube, Spotify, Google, Chrome, Haritalar, Play Store veya başka bir uygulamada arama yap.",
                        new String[]{"app_name", "query"}, new String[]{"string", "string"},
                        new String[]{"Uygulama adı", "Aranacak kelime veya cümle"}, new String[]{"app_name", "query"}),
                new ToolDef("whatsapp_message",
                        "WhatsApp'tan bir kişiye mesaj hazırla (önce kullanıcıdan onay istenir).",
                        new String[]{"target", "message"}, new String[]{"string", "string"},
                        new String[]{"Kişi adı veya telefon numarası", "Gönderilecek mesaj metni"}, new String[]{"target", "message"}),
                new ToolDef("call_person",
                        "Normal telefon araması başlat.",
                        new String[]{"target"}, new String[]{"string"},
                        new String[]{"Aranacak kişi adı veya telefon numarası"}, new String[]{"target"}),
                new ToolDef("send_sms",
                        "SMS mesajı gönder (önce kullanıcıdan onay istenir).",
                        new String[]{"target", "message"}, new String[]{"string", "string"},
                        new String[]{"Kişi adı veya telefon numarası", "SMS metni"}, new String[]{"target", "message"}),
                new ToolDef("set_reminder",
                        "Planlarım listesine bildirim hatırlatıcısı kur.",
                        new String[]{"title", "when_iso", "minutes_from_now"}, new String[]{"string", "string", "integer"},
                        new String[]{"Hatırlatma başlığı", "Varsa ISO-8601 tarih saat (örn: 2026-12-10T15:30:00+03:00)", "Varsa kaç dakika sonra kurulacağı"},
                        new String[]{"title"}),
                new ToolDef("set_alarm",
                        "Telefon saat uygulamasına alarm kur.",
                        new String[]{"hour", "minute", "label"}, new String[]{"integer", "integer", "string"},
                        new String[]{"Saat (0-23)", "Dakika (0-59)", "Alarm etiketi"}, new String[]{"hour", "minute"}),
                new ToolDef("set_timer",
                        "Geri sayım zamanlayıcı kur.",
                        new String[]{"seconds", "label"}, new String[]{"integer", "string"},
                        new String[]{"Toplam saniye", "Etiket"}, new String[]{"seconds"}),
                new ToolDef("device_control",
                        "Cihaz kontrolü yap: flashlight_on, flashlight_off, wifi_settings, bluetooth_settings, open_camera, volume_up, volume_down, mute, go_home, go_back.",
                        new String[]{"action"}, new String[]{"string"},
                        new String[]{"Kontrol komutu"}, new String[]{"action"}),
                new ToolDef("ui_automate",
                        "Açık olan uygulama veya oyunun ekranında etkileşim yap (Erişilebilirlik açıksa): click_text, type_text, scroll_down, scroll_up, back, home.",
                        new String[]{"command", "text"}, new String[]{"string", "string"},
                        new String[]{"Komut: click_text, type_text, scroll_down, scroll_up, back, home", "Tıklanacak veya yazılacak metin"},
                        new String[]{"command"})
        };
    }
}
