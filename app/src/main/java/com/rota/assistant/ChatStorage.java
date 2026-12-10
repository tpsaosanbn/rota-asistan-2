package com.rota.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Manages multiple chat sessions and scheduled plans/reminders. */
public final class ChatStorage {
    private static final String PREFS = "rota_data_v2";
    private static final String KEY_SESSIONS = "chat_sessions";
    private static final String KEY_ACTIVE_ID = "active_session_id";
    private static final String KEY_PLANS = "plans";

    public static final class Message {
        public final String role; // "user" or "assistant"
        public final String content;
        public final long timestamp;
        public final String badge;

        public Message(String role, String content, long timestamp, String badge) {
            this.role = role;
            this.content = content;
            this.timestamp = timestamp;
            this.badge = badge == null ? "" : badge;
        }
    }

    public static final class Session {
        public final String id;
        public String title;
        public long updatedAt;
        public final List<Message> messages = new ArrayList<>();

        public Session(String id, String title, long updatedAt) {
            this.id = id;
            this.title = title;
            this.updatedAt = updatedAt;
        }
    }

    public static final class Plan {
        public final int id;
        public final String title;
        public final long at;

        public Plan(int id, String title, long at) {
            this.id = id;
            this.title = title;
            this.at = at;
        }
    }

    private ChatStorage() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Session> loadSessions(Context c) {
        List<Session> list = new ArrayList<>();
        try {
            String raw = prefs(c).getString(KEY_SESSIONS, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Session s = new Session(
                        o.optString("id", UUID.randomUUID().toString()),
                        o.optString("title", "Yeni Sohbet"),
                        o.optLong("updatedAt", System.currentTimeMillis()));
                JSONArray msgs = o.optJSONArray("messages");
                if (msgs != null) {
                    for (int j = 0; j < msgs.length(); j++) {
                        JSONObject m = msgs.optJSONObject(j);
                        if (m == null) continue;
                        s.messages.add(new Message(
                                m.optString("role", "assistant"),
                                m.optString("content", ""),
                                m.optLong("ts", System.currentTimeMillis()),
                                m.optString("badge", "")));
                    }
                }
                list.add(s);
            }
        } catch (Exception ignored) {}
        if (list.isEmpty()) {
            Session first = createWelcomeSession();
            list.add(first);
            saveSessions(c, list);
            setActiveSessionId(c, first.id);
        }
        return list;
    }

    public static void saveSessions(Context c, List<Session> list) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(list.size(), 30); i++) {
                Session s = list.get(i);
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("title", s.title);
                o.put("updatedAt", s.updatedAt);
                JSONArray msgs = new JSONArray();
                int start = Math.max(0, s.messages.size() - 80);
                for (int j = start; j < s.messages.size(); j++) {
                    Message m = s.messages.get(j);
                    msgs.put(new JSONObject()
                            .put("role", m.role)
                            .put("content", m.content)
                            .put("ts", m.timestamp)
                            .put("badge", m.badge));
                }
                o.put("messages", msgs);
                arr.put(o);
            }
            prefs(c).edit().putString(KEY_SESSIONS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static String getActiveSessionId(Context c) {
        return prefs(c).getString(KEY_ACTIVE_ID, "");
    }

    public static void setActiveSessionId(Context c, String id) {
        prefs(c).edit().putString(KEY_ACTIVE_ID, id).apply();
    }

    public static Session getOrCreateActiveSession(Context c) {
        List<Session> all = loadSessions(c);
        String activeId = getActiveSessionId(c);
        for (Session s : all) {
            if (s.id.equals(activeId)) return s;
        }
        setActiveSessionId(c, all.get(0).id);
        return all.get(0);
    }

    public static Session createNewSession(Context c) {
        List<Session> all = loadSessions(c);
        Session s = createWelcomeSession();
        all.add(0, s);
        saveSessions(c, all);
        setActiveSessionId(c, s.id);
        return s;
    }

    public static void deleteSession(Context c, String id) {
        List<Session> all = loadSessions(c);
        all.removeIf(s -> s.id.equals(id));
        if (all.isEmpty()) {
            all.add(createWelcomeSession());
        }
        saveSessions(c, all);
        if (id.equals(getActiveSessionId(c))) {
            setActiveSessionId(c, all.get(0).id);
        }
    }

    public static void appendMessage(Context c, String sessionId, Message msg) {
        List<Session> all = loadSessions(c);
        for (int i = 0; i < all.size(); i++) {
            Session s = all.get(i);
            if (s.id.equals(sessionId)) {
                s.messages.add(msg);
                s.updatedAt = System.currentTimeMillis();
                if ("user".equals(msg.role) && "Yeni Sohbet".equals(s.title)) {
                    String t = msg.content.trim();
                    s.title = t.length() > 28 ? t.substring(0, 28) + "…" : t;
                }
                if (i > 0) {
                    all.remove(i);
                    all.add(0, s);
                }
                saveSessions(c, all);
                return;
            }
        }
    }

    private static Session createWelcomeSession() {
        Session s = new Session(UUID.randomUUID().toString(), "Yeni Sohbet", System.currentTimeMillis());
        s.messages.add(new Message(
                "assistant",
                "Merhaba! Ben Rota AI.\n\n• Telefonundaki tüm uygulama ve oyunları açabilirim (\"PUBG aç\", \"YouTube'da müzik ara\")\n• WhatsApp mesajı veya SMS hazırlayıp onayını alarak gönderebilirim\n• Hatırlatıcı, alarm ve zamanlayıcı kurabilirim\n• \"Hey Rota\" veya \"Uyan\" diyerek kilit ekranında bile beni çağırabilirsin!\n\nBaşlamak için yaz veya mikrofona dokun.",
                System.currentTimeMillis(),
                "Rota AI 2.0"));
        return s;
    }

    public static List<Plan> loadPlans(Context c) {
        List<Plan> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_PLANS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new Plan(o.optInt("id"), o.optString("title"), o.optLong("at")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void addPlan(Context c, int id, String title, long at) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_PLANS, "[]"));
            arr.put(new JSONObject().put("id", id).put("title", title).put("at", at));
            prefs(c).edit().putString(KEY_PLANS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static void deletePlan(Context c, int id) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_PLANS, "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optInt("id") != id) next.put(o);
            }
            prefs(c).edit().putString(KEY_PLANS, next.toString()).apply();
        } catch (Exception ignored) {}
    }
}
