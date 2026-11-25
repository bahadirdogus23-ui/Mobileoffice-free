# Bado tasarım dili

BadoOffice'in kendine ait görünümü: renkler, biçimler, yoğunluk, yazı, simgeler ve ortak bileşenler.
Vizyondaki 5. ilke ("Kendine ait bir görünüm", [VIZYON.md](VIZYON.md)) bu belgeyle uygulanır. Yeni bir ekran ya da
düğme bu kurallara uyar; uymayan bir şey görürseniz bu belgeye göre düzeltin.

## Tek tema tanımı (görünümü değiştirmek için tek yer)

Bütün renkler, biçimler (köşe ölçeği), boyutlar (yoğunluk) ve yazı tipi **tek bir tanımdan** gelir:
`android/app/src/main/java/org/mobileofficefree/app/BadoLook.kt`.

- `interface BadoLook`: bir görünümün sağlaması gerekenler (`fontFamily`, `typography(scale)`,
  `colorScheme(context, look, customAccent, darkness)`, `shapes(style)`, `materialShapes(style)`, `spacing(density)`,
  `kindColor(kind)`, `udfColor`).
- `object DefaultBadoLook`: bugünkü Bado görünümü (Inter, Türk paletleri, yaprak biçimi). Paletlerin renk değerleri
  `BadoPalettes.kt`'de (saf veri, karşıtlık testli); yalnız bu nesne kullanır.
- `val ActiveLook: BadoLook = DefaultBadoLook`: uygulamanın çizdiği görünüm. **Başka bir görünümü takmak için**
  `BadoLook`'u uygulayan yeni bir nesne yazıp bu satırı ona çevirmek yeter; ekranlara dokunulmaz.

Ekranlar renk ya da köşe yarıçapı yazmaz: `MaterialTheme.colorScheme/typography/shapes` ve `Bado.shapes`,
`Bado.spacing`, `Bado.options` (Theme.kt) okur; `MobileOfficeTheme` bunları `ActiveLook`'tan doldurur. Kişinin
seçimleri (palet, açık/koyu/Gece, köşe, yoğunluk, yazı boyutu, araç adları, liste/ızgara) `ThemeSettings`'te
(Theme.kt) durur ve görünüme parametre olarak verilir; yeni bir görünüm de bunlara uyar.

Öteki dosyalar: `BadoComponents.kt` (ortak bileşenler), `SoftToolbar.kt` (alt araç çubuğu), `BadoIcons.kt` +
`BadoIconData.kt` (simgeler), `ThemePicker.kt` ("Görünüm" ekranı). Testler: `BadoPaletteContrastTest`,
`BadoIconDataTest`.

## 1. Denetim: neler tutarsızdı (22 Kasım 2026)

Sahibin geri bildirimi: "Bazı menü tuşları temayla uyumlu değil" ve "Geri al tuşunun şekli uygulamaya uyumsuz."
Arayüz baştan sona tarandı; bulunanlar:

| # | Bulgu | Nerede | Ne yapıldı |
|---|---|---|---|
| 1 | **Beş ayrı düğme biçimi** yan yana: hap biçimli `FilledTonalButton` (Geri al), 8 dp köşeli `FilterChip`, 14 dp köşeli araç kutuları, çerçeveli `OutlinedButton`, çıplak `TextButton` | Yaz ve çiz çubuğu, Excel araçları, slayt çubuğu | Tek düğme ailesi: `BadoButton`, `BadoToolButton`, `BadoChip`, `BadoIconButton`; hepsi aynı köşe ölçeğinden (`Bado.shapes.control`) |
| 2 | **"↶ Geri al"** hap biçimli dolgu düğme; yanındaki seçim çipleri köşeli, "Bitti" çıplak yazı | `Annotate.kt` | Geri al: yumuşak tonlu `BadoButton` + Geri al simgesi; Bitti: ana renkte `BadoButton` + onay simgesi; ikisi de çiplerle aynı biçimde |
| 3 | **Emoji simge yerine**: 📝📊📽📋🔍⚙📷🖼📑📂🗑🔒☕📣🐞🐙👤 ve ↶↷⋮✕▲▼⎙⇪ gibi yazı karakterleri; her telefonda başka çizilir, renkleri temaya uymaz, boyları yazı boyutuyla oynar | Ana sayfa, ayarlar, araç çubukları, menüler, üst çubuklar | Kendi çizdiğimiz 100+ çizgi simge (`BadoIcons`), hepsi temanın rengini alır |
| 4 | **Sabit renkler**: ayar satırlarında her biri başka renk (mavi, mor, turuncu, kırmızı…) iOS kutucukları; hızlı işlem kutularında 4 ayrı iOS rengi | `SettingsSheet.kt`, `HomeScreen.kt` | Kutucuklar paletin tonlarından (`TileTone`): her ayar bölümü tek ton, silme işi kırmızı ton |
| 5 | **Uyumsuz köşeler**: 6, 8, 10, 12, 14, 16, 20, 28 dp ve hap biçimi karışık; "köşe" ayarı yalnızca Material'ın birkaç şeklini değiştiriyordu, elle yazılan `RoundedCornerShape`'ler hiç değişmiyordu | Her yer | Köşe ölçeği (`BadoShapes`) ve "Köşeler" ayarı bütün bileşenlerde |
| 6 | **Yazı tipi**: telefonun Roboto'su; belgelerde Inter | Bütün arayüz | Inter (Regular, Medium, SemiBold) bütün arayüzde |
| 7 | **Koyu tema boşlukları**: durum çubuğu simgeleri uygulamanın değil telefonun koyuluğunu izliyordu; koyu temada seçili segment arka plandan koyuydu | `MainActivity`, `Segmented` | Durum ve gezinme çubuğu simgeleri temayı izler; seçili segment koyuda daha açık |
| 8 | **Okunurluk**: belge türü rozetlerinden üçü (X yeşili, P turuncusu, DWG camgöbeği) beyaz yazıyla 4,5:1'e ulaşmıyordu; eski "özel renk" her renge izin veriyor, okunurluğu denetlemiyordu | `HomeScreen.kt`, `Theme.kt` | Rozet renkleri koyulaştırıldı; bütün paletler ve kişinin kendi rengi WCAG AA (testli) |
| 9 | **Dosya eylemleri sayfası** yarı açılıyordu: alttaki "Yeniden adlandır" ve "Sil" ekranın altında kalıyor, ne göz ne TalkBack ne cihaz testi buluyordu | `FileActions.kt` (FileActionSheet) | Sayfa tam açılır; emülatör testi gerekirse sayfayı yukarı sürükler |

## 2. İlkeler

1. **Tek aile.** Ekranda dokunulan her şey aşağıdaki bileşenlerden biridir. Bir ekran kendi düğmesini çizmez.
2. **Renk rol taşır, süs değildir.** Ana renk (primary) "burada dokunulur / seçili" demektir; ikinci renk (secondary)
   yumuşak durumları (açık biçim, tonlu düğme), üçüncü renk (tertiary) destek ve sıcak vurguları, kırmızı (error)
   yalnızca geri dönüşü zor işleri gösterir.
3. **Simge çizgidir, emoji değildir.** Arayüzde emoji ve sembol karakteri simge olarak kullanılmaz. Harfler (K, İ, A,
   A−, ¶, 1.) yazı biçimini anlatan tipografidir ve Inter ile yazılır.
4. **Bado yaprağı.** Kendi işaretimiz: iki karşı köşesi daha yuvarlak, öbür ikisi daha sivri bir dörtgen (bir lale
   yaprağı ya da çini motifi gibi). Yalnız "öne çıkan" yerlerde kullanılır: yeni belge düğmesi, seçili araç, ayar
   kutucukları, belge rozetleri, palet örnekleri, kilit ekranı. Her yerde kullanılırsa anlamını yitirir.
5. **Okunurluk pazarlık konusu değil.** Her metin/zemin çifti en az 4,5:1; dokunma alanı en az 48 dp; yazı 2 kat
   büyütülünce de kesilmez (taşarsa iki satıra iner ya da "…" ile kısalır), simgeler sabit boyda kalır.
6. **Kişinin tercihi uygulanır, anında.** Görünüm ayarları kaydedilir kaydedilmez bütün uygulama yeniden çizilir.

## 3. Renkler: Türk paletleri

Her palet dört renkten üretilir: ana renk, ikinci renk, vurgu ve "kâğıt" (zemin tonu). Koyu sürümler aynı tonların
açıklarıyla yapılır. Roller `BadoRoles` içinde; üretim `BadoColors.light/dark` (sRGB karışımları, yarım yukarı
yuvarlama).

| Palet | Esin | Ana renk (açık / koyu) | İkinci renk | Vurgu | Kâğıt |
|---|---|---|---|---|---|
| **İznik** (varsayılan) | İznik çinisi: kobalt mavisi ve turkuaz, çininin mercan kırmızısı | `#1D4E9E` / `#9EBDF5` | `#0E7C80` turkuaz | `#B7372B` | `#F3F5F9` |
| **Lale** | Lale kırmızısı ve yaprak yeşili | `#B3203A` / `#FF9AA6` | `#2F6B45` | `#8A4B9C` | `#FAF4F3` |
| **Kapadokya** | Kiremit, tüf taşı, balon göğü | `#A2471F` / `#F4A882` | `#6E5A3F` | `#2F6C8F` | `#F8F2EB` |
| **Ege** | Deniz yeşili, derin deniz mavisi, gün batımı | `#0B6E62` / `#7DD8C8` | `#1F5C99` | `#A35A1B` | `#F0F6F5` |
| **Zeytin** | Zeytin yeşili, zeytin ağacı | `#55631A` / `#C5D47F` | `#7A5634` | `#3F6A6A` | `#F5F5EC` |
| **Safran** | Safran sarısı (koyu altın), sumak kırmızısı | `#955400` / `#FFC56B` | `#8C2A47` | `#2E6B5E` | `#FBF5EA` |
| **Telefonun renkleri** | Android 12+ duvar kâğıdı renkleri (Material dinamik renk) | — | — | — | — |
| **Kendi rengin** | Kişinin seçtiği ton ve canlılık | Okunur olana dek koyulaştırılır / açılır | | | |

Koyuluk dört seçenek: **Otomatik** (telefon gibi), **Açık**, **Koyu**, **Gece (AMOLED)**. Gece her paletle çalışır:
zemin ve çubuklar saf siyah (`#000000`), kartlar ve menüler ancak seçilecek kadar açık.

Nötr katmanlar (Material adlarıyla):

| Rol | Ne için | Açıkta | Koyuda |
|---|---|---|---|
| `background` / `surface` | Ekranın zemini | Kâğıt | Paletin tonuyla çok koyu gri (Gece: siyah) |
| `surfaceContainerLow` | Kartlar, liste grupları | Kâğıttan beyaza %75 | Zeminden bir kat açık |
| `surfaceContainer` | Alt araç çubuğu, gezinme çubuğu, menüler | Beyaza yakın, ana rengin izi | Kartla aynı kat (Gece: siyah) |
| `surfaceContainerHigh` | Diyaloglar, seçili segment (açıkta) | Neredeyse beyaz | Bir kat daha açık |
| `surfaceVariant` | Arama kutusu, segment yolu, seçili olmayan çipler | Kâğıttan mürekkebe %7 | |
| `onSurfaceVariant` | İkincil yazı | ≥ 4,5:1 her zeminde | ≥ 4,5:1 her zeminde |

**Test:** `BadoPaletteContrastTest` her paletin açık, koyu ve Gece sürümünde 27 metin/zemin çiftini (ana renk
düğme yazısı olarak bütün zeminlerde, ikincil yazı, kırmızı, kap içi yazılar…) 4,5:1'e karşı denetler; "Kendi rengin"
için 36 ton × 4 doygunluk/parlaklık × 3 koyuluk dener. Ayrıca çerçeve çizgisi ≥ 2,9:1.

**Belge türü renkleri** (W mavi, X yeşil, P turuncu, PDF kırmızı, DWG camgöbeği…) temadan bağımsız sabit kalır:
tanınırlık için. Hepsi beyaz harfle ≥ 4,5:1.

## 4. Biçim ölçeği: Köşeler

"Köşeler" ayarı: **Yuvarlak**, **Orta** (varsayılan), **Keskin**. `Bado.shapes` ile okunur.

| Jeton | Ne için | Yuvarlak | Orta | Keskin |
|---|---|---|---|---|
| `control` | Düğmeler, çipler, segmentler, arama kutusu | hap | 12 dp | 3 dp |
| `tool` | Araç kutucukları, küçük kutular | 16 dp | 12 dp | 3 dp |
| `card` | Kartlar, liste grupları, hızlı işlemler | 24 dp | 18 dp | 4 dp |
| `sheet` | Diyaloglar, alt sayfalar (Material `extraLarge`) | 30 dp | 24 dp | 6 dp |
| `small` | Küçük rozetler, renk örnekleri | 10 dp | 7 dp | 2 dp |
| `leaf` | Bado yaprağı (2. ilke 4) | 18/6 dp | 14/4 dp | 8/1 dp |

Material'ın `Shapes`'i de aynı ölçekten yapılır; diyaloglar, menüler, metin alanları, kartlar kendiliğinden uyar.
Kodda sabit `RoundedCornerShape(…dp)` yazılmaz (yalnız hücre, sayfa gibi belgenin kendi çizimi hariç).

## 5. Yoğunluk

"Yoğunluk": **Rahat** (varsayılan) ve **Sıkı**. `Bado.spacing`:

| Jeton | Rahat | Sıkı |
|---|---|---|
| `toolMinWidth` (araç genişliği) | 64 dp | 54 dp |
| `toolTile` (simge kutucuğu) | 38 dp | 32 dp |
| `barPadding` (çubuk iç boşluğu) | 6 dp | 3 dp |
| `rowPadding` (liste satırı) | 12 dp | 8 dp |
| `gap` (denetimler arası) | 8 dp | 6 dp |

Sıkı'da da dokunma alanı 48 dp'nin altına inmez (`minimumInteractiveComponentSize`).

## 6. Yazı

- **Inter** (Regular 400, Medium 500, SemiBold 600) bütün arayüzde: `InterFamily`, Material'ın tip ölçeği
  (`badoTypography`). Kalın istenen yerde SemiBold kesimi kullanılır (yapay kalınlaştırma yok). Belgelerin kendi
  yazı tipleri motorlarda kalır.
- Başlıklar SemiBold ve hafif sıkı (−0,5…−0,1 sp), etiketler Medium ve hafif açık (+0,1…+0,25 sp).
- **Yazı boyutu** ayarı (%85–%130, 5'er adım) telefonun yazı boyutunun üstüne çarpılır; tip ölçeğinin kendisi
  büyür, böylece diyaloglar ve menüler de büyür. Simgeler ve belge rozetleri sabit boydadır.
- Dosyalar `res/font/inter_*.ttf`, değiştirilmeden (OFL 1.1, `assets/fonts/LICENSES/OFL-Inter.txt`). Motorların
  `.so` içinde gömdüğü kopyaya Kotlin'den erişim yok; APK'ya ~0,6 MB (sıkıştırılmış) ekler. Açılışta yalnızca
  kullanılan kesim, ilk çizimde okunur.

## 7. Simgeler

- **Çizim kuralları:** 24 birimlik ızgara, 2 birim kenar payı (bütün noktalar 1,5–22,5 arasında; test denetler),
  1,8 birim çizgi, yuvarlak uç ve birleşim. Dolgu yalnız nokta ve küçük işaretlerde (⋮, bilgi noktası, karartma
  çubuğu). Belge sayfası simgelerinde sağ üst köşe kıvrık.
- **Hepsi bizim çizimimiz**; hiçbir hazır set kopyalanmadı. SVG yol verisi olarak `BadoIconData.kt`'de durur,
  `BadoIcons` ilk kullanımda Compose vektörüne çevirir (açılışta maliyet yok).
- **Yazma aracı:** `tools/bado-icons/icons.py` simgeleri yardımcılarla (yuvarlak dikdörtgen, daire, çizgi) yazar,
  `BadoIconData.kt`'yi üretir ve bir önizleme PNG'si çizer:
  `python3 tools/bado-icons/icons.py android/app/src/main/java/org/mobileofficefree/app/BadoIconData.kt onizleme.png`.
  Yeni simge: önce betiğe ekleyin, PNG'ye bakın, sonra `BadoIcons` içine adını yazın.
- **Eski çağrılar:** `ToolItem("⎙", …)` ve Word/Excel `Tool("✂", …)` gibi sembol karakteri verilen yerler
  `BadoIcons.forGlyph` ile aynı simgeyi çizer; yeni kodda doğrudan `ToolItem(BadoIcons.Print, …)` yazın.
- Simgeli her düğmenin bir **adı** vardır: görünür etiketi ya da `contentDescription`'ı. Emülatör testi
  (`scripts/emulator-smoke.sh`) "Geri", "Diğer seçenekler", "Kaydet", "Düzenle", "Yaz ve çiz", "Karart",
  "Metin kutusu", araç adları… ile arar; bunlar değiştirilmez.

## 8. Bileşenler

| Bileşen | Ne zaman | Görünüş |
|---|---|---|
| `BadoButton(kind = PRIMARY)` | Ekranın ya da çubuğun tek ana işi ("Bitti", "Kahve ısmarla") | Ana renk dolgu, `control` köşe, simge + yazı |
| `BadoButton(kind = TONAL)` | Yan işler, üst çubuktaki "Kaydet", "Geri al" | İkinci rengin açık tonu |
| `BadoButton(kind = QUIET / DANGER)` | Diyalog altı, "Varsayılanlara dön" | Dolgusuz, ana renk / kırmızı yazı |
| `BadoToolButton` | Yatay araç sırası: slayt çubuğu, seçim çubuğu, Excel "Ekle/Düzen/Veri" | Simge (ana renk) + yazı yan yana; açık durum ikinci renk tonu; silme kırmızı |
| `BadoChip` | Birkaçından biri: kalem/vurgu/metin, Excel sekmeleri, süzgeçler, punto ve yazı tipi | Seçili değil: `surfaceVariant`; seçili: ana renk dolgu. Kalem çiplerinde mürekkep rengi örneği |
| `BadoIconButton` | Yalnız simgeli düğme: üst çubuk, ↶/↷, ▲/▼, −/+ | 40 dp, 48 dp dokunma alanı; `tonal` yumuşak dolgu; `selected` ana renk + yaprak |
| `BadoBackButton`, `BadoMoreButton` | Üst çubuğun geri oku, satır ve çubukların ⋮'si | "Geri", "Diğer seçenekler" adlarıyla |
| `ToolItem` + `SoftToolbar` | Belgenin altındaki araç çubuğu (PDF, Word, sunu, DWG, resim, metin, fatura, ana sayfa seçimi) | Simge kutucuğu (ana rengin açık tonu) üstte, kısa ad altta; açık olan araç ana renk dolgu + yaprak; "Araç adlarını göster" kapalıyken yalnız simge |
| Word/Excel `Tool` | Biçim araçları (K, İ, A, hizalama, kes/kopyala…) | `ToolItem`'ın küçük kardeşi; açık biçim ikinci renk tonu |
| `BadoMenuItem` | Açılır menü satırı | Solda ana renkte simge, sağda seçiliyse onay; silme kırmızı |
| `BadoFab` | Ana sayfadaki "Yeni" | Bado yaprağı biçiminde, ana renk |
| `BadoTile(tone)` | Ayar satırlarının ve hızlı işlemlerin işareti | Yaprak biçimli, bölümün tonunda (Görünüm/Okuma: ana, Gizlilik: ikinci, Destek: vurgu, Hakkında: nötr, silme: kırmızı) |
| `Segmented` | 2–4 seçenek: Tüm belgeler/Son açılanlar, koyuluk, köşe, yoğunluk | `surfaceVariant` yol, seçili segment kabarık |
| `BadoCard`, `BadoSectionLabel` | Ayar grupları | Kart rengi ve köşesi; küçük BÜYÜK HARF başlık (dilin kurallarıyla: Türkçede i → İ) |

**Diyaloglar:** Material `AlertDialog`; köşesi `sheet`, yazısı Inter. Onaylayan düğme sağda dolgusuz ana renk,
silen düğme kırmızı yazı, vazgeç solunda. Diyalogda dolgu düğme kullanılmaz.

**Üst çubuk:** solda `BadoBackButton`; sağda en fazla bir yazılı düğme ("Kaydet", tonlu) ve simgeli düğmeler; geri
kalanı ⋮ menüsüne (büyük yazıda dosya adı sıkışmasın diye).

## 9. Görünüm ekranı

Ayarlar → Görünüm. En üstte uygulamanın kendisinden bir önizleme (belge satırı, çipler, araç çubuğu); sonra:

- **Renk paleti:** yaprak biçimli örnekler (üstte ana renk, altta ikinci renk, vurgu ve kâğıt şeritleri), Telefonun
  renkleri (Android 12+), Kendi rengin (ton ve canlılık kaydırıcıları; okunurluk otomatik korunur).
- **Açık ya da koyu:** Otomatik / Açık / Koyu / Gece.
- **Köşeler:** Yuvarlak / Orta / Keskin. **Yoğunluk:** Rahat / Sıkı. **Ana sayfa görünümü:** Liste / Izgara
  (ızgarada her belge bir kart: rozet ve ⋮ üstte, ad iki satır, ayrıntılar altta; tablette 4 sütun).
- **Araç adlarını göster** (açık/kapalı) ve **Yazı boyutu** (%85–%130).
- **Varsayılanlara dön.**

Hepsi `ThemeSettings` ile `theme` SharedPreferences dosyasına yazılır (eski sürümlerin kayıtları taşınır: Okyanus →
İznik, Nane → Ege, Mercan/Gül → Lale, Gün batımı → Safran, Orman → Zeytin; eski "yuvarlaklık" sayısı → Köşeler).
Varsayılanlar: İznik, Otomatik, Orta, Rahat, adlar açık, Liste, %100. Ölçüm raporu (Tanılama) bu seçimleri de yazar.

## 10. Kalanlar

- Bazı ekranların içindeki düz `TextButton`'lar (seçim çubukları, diyalog içi düğmeler, slayt nesne çubuğunun yazılı
  düğmeleri) temanın renk ve yazısını alıyor ama `BadoToolButton`'a henüz taşınmadı; o dosyalarda başka işler
  sürdüğü için birleşmeden sonra taşınacak.
- Slayt şekil menüsündeki ▭ ● ▲ ★ ♥ karakterleri şeklin kendisini gösterdiği için bilerek bırakıldı.
- Uygulama simgesi (launcher) henüz yeni dile göre yeniden çizilmedi.
- Sahibin beğendiği yeni tema (başka bir araçla tasarlandı) gelince `BadoLook` uygulayan yeni bir nesne olarak
  takılacak ve `ActiveLook` ona çevrilecek; Türk paletleri "Renk paleti" seçenekleri olarak kalır, daha fazla
  cilalanmadı.
