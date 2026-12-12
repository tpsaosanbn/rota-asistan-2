# Rota OS 4.0 (Android)

Rota OS 4.0, Android 8+ (API 26–36) için geliştirilmiş **Cyberpunk Bento AI Kokpit** arayüzlü, **Gemini tarzı ekran farkındalığına**, **çift motorlu ses tanımaya** ve **Mizah & Meme kişiliğine** sahip modern Türkçe yapay zekâ asistanıdır.

## Doğrudan İndir (APK)

Telefona doğrudan kurmak için sağdaki **Releases** bölümünden veya şu bağlantıdan güncel APK'yı indirin:
- https://github.com/tpsaosanbn/rota-asistan-2/releases/latest

## v4.0 Yenilikler

- **Messenger Olmayan AI Kokpit Arayüzü**: Ana ekranda mesajlaşma baloncukları yerine **104dp animasyonlu Nöral Küre**, **Canlı HUD Çıktı Kartı** ve 2 sütunlu **Bento Grid Kontrol Paneli** bulunur; konuşma geçmişi ayrı **`💬 Geçmiş`** sekmesinde tutulur.
- **Ses Tanıma & Yeşil Mikrofon Işığı Düzeltmesi (`VoiceInputManager`)**:
  - Arka plan mikrofonu varsayılan olarak **kapalıdır** (`🔇 Arka Plan Mic Kapalı`); yeşil mikrofon işareti yalnızca konuşurken yanar ve biter bitmez söner.
  - `WakeWordService` duraklatıldığında donanım mikrofonunu tamamen serbest bırakır (`AudioRecord.release()`); Android `SpeechRecognizer` hata verirse otomatik olarak gömülü çevrimdışı Türkçe **Vosk** motoruna geçer.
- **Akıllı Rutinler, Hızlı Notlar & Çevrimdışı Hesap**: Odak Modu (25 dk), Oyun Modu, Uyku Rutini, *"Not al: ..."*, anlık matematik hesaplama, yazı tura ve reklam atlama.
- **😎 Mizah & Meme Modu**: Üstteki düğmeden açılıp kapatılabilen güncel Türk internet/meme espri katmanı (`MemeEngine`).
- **Ekran Farkındalığı & Elsiz Mod**: Yüzen ekran katmanı, ekran çevirisi/özeti, videoyu bulup tıklama, sesli `Evet`/`Hayır` onayı, Bluetooth, Medya, VPN, Duvar Kağıdı ve Her Gün tekrarlı hatırlatıcılar.
