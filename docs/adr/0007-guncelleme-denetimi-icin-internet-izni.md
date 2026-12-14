# ADR-0007: Güncelleme denetimi için internet izni

- **Durum:** Kabul edildi (2 Aralık 2026, proje sahibinin açık kararı)
- **Değiştirdiği:** ADR-0005'teki "İnternet izni yoktur" maddesi; AGENTS.md değişmez kural 1
- **Bağlam:** Test sürümleri GitHub'daki "gelistirme" ön sürümünden kuruluyor. Kişiler yeni bir sürüm
  çıktığını bilmiyor, eski ve hatalı sürümlerde kalıyor; her seferinde sayfayı açıp APK indirmek de zahmetli.

## Karar

Uygulama, **yalnızca kendi güncellemesini denetlemek ve indirmek için** internete bağlanır. Bunun için
`INTERNET` izni eklenir (ayrıca ağın ölçülü olup olmadığını görmek için `ACCESS_NETWORK_STATE`, APK'yı
Android'in kurucusuna vermek için `REQUEST_INSTALL_PACKAGES` ve Android 13+'ta yalnız kişi açarsa
`POST_NOTIFICATIONS`).

Sınırlar (değişmez):

1. **Tek kaynak:** `https://github.com/bahadirdogus23-ui/Mobileoffice-free/releases/download/gelistirme/`
   altındaki `version.json` ve APK'lar. Yönlendirmeler elle izlenir; yalnız HTTPS ve yalnız `github.com`
   ile GitHub'ın indirme adresi `*.githubusercontent.com` kabul edilir (`UpdateCore.isAllowedHost`).
2. **Hiçbir kişisel veri gitmez:** istek gövdesi yoktur, çerez yoktur, kimlik/cihaz numarası yoktur;
   tarayıcı kimliği yalnız `BadoOffice/<sürüm>`. Belgeler, dosya adları, ayarlar, ölçümler hiçbir zaman
   gönderilmez. Analitik, izleme, reklam, hesap ve Google Play hizmetleri yine yoktur.
3. **Kişi kapatabilir:** Ayarlar › Hakkında › "Güncellemeleri otomatik denetle" (varsayılan açık).
   Kapalıyken uygulama kendiliğinden hiç bağlanmaz; yalnız kişi "Güncellemeleri denetle"ye dokunursa
   bağlanır. "Yalnızca Wi-Fi'de indir" (varsayılan açık) ölçülü ağda indirmeden önce sorar.
4. **Güvenli kurulum:** İndirilen APK'nın boyutu ve SHA-256'sı `version.json` ile birebir tutmazsa dosya
   silinir, asla kurulmaz. Kurulum Android'in kendi `PackageInstaller` onayından geçer. Güncelleme
   yalnız ana ekrandan başlar; orada açık belge yoktur, yine de kurtarma kopyaları önce yazılır ve
   kurulum bunları bekler: zamanında yazılamazlarsa hiçbir şey kurulmaz, kişiye söylenir.
5. **Google Play'de yok:** Play kendi dışında kendini güncellemeyi yasaklar. Play paketi
   `-Pmo.selfUpdate=false` ile derlenir: güncelleme kodu kapalıdır ve internet, kurulum, bildirim
   izinleri manifeste hiç girmez (`android/app/src/selfUpdate/AndroidManifest.xml` yalnız GitHub
   yapılarına eklenir). Uygulamayı Play kurduysa (`installingPackageName == com.android.vending`)
   denetim çalışmaz, Ayarlar "Play Store'dan güncelleyin" der.

## Nasıl çalışır

- **CI** (`.github/workflows/ci.yml`, "Publish test build"): APK'lardan sonra `version.json` yükler:
  `versionCode`, `versionName`, `builtAt`, `commit`, değişiklik günlüğünden (`docs/degisiklikler.json`)
  `changes` ve eski sürümler için `notes` (tr/en; günlük yoksa fastlane `changelogs/default.txt`) ve
  her APK için dosya adı, yapı türü (debug/release), ABI, boyut, SHA-256 (`scripts/make_version_json.py`).
- **Uygulama**: açılışta, son denetimden 24 saat geçtiyse ve ilk açılıştan beri en az bir saat olduysa
  denetler; ayrıca ağ koşullu, günlük bir JobScheduler işi vardır (WorkManager eklenmedi). Çalışan yapı
  türüne ve ABI'ye uyan APK seçilir (debug ↔ `MobileOffice-Free.apk`, release ↔
  `MobileOffice-Free-yayin-denemesi.apk`). Yeni sürüm ana ekranın üst çubuğunda çok küçük bir
  hapla ("Yeni sürüm dev.NNN"; dokununca ayrıntılar, × o sürüm için gizler, daha yeni sürüm yine
  görünür) ve (izin varsa)
  bildirimle duyurulur: "Güncelle", "Sonra", "Bu sürümü atla".
- **İmza:** CI yapıları depodaki debug anahtarıyla imzalanır. Telefondaki uygulama başka bir anahtarla
  imzalıysa Android güncellemeyi reddeder; uygulama bunu önceden (Android 9+) ya da kurulum hatasından
  tanır ve eski uygulamanın bir kez kaldırılması gerektiğini anlatır (belgeler güvende; kurtarma
  kopyaları ve ayarlar silinir).
- **Testler:** emülatör testi her açılışta `--ez org.mobileofficefree.app.extra.NO_UPDATE_CHECK true`
  gönderir (yalnız USB hata ayıklama açıkken dikkate alınır); ayrıca ilk saat kuralı veri silinen
  geçişleri korur.

## Sonuçlar

- Mağaza ve README'deki "internet izni yok" vaadi "internet yalnız güncelleme denetimi için,
  kapatılabilir" olarak değişti (README, VIZYON ilke 2, GIZLILIK, uygulama içi metinler).
- Play paketi bu izinleri taşımadığından Play veri güvenliği yanıtları değişmez (docs/GOOGLE-PLAY.md).
- F-Droid sürümü (ADR-0005, madde 3) çıkarken F-Droid'in kendi güncelleme yolu kullanılacaksa o yapı da
  `-Pmo.selfUpdate=false` ile derlenmelidir.

## Ek (10 Aralık 2026): Kurulum hataları ve güncellemeden sonra yeniden açılma

- **Kurulum durumu artık sessiz değil.** `PackageInstaller`'ın her yanıtı (durum kodu ve
  `EXTRA_STATUS_MESSAGE`) ile onay penceresinin nereden açıldığı Ayarlar › Ölçümler olay günlüğüne
  yazılır (kişisel veri yok). `STATUS_FAILURE_ABORTED` (onay penceresi kurulmadan kapandı) eskiden
  sessizce yok sayılıyordu; şimdi "Güncelleme kurulmadı" denir, "Yeniden dene" saklanan doğrulanmış
  dosyayı kullanır. `STATUS_FAILURE_BLOCKED` "Kurulum engellendi" der; Samsung'un Otomatik
  Engelleyici'si yalnız yükleyicinin mesajı onu anıyorsa adıyla söylenir (Samsung telefonlarda engel
  durumunda olası neden olarak ayrıca anılır).
- **Onay penceresi uygulamanın ekranından açılır** (ekrandaysa `MainActivity`'nin sonuç
  başlatıcısıyla, uygulamanın görevinde); ekranda değilse eskisi gibi alıcıdan.
- **"Bilinmeyen uygulamaları yükle" izni** için Ayarlar'a gidip izinle dönülünce kurulum kendiliğinden
  sürer (10 dakika içinde, aynı sürüm için).
- **"Sistem yükleyicisiyle kur"**: kurulum oturumu başarısız olursa doğrulanmış dosya, uygulamanın
  `FileProvider`'ı üzerinden (`cache/updates`) Android'in kendi yükleyicisine verilir. Yalnız kendini
  güncelleyen yapılarda; yeni izin yoktur.
- **Güncellemeden sonra yeniden açılma:** kurulum oturumu onaylanmadan hemen önce bir işaret
  (zaman + hedef sürüm) yazılır. Yeni sürüm `ACTION_MY_PACKAGE_REPLACED` aldığında (alıcı yalnız
  `src/selfUpdate/AndroidManifest.xml`'de; Play paketinde yoktur) işaret 10 dakikadan yeni ve kurulan
  sürüm hedefle aynıysa uygulama açılmaya çalışılır; Play'den ya da elle yapılan güncellemeler işaret
  yazmadığından uygulamayı asla açmaz. Android 8–9'da doğrudan açılır. Android 10 ve sonrasında
  (Samsung One UI 7–9 / Android 15–17 dahil) Android arka plandan etkinlik başlatmayı engeller ve bu
  durum için bir istisna yoktur; deneme yine yapılır ama asıl yol, kişi güncelleme bildirimlerini
  açtıysa "BadoOffice güncellendi — açmak için dokunun" bildirimidir. `SYSTEM_ALERT_WINDOW`, tam ekran
  bildirim ya da tam zamanlı alarm izni kullanılmaz. İlk açılışta birkaç saniyelik "Güncellendi:
  dev.NNN" hapı görünür; kaydedilmemiş işler için kurtarma sorusu her zamanki gibi gelir.

## Ek (12 Aralık 2026): Her güncellemede gerçek değişiklikler

- **Sorun:** `notes` sabit bir dosyadan (fastlane `default.txt`) geliyordu; her sürüm aynı metni gösteriyordu.
- **Değişiklik günlüğü:** `docs/degisiklikler.json`, en yenisi üstte; her kayıt `at` (ISO zaman, yalnız tarih
  verilirse o günün sonu, UTC), `tr`, `en` ve isteğe bağlı `kind` (`yeni`, `iyileştirme`, `düzeltme`). Kişinin
  fark edeceği her değişiklik aynı commit'te bir kayıt ekler (AGENTS.md).
- **version.json:** `changes` en fazla 80 kayıt ve 32 KB (dosya, uygulamanın okuduğu 64 KB'ın altında kalır);
  `notes` en yeni 10 kayıttan üretilir. Sürüm sayfasının metni de en yeni 10 Türkçe kaydı listeler.
- **Uygulama:** yapı, HEAD commit'inin zamanını `BuildConfig.BUILT_AT` olarak taşır (CI `MO_BUILT_AT`). Güncelleme
  penceresi "Bu sürümde neler var" başlığıyla bu zamandan yeni kayıtları, kişinin dilinde, türe göre gruplu
  gösterir (8'den uzunsa "Tümünü göster"); yeni kayıt yoksa ya da yapı zamanı bilinmiyorsa en yeni 5'i
  "Son değişiklikler" olarak. Güncelleme başlarken bu liste `SharedPreferences`'a yazılır; yeni sürüm
  "Güncellendi" hapına dokunulunca onu "Neler yeni" olarak gösterir. Yeni bağlantı, yeni adres, kişisel veri yoktur.

## Ek (14 Aralık 2026): Kendini güncellemeyi engelleyen telefonlar

- **Sorun:** Bazı Samsung telefonlar (Android 17) kurulum oturumunu onaydan sonra
  `STATUS_FAILURE_ABORTED` · "Self update is blocked by unknown source package" ile reddeder; Android'in
  kendi yükleyicisi ("Sistem yükleyicisiyle kur") ise çalışır. Kişi her seferinde önce başarısız bir onaydan geçiyordu.
- **Değişiklik:** Mesaj (`Locale.ROOT` ile küçük harfe çevrilip) "blocked by unknown source" içeriyorsa
  `UpdateCore.isSelfUpdateBlocked` doğrudur; bu bir iptal değil engel sayılır (`InstallBlocked`). Aynı denemede
  doğrulanmış dosya kendiliğinden sistem yükleyicisine verilir (kurtarma kopyaları beklenir, yeniden açılma işareti
  yazılır). Engel, o sırada kurulu `versionCode` ve `Build.FINGERPRINT` ile `SharedPreferences`'a yazılır; sonraki
  güncellemeler kurulum oturumunu atlayıp (indirme yine SHA-256 ile doğrulanır) doğrudan sistem yükleyicisini açar
  (`UpdateCore.preferSystemInstaller`). Sistem güncellenince (parmak izi değişir) ya da daha eski bir sürüm
  kurulunca kayıt silinir ve oturum yeniden denenir. Her karar Ölçümler olay günlüğüne yazılır. Yeni izin, yeni adres yoktur.
