# Rota AI 3.0 (Android)

Rota AI 3.0, Android 8+ (API 26–36) için geliştirilmiş, **Gemini tarzı ekran farkındalığına**, **Elsiz Moda** ve **şarj dostu uyandırmaya** sahip modern Türkçe yapay zekâ asistanıdır.

## Doğrudan İndir (APK)

Telefona doğrudan kurmak için sağdaki **Releases** bölümünden veya şu bağlantıdan güncel APK'yı indirin:
- https://github.com/tpsaosanbn/rota-asistan-2/releases/latest

## v3.0 Yenilikler

- **Gemini Tarzı Yüzen Asistan Katmanı (`AssistOverlayActivity`)**: Başka bir uygulamanın/oyunun içindeyken veya kilit ekranındayken üstte açılır.
- **Ekran Farkındalığı & Görsel AI**: Erişilebilirlik izniyle aktif ekrandaki yazıları ve (Android 11+) ekran görüntüsünü okuyarak *"ekrandaki yazıyı çevir"*, *"ekranda ne var"*, *"ekrandaki videoyu bul"* komutlarını yürütür.
- **Şarj Dostu Uyandırma Seçenekleri**:
  - **Yüzen Mini Küre (`FloatingOrbService`) & Hızlı Ayarlar Karesi (`RotaTileService`)**: Arka planda **0% mikrofon pili** harcar; tek dokunuşla ekranı okuyup asistanı açar.
  - **Düşük Güç Sesli Uyandırma (`WakeWordService`)**: Yalnızca konuşma enerjisi duyulunca çevrimdışı kelime kontrolü yapar; komut dışındaki sesleri kaydetmez/internete göndermez.
- **Elsiz Mod**: Onay gerektiren işlemlerde (WhatsApp, SMS, duvar kağıdı) sesli olarak **"Evet mi hayır mı?"** sorup mikrofonla yanıt bekler.
- **Günlük Tekrarlı Hatırlatıcılar**: *"Her gün saat 08:30'da ilaç içmeyi hatırlat"* gibi her gün tekrar eden planlar kurar.
- **Bluetooth, Medya, VPN & Duvar Kağıdı**: Bluetooth cihaz bağlantısı, şarkı açma/değiştirme/durdurma, yüklü VPN'i açıp bağlanma, ekran görüntüsü/galeri/tema ile duvar kağıdı ayarlama.
- **Gelecek Nesil AI Arayüzü**: WhatsApp baloncukları yerine tam genişlikli cam efektli yapay zekâ kartları, animasyonlu nöral ses küresi (`AiOrbView`), kopyala ve sesli dinle düğmeleri.

## Derleme

```bash
gradle testDebugUnitTest assembleDebug
```
