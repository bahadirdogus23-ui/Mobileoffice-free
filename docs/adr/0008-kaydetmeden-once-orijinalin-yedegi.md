# ADR-0008: Kaydetmeden önce orijinalin yedeği ve aynı dosya denetimi

- **Durum:** Kabul edildi (6 Aralık 2026); büyük dosyalar ve yarıda kapanan uygulama eklendi (25 Aralık 2026)
- **Bağlam:** AGENTS.md değişmez kural 4 (veri kaybı yok), Rapor §5 P0 "ilk düzenlemede orijinalin
  yedeği", §3.3 "atomik kaydetme"

## Karar

1. **Her tam dosya yazımından önce yedek (`SafeSave`).** Kaydetme bütün dosyayı `"wt"` ile yazar
   (kural 4); `"wt"` dosyayı önce boşaltır. Bulut sağlayıcısı ya da SD kart yazmanın ortasında
   hata verir veya dolarsa kişinin dosyası yarım kalır. Bu yüzden içi dolu bir dosyanın üzerine
   yazmadan hemen önce, dosyanın o anki baytları uygulamanın kendi klasörüne
   (`filesDir/backup/<anahtar>/<dosya adı>`, anahtar `RecoveryStore` gibi adresin SHA-1'i) kopyalanır.
   Paylaşılan depolamaya asla yazılmaz. Yerinde kaydetme (Excel, Word, sunu, düz metin), mevcut
   bir dosyanın seçildiği "Farklı kaydet", PDF kaydı ve ana listedeki kopyalama aynı yardımcıdan
   geçer.
2. **Yalnız ilk yazımda değil, her yazımda.** Yedek böylece başarısız yazımın bozduğu içeriğin
   kendisidir (saatler önceki hâli değil); bir belgeyi bir kez okumak onu kaydetmek kadar sürer.
   Bir yazım başarısız olunca `<anahtar>.failed` işareti konur: işaret durdukça sonraki denemeler
   yarım kalmış dosyayı yedeğin üzerine kopyalamaz; iyi giden bir yazım ya da geri yükleme işareti
   kaldırır.
3. **Sınırlar.** 100 MB'tan büyük dosyanın yedeği yalnızca yazım bitene kadar durur: yazım iyi
   giderse hemen silinir (depolama kişinindir), yarıda kalırsa ötekiler gibi saklanır. Yedek boş
   yerin en çok yarısını kaplayabilir. Başarılı yazımların yedekleri 7 gün, en çok 20 tane ve
   toplam 300 MB tutulur (eskiler önce silinir); başarısız yazımın yedeği yer açmak için silinmez,
   30 gün tutulur. Yedek alınamaması (yeni dosya, yer yok) kaydetmeyi engellemez. Açmak hiçbir şey
   yazmaz; yedek yalnızca kaydederken alınır.
4. **Hata olunca.** Dosya yazmak için açıldıktan sonra bir hata olursa ileti yedeğin saklandığını
   söyler ve ana ekranda tek bir pencere açılır: "Orijinali geri koy" (yedek `"wt"` ile geri
   yazılır), "Orijinali başka yere kaydet…", "Paylaş", "Kapat". Değişiklikler açık belgede kalır.
   Uygulama yazarken kapanırsa (bellek ya da pil bitti) hata yakalanamaz; bu yüzden dosya
   boşaltılmadan önce `<anahtar>.writing` işareti konur (içinde dosyanın adresi), yazım bitince
   kalkar. Bir sonraki açılışta bu işareti bulan uygulama aynı pencereyi bir kez gösterir.
5. **Aynı dosya denetimi (`FileOps.sameFile`).** Ana liste dosyaları MediaStore ya da `file://`
   adresiyle açar, "Farklı kaydet" ise SAF belge adresi döndürür; ham adres karşılaştırması aynı
   dosyayı farklı sanıyordu. Motorun okuyamadığı parçaları silecek yazımları engelleyen bütün
   denetimler (Excel kesik sayfa, Word/sunu eksik okuma, düz metin kesik görünüm, PDF'nin açık
   dosyası, kopyalama) artık yolu (`/sdcard` takma adları, büyük/küçük harf), MediaStore kimliğini
   ve sistem sağlayıcılarının belge kimliğini (`primary:…`, `raw:…`, `msf:…`, `document:…`)
   karşılaştırır. Karar verilemezse (ör. bulut sürücüsü) aynı ad ve aynı, sıfırdan büyük boyut
   "aynı dosya" sayılır: yanlış "aynı" yalnızca başka bir ad ister, yanlış "farklı" veri siler.

## Sonuçlar

- Her kayıtta dosya bir kez okunur ve uygulamanın kendi alanına yazılır.
- Kapatılan öneri yeniden gösterilmez; yedek ve işareti 30 gün durur.
- Mantığın Android'den bağımsız kısmı (`BackupStore`, `sameFileIdentity`, `documentTarget`) JVM
  birim testleriyle denetlenir (`SafeSaveTest`).
