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
    public void parsesAppAndGameLaunch() {
        LocalCommandEngine.ParsedCommand g1 = LocalCommandEngine.tryParse("PUBG aç");
        assertNotNull(g1);
        assertEquals("open_app", g1.action);
        assertEquals("pubg", g1.args.optString("app_name"));

        LocalCommandEngine.ParsedCommand g2 = LocalCommandEngine.tryParse("Roblox oyununa gir");
        assertNotNull(g2);
        assertEquals("open_app", g2.action);
        assertEquals("roblox", g2.args.optString("app_name"));
    }

    @Test
    public void parsesRelativeAndClockReminders() {
        LocalCommandEngine.ParsedCommand r1 = LocalCommandEngine.tryParse("15 dakika sonra suyu kapatmayı hatırlat");
        assertNotNull(r1);
        assertEquals("set_reminder", r1.action);
        assertEquals(15, r1.args.optInt("minutes_from_now"));
        assertTrue(r1.args.optString("title").contains("suyu"));

        LocalCommandEngine.ParsedCommand r2 = LocalCommandEngine.tryParse("yarın 09:00'da ders çalışmayı hatırlat");
        assertNotNull(r2);
        assertEquals("set_reminder", r2.action);
        assertFalse(r2.args.optString("when_iso").isEmpty());
    }

    @Test
    public void parsesDeviceControlsAndPhoneCalls() {
        LocalCommandEngine.ParsedCommand f = LocalCommandEngine.tryParse("El fenerini aç");
        assertNotNull(f);
        assertEquals("device_control", f.action);
        assertEquals("flashlight_on", f.args.optString("action"));

        LocalCommandEngine.ParsedCommand c = LocalCommandEngine.tryParse("Annemi ara");
        assertNotNull(c);
        assertEquals("call_person", c.action);
    }
}
