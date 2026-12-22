# GridCraft: Türkçe tarih, ay adı, hata adı ve doldurma listeleri

Sabitlenmiş sürüm: `gridcraft` @ `c0ee120ac2d9b59630f5abf1151dd9b471fe2926` (`rust/Cargo.toml`).
Yollar `~/.cargo/git/checkouts/gridcraft-*/c0ee120/crates/` altına göredir.

Motorun bölge ayarı yok: her şey en-US. Türkçe davranış `rust/mo-grid` içinde, motorun kenarında
kuruluyor (`turkish.rs`, `locale.rs`); dosyalara her zaman motorun İngilizce biçimleri yazılıyor.

## Gün önce yazılan tarihler

- `core/src/parse.rs::parse_date` üç parçalı `a.b.c`, `a/b/c`, `a-b-c` girişini her zaman
  ay/gün/yıl okur. "05.03.2026" 3 Mayıs olur, "31.10.2026" metin kalır, "1.2.3" 2 Ocak 2003 olur.
- **Bizdeki çözüm:** Türkçe açıkken `to_engine` gün önce geçerli tarihleri motorun tek anlamlı
  okuduğu `ay/gün/yyyy` biçimine çevirir (gün/ay aralığı ve artık yıl denetlenir); geçersiz
  noktalı rakamlar ("1.2.3") `'` ile metin olarak verilir. Motor hücreye yerleşik kısa tarih
  biçimini (`m/d/yyyy`, Excel'de numFmtId 14) koyar; Türkçe Excel bu biçimi zaten gg.aa.yyyy
  gösterir.
- **Upstream'e öneri:** `parse_input`'a bir tarih sırası (`DateOrder::Dmy`) ya da bölge
  parametresi; CSV okuyucusundaki sütun tarih sırası çıkarımı (`xlsx/src/csv.rs::numeric_date`)
  noktalı tarihleri de kapsamalı.

## Ay adları ve yerleşik tarih biçimleri

- `numfmt` ay ve gün adlarını `core::date::MONTHS` / `WEEKDAYS` sabitlerinden alır
  (`numfmt/src/calendar.rs:62`); bölge kancası yok, `[$-41F]` etiketi yok sayılır
  (`numfmt/src/parse.rs:510`).
- **Bizdeki çözüm:** Türkçe açıkken yerleşik ABD biçimlerindeki (`m/d/yyyy`, `d-mmm-yy`,
  `h:mm AM/PM`…) hücreler yalnızca gösterimde Türkçe eşdeğer koduyla biçimlenir ve İngilizce ay
  kısaltmaları Türkçeye çevrilir (`locale.rs::shown`). Dosyadaki biçim değişmez.
- **Upstream'e öneri:** `format_value`'ya ay/gün adlarını ve AM/PM'i veren bir bölge tablosu.

## Hata adları

- Hata değerleri (`#N/A`, `#DIV/0!`…) yalnızca İngilizce. Türkçe açıkken gösterimde ve
  formüllerde `#YOK`, `#BÖL/0!`, `#DEĞER!`, `#BAŞV!`, `#AD?`, `#SAYI!`, `#BOŞ!`, `#TAŞMA!`
  kullanılır; yazılanlar İngilizceye çevrilir.

## Doldurma listeleri

- `engine/src/fill.rs::lists` yalnızca İngilizce gün ve ay listelerini bilir; özel listeleri
  (`Workbook::custom_lists`) değiştiren bir komut yok ve listeler dosyaya yazılmıyor.
- **Bizdeki çözüm:** Türkçe açıkken Ocak…Aralık, Oca…Ara, Pazartesi…Pazar, Pzt…Paz listeleri
  oturum ayarı olarak `custom_lists`'in başına konur (geri alma adımları dahil); belge
  değişmiş sayılmaz. Kalan eksik: büyük harfli seride motor `to_uppercase` kullandığından
  "NİSAN" yerine "NISAN" yazılır, büyük/küçük harf eşleşmesi de yalnızca ASCII'de yapılır
  ("AĞUSTOS" ile "Ağustos" eşleşmez).
- **Upstream'e öneri:** özel listeler için bir komut (`options.customLists`) ve bölgeye göre
  yerleşik listeler.

## Noktalı virgüllü CSV

- CSV okuyucusu `;` ayırıcıyı tanıyor ama alanları en-US okuyor: "1.234,56" metin kalıyor.
- **Bizdeki çözüm:** Türkçe açıkken `;` ile ayrılmış bir dosya açıldıktan hemen sonra (değişiklik
  yokken) alanlar metin olarak yeniden okunup Türkçe yorumlanıyor; `save_turkish_csv` `;`, ondalık
  virgül ve gün önce tarihlerle, BOM'lu UTF-8 yazıyor.
