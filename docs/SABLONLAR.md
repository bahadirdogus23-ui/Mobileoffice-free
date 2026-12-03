# Türk resmî belge şablonları

Vizyondaki 9. özellik ([VIZYON.md](VIZYON.md)). Ana ekranda **Yeni → Şablonlar…** bir galeri açar; şablonlar
gruplar hâlinde, her biri kısa bir açıklamayla listelenir. Biri seçilince sistemin kaydetme penceresi açılır, kişi
dosyanın yerini ve adını seçer, dosya yazılır ve hemen açılır. Şablon sıradan bir DOCX ya da XLSX dosyasıdır; her
belge gibi düzenlenir ve kaydedilir.

## Şablonlar

| Grup | Şablon | Tür | İçerik |
|---|---|---|---|
| Dilekçeler | Dilekçe (genel) | DOCX | Tarih, makam, konu, metin, "Gereğini arz ederim.", imza, kimlik/adres/telefon, ekler |
| | İstifa dilekçesi | DOCX | İnsan kaynaklarına; ayrılış tarihi, bildirim süresi, zimmet teslimi |
| | İzin dilekçesi | DOCX | İzin türü ve tarihleri, izin süresince adres, yerine bakacak kişi |
| | Resmî yazı | DOCX | Kurumdan kuruma: sayı, konu, ilgi, dağıtım |
| Tutanaklar | Tutanak | DOCX | Tarih/saat, yer, konu, olayın anlatımı, imza tablosu |
| | Toplantı tutanağı | DOCX | Katılanlar (imzalı), gündem, görüşmeler, sorumlusu ve son tarihi belli kararlar |
| | İş yeri teslim tutanağı | DOCX | İşin bilgileri, yerin durumu, röper noktaları, teslim edilen belgeler, üç imza |
| İş / Teklif | Hakediş özeti | XLSX | İş kalemleri, bu dönem ve kümülatif tutar, KDV, kesintiler, yükleniciye ödenecek tutar |
| | Fiyat teklifi | XLSX | Kalemler, iskonto, tek hücreden değişen KDV oranı, genel toplam |
| | Proforma fatura | XLSX | Satıcı, alıcı, kalemler, KDV oranı hücresi, ödeme bilgisi |
| Sözleşme örnekleri | Kira sözleşmesi (örnek) | DOCX | Kiralanan, taraflar, kira koşulları, örnek genel şartlar, özel şartlar, imzalar |
| Diğer | Özgeçmiş, Ders planı, Aylık bütçe | DOCX / XLSX | Önceden de olan genel şablonlar |

## Yazım kuralları

- **Dilekçe düzeni:** tarih sağ üstte; makam ortada, büyük harfle ve kalın; metin iki yana yaslı, ilk satır içeride;
  son paragraf "Gereğini arz ederim."; imza ve ad soyad sağda; altında solda T.C. Kimlik No, Adres, Tel ve varsa
  ekler listesi ("EKLER: 1- …"). Üç dilekçe de aynı yardımcıdan (`petition`) üretilir, düzen tek yerde durur.
- **Doldurulacak yerler köşeli parantez içindedir:** `[Ad Soyad]`, `[gg.aa.yyyy]`, `[11 haneli kimlik numarası]`,
  `[05xx xxx xx xx]`. Belgelerde gerçek kişi, kurum, kimlik ya da telefon numarası yoktur; test, metinde on ve daha
  uzun bir rakam dizisi olmadığını denetler.
- **Kira sözleşmesi** başlığında "(ÖRNEK)" yazar ve en üstte çerçeveli bir uyarı vardır: "ÖRNEKTİR, HUKUKİ
  DANIŞMANLIK DEĞİLDİR." Genel şartlar kanun maddesi ya da oran vermez; kira artışı için "yürürlükteki mevzuatın
  izin verdiği sınır" der.
- Şablon metinleri yalnızca Türkçedir (Türk resmî belgeleri); şablon adları ve açıklamaları Türkçe ve İngilizce
  verilir, galeri uygulamanın diline göre gösterir.

## Tablolar: formüller ve biçimler

- Formüller Türkçe adlarla yazılır (`TOPLA`, `YUVARLA`, `;` ayırıcı) ve motorda İngilizce saklanır; Excel ve
  LibreOffice dosyayı kendi dillerinde açar.
- Para tutarları `#,##0.00 "₺"` biçimindedir: uygulamada "1.234,56 ₺" görünür. Oranlar `%0` biçimindedir: "%20".
- **KDV oranı tek hücrededir** (sarı zemin). Fiyat teklifinde B6, hakedişte B23, proformada E20. Hücreye "%10"
  ya da "0,1" yazmak yeter; bütün toplamlar yeniden hesaplanır. Türkçe yazımdaki öndeki yüzde işareti ("%10",
  "%12,5") bunun için `mo-grid`'in Türkçe girişine eklendi.
- **Hakediş:** her satırda toplam miktar = önceki + bu dönem; bu dönem tutarı = bu dönem miktarı × birim fiyat;
  kümülatif tutar = toplam miktar × birim fiyat. İcmalde KDV, KDV dahil tutar, KDV tevkifatı, gelir vergisi
  stopajı, teminat kesintisi, toplam kesinti ve yükleniciye ödenecek tutar formüllüdür. Oranlar (KDV %20,
  tevkifat %40, stopaj %5, teminat %5) varsayılan değerlerdir ve "Sözleşmenize göre değiştirin" notuyla ayrı
  hücrelerdedir. Bir örnek kalem (40 m³ × 2.500 ₺) formüllerin çalıştığını gösterir.

## Kod ve testler

- Şablonlar: `rust/mo-ffi/src/templates.rs`. Word şablonları HTML taslaktan `mo-word` ile (A4, normal kenar
  boşlukları), tablolar `mo-grid`'in hücre girişi ve komutlarıyla (`home.numberFormat`, `home.borders`, …) üretilir.
  `document_templates()` her şablonun kimliğini, türünü, grubunu, adını ve açıklamasını; `template_categories()`
  grupların sırasını; `template_document(id)` dosyanın baytlarını verir.
- Uygulama: `TemplateGallery.kt` (galeri, Bado kartları ve bölüm başlıkları), `HomeScreen.kt` (kaydetme yeri sorma,
  dosyayı `"wt"` ile yazma ve açma). Motor çağrıları `Dispatchers.IO` üzerindedir.
- Rust testleri (`templates::tests`): her şablon üretilir ve motorla yeniden açılır; anahtar metinler vardır;
  dilekçelerde tarih sağda, makam ortada, imza sağdadır; hakediş ve teklif toplamları doğru hesaplanır, oran
  değişince yeniden hesaplanır, kaydedip açınca formüller durur; her şablon iki kez kaydedilince kelime kaybetmez.
- JVM testi (`tools/jvm-smoke/.../TemplatesTest.kt`): galeri grupları ve hakediş hesabı Kotlin bağlamalarından.

## Sonraki adımlar

- Kişinin kendi belgesini şablon olarak kaydetmesi ("Şablonlarım").
- Dilekçede ad, adres gibi bilgileri bir kez girip her şablona doldurma (yalnızca telefonda saklanır).
- Yeni şablonlar: vekâletname örneği, kefalet senedi, iş teklif mektubu, araç satış sözleşmesi örneği.
