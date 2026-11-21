# PDF: Resmi koruyarak OCR ile karartma — 21 Kasım 2026

Başlangıç: Claude'un güncel `fa7d398` tabanı. Önceki yerel çalışma
`backup/dev214-before-claude-sync` dalında korunuyor; eski arayüz değişiklikleri
bu tabana topluca uygulanmadı. Bu çalışma APK üretmez veya yayın yapmaz.

## Yeniden üretilen sorunlar

1. Claude'un JPEG XObject düzeltmesi mevcut; ancak sayfa içeriğine doğrudan
   yazılmış **inline JPEG** (`BI … ID … EI`) için motor hâlâ resmin tamamını
   kaldırıyordu. Sayfa boyutundaki bir tarama üzerinde küçük bir işaret,
   sayfa resmini ortadan kaldırıyordu. Yeni test düzeltme öncesinde bunu
   yeniden üretti.
2. **Karartılacakları bul** yalnız hazır metin katmanını okuyordu. OCR ayrı
   bir araçtı ve karartmaya bağlı değildi. Ayrıca Aranabilir yap, 20'den çok
   metin karakteri olan sayfaları atlıyordu; başlığı metin, gövdesi resim olan
   karma sayfalar bu nedenle tanınmıyordu.

## Değişiklikler

- Karartma panelinde **Resimlerdeki yazıları da tara (OCR)** varsayılan açık.
  Resim içeren sayfalar, yerel metinleri olsa da telefonda okunur. Yalnız
  yerel metin araması istenirse kapatılabilir. Bulunan işaretleri uygulama
  adımı yine ayrıdır; kişi sonucu kontrol edip kalıcı karartmayı onaylar.
- PDF resimleri motor üzerinden tespit edilir; Kotlin PDF yapısını ayrıştırmaz.
  Hazır metinle aynı konumdaki OCR sözcükleri tekrar eklenmez. Tekrarlanan OCR
  aynı gizli metni çoğaltmaz.
- OCR toplama aşamasında belge değiştirilmez. Sayfa okuma/tanıma hataları
  sessizce atlanmaz. Tarama iptal edilebilir; kapanmış veya aynı URI ile
  yeniden açılmış başka oturuma eski sonuç uygulanmaz. Sayfa bit eşlemleri
  iptal sırasında da bırakılır.
- Toplanan OCR sözcükleri ile işaret bulma, motorun belge kopyasında birlikte
  tamamlanır. Hatalı bir sayfa, yarım metin katmanı veya yarım işaret listesi
  bırakmaz. Aynı toplu işlem Aranabilir yap için de kullanılır.
- Inline resimler karartmadan önce eşdeğer Image XObject'lere alınır;
  matrisler, ham resim baytları ve resim dışı içerik korunur. İç içe Form
  XObject'ler gerektiğinde kopyalanır; aynı formu paylaşan işaretsiz sayfa
  değiştirilmez. İşaret altındaki pikselleri temizleme işini mevcut motor yolu
  yapar. Parse edilemeyen veya bütçe dışı içerikte işlem reddedilir; sayfa
  resmini sessizce kaybetme yolu kullanılmaz.
- Resim koruma taraması, çizicinin okuyabildiği 50 form derinliğine çıkarıldı.
  Kaynak sınırında kalan resimler sessizce atlanmaz; işlem değiştirmeden reddedilir.
- `pdfcraft-content` mevcut sabit PdfCraft commitinden doğrudan kullanılır;
  motor sürümü değişmedi. Üretilen bağlayıcılar ve native kitaplıklar commit'e
  alınmaz.

## Doğrulama

- Yeni motor testleri: inline taramanın kalan pikselleri, başka sayfayla
  paylaşılan ve kaynakları üstten alan form, 20 form derinliğindeki tarama,
  mevcut yerel metin/OCR tekrarlarının korunması ve hatalı toplu OCR'nin
  belgeyi değiştirmemesi.
- `scripts/check-pdf-redaction.sh`: kaydedilen PDF Poppler ile tekrar okunur;
  58 kimlik ve korunacak metin kontrolüne ek olarak inline tarama çizilir.
  İşaretin içindeki piksellerin siyah ve dışındaki geniş resim bölgesinin
  korunduğu, Python standart kitaplığıyla doğrulanır.
- JVM testi yeni OCR sayfa/sözcük kayıtlarını gerçek native bağlayıcıdan
  geçirir; kimlik karartılır, kalan sözcük ve tarama resmi kayıttan sonra durur.
- Tesseract modeli ve ön işleme bu çalışmada değiştirilmedi. Motor/JVM
  testlerinde tanınmış sözcükler sabit girdidir; bunlar cihazdaki OCR
  doğruluğunu ölçmez. Kullanıcının sorunlu özgün PDF'si henüz paylaşılmadı.
  Cihazda tarama, iptal, önizleme, kaydet/aç ve resmin korunması yeniden denenmeli.

Test derlemesindeki mevcut fuzz sözlüğü tür çıkarımı hatası ve paket XML
denetimindeki Clippy uyarısı da giderildi.

Sonuçlar:

- `cargo fmt --all --check`: geçti.
- `cargo clippy -p mo-pdf -p mo-ffi --all-targets -- -D warnings`: geçti.
- PDF 60, FFI 7, dönüştürme/paket denetimi 28, fuzz yardımcıları 3 test:
  toplam 98 Rust testi geçti.
- Android `:app:testDebugUnitTest :app:lintDebug`: 100 test geçti,
  lint hata vermedi; mevcut uyarılar var.
- JVM motor bağlantısı: son native derlemeyle 29 test geçti.
- Poppler ile bağımsız metin ve sayfa görüntüsü kontrolleri geçti.
- Kullanıcının özgün PDF'si ve gerçek cihazdaki yeni akış henüz doğrulanmadı.

## Devam: OCR kutusunun tamamını karartma ve tekrar arama

İki ek kusur testle yeniden üretildi ve düzeltildi:

- OCR'nin görünmez metninin taban çizgisi tanınan kutunun altına konuyordu.
  Sabit sürümdeki metin okuyucusunun em kutusu taban çizgisinin %20 altına ve
  %80 üstüne uzandığı için işaret, kutu yüksekliğinin %20'si kadar aşağı
  kayıyordu. Resimdeki yazının üstü karartma dışında kalabiliyordu. Taban
  çizgisi, döndürülmüş kutunun kendi yönü boyunca kutunun içine alındı.
- Karartılacakları bul tekrar çalıştırıldığında aynı kutuya ikinci işaret
  ekleniyordu. Artık mevcut işaretlerin kapladığı kutular tekrar eklenmez.
  Kontrol sayfa ve geometriye göredir; aynı kimliğin diğer sayfadaki yeri ve
  sonradan aranan başka sözcükler atlanmaz. İşaretleri kaydedip yeniden
  açtıktan sonraki arama da bu kontrolü kullanır.

Yeni test, CropBox başlangıcı sıfır olmayan bir taramayı dört yönde döndürüp
OCR kutusunun iki kenarındaki gerçek resim piksellerini kontrol eder. Poppler
kontrolü de `-cropbox` ile aynı görünür sayfayı çizerek üst/alt kenarların
karardığını, başka bölgelerin ve kalan metnin korunduğunu doğrular.

Bu devamda PDF motorunun 62 testi ve `cargo clippy -p mo-pdf --all-targets --
-D warnings` geçti. `scripts/check-pdf-redaction.sh` dört yönün görüntü/metin
denetimiyle genişletildi ve geçti. Android kaynakları ve native arayüz imzaları
değişmedi; APK üretilmedi. Güncel host kitaplığıyla 29 JVM testi de geçti.
