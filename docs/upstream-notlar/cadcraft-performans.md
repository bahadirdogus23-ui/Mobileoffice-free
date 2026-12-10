# CadCraft: büyük DWG/DXF dosyalarında açma süresi ve bellek

Sabitlenmiş sürüm: `cadcraft` @ `56542407292b911ad30523cfcfa987923fe2f8e2` (`rust/Cargo.toml`).
Satır numaraları bu sürüme göredir (`~/.cargo/git/checkouts/cadcraft-*/5654240/`).

## Belirti (sahada)

S25 Ultra sınıfı telefonda 16,9 MB'lık DWG 10,6–10,9 sn'de açılıyor, yerel bellek 1845 MB'a kadar
çıkıyor (toplam PSS 763 MB). 4–6 GB RAM'li telefonlarda uygulamanın sistemce öldürülme riski var.
Bir görünüm çizimi ortalama 295 ms, en çok 1267 ms sürüyordu.

## Ölçüm (masaüstü, 4 çekirdek, release; test sırasında üretilen sentetik çizim)

612.500 nesne (çizgi, LWPOLYLINE, yay, daire, metin, düz ve ANSI31 tarama, iç içe blok
eklemeleri, kesikli çizgi tipi) → motorun kendi yazıcısıyla 18,2 MB DWG ve 118 MB DXF.

| Adım | Süre | Bellek |
|---|---|---|
| `cadcraft_io::read` (DWG) | 8,0–8,6 sn | tepe (VmHWM) **3,36 GB**; çizim açıldıktan sonra kalıcı ≈ 585 MB |
| — bunun DWG→DXF çevirisi (callgrind, 2,5 MB'lık küçük örnek) | işin ≈ %29'u | DXF metni bütünüyle bellekte |
| — DXF ayrıştırma + çizime yerleştirme | işin ≈ %71'i | bütün etiket (tag) dizisi bellekte |
| 118 MB DXF doğrudan | 4,5 sn | tepe 2,6 GB |

Açılıştaki süre ve tepe belleğin tamamı motorun içinde; bizim katmanımız (mo-cad, mo-ffi, Kotlin)
dosyanın baytlarını yalnızca birer kez kopyalıyor (≈ 18 MB) ve onları açılış biter bitmez bırakıyor.

## Motordaki nedenler (dosya:satır)

1. **DWG önce bütün bir DXF metnine çevriliyor, sonra o metin ayrıştırılıyor.**
   `crates/io/src/lib.rs:66-68` — `cadcraft_dwg::dwg_to_dxf_noted(...)` ardından
   `dxf_read::read(&dxf)`. `crates/dwg/src/lib.rs:90-115`: acadrust belgesi `CappedWriter`'a
   (`Vec<u8>`) DXF olarak yazılıyor; bu metin DWG'nin ≈ 6–7 katı. Aynı anda bellekte: acadrust'ın
   belge modeli + DXF metni + (aşağıdaki) etiket dizisi + oluşan `Drawing`.
   *Öneri:* acadrust belgesinden `Drawing`'e doğrudan dönüşüm ya da en azından DXF'i akış hâlinde
   ayrıştırma; acadrust belgesini DXF yazıldıktan hemen sonra bırakma.
2. **DXF'in bütün etiketleri tek bir `Vec<Tag>` olarak tutuluyor.**
   `crates/io/src/dxf_read.rs:80` — `cadcraft_dxf::parse(bytes)` (`crates/dxf/src/lib.rs:173`)
   tüm dosyayı etiketlere çeviriyor; bölümler (`sections`) ve kayıtlar (`records`) bunun üzerinde
   ayrıca dilimleniyor. Ayrıca `crates/io/src/dxf_raw.rs` (`dxf_raw::read`, `head`, `norm`) kayıt
   için ham verileri yeniden biçimlendirip saklıyor (küçük örnekte okuma işinin ≈ %15'i). Salt
   görüntüleyen bir uygulama için bu ham kopyayı atlayan bir seçenek yok.
3. **Başlık değişkenine her bakış bir `String` ayırıyor.**
   `crates/doc/src/header.rs:58-59` — `Header::get` her çağrıda
   `name.trim_start_matches('$').to_ascii_uppercase()` ile yeni bir dize üretip `BTreeMap`'te
   arıyor. Görüntüleme listesi kurulurken nesne başına çağrılıyor
   (`crates/render/src/props.rs:37` `LTSCALE`, `:57` `LWDEFAULT`): küçük örnekte liste kurmanın
   ≈ %29'u (`resolve_common` içinde). *Öneri:* sık okunan değişkenleri `Builder`'da bir kez okuyup
   saklamak ya da anahtarları büyük harfle sabit `&str` olarak aramak.
4. **CPU raster çizici görünüşe göre ayıklama/ayrıntı düzeyi uygulamıyor.**
   `crates/render/src/raster.rs:74-167` — her çizimde listenin bütün öğeleri dolaşılıyor;
   çoklu çizginin sınır kutusu her karede noktalarından yeniden hesaplanıyor (`:95`), üçgenler
   (`Kind::Tris`, metin dolguları, düz taramalar) hiç ayıklanmıyor (`:120-138`), piksel altı öğeler
   tek tek kenar yumuşatmalı çizgi olarak çiziliyor. Tam görünümde 3,5 milyon öğe → 3 sn.
5. **Ekran için ayrıntı düzeyi (`Options::min_dash`, `Options::view`) varsayılan olarak kapalı.**
   `crates/render/src/pipeline.rs:49-65`. Açılmazsa her kesik çizgi parçası ve taramanın her desen
   çizgisi bütün çizim için listede tutuluyor (`crates/render/src/hatch.rs:5-9`). Bu bizim
   tarafımızda düzeltildi (aşağıda); motorun kendi tuvali de böyle kullanıyor
   (`crates/ui-egui/src/canvas/list.rs:125-139`).
6. **Nesne yakalama için uzamsal dizin genel bir önbellekte duruyor** ve belge kapansa da kalıyor
   (`crates/engine/src/spatial.rs:221-254`, `CACHE_SIZE = 4`). Biz belge kapanırken
   `spatial::clear_cache()` çağırıyoruz.

## Bizim tarafta yapılanlar (motoru yamamadan, yalnızca açık API ile)

- `mo-cad`: her alan için bir **genel bakış listesi**, motorun ekran ayrıntı düzeyiyle kuruluyor
  (eğri toleransı ve 2 piksellik kesik/desen eşiği, alanın 6000 piksel genişliğe kadar olan
  görünümlerine göre). Liste: 3,55 M öğe / 10,85 M nokta (≈ 288 MB) → 2,29 M / 8,30 M (≈ 208 MB).
- Daha yakın görünümlerde model alanı, motorun uzamsal dizininin (`SpatialIndex::query`)
  bulduğu, görünümün çevresindeki nesnelerden `build_entities` ile kurulan bir **ayrıntı
  listesinden** çiziliyor (yarım piksel eğri ayrıntısı, tarama desenleri yalnızca pencerede);
  görünüm pencereden çıkınca ya da yakınlaştırma 2 kat değişince yeniden kuruluyor; uzaklaşınca
  bırakılıyor.
- Her kare çizilmeden önce görünmeyen öğeler atılıyor, yarım pikselden yakın noktalar
  düşürülüyor, piksel altı öğeler piksel başına tek nokta oluyor. Kare dizileri ve piksel tamponu
  kareden kareye yeniden kullanılıyor; piksel dizisi kopyalanmadan (`Pixmap::take`) veriliyor.
- Kotlin: aynı anda tek çizim; çizim sürerken istenen görünümler sıraya dizilmiyor, bitince
  yalnızca en yenisi çiziliyor. Bir önceki bitmap sonraki çizimin tuvali olarak yeniden
  kullanılıyor. Dosya, sağlayıcının bildirdiği boyutta tek diziye okunuyor.

| Sentetik DWG (18,2 MB, 612 bin nesne), 1080×2340 | Önce | Sonra |
|---|---|---|
| Açma (`CadDoc::open`) | 8,1 sn | 8,1–8,6 sn (motor) |
| Tam görünüm çizimi | 3070–3200 ms | 530–570 ms |
| ×4 | 700 ms | 280–360 ms |
| ×16 | 191 ms | 58 ms (ilk kez 620 ms: uzamsal dizin + ayrıntı listesi) |
| ×64 | 133 ms | 8 ms |
| ×256 | 125 ms | 3 ms |
| Katman gizle + çiz | 3,7 sn | 1,1 sn |
| Görüntüleme listesi | ≈ 288 MB | ≈ 208 MB |

Açılıştaki 3,36 GB tepe (sahadaki 1845 MB) yukarıdaki 1. ve 2. maddeler düzelmeden düşmez.

## Aralık 2026: açılışın tepe belleği ≈ %40 düştü

Sahada (S25 Ultra) 16,9 MB DWG: 11,7–16,5 sn, VmHWM ≈ 315 MB → 2,9–3,0 GB. Dosya elimizde yok;
ölçüm `rust/mo-cad/examples/cad_open_cost.rs` ile (geliştirici aracı, uygulamaya girmez):
çizgi, LWPOLYLINE (yaylı), metin (Türkçe harfli), on bloğa 60 bin blok başvurusu, ANSI31 tarama;
`CAD_OPEN_COST_RICH=1` ile yay, daire, kesikli çizgi, düz tarama ve iç içe blok. Çizim motorun
kendi yazıcısıyla DWG, ASCII DXF ve ikili DXF olarak yazılıyor. Her aşamanın süresi, yığın tepesi
ve VmHWM'si yazılıyor (`cargo run --release -p mo-cad --example cad_open_cost -- [ölçek] [dosya]`).

**Bellek nereye gidiyordu** (15,7 MB DWG, 246 bin nesne, yığın tepesi açılıştan önceki kullanımın
üstünde):

| Aşama | Önce | Şimdi |
|---|---|---|
| DWG → DXF (acadrust belgesi + 69,6 MB DXF metni) | +337 MB, 1,6–2,2 sn | aynı (motor) |
| DXF → `Drawing`: tek `Vec<Tag>` (5,66 M etiket × 40 bayt + her metin değerine bir `String` = 333 MB), `sections` ile **bütün etiketlerin ikinci kopyası**, `records` ile ENTITIES'in **üçüncü kopyası**, okuma boyunca duran DXF baytları | +1226 MB | +587 MB |
| Model alanının genel bakış listesi: motorun çok çekirdekli kurulumu parçaları ve birleşik listeyi aynı anda tutuyor (16 bayt/nokta, 32 bayt/öğe; 3,66 M öğe, 10,5 M nokta) | +757 MB geçici, 310 MB kalıcı | +167 MB geçici, 134 MB kalıcı |
| Açılışın tamamı (`CadDoc::open`) | +1354 MB | +700 MB |
| Süreç tepesi (VmHWM) | 1652 MB | 960 MB |
| Açma + genel bakış (sayaçsız) | 3,1 + 0,8 sn | 2,6 + 0,9 sn |

**Yapılanlar:**

1. `rust/vendor/cadcraft-io` (yerel yama, `rust/vendor/cadcraft-io/PATCHES.md`; gridcraft-pdf
   ile aynı düzen): DXF okuyucusu bölümleri ve kayıtları etiket listesinden **kopyalamadan,
   dilim olarak** alıyor; `read_dxf_owned` DXF baytlarını ayrıştırır ayrıştırmaz bırakıyor.
   Ayrıştırma kuralları `cadcraft_dxf`'inkilerle satır satır aynı; motorun kendi 355 testi bu
   kopyada geçiyor.
2. `mo-cad`: `CadDoc::open_owned` (mo-ffi bunu kullanıyor) dosyanın baytlarını okunur okunmaz
   bırakıyor; DWG'nin DXF'i okuyucuya devrediliyor.
3. `mo-cad/src/overview.rs`: model alanının genel bakış listesi motorun `build_entities`'iyle
   1024 nesnelik parçalar hâlinde, çekirdek sayısı kadar iş parçacığında kuruluyor; her parça
   biter bitmez **paketlenip** bırakılıyor: noktalar alanın ortasına göre `f32` (genel bakış
   alanın en çok 6000 piksel genişliğindeki görünümlerine hizmet ediyor; `f32` hatası piksel
   binde birinin altında; yakın görünümler tam duyarlıklı ayrıntı listelerinden çiziliyor;
   ölçüm ve yakalama görüntüleme listesini hiç kullanmıyor), öğe başına 12 bayt (biçem dizini +
   yer), sonsuz çizgiler tam duyarlıklı. Çizilen öğeler motorun listesiyle aynı, aynı sırada
   (birim testi `the_packed_overview_is_the_engines_list`). Motorun blok açma bütçesi
   (`MAX_BLOCK_EXPANSION`, iç içe blok bombalarına karşı) çizim sırasıyla uygulanıyor: bittikten
   sonra blok başvurularının yalnızca öznitelikleri çiziliyor (motorun tek çekirdekli kurulumu
   gibi; çok çekirdekli kurulumu bütçeyi iş parçacıklarının rastgele sırasıyla harcıyor).
   Yerleşim (kâğıt) alanları motorun listesiyle kalıyor (her yakınlaştırmada ondan çiziliyor).

**Biçimlere göre** (dosya başına ayrı süreç, VmHWM; dosyanın baytları iki kez bellekte, telefondaki
gibi):

| Dosya | Önce | Şimdi | Dosya baytı başına (şimdi) |
|---|---|---|---|
| DWG 3,9 / 7,8 / 15,7 / 19,5 MB | 424 / 835 / 1638 / 2042 MB | 252 / 495 / 980 / 1195 MB | 59–64× (önce 105–108×) |
| DWG (zengin) 6,0 / 14,4 MB | 652 / 1571 MB | 400 / 947 MB | 64–67× (önce 109–112×) |
| ASCII DXF 14 / 29 / 57 / 72 MB | 306 / 615 / 1200 / 1499 MB | 187 / 352 / 683 / 852 MB | 11–12× (önce 20–21×) |
| ASCII DXF (zengin) 22 / 54 MB | 501 / 1192 MB | 293 / 688 MB | 12–13× (önce 22–23×) |
| İkili DXF 11 / 21 / 42 / 53 MB | 298 / 601 / 1172 / 1463 MB | 174 / 342 / 668 / 834 MB | 14–16× (önce 26–28×) |
| İkili DXF (zengin) 16 / 39 MB | 490 / 1165 MB | 287 / 674 MB | 16–17× (önce 29–30×) |

Her biçimde tepe öncekinin 0,57–0,61'i; açma süresi %10–30 kısa (genel bakış listesinin kurulması
aynı sürede). Tepe artık açılışta (DXF → `Drawing`), genel bakış listesi onun altında kalıyor.

**Kalanlar (yalnızca motorda düzelir):** DWG'nin önce bütün bir DXF metnine çevrilmesi (1. madde:
acadrust belgesi + DXF metni ≈ 22× DWG); bütün dosyanın tek seferde, etiket başına 40 bayt + bir
`String` ile ayrıştırılması (2. madde: kompakt bir etiket ya da bölüm bölüm ayrıştırma);
`dxf_raw::read`'in ham kopyaları. `cadcraft_dxf::sections`/`records`'ın dilim döndürmesi
`rust/vendor/cadcraft-io` yamasını gereksiz kılar.

## Açmadan önce bellek denetimi (uygulamada)

Tepe bellek dosyanın onlarca katı olduğu için `CadViewModel` çizimi motora vermeden önce
tepeyi tahmin ediyor (`CadMemory.kt`) ve `ActivityManager.getMemoryInfo()` ile karşılaştırıyor.
İlk ölçüm (Aralık 2026 düzeltmelerinden önce; masaüstü, release, motorun kendi yazdığı sentetik
planlar; dosya başına ayrı süreç, VmHWM):

| Biçim | Dosya → tepe | Dosya baytı başına |
|---|---|---|
| DWG | 1,0 MB → 185 MB · 2,5 MB → 465 MB · 4,8 MB → 888 MB · 14,9 MB → 2,7 GB · 18,2 MB → 3,5 GB | 194–201× |
| ASCII DXF | 6 MB → 142 MB · 16 MB → 363 MB · 31 MB → 691 MB · 96 MB → 2,1 GB · 118 MB → 2,6 GB | 23–25× |
| İkili DXF | 4,5 MB → 140 MB · 23 MB → 684 MB · 71 MB → 2,1 GB | 31–33× |

Sahada (S25 Ultra sınıfı telefon, kişilerin çizdiği gerçek DWG'ler, ölçüm raporundaki VmHWM
olayları): 16,9 MB DWG → 2,9 GB (≈ 172×); aynı süreçte ardından açılan 20,0 MB DWG tepeyi 2,9 GB'ın
üstüne çıkarmadı (yeni bir süreçte tek başına ölçülmedi; 2,9 GB'ı aşmadığına göre ≤ 145×). Gerçek
çizimler sentetik planlardan az bellek istiyor; DWG katsayısı bu yüzden saha ölçüsüne pay
eklenerek 180× yapıldı (sentetik planlardaki 194–201× olası bir üst sınır olarak kalıyor).

Aralık 2026 düzeltmeleri tepeyi her biçimde öncekinin 0,57–0,61'ine indirdi (yukarıdaki tablo).
Katsayılar buna göre: DWG saha ölçüsü × 0,6 ≈ 103× + pay → **110×**; DXF ve ikili DXF ölçülen en
büyük orana ≈ %10 eklenerek **14×** ve **19×** (önce 180×, 24×, 32×).

Tepe dosya boyutuyla doğrusal. Tahmin = 32 MB + dosya × (DWG 110, DXF 14, ikili DXF 19);
bütçe = `availMem` − en az 256 MB ya da Android'in `threshold` değeri (hangisi büyükse).
Tahmin bütçeyi aşarsa kişiye sorulur ("Yine de aç" / "Vazgeç"); "Yine de aç"tan önce diğer
açık belgelerin kurtarma kopyası alınır (`RecoveryHub.copyAllAndWait`, en çok 5 sn).
Karar, tahmin ve açılıştan sonraki gerçek VmHWM ölçüm raporuna olay olarak yazılır
("CAD bellek tahmini: DWG 17.4 MB → 3.4 GB, boş 2.9 GB (eşik 216 MB) → soruldu"); gerçek
telefonlardaki oranlar bu olaylardan izlenip katsayılar gerekirse düzeltilir.
