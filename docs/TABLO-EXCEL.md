# Tabloyu Excel'e aktarma (TABLO-EXCEL)

Vizyon maddesi 10 ([VIZYON.md](VIZYON.md)): Word belgesindeki ya da slayttaki bir tablo tek dokunuşla yeni bir Excel
dosyası olur. Ölçümlerin Excel'e aktarılması [CAD-OLCUM.md](CAD-OLCUM.md) ve [PDF-OLCUM.md](PDF-OLCUM.md)'de anlatılır.
*English summary at the end.*

## Kullanım

- **Word:** düzenlerken imleci tablonun içine koyun (ya da tablodan bir yer seçin), araç çubuğunda **Tablo** › **Tabloyu
  Excel'e aktar**. İmleç tabloda değilse "Önce imleci bir tablonun içine koyun" denir.
- **Slayt:** tabloya dokunup **Tablo** sayfasını açın; seçim satırındaki **Tabloyu Excel'e aktar**.
- Sistemin kaydetme ekranında yer seçilir, dosya `"wt"` ile baştan yazılır; ardından "Hesap tablosunda aç" ile uygulamanın
  kendi hesap tablosu görüntüleyicisinde açılabilir. Belgenin kendisine hiçbir şey yazılmaz.

## Ne aktarılır

- Her hücrenin metni (paragraflar satır satır; tablo içindeki tablonun hücreleri art arda), "Tablo" adlı tek sayfada.
  İlk satır kalın (başlık).
- **Türkçe yazılmış sayılar sayı olur**, hesap tablosuna elle yazılınca olacağı gibi (`mo-grid`'in Türkçe giriş kuralları,
  `turkish.rs`): "1.234,56" → 1234,56 (`#,##0.00`), "%20" → %20 (0,2, yüzde biçimi), "12,5 ₺" / "1.250 TL" → para birimi
  biçimli sayı, "-3,75", "2026" → sayı. Tarih ("31.10.2026"), baştaki sıfırlı kodlar ("0532…", "007"), İngilizce ondalık
  ("1.5") ve "=" ile başlayan metinler **metin** kalır.
- **Birleştirilmiş hücreler** Excel'de de birleşiktir: Word'de yatay birleştirme (`gridSpan`) ve dikey birleştirme
  (`vMerge`), slaytta `gridSpan`/`rowSpan`. Birleşik alanın metni sol üst hücrededir.

## Mimari

- `mo-word/src/table.rs` — imlecin (ya da seçimin başının) içinde bulunduğu en içteki tabloyu sütun ızgarasına yerleştirir
  (`WordDoc::table_at_caret`); `mo-deck/src/table.rs` — `table_cells` (slayt tablosu). Okuma yalnız; belge değişmez.
- `mo-grid/src/export.rs` — `table_cell` / `parse_turkish_number` (Türkçe sayı okuma) ve `table_xlsx` (motor komutlarıyla
  yeni çalışma kitabı). Testler `export_tests.rs`'te: dosya motorla yeniden açılır, sayılar sayı, birleşik hücreler yerinde.
- `mo-ffi` — `WordDocument.tableAtCaret`, `SlidesDocument.tableCells` (belgenin motor iş parçacığında çağrılır) ve belgesiz
  `tableXlsx`. Kotlin: `WordViewModel.caretTable`, `SlidesViewModel.pickedTableCells`, `rememberXlsxSaver` (XlsxExport.kt).

## Bilinen sınırlar

- Hücre biçimleri (renk, kenarlık, yazı tipi) aktarılmaz; yalnız metin, sayı ve birleştirme.
- Word'de yalnız düzenleme kipinde (imleç varken) çalışır; okuma kipinde önce Düzenle'ye geçilir.
- Tarihler metin olarak kalır.

## English summary

"Export table to Excel" in the Word editor (caret inside a table) and in the slide table sheet writes the table into a new
XLSX built by the spreadsheet engine: cell texts, Turkish-written numbers ("1.234,56", "%20", "12,5 ₺") as real numbers
through mo-grid's Turkish input rules, merged cells kept, the first row bold. Saved through the system save dialog with "wt"
and openable in the app's own spreadsheet viewer. The document itself is never written.
