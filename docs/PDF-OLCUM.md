# PDF'te ölçek ayarlı ölçüm (PDF-OLCUM)

Vizyon maddesi 8 ([VIZYON.md](VIZYON.md)): sahadaki mühendis taranmış bir paftayı ya da proje çizimini PDF olarak açar,
ölçeği ayarlar ve sayfa üzerinde mesafe ve alan ölçer. DWG ölçümünün ([CAD-OLCUM.md](CAD-OLCUM.md)) tasarımını ve kodunu
paylaşır. *English summary at the end.*

## Kullanım

PDF'i açın, alttaki araç çubuğunda **Ölç**'e dokunun. Üstte ölçek çipi (sayfanın geçerli ölçeği, ör. 1:100), ölçüm türü çipleri ve sonuç kartı çıkar; alt çubuk
ölçme araçlarına döner (Ölçümler, Geri al, Yinele, Ölçek, Ölçmeyi bitir).

| Tür | Noktalar | Sonuç |
|---|---|---|
| Mesafe | 2 | Uzunluk |
| Zincir uzunluk | 2+ → **Bitti** | Noktalar boyunca toplam uzunluk |
| Alan + çevre | 3+ → **Bitti** (ya da ilk köşeye yeniden dokunun) | Alan **m², dönüm ve hektar olarak birlikte**, çevre |
| Açı | 3 (kol, köşe, kol) | 0–180° açı ve diğer taraf (360° − açı) |

- **Dokunma** nokta koyar. **Basılı tutma** büyüteci açar (sayfanın 3× büyütülmüş görüntüsü, artı imleci, canlı sonuç);
  parmak kalkınca nokta konur. Bir noktadan başlamayan kaydırma sayfaları kaydırır, iki parmak yakınlaştırır.
  Ölçerken çift dokunma yakınlaştırmaz (hızlı iki nokta koymak için).
- **Nokta taşıma:** her ölçümün noktaları tutamaçtır; sürükleyin (büyüteç açılır, sonuç kartı ve etiket canlı güncellenir).
  Her taşıma tek adımda geri alınır/yinelenir.
- Taranmış sayfada nesne yoktur, bu yüzden **yakalama yoktur**: nokta parmağın (büyüteçteki artının) olduğu yere konur.

### Ölçeği ayarlama

Ölçek çipine ya da alt çubuktaki **Ölçek**'e dokunun. Ölçek **sayfa başınadır**; "Bütün sayfalar için" açıkken ayarlanan ölçek
belgenin ölçeği olur ve kendi ölçeği olmayan her sayfada kullanılır (açıkken ayarlamak sayfaların kendi ölçeklerini kaldırır).

1. **İki noktayla** (taramalarda en güvenilir yol): uzunluğunu bildiğiniz bir ölçünün (ölçü çizgisi, ızgara karesi, ölçek
   çubuğu) iki ucuna dokunun; uçlar mavi çizgiyle gösterilir ve sürüklenerek düzeltilebilir. **Uzunluğu gir**'e dokunup gerçek
   uzunluğu ve birimini (mm/cm/m/km) yazın. Sayfa ölçeği = gerçek uzunluk ÷ iki nokta arasındaki sayfa uzaklığı.
2. **Çizim ölçeğiyle**: 1:50, 1:100, 1:200, 1:500, 1:1000 ya da başka bir oran. Sayfanın fiziksel boyutu PDF'ten gelir
   (1 nokta = 1/72 inç = 0,3528 mm) ve sayfada gösterilir (A0–A6 ise adıyla). Oran yalnız sayfa, çizimin basıldığı kâğıtla
   aynı boyuttaysa doğrudur; A1 pafta A4'e küçültülerek taranmışsa iki noktayla ayarlayın.

Ölçek yokken sonuçlar **kâğıt üzerindeki boyuttur** (1:1) ve kartta kırmızı uyarı çıkar. İki noktayla ayarlanan ölçek
"≈1:87 · 2,5 m" gibi okunur (kâğıttaki oranı ve bilinen uzunluk).

Birimler: uzunluk mm/cm/m/km, ondalık basamak 0–6. Alan her zaman üç birimde birlikte gösterilir: m², dönüm (1000 m²) ve
hektar (10 000 m²).

### Ölçümler listesi ve dışa aktarma

- Ada dokununca o sayfaya gider ve sonuç kartında gösterir; yeniden adlandır, gizle/göster, sil (geri alınabilir).
- **CSV paylaş** (sistem paylaşımı), **CSV kaydet** (sistemin dosya seçicisi; dosya `"wt"` ile baştan yazılır) ve **Kopyala**.
  CSV `;` ayraçlı, BOM'lu UTF-8, ondalık virgüllü (Türkçe Excel'in beklediği gibi). Sütunlar: Ad; Tür; Sonuç; İkinci; Diğer;
  Noktalar (kâğıtta mm, sayfanın sol üstünden); Sayfa; Ölçek.
- **Excel'e aktar (.xlsx):** DWG'deki gibi ([CAD-OLCUM.md](CAD-OLCUM.md)) motorun ürettiği bir çalışma kitabı; sistemin kaydetme
  ekranıyla `"wt"` ile yazılır ve uygulamanın hesap tablosu görüntüleyicisinde açılabilir. "Ölçümler" sayfasında **Sayfa**
  sütunu da vardır: No, Ad, Tür, Sayfa, Değer, Birim, Alan m², Dönüm, Hektar, Çevre, Ölçek, Noktalar. Başlık kalın, dondurulmuş,
  filtreli; sayılar gerçek sayı; en altta uzunluk (türüne göre `SUMIF`), alan ve çevre toplamları formülle. "Noktalar"
  sayfasında her nokta kâğıtta mm olarak (X, Y, sayfanın sol üstünden) bir satırdır.

### Saklama

Ölçümler, ölçekler ve birimler uygulamanın kendi klasöründe (`files/pdf-olcum/<sha1(ad|boyut)>.txt`) tutulur; **PDF dosyasına
hiçbir şey yazılmaz** (açmak hiçbir şey yazmaz). Aynı ad ve boyuttaki dosya yeniden açıldığında geri gelir. Ölçmek PDF'i
değiştirmediği için düzenleme izni olmayan (kısıtlı) PDF'lerde de çalışır.

## Mimari

- `rust/mo-measure` — iki görüntüleyicinin paylaştığı, belgeye dokunmayan geometri: mesafe, zincir, çokgen alan/çevre
  (yerel orijinli shoelace: UTM gibi milyonluk koordinatlarda da hassas), açı, eğim; mm/cm/m/km ve m²/dönüm/hektar dönüşümleri.
  `scale` modülü: `from_reference` (iki nokta + bilinen uzunluk), `from_ratio` (1:N ve kâğıt birimi), `ratio_of`,
  `iso_sheet` (A0–A6), `PDF_POINT_METERS`/`PDF_POINT_MM`. Birim testleri ölçek hesabını ve alanları denetler.
- `rust/mo-cad/src/measure.rs` — artık `mo-measure`'ı kullanır (motorun `Vec2` noktalarını çevirir, `INSUNITS` tablosu burada kalır).
- `rust/mo-ffi` — `pdfPointMeters`, `pdfScaleFromRatio`, `pdfScaleFromReference`, `pdfScaleRatio`, `pdfPaperSize`; sonuçlar
  DWG ile aynı `cadMeasure`/`cadLengthIn`/`cadAreaIn` üzerinden (sayfa ölçeği "çizim birimi", ölçek çarpanı 1).
- `PdfMeasure.kt` — Android'siz model: `PdfScale`/`PdfScales` (sayfa + belge ölçeği), `PdfMeasureFile` (DWG'nin `MeasureFile`
  satırları + `scale` satırları), `pdfResultLines` (alan üç birimde), CSV sütunları. Ölçümler DWG'nin `Measurement`'ıdır:
  `space` sayfa numarası, noktalar sayfa noktası (sol üstten, y aşağı).
- `PdfMeasureModel.kt` — `PdfViewModel.measure`: liste, geri al/yinele (`MeasureHistory`), ölçek ayarlama, parmak/sürükleme
  durumu, saklama (yan dosyaya yazıp yeniden adlandırarak).
- `PdfMeasureUi.kt` — sayfa hareketleri, sayfa üstü katman (DWG'nin `drawMeasurement`'ı) ve büyüteç, çipler ve sonuç kartı,
  alt çubuk, liste ve ölçek sayfaları. `PagedScreen.kt` bunları PDF araç çubuğuna bağlar.
- İş parçacığı: ölçüm geometrisi ve ölçek hesabı belgesiz saf aritmetiktir (DWG'deki gibi sürükleme sırasında her karede
  çağrılır); belge motoruna ölçüm için hiç gidilmez. Sayfa boyutları açılışta motor iş parçacığında okunan boyutlardır.
  Saklama dosyası G/Ç iş parçacığında okunur ve yazılır.

## Bilinen sınırlar

- Yakalama yok (taranmış resimde nesne yok). Vektör PDF çizimlerinde çizgi uçlarına yakalama ileride eklenebilir.
- Sayfa döndürme/silme gibi sayfa düzenlemeleri ölçümleri taşımaz; ölçümler sayfa numarasına ve sayfa noktasına bağlıdır.
- PDF'in `/UserUnit` değeri (çok nadir, büyük kâğıt boyutları için) dikkate alınmaz; sayfa boyutu Android'in bildirdiği noktadır.
- Büyüteç gece modunda sayfanın ters çevrilmemiş halini gösterir.
- Saklama anahtarı ad + boyuttur (DWG'deki gibi).

## English summary

Measuring on PDF pages with a set scale, for scanned plans and project drawings: distance, chain length, area + perimeter
(shown in m², dönüm and hectare together) and angle. The scale is set per page (or for the whole document) either from two
points on a known length (mm/cm/m/km) or from a drawing ratio (1:50 … 1:1000 or any) using the page's physical size
(1 pt = 1/72 in). Points are drag handles with a 3× magnifier and live results; undo/redo; a measurement list with rename,
hide and delete; CSV share, save (written with "wt") and copy; an Excel workbook (with a page column, numeric cells, totals
formulas and a points sheet in paper millimetres) built by the spreadsheet engine, saved with "wt" and openable in the app. Everything is kept per file in app storage, never in the PDF.
The geometry lives in the shared `mo-measure` crate, also used by the DWG viewer.
