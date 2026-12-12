package com.rota.assistant;

import android.content.Context;
import java.util.Random;

/** Provides tasteful Turkish internet/meme humor, quips, and decision helpers when Humor Mode is enabled. */
public final class MemeEngine {
    private static final Random RNG = new Random();

    private static final String[] DAILY_TICKERS = {
            "Plan yapmıyorum çünkü evren plan yaptığımı görünce gülmeye başlıyor.",
            "İlişki durumu: Wi-Fi çekiyor ama internet yok.",
            "Bugün de kendim için en büyük iyilik yataktan çıkmamaktı ama buradayız.",
            "Bu kafayla nasıl yaşıyorsun diyenlere: Yaşamıyorum, idare ediyorum.",
            "Olaylar olaylar... Ben yine halıdaki deseni inceleyen entelektüel.",
            "Görüldü atmak bir sanat ise, WhatsApp onayı olmadan asla sergilemem.",
            "Bu yol çıkmıyor mu? Çıkıyormuş, Rota senin yerine buldu."
    };

    private static final String[] JOKES_AND_MORAL = {
            "Kral, moralini bozma: Kargo şirketlerinin 'dağıtıma çıkmıştır' yalanından daha hızlı iş hallediyorum.",
            "Şu an hayatında arka fonda gerilim müziği çalıyor gibi hissediyorsan merak etme; Spotify'dan sakin bir şeyler açarım.",
            "Bazen sadece ekrana boş boş bakarsın... Neyse ki ben senin yerine o ekrandaki yazıyı da okuyorum.",
            "Unutma: Bugün yapman gereken tek şey derin nefes almak, bir kahve kapmak ve kalan işleri bana yıkmak.",
            "İçinde sürekli kavga eden iki kedi varsa bırak kavga etsinler; sen komut ver, ben halledeyim."
    };

    private MemeEngine() {}

    public static String randomTicker() {
        return DAILY_TICKERS[RNG.nextInt(DAILY_TICKERS.length)];
    }

    public static String randomJokeOrMoral() {
        return JOKES_AND_MORAL[RNG.nextInt(JOKES_AND_MORAL.length)];
    }

    public static String decorate(Context ctx, String baseReply, String category) {
        if (!SecureKeyStore.isHumorEnabled(ctx)) return baseReply;
        switch (category) {
            case "open_game":
                return baseReply + " (Kazanırsan payımı alırım, kaybedersen suçu internete atarız.)";
            case "alarm":
                return baseReply + " Sabah '5 dakika daha' deyip beni suçlamak yok.";
            case "media_next":
                return baseReply + " Bu da sarmazsa DJ'liği bırakıyorum.";
            case "flashlight":
                return baseReply + " Serçe parmağını sehpaya çarpmaman için görevdeyim.";
            case "vpn":
                return baseReply + " Dijital tünel kazılıyor, kemerleri bağla.";
            case "focus":
                return baseReply + " 25 dakika telefonla aşk yaşamıyoruz, sadece odak!";
            default:
                return baseReply;
        }
    }

    public static String flipCoin() {
        return RNG.nextBoolean() ? "🪙 Yazı geldi!" : "🪙 Tura geldi!";
    }

    public static String randomNumber(int min, int max) {
        int lo = Math.min(min, max);
        int hi = Math.max(min, max);
        int val = lo + RNG.nextInt(hi - lo + 1);
        return "🎲 " + lo + " ile " + hi + " arasında seçtiğim sayı: **" + val + "**";
    }
}
