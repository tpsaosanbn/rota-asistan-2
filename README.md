# Rota Asistan 2.0 (Android)

Rota Asistan 2.0, Android 8+ (API 26–36) için geliştirilmiş modern Material 3 arayüzlü Türkçe yapay zekâ ve sesli telefon asistanıdır.

## Doğrudan İndir (APK)

Telefona doğrudan kurmak için sağdaki **Releases** bölümünden veya şu bağlantıdan `Rota-Asistan-2.0.apk` dosyasını indirin:
- https://github.com/tpsaosanbn/rota-asistan-2/releases/latest

## Özellikler

- **Modern Material 3 Arayüz**: Ana sayfada yapay zekâ çekirdeği, üstte hızlı geçiş çubuğu (**Yapay Zeka**, **Planlarım**, **Sohbetler**, **Uygulamalar**) ve solda **3 çizgili (☰) menü çekmecesi**.
- **Çevrimiçi Yapay Zekâ (Çoklu Sağlayıcı)**: Google Gemini (`gemini-2.5-flash`), Groq (`llama-3.3-70b-versatile`), OpenAI (`gpt-4o-mini`) veya Özel Sunucu URL desteği. API anahtarları cihazda Android Keystore (`AES/GCM`) ile şifreli saklanır. Ayarlar içinde canlı **Bağlantıyı Test Et** butonu bulunur.
- **Gerçek Ağ Durumu Kontrolü**: İnternet varken yanlışlıkla "ÇEVRİMDIŞI" göstermeden doğru bağlantı ve sağlayıcı durumunu gösterir.
- **"Hey Rota" / Kilit Ekranında Sesli Uyandırma**: Paket içindeki çevrimdışı Türkçe Vosk ses modeli (`vosk-model-small-tr-0.3`) ile arka plan ön plan servisinde (`WakeWordService`) ekran kapalı/kilitliyken bile `"Hey Rota"`, `"Uyan"`, `"Lan uyan"`, `"Bişey dicem"` gibi kelimeleri dinleyip ekranı uyandırır ve kilit ekranı üstünde açılır. *(Not: Telefon tamamen güçten kapatıldığında hiçbir uygulama çalışamaz.)*
- **Tüm Uygulama ve Oyunları Başlatma & Uygulama İçi Komutlar**: Yüklü tüm uygulama ve oyunları listeler ve sesli/yazılı komutla açar (`"PUBG aç"`, `"Roblox oyununa gir"`), YouTube/Spotify/Google/Haritalar/Play Store içinde doğrudan arama yapar.
- **Uygulama İçi Kontrol (Erişilebilirlik Servisi)**: İsteğe bağlı Erişilebilirlik izni verildiğinde açık uygulama ve oyunlarda ekrandaki butonlara basma, yazı yazma, kaydırma ve onay sonrası WhatsApp'ta Gönder tuşuna dokunma desteği sunar.
- **WhatsApp & SMS Onayı**: WhatsApp'tan mesaj gönderilmeden önce alıcıyı ve mesaj metnini gösterip **"Bunu göndereceğim, emin misin?"** onayı alır.
- **Planlarım & Hatırlatıcılar**: Bildirim (`POST_NOTIFICATIONS`) ve tam alarm (`SCHEDULE_EXACT_ALARM`) izinleriyle zamanlanmış bildirimler kurar, cihaz yeniden başlatılsa bile (`BootReceiver`) aktif hatırlatıcıları korur.

## Derleme

APK dosya boyutu Vosk çevrimdışı Türkçe ses modeli ve Material/OkHttp kütüphaneleriyle yaklaşık **49.5 MB**'dır.

```bash
gradle testDebugUnitTest assembleDebug
```

Çıktı APK: `app/build/outputs/apk/debug/app-debug.apk` (veya kök dizindeki `Rota-Asistan-2.0.apk`).
