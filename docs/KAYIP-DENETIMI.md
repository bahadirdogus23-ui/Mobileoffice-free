# "Kaydet" (üzerine kaydetme) kayıp denetimi — 2026-11-13

Plan maddesi: **Belge kaybı (P1)**, AGENTS.md değişmez kuralı 4 ("kullanıcı verisini asla kaybetme").

Çıkış noktası: GridCraft'ın büyük sayfaları açarken sessizce kesmesi
([upstream-notlar/gridcraft-satir-siniri.md](upstream-notlar/gridcraft-satir-siniri.md)). Aynı türden hata şudur:
motor dosyayı **kısmen** açar (bozuk bir parçayı atlar, sınırı aşan XML'i yarıda bırakır, okumadığı öğeleri hiç
modele almaz), belge yine de açılır ve uygulama "Kaydet" ile **asıl dosyanın üzerine** yazar. Okunmayan her şey o an
kalıcı olarak silinir.

Bu belge uygulamanın asıl dosyanın üzerine yazabildiği her yolu listeler. Satır numaraları sabitlenmiş üst kaynak
işlemelerine göredir (`rust/Cargo.toml`): WordCraft `c4fafc2`, DeckCraft `55e5ee5`, GridCraft `11bb673`,
PdfCraft `20eebc1` (PDF bölümündeki PdfCraft satırları güncellemeden sonra `0f22627`e göre). Motorlara dokunulmadı;
algılama `mo-*` köprülerinde.

## Ortak düzeltme

Her köprü açarken "bu dosya tam okundu mu?" sorusunu yanıtlar ve UniFFI ile uygulamaya verir:

| Köprü | UniFFI | Ne zaman `true` / dolu |
|---|---|---|
| `mo-grid` | `SheetDocument.openedIncomplete()`, `truncatedSheets()`, `sharedStringsKept()`, **`unreadSheets()`**, **`skippedParts()`**, **`losses(): List<SheetLoss>`** | Kesilen sayfa / metin listesi (önceki işleme), **hiç okunamayan sayfa, atlanan parça (stiller, açıklamalar, çizimler…), motorun geri yazmadığı her şey (sınırı aşan köprüler, dilimleyiciler, `.xlsx` içinde makro, senaryolar…)** |
| `mo-word` | **`WordDocument.openedIncomplete()`, `losses(): List<WordLoss>`** | Bozuk/sınır aşan parça, adıyla uyuşmayan biçim, motorun okumadığı dipnot, açıklama, şekil, nesne, form, resim, web içeriği… |
| `mo-deck` | **`SlidesDocument.openedIncomplete()`** | Okunamayan slayt (motor uyarısı), **sessizce atlanan asıl slayt/düzen/not/resim parçası, yarıda kesilmiş XML**, `.ppt`/`.odp`'den dönüştürme |

Paket (zip) denetimi `mo-convert/src/package.rs` içindedir: her girdi açılır (CRC denetimi), motorun ayrıştırdığı her
XML parçası motorun kendi sınırlarıyla (öğe sayısı, derinlik, öznitelik, bayt) ve kapanmamış öğe aranarak okunur.

Uygulama (`WordViewModel`, `SlidesViewModel`, `SheetViewModel`) böyle bir dosyada:
- üzerine yazmaz (`savesInPlace` / `canSaveInPlace` = `false`): değişiklikten sonra üst çubukta "Kaydet" yine görünür, ama
  nedenini tek satırla söyleyip (`inPlaceBlock`: tam okunmadı, eski biçim, önbellekteki geçici kopya) "Farklı kaydet"i açar;
  kapatırken sorulan soruda (`UnsavedChangesDialog`) "Kaydet" yerine bu neden yazar, "Farklı kaydet", "Kaydetmeden çık",
  "Vazgeç" kalır (2026-11-16);
- "Farklı kaydet" ile asıl dosya seçilirse yazmaz, `save_over_incomplete` / `save_over_truncated` iletisini gösterir;
- motorun kendi biçiminde yazamadığı dosyada (`.xls`, `.xlsb`, `.ods`, `.csv`; `.doc`…; `.ppt`, `.odp`)
  "Kaydet" önce kısa bir açıklama gösterir (`SaveAsCopyDialog`: "Bu dosya eski Excel (.xls) biçiminde… yeni bir .xlsx
  kopyası oluşturulacak; asıl dosya değişmez", "Farklı kaydet (.xlsx)" / "Vazgeç"); seçici aynı adı yeni uzantıyla,
  açılan dosyanın klasöründe (sağlayıcı izin verirse) önerir. "Farklı kaydet" yeni bir .xlsx/.xlsm, Word'ün kendi
  biçimlerinden biri ya da PPTX yazınca oturum o dosyada sürer (Office gibi): sonraki "Kaydet" onun üzerine yazar.
  Yeni dosyada belgenin bütün hâli olduğu için "tam okunmadı" engeli orada kalkar; asıl dosyaya hiç dokunulmaz
  (2026-11-20). `.xlsm` artık kendi biçiminde kaydediliyor (GridCraft VBA projesini `.xlsm`'e geri yazar,
  `macros_block_saving_over_an_xlsx_but_not_an_xlsm`); Word'de `.rtf` ve `.odt` zaten kendi biçiminde kaydediliyordu;
- açılışta neyin okunamadığını Türkçe/İngilizce olarak (`values/`, `values-tr/`) notların **başında** gösterir.

Tam açılan dosyalarda davranış değişmedi (testler: motorun örnek DOCX/PPTX'i, boş belgeler, düz RTF/HTML/MD).

## Kelime işlemci (`WordViewModel`, `IN_PLACE` = docx, docm, odt, rtf, md, txt, html, htm, udf)

"Kaydet" dosyayı **kendi uzantısının yazıcısıyla** yazar (`WordDoc::export(fileName)` → `save_bytes`); DOCX bayt
olarak `.odt`'ye yazılmaz. `.doc`, `.dotx`, e-posta/e-kitap vb. her zaman "Farklı kaydet" (DOCX). `.udf` 2026-11-28'den
beri kendi biçiminde kaydedilir (`mo-word/src/udf/write.rs`, aşağıda "UYAP UDF").

| Biçim | Kısmi açılma riski (üst kaynak) | Durum |
|---|---|---|
| DOCX/DOCM | Açılmayan zip girdisi atlanır (`crates/docx/src/package.rs:225`, `:247`); stiller, numaralandırma, ayarlar, dipnot, son not, açıklama parçası ayrıştırılamazsa atlanır (`read.rs:192-194`, yalnızca `log::warn`); ana belge dışı XML esnek okunur, kapanmamış öğeler kapatılır = yarıda kesilen parça kısmen okunur (`xml.rs:336`, `:461`); 8.000.000 öğe / 256 derinlik / 1024 öznitelik sınırı (`xml.rs:15-19`) | **Bu işlemede düzeltildi**: `Loss::Damaged` |
| DOCX adlı başka biçim | `.docx` adlı RTF/OLE/HTML içeriğine göre açılır (`crates/engine/src/io.rs:275`), kaydet DOCX'e çevirirdi | **Düzeltildi**: `Loss::OtherFormat` |
| ODT | İçe aktarıcı dipnot, açıklama, metin kutusu, çizim şekli, form, alan bildirimlerini hiç okumaz (`crates/formats/src/odt.rs:11`, `odt/body.rs:516-531`); bozuk XML akışı orada bitirir (`odt/xml.rs:51`); 8'den derin tablo, 64'ten derin liste düşer; resim bütçesi 256 MB (`odt/limits.rs:2`) | **Düzeltildi**: `Notes`, `Comments`, `Shapes`, `Objects`, `Forms`, `Other`, `Damaged`, `Pictures` |
| RTF | Dipnot, açıklama, nesne, şekil (`shpinst`, `do`), dizin girdileri atlanır (`crates/formats/src/rtf/word.rs:287-292`); PNG/JPEG dışı resim (WMF/EMF) düşer (`rtf/text.rs:151`); 512'den derin grup | **Düzeltildi** (WMF yalnızca `nonshppict` yedeğiyse sayılmaz) |
| HTML/HTM | Baytlardan açıldığından başka dosyadaki resimler yüklenemez, yalnızca `alt` metni kalır (`crates/formats/src/lib.rs:54`, `html/builder.rs:613`); `script`, `style`, `link`, `head` atılır (`html/builder.rs:511`) | **Düzeltildi**: `Loss::WebContent` (yalnızca satır içi biçimli basit sayfalar üzerine kaydedilir) |
| Markdown | Başka dosyadaki resim alt metni olur, dışa aktarım her resmi yer tutucu yazar (`crates/formats/src/markdown.rs:7-10`); ön bilgi (front matter) ve HTML korunmaz | **Düzeltildi**: `Pictures`, `Other`, `WebContent` |
| UDF | WordCraft'ın UDF okuyucusu yok; `mo-word/src/udf.rs` belgeyi kurar, `udf/write.rs` geri yazar. Okuyucunun tanımadığı gövde öğesi ya da özniteliği (`TabSet`, `Bulleted`…, bilinmeyen öğe), çözülemeyen resim kaydedilen dosyada olmazdı | **Düzeltildi**: `losses.rs` `udf()` → `Formatting`, `Other`, `Pictures`; üst/alt bilgi, `<properties>`, `<styles>` ve diğer zip girdileri olduğu gibi korunur. Kaydetmeden önce ayrıca `save_losses` (aşağıda) |
| TXT | `.txt` Metin ekranında açılır (aşağıda); kelime işlemciye gelmez | Güvenli |
| Kalan | Tam okunan DOCX/ODT/RTF'de bile yazıcı her şeyi aynen geri yazmaz (tema bağları vb., [KAYIPSIZ-KAYIT-KORPUSU.md](KAYIPSIZ-KAYIT-KORPUSU.md)); ODT/RTF yazıcıları alt kümedir (`odt.rs:3-8`, `rtf.rs:3-8`), stiller sadeleşir. 50.000'den fazla üst bilgi/not/açıklama parçası (`docx/src/read.rs:54`) algılanmıyor (gerçekçi değil). Büyük harf duyarsız yinelenen zip adları (`package.rs:286`) algılanmıyor | **Kalan**: bilinen yazıcı kayıpları korpus betiğinde izleniyor; algılama yalnızca okuma tarafını kapsar |

### UYAP UDF (2026-11-28)

Sahibinin bildirimi: "UDF'ler düzenlendikten sonra UDF olarak kaydolmuyor." Artık açılan bir `.udf` "Kaydet" ile kendi
üzerine (tüm dosya `"wt"` ile, bayt dizisi önce bellekte hazırlanır) UDF olarak yazılır; "Farklı kaydet" UDF ya da DOCX
sunar (`SaveFormatDialog`). Kurtarma kopyası DOCX olarak tutulur; geri yüklenince `WordDocument.adoptOriginal` ile asıl
UDF'in parçaları ve e-imza bilgisi yeni belgeye geçer.

- **Okuma** (`udf.rs`): HTML'e çevirmek yerine WordCraft belgesi doğrudan kurulur; böylece okunan her özellik yazılabilir.
  Ofsetler UTF-16 birimidir (UYAP Java Swing), her paragrafın son parçası `\n`'ini kapsar. Swing `StyleConstants` adları:
  `family`, `size`, `bold`, `italic`, `underline`, `strikethrough`, `superscript`, `subscript`, `foreground`, `background`
  (Java ARGB), `Alignment` (0 sol, 1 orta, 2 sağ, 3 iki yana), `LeftIndent`, `RightIndent`, `FirstLineIndent`,
  `SpaceAbove`, `SpaceBelow` (punto), `LineSpacing` (ek satır oranı); paragrafın `resolver` stili yazı tipini verir.
  Sekme durakları (`TabSet="72.0:0:0,283.5:1:1"`: konum, Swing `TabStop` hizası 0 sol/1 sağ/2 orta/4 ondalık/5 çubuk ve
  dolgusu 0 yok/1 nokta/2 tire/3 alt çizgi; bu biçimde olmayan `TabSet` `Formatting` olarak bildirilir). Listeler
  (`Bulleted`/`BulletType`, `Numbered`/`NumberType`, `ListId`, `ListLevel` 1'den başlar): her (tür, `ListId`) bir
  WordCraft listesi olur, adı (`udf-list:b|n:<tür>:<ListId>`) yazarken aynı öznitelikleri geri verir; tanınmayan türler
  en yakın listeyle gösterilir ama dosyadaki adıyla yazılır. Tablolar (`columnSpans` oranları, `colspan`, `borderNone`,
  `tableName` tablo başlığında saklanır), base64 resimler (PNG/JPEG/GIF…), `page-break`, sayfa (`pageFormat` kenar
  boşlukları, yön, üst/alt bilgi uzaklığı). Bir parçanın sınırı bir emojinin (iki UTF-16 birimi) ortasına düşerse emoji
  bölünmez, ilk parçaya gider.
- **Yazma** (`udf/write.rs`): her parça çözümlenmiş yazı tipi/boyut/biçimiyle `<content>`, sekme `<tab>`, resim bir
  boşluk üzerinde `<image>`; sekme durakları `TabSet`, listeler (dosyanın kendi türü ve `ListId`'si; uygulamada
  yapılan madde işaretli liste `BULLET_TYPE_ELLIPSE`, "1." numaralı liste `NUMBER_TYPE_NUMBER_DOT`, `ListId` dosyanın
  listelerininkinden büyük); satırlar `rowName="rowN" rowType="dataRow"`; satır/sütun/sayfa sonu paragrafı böler (sayfa sonu `<page-break>` içinde bir satır sonu). Asıl dosyanın zip
  girdileri aynı sırayla ham kopyalanır, `content.xml` yerinde yeniden yazılır; `sign.sgn` (e-imza) eski metni
  imzaladığı için **bırakılır** ve bu kaydetmeden önce söylenir. `<template>` öznitelikleri, `<properties>` (kenar
  boşlukları güncellenerek), `<styles>` korunur; üst/alt bilgi öğeleri, üst bilginin metni gövdeden önce, alt bilgininki sonra olmak üzere ofsetleri
  taşınarak aynen yazılır. CDATA içindeki `]]>` bölünür; geçersiz öznitelik adları yazılmaz.
- **Kaydetmeden önce uyarı**: `WordDocument.saveLosses(name)` (UDF için; diğer biçimlerde boş) belgede UDF'in
  tutamayacaklarını verir: UDF türü olmayan listeler (Romen rakamı, harf, çok düzeyli…), orta nokta dolgulu sekme,
  bağlantılar, paragraf kenarlığı/gölgesi, punto cinsinden satır
  aralığı, A4 dışı kâğıt, birden çok sayfa düzeni, yüzen resim (`Formatting`); açıklama, dipnot, şekil, nesne, form;
  belgede oluşturulan üst/alt bilgi ve izlenen değişiklikler (`Other`); açılışta okunamayanlar; e-imza (`Signature`).
  Doluysa `WordViewModel.save` yazmadan önce `SaveLossDialog` gösterir ("Yine de kaydet" / "İptal").
- **Testler** (`mo-word/src/udf_tests.rs`): "İşçi ğüşıöç" yazıp kalın aç/kapat → yaz → oku aynı görünür; ikinci yazım
  bayt bayt aynı; geçerli XML; aynı zip girdileri ve sıra; UTF-16 ofsetleri (😀); paragraf/karakter biçimi, tablo,
  resim, sayfa, üst bilgi korunması; satır/sayfa sonu; e-imza; liste/bağlantı uyarısı; kurtarma; bozuk UDF'ler açılıyorsa
  kaydedilip yeniden açılır. JVM: `WordDocumentTest.savesAnEditedUdfAsUdf`.
  `mo-word/src/udf_corpus_tests.rs`: testte üretilen sentetik UDF derlemi (dilekçe: bütün karakter/paragraf biçimleri,
  sekme durakları, sayfa sonu, üst/alt bilgi; liste: madde işaretli iki düzey, `ListId` ile ayrılan numaralı listeler,
  bilinmeyen numara türü; tablo: `tableName`, sütun oranları, birleşik hücre, hücre içinde kenarlıksız tablo; resim:
  PNG/GIF; unicode: emoji, bayrak, birleşik nokta, `]]>`, XML karakterleri; imzalı). Her biri kayıpsız açılır,
  değiştirilmeden yaz → oku aynı görünür (metin, parçalar, paragraf, liste, sekme, tablo, resim, sayfa), diğer zip
  girdileri ve üst/alt bilgi metni aynı kalır; ortaya yazı ekleme, kalın aç/kapat ve sona paragraf ekleme sonrası
  dokunulmayan her paragraf aynı kalır. Hiçbir öğenin göstermediği metin (`Other`) ve okunamayan `TabSet`
  (`Formatting`) bildirilir.
- **2026-12-24, UYAP editörünün davranışına göre düzeltilenler** (kaynak: açık kaynaklı `feelere/uyap-udf`,
  `mtalhayasar/Adalex-RichTextToUDF` ve `saidsurucu/UDF-Toolkit` projelerinin gerçek UYAP dosyaları ve editör üzerindeki
  gözlemleri; kod alınmadı): boş `<page-break/>` editörde sayfayı kesmez, dosyanın kendi sayfa sonlarının içine bir satır sonu yazılır (paragraf içine elle eklenen sayfa sonu ilk kayıtta hâlâ boş yazılır); yalnız tam sayı
  punto okunur ("10.5" ve "14.0" 12 punto çizilir), boyut yuvarlanır ve `Formatting` olarak bildirilir; `Hanging` (asılı
  girinti) okunur ve yazılır; `paperOrientation` Java `PageFormat`'tır (0 yatay, 1 dikey, 2 ters yatay); belge stilinin
  paragraf öznitelikleri (`SpaceAbove`…) okunur, belgede sıfırsa açıkça sıfır yazılır; `resolver` parça ve paragrafta
  izlenir; dosyada stil adı yoksa `<elements>`'e eklenmez; resmin altındaki karakter U+FFFC'dir; üst bilgi metni gövdeden
  önce gelir. Form alanları (`<field>`, `<data>`) hâlâ düz metne döner ve `Other` olarak bildirilir.
- **Kalan / doğrulanmamış**: gerçek UYAP örneği depoda yok; biçim okuyucu ve kamuya açık bilgiyle sentetik örneklerden
  çıkarıldı. UYAP Doküman Editörü'nün yazılan dosyayı açtığı cihazda denenmedi. `columnSpans`
  biriminin punto sayılması ve resim genişliğinin punto sayılması okuyucunun varsayımlarıdır. Tablo sütun oranları tam
  sayıya yuvarlanır (ilk yazımda ±1 punto). `TabSet` biçimi, liste öznitelik adları ve `ListLevel`'in 1'den başlaması da
  varsayımdır (`ListLevel="0"` ilk düzey okunur, `1` yazılır). `borderCell`/`borderNone` dışındaki kenarlık değerleri ve
  `dataRow` dışındaki satır türleri `Formatting` olarak bildirilir. Okuyucunun bilmediği öznitelikler "üzerine
  kaydetme"yi kapatır, "Farklı kaydet" ile UDF yine yazılabilir (o biçimler olmadan, uyarıyla).

## Hesap tablosu (`SheetViewModel`, yalnızca `.xlsx` ve `.xlsm` üzerine kaydedilir)

| Risk (üst kaynak) | Durum |
|---|---|
| 1.000.000 öğe sınırı sayfayı keser, "is damaged; kept N rows" (`crates/xlsx/src/sheet_read.rs:112`); paylaşılan metinler kesilir (`read.rs:197`) | Önceki işlemede düzeltildi (`truncatedSheets`, `sharedStringsKept`). Ayrıştırılamayan sayfa da bu yoldan "0. satırda kesildi" olarak gelir. Sınırın kendisi GridCraft `c0ee120` ile upstream'de düzeldi (artık yalnızca ağaçta tutulan öğeleri sayıyor); algılama başka kesmeler için yerinde |
| Okunamayan sayfa boş sayfa olarak açılır (`read.rs:279`), iletişim/makro sayfası (`read.rs:270`) ve grafik sayfası (`passthrough/read.rs:187`) kaydedilmez | **Bu işlemede düzeltildi**: `unreadSheets()` |
| Ayrıştırılamayan isteğe bağlı parça atlanır: tema, stiller, açıklamalar, çizimler, tablolar (`read.rs:88`) | **Düzeltildi**: `skippedParts()` |
| `chart sheet "X" was dropped: …` (`passthrough/read.rs:232`): grafik sayfası geçiş bütçesini aşınca silinir | **Bu işlemede düzeltildi**: `unreadSheets()` kapsamına alındı |
| Motorun "kaybettim" uyarıları (GridCraft `c0ee120`): köprü sınırları (`sheet_read/parts.rs:16-41`), koşullu biçim türü/sınırı ve Excel 2010 uzantısı (`rules.rs:114-120`, `sheet_read.rs:865`), okunamayan/düz hücreye dönen özet tablo (`read.rs:356`, `pivot/read.rs`), okunamayan VBA (`read.rs:463`), Python parçası (`python_part.rs`), veri tablosu ve sınırı aşan paylaşılan formül (`sheet_read.rs:698-736`), tarih filtresi (`parts.rs:87`), okunamayan tarih/sayı hücresi (`sheet_read.rs:578-587`), hücre içi resim (`richdata.rs`, `sheet_read.rs:600-606`), bağlı resim, desteklenmeyen grafik, gömülü nesne, gruplanmış şekil (`drawing.rs:161-207`), geçişin düşürdüğü özel özellikler, özel XML, veri bağlantısı, dış bağlantı, sorgu tablosu, yazıcı ayarı, denetim ve OLE nesnesi, üst/alt bilgi resmi (`passthrough/read.rs:190-395`), sesli okunuş çakışması (`read.rs:79`) | **Bu işlemede düzeltildi**: `losses()` (`mo-grid/src/losses.rs` `from_warnings`). Uyarı metniyle eşleşir, her ifade `reads_the_engines_loss_warnings` ile sabitlendi; "dropped/skipped/not kept/not supported…" diyen bilinmeyen yeni bir uyarı da kayıp sayılır (`Other`). Kayıp sayılmayanlar: olmayan parçaya başvuru (`missing part`, `missing picture`, parçası olmayan grafik/sayfa/makro), Excel'in de tutamayacağı içerik (ızgara dışı hücre, bozuk sesli okunuş, ana hücresi olmayan paylaşılan formül, olmayan paylaşılan metne başvuru) ve korunduğunu söyleyenler ("kept for saving", "links … were kept", `.xlsm`'de "macros … were kept") |
| Motorun **uyarısız** atladıkları: dilimleyici ve zaman çizelgesi (`passthrough.rs:146-150` yeniden yazılan türler arasında, okuyucu modellemiyor), Power Pivot veri modeli, sayfa özel özellikleri, paylaşılan çalışma kitabı düzeltmeleri, adlandırılmış sayfa görünümleri, gizlilik etiketleri (bilinmeyen ilişki türleri), grafik üstü şekiller (`chartUserShapes`), mürekkep (`contentPart`, `drawing.rs:204`), sayfada senaryo, birleştirme, özel görünüm, izlenen hücre, akıllı etiket, web yayımlama, DrawingML üst/alt bilgi (`sheet_read.rs:216-341` `_ => {}`), okunmayan sayfa uzantıları (`sheet_read.rs:823`: yalnızca koşullu biçim, doğrulama, mini grafik okunur; `x14:protectedRanges`, web uzantıları…), filtrede tarih gruplaması (`parts.rs:67`), çalışma kitabında `fileSharing` (değiştirme parolası, salt okunur önerisi), özel görünümler, web yayımlama nesneleri ve slicer/zaman çizelgesi/veri modeli uzantıları | **Bu işlemede düzeltildi**: `losses()` (`from_package`): ilişki türleri (bilinen-korunan listesi dışındaki her tür kayıp), çalışma kitabı ve sayfa öğeleri/uzantıları paketten okunur. Sayfa XML'inin yalnızca `</sheetData>` sonrası akışla taranır (hücreler bellekte tutulmaz) |
| `.xlsx` içinde VBA projesi: okuyucu tutar ("kept but not executed") ama yazıcı makrosuz pakete yazmaz (`write.rs:422`) | **Bu işlemede düzeltildi**: `SheetLoss.MACROS` (yalnızca `.xlsx`/`.xltx`; `.xlsm`'de korunduğu sınandı) |
| Korunduğu sınananlar (aç → kaydet → yeniden aç): dış çalışma kitabı bağlantısı, özel XML, veri bağlantısı, özel belge özellikleri, köprüler, veri doğrulama, koşullu biçim, mini grafikler, birleştirilmiş hücreler, sayfa ve çalışma kitabı koruması, tanımlı adlar; korpus dosyası (açıklama, doğrulama, ad, filtre…) | Engellenmez (`what_the_engine_writes_back_does_not_block_saving_over_the_file`, `corpus_round_trip` artık `openedIncomplete` olmadığını da denetler) |
| Uygulama | `SheetViewModel`: her kayıp türü için Türkçe/İngilizce not (`sheet_loss_*`) ve `.xlsx`'te `save_in_place_off`; `canSaveInPlace` = `false`. "Farklı kaydet" ile asıl dosya seçilirse satır kesilmişse `save_over_truncated`, değilse `save_over_incomplete` |
| Kalan | Yazıcının biçim aslına uygunluğu (grafik biçimlendirmesi, grafik stil/tema parçaları, ad öznitelikleri `function`/`vbProcedure`, birden fazla pencere, açıklama kutusu biçimi, sesli okunuş ayarları, son sıralama durumu, yoksayılan hata işaretleri, küçük resim) "kayıp" sayılmıyor ([KAYIPSIZ-KAYIT-KORPUSU.md](KAYIPSIZ-KAYIT-KORPUSU.md)). Gerçekçi olmayan sınırlar algılanmıyor: 65.536 dinamik dizi aralığı, 16.384 özet tablo alanı (`sheet_read.rs:156-164`, `pivot.rs:46`). Grafik sayfasına bağlı tanımlı adlar (`read.rs:382`) okunmuyor. Bilinmeyen zararsız bir uzantı ya da ilişki türü yanlışlıkla "Farklı kaydet"e zorlayabilir (veri kaybı değil) |

## Sunu (`SlidesViewModel.savesInPlace`: pptx, ppsx, potx)

Yazıcı uzantıya göre PPTX/PPSX/POTX yazar (`deckcraft_pptx::export_as`). `.ppt`/`.odp` her zaman "Farklı kaydet".

| Risk (üst kaynak) | Durum |
|---|---|
| Okunamayan slayt atlanır ve **uyarı olur** (`crates/pptx/src/read.rs:478`) ama uygulama yine de üzerine kaydediyordu | **Bu işlemede düzeltildi** |
| Açılmayan, 512 MB'tan büyük, bütçeyi aşan zip girdisi sessizce atlanır (`opc.rs:60-91`); asıl slayt eksikse atlanır ve varsayılan konur (`read.rs:525`, `:532`); 96 MB'tan büyük ya da ayrıştırılamayan XML parçası yok sayılır; yarıda kesilen XML kısmen okunur (`xml.rs:303`) | **Düzeltildi**: paket denetimi |
| `.pptx` adlı `.ppt`/`.odp` içeriği dönüştürülerek açılır, kaydet PPTX yazardı | **Düzeltildi** |
| 10.000'den fazla slayt (`read.rs:427`) | **Kalan** (gerçekçi değil) |

## PDF (`PdfViewModel`)

Asıl dosyanın üzerine kaydetme **yok**: düzenlenmiş PDF, sıkıştırma, sayfa çıkarma, birleştirme, OCR metni hep yeni
dosyaya ("-duzenlendi.pdf", "-kucuk.pdf") yazılır. Yazıcı tam yeniden yazar (`mo-pdf/src/lib.rs:104`, `written` →
`write_full`);
PdfCraft sınırla açılmış belgeyi kaydetmeyi kendisi reddeder (PdfCraft `0f22627`: `crates/cos/src/writer.rs:260`, `:403`).
Karartma işaretleri karartılmadan kayıt açılmaz (`PagedScreen` `startSave`).

**Durum**: güvenli. PdfCraft'ın açılışta yaptığı onarımlar (`repair_log`, `cos/src/document/objects.rs:90`: yeniden kurulan
çapraz başvuru tablosu, eksik başlık, atlanan nesne numaraları…) artık köprüden geliyor (`PdfDoc::open_notes`,
UniFFI `PdfDocument.openNotes()`) ve `PdfViewModel.openedNotice` ile Word/Sunu notları gibi gösteriliyor
(`pdf_repaired` + motorun ilk satırları). 40 MB'tan büyük dosyalar açılışta motorla açılmadığından bu bildirim ilk
düzenleme, arama ya da kayıtta gelir. **Kalan**: kişi seçicide asıl dosyayı seçerse onarılmış belge üzerine
yazılabilir (kişi önceden uyarılmış olur; kayıt engellenmiyor).

| Risk (üst kaynak) | Durum |
|---|---|
| Sayfa ağacı bulunamayan ya da boş, ağır bozuk dosya PdfCraft'ta hatasız ve **0 sayfayla** açılıyordu (`organize::page_count` → `NoPageTree` ya da 0); uygulama boş görüntüleyici gösteriyor, kayıt ~430 baytlık boş bir PDF yazıyordu. Asıl dosya yerinde kalsa da kişi yeni dosyayı belgesi sanıp asıl dosyayı silebilirdi | **Düzeltildi**: `PdfDoc::open` böyle dosyayı `PdfError::NoPages` ile reddeder (UniFFI `MoException.NoPages`); uygulama "Dosya açılamadı: … hiçbir sayfası okunamadı, dosya çok bozuk" (`pdf_no_pages`) sorununu "Bildir" ile gösterir. Android'in görüntüleyicisi 0 sayfa verirse de aynı hata. Birleştirme (her iki "PDF ekle" yolu) böyle dosyayı adıyla reddeder (`merge_no_pages`); kaydetme, sayfa çıkarma, sıkıştırma ve görüntü kopyası sayfasız belge yazmaz (`written`) |

## Metin (`TextViewModel`)

Kendi kodlaması ve satır sonlarıyla, `"wt"` ile üzerine yazar. 16 MB'tan (`MAX_BYTES`) büyük dosya kesilerek açılır
ama o zaman düzenlenemez (`TextUiState.editable`), kayıt yolu yoktur. Windows-1254'te tanımsız baytlar kayıtta
"yazılamaz" hatası verir (sessiz kayıp değil). **Durum**: güvenli. **Kalan (düşük)**: bozuk UTF-16 dizileri açılırken
U+FFFD'ye dönüşür ve kayıtta öyle yazılır; karışık satır sonları tek türe çevrilir.

## Diğerleri

| Tür | Üzerine kaydetme | Durum |
|---|---|---|
| CAD (DWG/DXF) | Yok; yalnızca PDF'e dışa aktarım | Güvenli |
| Resim, arşiv, e-fatura | Yok (salt okunur) | Güvenli |
| Yeni belge / şablon (`HomeScreen`) | Kişinin seçtiği yeni dosyaya yazar | Güvenli |
| Kurtarma kopyası | Uygulamanın önbelleğine yazar; geri alınınca kaynak dosyanın "tam okunmadı" bayrağı korunur | Güvenli |
| Ana ekranda yeniden adlandırma, kopya, silme (`FileOps`, `FileActions`) | Aşağıda | Güvenli |

### Ana ekranda dosya yönetimi (2026-11-20)

Ana listenin ⋮ menüsü ve seçim çubuğu dosyanın kendisini değiştirir; kurallar:

- **Silme asla onaysız değildir.** Önce uygulamanın kendi penceresi dosya adını ve ne olacağını söyler: Android 11+'da
  MediaStore'un bildiği her dosya (kendi adresiyle, yoluyla ya da Dosyalar uygulamasından seçilmişse
  `MediaStore.getMediaUri` ile bulunur) `MediaStore.createTrashRequest` ile **sistemin çöp kutusuna** taşınır
  ("30 gün içinde geri alınabilir"); Android gerekirse kendi onayını da sorar. Çöp kutusu yoksa (Android 10 ve öncesi,
  dizine alınmamış dosya, SAF belgesi) pencere "kalıcı olarak silinecek, geri alınamaz" der. Çöp kutusu isteği o an
  reddedilirse dosyalar silinmez; ayrı bir ikinci "kalıcı olarak sil" onayı istenir. Kalıcı silme: "Tüm dosyalara
  erişim" ile `File.delete`, yoksa `MediaStore.createDeleteRequest` (sistem onayı), Android 10'da
  `RecoverableSecurityException` onayı, SAF'ta `DocumentsContract.deleteDocument`. Kişi sistem onayında "hayır"
  derse hiçbir dosya silinmez (çoklu seçimde kalanlar da).
- **Hiçbir dosyanın üzerine yazılmaz.** Yeniden adlandırmada hedef adın klasörde olup olmadığı önce sorulur (dosya
  yolu, MediaStore `RELATIVE_PATH`, SAF klasörü); kopya `"<ad> (kopya).ext"`, varsa `(kopya 2)`… adını alır ve
  `createNewFile` / yeni MediaStore kaydı / `createDocument` ile **yeni** bir dosyaya yazılır. Kopyalama yarıda
  kalırsa yalnızca uygulamanın o an oluşturduğu yarım kopya silinir, asıl dosyaya dokunulmaz. Klasöre yazılamıyorsa
  sistemin "Kaydet" penceresi açılır; aynı dosya seçilirse reddedilir.
- **Ad değişince hiçbir şey eski adresi göstermez:** son açılanlar listesi kaydı (yeri ve okuma ilerlemesiyle),
  kurtarma kopyası (`RecoveryStore.move`) ve listenin adı izler. MediaStore yeniden adlandırması adresi korur.
  Silinen dosyanın son açılanlar kaydı ve kurtarma kopyası da silinir.
- **Uzantı korunur:** pencere yalnızca uzantısız adı seçer; uzantı değişirse uyarı gösterilir. Boş ad, `/ \ : * ? " < > |`,
  nokta ile başlayan ve 255 bayttan uzun adlar reddedilir (`FileNames`, birim testli; uzantı karşılaştırması
  `Locale.ROOT`).
- Bütün dosya işleri ana iş parçacığı dışında yapılır. Ana ekran açıkken hiçbir belge açık olmadığından açık bir
  belgenin adresi eskimez.
- **Kalan (düşük):** aynı dosya son açılanlarda başka bir adresle (ör. Dosyalar uygulamasından açılmış belge adresi)
  de duruyorsa, cihaz listesinden yapılan yeniden adlandırma o kaydı güncellemez; kayıt açılamazsa kişi listeden
  kaldırabilir. Android 8–9'da yazma izni istenmediği için yalnızca SAF ile verilmiş dosyalar değiştirilebilir;
  diğerlerinde neden yapılamadığı söylenir. Emülatör duman testinin "Dosya yönetimi" bölümü (kozmetik, uyarı verir)
  bir metin dosyasını arayüzden yeniden adlandırıp siler ve cihazda denetler; ardından uygulamanın Çöp kutusunda
  listelendiğini, "Geri yükle" ile klasöre döndüğünü, yeniden silinip "Kalıcı olarak sil" ile hiçbir kopyasının
  (`.trashed-…` dahil) kalmadığını denetler.

### Uygulamanın çöp kutusu (2026-11-22)

Sahibin bildirimi: Samsung "Dosyalarım" uygulaması kendi çöp kutusunu gösterir, MediaStore'un çöp kutusunu
(`.trashed-<süre>-<ad>`) göstermez; uygulamadan silinen bir TXT orada bulunamadı. Bu yüzden ana ekranda (Android 11+)
"Tüm belgeler / Son açılanlar"ın yanında **Çöp kutusu** bölümü var (`FileTrash`, `FileActions`):

- Liste `QUERY_ARG_MATCH_TRASHED = MATCH_ONLY` ile yalnızca çöpteki kayıtları, ana listenin belge türleri için okur
  (ad, asıl klasör, boyut, Android'in kalıcı olarak sileceği güne kalan süre). Okumak hiçbir şey yazmaz.
- **Silme onayı** "BadoOffice'teki Çöp kutusundan 30 gün içinde geri yükleyebilirsiniz" der; Android 10 ve öncesinde
  çöp kutusu olmadığı, silmenin kalıcı olduğu söylenir. Silmeden sonra bildirim çubuğu **Geri al** sunar (çöpe giden
  dosyaların MediaStore kaydı saklanır; kalıcı silinenler geri alınamaz ve sunulmaz).
- **Geri yükle** yalnızca `IS_TRASHED = 0` yazar (yalnızca hâlâ çöpte olan kayıtta): dosyanın adı ve klasörü geri
  gelir, hiçbir dosyanın üzerine yazılmaz. Uygulama bunu yapamıyorsa Android'in kendi sorusu
  (`createTrashRequest(…, false)`) istenir; o da yoksa kişiye Dosyalar uygulamasının çöp kutusu söylenir.
- **Kalıcı olarak sil** ve **Çöp kutusunu boşalt** her zaman ayrı bir onaydan sonra (boşaltmada dosya sayısıyla)
  yapılır; MediaStore silmesi yalnızca çöpteki kayıtlara uygulanır (`MATCH_ONLY`). MediaStore silmezse "Tüm dosyalara
  erişim" ile yalnızca adı `.trashed-` ile başlayan dosya silinir, yani geri yüklenmiş bir dosya asla silinmez.
  Uygulama silemiyorsa tek bir Android onayı (`createDeleteRequest`) istenir.
- Her adım "BadoFiles" etiketiyle günlüğe yazılır.
- **Kalan (düşük):** geri yüklenen dosyanın klasöründe o arada aynı adlı bir dosya oluşmuşsa adı MediaStore'un
  kararına kalır (uygulama sonucun adını bildirir, hiçbir dosya silinmez). "Tüm dosyalara erişim" yoksa liste yalnızca
  uygulamanın kendi çöpe taşıdıklarını gösterebilir; bölüm bunu söyler ve izni ister.

### Tek eylem listesi (2026-11-22)

Satırın ⋮ düğmesi, satırın TalkBack eylemleri ve seçim çubuğu aynı `FileAction` listesini (ad, simge, kullanılabilirlik,
yıkıcı mı) kullanır: aynı eylemler, aynı sıra, aynı adlar. Tek dosyada tam liste; birden çok dosyada yalnızca çoklu
dosyada çalışanlar (Paylaş, Birleştir (yalnızca PDF'ler, en az iki), Listeden kaldır, Sil). ⋮ ve seçim çubuğunun
"Diğer" düğmesi listeyi alttan açılan bir sayfada gösterir (üstte dosya adı ve türü; yıkıcı eylem en sonda, kırmızı).

### Parolalı Word, Excel ve PowerPoint dosyaları (2026-12-25)

- Kilitli dosya parola sorularak açılır (`MoException.NeedsPassword` / `WrongPassword`). Kayıp denetimi kilidin **içindeki**
  pakette yapılır, yani parolasız dosyayla aynıdır.
- Kaydedince dosya **aynı parolayla yeniden kilitlenir** (`rust/mo-ffi/src/lock.rs`): koruma sormadan kalkmaz. Parola yalnız
  bellekte durur, hiçbir yere yazılmaz.
- Kurtarma kopyaları da aynı parolayla kilitlidir. Parola koyup kaydetmeden kapanan bir belgenin kopyası geri yüklenirken
  parola sorulur; vazgeçilirse kopya silinmez, dosya yeniden açılınca bir daha önerilir.
- PDF, CSV, metin gibi parola taşıyamayan biçimlere dönüştürülen kopyalar parolasızdır.
- Eski `.xls` dosyalarının bazı kilitleri (RC4) motor tarafından açılamaz; nedeni ve çaresi söylenir.
- Bağımsız sınama: `msoffcrypto-tool` ile kilitlenen docx, xlsx ve pptx uygulamada açıldı; uygulamanın kaydettiği dosyalar
  aynı araçla çözüldü, bütünlük denetiminden geçti ve içerikleri doğruydu.

## Testler

- `mo-convert`: `package::tests` (kesik/bozuk XML, sınırlar, CRC hatası).
- `mo-word`: `a_docx_part_the_engine_skips_is_reported`, `what_the_odt_reader_skips_is_reported`,
  `what_the_rtf_reader_skips_is_reported`, `what_web_pages_and_markdown_lose_is_reported`.
- `mo-deck`: `what_deckcraft_leaves_out_on_opening_is_flagged`.
- `mo-pdf`: `tells_what_opening_a_damaged_file_repaired`, `a_missing_header_is_reported_and_later_edits_do_not_add_notes`,
  `a_file_whose_pages_cannot_be_found_does_not_open`, `combining_refuses_a_file_without_pages`,
  `nothing_is_written_from_a_document_without_pages`.
- `mo-grid`: `reads_the_engines_unread_sheet_and_part_warnings`, `a_sheet_or_part_the_engine_could_not_read_blocks_saving_over_the_file`,
  `reads_the_engines_loss_warnings`, `what_the_engine_writes_back_does_not_block_saving_over_the_file`,
  `content_the_engine_skips_silently_blocks_saving_over_the_file`, `macros_block_saving_over_an_xlsx_but_not_an_xlsm`,
  `losses_the_engine_warns_about_block_saving_over_the_file`, `losses::tests`.
- Emülatör (`scripts/emulator-smoke.sh`, özette "Kaydetme"): sürüm APK'sında arayüzden düzenleyip üzerine kaydeder,
  dosyayı `adb pull` ile denetler. Temiz DOCX, XLSX, üç slaytlı PPTX (yeni metin kutusu), UTF-8 ve Windows-1254 (CRLF)
  TXT üzerine kaydedilmeli (geçerli dosya, düzenleme ve eski içerik yerinde, slayt sayısı aynı; metin bayt bayt aynı
  kodlama ve satır sonlarıyla); dilimleyicili ve VBA projeli `.xlsx`, açıklama parçası yarıda kesilmiş DOCX
  (`Loss::Damaged`), bir slaydı ayrıştırılamayan PPTX ile karışık satır sonlu TXT'nin baytları değişmemeli ("Kaydet"
  düğmesi yok ya da "Farklı kaydet" açar; DOCX/PPTX'te Ctrl+S "Farklı kaydet" açmalı). PDF formu (`jspdf-form.pdf`
  kopyası) doldurulup "Kaydet" ile açılan "Farklı kaydet"ten yeni "-duzenlendi.pdf" dosyasına kaydedilir: açılan PDF'in
  baytları değişmemeli, yanına başka dosya eklenmemeli, yeni dosya tam bir PDF olmalı ve alanın değerini tutmalı.
  Sayfa ağacı boş PDF açılmamalı (`pdf_no_pages` iletisi), baytları ve klasörü değişmemeli. Word, Sunu ve PDF kayıtları
  `BadoSave` etiketiyle günlüğe yazılır, başarısız adımda özete eklenir. Dosyalar `make_smoke_samples.py` ile
  çalışırken üretilir.
- `tools/jvm-smoke`: `WordDocumentTest.tellsWhatOpeningLeftOut`, `PdfDocumentTest.tellsWhatOpeningRepaired`, `PdfDocumentTest.refusesAFileWithoutReadablePages`, `BlankDocumentTest`, `SheetDocumentTest` (`tellsWhatSavingBackWouldNotKeep`).
