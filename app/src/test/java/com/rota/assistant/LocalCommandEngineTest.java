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

    @Test
    public void parsesNotesRoutinesMathAndMemes() {
        LocalCommandEngine.ParsedCommand note = LocalCommandEngine.tryParse("Not al: matematik sayfa 42");
        assertNotNull(note);
        assertEquals("add_note", note.action);
        assertEquals("matematik sayfa 42", note.args.optString("text"));

        LocalCommandEngine.ParsedCommand focus = LocalCommandEngine.tryParse("Odak modu aç");
        assertNotNull(focus);
        assertEquals("run_routine", focus.action);
        assertEquals("focus", focus.args.optString("routine"));

        LocalCommandEngine.ParsedCommand math = LocalCommandEngine.tryParse("250 çarpı 4 kaç eder");
        assertNotNull(math);
        assertEquals("respond_to_user", math.action);
        assertTrue(math.args.optString("message").contains("1000"));

        LocalCommandEngine.ParsedCommand coin = LocalCommandEngine.tryParse("Yazı tura at");
        assertNotNull(coin);
        assertEquals("respond_to_user", coin.action);

        LocalCommandEngine.ParsedCommand skip = LocalCommandEngine.tryParse("Reklamı atla");
        assertNotNull(skip);
        assertEquals("ui_automate", skip.action);
        assertEquals("skip_ad", skip.args.optString("command"));
    }

    @Test
    public void parsesCountdownUrgentNotesLiveWallpaperAndAgentGoals() {
        LocalCommandEngine.ParsedCommand cd = LocalCommandEngine.tryParse("Saat kaç spora gitmem ne kadar kaldı");
        assertNotNull(cd);
        assertEquals("check_or_create_plan", cd.action);
        assertTrue(cd.args.optString("topic").toLowerCase().contains("spor"));

        LocalCommandEngine.ParsedCommand un = LocalCommandEngine.tryParse("Önemli not al: yarın belgeyi götür");
        assertNotNull(un);
        assertEquals("add_note", un.action);
        assertTrue(un.args.optBoolean("important"));

        LocalCommandEngine.ParsedCommand lw = LocalCommandEngine.tryParse("Ekrandaki canlı duvar kağıdı benim duvar kağıdım yap");
        assertNotNull(lw);
        assertEquals("set_wallpaper", lw.action);
        assertEquals("live", lw.args.optString("source"));

        LocalCommandEngine.ParsedCommand ag = LocalCommandEngine.tryParse("TikTok'a gir ve en son kim mesaj atmış bak ve mesajı söyle");
        assertNotNull(ag);
        assertEquals("start_agent_task", ag.action);
    }
}
