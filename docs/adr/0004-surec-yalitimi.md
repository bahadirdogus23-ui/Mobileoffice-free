# ADR-0004: Süreç yalıtımı

- **Durum:** Kabul edildi (Faz 0 kapanışı, 7 Kasım 2026)
- **Bağlam:** Rapor §9.7 ve §16 (motorları ayrı bir süreçte çalıştırma seçeneği)

## Karar

Belge motorları şimdilik **uygulamayla aynı süreçte** çalışır. Ayrı süreç (`android:process` veya
`isolatedProcess` hizmeti) v1.0 öncesinde ancak çökme verisi gerektirirse eklenecek.

## Gerekçe

- Belge motorlarının büyük bölümü Rust ile yazılmıştır; bu, tüm yerel kodun bellek güvenli
  olduğunu kanıtlamaz. OCR, Tesseract4Android üzerinden C/C++ kitaplıklarını kullanır (ADR-0006);
  PDF görüntüleme de Android'in yerel `PdfRenderer` bileşenine dayanır (ADR-0003).
  Yerel bellek hataları ve süreç çökmeleri ayrıca değerlendirilmelidir.
- UniFFI sınırında yakalanabilen Rust `panic` hataları Kotlin'de bir istisnaya çevrilir
  (`mo-ffi/src/lib.rs`). Bu koruma yerel sinyalleri, bellek bozulmasını veya süreç sonlandırılmasını
  kapsamaz. Kilit zehirlenirse (`PoisonError`), belge kullanılmaya devam eder.
- Kotlin tarafında yakalanmayan hatalar `Diagnostics` ile kaydedilir ve kullanıcıya e-postayla
  bildirme imkânı sunulur. Kaydedilmemiş değişiklikler 30 saniyede bir kurtarma kopyasına alınır;
  ayrıca düzenleme duraklayınca ve uygulama arka plana geçince de (`RecoveryStore`); çökmeden sonra
  dosya yeniden açılınca geri yükleme önerilir. Kopyalar uygulamanın kendi klasörüne yazılır, açılan
  dosyaya asla yazılmaz. Kapsam: Word, sunu, hesap tablosu, PDF ve düz metin.
  - **PDF:** düzenlenen belge motorun kaydettiği hâliyle kopyalanır (bekleyen karartma işaretleri
    işaret olarak kalır). Geri yüklenen kopya düzenlenen belge olur; kaynak hâlâ açılan dosyadır ve
    o dosyaya yazılmaz, kaydetme her zamanki gibi yeni bir dosyaya yapılır. Parolalı bir PDF'nin
    kopyası da aynı parolayla şifrelidir; parola yalnızca bellekte tutulur ve kopyayı açmak için
    kullanılır. Kopya Java belleğinden geçtiği için 40 MB'tan büyük PDF'ler (açılan ya da
    düzenlenmiş hâli) kopya almaz.
  - **Düz metin:** düzenleyicideki taslak UTF-8 olarak kopyalanır; geri yükleme taslağı
    düzenleyiciye koyar, dosyaya bir şey yazmaz. Kopya, dosyanın kodlaması değil, taslağın kendisidir.
  - **Yeni çalışma kitabı:** dosyası olmayan yeni boş kitap (`SheetViewModel.newBlank`) yapay bir
    anahtar (`RecoveryStore.newKey()`, `bado-new:<zaman>`) alır; kopyaları bu anahtarla, aynı
    5 sn / duraklama / 30 sn döngüsüyle yazılır ve anahtar kopyanın yanında (`<anahtar>.new`)
    saklanır. Yeniden açılacak bir dosya olmadığı için `RecoveryStore.unsavedNew()` bu sahipsiz
    kopyaları listeler; ana ekran her biri için "Kaydedilmemiş yeni çalışma kitabı" kartı (kopyanın
    zamanıyla) gösterir. "Geri yükle" kitabı yine dosyasız ve kaydedilmemiş açar ("Kaydet" yeni bir
    belgedeki gibi yer sorar); "Sil" önce sorar, sonra kopyayı siler. Anahtar ilk başarılı "Farklı
    kaydet" ile biter (kaydetme sırasında yapılan düzenlemelerin kopyası yeni dosyaya taşınır) ya
    da kişi kitabı kaydetmeden kapatınca kopya silinir. Yeni Word belgesi, sunu ve şablondan
    belge bu boşluğa düşmez: önce kaydedilecek yer sorulur, dosya yazılır ve o dosya açılır;
    kopyaları da o dosyanın adresiyle tutulur.
- Ayrı süreç her belge için ek bellek, Binder üzerinden büyük bayt dizisi kopyası (sayfa
  resimleri) ve karmaşık yaşam döngüsü getirir. Bu maliyet şu an kazancından büyüktür.

## Yeniden değerlendirme ölçütü

Beta sürecinde motor kaynaklı yerel çökme oranı %0,5'i geçerse ya da güvenilmeyen kaynaklardan
gelen dosyalarla ilgili bir güvenlik açığı bulunursa, PDF ve CAD motorları ayrı bir süreçte
çalışacak şekilde taşınır. OCR/Tesseract kaynaklı yerel çökmeler de bu incelemeye dahil edilir;
OCR için ayrı süreç gereksinimi ayrıca değerlendirilir. Henüz cihaz matrisiyle doğrulanmış
bir yerel çökme oranı yoktur.
