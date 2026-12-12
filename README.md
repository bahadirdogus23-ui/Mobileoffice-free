# MobileOffice Free

Android için **ücretsiz, reklamsız, hesapsız ve internetsiz** çalışan ofis ve belge uygulaması (çalışma adı).

- Word (DOCX, DOC, ODT, RTF), Excel (XLSX, XLS, CSV) ve PowerPoint (PPTX) dosyalarını açma ve düzenleme
- PDF görüntüleme, açıklama ekleme, form doldurma, imzalama, birleştirme, bölme, tarama ve OCR
- DWG ve DXF çizimlerini görüntüleme
- Çok sayfalı TIFF taramalarını (faks, CCITT G3/G4) görüntüleme; PDF'ye ve aranabilir PDF'ye çevirme
- Görsel, metin, arşiv ve e-kitap dosyalarını açma; Türkiye'ye özgü UYAP UDF ve e-Fatura XML desteği

**Durum:** Faz 2–3 (düzenleme). Çalışan parçalar:
- **Word** (WordCraft): görüntüleme; yazma, kalın/italik/altı çizili, yazı tipi ve boyut, hizalama, madde/numara, başlık stilleri; resim, tablo, sayfa sonu ekleme; sürükleyerek seçme, kes/kopyala/yapıştır (biçimli), bul-değiştir; geri al/yinele; DOCX/ODT/RTF/MD/TXT/HTML olarak kaydetme, PDF'e dönüştürme. UYAP UDF görüntüleme, düzenleme ve **yine UDF olarak kaydetme**.
- **Excel** (GridCraft): hücre düzenleme, **Türkçe sayı ve formül girişi** (`1.250,5`, `=TOPLA(A1;A2)`, EĞER, DÜŞEYARA…), formül önerileri ve formül tuşları; hücre biçimleri (kalın, renk, dolgu, hizalama, ₺, %), satır/sütun ekleme-silme, Türk alfabesine göre sıralama, sayfa ekleme/yeniden adlandırma/silme; XLSX kaydetme, sayfa yapısıyla PDF.
- **PowerPoint** (DeckCraft): görüntüleme, tam ekran sunum (lazer noktası, süre, notlar), slayt metnini düzenleme, slayt ekleme/çoğaltma/taşıma/silme, PPTX kaydetme, PDF.
- **PDF** (PdfRenderer + PdfCraft): sayfa araçları (döndürme, silme, ayıklama, birleştirme), elle imza ve kayıtlı imzalar, kalem/fosforlu kalem/not, form doldurma (Türkçe harflerle), parola koyma/kaldırma ve parolalı PDF açma, küçültme, **kişisel veri karartma** (T.C. kimlik no, IBAN, telefon, e-posta), Türkçe duyarlı arama ve sesli okuma (tüm Android sürümlerinde), TXT ve JPEG'e dönüştürme.
- **TIFF taramaları** (mo-image): çok sayfalı TIF/TIFF (CCITT G3/G4, LZW, Deflate, PackBits, JPEG, sıkıştırmasız; 1 bit, gri, RGB, paletli); yakınlaştırma, sayfa küçük resimleri, sayfaya git, ekranda döndürme, paylaşma; tüm ya da seçili sayfaları ölçüsü ve çözünürlüğüyle **PDF olarak kaydetme**, telefonda metin tanıyıp **aranabilir PDF**, bir sayfayı PNG olarak kaydetme; asıl dosyaya hiç yazılmaz ([docs/TIFF.md](docs/TIFF.md)). *English:* multi-page TIFF scans: view, rotate on screen, share, save all or selected pages as PDF (searchable after on-device OCR) or one page as PNG; the original is never written.
- **Tarama ve oluşturma:** kamerayla belge tarama (köşe düzeltme, belge/siyah-beyaz görünüm), resimlerden PDF.
- **Diğer:** DWG/DXF görüntüleme (CADCraft), GİB e-Fatura/e-Arşiv/e-İrsaliye görüntüleme, görsel, düz metin (kodlama seçimi ve onarımı), ZIP; gece modu, sesli okuma, ses tuşlarıyla sayfa çevirme, yazdırma; ana ekranda Türkçe duyarsız dosya araması ve Türkiye'ye özel dosya filtreleri.
- **DWG/DXF ölçüm:** mesafe, zincir uzunluk, alan + çevre (çokgen ya da kapalı çizgiye/taramaya dokunarak), açı, yarıçap/çap, koordinat (X/Y/Z), eğim, ΔX/ΔY; uç, orta, merkez, kesişim, en yakın ve köşe noktasına yakalama; büyüteçle sürüklenebilen noktalar, geri al/yinele; INSUNITS'e göre mm/cm/m/km, m², dönüm, hektar ve ölçek çarpanı; ölçüm listesi (CSV paylaş, kopyala), dosyaya değil uygulamaya kaydedilir ([docs/CAD-OLCUM.md](docs/CAD-OLCUM.md)). *English:* DWG/DXF measuring — distance, chain, area + perimeter, angle, radius, coordinates, slope, ΔX/ΔY with object snaps, draggable points with a magnifier, undo/redo, unit conversion (dönüm, hectare), a measurement list with CSV export, kept in app storage, never in the drawing.
- **Dosya yönetimi** (ana ekran; satırın ⋮ düğmesi ve basılı tutup seçme aynı eylem listesini aynı sırayla açar): aç, düzenlemede aç, paylaş (birden çok dosya da), başka uygulamayla aç, klasörünü aç (telefonun dosya yöneticisi, Samsung'da Dosyalarım, dosyanın klasöründe açılır), yeniden adlandır, kopyasını oluştur, PDF'leri birleştir, dosya bilgisi, sil (onaydan sonra; Android 11+ çöp kutusuna, bildirimdeki **Geri al** ile hemen geri alınabilir). Ana ekrandaki **Çöp kutusu** bölümü silinen belgeleri asıl klasörü, boyutu ve kalan gün sayısıyla listeler: geri yükle, kalıcı olarak sil, çöp kutusunu boşalt (30 gün sonra Android kendisi siler; Android 10 ve öncesinde çöp kutusu yoktur, silme kalıcıdır). *English:* file management on the home list (the row's ⋮ and long-press selection offer the same actions in the same order): open, open for editing, share (several files too), open with another app, open folder (the phone's file manager at the file's folder; My Files on Samsung), rename, make a copy, merge PDFs, file details, delete (after confirmation; to the trash on Android 11+, with **Undo** in the snackbar). The home screen's **Trash** lists deleted documents with their original folder, size and days left: restore, delete permanently, empty trash (Android removes them after 30 days; Android 10 and earlier have no trash, so deleting is permanent).

**Kelime işlemci kaydetme biçimleri / Word save formats**

| Açılan / Opened | "Kaydet" / "Save" | "Farklı kaydet" / "Save as" | Not / Note |
|---|---|---|---|
| DOCX, DOCM, ODT, RTF, MD, HTML | Aynı dosyanın üzerine / over the same file | DOCX | Tam okunmayan dosya yalnızca "Farklı kaydet" / a file not read whole: "Save as" only |
| UDF (UYAP) | Aynı `.udf` dosyasının üzerine / over the same `.udf` | UDF ya da DOCX / UDF or DOCX | UDF'te yeri olmayanlar (liste, bağlantı, açıklama, e-imza…) kaydetmeden önce söylenir / anything a UDF cannot hold (lists, links, comments, the e-signature…) is named before saving ([docs/KAYIP-DENETIMI.md](docs/KAYIP-DENETIMI.md)) |
| DOC, DOTX, e-posta, e-kitap / e-mail, e-book | Yeni DOCX kopyası / a new DOCX copy | DOCX | Asıl dosya değişmez / the original stays as it is |

Kapsamlı rapor ve proje planı: [docs/RAPOR-VE-PLAN.md](docs/RAPOR-VE-PLAN.md)

**Kapsam sınırları:** RAR arşivleri desteklenmez; ZIP ve 7z okuyucuları vardır.
Eski PPT/PPS dosyalarında yalnız metin, notlar ve slayt ölçüleri içe alınır;
görseller, şekiller ve özgün biçim korunmaz. Bu destek tam sunum görüntüleme değildir.
Güncel doğrulama ve açık kabul işleri: [9 Kasım takip planı](docs/DOGRULAMA-TAKIBI-2026-11-09.md).

**Gizlilik / Privacy:** Uygulama belgelerinizi hiçbir yere göndermez; analitik, reklam, hesap ve izleme yoktur. İnternete yalnızca kendi güncellemesini denetlemek ve indirmek için bağlanır: projenin GitHub sürüm sayfasındaki `version.json` ve APK dosyaları; başka adres yoktur, isteklerde kişisel veri yoktur. Ayarlar › Hakkında › "Güncellemeleri otomatik denetle" ile kapatılabilir; indirilen APK, boyutu ve SHA-256'sı `version.json` ile tutmazsa silinir ve kurulmaz ([ADR-0007](docs/adr/0007-guncelleme-denetimi-icin-internet-izni.md)). Google Play sürümünde internet izni yoktur. *English:* the app never sends your documents anywhere; no analytics, ads, accounts or tracking. It goes online only to check for and download its own updates (`version.json` and the APKs on the project's GitHub release page, no other host, no personal data in requests). Turn it off in Settings › About › "Check for updates automatically"; a downloaded APK whose size or SHA-256 does not match `version.json` is deleted, never installed. The Google Play build has no internet permission.

**Güncelleme / Updates:** Test sürümü kurulduktan sonra yeni sürümleri kendisi bulur (günde en çok bir kez) ve ana ekranda "Yeni sürüm hazır" der; Ayarlar › Hakkında › "Güncellemeleri denetle" ile elle de denetlenir. Telefondaki uygulama başka bir anahtarla imzalandıysa (ör. kendiniz derlediyseniz) Android güncellemeyi kurmaz: eski uygulamayı bir kez kaldırın (belgeler kalır; kurtarma kopyaları ve ayarlar silinir). *English:* installed test builds find new versions themselves (at most daily) and say so on the home screen; check by hand in Settings › About › "Check for updates". If the installed app was signed with another key, Android refuses the update: uninstall the old app once (documents stay; recovery copies and settings are lost).

**Test sürümünü indir:** [MobileOffice-Free.apk](https://github.com/bahadirdogus23-ui/Mobileoffice-free/releases/download/gelistirme/MobileOffice-Free.apk). CI her başarılı derlemede bu dosyayı yeniler ([sürüm sayfası](https://github.com/bahadirdogus23-ui/Mobileoffice-free/releases/tag/gelistirme)). Bu bir geliştirme sürümüdür; kurmak için telefonda bilinmeyen kaynaklardan yüklemeye izin verin. Sonraki test sürümleri bunun üzerine kurulur. Bu dosya 64 bit ARM telefonlar içindir (son yılların hemen tüm telefonları, Android 8.0+); kurulmazsa [sürüm sayfasındaki](https://github.com/bahadirdogus23-ui/Mobileoffice-free/releases/tag/gelistirme) 32 bit ya da "hepsi bir arada" dosyasını deneyin.

## İlkeler

1. Ücretsiz ve reklamsız, her zaman
2. Hesap yok, analitik yok; belgeler cihazdan çıkmaz. İnternet yalnızca güncelleme denetimi için kullanılır (kapatılabilir)
3. Önce görüntüle, sonra düzenle; veri kaybı yok
4. Mobil için baştan tasarlanmış, herkes için erişilebilir
5. Türkçe birinci sınıf, açık kaynak ve şeffaf

## Teknik yaklaşım (özet)

- Arayüz: Kotlin ve Jetpack Compose
- Belge motorları: ArtCraft ekibinin MIT/Apache-2.0 lisanslı açık kaynak Rust motorları (WordCraft, GridCraft, DeckCraft, PdfCraft, CADCraft), UniFFI/JNI köprüsüyle
- Hızlı PDF görüntüleme: PDFium

Ayrıntılar, yol haritası, riskler ve karar bekleyen konular rapordadır.

## Derleme

Gerekenler: Rust (1.95+), JDK 17+, Android SDK, Android NDK (28.2.13676358 önerilir) ve `cargo-ndk`.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
scripts/build-native.sh            # libmo_ffi.so + Kotlin bağlamaları
cd android && ./gradlew assembleDebug
```

Her push'ta CI APK'yı derler; Actions sayfasındaki `mobileoffice-debug-apk` dosyası telefona kurulabilir.
Katkı kuralları: [AGENTS.md](AGENTS.md).

## Lisans

MobileOffice'in kendi kodu, seçiminize göre [MIT](LICENSE-MIT) **veya** [Apache 2.0](LICENSE-APACHE) lisanslıdır (8 Kasım 2026 kararı). Kullanılan motorlar ve kitaplıklar kendi lisanslarıyla gelir: ArtCraft motorları MIT/Apache-2.0, Tesseract ve Türkçe modeli Apache-2.0, `acadrust` MPL-2.0. Uygulamaya gömülü yazı tipleri hep değiştirilmeden (Özgün Sürüm) kullanılır: Source Sans 3 ve Source Serif 4 (© Adobe, SIL Open Font License 1.1, Ayrılmış Yazı Tipi Adı "Source"), Inter (© The Inter Project Authors) ve JetBrains Mono (© The JetBrains Mono Project Authors) SIL OFL 1.1 (Ayrılmış Ad yok), Ubuntu Light Ubuntu Font Licence 1.0. Slaytlar bunlardan yalnız Inter'i kullanır. ad tablosu değiştirilmiş (OFL'de "Değiştirilmiş Sürüm") bir yüz hiçbir yerde kullanılmaz ve PDF'lere gömülmez (gerekçe: [docs/TURKCE-METIN-DENETIMI.md](docs/TURKCE-METIN-DENETIMI.md), açık konu 1).

### Office uyumlu yazı tipleri

Slaytlar ve Word belgeleri için uygulama, Office yazı tipleriyle aynı harf genişliklerine sahip dört aileyi **değiştirilmeden** varlık (asset) olarak taşır (`android/app/src/main/assets/fonts/`, ilk sunum/belge açılırken arka planda motorlara verilir). Kaynak: Ubuntu 24.04 paketleri (`fonts-crosextra-carlito` 20230309-2, `fonts-crosextra-caladea` 20200211-2, `fonts-liberation` 1:2.1.5-3); dosyaların SHA-256 değerleri ve lisans metinleri `assets/fonts/LICENSES/` içinde, uygulamada Ayarlar › Hakkında › "Açık kaynak lisansları".

| Aile (4 kesim) | Karşılığı | Telif | Lisans | Ayrılmış Yazı Tipi Adı |
|---|---|---|---|---|
| Carlito 1.104 | Calibri | © 2013 The Carlito Project Authors; © 2010-2013 tyPoland Łukasz Dziedzic | SIL OFL 1.1 | "Carlito" |
| Caladea 1.001 | Cambria | © 2012 The Caladea Project Authors | SIL OFL 1.1 | yok |
| Liberation Sans 2.1.5 | Arial | © 2010 Google Corporation; © 2012 Red Hat, Inc. | SIL OFL 1.1 | "Liberation" (ve Google'ın "Arimo", "Tinos", "Cousine") |
| Liberation Serif 2.1.5 | Times New Roman | aynı | SIL OFL 1.1 | aynı |

Dışa aktarılan PDF'ler bu yazı tiplerinin yalnız kullanılan harflerini (alt küme) gömer. OFL bir belgeye gömülen yazı tipini belgenin lisansından ayrı tutar ve gömme için alt kümelemeyi ad değiştirme gerektirmeden kabul eder (OFL SSS); dosyalar uygulama içinde hiç değiştirilmez. Gömülmemiş Helvetica/Times ile yazılmış eski PDF'lerdeki Ğ ğ İ Ş ş harflerini Android'in PDF çizicisi göstermez; uygulama bu dosyaları ekranda, Liberation Sans/Serif'in gömüldüğü bir kopyadan gösterir (yalnız uygulamanın önbelleğinde; kişinin dosyası değişmez). Liberation Mono (Courier New) boyut için eklenmedi: Word eşaralıklı metni gömülü JetBrains Mono ile, slaytlar Inter ile çizer. "Calibri", "Cambria", "Arial" ve "Times New Roman" sahiplerinin ticari markalarıdır; bu yazı tipleri onlar değildir.

### Office-compatible fonts (English)

The app ships Carlito, Caladea, Liberation Sans and Liberation Serif (Regular/Bold/Italic/Bold Italic, SIL OFL 1.1, unmodified) as assets so slides and Word documents set in Calibri, Cambria, Arial or Times New Roman keep their line breaks. Exported PDFs embed subsets, which the OFL permits without renaming. PDFs set in non-embedded Helvetica or Times whose Ğ ğ İ Ş ş Android's renderer cannot draw are shown from a copy (in the app's cache only) with Liberation Sans/Serif embedded. Licence texts, copyright, Reserved Font Names and SHA-256 hashes: `android/app/src/main/assets/fonts/LICENSES/`. "ArtCraft" adı ve logoları uygulamada kullanılmaz.
