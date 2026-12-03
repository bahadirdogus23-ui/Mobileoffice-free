# DWG/DXF ölçüm (CAD-OLCUM)

Saha mühendisinin isteği: "DWG'lerde ölçüm noktası taşıma olmalı ve daha farklı ölçüm özellikleri getirilmeli."
Bu belge çizim görüntüleyicisindeki ölçmenin nasıl çalıştığını ve nerede durduğunu anlatır.
*English summary at the end.*

## Kullanım

Çizimi açın, alttaki **Ölç** aracına dokunun. Üstte ölçüm türü çipleri ve sonuç kartı çıkar; alt çubuk ölçme araçlarına döner.

| Tür | Noktalar | Sonuç |
|---|---|---|
| Mesafe | 2 | Uzunluk, ΔX, ΔY (iki noktada da Z varsa ΔZ) |
| Zincir uzunluk | 2+ → **Bitti** | Noktalar boyunca toplam uzunluk |
| Alan + çevre | 3+ → **Bitti** (ya da ilk köşeye yeniden dokunun) | Alan ve çevre. Köşe yerine kapalı bir çoklu çizgiye, taramaya (adacıkları düşülür), daireye, elipse ya da bölgeye dokunmak nesnenin alanını tam (yaylar dahil) verir |
| Açı | 3 (kol, köşe, kol) | 0–180° açı ve diğer taraf (360° − açı) |
| Yarıçap / çap | Daireye/yaya dokunun, ya da merkez + çevre | Yarıçap, çap |
| Koordinat | 1 | X, Y (nesnede kot varsa Z) — çizim koordinatı olarak, dönüştürülmeden |
| Eğim | 2 | İki noktada farklı Z varsa ΔZ / plan mesafesi (plandaki eğim), yoksa ΔY / ΔX (kesitteki eğim); yüzde, derece |
| ΔX / ΔY | 2 | ΔX, ΔY, (ΔZ), uzunluk |

- **Dokunma** nokta koyar (yakalamayla). **Basılı tutma** büyüteci açar: parmağın üstünde 3× büyütülmüş görüntü, artı imleci,
  yakalama işareti ve canlı koordinat; parmak kalkınca nokta konur. Bir noktadan başlamayan kaydırma çizimi kaydırır, iki parmak yakınlaştırır.
- **Nokta taşıma:** her ölçümün noktaları tutamaçtır; sürükleyin (büyüteç açılır, sonuç kartı ve etiket canlı güncellenir,
  bırakınca nokta yakalanan yere oturur). Her taşıma tek adımda **geri alınır/yinelenir**.
- **Yakalama** (alt çubuk): uç nokta (ve nokta nesneleri — ölçüm noktaları), orta nokta, daire/yay merkezi, kesişim, çizgi üzerinde en yakın,
  çoklu çizgi köşesi; her biri ayrı açılıp kapanır. İşaretler CAD alışkanlığıdır: uç □, köşe □•, orta △, merkez ○, kesişim ✕, en yakın ⧗.
- **Birimler:** çizim birimi dosyanın `$INSUNITS` değerinden gelir; dosya birim söylemiyorsa metre varsayılır ve uyarı gösterilir
  (mm/cm/dm/m/km/inç/ft elle seçilebilir). Uzunluk mm/cm/m/km, alan m²/dönüm (1000 m²)/hektar (10 000 m²), ondalık basamak 0–6,
  ölçek çarpanı (örn. kâğıt mm'siyle çizilmiş 1:100 pafta için 100). Alan çarpanın karesiyle ölçeklenir.
- **Ölçümler listesi:** ada dokununca çizimde gösterir (gerekirse sekmesine geçer); yeniden adlandır, gizle/göster, sil (geri alınabilir);
  **CSV paylaş** (`;` ayraçlı, BOM'lu UTF-8, Türkçe Excel'in beklediği ondalık virgül) ve **Kopyala** (düz metin).
- **Excel'e aktar (.xlsx):** sistemin kaydetme ekranıyla bir Excel dosyası yazılır (`"wt"` ile baştan); kaydedince
  "Hesap tablosunda aç" ile uygulamanın kendi hesap tablosu görüntüleyicisinde açılabilir. Dosyayı elle yazılmış XML değil,
  hesap tablosu motoru (`mo-grid`, GridCraft komutlarıyla boş bir çalışma kitabı) üretir. İki sayfa:
  - **Ölçümler:** No, Ad, Tür, Değer, Birim, Alan m², Dönüm, Hektar, Çevre (uzunluk biriminde), Ölçek, Noktalar.
    Başlık satırı kalın, dondurulmuş ve otomatik filtreli. Sayılar gerçek sayı hücresidir (metin değil), binlik ayraçlı
    biçimle (`#,##0.00`; Türkçe Excel'de ve uygulamada "1.250,00" görünür). En altta **Toplam** satırı formüldür:
    Değer sütununda yalnız uzunluklar türüne göre toplanır (`SUMIF(Tür;"Mesafe";Değer)+…`, açılar ve yarıçaplar katılmaz),
    Alan m²/Dönüm/Hektar ve Çevre sütunlarında `SUM`. Koordinat ölçümünün Değer'i boştur (noktası ikinci sayfadadır).
  - **Noktalar:** her nokta bir satır: ölçüm no, ad, nokta no, X, Y (varsa Z), çizim koordinatı olarak.
- **Saklama:** ölçümler, birimler ve yakalama seçimi uygulamanın kendi klasöründe (`files/cad-olcum/<sha1(ad|boyut)>.txt`) tutulur;
  **DWG/DXF dosyasına hiçbir şey yazılmaz**. Aynı ad ve boyuttaki dosya tekrar açıldığında (WhatsApp'tan gelen yeni bir adres olsa da) geri gelir.

## Mimari

- `rust/mo-measure` — belgeye dokunmayan geometri, PDF ölçümüyle ([PDF-OLCUM.md](PDF-OLCUM.md)) ortak: mesafe, zincir, çokgen
  alan/çevre (yerel orijinli shoelace: UTM/ITRF gibi milyonluk koordinatlarda hassasiyet kaybı yok), açı, eğim; mm/cm/m/km,
  m²/dönüm/hektar dönüşümleri. `rust/mo-cad/src/measure.rs` bunu motorun `Vec2` noktalarıyla kullanır ve `INSUNITS` tablosunu tutar.
- `rust/mo-cad/src/pick.rs` — belgeye soran kısım: `snap_with` (motorun nesne yakalaması `cadcraft_engine::snap::osnap`, seçilen türlerle;
  uç noktası çoklu çizgi iç köşesindeyse "Vertex" olarak ayrılır), yakalanan noktanın kotu, `pick_shape` (dokunulan daire/yay/çoklu çizgi/tarama/elips/bölge),
  `prepare_snaps` (uzamsal dizini ilk dokunuştan önce kurar). Her sorgu motorun **uzamsal dizininden** yalnız dokunulan yerin çevresine bakar.
- `rust/mo-ffi` — `CadDocument.measureSnap/pickShape/prepareSnaps/insunits` ve belgesiz `cadMeasure`, `cadLengthIn`, `cadAreaIn`, `cadInsunitsMeters`.
- `rust/mo-grid/src/export.rs` — Excel dışa aktarma: satırlardan çalışma kitabı (`range.setValues`, `home.numberFormat`,
  `view.freezePanes`, `data.filter`, `home.bold` komutlarıyla), ölçüm sayfaları ve toplam formülleri; testler
  (`export_tests.rs`) dosyayı motorla yeniden açıp sayıların sayı, formüllerin hesaplanmış olduğunu denetler.
  `mo-ffi`'de belgesiz `measurementsXlsx` (yapılandırılmış satırlar alır); Kotlin'de `measurementXlsxRows` (CadMeasure.kt) ve
  `rememberXlsxSaver` (XlsxExport.kt: kaydetme ekranı, `"wt"`, "Hesap tablosunda aç").
- `CadMeasure.kt` — Android'siz model: `Measurement`, birimler ve biçim, `MeasureHistory` (geri al/yinele), `MeasureFile` (saklama biçimi), CSV/metin.
- `CadViewModel.kt` — yakalama ve nesne seçme **motor iş parçacığında** (`engine`, belge başına tek); canlı yakalama sorguları birleştirilir
  (aynı anda bir sorgu, sonra yalnız en yeni parmak konumu). Sonuç geometrisi (`cadMeasure`) belge ve kilit kullanmayan saf hesaptır, sürükleme sırasında
  her karede çağrılır.
- `CadMeasureUi.kt` — çizim üstü katman (çizgiler, alan dolgusu, açı yayı, etiketler, tutamaçlar, büyüteç), tür çipleri ve sonuç kartı, liste/yakalama/birim sayfaları.

## Hız (20 MB çizimler)

- `Diagnostics`/`Measurements` zamanlayıcıları: **"CAD: yakalama sorgusu"**, **"CAD: nesne seçme"**, **"CAD: yakalama dizini (N nesne)"**
  (Ayarlar › Ölçümler'de ve tanılama raporunda).
- Rust testi `snap_queries_stay_local_on_a_large_drawing`: 160 000 çizgilik çizimde sorgu başına süre (hata ayıklama derlemesinde bile) 50 ms altında olmalı.
- Büyüteç yeni çizim istemez: ekrandaki çizimi büyütür (ayrıntı listesini bozmamak için).

## Erişilebilirlik

- Sonuç kartı `liveRegion` (TalkBack değişince okur); çizim katmanının açıklaması ölçüm sayısını ve nişanlanan koordinatı söyler.
- Liste satırlarının düğmeleri ölçüm adıyla adlandırılır ("Sil: Mesafe 2"); dokunma alanları 48 dp.
- 2× yazı boyutunda: çip satırı ve araç satırı yatay kayar, kart ve satır metinleri sarar.

## Bilinen sınırlar

- Blok (INSERT) içindeki nesnelere yakalama çalışır, ama **dokunarak alan/yarıçap** yalnız üst düzey nesnelerde çalışır.
- Ölçümler çizimin 2B izdüşümündedir (OCS/ekstrüzyon yok sayılır, motorun kendi yakalaması gibi).
- Eğri kenarlı (yaylı) çoklu çizgi ve taramada noktalar taşınamaz; alan nesneden tam alınır. Düz kenarlı en fazla 500 köşeli çoklu çizgi taşınabilir köşelerle gelir.
- Saklama anahtarı ad + boyuttur: dosya başka yerde değişirse (boyutu değişirse) eski ölçümler o dosyaya bağlanmaz.

## English summary

Measuring in the DWG/DXF viewer: distance, chain length, area + perimeter (polygon, or tap a closed polyline/hatch/circle),
angle, radius/diameter, coordinates (X/Y/Z), slope and ΔX/ΔY. Object snaps (endpoint, midpoint, centre, intersection, nearest, polyline vertex)
come from the engine through `mo-cad` and its spatial index, each toggleable, with CAD-style markers. Points are drag handles with a 3× magnifier,
live results and one-step undo/redo. Units follow `$INSUNITS` (or a chosen unit), shown in mm/cm/m/km, m², dönüm (1000 m²) or hectare,
with decimals and a scale factor. The measurement list renames, hides, deletes and zooms to measurements, shares CSV, copies text and
exports an Excel workbook built by the spreadsheet engine (sheet "Ölçümler" with a bold, frozen, filtered header, numeric cells with
grouped number formats and a totals row of SUMIF/SUM formulas; sheet "Noktalar" with one row per point), which can then be opened in
the app's own spreadsheet viewer.
Measurements are kept per file in app storage and never written into the drawing.
