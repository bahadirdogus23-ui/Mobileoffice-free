# TIFF taramaları

Faks makineleri, faks-e-posta servisleri ve tarayıcılar çoğu zaman çok sayfalı `.tif`/`.tiff` dosyası verir. Uygulama
bunları sayfalı görüntüleyicide açar ve PDF'ye çevirir. **Açmak hiçbir şey yazmaz**; asıl dosya hiç değişmez.

## Kişi ne görür

- Ana ekranda kendi rozeti ("TIFF") ve "TIFF tarama" filtresi; son açılanlarda da yer alır. Başka uygulamadan
  "Birlikte aç" ile `image/tiff` olarak ya da adı/ilk baytları tanınarak `application/octet-stream` olarak gelebilir.
- Sayfalı görünüm: yakınlaştırma, sayfa küçük resimleri, sayfaya git, gece modu, yazdırma, paylaşma.
- **Sayfayı döndür:** yalnız ekranda (ve bundan kaydedilen PDF/PNG'de); dosyaya yazılmaz. Sayfalar panelinde
  "Seç" ile birkaç sayfa birden sola/sağa döndürülür.
- **PDF olarak kaydet:** tüm sayfalar (araç çubuğu) ya da seçili sayfalar (Sayfalar › Seç). Her sayfa taramanın
  ölçüsünde ve çözünürlüğünde olur (ör. 200 dpi A4 → A4); siyah-beyaz sayfalar PDF'de de CCITT G4 olarak kalır,
  JPEG sayfalar JPEG olarak. Sistemin kaydetme penceresiyle yeni dosyaya `"wt"` ile yazılır.
- **Metni tanı (OCR):** "Yalnızca bu sayfa" ekrandaki sayfanın metnini gösterir (kopyala/paylaş); "Aranabilir PDF
  kaydet" her sayfayı telefonda okur (Tesseract, ADR-0006) ve sözcükleri resmin altına görünmez metin olarak
  koyar. İlerleme gösterilir, iptal edilebilir; iptalde hiçbir şey yazılmaz.
- **Sayfayı PNG olarak kaydet:** ekrandaki sayfa (ya da tek seçili sayfa), taramanın çözünürlüğüyle.

## Nasıl okunur (`rust/mo-image`)

- Sayfa listesi kendi IFD okuyucusuyla çıkarılır (klasik TIFF ve BigTIFF, döngü denetimi, en çok 10 000 dizin);
  küçük resim dizinleri (NewSubfileType bit 0) sayfa sayılmaz.
- CCITT G3 (1D, 2D, bayt hizalı), G4 ve "CCITT RLE" `hayro-ccitt` ile, FillOrder 2 dahil; bozuk bir şerit sayfanın
  kalanını beyaz bırakır, okunan satırlar gösterilir.
- LZW, Deflate, PackBits, JPEG ve sıkıştırmasız sayfalar `tiff` paketiyle: 1/2/4/8/16 bit gri, RGB, RGBA (beyaz
  üstüne), CMYK, YCbCr JPEG ve paletli (1–8 bit) sayfalar.
- Bağımlılıklar saf Rust ve sürüme sabitlenmiştir; C kodu yoktur.
- Sınırlar: sayfa en çok 600 milyon piksel ve 128 MiB çözülmüş veri, en/boy oranı en çok 2000; ekrana çizim en çok
  32 milyon piksel. Aşan sayfa açık bir hatayla reddedilir; panik `catch_unwind` ile hataya çevrilir.
- `mo-fuzz` hedefi `tiff` (`rust/mo-image/src/robustness.rs`): G4, G3, paletli ve LZW tohumlarıyla bellek ve süre
  sınırı içinde kalır.

## Kapsam dışı

- İçerik araması TIFF'leri dizine almaz (metin katmanı yoktur); aranabilir PDF'si kaydedilip o aranır.
- Döşemeli (tiled) CCITT sayfaları, eski tip JPEG (sıkıştırma 6), Lab ve kayan noktalı örnekler açılmaz.
- TIFF olarak geri kaydetme ve sayfa silme/sıralama yok; düzenleme için önce PDF'ye çevrilmelidir.

## Testler

- `cargo test -p mo-image`: elle üretilen TIFF'lerle çok sayfa, G4 (204×98 dpi faks dahil), G3 + FillOrder 2, bozuk
  şerit, 1 bit, LZW gri/RGB, Deflate/PackBits, paletli, devasa sayfanın reddi, PNG/PDF çıktısı, döndürme.
- `cargo test -p mo-pdf` (`scanned_pages_become_a_searchable_pdf`) ve `cargo test -p mo-ffi` (`TiffDocument`).
- Emülatör duman testi: `scripts/make_smoke_samples.py` üç sayfalı G4 `mo-smoke-tif.tif` üretir; açılış geçişinde
  `image/tiff` olarak açılır.
