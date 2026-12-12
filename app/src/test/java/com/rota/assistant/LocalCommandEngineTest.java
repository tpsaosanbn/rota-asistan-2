package com.rota.assistant;

import org.junit.Test;
import static org.junit.Assert.*;

public class LocalCommandEngineTest {

    @Test
    public void parsesWhatsAppWithTurkishCharacters() {
        LocalCommandEngine.ParsedCommand cmd = LocalCommandEngine.tryParse("WhatsApp'tan Ahmet'e akşam buluşalım mı yaz");
        assertNotNull(cmd);
        assertEquals("whatsapp_message", cmd.action);
        assertEquals("Ahmet", cmd.args.optString("target"));
        assertEquals("akşam buluşalım mı", cmd.args.optString("message"));
    }

    @Test
    public void parsesYouTubeAndSpotifySearch() {
        LocalCommandEngine.ParsedCommand yt = LocalCommandEngine.tryParse("YouTube'da Barış Özcan ara");
        assertNotNull(yt);
        assertEquals("search_in_app", yt.action);
        assertEquals("youtube", yt.args.optString("app_name"));
        assertEquals("Barış Özcan", yt.args.optString("query"));

        LocalCommandEngine.ParsedCommand sp = LocalCommandEngine.tryParse("Spotify'dan Duman çal");
        assertNotNull(sp);
        assertEquals("search_in_app", sp.action);
        assertEquals("spotify", sp.args.optString("app_name"));
        assertEquals("Duman", sp.args.optString("query"));
    }

    @Test
    public void parsesHandsFreeBluetoothMediaVpnWallpaper() {
        LocalCommandEngine.ParsedCommand hf = LocalCommandEngine.tryParse("Elsiz modu aç");
        assertNotNull(hf);
        assertEquals("hands_free_mode", hf.action);
        assertTrue(hf.args.optBoolean("enabled"));

        LocalCommandEngine.ParsedCommand bt = LocalCommandEngine.tryParse("Bluetooth'a bağlan");
        assertNotNull(bt);
        assertEquals("bluetooth_connect", bt.action);

        LocalCommandEngine.ParsedCommand nextSong = LocalCommandEngine.tryParse("Şarkıyı değiştir");
        assertNotNull(nextSong);
        assertEquals("media_control", nextSong.action);
        assertEquals("next", nextSong.args.optString("command"));

        LocalCommandEngine.ParsedCommand vpn = LocalCommandEngine.tryParse("VPN'e gir ve başlat");
        assertNotNull(vpn);
        assertEquals("vpn_connect", vpn.action);

        LocalCommandEngine.ParsedCommand wp = LocalCommandEngine.tryParse("Ekrandakini duvar kağıdım yap");
        assertNotNull(wp);
        assertEquals("set_wallpaper", wp.action);
        assertEquals("screen", wp.args.optString("source"));
    }

    @Test
    public void parsesDailyAndRelativeReminders() {
        LocalCommandEngine.ParsedCommand daily = LocalCommandEngine.tryParse("Her gün saat 08:30'da ilaç içmeyi hatırlat");
        assertNotNull(daily);
        assertEquals("set_reminder", daily.action);
        assertEquals(ChatStorage.REPEAT_DAILY, daily.args.optString("repeat"));
        assertFalse(daily.args.optString("when_iso").isEmpty());

        LocalCommandEngine.ParsedCommand rel = LocalCommandEngine.tryParse("15 dakika sonra suyu kapatmayı hatırlat");
        assertNotNull(rel);
        assertEquals("set_reminder", rel.action);
        assertEquals(15, rel.args.optInt("minutes_from_now"));
    }

    @Test
    public void parsesScreenFindAndAppLaunch() {
        LocalCommandEngine.ParsedCommand scr = LocalCommandEngine.tryParse("Ekrandaki oyun videosunu bul");
        assertNotNull(scr);
        assertEquals("ui_automate", scr.action);
        assertEquals("find_and_open", scr.args.optString("command"));

        LocalCommandEngine.ParsedCommand g1 = LocalCommandEngine.tryParse("PUBG aç");
        assertNotNull(g1);
        assertEquals("open_app", g1.action);
        assertEquals("pubg", g1.args.optString("app_name"));
    }
}
