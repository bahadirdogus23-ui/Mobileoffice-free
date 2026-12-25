# ADR-0010: Dosyalar Java belleğine bütünüyle alınmaz

- **Durum:** Kabul edildi (25 Aralık 2026)
- **Bağlam:** 160 MB'lık bir PPTX "Failed to allocate a 159787824 byte allocation … growth limit
  268435456" hatasıyla açılmadı. AGENTS.md değişmez kural 4 ve 7, Rapor §9 R6

## Sorun

Android, telefonda ne kadar bellek olursa olsun bir uygulamanın Java yığınını sınırlar (çoğu
telefonda 256 MB). Word, Excel, PowerPoint, çizim ve TIFF dosyaları motora tek bir `ByteArray` ile
veriliyor, kaydedilen belge de öyle alınıyordu. 130 MB dolayından büyük bir dosya bu yüzden hiç
açılmıyor; açılabilen büyük bir dosya da kaydedilemiyor, kurtarma kopyası alınamıyordu. Motorların
kendisi yerel bellekte çalışır ve bu sınıra takılmaz. PDF'ler zaten dosya tanıtıcısıyla okunuyordu.

## Karar

1. **`FileBytes` (mo-ffi).** Bütün bir dosyayı yerel bellekte tutan UniFFI nesnesi. Uygulama dosyayı
   1 MB'lık parçalarla doldurur (`ContentResolver.wholeFile`, `File.wholeFile`) ve motora verir
   (`openFile`); motor dosyayı okuyunca bırakır. Kaydetme, dışa aktarma ve kurtarma kopyası da
   `FileBytes` döndürür (`saveFile`, `exportFile`, `exportPdfFile`…); uygulama parça parça yazar.
   `openInputStream` / `openOutputStream` kullanılmaya devam eder, yani tanıtıcı vermeyen
   sağlayıcılarda da çalışır.
2. **Önce dosya hazırlanır, sonra hedef açılır.** `"wt"` hedefi boşalttığı için hazırlama hatası
   kişinin dosyasına dokunmaz (ADR-0008).
3. **Bellek sorusu.** Yerel bellek biterse Android uygulamayı sormadan kapatır. 50 MB ve üstü bir
   dosyanın tahmini gereksinimi (`OpenMemory`: boyutunun yaklaşık dört katı) boş belleğe sığmıyorsa
   dosya açılmadan önce sorulur; çizimlerdeki pencerenin aynısıdır ("Yine de aç" / "İptal"). Küçük
   dosyalar için hiç sorulmaz.
4. **Kurtarma kopyaları.** Değişmeyen belge yeniden kopyalanmaz; uzun süren bir kopyadan sonra on
   katı kadar beklenir (`RecoveryPace`). Önceden kaydedilmemiş bir belge hiç değişmese de her 30
   saniyede baştan yazılıyordu.

## Sonuçlar

- Java yığınında bir belgenin en çok bir parçası durur; büyük dosya yerel bellekte açılır.
- Sınama: `mo-ffi` `bytes::tests`, JVM duman testi, emülatörde 160 MB'lık sunumu açıp düzenleyip
  kaydeden `save-pptx-huge` adımı.
