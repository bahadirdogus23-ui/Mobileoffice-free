# ADR-0010: Dosyalar Java belleğine bütünüyle alınmaz

- **Durum:** Kabul edildi (25 Aralık 2026)
- **Bağlam:** 160 MB'lık bir PPTX "Failed to allocate a 159787824 byte allocation … growth limit
  268435456" hatasıyla açılmadı. AGENTS.md değişmez kural 4 ve 7, Rapor §9 R6

## Sorun

Android, telefonda ne kadar bellek olursa olsun bir uygulamanın Java yığınını sınırlar (çoğu
telefonda 256 MB). Word, Excel, PowerPoint, çizim ve TIFF dosyaları motora tek bir `ByteArray` ile
veriliyor, kaydedilen belge de öyle alınıyordu. 130 MB dolayından büyük bir dosya bu yüzden hiç
açılmıyor; açılabilen büyük bir dosya da kaydedilemiyor, kurtarma kopyası alınamıyordu. Motorların
kendisi yerel bellekte çalışır ve bu sınıra takılmaz. PDF'ler zaten dosya tanıtıcısıyla okunuyordu.

## Karar

1. **`FileBytes` (mo-ffi).** Bütün bir dosyayı yerel bellekte tutan UniFFI nesnesi. Uygulama dosyayı
   1 MB'lık parçalarla doldurur (`ContentResolver.wholeFile`, `File.wholeFile`) ve motora verir
   (`openFile`); motor dosyayı okuyunca bırakır. Kaydetme, dışa aktarma ve kurtarma kopyası da
   `FileBytes` döndürür (`saveFile`, `exportFile`, `exportPdfFile`…); uygulama parça parça yazar.
   `openInputStream` / `openOutputStream` kullanılmaya devam eder, yani tanıtıcı vermeyen
   sağlayıcılarda da çalışır.
2. **Önce dosya hazırlanır, sonra hedef açılır.** `"wt"` hedefi boşalttığı için hazırlama hatası
   kişinin dosyasına dokunmaz (ADR-0008).
3. **Bellek sorusu.** Yerel bellek biterse Android uygulamayı sormadan kapatır. 50 MB ve üstü bir
   dosyanın tahmini gereksinimi (`OpenMemory`: boyutunun yaklaşık dört katı) boş belleğe sığmıyorsa
   dosya açılmadan önce sorulur; çizimlerdeki pencerenin aynısıdır ("Yine de aç" / "İptal"). Küçük
   dosyalar için hiç sorulmaz.
4. **Kurtarma kopyaları.** Değişmeyen belge yeniden kopyalanmaz; uzun süren bir kopyadan sonra on
   katı kadar beklenir (`RecoveryPace`). Önceden kaydedilmemiş bir belge hiç değişmese de her 30
   saniyede baştan yazılıyordu.

5. **Resimler gerektiği boyutta açılır.** 12 megapiksellik bir fotoğraf açılınca 48 MB, 200
   megapiksellik 800 MB tutar. Slayt ve Word çizicileri resmi göründüğü boyuta en yakın boyutta açıp
   öyle saklar (`vendor/deckcraft-render`, `vendor/wordcraft-render`, `PATCHES.md`); çok büyük bir JPEG
   baştan küçük çözülür. Excel'de resimler ekrana geldikçe,
   göründükleri boyutta okunur ve bir bütçe kadar tutulur (`SheetPictures.kt`); eskiden sayfadaki hepsi
   açılışta tam boyutta alınıyor, 60 fotoğraflı bir tablo 3 GB'a gidiyordu.
6. **Belgeye eklenen fotoğraf önce hazırlanır** (`UprightPicture.kt`). Telefon dik çekilen fotoğrafı yan
   yatık saklayıp yanına dönüşünü yazar (EXIF); Office programları ve motorlar bu nota bakmaz. Fotoğraf
   döndürülmüş, en çok 2560 piksel ve PNG, JPEG ya da GIF olarak eklenir. "Resimden PDF"te pikseller
   olduğu gibi kalır, sayfa döndürerek çizer; EXIF (konum dahil) PDF'e girmez.
7. **Belgeden yapılan PDF'e fotoğrafın sayfada göründüğü kadarı girer.** PDF gönderilmek için yapılır;
   12 megapiksellik fotoğraflar olduğu gibi girince 140 MB'lık bir rapor çıkıyordu. Word'de en az 220
   dpi (Office'in baskı ayarı) kalan küçük kopya (`mo-word/src/photos.rs`, `mo-convert/src/photos.rs`),
   Excel'de motorun kullandığı 150 dpi (`mo-grid/src/photos.rs`), sunumda slaydın çizildiği 200 dpi;
   hepsi JPEG. Yazı, çizgi ve düz renkler kayıpsız kalır (`vendor/deckcraft-pdf`,
   `vendor/gridcraft-pdf`, `PATCHES.md`). **Belgedeki fotoğrafa dokunulmaz:** kaydedilen dosyada
   kişinin fotoğrafı bayt bayt aynıdır (`mo-ffi` `pdf_photos_tests`).

## Sonuçlar

- Java yığınında bir belgenin en çok bir parçası durur; büyük dosya yerel bellekte açılır.
- Sınama: `mo-ffi` `bytes::tests`, JVM duman testi, emülatörde 160 MB'lık sunumu açıp düzenleyip
  kaydeden `save-pptx-huge` adımı. Fotoğraflar: `mo-deck` ve `mo-word` `tests/large_photo.rs`,
  emülatörde dik çekilmiş bir fotoğrafı slayta ekleyen `photo` adımı.
