# ADR-0009: İndirme sayısı GitHub'ın sayacından, yalnız proje sahibine

- **Durum:** Kabul edildi (23 Aralık 2026, proje sahibinin isteği)
- **Bağlam:** Proje sahibi uygulamanın kaç kez indirildiğini bilmek ve bunu yalnızca kendisi görmek istiyor.
  Uygulamada analitik ve izleme yoktur, eklenmeyecektir (AGENTS.md değişmez kural 1).

## Karar

Uygulama hiçbir şey bildirmez. GitHub'ın her sürüm dosyası için zaten tuttuğu indirme sayısı kullanılır.
Her yeşil itmede dosyalar değiştiği ve sayaçları sıfırlandığı için `scripts/download_counts.py` toplamı biriktirir:
dosyalar değiştirilmeden hemen önce (`ci.yml`) ve üç saatte bir (`indirme-sayaci.yml`).

- **Nerede:** `indirme-sayaci` adlı **taslak sürüm** (draft release). GitHub taslakları yalnızca depoya yazma
  yetkisi olanlara gösterir. Yayımlanırsa betik durur ve yazmaz.
- **Günlükler:** Depo herkese açık olduğundan iş günlükleri de açıktır; betik hiçbir sayıyı yazdırmaz.
- **Ne sayılır:** sürüm bağlantısından APK indirme, uygulama içi güncelleme indirme ve güncelleme denetimi
  ayrı ayrı. Ayırmak için uygulama güncellemeyi `guncelleme-<abi>.apk` adlı aynı içerikteki kopyadan indirir
  (`version.json` bu adı verir; uygulamada değişiklik gerekmez).

## Sınırlar

- Sayılan indirmedir, kişi değildir; kimin nereden indirdiği bilinmez.
- 23 Aralık 2026'dan önce değiştirilen dosyaların indirmeleri geri getirilemez.
- O an yayında olan dosyaların anlık sayısı GitHub'ın herkese açık API'sinden okunabilir; toplam okunamaz.
- Google Play indirmeleri buna girmez; onları Play Console yalnız geliştiriciye gösterir.
