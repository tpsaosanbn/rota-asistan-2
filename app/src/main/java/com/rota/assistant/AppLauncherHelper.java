package com.rota.assistant;

import android.Manifest;
import android.app.WallpaperManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Launches apps & games, performs in-app searches, media/Bluetooth/VPN controls, and wallpaper updates. */
public final class AppLauncherHelper {
    public static final class AppEntry {
        public final String label;
        public final String packageName;
        public final boolean isGame;
        public final Drawable icon;

        public AppEntry(String label, String packageName, boolean isGame, Drawable icon) {
            this.label = label;
            this.packageName = packageName;
            this.isGame = isGame;
            this.icon = icon;
        }
    }

    private static final Map<String, String[]> ALIASES = new HashMap<>();
    static {
        ALIASES.put("whatsapp", new String[]{"whatsapp", "vatsap", "watsap", "wp", "watsapp"});
        ALIASES.put("youtube", new String[]{"youtube", "yutup", "yutub", "yt"});
        ALIASES.put("instagram", new String[]{"instagram", "insta", "ig"});
        ALIASES.put("spotify", new String[]{"spotify", "spotifay"});
        ALIASES.put("tiktok", new String[]{"tiktok", "tik tok"});
        ALIASES.put("chrome", new String[]{"chrome", "tarayici", "krom"});
        ALIASES.put("maps", new String[]{"maps", "haritalar", "harita", "navigasyon"});
        ALIASES.put("play store", new String[]{"play store", "google play", "magaza"});
        ALIASES.put("pubg", new String[]{"pubg", "pabci", "pabgi", "pubg mobile"});
        ALIASES.put("brawl stars", new String[]{"brawl", "brawl stars", "brawlstar"});
        ALIASES.put("roblox", new String[]{"roblox", "robloks"});
        ALIASES.put("mobile legends", new String[]{"mobile legends", "mlbb"});
        ALIASES.put("minecraft", new String[]{"minecraft", "maynkraft"});
        ALIASES.put("free fire", new String[]{"free fire", "frifayr"});
        ALIASES.put("clash royale", new String[]{"clash royale", "klas royal"});
        ALIASES.put("clash of clans", new String[]{"clash of clans", "coc"});
        ALIASES.put("camera", new String[]{"kamera", "camera", "fotograf"});
        ALIASES.put("settings", new String[]{"ayarlar", "settings"});
        ALIASES.put("calculator", new String[]{"hesap makinesi", "calculator"});
        ALIASES.put("clock", new String[]{"saat", "alarm", "clock"});
        ALIASES.put("gallery", new String[]{"galeri", "fotograflar", "photos"});
    }

    private static final String[] KNOWN_VPN_KEYWORDS = {
            "vpn", "warp", "1.1.1.1", "proton", "nord", "expressvpn", "windscribe",
            "surfshark", "mullvad", "psiphon", "wireguard", "openvpn", "tunnelbear", "adguard"
    };

    private AppLauncherHelper() {}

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

    public static List<AppEntry> listLaunchableApps(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(mainIntent, 0);
        List<AppEntry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String selfPkg = context.getPackageName();

        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(selfPkg) || seen.contains(pkg)) continue;
            seen.add(pkg);
            CharSequence cs = ri.loadLabel(pm);
            String label = cs == null ? pkg : cs.toString();
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            boolean isGame = isGameApp(ai, label, pkg);
            Drawable icon = null;
            try { icon = ri.loadIcon(pm); } catch (Exception ignored) {}
            entries.add(new AppEntry(label, pkg, isGame, icon));
        }
        Collections.sort(entries, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return entries;
    }

    private static boolean isGameApp(ApplicationInfo ai, String label, String pkg) {
        if (ai != null) {
            if ((ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0) return true;
            if (Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) return true;
        }
        String low = (label + " " + pkg).toLowerCase(Locale.US);
        return low.contains("pubg") || low.contains("roblox") || low.contains("brawl")
                || low.contains("supercell") || low.contains("minecraft") || low.contains("tencent")
                || low.contains("freefire") || low.contains("mobilelegends") || low.contains("game");
    }

    public static String openApp(Context context, String rawName) {
        String q = normalize(rawName);
        if (q.isEmpty()) return null;

        String expanded = q;
        for (Map.Entry<String, String[]> entry : ALIASES.entrySet()) {
            for (String alias : entry.getValue()) {
                if (q.equals(alias) || q.contains(alias)) {
                    expanded = entry.getKey();
                    break;
                }
            }
        }

        PackageManager pm = context.getPackageManager();
        List<AppEntry> apps = listLaunchableApps(context);
        AppEntry best = findBestMatch(apps, q);
        if (best == null && !expanded.equals(q)) {
            best = findBestMatch(apps, expanded);
        }

        if (best != null) {
            Intent launch = pm.getLaunchIntentForPackage(best.packageName);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return best.label;
            }
        }

        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            CharSequence lcs = pm.getApplicationLabel(ai);
            if (lcs == null) continue;
            String normLabel = normalize(lcs.toString());
            if (normLabel.contains(q) || normLabel.contains(expanded)) {
                Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launch);
                    return lcs.toString();
                }
            }
        }
        return null;
    }

    private static AppEntry findBestMatch(List<AppEntry> apps, String q) {
        String qCompact = q.replace(" ", "");
        AppEntry partial = null;
        for (AppEntry app : apps) {
            String norm = normalize(app.label);
            if (norm.equals(q) || norm.replace(" ", "").equals(qCompact)) {
                return app;
            }
            if (partial == null && (norm.contains(q) || norm.replace(" ", "").contains(qCompact)
                    || q.contains(norm))) {
                partial = app;
            }
        }
        return partial;
    }

    public static boolean searchInApp(Context context, String rawApp, String query) {
        String app = normalize(rawApp);
        String encoded;
        try {
            encoded = URLEncoder.encode(query, "UTF-8");
        } catch (Exception e) {
            encoded = query;
        }
        try {
            if (app.contains("youtube") || app.contains("yutup")) {
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=" + encoded));
                i.setPackage("com.google.android.youtube");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(i);
                    return true;
                } catch (Exception ignored) {
                    Intent web = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://www.youtube.com/results?search_query=" + encoded));
                    web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(web);
                    return true;
                }
            }
            if (app.contains("spotify")) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + query));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                return true;
            }
            if (app.contains("harita") || app.contains("map")) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + encoded));
                i.setPackage("com.google.android.apps.maps");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                return true;
            }
            if (app.contains("play")) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + encoded));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                return true;
            }
            if (app.contains("google") || app.contains("chrome") || app.contains("web") || app.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + encoded));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                return true;
            }
            String opened = openApp(context, rawApp);
            if (opened != null) {
                RotaAccessibilityService svc = RotaAccessibilityService.getInstance();
                if (svc != null && query != null && !query.isEmpty()) {
                    svc.scheduleInAppSearch(query);
                }
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static String controlMedia(Context context, String command) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "Medya servisine ulaşılamadı.";
        int keyCode;
        String label;
        switch (command) {
            case "next":
                keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
                label = "Sonraki şarkıya geçildi.";
                break;
            case "previous":
                keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                label = "Önceki şarkıya geçildi.";
                break;
            case "pause":
                keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE;
                label = "Müzik duraklatıldı.";
                break;
            case "play":
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY;
                label = "Müzik oynatılıyor.";
                break;
            default:
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                label = "Oynatma durumu değiştirildi.";
                break;
        }
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        return label;
    }

    public static String playSong(Context context, String query) {
        if (query == null || query.trim().isEmpty()) {
            return controlMedia(context, "play");
        }
        String q = query.trim();
        // Try Spotify search & play or YouTube Music / generic media play from search
        try {
            Intent media = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
            media.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
            media.putExtra(android.app.SearchManager.QUERY, q);
            media.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(media);
            return "\"" + q + "\" oynatılıyor.";
        } catch (Exception ignored) {}

        // Fallback to Spotify search
        if (openApp(context, "Spotify") != null) {
            searchInApp(context, "spotify", q);
            return "Spotify'da \"" + q + "\" açılıyor.";
        }
        searchInApp(context, "youtube", q);
        return "YouTube'da \"" + q + "\" açılıyor.";
    }

    public static String connectBluetooth(Context context, String deviceHint) {
        StringBuilder pairedInfo = new StringBuilder();
        try {
            boolean canRead = Build.VERSION.SDK_INT < 31
                    || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter != null && canRead) {
                for (BluetoothDevice d : adapter.getBondedDevices()) {
                    String name = d.getName();
                    if (name != null && !name.isEmpty()) {
                        if (pairedInfo.length() > 0) pairedInfo.append(", ");
                        pairedInfo.append(name);
                    }
                }
            }
        } catch (Exception ignored) {}

        openBluetoothSettings(context);
        RotaAccessibilityService svc = RotaAccessibilityService.getInstance();
        if (svc != null) {
            svc.scheduleBluetoothAutoConnect(deviceHint);
            return "Bluetooth ekranı açıldı" + (deviceHint != null && !deviceHint.isEmpty()
                    ? ", \"" + deviceHint + "\" cihazına bağlanmaya çalışıyorum."
                    : ", bağlantı başlatılıyor.");
        }
        String extra = pairedInfo.length() > 0 ? "\nEşleşmiş cihazlar: " + pairedInfo : "";
        return "Bluetooth ayarları açıldı. Dokunarak bağlanabilirsin (otomatik bağlanma için Erişilebilirlik iznini açabilirsin)." + extra;
    }

    public static String launchAndStartVpn(Context context, String vpnHint) {
        List<AppEntry> apps = listLaunchableApps(context);
        AppEntry target = null;
        String hint = normalize(vpnHint);

        if (!hint.isEmpty()) {
            target = findBestMatch(apps, hint);
        }
        if (target == null) {
            for (AppEntry e : apps) {
                String combined = normalize(e.label + " " + e.packageName);
                for (String kw : KNOWN_VPN_KEYWORDS) {
                    if (combined.contains(kw)) {
                        target = e;
                        break;
                    }
                }
                if (target != null) break;
            }
        }

        if (target != null) {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(target.packageName);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                RotaAccessibilityService svc = RotaAccessibilityService.getInstance();
                if (svc != null) {
                    svc.scheduleVpnAutoConnect();
                    return target.label + " açılıyor ve VPN bağlantısı başlatılıyor.";
                }
                return target.label + " açıldı. Otomatik Bağlan dokunuşu için Erişilebilirlik iznini açabilirsin.";
            }
        }

        openSystemScreen(context, Settings.ACTION_VPN_SETTINGS);
        return "Yüklü özel VPN uygulaması bulunamadı; Android VPN ayarları açıldı.";
    }

    public static boolean setWallpaperFromBitmap(Context context, Bitmap bmp, boolean home, boolean lock) {
        if (bmp == null) return false;
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            if (Build.VERSION.SDK_INT >= 24) {
                int flags = 0;
                if (home) flags |= WallpaperManager.FLAG_SYSTEM;
                if (lock) flags |= WallpaperManager.FLAG_LOCK;
                if (flags == 0) flags = WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK;
                wm.setBitmap(bmp, null, true, flags);
            } else {
                wm.setBitmap(bmp);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean setWallpaperFromUri(Context context, Uri uri, boolean home, boolean lock) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            Bitmap bmp = BitmapFactory.decodeStream(is);
            return setWallpaperFromBitmap(context, bmp, home, lock);
        } catch (Exception e) {
            return false;
        }
    }

    public static Bitmap generateThemeWallpaper(String theme) {
        String q = normalize(theme);
        int c1 = 0xFF070B12, c2 = 0xFF10B981, c3 = 0xFF0EA5E9;
        if (q.contains("kirmizi") || q.contains("ates") || q.contains("red")) {
            c1 = 0xFF14070B; c2 = 0xFFEF4444; c3 = 0xFFF97316;
        } else if (q.contains("mor") || q.contains("uzay") || q.contains("galaksi") || q.contains("neon")) {
            c1 = 0xFF090514; c2 = 0xFF8B5CF6; c3 = 0xFFEC4899;
        } else if (q.contains("mavi") || q.contains("okyanus") || q.contains("gece")) {
            c1 = 0xFF040D1A; c2 = 0xFF2563EB; c3 = 0xFF06B6D4;
        } else if (q.contains("altin") || q.contains("sari") || q.contains("gunes")) {
            c1 = 0xFF141006; c2 = 0xFFF59E0B; c3 = 0xFFFDE047;
        }
        int w = 1080, h = 2400;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h, new int[]{c1, c2, c3, c1}, new float[]{0f, 0.38f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, p);

        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor(c3);
        glow.setAlpha(45);
        canvas.drawCircle(w * 0.72f, h * 0.28f, 420f, glow);
        glow.setColor(c2);
        glow.setAlpha(55);
        canvas.drawCircle(w * 0.25f, h * 0.65f, 480f, glow);
        return bmp;
    }

    public static String setTorch(Context context, boolean on) {
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "Kamera servisi bulunamadı.";
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (hasFlash != null && hasFlash) {
                    cm.setTorchMode(id, on);
                    return on ? "El feneri açıldı." : "El feneri kapatıldı.";
                }
            }
            return "Bu cihazda flaş bulunamadı.";
        } catch (Exception e) {
            return "El feneri kontrol edilemedi: " + e.getMessage();
        }
    }

    public static boolean openSystemScreen(Context context, String action) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean setAlarm(Context context, int hour, int minute, String label) {
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label == null || label.isEmpty() ? "Rota Alarmı" : label)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean setTimer(Context context, int seconds, String label) {
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, Math.max(1, seconds))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label == null || label.isEmpty() ? "Rota Zamanlayıcı" : label)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean openCamera(Context context) {
        return openSystemScreen(context, MediaStore.ACTION_IMAGE_CAPTURE);
    }

    public static boolean openWifiSettings(Context context) {
        return openSystemScreen(context, Settings.ACTION_WIFI_SETTINGS);
    }

    public static boolean openBluetoothSettings(Context context) {
        return openSystemScreen(context, Settings.ACTION_BLUETOOTH_SETTINGS);
    }
}
