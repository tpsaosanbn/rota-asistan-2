package com.rota.assistant;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Resolves phonebook contacts by name with Turkish normalization. */
public final class ContactHelper {
    public static final class ContactMatch {
        public final String name;
        public final String phone;

        public ContactMatch(String name, String phone) {
            this.name = name;
            this.phone = phone;
        }
    }

    private ContactHelper() {}

    public static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(new Locale("tr", "TR"))
                .replace('ı', 'i')
                .replace('ğ', 'g')
                .replace('ü', 'u')
                .replace('ş', 's')
                .replace('ö', 'o')
                .replace('ç', 'c')
                .replaceAll("[^a-z0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static boolean looksLikePhone(String s) {
        if (s == null) return false;
        String digits = s.replaceAll("[^0-9]", "");
        return digits.length() >= 7 && s.matches("[+0-9 ()-]{7,}");
    }

    public static String stripTurkishSuffix(String raw) {
        String q = normalize(raw);
        String[] suffixes = {"ye", "ya", "yi", "yu", "na", "ne", "ni", "nu", "a", "e", "i", "u"};
        // Only strip common dative/accusative suffixes when preceded by apostrophe in original
        if (raw != null && raw.contains("'")) {
            int idx = raw.indexOf('\'');
            if (idx > 1) return normalize(raw.substring(0, idx));
        }
        return q;
    }

    public static List<ContactMatch> findMatches(Context c, String query) {
        List<ContactMatch> exact = new ArrayList<>();
        List<ContactMatch> partial = new ArrayList<>();
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return exact;
        }
        String q = stripTurkishSuffix(query);
        if (q.isEmpty()) return exact;
        String qAlt = q.endsWith("m") && q.length() > 3 ? q.substring(0, q.length() - 1) : "";

        try (Cursor cur = c.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                },
                null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (cur == null) return exact;
            while (cur.moveToNext()) {
                String name = cur.getString(0);
                String num = cur.getString(1);
                if (name == null || num == null) continue;
                String normName = normalize(name);
                if (normName.equals(q) || (!qAlt.isEmpty() && normName.equals(qAlt))) {
                    exact.add(new ContactMatch(name, num));
                } else if (normName.contains(q) || q.contains(normName)
                        || (!qAlt.isEmpty() && (normName.contains(qAlt) || qAlt.contains(normName)))) {
                    partial.add(new ContactMatch(name, num));
                }
            }
        } catch (Exception ignored) {}
        return !exact.isEmpty() ? exact : partial;
    }
}
