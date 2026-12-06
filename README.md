# SMS Receive – Android sunucu + iPhone alıcı (yerel ağ / hotspot)

## Yurtdışı cihazlar için Android iOS sms köprüsü

```
Android: SMS Sunucu                       iPhone: SMS Alıcı
  SMS -> depo                               QR ile TEK SEFER eşleşme
  HTTP :8765 (sadece yerel ağ)  <------>    her 15 sn: imzalı + şifreli sorgu
  /id, /pair, /sync                         her sorguda yeni geçici anahtar
```

## Güvenlik modeli

**Tek seferlik eşleşme (QR):** Android "Eşleştirme QR'ı" gösterir (5 dk, tek kullanımlık belirteç). iPhone QR'ı tarar. QR içinde Android'in genel anahtarları vardır, bu yüzden sahte cihaz eşleşemez. iPhone, Android'in imzalı onayını (ack) doğrulamadan eşleşmeyi kaydetmez.

## Android kurulumu (`android/`)
1. Android Studio ile `android` klasörünü aç, **Run** veya **Build APK**.
2. Uygulamada **Sunucuyu başlat**'a bas, SMS ve bildirim izinlerini ver.
3. **Eşleştirme QR'ı göster**'e bas. QR 5 dakika geçerlidir.
4. Pil ayarlarında uygulama için **kısıtlama yok** seç.

## iPhone kurulumu (`ios/`)
- Mac'te XcodeGen ile proje üret, ya da GitHub Actions'taki **Build iOS IPA** iş akışını kullan (`ios/project.yml`).
- Uygulamayı aç, kamera ve yerel ağ izinlerini ver.
- **QR kodu tara** ile Android'deki QR'ı okut. Eşleşme tek seferliktir.
- Eşleşmeyi değiştirmek için menüden **Yeniden eşleştir** veya **Eşleşmeyi kaldır** seç. Kaldırmak iPhone'daki kimlik anahtarlarını da siler.
