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
   yalnız ana ekrandan başlar; orada açık belge yoktur, yine de kurtarma kopyaları önce yazılır.
5. **Google Play'de yok:** Play kendi dışında kendini güncellemeyi yasaklar. Play paketi
   `-Pmo.selfUpdate=false` ile derlenir: güncelleme kodu kapalıdır ve internet, kurulum, bildirim
   izinleri manifeste hiç girmez (`android/app/src/selfUpdate/AndroidManifest.xml` yalnız GitHub
   yapılarına eklenir). Uygulamayı Play kurduysa (`installingPackageName == com.android.vending`)
   denetim çalışmaz, Ayarlar "Play Store'dan güncelleyin" der.

## Nasıl çalışır

- **CI** (`.github/workflows/ci.yml`, "Publish test build"): APK'lardan sonra `version.json` yükler:
  `versionCode`, `versionName`, `builtAt`, `commit`, fastlane `changelogs/default.txt`'den `notes`
  (tr/en) ve her APK için dosya adı, yapı türü (debug/release), ABI, boyut, SHA-256
  (`scripts/make_version_json.py`).
- **Uygulama**: açılışta, son denetimden 24 saat geçtiyse ve ilk açılıştan beri en az bir saat olduysa
  denetler; ayrıca ağ koşullu, günlük bir JobScheduler işi vardır (WorkManager eklenmedi). Çalışan yapı
  türüne ve ABI'ye uyan APK seçilir (debug ↔ `MobileOffice-Free.apk`, release ↔
  `MobileOffice-Free-yayin-denemesi.apk`). Yeni sürüm ana ekranda küçük bir kartla ve (izin varsa)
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
