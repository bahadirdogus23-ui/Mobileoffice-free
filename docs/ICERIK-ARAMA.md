# Belgelerin içinde arama (VIZYON #7)

Ana sayfada bir sözcük yazan kişi, telefondaki belgelerden **metninde** o sözcük geçenleri bulur. İnternet yok,
hesap yok; belgelerin metni yalnız telefonda, uygulamanın kendi klasöründe tutulur. Durum: **Yapılıyor**.

## Kişi ne görür

- Ana sayfadaki arama kutusu dosya adında anında arar. İki harften sonra kutunun altında **"İçerikte ara"** çipi
  çıkar. Çip açıksa (seçim hatırlanır) yazmaya kısa bir ara verilince o görünümdeki belgelerin içinde de aranır.
- Sonuçlar "İçinde geçenler (n)" başlığı altında: dosya adı ve eşleşmenin çevresinden kısa bir parça; eşleşen
  sözcük belgede nasıl yazılmışsa öyle ("sirket" aranınca "Şirket") ve vurgulu gösterilir. Dokununca belge açılır.
- Harfleri birebir tutan sonuçlar (yalnız büyük/küçük harf farkı) önce, yalnız şapkasız/noktasız eşleşenler sonra.
- Okuma sürerken ilerleme çubuğu ve "Vazgeç" görünür. Okunamayan dosyaların sayısı ve **40 MB'tan büyük olduğu için
  okunmayan** dosyaların adları sonuçların üstünde yazar.
- **Ayarlar → İçerikte arama:** "Arama dizinini hazırla" (varsayılan açık) ve "Arama dizinini temizle" (kapladığı
  yer yazar; belgelere dokunulmaz).

## Türkçe eşleştirme

Eşleştirme Rust'ta yapılır (`rust/mo-ffi/src/search.rs`):

- `turkish_lowercase`: Türkçe kurallarla küçük harf (`İ` → `i`, `I` → `ı`).
- `search_fold`: önce Türkçe küçük harf, sonra şapka ve noktalar düşer: `ı`/`i`, `ş`/`s`, `ğ`/`g`, `ü`/`u`, `ö`/`o`,
  `ç`/`c`, `â`/`a`, `î`/`i`, `û`/`u`… Ayrışık yazılmış harflerdeki birleşen işaretler (`s` + U+0327) atılır; tipografik
  kesme ve tireler düz olanlarla eşleşir. Böylece "sirket", "ŞİRKET", "şırket" ve "Şirket" aynıdır.
- `search_snippet(text, query, context)`: önce birebir (Türkçe büyük/küçük harf dışında) eşleşme aranır, yoksa
  katlanmış eşleşme; sonuç `before` + `matched` + `after` olarak, kelime sınırında kesilmiş ve satır sonları boşluğa
  çevrilmiş döner (`exact` birebir eşleşmeyi söyler).

## Metin nasıl okunur

- `document_text_fd(name, fd, max_chars)` (ve bayt alan `document_text`): dosyanın uzantısına göre o biçimi açan
  motor köprüsüyle (`mo-pdf`, `mo-word`, `mo-grid`, `mo-deck`) metni okur. Kotlin'de ayrıştırıcı yoktur.
  - PDF: sayfaların metni (en çok 2000 sayfa; taranmış, metni olmayan PDF'de sözcük çıkmaz).
  - DOCX/DOC/ODT/RTF/UDF/HTML/EPUB/e-posta/vCard: WordCraft'ın açtığı her şey, sayfa metni.
  - XLSX/XLS/XLSB/ODS/CSV/TSV: sayfa adları ve hücrelerin görünen metni (en çok 200 000 hücre).
  - PPTX/PPT/ODP: slaytlardaki metin kutuları.
  - TXT ve benzeri düz metin: kod sayfası tanınarak (Windows-1254 Türkçe dahil).
- Metin en çok 2 000 000 karakterle kesilir. Motor paniği `catch_unwind` ile yakalanır, hata olarak döner.
- Dosya `ParcelFileDescriptor` ile `"r"` kipinde açılır; baytlar Java belleğine kopyalanmaz. **Açmak hiçbir şey yazmaz.**

## Dizin

- `filesDir/search-index/` altında her dosya sürümü için iki dosya: `<anahtar>.txt` (metin) ve `<anahtar>.fold`
  (`search_fold` sonucu). Anahtar, adres + boyut + değiştirilme zamanının SHA-1'idir: dosya değişince yeni anahtar
  olur ve yeniden okunur. Bir aramada her dosyanın yalnız `.fold`'u okunur; metin yalnız eşleşmede okunur.
- Kayıt önce geçici dosyaya yazılır, sonra yerine taşınır; yarıda kalan okuma bir sonraki aramada yeniden denenir.
  Okunamayan dosya önbelleğe yazılmaz.
- **Arka planda hazırlama:** ana sayfa açıkken, liste geldikten 5 saniye sonra, henüz okunmamış belgeler birer birer
  okunur (dosyalar arasında kısa bir ara). 15 MB'tan büyük dosyalar arka planda okunmaz, kişi aradığında okunur.
  Bir belge açılınca ya da Ayarlar gösterilince durur, sonra kaldığı yerden sürer. Listeyi bitirince listede
  olmayan (silinmiş ya da değişmiş) dosyaların kayıtları silinir.
- Yalnız uygulamanın zaten listelediği dosyalar (MediaStore / tüm dosyalara erişim ya da seçilen klasörler,
  son açılanlar) okunur; yeni izin yoktur.

## İş parçacıkları (değişmez 3)

Bütün motor çağrıları `ContentSearch`'ün kendi tek iş parçacığında (`Dispatchers.IO.limitedParallelism(1)`) ve
birer dosya olarak yapılır; arayüz iş parçacığından motor çağrılmaz. Arama ve arka plan hazırlığı aynı iş parçacığını
paylaşır, aynı dosyayı iki kez okumaz.

## Testler

- Rust: `mo-ffi/src/search.rs` (Türkçe katlama, parça kesme, DOCX/ODT/RTF/UDF/PDF/XLSX/CSV/TSV/PPTX okuma, tanımlayıcı
  ile okuma, sınır ve bozuk dosyada panik olmaması).
- JVM: `tools/jvm-smoke/src/test/kotlin/SearchTest.kt` (üretilen Kotlin bağlamalarıyla).
- Android birim testi: `ContentSearchTest` (önbellek yeniden deneme).

## Kalanlar

- Taranmış PDF'lerde metin yok: arama yalnız "Aranabilir yap" (OCR) sonrası kaydedilen PDF'de sözcük bulur.
- Kelime başı/tam kelime araması ve birden çok sözcüğü ayrı ayrı arama yok; sorgu bir bütün olarak aranır.
- Bir dosyada yalnız ilk eşleşme gösterilir; belge açılınca o yere gidilmez.
- ODS yazılamadığı için Rust testleri ODS okumayı örnek dosyayla denemiyor.
- Parola korumalı dosyalar okunamaz (okunamayan sayısına girer).
