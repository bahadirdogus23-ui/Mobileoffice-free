"""Authoring tool for BadoIcons: builds SVG path strings with helpers, previews them with PIL,
writes BadoIconData.kt. Run: python3 icons.py OUT.kt PREVIEW.png"""
import math, re, sys

def f(v):
    s = ('%.2f' % v).rstrip('0').rstrip('.')
    return '0' if s in ('-0', '') else s

def rr(x, y, w, h, r):
    return (f"M{f(x+r)} {f(y)}H{f(x+w-r)}A{f(r)} {f(r)} 0 0 1 {f(x+w)} {f(y+r)}V{f(y+h-r)}"
            f"A{f(r)} {f(r)} 0 0 1 {f(x+w-r)} {f(y+h)}H{f(x+r)}A{f(r)} {f(r)} 0 0 1 {f(x)} {f(y+h-r)}"
            f"V{f(y+r)}A{f(r)} {f(r)} 0 0 1 {f(x+r)} {f(y)}Z")

def circ(cx, cy, r):
    return f"M{f(cx-r)} {f(cy)}A{f(r)} {f(r)} 0 1 0 {f(cx+r)} {f(cy)}A{f(r)} {f(r)} 0 1 0 {f(cx-r)} {f(cy)}Z"

def pl(*pts, close=False):
    s = 'M' + ' L'.join(f"{f(x)} {f(y)}" for x, y in pts)
    return s + ('Z' if close else '')

def star(cx, cy, ro, ri, n=5, rot=-90):
    pts = []
    for i in range(2 * n):
        r = ro if i % 2 == 0 else ri
        a = math.radians(rot + i * 180 / n)
        pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
    return pl(*pts, close=True)

def rays(cx, cy, r1, r2, n=8):
    out = []
    for i in range(n):
        a = math.radians(i * 360 / n)
        out.append(pl((cx + r1 * math.cos(a), cy + r1 * math.sin(a)), (cx + r2 * math.cos(a), cy + r2 * math.sin(a))))
    return ''.join(out)

I = {}  # name -> (doc, strokes, fills)
def icon(name, doc, strokes, fills=''):
    I[name] = (doc, strokes, fills)

icon('Back', 'Geri: an arrow to the left', 'M19 12H5' + pl((11, 6), (5, 12), (11, 18)))
icon('Close', 'Kapat', 'M6.5 6.5l11 11M17.5 6.5l-11 11')
icon('More', 'Diğer seçenekler: three dots', '', circ(12, 5.5, 1.7) + circ(12, 12, 1.7) + circ(12, 18.5, 1.7))
icon('Search', 'Ara', circ(10.5, 10.5, 6) + 'M15 15l5 5')
icon('Settings', 'Ayarlar: two sliders', 'M4 7h9M17 7h3M4 17h3M11 17h9' + circ(15, 7, 2) + circ(9, 17, 2))
icon('Undo', 'Geri al: a hooked arrow back', pl((9, 14), (4, 9), (9, 4)) + 'M4 9h10.5A5.5 5.5 0 0 1 14.5 20H11')
icon('Redo', 'Yinele', pl((15, 14), (20, 9), (15, 4)) + 'M20 9H9.5A5.5 5.5 0 0 0 9.5 20H13')
icon('Check', 'Bitti', pl((5, 12.5), (9.5, 17), (19, 7.5)))
icon('Plus', 'Ekle / yeni', 'M12 5v14M5 12h14')
icon('Minus', 'Küçült', 'M5 12h14')
icon('Edit', 'Düzenle: a pencil', 'M4.5 19.5l1-4.5L15.3 5.2a2 2 0 0 1 2.8 0l.7.7a2 2 0 0 1 0 2.8L9 18.5zM13.5 7l3.5 3.5')
icon('Draw', 'Yaz ve çiz: a pen and its line', 'M13.5 5l3.5 3.5-8.5 8.5H5v-3.5zM4 21c2.5-1.5 4.5 1 7 0s4.5-1 9 0')
icon('Sign', 'İmzala: a signature on its line', 'M4 16.5c2-4 3.5-9.5 5.5-9.5s-.5 10.5 2.5 6.5 2.5-3 3.5-1.5 1.5 2.5 4.5 1.5M4 20.5h16')
icon('Lock', 'Kilit / parola', rr(5.5, 10.5, 13, 10, 2.5) + 'M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5M12 14.5v2.5')
icon('Redact', 'Karart: lines with one blacked out', 'M5 6.5h14M5 17.5h9', rr(5, 10, 14, 4, 1))
icon('Compress', 'Sıkıştır: corners pulled in', 'M4 4l5 5M9 5v4H5M20 20l-5-5M15 19v-4h4M20 4l-5 5M15 5v4h4M4 20l5-5M9 19v-4H5')
icon('Form', 'Formu doldur: a ticked box', rr(4, 4, 16, 16, 3) + pl((8, 12), (11, 15), (16, 9)))
icon('Scan', 'Metni tanı / tara: a frame round text', 'M4 8.5V6a2 2 0 0 1 2-2h2.5M15.5 4H18a2 2 0 0 1 2 2v2.5M20 15.5V18a2 2 0 0 1-2 2h-2.5M8.5 20H6a2 2 0 0 1-2-2v-2.5M8 9.5h8M8 12h8M8 14.5h5')
icon('SearchText', 'Aranabilir yap: lines and a magnifier', 'M4 6h13M4 10h7M4 14h4.5' + circ(15.5, 14.5, 3.5) + 'M18 17l2.5 2.5')
icon('Convert', 'Dönüştür: two opposite arrows', 'M4 8h15' + pl((15.5, 4.5), (19, 8), (15.5, 11.5)) + 'M20 16H5' + pl((8.5, 12.5), (5, 16), (8.5, 19.5)))
icon('Print', 'Yazdır', 'M7 9V4h10v5' + rr(4, 9, 16, 8, 2) + 'M7.5 14h9v6h-9z')
icon('Share', 'Paylaş: an arrow out of a tray', 'M12 3.5v11' + pl((8, 7.5), (12, 3.5), (16, 7.5)) + 'M8.5 10H7a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6a2 2 0 0 0-2-2h-1.5')
icon('Pages', 'Sayfalar: four tiles', rr(4, 4, 7, 7, 1.6) + rr(13, 4, 7, 7, 1.6) + rr(4, 13, 7, 7, 1.6) + rr(13, 13, 7, 7, 1.6))
icon('Reading', 'Okuma: an open book', 'M12 6.5C10 5 7 4.5 4 5v13c3-.5 6 0 8 1.5 2-1.5 5-2 8-1.5V5c-3-.5-6 0-8 1.5zM12 6.5v13')
icon('TextSize', 'Yazı boyutu: a large and a small A', pl((3.5, 18), (8, 6), (12.5, 18)) + 'M5.2 14h5.6' + pl((14, 18), (17.25, 10), (20.5, 18)) + 'M15.2 15.2h4.1')
icon('Attach', 'Ekler: a paper clip', 'M19 11.5l-7.4 7.4a4.5 4.5 0 0 1-6.4-6.4l7.8-7.8a3 3 0 0 1 4.2 4.2l-7.5 7.5a1.5 1.5 0 0 1-2.1-2.1l6.8-6.8')
icon('Play', 'Sun / oynat', pl((8, 5.5), (8, 18.5), (18.5, 12), close=True))
icon('ChevronLeft', 'Önceki', pl((14.5, 6), (8.5, 12), (14.5, 18)))
icon('ChevronRight', 'Sonraki', pl((9.5, 6), (15.5, 12), (9.5, 18)))
icon('ChevronDown', 'Aç (liste)', pl((6.5, 9.5), (12, 15), (17.5, 9.5)))
icon('ChevronUp', 'Kapat (liste)', pl((6.5, 14.5), (12, 9), (17.5, 14.5)))
icon('ArrowUp', 'Yukarı', 'M12 19V5' + pl((6, 11), (12, 5), (18, 11)))
icon('ArrowDown', 'Aşağı', 'M12 5v14' + pl((6, 13), (12, 19), (18, 13)))
icon('Camera', 'Tara (kamera)', rr(3.5, 7, 17, 12.5, 2.5) + 'M8.5 7l1.5-2.5h4L15.5 7' + circ(12, 13.25, 3.25))
icon('Image', 'Resim', rr(3.5, 4.5, 17, 15, 2.5) + 'M4 17l5-5 4 4 2.5-2.5 4.5 4.5' + circ(15.5, 9, 1.6))
icon('Merge', 'Birleştir: two pages into one', rr(4, 3.5, 6.5, 8, 1.5) + rr(13.5, 3.5, 6.5, 8, 1.5) + 'M7.25 11.5V13a2 2 0 0 0 2 2H12M16.75 11.5V13a2 2 0 0 1-2 2H12M12 15v5.5' + pl((9.5, 18), (12, 20.5), (14.5, 18)))
icon('Folder', 'Aç: a folder', 'M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2zM3.5 10.5h17')
icon('Document', 'Belge: a page with a folded corner', 'M14 3.5H7a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8.5zM14 3.5v5h5M8.5 13h7M8.5 16.5h5')
icon('Sheet', 'Tablo belgesi', rr(4, 4.5, 16, 15, 2.5) + 'M4 9.5h16M4 14.5h16M10 4.5v15')
icon('Slides', 'Sunu', rr(3.5, 4, 17, 11.5, 2) + 'M12 15.5V19M8.5 20h7M7.5 11.5l3-3 2.5 2 3.5-3.5')
icon('Template', 'Şablondan', 'M8 3.5h9a2 2 0 0 1 2 2v11' + rr(5, 6.5, 11, 14, 2) + 'M8 11h5M8 14.5h5')
icon('Trash', 'Sil / çöp kutusu', 'M4.5 7h15M9.5 7V5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1v2M6.5 7l.8 11.5a2 2 0 0 0 2 1.9h5.4a2 2 0 0 0 2-1.9L17.5 7M10 11v5.5M14 11v5.5')
icon('Rename', 'Yeniden adlandır: a box and a text cursor', 'M14.5 7.5H5.5a2 2 0 0 0-2 2v5a2 2 0 0 0 2 2h9M18.5 5v14M16.5 5h4M16.5 19h4M7 12h4')
icon('Duplicate', 'Kopyala / çoğalt', rr(8.5, 8.5, 11.5, 11.5, 2.5) + 'M15.5 8.5V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7.5a2 2 0 0 0 2 2h2.5')
icon('Info', 'Ayrıntılar', circ(12, 12, 8.5) + 'M12 11v5.5', circ(12, 7.75, 1.15))
icon('Home', 'Ana sayfa', 'M4 10.5L12 4l8 6.5V19a1.5 1.5 0 0 1-1.5 1.5H15v-6H9v6H5.5A1.5 1.5 0 0 1 4 19z')
icon('Sort', 'Sırala', 'M4 7h10M4 12h7M4 17h4M18 5v14' + pl((15, 16), (18, 19), (21, 16)))
icon('Filter', 'Süz', pl((4, 5.5), (20, 5.5), (14, 13), (14, 18.5), (10, 20.5), (10, 13), close=True))
icon('Moon', 'Gece', 'M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z')
icon('Sun', 'Gündüz', circ(12, 12, 3.75) + rays(12, 12, 6.5, 8.75))
icon('Contrast', 'Koyu sayfalar: a half-filled circle', circ(12, 12, 8.5), 'M12 3.5A8.5 8.5 0 0 1 12 20.5z')
icon('VolumeKeys', 'Ses tuşlarıyla sayfa: up and down', 'M8 4v16' + pl((4.5, 7.5), (8, 4), (11.5, 7.5)) + 'M16 20V4' + pl((12.5, 16.5), (16, 20), (19.5, 16.5)))
icon('ScreenBlock', 'Ekran görüntüsü engeli: a crossed-out phone', rr(6.5, 3, 11, 18, 2.5) + 'M10.5 18h3M3.5 3.5l17 17')
icon('Incognito', 'Gizli mod: hat and glasses', 'M3.5 10.5h17M6 10.5l1.5-5.5h9l1.5 5.5' + circ(8, 15.5, 2.5) + circ(16, 15.5, 2.5) + 'M10.5 15.5h3')
icon('History', 'Son açılanlar / temizle: a clock turning back', 'M4.5 12A7.5 7.5 0 1 0 6.7 6.7M4 4v3.5h3.5M12 8v4l2.5 2.5')
icon('Person', 'Kişi', circ(12, 8, 3.75) + 'M4.5 20a7.5 6 0 0 1 15 0')
icon('Heart', 'Destek', 'M12 20s-7.5-4.6-7.5-10.2A4.3 4.3 0 0 1 12 7.2a4.3 4.3 0 0 1 7.5 2.6C19.5 15.4 12 20 12 20z')
icon('Coffee', 'Kahve ısmarla', 'M5 9h11v5a5 5 0 0 1-5 5h-1a5 5 0 0 1-5-5zM16 10.5h1.5a2.5 2.5 0 0 1 0 5H16M8.5 3.5c-.8 1 .8 2 0 3M12 3.5c-.8 1 .8 2 0 3')
icon('Megaphone', 'Uygulamayı paylaş', 'M4 10v4a1 1 0 0 0 1 1h2l8 4.5v-15L7 9H5a1 1 0 0 0-1 1zM18 9.5a3.5 3.5 0 0 1 0 5M8 15l1 4.5')
icon('Bug', 'Sorun bildir', rr(7.5, 8, 9, 12, 4.5) + 'M12 12v8M9 6.5a3 3 0 0 1 6 0M4 12.5h3.5M16.5 12.5H20M4.5 18l3-1.5M19.5 18l-3-1.5M5 7l2.5 2M19 7l-2.5 2')
icon('Help', 'Kılavuz', circ(12, 12, 8.5) + 'M9.6 9.6a2.5 2.5 0 1 1 3.4 2.3c-.6.3-1 .9-1 1.6v.5', circ(12, 16.9, 1.15))
icon('Mail', 'E-posta', rr(3.5, 5.5, 17, 13, 2.5) + 'M4 7.5l8 6 8-6')
icon('Layers', 'Katmanlar / motorlar', pl((12, 4), (20.5, 8.5), (12, 13), (3.5, 8.5), close=True) + 'M3.5 12.5L12 17l8.5-4.5M3.5 16.5L12 21l8.5-4.5')
icon('Seal', 'Lisanslar: a seal with ribbons', circ(12, 9, 5) + 'M9 13.3L8 20.5l4-2 4 2-1-7.2')
icon('Pulse', 'Ölçümler', 'M3.5 12h4l2-5 4 10 2-5h5')
icon('Code', 'Kaynak kodu', pl((8.5, 7), (3.5, 12), (8.5, 17)) + pl((15.5, 7), (20.5, 12), (15.5, 17)) + 'M13.5 4.5l-3 15')
icon('Palette', 'Görünüm: a painter\'s palette', 'M12 3.5a8.5 8.5 0 1 0 0 17c1.4 0 2-.9 2-1.8 0-1.3-1-1.6-1-2.7 0-1 .8-1.6 1.8-1.6H17a3.5 3.5 0 0 0 3.5-3.5C20.5 6.9 16.7 3.5 12 3.5z',
     circ(7.5, 11.5, 1.25) + circ(9.5, 7.5, 1.25) + circ(14, 7, 1.25) + circ(17, 10.2, 1.25))
icon('Star', 'Değerlendir', star(12, 12.5, 8.5, 3.8))
icon('Table', 'Tablo ekle', rr(3.5, 4.5, 17, 15, 2) + 'M3.5 9.5h17M3.5 14.5h17M9 9.5v10M14.5 9.5v10')
icon('Chart', 'Grafik', 'M3.5 20.5h17' + rr(5, 12, 3, 6.5, 1) + rr(10.5, 6, 3, 12.5, 1) + rr(16, 9, 3, 9.5, 1))
icon('Note', 'Not', 'M5.5 4h13A1.5 1.5 0 0 1 20 5.5V14l-6 6H5.5A1.5 1.5 0 0 1 4 18.5v-13A1.5 1.5 0 0 1 5.5 4zM20 14h-4.5a1.5 1.5 0 0 0-1.5 1.5V20M8 8.5h8M8 12h5')
icon('List', 'Liste', 'M9 7h11M9 12h11M9 17h11', circ(5, 7, 1.3) + circ(5, 12, 1.3) + circ(5, 17, 1.3))
icon('Fill', 'Dolgu: a paint bucket', 'M5 11.5L11 5.5l7 7-6 6a1.5 1.5 0 0 1-2.1 0l-4.9-4.9a1.5 1.5 0 0 1 0-2.1zM5.5 13h12M8.5 3l2.5 2.5M20 16.5s1.5 1.8 1.5 2.8a1.5 1.5 0 0 1-3 0c0-1 1.5-2.8 1.5-2.8z')
icon('Borders', 'Kenarlıklar', rr(4, 4, 16, 16, 1.5), circ(12, 8, 0.95) + circ(12, 12, 0.95) + circ(12, 16, 0.95) + circ(8, 12, 0.95) + circ(16, 12, 0.95))
icon('MergeCells', 'Hücreleri birleştir', rr(3.5, 5, 17, 14, 2) + 'M6.5 12h4' + pl((8.5, 10), (10.5, 12), (8.5, 14)) + 'M17.5 12h-4' + pl((15.5, 10), (13.5, 12), (15.5, 14)))
icon('SplitCells', 'Hücreleri ayır', rr(3.5, 5, 17, 14, 2) + 'M12 5v14M10 12H6.5' + pl((8, 10), (6, 12), (8, 14)) + 'M14 12h3.5' + pl((16, 10), (18, 12), (16, 14)))
icon('AlignLeft', 'Sola hizala', 'M4 6h16M4 10h10M4 14h16M4 18h10')
icon('AlignCenter', 'Ortala', 'M4 6h16M7 10h10M4 14h16M7 18h10')
icon('AlignRight', 'Sağa hizala', 'M4 6h16M10 10h10M4 14h16M10 18h10')
icon('Ruler', 'Ölç', 'M3.8 15.5L15.5 3.8a1 1 0 0 1 1.4 0l3.3 3.3a1 1 0 0 1 0 1.4L8.5 20.2a1 1 0 0 1-1.4 0l-3.3-3.3a1 1 0 0 1 0-1.4zM7.5 12l2 2M10.5 9l1.5 1.5M13.5 6l2 2')
icon('Download', 'Dışa aktar / PDF kaydet', 'M12 4v11' + pl((7.5, 10.5), (12, 15), (16.5, 10.5)) + 'M5 19.5h14')
icon('Save', 'Kaydet: an arrow into a tray', 'M12 4v10' + pl((8, 10), (12, 14), (16, 10)) + 'M4.5 14.5V18a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2v-3.5')
icon('Rotate', 'Döndür', 'M19.5 12A7.5 7.5 0 1 1 17.3 6.7M19.5 4.5v4h-4')
icon('RotateLeft', 'Sola döndür', 'M4.5 12A7.5 7.5 0 1 0 6.7 6.7M4.5 4.5v4h4')
icon('Keyboard', 'Klavye', rr(3, 6.5, 18, 11, 2.5) + 'M8 14.5h8', circ(7, 10.25, 0.9) + circ(10.33, 10.25, 0.9) + circ(13.67, 10.25, 0.9) + circ(17, 10.25, 0.9))
icon('Cut', 'Kes', circ(7, 17, 2.5) + circ(17, 17, 2.5) + 'M8.8 15.2L18 4.5M15.2 15.2L6 4.5')
icon('Paste', 'Yapıştır: a clipboard', 'M9 4.5H7.5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2v-12a2 2 0 0 0-2-2H15' + rr(9, 3, 6, 3, 1) + 'M9 11h6M9 14.5h4')
icon('Highlighter', 'Vurgula: a marker and its stripe', 'M8.5 14l7-9.5 4 3-7 9.5zM8.5 14l-1.5 3.5 2 1.5 3.5-2M4 21h9')
icon('Fit', 'Sığdır: four corners out', 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5')
icon('Text', 'Metin kutusu: a T', 'M5 7V5h14v2M12 5v14M9.5 19h5')
icon('Shapes', 'Şekil', rr(3.5, 10, 9, 9.5, 1.5) + circ(15.5, 8.5, 5))
icon('Wrap', 'Satır kaydır', 'M4 6h16M4 12h13a3 3 0 0 1 0 6h-4M4 18h5' + pl((15, 16), (13, 18), (15, 20)))
icon('Eye', 'Önizle', 'M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z' + circ(12, 12, 3))
icon('Grid', 'Izgara görünümü', rr(4, 4, 7, 7, 1.6) + rr(13, 4, 7, 7, 1.6) + rr(4, 13, 7, 7, 1.6) + rr(13, 13, 7, 7, 1.6))
icon('Rows', 'Liste görünümü', rr(4, 4.5, 16, 6, 1.6) + rr(4, 13.5, 16, 6, 1.6))
icon('Corners', 'Köşe biçimi', 'M5 19V11a6 6 0 0 1 6-6h8')
icon('Density', 'Yoğunluk', 'M4 6h16M4 10h16M4 14h16M4 18h16')
icon('Sparkle', 'Özgün: a four-pointed star (Bado\'s sign)', 'M12 3.5c.6 4.6 3.9 7.9 8.5 8.5-4.6.6-7.9 3.9-8.5 8.5-.6-4.6-3.9-7.9-8.5-8.5 4.6-.6 7.9-3.9 8.5-8.5z')
icon('Conditional', 'Koşullu biçim: cells with data bars', rr(3.5, 4.5, 17, 15, 2) + 'M3.5 9.5h17M3.5 14.5h17', rr(6, 6, 9, 2, 0.6) + rr(6, 11, 5, 2, 0.6) + rr(6, 16, 11, 2, 0.6))
icon('OpenWith', 'Birlikte aç: an arrow out of a box', 'M13.5 4.5h6v6M19.5 4.5L11 13M10 5.5H6.5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V14')
icon('Select', 'Seç: a ticked circle', circ(12, 12, 8.5) + pl((8, 12.2), (10.8, 15), (16, 9.5)))
icon('Snap', 'Yakalama: a snap square on a crosshair', 'M8.5 8.5H15.5V15.5H8.5ZM12 3v3.5M12 17.5V21M3 12h3.5M17.5 12H21')
icon('EyeOff', 'Gizli: an eye struck through', 'M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12ZM4 4l16 16')
icon('Archive', 'Arşiv', rr(3.5, 4.5, 17, 4.5, 1.2) + 'M5 9v9a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V9M10 13h4')

# ---------------------------------------------------------------------------- path flattening

TOK = re.compile(r'[MmLlHhVvCcSsQqAaZz]|-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?')

def parse(d):
    toks = TOK.findall(d)
    i = 0; cmd = None; x = y = 0; sx = sy = 0; out = []; lc = None
    def num():
        nonlocal i
        v = float(toks[i]); i += 1; return v
    while i < len(toks):
        t = toks[i]
        if t.isalpha():
            cmd = t; i += 1
            if cmd in 'Zz':
                out.append(('Z',)); x, y = sx, sy; lc = None; continue
        c = cmd; rel = c.islower(); C = c.upper()
        if C == 'M':
            nx, ny = num(), num()
            if rel: nx += x; ny += y
            x, y = nx, ny; sx, sy = x, y; out.append(('M', x, y)); cmd = 'l' if rel else 'L'; lc = None
        elif C == 'L':
            nx, ny = num(), num()
            if rel: nx += x; ny += y
            x, y = nx, ny; out.append(('L', x, y)); lc = None
        elif C == 'H':
            nx = num(); x = nx + (x if rel else 0); out.append(('L', x, y)); lc = None
        elif C == 'V':
            ny = num(); y = ny + (y if rel else 0); out.append(('L', x, y)); lc = None
        elif C in 'CS':
            if C == 'C':
                x1, y1 = num(), num()
                if rel: x1 += x; y1 += y
            else:
                x1, y1 = (2 * x - lc[0], 2 * y - lc[1]) if lc else (x, y)
            x2, y2, nx, ny = num(), num(), num(), num()
            if rel: x2 += x; y2 += y; nx += x; ny += y
            out.append(('C', x1, y1, x2, y2, nx, ny)); lc = (x2, y2); x, y = nx, ny
        elif C == 'Q':
            qx, qy, nx, ny = num(), num(), num(), num()
            if rel: qx += x; qy += y; nx += x; ny += y
            out.append(('C', x + 2 / 3 * (qx - x), y + 2 / 3 * (qy - y), nx + 2 / 3 * (qx - nx), ny + 2 / 3 * (qy - ny), nx, ny)); x, y = nx, ny; lc = None
        elif C == 'A':
            rx, ry, rot, la, sw, nx, ny = num(), num(), num(), num(), num(), num(), num()
            if rel: nx += x; ny += y
            out.append(('A', rx, ry, rot, int(la), int(sw), nx, ny, x, y)); x, y = nx, ny; lc = None
    return out

def arc_points(x1, y1, rx, ry, phi, fa, fs, x2, y2, n=24):
    phi = math.radians(phi); cp, sp = math.cos(phi), math.sin(phi)
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    x1p = cp * dx + sp * dy; y1p = -sp * dx + cp * dy
    rx, ry = abs(rx), abs(ry)
    lam = x1p ** 2 / rx ** 2 + y1p ** 2 / ry ** 2
    if lam > 1: rx *= math.sqrt(lam); ry *= math.sqrt(lam)
    num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
    den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
    co = math.sqrt(max(0, num / den)) if den else 0
    if fa == fs: co = -co
    cxp = co * rx * y1p / ry; cyp = -co * ry * x1p / rx
    cx = cp * cxp - sp * cyp + (x1 + x2) / 2; cy = sp * cxp + cp * cyp + (y1 + y2) / 2
    def ang(ux, uy, vx, vy):
        a = math.atan2(ux * vy - uy * vx, ux * vx + uy * vy); return a
    t1 = ang(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dt = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if not fs and dt > 0: dt -= 2 * math.pi
    if fs and dt < 0: dt += 2 * math.pi
    pts = []
    for k in range(1, n + 1):
        t = t1 + dt * k / n
        px, py = rx * math.cos(t), ry * math.sin(t)
        pts.append((cp * px - sp * py + cx, sp * px + cp * py + cy))
    return pts

def polylines(d):
    lines = []; cur = None
    for op in parse(d):
        if op[0] == 'M':
            cur = [(op[1], op[2])]; lines.append([cur, False])
        elif op[0] == 'L': cur.append((op[1], op[2]))
        elif op[0] == 'C':
            x0, y0 = cur[-1]
            for k in range(1, 17):
                t = k / 16; u = 1 - t
                cur.append((u**3*x0 + 3*u*u*t*op[1] + 3*u*t*t*op[3] + t**3*op[5], u**3*y0 + 3*u*u*t*op[2] + 3*u*t*t*op[4] + t**3*op[6]))
        elif op[0] == 'A':
            cur.extend(arc_points(op[8], op[9], op[1], op[2], op[3], op[4], op[5], op[6], op[7]))
        elif op[0] == 'Z':
            lines[-1][1] = True
            cur = [cur[0]] if cur else None
            if cur: lines.append([cur, False])
    return lines

def render(path_png, size=72, cols=10):
    from PIL import Image, ImageDraw, ImageFont
    names = list(I)
    S = 8; cell = size; rows = (len(names) + cols - 1) // cols
    W, H = cols * (cell + 40), rows * (cell + 28)
    img = Image.new('L', (W * S // 2, H * S // 2), 255)
    big = Image.new('L', (W * S, H * S), 255)
    dr = ImageDraw.Draw(big)
    k = cell * S / 24
    sw = 1.8 * k
    for idx, n in enumerate(names):
        _, st, fi = I[n]
        ox = (idx % cols) * (cell + 40) * S + 20 * S; oy = (idx // cols) * (cell + 28) * S + 4 * S
        for d, fill in ((st, False), (fi, True)):
            if not d: continue
            for pts, closed in polylines(d):
                P = [(ox + x * k, oy + y * k) for x, y in pts]
                if fill:
                    if len(P) > 2: dr.polygon(P, fill=0)
                    continue
                if closed: P = P + [P[0]]
                if len(P) > 1: dr.line(P, fill=0, width=int(sw))
                for (px, py) in P:
                    r = sw / 2; dr.ellipse([px - r, py - r, px + r, py + r], fill=0)
    big = big.resize((W, H), Image.LANCZOS)
    d2 = ImageDraw.Draw(big)
    for idx, n in enumerate(names):
        ox = (idx % cols) * (cell + 40); oy = (idx // cols) * (cell + 28) + cell + 6
        d2.text((ox + 4, oy), n[:14], fill=0)
    big.save(path_png)

def kotlin(out):
    lines = ['package org.mobileofficefree.app', '',
             '/*', ' * The Bado icon set, drawn for BadoOffice (docs/TASARIM-DILI.md, "Simgeler"): line icons on a',
             ' * 24-unit grid, 1.8-unit strokes with round ends and joins, a 2-unit margin. Each icon is SVG path',
             ' * data: [IconSpec.strokes] is drawn as an outline, [IconSpec.fills] filled. Pure data, so the JVM',
             ' * tests check every path; BadoIcons.kt turns them into Compose vectors on first use.',
             ' * Generated from the authoring script described in TASARIM-DILI.md; edit both together.', ' */', '',
             '/** One icon: [doc] says what it shows and where it is used. */',
             'class IconSpec(val name: String, val doc: String, val strokes: String, val fills: String = "")', '',
             '@Suppress("MaxLineLength")', 'object BadoIconData {', '    val all: List<IconSpec> = listOf(']
    for n, (doc, st, fi) in I.items():
        doc = doc.replace('"', '\\"').replace('$', '\\$')
        args = f'"{n}", "{doc}", "{st}"' + (f', "{fi}"' if fi else '')
        lines.append(f'        IconSpec({args}),')
    lines += ['    )', '', '    private val byName = all.associateBy { it.name }', '',
              '    operator fun get(name: String): IconSpec = byName.getValue(name)', '}', '']
    open(out, 'w').write('\n'.join(lines))

if __name__ == '__main__':
    kotlin(sys.argv[1]); render(sys.argv[2])
    print(len(I), 'icons')
