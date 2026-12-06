# SMS Receive – Android sunucu + iPhone alıcı (yerel ağ / hotspot)

```
Android: SMS Sunucu                       iPhone: SMS Alıcı
  SMS -> depo                               QR ile TEK SEFER eşleşme
  HTTP :8765 (sadece yerel ağ)  <------>    her 15 sn: imzalı + şifreli sorgu
  /id, /pair, /sync                         her sorguda yeni geçici anahtar
```

## Güvenlik modeli

**Tek seferlik eşleşme (QR):** Android "Eşleştirme QR'ı" gösterir (5 dk, tek kullanımlık belirteç). iPhone QR'ı tarar. QR içinde Android'in genel anahtarları vardır, bu yüzden sahte cihaz eşleşemez. iPhone, Android'in imzalı onayını (ack) doğrulamadan eşleşmeyi kaydetmez.

**Her 15 saniyede yeni anahtar:** Her sorgu için iki taraf da geçici P-256 anahtarı üretir.
- İstek: `k1 = HKDF(ECDH(e_iPhone, A_dh))`, istek iPhone imzasıyla imzalanır
- Yanıt: `k2 = HKDF(ECDH(e_Android, I_dh))`, yanıt Android imzasıyla imzalanır
- Geçici özel anahtarlar kullanıldıktan sonra silinir (ileri gizlilik).

**Korunanlar:**
- Ağı dinleyen biri mesajları okuyamaz.
- Eşleşmemiş bir cihaz sorgulara cevap alamaz (imza yoksa 403).
- Sahte sunucu iPhone'u kandıramaz (yanıt imzası eşleşmeli).
- Eski istek/yanıtlar tekrar oynatılamaz (ts ±60 sn + nonce).
- Parola yok, çevrimdışı parola tahmini riski yok.

**Sınırlar:**
- Mesaj başına ayrı anahtar yoktur (Signal'deki gibi değil). Anahtar her sorguda değişir.
- Ağa erişimi olan biri `/id` ile cihazın parmak izini görebilir (gizli veri değildir).
- iPhone yalnızca uygulama açıkken sorgu yapar (iOS arka plan kısıtı).
- Android'de hotspot/pil kısıtlamasını kapat, aksi halde sistem servisi öldürebilir.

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

## Otomatik IP bulma
iOS ARP tablosuna erişim vermez. Bu yüzden uygulama alt ağdaki adreslere `GET /id` atar ve dönen parmak izini QR'daki (veya kayıtlı) parmak iziyle karşılaştırır. Yanlış cihaz seçilmez.

## Dosya yapısı
| Dosya | Görev |
|---|---|
| `android/.../Crypto.kt` | ECDH, HKDF, AES-GCM, ECDSA, nokta doğrulama |
| `android/.../SecureKeys.kt` | Kimlik anahtarları (Keystore ile sarılı), eşleşme, belirteç |
| `android/.../Protocol.kt` | `/id`, `/pair`, `/sync` mantığı |
| `android/.../ServerService.kt` | HTTP taşıyıcı (yalnızca yerel ağ) |
| `ios/SmsReceiver/Crypto.swift` | Protokol (CryptoKit), eşleşme ve sorgu istemcisi |
| `ios/SmsReceiver/Keychain.swift` | Keychain ve eşleşme kaydı |
| `ios/SmsReceiver/Discovery.swift` | Alt ağ taraması, parmak izi eşleşmesi |
| `ios/SmsReceiver/Receiver.swift` | 15 sn döngü, durum, bildirim |
| `ios/SmsReceiver/Scanner.swift` | QR tarayıcı (VisionKit) |

> Kod bu ortamda derlenip çalıştırılmadı. İlk derlemede küçük sürüm uyumu düzeltmeleri gerekebilir. Protokolün Android ve iOS tarafları CryptoKit ve Java'nın standart çıktılarına göre uyumlu yazıldı, ancak gerçek cihazda test edilmesi gerekir.
