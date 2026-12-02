# Bado tasarım dili

BadoOffice'in kendine ait görünümü: renkler, biçimler, aralık, yazı, simgeler ve ortak bileşenler.
Vizyondaki 5. ilke ("Kendine ait bir görünüm", [VIZYON.md](VIZYON.md)) bu belgeyle uygulanır. Yeni bir ekran ya da
düğme bu kurallara uyar; uymayan bir şey görürseniz bu belgeye göre düzeltin.

**30 Kasım 2026:** Sahibin daha çok beğendiği Codex teması ("masa" görünümü: sıcak kâğıt zemin, kitaplık kimliği,
Türk temaları, "Temalarım") temel alındı ve tek tema tanımının arkasına `DeskLook` olarak takıldı. 25 Kasım'daki
ilk Bado görünümünün palet sistemi (`BadoPalettes.kt`), ayrı Görünüm ekranı ve `res/font` içindeki Inter kopyası
kaldırıldı; ortak bileşenler, çizgi simgeler, Siyah (AMOLED) koyuluk, araç adları ve liste/ızgara seçimi kaldı.

## Tek tema tanımı (görünümü değiştirmek için tek yer)

Bütün renkler, biçimler (köşe ölçeği), boyutlar (aralık) ve yazı **tek bir tanımdan** gelir:
`android/app/src/main/java/org/mobileofficefree/app/BadoLook.kt`.

- `interface BadoLook`: bir görünümün sağlaması gerekenler (`fontFamily`, `typography(size)`,
  `colorScheme(context, look, customAccent, customTint, darkness)`, `shapes(roundness)`, `materialShapes(roundness)`,
  `spacing(compact)`, `kindColor(kind)`, `udfColor`).
- `object DeskLook`: bugünkü görünüm. Renk üretimi `softScheme` + `readableInk`, köşeler `softShapes`/`deskShapes`,
  yazı `workspaceTypography`; hepsi aynı dosyada.
- `val ActiveLook: BadoLook = DeskLook`: uygulamanın çizdiği görünüm. **Başka bir görünümü takmak için**
  `BadoLook`'u uygulayan yeni bir nesne yazıp bu satırı ona çevirmek yeter; ekranlara dokunulmaz.

Ekranlar renk ya da köşe yarıçapı yazmaz: `MaterialTheme.colorScheme/typography/shapes` ve `Bado.shapes`,
`Bado.spacing`, `Bado.options` (Theme.kt) okur; `MobileOfficeTheme` bunları `ActiveLook`'tan doldurur. Kişinin
seçimleri (tema, açık/koyu/siyah, köşe, aralık, yazı boyutu, araç adları, liste/ızgara, kayıtlı temalar)
`ThemeSettings`'te (Theme.kt) durur ve görünüme parametre olarak verilir; yeni bir görünüm de bunlara uyar.

Öteki dosyalar: `BadoComponents.kt` (ortak bileşenler), `SoftToolbar.kt` (alt araç çubuğu), `BadoIcons.kt` +
`BadoIconData.kt` (çizgi simgeler), `res/drawable/ic_desk_*.xml` ve `ic_bado_mark.xml` (kitaplık simgeleri ve
işaret), `ThemePicker.kt` (Görünüm ayarları), `AppearanceProfile.kt` (kayıtlı temalar). Testler: `AppearanceTest`
(okunurluk, kayıtlı temalar, yazı ölçeği), `BadoIconDataTest`.

## 1. Denetim: neler tutarsızdı (22 Kasım 2026)

Sahibin geri bildirimi: "Bazı menü tuşları temayla uyumlu değil" ve "Geri al tuşunun şekli uygulamaya uyumsuz."
Arayüz baştan sona tarandı; bulunanlar ve bugünkü durumları:

| # | Bulgu | Ne yapıldı |
|---|---|---|
| 1 | **Beş ayrı düğme biçimi** yan yana (hap, 8/14 dp köşe, çerçeveli, çıplak yazı) | Tek düğme ailesi: `BadoButton`, `BadoToolButton`, `BadoChip`, `BadoIconButton`; hepsi aynı köşe ölçeğinden |
| 2 | **"↶ Geri al"** hap biçimli, yanındaki çipler köşeli | Geri al tonlu `BadoButton` + simge; Bitti ana renkte `BadoButton` |
| 3 | **Emoji simge yerine** (📝📊📷🗑🔒⚙…) her telefonda başka çizilir, temaya uymaz | Kendi çizdiğimiz çizgi simgeler (`BadoIcons`) ve kitaplıkta `ic_desk_*` simgeleri |
| 4 | **Sabit renkler**: ayar ve hızlı işlem kutularında ayrı ayrı iOS renkleri | Kutucuklar temanın tonlarından (`TileTone`); kitaplık kısayolları tek kartta ana renkte |
| 5 | **Uyumsuz köşeler**; "köşe" ayarı elle yazılan şekilleri değiştirmiyordu | Köşe ölçeği (`BadoShapes` + Material `Shapes`) ve "Köşeler" ayarı bütün bileşenlerde |
| 6 | **Koyu tema boşlukları**: durum çubuğu simgeleri telefonun koyuluğunu izliyordu | Durum ve gezinme çubuğu simgeleri temayı izler |
| 7 | **Okunurluk**: üç rozet rengi beyaz yazıyla 4,5:1'e ulaşmıyordu; özel renk denetlenmiyordu | Rozet harfleri ve bütün metin rolleri `readableInk` ile en az 4,5:1 (testli) |
| 8 | **Dosya eylemleri sayfası** yarı açılıyordu | Sayfa tam açılır; emülatör testi gerekirse yukarı sürükler |

## 2. İlkeler

1. **Tek aile.** Ekranda dokunulan her şey aşağıdaki bileşenlerden biridir. Bir ekran kendi düğmesini çizmez.
2. **Renk rol taşır, süs değildir.** Ana renk (primary) "burada dokunulur / seçili" demektir; ana rengin açık yıkaması
   (primaryContainer) kitaplık başlığı, önizleme ve tonlu yüzeyler içindir; kırmızı (error) yalnızca geri dönüşü zor
   işleri gösterir.
3. **Simge çizgidir, emoji değildir.** Arayüzde emoji ve sembol karakteri simge olarak kullanılmaz. Harfler (K, İ, A,
   A−, ¶, 1.) yazı biçimini anlatan tipografidir.
4. **Kâğıt ve masa.** Zemin sıcak bir masa rengidir, kartlar ve listeler onun üstünde biraz daha açık "kâğıt"tır;
   ikisi de temanın vurgu rengiyle hafifçe boyanır. Belge rozetleri sağ üst köşesi kesik bir sayfa biçimindedir.
5. **Bado yaprağı.** İki karşı köşesi daha yuvarlak dörtgen; yalnız öne çıkan yerlerde: yeni belge düğmesi, seçili
   araç, ayar kutucukları. Her yerde kullanılırsa anlamını yitirir.
6. **Okunurluk pazarlık konusu değil.** Her metin/zemin çifti en az 4,5:1; dokunma alanı en az 48 dp; yazı büyütülünce
   de kesilmez, simgeler ve rozetler sabit boyda kalır.
7. **Kişinin tercihi uygulanır, anında.** Görünüm ayarları kaydedilir kaydedilmez bütün uygulama yeniden çizilir.

## 3. Renkler: tek vurgudan üretilen tema

Her tema tek bir **vurgu rengidir** (`ThemePreset.accent`). `softScheme(accent, dark, tint, black)` bütün Material
rollerini ondan üretir:

| Rol | Ne için | Açıkta | Koyuda |
|---|---|---|---|
| `background` / `surface` ("masa") | Ekranın zemini | `#F6F4EF`, vurgudan %5,5 | `#15191B`, vurgudan %5,5 (Siyah: `#000000`) |
| `surfaceContainerLow` / `surfaceContainer` ("kâğıt") | Kartlar, liste grupları, çubuklar, menüler | `#FFFEFA`, vurgudan %2,5 | `#202628` (Siyah: `#101315`) |
| `surfaceContainerHigh` | Diyaloglar | `#F1EFE9` | `#2A3033` (Siyah: `#1B2023`) |
| `surfaceVariant` / `surfaceContainerHighest` | Segment yolu, seçili olmayan çipler | `#EBE9E1`, vurgudan %7 | `#333B3F` (Siyah: `#262C2F`) |
| `primary` | Dokunulan, seçili | Vurgu, `readableInk` ile en kabarık zeminde 4,5:1'e çekilir | aynı |
| `primaryContainer` | Kitaplık başlığı, önizleme, tonlu yüzeyler | Kâğıttan vurguya %14 | %28 |
| `onSurfaceVariant` | İkincil yazı | Mürekkepten masaya %27, ≥ 4,5:1 | aynı |

`readableInk(ink, paper)` bir mürekkep rengini, zemininde 4,5:1'e ulaşana dek beyaza ya da siyaha doğru en az
miktarda kaydırır; tema, özel renk ve belge rozeti harfleri hep bundan geçer.

**Temalar:** Bado'nun kendi yedisi önde, klasik vurgular "Klasik paletler" altında.

| Tema | Vurgu | | Klasik | Vurgu |
|---|---|---|---|---|
| **İznik** (varsayılan) | `#235A89` | | Okyanus | `#0A84FF` |
| **Lale** | `#AB344E` | | Nane | `#00C7A3` |
| **Kapadokya** | `#965239` | | Lavanta | `#7D6BFF` |
| **Ege** | `#006D72` | | Mercan | `#FF6F61` |
| **Zeytin** | `#596C38` | | Gün batımı | `#FF9F0A` |
| **Safran** | `#97631A` | | Gül | `#FF375F` |
| **Gece** | `#554B86` | | Orman, Grafit | `#34A853`, `#5E6B7A` |

Ayrıca **Telefon renkleri** (Android 12+ dinamik renk) ve **Özel** (ton ve canlılık kaydırıcıları, isteğe bağlı
"Zemin tonu"). Hazır temalarda zemin vurguyla boyanır; Özel'de zemin tonu açılıp kapatılabilir.

**Koyuluk** dört seçenek: **Otomatik** (telefon gibi), **Açık**, **Koyu**, **Siyah (AMOLED)**: aynı koyu tema, zemin
saf siyah, kartlar ancak seçilecek kadar açık. ("Gece" bir temanın, Siyah bir koyuluğun adıdır.)

**Test:** `AppearanceTest` her hazır temanın vurgusu ve beyaz, siyah, sarı uç renkleri için açık, koyu ve siyah
şemalarda ana renk/zemin, ana renk üstü yazı, yıkama üstü yazı, ikincil yazı ve gövde yazısı çiftlerini 4,5:1'e karşı
denetler.

**Belge türü renkleri** (W mavi, X yeşil, P turuncu, PDF kırmızı, DWG camgöbeği, UDF koyu kırmızı…) temadan bağımsız
sabit kalır: tanınırlık için (`DeskLook.kindColor`). Harfleri `readableInk` ile yazılır.

## 4. Biçim ölçeği: Köşeler

"Köşeler" ayarı: **Keskin** (×0,5), **Yumuşak** (×1, varsayılan), **Yuvarlak** (×1,5). Material'ın `Shapes`'i
(`softShapes`) ve `Bado.shapes` aynı çarpanla yapılır:

| Jeton | Ne için | Yumuşak |
|---|---|---|
| Material `extraSmall` / `small` / `medium` | Küçük işaretler, segment içi, menüler, arama kutusu | 6 / 10 / 14 dp |
| Material `large` / `extraLarge` | Kartlar, kitaplık kısayolları / diyaloglar | 20 / 28 dp |
| `control` | Düğmeler, çipler, segmentler | 12 dp |
| `tool` | Araç kutucukları | 12 dp |
| `card` (`cardRadius`) | Kartlar, liste grupları, ızgara kutuları | 20 dp |
| `sheet` | Alt sayfalar | 28 dp |
| `small` | Küçük rozetler, renk örnekleri | 6 dp |
| `leaf` | Bado yaprağı (2. ilke 5) | 16/5 dp |

Kodda sabit `RoundedCornerShape(…dp)` yazılmaz (yalnız hücre, sayfa gibi belgenin kendi çizimi hariç).

## 5. Aralık

"Aralık": **Ferah** (varsayılan) ve **Sıkı**. Sıkı'da dosya satırları ve rozetler küçülür (rozet 44 → 30 dp) ve
`Bado.spacing` daralır:

| Jeton | Ferah | Sıkı |
|---|---|---|
| `toolMinWidth` (araç genişliği) | 64 dp | 54 dp |
| `toolTile` (simge kutucuğu) | 38 dp | 32 dp |
| `barPadding` (çubuk iç boşluğu) | 6 dp | 3 dp |
| `rowPadding` (liste satırı) | 12 dp | 8 dp |
| `gap` (denetimler arası) | 8 dp | 6 dp |

Sıkı'da da dokunma alanı 48 dp'nin altına inmez (`minimumInteractiveComponentSize`).

## 6. Yazı

- Arayüz **telefonun kendi yazı tipiyle** yazılır; kitaplık başlığı (`headlineMedium`) **serif**, orta kalınlıkta ve
  hafif sıkı (−0,5 sp): bir kitap sırtı ya da dergi başlığı gibi. Başlıklar SemiBold/Bold, küçük etiketler 11 sp
  Medium, hafif açık.
- **Arayüz yazı boyutu**: Standart / Büyük (×1,12) / Daha büyük (×1,25). `sp` olarak çarpılır, telefonun erişilebilirlik
  yazı boyutu da ayrıca uygulanır. Belgelerin kendi yazı tipleri ve ölçüleri motorlarda kalır.
- Inter yalnız belge motorlarının içinde (slaytlar, dışa aktarılan PDF'ler); arayüz için APK'ya ayrıca konmaz
  ([BOYUT.md](BOYUT.md)).

## 7. Simgeler

- **Kitaplık simgeleri** (`ic_desk_*`): alt sekmeler (Kitaplık, Word, Excel, PowerPoint, PDF), kısayollar (Aç, Tara,
  Fotoğraflardan PDF, Birleştir), arama, Görünüm (`ic_desk_tune`), "Yeni" menüsü. `ic_bado_mark` kitaplık başlığındaki
  işaret; uygulama simgesi (launcher) de bu işaretle yeniden çizildi. Bir işin `ic_desk_*` simgesi varsa o kullanılır;
  Compose'da `ImageVector.vectorResource(R.drawable.ic_desk_…)` ile `BadoMenuItem`/`BadoIconButton`'a verilir.
- **Çizgi simgeler** (`BadoIcons`): geri kalan her şey (araç çubukları, menüler, ayarlar). 24 birimlik ızgara, 2 birim
  kenar payı (test denetler), 1,8 birim çizgi, yuvarlak uç. Hepsi bizim çizimimiz; SVG yol verisi `BadoIconData.kt`'de,
  ilk kullanımda vektöre çevrilir.
- **Yazma aracı:** `tools/bado-icons/icons.py` simgeleri yazar, `BadoIconData.kt`'yi üretir ve önizleme PNG'si çizer.
- **Eski çağrılar:** `ToolItem("⎙", …)` gibi sembol karakteri verilen yerler `BadoIcons.forGlyph` ile aynı simgeyi
  çizer; yeni kodda doğrudan `ToolItem(BadoIcons.Print, …)` yazın.
- Simgeli her düğmenin bir **adı** vardır: görünür etiketi ya da `contentDescription`'ı. Emülatör testi
  (`scripts/emulator-smoke.sh`) "Ayarlar", "Belgeler", "Dosya adında ara", "Geri", "Diğer seçenekler", "Kaydet",
  "Düzenle", "Çöp kutusu", araç adları… ile arar; bunlar değiştirilmez.

## 8. Bileşenler

| Bileşen | Ne zaman | Görünüş |
|---|---|---|
| `BadoButton(kind = PRIMARY)` | Ekranın ya da çubuğun tek ana işi ("Bitti", "Alanı işaretle") | Ana renk dolgu, `control` köşe, simge + yazı |
| `BadoButton(kind = TONAL)` | Yan işler, üst çubuktaki "Kaydet", "Geri al" | İkinci rengin açık tonu |
| `BadoButton(kind = QUIET / DANGER)` | "Vazgeç" gibi | Dolgusuz, ana renk / kırmızı yazı |
| `BadoToolButton` | Yatay araç sırası: slayt çubuğu, seçili PDF metni, Excel sekmeleri, "İçerikte ara" | Simge + yazı yan yana; silme kırmızı |
| `BadoChip` | Birkaçından biri: kalem/vurgu, süzgeçler, punto | Seçili değil: `surfaceVariant`; seçili: ana renk |
| `BadoIconButton` | Yalnız simgeli düğme: üst çubuk, ↶/↷, −/+ | 48 dp dokunma alanı; `tonal`, `selected`, `tint` |
| `BadoBackButton`, `BadoMoreButton` | Üst çubuğun geri oku, satırların ⋮'si | "Geri", "Diğer seçenekler" adlarıyla |
| `ToolItem` + `SoftToolbar` | Belgenin altındaki araç çubuğu ve ana sayfanın seçim çubuğu | Simge kutucuğu ana rengin yıkamasında, kısa ad altta; açık araç ana renk + yaprak; "Araç adlarını göster" kapalıyken yalnız simge |
| `BadoMenuItem` | Açılır menü satırı | Solda simge, seçiliyse sağda onay; silme kırmızı |
| `FileActionSheet` | Bir dosyanın ⋮'si ve seçim çubuğunun "Diğer"i | Aynı eylem listesi (`FileActionModel`), aynı sıra ve adlar |
| `BadoFab` | Ana sayfadaki "Yeni" | Bado yaprağı biçiminde, ana renk; klavye açıkken gizli |
| `BadoTile(tone)` | Ayar satırlarının işareti | Bölümün tonunda (Okuma: ana, Gizlilik: ikinci, Destek: vurgu, Hakkında: nötr, silme: kırmızı) |
| `Segmented` | 2–4 seçenek: Tüm belgeler/Son açılanlar/Çöp kutusu, koyuluk, köşe, aralık, yazı boyutu | `surfaceVariant` yol, seçili segment ana renk |
| `KindBadge` | Belge türü rozeti | Köşesi kesik sayfa; harfleri `readableInk` |

**Diyaloglar:** Material `AlertDialog`; köşesi `extraLarge`. Onaylayan düğme sağda dolgusuz ana renk, silen düğme
kırmızı yazı, vazgeç solunda.

## 9. Kitaplık (ana sayfa)

- **Başlık:** ana rengin yıkamasında bir şerit: `ic_bado_mark`, uygulama adı, serif başlık ("Belgeler" ya da sekmenin
  adı), Ayarlar (`ic_desk_tune`) ve altında arama kutusu. Klavye açıkken yalnız arama kutusu kalır; FAB ve alt sekmeler
  gizlenir, liste klavyenin üstünde biter.
- **Kısayollar:** tek kâğıt kartta Aç, Tara, Fotoğraflardan PDF, Birleştir (dar ekranda ya da büyük yazıda iki satır).
- **Liste:** satırlar kâğıt bir grupta; seçili satırda rozet yerine onay kutusu; okuma ilerlemesi satırın altında ince
  bir çizgi. **Izgara** seçilirse her belge bir kart (tablette 4 sütun).
- **Arama:** dosya adında anında; iki harften sonra "İçerikte ara" çipi açıksa yazmaya ara verilince belgelerin içinde de
  aranır, eşleşen sözcük vurgulanır ([ICERIK-ARAMA.md](ICERIK-ARAMA.md); iptal edilebilir; atlanan, çok büyük ve
  okunamayan dosyalar söylenir). Geri tuşu önce seçimi, sonra aramayı bırakır.
- **Dosya yönetimi:** ⋮ ve seçim çubuğu aynı eylem listesini açar; silinen dosya Android'in çöp kutusuna gider ve
  "Çöp kutusu" bölümünden geri yüklenir ya da kalıcı silinir.

## 10. Görünüm ayarları

Ayarlar → Görünüm (ayarların en üstündeki vurgulu kart; aynı pencerede açılır, Geri ayarlara döner). En üstte
"Saha notları.pdf" örnek dosyasıyla canlı önizleme; sonra:

- **Açık ya da koyu:** Otomatik / Açık / Koyu / Siyah.
- **Tema:** yuvarlak örnekler (Bado temaları, Telefon renkleri, Özel), "Klasik paletler" açılır listesi; Özel'de
  ton, vurgu canlılığı ve zemin tonu.
- **Arayüz yazı boyutu**, **Aralık** (Ferah / Sıkı), **Köşeler** (Keskin / Yumuşak / Yuvarlak), **Ana sayfa görünümü**
  (Liste / Izgara), **Araç adlarını göster**.
- **Temalarım:** o anki görünüm bir adla kaydedilir, tek dokunuşla geri gelir ya da silinir (`appearance_profiles`
  SharedPreferences dosyası; kayıt `AppearanceProfile.encode`, 9 alan; 7 alanlı eski kayıtlar da okunur).

Seçimler `ThemeSettings` ile `theme` SharedPreferences dosyasına yazılır. Eski kayıtlar taşınır: 25 Kasım sürümünün
"köşe" adı (Keskin/Orta/Yuvarlak) ve "yoğunluk" seçimi yeni köşe ve aralığa; artık sunulmayan bir tema adı İznik'e.
Varsayılanlar: İznik, Otomatik, Yumuşak, Ferah, Standart yazı, adlar açık, Liste. Ölçüm raporu (Tanılama) bu
seçimleri de yazar.

## 11. Kalanlar

- Bazı ekranların içindeki düz `TextButton`'lar (diyalog içi düğmeler, slayt nesne çubuğunun yazılı düğmeleri)
  temanın renk ve yazısını alıyor ama `BadoToolButton`'a henüz taşınmadı.
- Slayt şekil menüsündeki ▭ ● ▲ ★ ♥ karakterleri şeklin kendisini gösterdiği için bilerek bırakıldı.
- Kitaplık dışındaki ekranlarda (belge görüntüleyiciler) `ic_desk_*` karşılığı olmayan işler çizgi simgelerle kalır;
  iki simge ailesinin çizgi kalınlıkları bir sonraki simge turunda eşitlenmeli.
