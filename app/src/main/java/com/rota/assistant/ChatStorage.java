package com.rota.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;

/** Manages multiple chat sessions and one-shot/daily recurring plans. */
public final class ChatStorage {
    private static final String PREFS = "rota_data_v2";
    private static final String KEY_SESSIONS = "chat_sessions";
    private static final String KEY_ACTIVE_ID = "active_session_id";
    private static final String KEY_PLANS = "plans";
    private static final String KEY_NOTES = "quick_notes";

    public static final String REPEAT_ONCE = "once";
    public static final String REPEAT_DAILY = "daily";

    public static final class Message {
        public final String role;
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
        public final String repeat; // "once" or "daily"
        public final int hour;
        public final int minute;

        public Plan(int id, String title, long at, String repeat, int hour, int minute) {
            this.id = id;
            this.title = title;
            this.at = at;
            this.repeat = repeat == null || repeat.isEmpty() ? REPEAT_ONCE : repeat;
            this.hour = hour;
            this.minute = minute;
        }

        public boolean isDaily() {
            return REPEAT_DAILY.equals(repeat);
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
                    s.title = t.length() > 30 ? t.substring(0, 30) + "…" : t;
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
                "Rota AI 3.0 hazır.\n\n• **Ekran Farkındalığı (Gemini Tarzı):** \"Ekrandaki yazıyı çevir\", \"Ekrandaki videoyu bul\" veya \"Ekranda ne var?\"\n• **Elsiz Mod:** Sesli onay (`Evet` / `Hayır`) ile ekrana dokunmadan mesaj gönder ve yönet\n• **Sistem & Medya:** Bluetooth bağla, şarkıyı değiştir/aç, VPN başlat, duvar kağıdı yap\n• **Her Gün Hatırlatıcı:** \"Her gün 08:30'da ilaç hatırlat\" gibi tekrarlı planlar kur",
                System.currentTimeMillis(),
                "Rota AI 3.0"));
        return s;
    }

    public static List<Plan> loadPlans(Context c) {
        List<Plan> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_PLANS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long at = o.optLong("at");
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(at);
                int h = o.has("hour") ? o.optInt("hour") : cal.get(Calendar.HOUR_OF_DAY);
                int m = o.has("minute") ? o.optInt("minute") : cal.get(Calendar.MINUTE);
                out.add(new Plan(
                        o.optInt("id"),
                        o.optString("title"),
                        at,
                        o.optString("repeat", REPEAT_ONCE),
                        h, m));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void addOrUpdatePlan(Context c, Plan plan) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_PLANS, "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optInt("id") != plan.id) next.put(o);
            }
            next.put(new JSONObject()
                    .put("id", plan.id)
                    .put("title", plan.title)
                    .put("at", plan.at)
                    .put("repeat", plan.repeat)
                    .put("hour", plan.hour)
                    .put("minute", plan.minute));
            prefs(c).edit().putString(KEY_PLANS, next.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static void deletePlan(Context c, int id) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent intent = new Intent(c, ReminderReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(
                        c, id, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
                if (pi != null) {
                    am.cancel(pi);
                    pi.cancel();
                }
            }
        } catch (Exception ignored) {}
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

    public static final class Note {
        public final String id;
        public final String text;
        public final long createdAt;
        public final int reminderId;
        public final boolean urgentInDay;
        public final long nextRemindAt;

        public Note(String id, String text, long createdAt, int reminderId, boolean urgentInDay, long nextRemindAt) {
            this.id = id;
            this.text = text;
            this.createdAt = createdAt;
            this.reminderId = reminderId;
            this.urgentInDay = urgentInDay;
            this.nextRemindAt = nextRemindAt;
        }
    }

    public static List<Note> loadNotes(Context c) {
        List<Note> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_NOTES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new Note(
                        o.optString("id"),
                        o.optString("text"),
                        o.optLong("at"),
                        o.optInt("remId", 0),
                        o.optBoolean("urgent", false),
                        o.optLong("nextAt", 0L)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static Note addNote(Context c, String text, boolean urgentInDay, long nextRemindAt) {
        if (text == null || text.trim().isEmpty()) return null;
        int remId = urgentInDay ? (600_000 + (int) (System.currentTimeMillis() & 0x3ffff)) : 0;
        Note created = new Note(
                UUID.randomUUID().toString(), text.trim(), System.currentTimeMillis(),
                remId, urgentInDay, nextRemindAt);
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_NOTES, "[]"));
            JSONArray next = new JSONArray();
            next.put(new JSONObject()
                    .put("id", created.id)
                    .put("text", created.text)
                    .put("at", created.createdAt)
                    .put("remId", created.reminderId)
                    .put("urgent", created.urgentInDay)
                    .put("nextAt", created.nextRemindAt));
            for (int i = 0; i < Math.min(arr.length(), 40); i++) {
                next.put(arr.get(i));
            }
            prefs(c).edit().putString(KEY_NOTES, next.toString()).apply();
        } catch (Exception ignored) {}
        return created;
    }

    public static void updateNoteSchedule(Context c, String noteId, boolean urgentInDay, int remId, long nextAt) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_NOTES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && noteId.equals(o.optString("id"))) {
                    o.put("urgent", urgentInDay);
                    o.put("remId", remId);
                    o.put("nextAt", nextAt);
                }
            }
            prefs(c).edit().putString(KEY_NOTES, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static void deleteNote(Context c, String id) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_NOTES, "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (id.equals(o.optString("id"))) {
                    int remId = o.optInt("remId", 0);
                    if (remId != 0) cancelAlarmById(c, remId);
                    continue;
                }
                next.put(o);
            }
            prefs(c).edit().putString(KEY_NOTES, next.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static void cancelAlarmById(Context c, int id) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent intent = new Intent(c, ReminderReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(
                        c, id, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
                if (pi != null) {
                    am.cancel(pi);
                    pi.cancel();
                }
            }
        } catch (Exception ignored) {}
    }
}
