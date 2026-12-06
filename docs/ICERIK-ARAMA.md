# Belgelerin içinde arama (VIZYON #7)

Ana sayfada bir sözcük yazan kişi, telefondaki belgelerden **metninde** o sözcük geçenleri bulur. İnternet yok,
hesap yok; belgelerin metni yalnız telefonda, uygulamanın kendi klasöründe tutulur. Durum: **Yapılıyor**.

## Kişi ne görür

- Ana sayfadaki arama kutusu dosya adında anında arar. İki harften sonra kutunun altında **"İçerikte ara"** çipi
  çıkar. Çip açıksa (seçim hatırlanır) yazmaya kısa bir ara verilince o görünümdeki belgelerin içinde de aranır.
- **Birden çok sözcük:** her sözcük dosyanın bir yerinde geçmelidir (VE), sıra önemsizdir: "ankara şirket",
  "Şirketin Ankara şubesi" geçen belgeyi bulur. Tırnak içi ("ankara şubesi") birebir öbek olarak aranır; tırnaklı
  öbek ile tek sözcükler karışabilir (`"ankara şubesi" kira`). Satır sonu ve fazla boşluk öbeği bölmez.
- Sonuçlar "İçinde geçenler (n)" başlığı altında: dosya adı, **eşleşme sayısı** ("12 eşleşme": sözcüklerin toplam
  geçiş sayısı, tırnaklı öbek bir sözcük sayılır) ve sözcüklerin en çoğunu bir arada tutan kısa bir parça. Parçadaki
  bütün aranan sözcükler belgede nasıl yazılmışsa öyle ("sirket" aranınca "Şirket") ve vurgulu gösterilir. Başka
  yerler de varsa "2 yer daha" ile en çok üç parça açılır.
- Sıralama: önce sorgunun öbek olarak geçtiği dosyalar (tek sözcükte her eşleşme), sonra bütün sözcüklerin yakın
  (aşağı yukarı bir cümle içinde) geçtiği dosyalar, sonra öbürleri; her grupta harfleri birebir tutanlar (yalnız
  büyük/küçük harf farkı) önce, yalnız şapkasız/noktasız eşleşenler sonra.
- **Dokununca belge açılır ve eşleşmeye gidilir:** belgenin kendi "bul" özelliği aranan sözcükle dolu açılır ve ilk
  eşleşmeyi gösterir: PDF ve Word'de motorun `find` komutu (arama çubuğu), Excel'de hücre bulma (`findCells`),
  sunularda slaytlarda bulma (`findText`, "Bul" çubuğu), düz metinde metin araması. Aranan, en iyi parçanın ilk
  vurgulu yeridir, belgede yazıldığı gibi: öbek varsa öbek, yoksa ilk sözcük.
- Okuma sürerken ilerleme çubuğu ve "Vazgeç" görünür. Okunamayan dosyaların sayısı ve **40 MB'tan büyük olduğu için
  okunmayan** dosyaların adları sonuçların üstünde yazar.
- **Ayarlar → İçerikte arama:** "Arama dizinini hazırla" (varsayılan açık) ve "Arama dizinini temizle" (kapladığı
  yer yazar; belgelere dokunulmaz).

## Türkçe eşleştirme

Eşleştirme Rust'ta yapılır (`rust/mo-ffi/src/search.rs`; katlama `rust/mo-convert/src/fold.rs`'te, sunularda
bulma da aynısını kullanır):

- `turkish_lowercase`: Türkçe kurallarla küçük harf (`İ` → `i`, `I` → `ı`).
- `search_fold`: önce Türkçe küçük harf, sonra şapka ve noktalar düşer: `ı`/`i`, `ş`/`s`, `ğ`/`g`, `ü`/`u`, `ö`/`o`,
  `ç`/`c`, `â`/`a`, `î`/`i`, `û`/`u`… Ayrışık yazılmış harflerdeki birleşen işaretler (`s` + U+0327) atılır; tipografik
  kesme ve tireler düz olanlarla eşleşir. Böylece "sirket", "ŞİRKET", "şırket" ve "Şirket" aynıdır.
- Bir boşluk dizisi (satır sonu, sekme, iki boşluk) tek boşluğa katlanır; öbek satır sonunda da bulunur.
- `search_terms(query)`: sorgunun katlanmış terimleri; her sözcük ayrı, tırnaklı öbek tek terim, tekrarlar atılır
  ("ankara şirket" → `["ankara", "sirket"]`). Kotlin her dosyanın `.fold`'unda bütün terimleri arar (öbeğin
  sözcüklerini tek tek: eski sürümün dizininde sözcükler arasında satır sonu kalmış olabilir), kesin kararı motor verir.
- `search_matches(text, query, context, max_passages)`: bütün terimler varsa `count` (toplam geçiş), `rank`
  (0 öbek, 1 hepsi yakın, 2 öbürleri), `exact` (her terim birebir de geçiyor), en çok `max_passages` parça
  (`SearchPassage`: vurgulu ve düz `SearchPart`'lar) ve `find` (açılan belgenin arayacağı yazı) döner. Parça seçimi:
  her geçişten başlayan en çok ~120 baytlık pencere, önce tuttuğu farklı sözcük sayısına, sonra öbeği tutup
  tutmadığına, sonra birebir geçiş sayısına göre sıralanır; seçilen parçalar birbirinin metnini tekrarlamaz.
  Terim başına en çok 4000 yer parça seçimine girer, hepsi sayılır; en çok 16 terim.
- `search_snippet(text, query, context)` (eski, tek öbek): önce birebir (Türkçe büyük/küçük harf dışında) eşleşme aranır, yoksa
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

## Belgede eşleşmeye gitme

`HomeScreen` sonucun `find` yazısını `AppRoot`'un `openDocument`'ına verir; belge açıldıktan sonra ilgili görünüm
modelinde `requestFind` bekler (`open()` önceki isteği siler; parolalı PDF'de kilit açılınca da kalır). Ekran
gösterilince `takePendingFind` ile bir kez alır:

- PDF, Word (`PagedScreen`): arama çubuğu açılır, `search()` motorun `findText`'ini çalıştırır, ilk eşleşmeye kaydırır.
- Excel (`SheetScreen`): bulma çubuğu yazıyla dolu açılır, `find()` → `findCells`, ilk hücre seçilir.
- Düz metin (`TextScreen`): arama çubuğu açılır, ilk eşleşen satıra kaydırılır.
- Sunu (`PagedScreen`, `SlidesViewModel`): "Bul" çubuğu açılır, `search()` motorun `findText`'ini çalıştırır, ilk
  eşleşmenin slaytına gidilir ve şekli çerçevelenir.

## Sunularda bulma ("Bul")

- Sunu ekranının üst çubuğunda **"Bul"**: PDF/Word arama çubuğunun aynısı (yazı kutusu, "3/12", önceki/sonraki;
  düğmelerin erişilebilir adları "Önceki eşleşme"/"Sonraki eşleşme"). Her eşleşme slaytında şeklin (tablo
  hücresinin) kutusu kadar vurgulanır; şu anki daha koyu. Çubuğun altında eşleşmenin yeri ("Slayt 3" ya da "Slayt 3
  notları") ve çevresindeki kısa parça, bulunan sözcük kalın.
- Motor tarafı `rust/mo-deck/src/find.rs`: `DeckDoc::find(query, max)` her slaytın metin şekillerini (`text_shapes`
  ile aynı liste: yer tutucular, metin kutuları, gruptaki şekiller, tablo hücreleri; gizliler hariç) okuma sırasıyla
  (yukarıdan aşağı, soldan sağa), sonra konuşmacı notlarını arar. Her eşleşme: slayt, şekil kimliği (notlarda 0),
  tablo hücresinin satır/sütunu, şeklin kutusu (nokta), şekil metninde karakter aralığı (Unicode kod noktası) ve
  kısa parça (`before` + `matched` + `after`). En çok 2000 eşleşme. Katlama içerikte aramayla aynı: "sirket"
  "Şirket"i, "ikinci" "İkinci"yi bulur. `mo-ffi`'de `SlidesDocument.findText` / `SlideFindHit`.
- **"Değiştir" → "Tümünü değiştir":** `DeckDoc::replace_all` bulunan her yeri (şekiller, hücreler, gruplar,
  notlar) tek değişiklikte, tek geri alma adımıyla değiştirir; modelin `edit::delete` / `edit::insert`
  komutlarıyla, çevredeki yazının biçimi korunur, yeni yazı eşleşmenin ilk harfinin biçimini alır. Bulunamazsa
  hiçbir şey değişmez. Kaç yer değiştiği yazar; her düzenlemeden sonra olduğu gibi arama yenilenir.
- Motor çağrıları belgenin motor iş parçacığında (`PagedViewModel.engine`) yapılır (değişmez 3).

Kotlin'de yeni arama yazılmadı (değişmez 2): her görünüm kendi var olan bulma yolunu kullanır.

## İş parçacıkları (değişmez 3)

Bütün motor çağrıları `ContentSearch`'ün kendi tek iş parçacığında (`Dispatchers.IO.limitedParallelism(1)`) ve
birer dosya olarak yapılır; arayüz iş parçacığından motor çağrılmaz. Arama ve arka plan hazırlığı aynı iş parçacığını
paylaşır, aynı dosyayı iki kez okumaz.

## Testler

- Rust: `mo-deck/src/find_tests.rs` (sunularda bulma: Türkçe harfler, gruplar, tablo hücreleri, notlar, tümünü
  değiştirme, geri alma ve kaydetme), `mo-convert/src/fold.rs`, `mo-ffi/src/search.rs` (Türkçe katlama, parça kesme, çok sözcüklü eşleşme ve sıralama — "ankara şirket" /
  "Şirketin Ankara şubesi", İ/ı —, tırnaklı öbek, sayım ve birden çok parça seçimi, DOCX/ODT/RTF/UDF/PDF/XLSX/CSV/TSV/PPTX okuma, tanımlayıcı
  ile okuma, sınır ve bozuk dosyada panik olmaması).
- JVM: `tools/jvm-smoke/src/test/kotlin/SearchTest.kt` (üretilen Kotlin bağlamalarıyla; `searchTerms`, `searchMatches`)
  ve `SlidesDocumentTest.kt` (`findText`, `replaceAll`).
- Emülatör, "Yeni özellikler" geçişi: "sirketluk" ile örnek DOCX bulunur, sonra "sirketluk denemesi" (başka
  paragrafta, önce geçen ikinci sözcük) ile yine bulunmalı ve eşleşme sayısı görünmeli (bulunmazsa WARN).
- Android birim testi: `ContentSearchTest` (önbellek yeniden deneme).

## Kalanlar

- Taranmış PDF'lerde metin yok: arama yalnız "Aranabilir yap" (OCR) sonrası kaydedilen PDF'de sözcük bulur.
- TIFF taramaları aranmaz (resimdir, metin katmanı yoktur); "Metni tanı (OCR)" ile kaydedilen aranabilir PDF aranır
  ([TIFF.md](TIFF.md)).
- Kelime başı/tam kelime araması ve "veya"/hariç tutma yok; sözcükler her zaman VE ile aranır.
- Açılan belge yalnız tek yazıyı (en iyi parçanın ilk vurgulu yeri) arar; çok sözcüklü sorguda öbür sözcükler belgede
  vurgulanmaz. Görünümlerin bulma özelliği öbeği satır sonunda bulamayabilir.
- Sunularda bulunan yer şeklin kutusuyla vurgulanır, sözcüğün kendisi değil; notlardaki eşleşme slaytta
  vurgulanmaz (yalnız çubuğun altında yazar). Bir düzenlemeden sonra arama yenilenir ve ilk eşleşmeye döner.
- ODS yazılamadığı için Rust testleri ODS okumayı örnek dosyayla denemiyor.
- Parola korumalı dosyalar okunamaz (okunamayan sayısına girer).
