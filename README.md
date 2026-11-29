# SMS Receive – Android sunucu + iPhone alıcı (sadece hotspot / yerel ağ)

```
Android: SMS Sunucu uygulaması          iPhone: SMS Alıcı uygulaması
  SMS_RECEIVED -> depo                    her 3 sn: GET http://<ip>:8765/messages
  HTTP sunucu :8765  ---- hotspot ---->   base64 -> AES-256-GCM çöz -> liste
  (JSON, AES-256-GCM ile şifreli)
```

## Güvenlik tasarımı
- **AES-256-GCM**: şifreli + doğrulanmış. Format: `base64(nonce[12] || şifreli_veri || etiket[16])`, her yanıtta yeni rastgele nonce.
- **Anahtar**: iki cihaza elle girilen ortak paroladan PBKDF2-HMAC-SHA256 (100.000 tur, sabit salt `smsreceive-v1`) ile türetilir. Anahtar ağdan geçmez. Çözme sadece cihazlarda yapılır.
- **Sadece yerel ağ**: sunucu yalnızca özel IP aralıklarından (10.x, 172.16-31.x, 192.168.x) ve link-local istemcilere cevap verir.
- iPhone'da parola Keychain'de saklanır.
- Sınır: sunucu yetkisiz isteğe de şifreli veri döner. Parolayı tahmin etmeye çalışan biri çevrimdışı deneme yapabilir. **Uzun ve rastgele bir parola seç** (en az 12 karakter zorunlu, 16+ önerilir).

## Android kurulumu (`android/`)
1. Android Studio ile `android` klasörünü aç. Gradle wrapper'ı ve SDK'yı kendisi indirir.
2. Telefonu USB hata ayıklama ile bağla, **Run**. APK da üretebilirsin (Build > Build APK).
3. Uygulamayı aç, ortak parolayı yaz, **Sunucuyu başlat**'a bas, SMS ve bildirim izinlerini ver.
4. Ekranda yazan hotspot IP'sini not al.
5. Ayarlar > Pil > bu uygulama için **kısıtlama yok** seç. Aksi halde sistem sunucuyu öldürebilir.

> Google Play SMS iznini kısıtlar. Uygulama kişisel kullanım için APK olarak yüklenir, Play Store'a konmaz.

## iPhone kurulumu (`ios/SmsReceiver/`) – Mac + Xcode gerekir
1. Xcode > New Project > iOS App > **SwiftUI**, adı `SmsReceiver`.
2. Üretilen `SmsReceiverApp.swift` ve `ContentView.swift` dosyalarını sil. Bu klasördeki 4 dosyayı (`SmsReceiverApp.swift`, `Receiver.swift`, `Crypto.swift`, `Discovery.swift`) projeye ekle. Minimum iOS 16.
3. Target > Info sekmesine ekle:
   - `NSLocalNetworkUsageDescription` = "Android sunucusundan SMS almak için yerel ağ erişimi"
   - `App Transport Security Settings` > `Allow Local Networking` = YES (sunucu şifreli ama HTTP üzerinden çalışır)
4. Kendi iPhone'unda çalıştır (ücretsiz Apple ID ile 7 gün geçerli imza yeterli).
5. İlk açılışta sadece ortak parolayı gir (IP alanını **boş bırak**). İlk bağlantıda "Yerel Ağ" iznini onayla; izin verilmeden tarama sonuç vermez, onayladıktan sonra otomatik tekrar denenir.

## Otomatik IP bulma
- iOS, uygulamalara ARP tablosu veya ham soket erişimi vermez; Android 10+ da ARP tablosunu okutmaz. Bu yüzden gerçek ARP yerine **alt ağ taraması** yapılır ([Discovery.swift](ios/SmsReceiver/Discovery.swift)). iPhone, Wi-Fi/hotspot arayüzünün alt ağındaki tüm adreslere (en fazla /22, daha genişse kendi /24'ü) eşzamanlı 64'lü gruplarla `:8765/messages` isteği atar. İşletim sistemi bu sırada ARP çözümlemesini kendisi yapar.
- **Doğrulama:** yanıtı ortak parolayla çözülebilen cihaz seçilir. Başka bir cihaz yanıt verse bile yanlış sunucuya bağlanılmaz. Yanıt var ama çözülemiyorsa "parola yanlış" uyarısı görünür.
- `.1` adresi (hotspot'ta genelde ağ geçidi = Android) önce denenir. Tarama yaklaşık birkaç saniye sürer.
- Bağlandıktan sonra 3 ardışık hata olursa (IP değişti, bağlantı koptu) otomatik yeniden taranır. IP alanına elle adres yazarsan tarama yapılmaz, o IP sabit kullanılır.
- Android tarafında değişiklik yok: sunucu pasif bekler, iPhone onu bulur. Android ekranındaki IP sadece bilgi içindir.

## Mac olmadan IPA üretme (GitHub Actions)
Xcode projesini elle kurmak yerine bu klasörde hazır bir derleme otomasyonu var: [ios/project.yml](ios/project.yml) (XcodeGen tanımı, Info.plist ayarları dahil) ve [.github/workflows/build-ios.yml](.github/workflows/build-ios.yml).
1. Bu klasörü bir GitHub deposuna yükle (`.github`, `ios`, `android`, `README.md`). Parola kodda yok, ama istersen **özel depo** kullan.
2. Depoda **Actions > Build iOS IPA > Run workflow** (ya da `ios/` altına push yap).
3. İş bitince sayfanın altındaki **Artifacts** bölümünden `SmsReceiver-ipa` zip'ini indir, içinden `SmsReceiver.ipa` çıkar.
4. IPA **imzasızdır**. AltStore, Sideloadly vb. aracınla kendi Apple ID'nle imzalayıp yükle (ücretsiz hesapta 7 gün geçerli, sonra yenile).

Not: Bundle ID `com.example.smsreceiver`. Sideload aracı gerekirse bunu kendisi değiştirir. İstersen `ios/project.yml` içinde değiştir.

## Hotspot senaryoları
- **Android hotspot açar, iPhone bağlanır:** IP, Android uygulamasında görünen adrestir (genelde `192.168.x.1` veya `172.x.x.1`).
- **iPhone hotspot açar, Android bağlanır:** Android uygulaması kendi Wi-Fi IP'sini gösterir. iPhone'a o adresi yaz.

## Sınırlamalar
- iOS, uygulama arka plandayken ağ sorgusuna izin vermez. **Uygulama açık ve ekran açıkken** her 3 sn'de yenilenir (ekran kararmasın diye otomatik kilit kapatılır). Arka planda bildirim için APNs ve internet gerekir, bu da "sadece hotspot" şartına aykırı olur.
- Sadece Android > iPhone yönünde okuma yapar. SMS gönderilmez.
- Kod bu ortamda derlenip çalıştırılmadı (Android Studio ve Xcode yok). İlk derlemede küçük sürüm uyumu düzeltmeleri gerekebilir.
